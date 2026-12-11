# System Design Day 3: Caching (where caches live, cache-aside, read-through, write-through, write-around and write-back, invalidation and the stale-set race, LRU and LFU built in Java, eviction policies compared, hit-ratio math, CDNs, cache stampedes and their fixes, TTL jitter, distributed caches, hot keys, cache penetration)

**Goal:**
- Know every place a cache can live, from the browser to the database, and what each one is good for.
- Explain the read and write strategies (cache-aside, read-through, write-through, write-around, write-back) and choose one with reasons.
- Keep caches correct: TTLs, invalidation, and the classic race that leaves stale data in the cache.
- Build LRU and LFU caches yourself, and know when each one wins.
- Prevent the famous failure modes: stampedes, mass expiry, hot keys and requests for keys that don't exist.

**How this was verified, honestly:**
- No Redis, Memcached or CDN is installed on this machine, and nothing was downloaded. Every mechanism is **simulated in plain Java** and run with JDK 21; every program's real output is pasted under it. Simulations use fixed random seeds, so they print the same numbers every time.
- Product facts were read from public sources on 4 Dec 2026: the Redis "Key eviction" documentation and the default `redis.conf` (the default `maxmemory-policy` is `noeviction`; policies include `allkeys-lru`, `allkeys-lfu`, `volatile-lru`, `volatile-ttl` and random variants; Redis's LRU is an approximation that samples keys, `maxmemory-samples 5` by default; LFU uses `lfu-log-factor 10` and `lfu-decay-time 1`), and RFC 5861 (`stale-while-revalidate`). The probabilistic early-expiration formula is from Vattani, Chierichetti and Lowenstein, "Optimal Probabilistic Cache Stampede Prevention" (VLDB 2015); leases are from Nishtala et al., "Scaling Memcache at Facebook" (NSDI 2013).

---

## 1. Simple explanation
> **In one line:** a cache keeps a copy of data somewhere faster and closer, so most requests never reach the slow original.
>
> **Picture:** keeping the snacks you eat every day in your desk drawer instead of walking to the supermarket each time.

The database is the **source of truth**, but reading from it costs milliseconds and it can only take so many queries per second. Most data is read far more often than it changes, and a few items are read much more than the rest. So we keep copies of the popular ones in memory, close to where they're needed.

A cache gives you three things: **speed** (memory instead of disk, nearby instead of far), **less load** on the database (every hit is a query it doesn't run) and sometimes **availability** (serving a slightly old copy while the database is struggling).

It costs you two things: **staleness** (the copy can be older than the truth) and **complexity** (when to fill, when to throw away, what to do when the cache itself fails). Phil Karlton's famous joke says there are only two hard things in computer science: cache invalidation and naming things. This day is about the first one.

## 2. Key definitions
> **In one line:** the vocabulary of caching, each in one plain sentence.
>
> **Picture:** labels on the drawers of a well-organised kitchen.

| Term | Meaning in plain words |
|---|---|
| Hit / miss | Hit: the data was in the cache. Miss: it wasn't, so we went to the source. |
| Hit ratio | Hits ÷ all lookups. 95% means 1 in 20 requests reaches the database. |
| TTL (time to live) | How long an entry may stay before it expires. |
| Eviction | Throwing entries out because the cache is full (LRU, LFU, ...). |
| Invalidation | Throwing entries out because the source changed. |
| Stale data | A cached copy older than the source. |
| Cache-aside (lazy loading) | The application checks the cache, and on a miss reads the database and fills the cache. |
| Read-through | The cache itself loads from the database on a miss; the app only talks to the cache. |
| Write-through | Writes go to the cache and the database together, before returning. |
| Write-around | Writes go only to the database; the cache fills on the next read. |
| Write-back (write-behind) | Writes go to the cache and are copied to the database later, in batches. |
| LRU / LFU | Evict the least recently used / least frequently used entry. |
| CDN | A network of caches near users, for static files and media (and sometimes API responses). |
| Cache stampede (thundering herd, dogpile) | A hot entry expires and many requests miss at once, all hitting the database. |
| Cache penetration | Requests for keys that don't exist anywhere, so they always miss and always hit the database. |
| Cache avalanche | Many entries expire at once, or the cache cluster goes down, and the database is flooded. |
| Hot key | One key read so often that the single cache server holding it is overloaded. |

## 3. Where caches live
> **In one line:** caches sit at every layer between the user and the disk, and the closer to the user, the faster, but the harder to invalidate.
>
> **Picture:** water storage: a glass on your table, a jug in the fridge, a tank on the roof, and the reservoir outside town.

| Layer | Example | Typical latency | Shared by | Good for | Watch out for |
|---|---|---|---|---|---|
| Browser / app | HTTP cache, local storage | ~0 (no network) | One user | Static files, user's own data | You can't purge it; use versioned URLs |
| CDN edge | CloudFront, Akamai, Fastly | ~10–50 ms (near the user) | Everyone in a region | Images, video, JS/CSS, public pages | Purges take time; never cache personal data publicly |
| Reverse proxy | nginx, Varnish in front of the app | < 1 ms in the datacenter | All users | Whole HTTP responses | Cache keys must include anything that changes the response |
| In-process (local) | A `HashMap`/Caffeine inside each server | ~100 ns | One server | Very hot, rarely changing data (config, feature flags) | Each server has its own copy: inconsistent between servers; uses heap |
| Distributed cache | Redis, Memcached | ~0.5–1 ms (a network round trip) | All servers | Objects, sessions, counters, computed results | One more system; network hop; it can fail |
| Database | Buffer pool, query cache | Memory speed inside the DB | All queries | Hot pages of tables and indexes | Not under your control; limited by DB memory |

A request can pass through several of these. A good design uses the ones that fit the data: public images on a CDN, user objects in Redis, configuration in-process.

## 4. Cache-aside: the default pattern
> **In one line:** on a read, try the cache; on a miss, read the database and put the result in the cache with a TTL; on a write, update the database and delete the cache entry.
>
> **Picture:** before going to the supermarket, check the drawer; if the snack isn't there, buy it and put a spare in the drawer.

```text
read(key):                                   write(key, value):
  v = cache.get(key)                           db.update(key, value)
  if v != null: return v        (hit)          cache.delete(key)     (next read refills)
  v = db.read(key)              (miss)
  cache.set(key, v, ttl)
  return v
```

The program runs 20 reads with a skewed pattern (key 1 is popular) through cache-aside and counts what reaches the database.

```java
import java.util.*;                                                             // maps and lists

public class CacheAside {                                                       // the default caching pattern
    static Map<Integer, String> db = new HashMap<>(), cache = new HashMap<>(); // the source of truth and the cache
    static int dbReads = 0, hits = 0;                                           // counters

    static String read(int key) {                                               // cache-aside read
        String v = cache.get(key);                                              // 1. try the cache
        if (v != null) { hits++; return v; }                                    // hit: done
        dbReads++; v = db.get(key);                                             // 2. miss: go to the database
        cache.put(key, v);                                                      // 3. fill the cache (a real one would add a TTL)
        return v;                                                               // answer
    }                                                                           // end read

    static void write(int key, String value) {                                  // cache-aside write
        db.put(key, value);                                                     // 1. update the source of truth
        cache.remove(key);                                                      // 2. delete (not update) the cached copy
    }                                                                           // end write

    public static void main(String[] args) {                                    // a skewed workload
        for (int k = 1; k <= 5; k++) db.put(k, "v" + k);                        // five rows
        int[] reads = {1, 2, 1, 1, 3, 1, 2, 1, 4, 1, 1, 2, 1, 5, 1, 1, 3, 1, 2, 1}; // key 1 is hot
        for (int i = 0; i < reads.length; i++) {                                // each read
            if (i == 10) write(1, "v1-new");                                    // halfway: key 1 changes
            read(reads[i]);                                                     // read through the cache
        }                                                                       // end reads
        System.out.printf("reads %d, hits %d, database reads %d, hit ratio %.0f%%%n", reads.length, hits, dbReads, 100.0 * hits / reads.length); // summary
        System.out.println("key 1 now reads " + read(1) + " (fresh after the delete)"); // the write was not lost
    }                                                                           // end main
}                                                                               // end class
```

```text
reads 20, hits 14, database reads 6, hit ratio 70%
key 1 now reads v1-new (fresh after the delete)
```

**Dry run of the first 12 reads** (the write to key 1 happens before read 11):

| Read # | Key | Cache before | Hit or miss | Database reads so far |
|---|---|---|---|---|
| 1 | 1 | {} | miss → fill 1 | 1 |
| 2 | 2 | {1} | miss → fill 2 | 2 |
| 3 | 1 | {1, 2} | hit | 2 |
| 4 | 1 | {1, 2} | hit | 2 |
| 5 | 3 | {1, 2} | miss → fill 3 | 3 |
| 6 | 1 | {1, 2, 3} | hit | 3 |
| 7 | 2 | {1, 2, 3} | hit | 3 |
| 8 | 1 | {1, 2, 3} | hit | 3 |
| 9 | 4 | {1, 2, 3} | miss → fill 4 | 4 |
| 10 | 1 | {1, 2, 3, 4} | hit | 4 |
| — | write 1 | delete 1 | — | — |
| 11 | 1 | {2, 3, 4} | miss → fill 1 (new value) | 5 |
| 12 | 2 | {1, 2, 3, 4} | hit | 5 |

**Why delete instead of updating the cache on a write?** Two writers updating the database and the cache can finish in different orders, so the cache ends up with the older value forever. Deleting is safe in that case (the next read loads whatever the database has), and it doesn't waste effort caching values nobody reads. There's still one narrow race left (section 6).

**Cache-aside's strengths:** only data that's actually read gets cached; if the cache dies, the app still works (slower) by reading the database. **Weaknesses:** the first read of each key is a miss (a "cold" cache), and the app code contains the caching logic.

## 5. Read-through, write-through, write-around, write-back
> **In one line:** the strategies differ in who loads the cache and when writes reach the database: now (write-through), not via the cache (write-around), or later (write-back, fast but able to lose data).
>
> **Picture:** a secretary who files every letter immediately (write-through), sends letters straight to the archive (write-around), or keeps a pile on her desk and files it at 5 PM (write-back): fastest, until the office floods at 4 PM.

| Strategy | On read | On write | Gains | Costs |
|---|---|---|---|---|
| Cache-aside | App checks cache, loads DB on miss | App writes DB, deletes cache | Simple, resilient, caches only what's read | Miss latency, logic in app |
| Read-through | Cache loads DB on miss itself | (paired with a write strategy) | App code simpler | Cache must know how to load |
| Write-through | Usually a hit (data written to cache) | Write cache **and** DB before returning | Cache always fresh; reads after writes hit | Every write pays both; caches data nobody reads |
| Write-around | Miss after a write, then fill | Write DB only (delete cache) | No cache pollution from write-heavy data | First read after a write misses |
| Write-back | Hit | Write cache; flush to DB later in batches | Very fast writes; batching and coalescing cut DB writes | **Data loss** if the cache dies before flushing; harder consistency |

The simulation runs the same 12 operations (8 writes, 4 reads) through write-through, write-around and write-back (flushing every 3 writes), then "crashes" the cache at the end.

```java
import java.util.*;                                                             // maps

public class WriteStrategies {                                                  // compare three write strategies on one workload
    static String run(String mode) {                                            // through, around or back
        Map<String, Integer> db = new HashMap<>(), cache = new HashMap<>();     // source of truth and cache
        Map<String, Integer> dirty = new LinkedHashMap<>();                     // write-back: changes not yet in the DB
        int dbWrites = 0, dbReads = 0, hits = 0, sinceFlush = 0;                // counters
        String[] ops = {"w a 1", "w a 2", "r a", "w b 5", "w a 3", "r b", "w c 7", "w a 4", "r a", "w b 6", "r c", "w a 9"}; // the workload
        for (String op : ops) {                                                 // each operation
            String[] p = op.split(" ");                                         // kind, key, value
            if (p[0].equals("r")) {                                             // a read
                if (cache.containsKey(p[1])) hits++;                            // served from cache
                else { dbReads++; cache.put(p[1], db.get(p[1])); }              // miss: load from the database
                continue;                                                       // next operation
            }                                                                   // end read
            int v = Integer.parseInt(p[2]);                                     // the new value
            switch (mode) {                                                     // the write path
                case "write-through" -> { cache.put(p[1], v); db.put(p[1], v); dbWrites++; } // both, now
                case "write-around" -> { db.put(p[1], v); dbWrites++; cache.remove(p[1]); } // database only, drop the cached copy
                default -> {                                                    // write-back
                    cache.put(p[1], v); dirty.put(p[1], v);                     // fast: cache only, remember it's dirty
                    if (++sinceFlush == 3) { db.putAll(dirty); dbWrites += dirty.size(); dirty.clear(); sinceFlush = 0; } // flush in a batch
                }                                                               // end write-back
            }                                                                   // end switch
        }                                                                       // end operations
        int lost = dirty.size();                                                // the cache crashes now: unflushed writes are gone
        return String.format("%-13s DB writes %d, DB reads %d, read hits %d/4, writes lost in a crash %d", mode, dbWrites, dbReads, hits, lost) + (lost > 0 ? " " + dirty : ""); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // same workload, three strategies
        for (String m : new String[]{"write-through", "write-around", "write-back"}) System.out.println(run(m)); // compare
    }                                                                           // end main
}                                                                               // end class
```

```text
write-through DB writes 8, DB reads 0, read hits 4/4, writes lost in a crash 0
write-around  DB writes 8, DB reads 4, read hits 0/4, writes lost in a crash 0
write-back    DB writes 4, DB reads 0, read hits 4/4, writes lost in a crash 2 {b=6, a=9}
```

What the numbers show:
- **Write-through** writes the database 8 times and every read hits, because writes put values in the cache.
- **Write-around** also writes 8 times, but every read after a write misses (4 database reads).
- **Write-back** wrote the database only 4 times: batching **coalesced** repeated writes to the same key (`a` was written twice in the first batch of 3 but flushed once). But the last 2 writes (`b = 6`, `a = 9`) were only in the cache when it crashed, and they're **gone**: the database still says `a = 4` and `b = 5`. That's why write-back is used where losing recent writes is acceptable (view counters, metrics, game scores with periodic saves), or where the "cache" is itself durable (a replicated log, a database's own write-ahead log).

## 6. Keeping the cache correct: TTLs, invalidation and the stale-set race
> **In one line:** every cached entry needs a TTL as a safety net, writes should delete the entry, and one narrow race can still put an old value back, which leases or versions close.
>
> **Picture:** a "best before" date on every jar (the TTL), plus throwing out a jar the moment you know it's gone off (invalidation).

Ways to keep a cache close to the truth:
- **TTL on everything.** Even if invalidation has a bug, the stale entry disappears after the TTL. Choose the TTL from how stale the business can tolerate: seconds for prices, minutes for profiles, hours or days for immutable data.
- **Delete on write** (cache-aside), or **update on write** (write-through).
- **Events:** the database's change stream (change data capture) or an application event tells caches what changed; useful when many services cache the same data.
- **Versioned keys:** put a version in the key (`user:42:v7`); a write bumps the version, so readers simply never see the old key again. Great for immutable or rarely changing data, and for CDNs (`app.3f9c1.js`).

**The stale-set race in cache-aside.** Delete-on-write still has one gap. A reader misses, reads the *old* value from the database, and gets delayed. Meanwhile a writer updates the database and deletes the cache entry. Then the reader wakes up and puts the old value into the cache. Now the cache holds stale data until the TTL expires. The program replays that exact interleaving, then the same steps with a **lease** (as in Facebook's memcache paper): a miss hands out a token, a delete invalidates outstanding tokens, and a `set` with an invalid token is ignored.

```java
import java.util.*;                                                             // maps

public class StaleRace {                                                        // the cache-aside race, and leases that close it
    static Map<String, String> db = new HashMap<>(), cache = new HashMap<>();   // source and cache
    static Map<String, Long> lease = new HashMap<>();                           // key -> currently valid lease token
    static long nextToken = 1;                                                  // token counter

    static long missAndGetLease(String k) { long t = nextToken++; lease.put(k, t); return t; } // a miss hands out a lease
    static void deleteKey(String k) { cache.remove(k); lease.remove(k); }       // a delete also cancels outstanding leases
    static boolean setWithLease(String k, String v, long t) {                   // a set must show a valid lease
        if (!Objects.equals(lease.get(k), t)) return false;                     // token cancelled: ignore the set
        cache.put(k, v); lease.remove(k); return true;                          // accept and consume the token
    }                                                                           // end setWithLease

    static void replay(boolean useLeases) {                                     // reader and writer, interleaved by hand
        db.put("price", "100"); cache.clear(); lease.clear();                   // starting state: cache empty
        long token = useLeases ? missAndGetLease("price") : 0;                  // step 1: reader misses (gets a lease if enabled)
        String old = db.get("price");                                           // step 2: reader reads 100 from the database... then pauses
        db.put("price", "120");                                                 // step 3: writer updates the database to 120
        deleteKey("price");                                                     // step 4: writer deletes the cache entry (and the lease)
        if (useLeases) System.out.println("  reader's set accepted? " + setWithLease("price", old, token)); // step 5 with leases
        else cache.put("price", old);                                           // step 5 without: the reader writes the OLD value
        System.out.printf("%s: database=%s cache=%s -> %s%n", useLeases ? "with leases   " : "without leases", db.get("price"), cache.get("price"), Objects.equals(cache.get("price"), db.get("price")) || cache.get("price") == null ? "consistent" : "STALE until the TTL"); // result
    }                                                                           // end replay

    public static void main(String[] args) {                                    // both versions
        replay(false);                                                          // the race
        replay(true);                                                           // the fix
    }                                                                           // end main
}                                                                               // end class
```

```text
without leases: database=120 cache=100 -> STALE until the TTL
  reader's set accepted? false
with leases   : database=120 cache=null -> consistent
```

**Dry run of the race** (without leases):

| Step | Reader | Writer | Database | Cache |
|---|---|---|---|---|
| 1 | miss on `price` | | 100 | (empty) |
| 2 | reads 100, pauses (GC, slow network) | | 100 | (empty) |
| 3 | | updates to 120 | 120 | (empty) |
| 4 | | deletes `price` (nothing there) | 120 | (empty) |
| 5 | sets `price = 100` | | 120 | **100: stale** |

Other ways to close or shrink the gap: a short TTL (bounds how long stale data lives), **delayed double delete** (delete again a second or so after the write), versioned values (only set if the version is newer), or updating the cache from the database's change stream so updates arrive in commit order. The paper also notes leases double as **stampede protection**: memcache hands out a lease for a key at most once every 10 seconds, so other missing clients wait briefly and retry instead of all hitting the database.

## 7. Eviction: LRU built from scratch
> **In one line:** LRU (least recently used) throws out the entry that hasn't been touched for the longest time, using a hash map for O(1) lookups and a doubly linked list kept in order of use.
>
> **Picture:** a stack of papers on your desk: every paper you touch goes on top, and when the desk is full, the one at the bottom goes in the bin.

A cache has limited memory, so when it's full, something has to go. LRU bets that what you used recently you'll use again soon. To make both `get` and `put` O(1):
- a **hash map** from key to list node finds an entry instantly;
- a **doubly linked list** keeps entries in order of use: most recent at the head, least recent at the tail; moving a node to the head or removing the tail is O(1).

```java
import java.util.*;                                                             // HashMap

public class Lru {                                                              // an LRU cache with a map and a doubly linked list
    static final class Node { int key, val; Node prev, next; Node(int k, int v) { key = k; val = v; } } // one entry
    final int cap; final Map<Integer, Node> map = new HashMap<>();              // capacity and index
    final Node head = new Node(0, 0), tail = new Node(0, 0);                    // sentinels: head.next is most recent, tail.prev least
    Lru(int cap) { this.cap = cap; head.next = tail; tail.prev = head; }        // empty list between sentinels

    void unlink(Node n) { n.prev.next = n.next; n.next.prev = n.prev; }         // take a node out of the list
    void pushFront(Node n) { n.next = head.next; n.prev = head; head.next.prev = n; head.next = n; } // insert right after head

    Integer get(int k) {                                                        // look up and mark as recently used
        Node n = map.get(k);                                                    // O(1) find
        if (n == null) return null;                                             // miss
        unlink(n); pushFront(n);                                                // move to the front
        return n.val;                                                           // hit
    }                                                                           // end get

    String put(int k, int v) {                                                  // insert or update; returns what was evicted
        Node n = map.get(k);                                                    // already there?
        if (n != null) { n.val = v; unlink(n); pushFront(n); return "-"; }      // update and move to front
        String evicted = "-";                                                   // nothing yet
        if (map.size() == cap) { Node lru = tail.prev; unlink(lru); map.remove(lru.key); evicted = String.valueOf(lru.key); } // full: drop the least recent
        n = new Node(k, v); pushFront(n); map.put(k, n);                        // add the new entry at the front
        return evicted;                                                         // report
    }                                                                           // end put

    String order() {                                                            // keys from most to least recent
        StringBuilder sb = new StringBuilder("[");                              // build a list
        for (Node n = head.next; n != tail; n = n.next) sb.append(sb.length() > 1 ? " " : "").append(n.key); // walk the list
        return sb.append("]").toString();                                       // done
    }                                                                           // end order

    public static void main(String[] args) {                                    // capacity 3 dry run
        Lru c = new Lru(3);                                                     // small cache
        String[] ops = {"put 1", "put 2", "put 3", "get 1", "put 4", "get 2", "get 3", "put 5", "get 1", "get 4"}; // the trace
        for (String op : ops) {                                                 // each operation
            int k = Integer.parseInt(op.substring(4));                          // the key
            String result = op.startsWith("put") ? "evicted " + c.put(k, k * 10) : (c.get(k) == null ? "miss" : "hit"); // run it
            System.out.printf("%-6s -> %-10s order %s%n", op, result, c.order()); // trace row
        }                                                                       // end trace
    }                                                                           // end main
}                                                                               // end class
```

```text
put 1  -> evicted -  order [1]
put 2  -> evicted -  order [2 1]
put 3  -> evicted -  order [3 2 1]
get 1  -> hit        order [1 3 2]
put 4  -> evicted 2  order [4 1 3]
get 2  -> miss       order [4 1 3]
get 3  -> hit        order [3 4 1]
put 5  -> evicted 1  order [5 3 4]
get 1  -> miss       order [5 3 4]
get 4  -> hit        order [4 5 3]
```

**Reading the trace:** `get 1` moves 1 to the front, so `put 4` evicts 2 (now the least recent), and `get 2` misses. `put 5` evicts 1. In Java you can get the same behaviour from `new LinkedHashMap<>(16, 0.75f, true)` (access order) with `removeEldestEntry` overridden; interviewers often ask you to build it by hand, as above.

**Redis's LRU is approximate:** instead of a linked list over every key (extra memory per key), it samples a few keys (`maxmemory-samples`, default 5) and evicts the least recently used among them, keeping a pool of good candidates. The documentation shows this is very close to true LRU in practice.

## 8. Eviction: LFU built from scratch, and choosing a policy
> **In one line:** LFU (least frequently used) throws out the entry with the fewest uses, breaking ties by recency; it resists one-off scans that flush an LRU cache, but clings to items that were popular long ago unless counts decay.
>
> **Picture:** a library that keeps the most borrowed books on the front shelf; a student photocopying the whole archive once doesn't change which books are popular.

O(1) LFU keeps, for each use count, a list of keys in order of arrival, plus the current minimum count. On `get`, a key moves from count c's list to c+1's; on eviction, remove the oldest key in the minimum count's list.

```java
import java.util.*;                                                             // HashMap, LinkedHashSet

public class Lfu {                                                              // O(1) LFU with frequency buckets
    final int cap; int minFreq = 0;                                             // capacity, smallest count present
    final Map<Integer, Integer> val = new HashMap<>(), freq = new HashMap<>();  // key -> value, key -> use count
    final Map<Integer, LinkedHashSet<Integer>> buckets = new HashMap<>();       // count -> keys, oldest first
    Lfu(int cap) { this.cap = cap; }                                            // empty cache

    void touch(int k) {                                                         // move k from count f to f + 1
        int f = freq.get(k);                                                    // current count
        buckets.get(f).remove(k);                                               // leave the old bucket
        if (f == minFreq && buckets.get(f).isEmpty()) minFreq++;                // the minimum moved up
        freq.put(k, f + 1); buckets.computeIfAbsent(f + 1, x -> new LinkedHashSet<>()).add(k); // join the next bucket (newest)
    }                                                                           // end touch

    Integer get(int k) { if (!val.containsKey(k)) return null; touch(k); return val.get(k); } // a hit counts as a use

    String put(int k, int v) {                                                  // insert or update; returns what was evicted
        if (val.containsKey(k)) { val.put(k, v); touch(k); return "-"; }        // update counts as a use
        String evicted = "-";                                                   // nothing yet
        if (val.size() == cap) {                                                // full
            int victim = buckets.get(minFreq).iterator().next();                // oldest key among the least used
            buckets.get(minFreq).remove(victim); val.remove(victim); freq.remove(victim); evicted = String.valueOf(victim); // drop it
        }                                                                       // end eviction
        val.put(k, v); freq.put(k, 1); minFreq = 1;                             // a new key has been used once
        buckets.computeIfAbsent(1, x -> new LinkedHashSet<>()).add(k);          // join bucket 1
        return evicted;                                                         // report
    }                                                                           // end put

    public static void main(String[] args) {                                    // capacity 3 dry run, same trace as LRU
        Lfu c = new Lfu(3);                                                     // small cache
        String[] ops = {"put 1", "put 2", "put 3", "get 1", "put 4", "get 2", "get 3", "put 5", "get 1", "get 4"}; // the trace
        for (String op : ops) {                                                 // each operation
            int k = Integer.parseInt(op.substring(4));                          // the key
            String result = op.startsWith("put") ? "evicted " + c.put(k, k * 10) : (c.get(k) == null ? "miss" : "hit"); // run it
            System.out.printf("%-6s -> %-10s counts %s%n", op, result, new TreeMap<>(c.freq)); // trace row
        }                                                                       // end trace
    }                                                                           // end main
}                                                                               // end class
```

```text
put 1  -> evicted -  counts {1=1}
put 2  -> evicted -  counts {1=1, 2=1}
put 3  -> evicted -  counts {1=1, 2=1, 3=1}
get 1  -> hit        counts {1=2, 2=1, 3=1}
put 4  -> evicted 2  counts {1=2, 3=1, 4=1}
get 2  -> miss       counts {1=2, 3=1, 4=1}
get 3  -> hit        counts {1=2, 3=2, 4=1}
put 5  -> evicted 4  counts {1=2, 3=2, 5=1}
get 1  -> hit        counts {1=3, 3=2, 5=1}
get 4  -> miss       counts {1=3, 3=2, 5=1}
```

**Same trace, different victims:** at `put 4`, keys 2 and 3 both have count 1, and 2 is older, so 2 goes (like LRU). But at `put 5`, LFU keeps key 1 (count 2) and evicts 4 (count 1), where LRU threw out 1. Frequency protects the proven-popular key.

**Comparing policies on realistic traffic.** The next program feeds the same requests to LRU, LFU and FIFO caches of 100 entries. Phase 1: popular keys follow a skewed pattern, and every 2,000 requests someone runs a **scan** that reads 300 keys once each (a report or a crawler). Phase 2: the popular set **shifts** to new keys.

```java
import java.util.*;                                                             // LinkedHashMap, Random

public class PolicyCompare {                                                    // hit ratios of LRU, LFU and FIFO on scans and shifts
    interface Cache { boolean access(int k); }                                  // true on a hit; fills on a miss

    static Cache linked(int cap, boolean accessOrder) {                         // LRU (access order) or FIFO (insertion order)
        LinkedHashMap<Integer, Boolean> m = new LinkedHashMap<>(16, 0.75f, accessOrder) { protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) { return size() > cap; } }; // evict the eldest
        return k -> { if (m.get(k) != null) return true; m.put(k, true); return false; }; // get updates order only for LRU
    }                                                                           // end linked

    static Cache lfu(int cap) {                                                 // reuse the Lfu class from above, inlined small
        Map<Integer, Integer> f = new HashMap<>(); Map<Integer, Long> age = new HashMap<>(); long[] clock = {0}; // counts and last-touch time
        TreeSet<Integer> order = new TreeSet<>((a, b) -> f.get(a).equals(f.get(b)) ? Long.compare(age.get(a), age.get(b)) : Integer.compare(f.get(a), f.get(b))); // least count, then oldest
        return k -> {                                                           // one access
            boolean hit = f.containsKey(k);                                     // present?
            if (hit) order.remove(k); else if (f.size() == cap) { int v = order.pollFirst(); f.remove(v); age.remove(v); } // reposition, or evict the least used
            f.merge(k, 1, Integer::sum); age.put(k, clock[0]++); order.add(k);  // count the use
            return hit;                                                         // result
        };                                                                      // end access
    }                                                                           // end lfu

    public static void main(String[] args) {                                    // one workload, three caches
        Random r = new Random(3);                                               // fixed seed
        List<Integer> trace = new ArrayList<>();                                // the requests
        for (int i = 0; i < 20_000; i++) {                                      // phase 1: hot set 0..999, skewed
            trace.add((int) Math.floor(Math.pow(r.nextDouble(), 3) * 1_000));   // cubing pushes most picks to small ids
            if (i % 2_000 == 1_999) for (int s = 0; s < 300; s++) trace.add(100_000 + i + s); // a one-off scan of 300 new keys
        }                                                                       // end phase 1
        int phase2 = trace.size();                                              // where the shift starts
        for (int i = 0; i < 20_000; i++) trace.add(5_000 + (int) Math.floor(Math.pow(r.nextDouble(), 3) * 1_000)); // phase 2: new hot set
        for (String name : new String[]{"LRU", "LFU", "FIFO"}) {                // each policy
            Cache c = name.equals("LRU") ? linked(100, true) : name.equals("FIFO") ? linked(100, false) : lfu(100); // build it
            int h1 = 0, h2 = 0;                                                 // hits per phase
            for (int i = 0; i < trace.size(); i++) if (c.access(trace.get(i))) { if (i < phase2) h1++; else h2++; } // replay
            System.out.printf("%-4s phase 1 (scans) %.1f%%   phase 2 (shifted hot set) %.1f%%%n", name, 100.0 * h1 / phase2, 100.0 * h2 / (trace.size() - phase2)); // ratios
        }                                                                       // end policies
    }                                                                           // end main
}                                                                               // end class
```

```text
LRU  phase 1 (scans) 27.3%   phase 2 (shifted hot set) 31.9%
LFU  phase 1 (scans) 34.0%   phase 2 (shifted hot set) 1.1%
FIFO phase 1 (scans) 24.9%   phase 2 (shifted hot set) 29.0%
```

**Reading the result:** each scan pushes the hot keys out of LRU and FIFO (27.3% and 24.9% hits in phase 1), while LFU keeps them (34.0%) because one-off keys have a count of 1. But in phase 2, LFU collapses to 1.1%: the old hot keys have huge counts and squat in the cache long after nobody wants them, while LRU and FIFO adapt within a few hundred requests. That's why real LFU implementations **decay** counts over time (Redis halves-and-decays its small logarithmic counters, `lfu-decay-time 1` minute by default) and why many caches use hybrids (Caffeine's W-TinyLFU, ARC, segmented LRU) that combine recency and frequency.

| Policy | Evicts | Best for | Weak against |
|---|---|---|---|
| LRU | Least recently used | Most workloads; recency predicts reuse | Scans flush hot items |
| LFU | Least frequently used | Stable popularity, scans | Shifts in popularity (without decay) |
| FIFO | Oldest inserted | Simplicity | Evicts hot items just because they're old |
| Random | Any | Uniform access; no bookkeeping | Skewed access |
| TTL-based (`volatile-ttl`) | Soonest to expire | Data with known freshness | Popularity ignored |

## 9. Hit-ratio math: why 99% is ten times better than 90%
> **In one line:** what reaches the database is the miss ratio, so going from 90% to 99% hits cuts database load by 10×, and the average latency is dominated by the misses.
>
> **Picture:** a leaky bucket: a 10% hole and a 1% hole sound similar, but one drains ten times faster.

Two formulas:
- **Average latency** = hit ratio × hit time + miss ratio × miss time.
- **Database load** = requests per second × miss ratio.

```java
public class HitRatio {                                                         // latency and database load vs hit ratio
    public static void main(String[] args) {                                    // 50,000 req/s, 1 ms hit, 20 ms miss
        double qps = 50_000, hit = 1.0, miss = 20.0;                            // assumptions (stated, not measured)
        System.out.println("hit ratio | avg latency | DB queries/s");          // header
        for (double h : new double[]{0.50, 0.80, 0.90, 0.95, 0.99, 0.999}) {    // each hit ratio
            System.out.printf("%8.1f%% | %8.2f ms | %,12.0f%n", h * 100, h * hit + (1 - h) * miss, qps * (1 - h)); // the two formulas
        }                                                                       // end ratios
        double cdnHit = 0.95, egressGbps = 40;                                  // a CDN in front of 40 Gbps of images
        System.out.printf("CDN at %.0f%% byte hit ratio: origin serves %.1f of %.0f Gbps%n", cdnHit * 100, egressGbps * (1 - cdnHit), egressGbps); // origin offload
    }                                                                           // end main
}                                                                               // end class
```

```text
hit ratio | avg latency | DB queries/s
    50.0% |    10.50 ms |       25,000
    80.0% |     4.80 ms |       10,000
    90.0% |     2.90 ms |        5,000
    95.0% |     1.95 ms |        2,500
    99.0% |     1.19 ms |          500
    99.9% |     1.02 ms |           50
CDN at 95% byte hit ratio: origin serves 2.0 of 40 Gbps
```

Lessons:
- **The database must survive the misses**, and at 90% that's 5,000 queries per second; at 99% it's 500. When someone proposes "the cache will handle it", ask what happens to the database **when the cache is empty** (after a restart or a failover): it gets 100% of 50,000 queries per second. That's the cache avalanche, and why you warm caches and protect the database (section 11).
- Latency improvements flatten: from 99% to 99.9% saves only 0.17 ms on average, but still cuts database load by another 10×.

## 10. CDNs: caching near the user
> **In one line:** a CDN is a worldwide network of caches that serve your static files (and sometimes pages) from a server near each user, controlled by HTTP headers and invalidated by versioned URLs or purges.
>
> **Picture:** a bakery chain with a small shop in every neighbourhood, restocked from the central bakery only when a shop runs out.

How it works (pull CDN, the common kind): the user's request goes to the nearest edge server (chosen by DNS or anycast). On a hit, the edge returns the file immediately (~10–50 ms away instead of ~150 ms across an ocean). On a miss, the edge fetches it from your **origin** (often via a regional "origin shield" cache, so 200 edges don't all miss to your origin separately), stores it, and serves it.

**Push CDN:** you upload files to the CDN ahead of time. Useful for large, predictable content (software releases, video segments); pull is simpler for everything else.

**Controlling it with HTTP headers** (Backend Day 6 covered them in depth):

| Header | Meaning |
|---|---|
| `Cache-Control: public, max-age=31536000, immutable` | Cache for a year everywhere; use for versioned files like `app.3f9c1.js`. |
| `Cache-Control: public, max-age=60, s-maxage=300` | Browsers cache 60 s; shared caches (CDN) 300 s. |
| `Cache-Control: max-age=600, stale-while-revalidate=30` | Fresh for 600 s, then may be served stale for 30 s more while refreshed in the background (RFC 5861). |
| `Cache-Control: private, no-store` | Personal or sensitive: never store in shared caches (or anywhere, with `no-store`). |
| `ETag` / `Last-Modified` | Let caches revalidate cheaply (304 Not Modified). |
| `Vary: Accept-Encoding` | The cache key includes the header, so gzip and brotli versions are stored separately. |

**Invalidation:** prefer **versioned file names** (a new deploy references `app.7d2e1.js`, so nothing needs purging and old pages keep working); use **purge** (an API call telling edges to drop a path) for content that must change at the same URL. Purges take time to reach every edge and some CDNs limit or charge for them.

**What not to put on a CDN with a public cache:** anything personal (a user's account page). A misconfigured `Cache-Control: public` on a personal page can show one user's data to another, a real and repeated class of incident.

## 11. Cache stampede, and four ways to stop it
> **In one line:** when a hot key expires, every request that arrives before it's refilled misses and hits the database; coalescing, serving stale, refreshing early and jittering TTLs keep the database safe.
>
> **Picture:** a shop's bread shelf empties and the whole queue runs to the bakery at once, instead of one assistant fetching a tray while everyone waits a moment.

The simulation: a hot key gets one request every millisecond. Its value lives 10 seconds and expires at t = 10,000 ms, and rebuilding it (a slow database query) takes 200 ms. Strategies:
- **No protection:** every request that misses starts its own rebuild.
- **Single flight (request coalescing / per-key lock):** the first miss rebuilds; others wait for that result.
- **Stale-while-revalidate:** serve the expired value and let one background rebuild refresh it.
- **Probabilistic early expiration (XFetch):** each request, before expiry, rebuilds early with a probability that rises as expiry approaches: rebuild if `now − delta × beta × ln(random) ≥ expiry`, where delta is the rebuild time and beta ≥ 1 (1 is the default).

```java
import java.util.*;                                                             // Random

public class Stampede {                                                         // one hot key, one request per ms, a 200 ms rebuild
    static String run(String mode) {                                            // simulate 10,300 ms
        Random rnd = new Random(11);                                            // fixed seed for XFetch
        long expiry = 10_000, rebuild = 200, firstRebuild = -1, readyAt = -1;   // key expiry, rebuild time, first rebuild start, rebuild in progress
        int dbCalls = 0, waited = 0, stale = 0; long maxWait = 0;               // results
        for (long t = 0; t < 10_300; t++) {                                     // one request per millisecond
            if (readyAt >= 0 && t >= readyAt) { expiry = readyAt + 10_000; readyAt = -1; } // a rebuild finished: fresh for 10 s
            boolean fresh = t < expiry;                                         // is the cached value valid?
            if (mode.equals("XFetch") && fresh && readyAt < 0 && t - rebuild * 1.0 * Math.log(rnd.nextDouble()) >= expiry) { dbCalls++; readyAt = t + rebuild; firstRebuild = t; } // early refresh, served fresh meanwhile
            if (fresh) continue;                                                // hit
            switch (mode) {                                                     // a miss
                case "no protection" -> { dbCalls++; waited++; maxWait = Math.max(maxWait, rebuild); if (readyAt < 0 || t + rebuild < readyAt) readyAt = t + rebuild; } // everyone rebuilds
                case "single flight" -> { if (readyAt < 0) { dbCalls++; readyAt = t + rebuild; } waited++; maxWait = Math.max(maxWait, readyAt - t); } // one rebuild, others wait for it
                default -> { if (readyAt < 0) { dbCalls++; readyAt = t + rebuild; } stale++; } // serve the old value now, refresh in the background
            }                                                                   // end switch
        }                                                                       // end requests
        return String.format("%-22s rebuilds %3d, requests that waited %3d (max %3d ms), served stale %3d", mode, dbCalls, waited, maxWait, stale) + (firstRebuild >= 0 ? " (refreshed at t=" + firstRebuild + " ms)" : ""); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        for (String m : new String[]{"no protection", "single flight", "stale-while-revalidate", "XFetch"}) System.out.println(run(m)); // four strategies
    }                                                                           // end main
}                                                                               // end class
```

```text
no protection          rebuilds 200, requests that waited 200 (max 200 ms), served stale   0
single flight          rebuilds   1, requests that waited 200 (max 200 ms), served stale   0
stale-while-revalidate rebuilds   1, requests that waited   0 (max   0 ms), served stale 200
XFetch                 rebuilds   1, requests that waited   0 (max   0 ms), served stale   0 (refreshed at t=8742 ms)
```

**Reading the result:**
- **No protection:** 200 requests miss during the 200 ms rebuild, and each runs the same expensive query. On a truly hot key (thousands per second), that's thousands of identical queries at once: the database falls over, rebuilds slow down further, and more requests pile in.
- **Single flight:** one query; the 200 requests wait (up to 200 ms). Implement it with a per-key lock or a map of in-flight futures (`ConcurrentHashMap.computeIfAbsent(key, k -> CompletableFuture...)`) inside one server, and with a short-lived distributed lock (`SET key NX PX`) or leases across servers.
- **Stale-while-revalidate:** one query and **nobody waits**: users see data up to 200 ms older than the expiry. Usually the best choice when slight staleness is fine.
- **XFetch:** one query, started *before* expiry, so the value never expires and nobody waits or sees stale data. How early? With r requests per ms and a rebuild of δ ms, the first early refresh comes on average about **δ × (ln(r × δ) + 0.58)** before expiry: here 200 × (ln 200 + 0.58) ≈ 1,175 ms. This run refreshed at t = 8,742 ms, 1,258 ms early (the moment is random). The cost is a value that lives about 12% less than its TTL here. If the TTL were shorter than that lead time, XFetch would refresh almost continuously, so keep TTLs much longer than the rebuild time (or raise beta only when rebuilds are rare and slow).

**Mass expiry (avalanche) and TTL jitter.** If you warm 10,000 keys at the same moment with the same TTL, they all expire in the same second, an hour later. Add random **jitter** to TTLs:

```java
import java.util.*;                                                             // Random

public class TtlJitter {                                                        // expirations per second with and without jitter
    static int busiestSecond(double jitter, long seed) {                        // 10,000 keys cached at t = 0, TTL 3,600 s
        Random r = new Random(seed);                                            // fixed seed
        int[] perSecond = new int[5_000];                                       // expirations in each second
        for (int k = 0; k < 10_000; k++) {                                      // each key
            double ttl = 3_600 * (1 + jitter * (2 * r.nextDouble() - 1));       // TTL ± jitter
            perSecond[(int) ttl]++;                                             // which second it expires in
        }                                                                       // end keys
        return Arrays.stream(perSecond).max().getAsInt();                       // the worst second
    }                                                                           // end busiestSecond

    public static void main(String[] args) {                                    // compare jitter levels
        for (double j : new double[]{0, 0.01, 0.10}) System.out.printf("jitter ±%.0f%%: busiest second has %,d expirations%n", j * 100, busiestSecond(j, 5)); // three settings
    }                                                                           // end main
}                                                                               // end class
```

```text
jitter ±0%: busiest second has 10,000 expirations
jitter ±1%: busiest second has 164 expirations
jitter ±10%: busiest second has 28 expirations
```

With ±10% jitter the 10,000 expirations spread over 720 seconds, so the worst second has a few dozen instead of all 10,000.

## 12. Distributed caches: sharding, hot keys, penetration and failure
> **In one line:** a cache cluster spreads keys over nodes with consistent hashing; the problems to plan for are hot keys, keys that don't exist, big values and the cluster itself failing.
>
> **Picture:** a chain of lockers across several rooms: each key has its room, but one superstar's locker gets a queue, and people keep asking for lockers that don't exist.

**Redis vs Memcached** (the two common choices):

| | Redis | Memcached |
|---|---|---|
| Data types | Strings, hashes, lists, sets, sorted sets, streams, ... | Strings (blobs) only |
| Persistence and replication | Optional snapshots/AOF; replicas; Redis Cluster shards keys | None; purely a cache; client-side sharding |
| Threads | Mostly single-threaded command execution (I/O threads optional) | Multi-threaded |
| Use when | You need data structures (leaderboards, counters, rate limiters, queues) or replication | You need a simple, very fast blob cache |

**Sharding:** keys are spread across nodes, by client-side consistent hashing or by Redis Cluster's 16,384 hash slots. Adding a node moves only a fraction of keys (Day 4).

**Hot keys:** one key (a celebrity's profile, a flash-sale product) can receive more requests than one cache node can serve. Fixes:
- **A small in-process cache** (L1) in each app server for that key, with a TTL of a second or two: absorbs most reads locally.
- **Replicate the key:** store copies as `product:42#0` … `product:42#9` on different nodes and read a random one; writes update all copies.
- **Read replicas** of the cache node.

**Cache penetration** (requests for keys that don't exist, often from bugs or attackers): every request misses and hits the database. Fixes: **negative caching** (cache "not found" with a short TTL), and a **Bloom filter** of keys that exist (it can say "definitely not present" without a lookup); also validate ids before querying.

**Big values:** a 5 MB value blocks a single-threaded Redis while it's sent and fills the network. Keep cached values small (compress, cache only the fields needed, split big collections).

**When the cache fails:** cache-aside degrades to the database, which then gets 100% of reads (section 9). Protect it: limit concurrent database queries (a bulkhead), shed low-priority traffic, use circuit breakers (Day 9), warm a new cache from a snapshot or by replaying popular keys before sending full traffic, and replicate the cache so a node failure isn't a full cold start.

## 13. What to cache, and how to name it
> **In one line:** cache data that's read often, expensive to compute and tolerant of slight staleness; key it by everything that changes the answer.
>
> **Picture:** a recipe card file: you only write cards for dishes you cook often, and each card's title says exactly which version it is.

Good candidates: user profiles, product pages, session data, computed feeds, rendered HTML fragments, results of expensive aggregations, configuration, permission checks with short TTLs.

Poor candidates: data that changes on almost every read (a live stock price for trading), data that must be exactly right (an account balance being debited: read it from the database inside the transaction), huge objects that are rarely re-read, personal data in shared caches without the user id in the key.

Key design:
- **Include everything that changes the result:** `feed:user:42:page:1:lang:en`. Missing a dimension serves the wrong answer to someone.
- **Version keys** when the format changes (`v2:user:42`), so a deploy doesn't read objects in the old format.
- **Namespace** by service and type, to avoid collisions and allow bulk invalidation by prefix (or by bumping a namespace version).

## 14. Common mistakes
> **In one line:** the caching slips that cause stale data, outages and data leaks.
>
> **Picture:** a list of kitchen accidents pinned by the stove.

1. **No TTL.** A missed invalidation leaves wrong data forever. Every entry gets a TTL as a safety net.
2. **Updating the cache on write instead of deleting.** Two concurrent writers can leave the older value in the cache permanently.
3. **Ignoring the stale-set race.** Even delete-on-write can resurrect an old value; use short TTLs, leases or versions where it matters.
4. **Designing as if the cache never fails.** A cold or failed cache sends 100% of reads to the database; size and protect for that.
5. **No stampede protection on hot keys.** One expiry becomes thousands of identical queries.
6. **Same TTL for everything warmed at once.** Mass expiry an hour later; add jitter.
7. **Caching personal data publicly.** A `public` CDN header on an account page leaks one user's data to another.
8. **Cache keys missing a dimension** (language, user, page, version): users see each other's or the wrong results.
9. **Write-back for data that must not be lost.** A cache crash loses every unflushed write.
10. **Caching huge values.** Network and single-threaded servers choke; cache what's needed.
11. **No negative caching.** Requests for missing ids (bugs, scrapers, attacks) always reach the database.
12. **Treating the cache as the source of truth.** Without persistence and replication guarantees, it's a copy that can vanish.
13. **In-process caches with long TTLs across many servers.** Each server shows a different version for a long time.

## 15. Every-corner checklist
> **In one line:** tick these before you say "and we'll add a cache".
>
> **Picture:** a pilot's checklist for the cache, read before take-off.

- [ ] Which data, at which layer (browser, CDN, reverse proxy, in-process, distributed), and why.
- [ ] Read strategy (cache-aside / read-through) and write strategy (delete on write, write-through, write-around, write-back) with reasons.
- [ ] TTL on every entry, chosen from the staleness the business accepts; jitter for entries created together.
- [ ] Invalidation path: delete on write, events/CDC, or versioned keys; the stale-set race considered.
- [ ] Eviction policy and memory size (hot set estimate, Day 1); Redis `maxmemory` and `maxmemory-policy` set (the default is `noeviction`, which rejects writes when full).
- [ ] Hit ratio target, and database capacity for the misses **and** for a cold cache.
- [ ] Stampede protection on hot keys: single flight, stale-while-revalidate or early refresh.
- [ ] Hot keys: local L1 cache or key replication.
- [ ] Penetration: negative caching, Bloom filter, input validation.
- [ ] Cache failure: fall back safely, limit concurrent DB queries, warm-up plan, replication.
- [ ] CDN: cache headers per content type, versioned static files, nothing personal in shared caches, purge plan.
- [ ] Keys include every dimension that changes the answer; versioned format; namespaced.
- [ ] Metrics: hit ratio, evictions, memory, latency, hot keys.

## 16. Interview questions with answers
> **In one line:** short spoken answers to the caching questions interviewers ask most.
>
> **Picture:** the answers you'd give a colleague at the whiteboard.

1. **What is cache-aside?** The app reads the cache; on a miss it reads the database and fills the cache with a TTL; on writes it updates the database and deletes the cache entry. Simple, caches only what's read, and survives cache failure.
2. **Write-through vs write-back?** Write-through writes cache and database synchronously: always fresh, slower writes. Write-back writes the cache and flushes later in batches: fast and coalesces writes, but loses unflushed data if the cache fails.
3. **When would you use write-around?** For data written often but read rarely (logs, bulk imports), so writes don't fill the cache with data nobody reads.
4. **Why delete the cache entry on write instead of updating it?** Concurrent writers can apply cache updates out of order and leave the older value; deleting forces the next read to load the current value.
5. **Describe the stale-set race and a fix.** A reader misses and reads the old value; a writer updates the DB and deletes the key; the reader then sets the old value. Fixes: leases (a delete invalidates the reader's token), versions, short TTLs, delayed double delete.
6. **How does an LRU cache get O(1) operations?** A hash map from key to a node in a doubly linked list ordered by recency: lookup via the map, move-to-front and evict-from-tail in O(1).
7. **LRU vs LFU?** LRU evicts the least recently used and adapts quickly but is flushed by scans; LFU evicts the least frequently used and resists scans but adapts slowly to shifts unless counts decay.
8. **What eviction policy does Redis use by default?** `noeviction`: when `maxmemory` is reached, writes that need memory fail. For a cache you usually set `allkeys-lru` or `allkeys-lfu`. Redis's LRU is approximate, sampling 5 keys by default.
9. **What is a cache stampede and how do you prevent it?** A hot key expires and many requests miss at once, overloading the database. Prevent with single flight (per-key lock / in-flight futures), stale-while-revalidate, probabilistic early refresh (XFetch) and TTL jitter.
10. **What is cache penetration?** Requests for keys that don't exist always miss and hit the database. Use negative caching with a short TTL, a Bloom filter of existing keys, and input validation.
11. **How do you handle a hot key?** A local in-process cache with a short TTL, replicating the key across nodes with suffixes, or read replicas.
12. **What does a CDN do, and how do you invalidate it?** It caches content at edges near users; invalidate by versioned file names (preferred) or purge APIs; control with Cache-Control headers.
13. **How does hit ratio affect the database?** Database load = traffic × miss ratio; 90% → 99% cuts it 10×. Plan for the cold-cache case when the miss ratio is 100%.
14. **Redis or Memcached?** Redis for data structures, replication, persistence and clustering; Memcached for a simple, multi-threaded blob cache.

## 17. Scenario-based questions
> **In one line:** real caching incidents and design moments, with what to check and what to change.
>
> **Picture:** case files from a detective's drawer, each with the clue that cracked it.

1. **After a deploy, the database CPU hits 100% and the site slows for 10 minutes, then recovers.** The deploy restarted in-process caches (or flushed Redis), so everything missed at once. Warm caches before taking traffic (replay popular keys), roll deploys gradually, keep the distributed cache separate from app restarts, and limit concurrent database queries.
2. **Every day at about 10:00 the database spikes for a few seconds.** A batch job warms many keys at 09:00 with a 1-hour TTL, so they all expire together. Add TTL jitter (±10%), or refresh in the background before expiry.
3. **A product page shows the old price for up to an hour after a price change.** Invalidation isn't reaching the cache (a write path that skips the delete, or a different key format), and the TTL is an hour. Find the write path, delete on every write, use the same key builder everywhere, and shorten the TTL for prices.
4. **Users occasionally see another user's account page.** A shared cache (CDN or reverse proxy) stored a personal response: `Cache-Control: public`, or a cache key missing the user. Mark personal responses `private, no-store`, add `Vary` or the user id to keys only where appropriate, and purge immediately.
5. **A celebrity posts and one Redis node hits 100% CPU while the others idle.** A hot key. Add a short-TTL in-process cache for that key in the app servers, or replicate it across nodes (`post:99#0..9`); consider read replicas.
6. **A scraper requests millions of random product ids; the database is overwhelmed though the hit ratio was 98% yesterday.** Cache penetration: none of those ids exist, so every request misses. Validate ids, cache "not found" for a short TTL, add a Bloom filter of existing ids, and rate-limit the client (Day 7).
7. **The Redis cluster went down; the whole site went down with it.** Reads fell through to a database sized only for the misses. Make the app degrade gracefully: limit concurrent DB queries, serve stale or partial data, shed low-priority traffic, use a circuit breaker, and run Redis with replicas and automatic failover.
8. **A team proposes write-back caching for order records to speed up checkout.** Unflushed writes are lost if the cache fails: lost orders and money. Keep orders write-through to the database (or a durable log); use write-back only for data where losing a few seconds is acceptable (view counts).
9. **Redis starts returning "OOM command not allowed when used memory > 'maxmemory'".** The policy is `noeviction` (the default) and memory is full. For a pure cache set `maxmemory-policy allkeys-lru` (or `allkeys-lfu`); check for keys without TTLs and for big values.
10. **The hit ratio dropped from 95% to 60% overnight with no deploy.** Traffic pattern changed (a crawler scanning, a new feature reading new keys) or the cache shrank (a node lost, memory limit lowered, more evictions). Check evictions, memory, key patterns of misses and node health; LFU or a scan-resistant policy helps against crawlers.
11. **The interviewer asks: "Your feed cache uses cache-aside. What happens when a hot user's feed expires?"** A stampede on that key. Use stale-while-revalidate (serve the old feed while one worker rebuilds it), or refresh feeds proactively when new posts arrive.
12. **A new JavaScript bundle is deployed, but some users get a broken page for hours.** The HTML references `app.js` (same name) and the CDN or browsers kept the old file. Use content-hashed file names (`app.7d2e1.js`) with long TTLs and short TTLs on the HTML that references them.
13. **After moving sessions to Redis, logins sometimes "forget" the user for one request.** A replica read lagging behind the primary right after login (read-your-writes violation), or a client reading from a different shard after resharding. Read sessions from the primary (or wait for replication), and check key routing.
14. **Each of 50 app servers caches the exchange-rate table in memory for 24 hours; after an update, totals differ between servers.** In-process caches with a long TTL and no invalidation. Shorten the TTL, push invalidations (pub/sub), or keep a version number in a shared store that servers check cheaply.

## 18. Practice tasks
> **In one line:** short exercises to do before the practice set.
>
> **Picture:** sharpening the knife before cooking.

1. Write the cache-aside read and write in pseudocode from memory, then explain why the write deletes.
2. Run the LRU trace by hand for capacity 2: `put 1, put 2, get 1, put 3, get 2, get 3, put 4, get 1`.
3. Run the same trace through LFU (ties broken by oldest) and compare the victims.
4. Compute average latency and DB load at 97% hits, 2 ms hits, 30 ms misses, 80,000 req/s.
5. Choose cache headers for: a versioned CSS file, a public product page that may be 5 minutes stale, a user's order history.
6. Design stampede protection for a key read 20,000 times per second that takes 500 ms to rebuild. Which strategy and why?
7. Do the full set in [day-03-practice-problems.md](day-03-practice-problems.md).

## 19. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the label on the spice rack.

- **Layers:** browser → CDN → reverse proxy → in-process → distributed (Redis/Memcached) → DB buffer pool. Closer = faster, harder to invalidate.
- **Cache-aside:** read cache → miss → DB → set with TTL; write DB → delete key. Default choice.
- **Write-through** (fresh, slower writes), **write-around** (no pollution, miss after write), **write-back** (fast, coalesces, **can lose data**).
- **Correctness:** TTL on everything; delete on write; stale-set race → leases/versions/short TTL; versioned keys for immutable data.
- **LRU:** map + doubly linked list, O(1); flushed by scans. **LFU:** count buckets + min count, O(1); scan-resistant, slow to adapt without decay. Redis default policy `noeviction`; LRU approximated with 5 samples.
- **Hit ratio:** DB load = QPS × (1 − h); 90% → 99% = 10× less DB load; plan for a cold cache.
- **CDN:** edges near users; pull vs push; `Cache-Control` (`max-age`, `s-maxage`, `stale-while-revalidate`, `private`/`no-store`); versioned file names over purges.
- **Stampede:** single flight, stale-while-revalidate, XFetch (rebuild if now − δ·β·ln(rand) ≥ expiry), TTL jitter.
- **Distributed problems:** hot keys (L1 cache, replicate key), penetration (negative cache, Bloom filter), big values, cache failure (protect the DB, warm up, replicate).
- **Keys:** include every dimension that changes the answer; version; namespace.

---

**Next:** [Day 3 practice](day-03-practice-problems.md), then [Day 4: Databases at scale](day-04-databases-at-scale.md).
