# System Design Day 49: A Distributed Cache (a Memcached/Redis-style layer in front of a database: sizing it for 2 M reads/s, a hot key expiring under 5,000 reads/s with and without single-flight, XFetch and stale-while-revalidate, five cache-aside write orders raced 100,000 times, four eviction policies on a Zipf trace with a scan, and an in-process near cache timed under 8 threads)

**Goal:**
- Design a shared cache that sits in front of a database and absorbs most of the reads: how big it must be, how keys are spread over nodes, how values stay correct after writes, and what happens when a hot key expires or a node dies.
- Know the five choices that matter: **where the cache sits** (cache-aside, read-through, write-through, write-behind; plus a near cache in each app), **how keys map to nodes** (consistent hashing), **how writes invalidate** (delete after the DB write, versions, a change stream), **how a miss is filled** (one loader per key, early refresh, serving stale), and **what gets evicted** (LRU, LFU, TTLs with jitter).
- Ready for: "Design a distributed cache", "Design Memcached", "How do you keep the cache and the DB consistent?", "What is a cache stampede?", "What happens with a hot key?", "LRU or LFU?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The traffic, the timings of readers and writers, and the node sizes are assumptions, and the stampede and race programs are simulations (a model of time, not real threads or a real cache). No Redis, Memcached or database was run; what I say about them is "as I know it" and marked so.
- Four programs print the same output every run (seeded): `CacheEstimates`, `Stampede`, `StaleRace` and `EvictionHitRate`. Each gave the same md5 on 3 runs.
- `NearCacheTimed` is timed; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Three things a run showed me:**
  - **Protecting a hot key turns 6,000 database loads into 6.** A key read 5,000 times a second, with a 10 s TTL and a 200 ms load, caused 6,000 loads in 60 s with no protection (up to 1,000 at once). One loader per key (single-flight) cut that to 6; stale-while-revalidate also made 6, and only the 1,000 cold-start readers had to wait.
  - **The order of the two writes matters, but neither order is safe on its own.** In a deliberately racy model (a reader stalls up to 300 ms between reading the DB and filling the cache), "write DB, then delete the cache" left a stale value in 42.81% of the racing runs and "delete, then write DB" in 53.86%. A versioned set left none.
  - **LFU beat LRU on a stable Zipf trace, and FIFO and random tied.** With 1,000 slots: LFU 41.97%, LRU 32.08%, FIFO 28.69%, random 28.68%. The FIFO/random tie also showed at 10,000 slots (52.75% each).
- Builds on system design [Day 3](day-03-caching.md) (caching basics), [Day 24](day-24-distributed-key-value-store.md) (a key-value store), [Day 48](day-48-full-text-search-engine.md) (the slowest of N calls); low-level design [Day 49](../low-level-design/day-49-consistent-hash-ring.md) (the consistent hash ring); backend [Day 52](../backend/day-52-completablefuture-async-composition.md) (futures, used for single-flight).

---

## 1. The problem
> **In one line:** the database can serve only a fraction of the reads, so a fleet of memory servers keeps copies of hot values, and the hard part is keeping them right and keeping the database safe when they miss.
>
> **Picture:** a busy restaurant kitchen with a pass counter. Cooks put the popular dishes on the counter so waiters grab them without asking the chef. If the counter empties at once, every waiter shouts at the chef together.

- **Reads:** get(key) about 2,000,000 times a second at peak (assumed), mostly for a small hot set.
- **Writes:** the database changes about 50,000 times a second; the cache must not keep serving the old value for long.
- **Promise:** a miss is slower but correct; the cache is a copy, so losing it loses speed, not data.

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the labels on the kitchen counter.

| Term | Meaning |
|---|---|
| Hit / miss / hit rate | found in the cache / not found / hits ÷ reads |
| Cache-aside | the app reads the cache, on a miss reads the DB and fills the cache; on a write it updates the DB and deletes the key |
| Read-through / write-through | the cache itself loads from the DB on a miss / writes the DB on each write |
| Write-behind (write-back) | the cache acknowledges a write and writes the DB later, in batches |
| TTL | time to live: the entry expires after this long |
| Eviction | removing entries when memory is full (LRU, LFU, FIFO, random) |
| Stampede (thundering herd, dog-pile) | many readers miss the same key at once and all load it from the DB |
| Single-flight | only one load per key runs; the other readers wait for its result |
| Stale-while-revalidate | serve the expired value and refresh it in the background |
| XFetch (probabilistic early expiry) | each reader may refresh a little before expiry, more likely the closer it is |
| Jitter | a random spread added to TTLs so keys don't all expire together |
| Hot key | one key with far more reads than a node can serve |
| Near cache (L1) | a small cache inside each app process, in front of the shared cache (L2) |
| Consistent hashing | key → point on a ring → the next node clockwise; adding a node moves about 1/N of the keys |

## 3. Step 1: requirements
> **In one line:** agree on the numbers and on how stale is acceptable.
>
> **Picture:** the restaurant asks how many covers a night and how long a dish may sit on the counter.

**Functional:**
- get, set with TTL, delete; maybe multi-get for a page that needs 50 keys.
- Invalidate after a DB write.
- Counters and simple structures (as Redis offers, as I know it) are a plus, not the core.

**Non-functional (assumed):**
- p99 get under 1–2 ms inside the data centre.
- Hit rate of 98% or more on the hot set (section 4 shows why 95% isn't enough).
- Staleness after a write: normally milliseconds; worst case bounded by the TTL.
- Survive a node failure without overloading the DB.

**Out of scope:** the cache as the primary store of data (that is Day 24's key-value store).

## 4. Step 2: estimates
> **In one line:** the miss rate sizes the database; memory and operations size the cache.
>
> **Picture:** counting dishes before ordering counter space.

```java
public class CacheEstimates {                                                   // sizing a distributed cache in front of a database (all inputs are assumptions)
    public static void main(String[] a) {
        double readQps = 2_000_000, writeQps = 50_000, hit = 0.98, valueBytes = 1_000, overhead = 80;   // 1 KB values, ~80 B per entry for key and metadata
        double keys = 500e6, hotShare = 0.2;                                    // 500 M objects; the hottest 20% get most reads
        System.out.printf("reads %,.0f/s at %.0f%% hits -> %,.0f/s reach the database; at 95%% it would be %,.0f/s (2.5x)%n", readQps, hit * 100, readQps * (1 - hit), readQps * 0.05);
        double hotBytes = keys * hotShare * (valueBytes + overhead), allBytes = keys * (valueBytes + overhead);
        System.out.printf("memory: hot 20%% = %.0f GB, everything = %.0f GB%n", hotBytes / 1e9, allBytes / 1e9);
        double perNodeGb = 64 * 0.75, perNodeOps = 200_000;                    // 64 GB nodes kept 75% full; ~200k ops/s per node
        double byMem = Math.ceil(hotBytes / 1e9 / perNodeGb), byOps = Math.ceil((readQps + writeQps) / perNodeOps);
        System.out.printf("nodes: %.0f by memory, %.0f by operations -> %.0f, x2 for a replica = %.0f%n", byMem, byOps, Math.max(byMem, byOps), 2 * Math.max(byMem, byOps));
        double netBytes = readQps * hit * (valueBytes + 100);
        System.out.printf("network out: %,.1f GB/s across the cluster (%,.0f MB/s per node at %.0f nodes)%n", netBytes / 1e9, netBytes / 1e6 / Math.max(byMem, byOps), Math.max(byMem, byOps));
        double hotKeyQps = readQps * 0.01;                                      // one viral item gets 1% of all reads
        System.out.printf("one hot key at 1%% of reads: %,.0f reads/s on one node (%.0f%% of its capacity)%n", hotKeyQps, 100 * hotKeyQps / perNodeOps);
        System.out.printf("losing 1 of %.0f nodes without replicas: %.1f%% of keys miss -> about %,.0f extra database reads/s until it warms%n", Math.max(byMem, byOps), 100 / Math.max(byMem, byOps), readQps * hit / Math.max(byMem, byOps));
    }
}
```

Real output (JDK 21):

```text
reads 2,000,000/s at 98% hits -> 40,000/s reach the database; at 95% it would be 100,000/s (2.5x)
memory: hot 20% = 108 GB, everything = 540 GB
nodes: 3 by memory, 11 by operations -> 11, x2 for a replica = 22
network out: 2.2 GB/s across the cluster (196 MB/s per node at 11 nodes)
one hot key at 1% of reads: 20,000 reads/s on one node (10% of its capacity)
losing 1 of 11 nodes without replicas: 9.1% of keys miss -> about 178,182 extra database reads/s until it warms
```

- **Each point of hit rate counts:** the DB sees 40,000 reads/s at 98% but 100,000/s at 95%. A 3-point fall in hit rate is 2.5× the DB load, which is why a cold or failing cache can take the DB down.
- **Operations, not memory, set the node count here:** 3 nodes would hold the 108 GB hot set, but 11 are needed for 2.05 M ops/s at an assumed 200,000 ops/s per node. With one replica each, 22.
- **Network can be the real limit:** 2.2 GB/s across the cluster, about 196 MB/s per node, which is about 1.6 Gbit/s per node. Check the NIC before the RAM.
- **A hot key lands on one node:** at 1% of reads it is 20,000 reads/s, 10% of that node. A key with 10× more traffic would take the whole node (section 12).
- **A dead node without replicas** means 1/11 = 9.1% of keys miss at once: about 178,182 extra DB reads/s on top of 40,000, more than 5× the normal DB load.

## 5. Step 3: the API
> **In one line:** a tiny interface; the client library does most of the work.
>
> **Picture:** a counter with three slots: take, put, clear.

```text
GET    key                         -> value | miss
SET    key value ttl=600s [ifVersionGreater=v]
DEL    key
MGET   k1 k2 ... k50               -> values (the client groups the keys by node)
```

- The **client library** hashes the key to a node (consistent hashing), keeps connections open, sets short timeouts (a slow cache should look like a miss, not a hang), and does single-flight per key inside the process.
- Keys carry a namespace and a version: `user:v3:42`. Changing the format means bumping `v3`, not flushing the cluster.

## 6. Step 4: the data model
> **In one line:** a hash table in RAM, with an eviction order and an expiry time per entry.
>
> **Picture:** numbered pigeon-holes, each with a use-by sticker.

| Part | Holds | Note |
|---|---|---|
| Entry | key, value bytes, TTL deadline, version, eviction links | about 50–100 B overhead each (80 B assumed in section 4) |
| Hash table | key → entry | resized gradually so one resize doesn't stall reads (as I know Redis does) |
| Eviction order | LRU list, or sampled approximations | Redis approximates LRU/LFU by sampling a few keys, as I know it |
| Expiry | lazy on read, plus a background sweep | expired keys use memory until found |
| Memory slabs | fixed-size chunks by value size | Memcached does this to avoid fragmentation, as I know it |

## 7. Step 5: the high-level design
> **In one line:** apps hash each key to a cache node; misses go to the database; writes go to the database and then invalidate the cache.
>
> **Picture:** many waiters, one counter split into labelled sections, one chef behind it.

```text
 app instance (near cache L1, client library: ring + single-flight + timeouts)
     |  get(k): hash(k) on the ring
     v
 cache nodes  N1  N2  ... N11   (each with a replica; ring with virtual nodes)
     | miss
     v
 database (primary + read replicas) --change stream (CDC)--> invalidator --DEL--> cache nodes
```

1. A read hashes the key to a node and calls GET with a short timeout.
2. On a hit it returns. On a miss, one caller per key (single-flight) reads the DB and SETs the value with a jittered TTL; the others wait for that result.
3. A write updates the DB first, then deletes the key. A change stream from the DB deletes it again, so a lost delete is repaired within seconds.
4. Hot keys are also kept in each app's near cache for a second or two, so they don't all hit one node.

### A dry run with one key

| Time (ms) | Reader R | Writer W | Cache | DB |
|---|---|---|---|---|
| 0 | GET user:42 → miss | | empty | 1 |
| 5 | reads DB → 1 | | empty | 1 |
| 10 | (stalls: GC pause) | writes DB → 2 | empty | 2 |
| 15 | | DEL user:42 | empty | 2 |
| 300 | SET user:42 = 1 | | **1 (stale)** | 2 |

- The delete ran before R's late SET, so the cache now holds 1 until the TTL ends. This is the race section 9 counts.
- **With versions:** R's SET says "version 1, only if newer"; W's write produced version 2 and set it (or a later reader did). The SET of version 1 is refused once version 2 is there.

## 8. Deep dive: a hot key expires (stampede)
> **In one line:** when a popular entry expires, every reader in the next load time misses together; let one of them load it.
>
> **Picture:** the last plate of the popular dish goes, and twenty waiters walk into the kitchen at once.

`Stampede` steps through 60 s in 1 ms steps: 5 reads every millisecond for one key, a 10 s TTL and a 200 ms DB load. Then it counts expiries per second for a million keys written at the same moment.

```java
import java.util.*;
public class Stampede {                                                         // a hot key expires: how many database loads, and how slow are readers? (a 1 ms step simulation)
    public static void main(String[] a) {
        int qps = 5_000, loadMs = 200, ttlMs = 10_000, simMs = 60_000; Random r = new Random(49);
        String[] names = {"no protection", "single-flight (one loader)", "early refresh (XFetch)", "stale-while-revalidate"};
        for (int mode = 0; mode < 4; mode++) {
            long expires = 0, loadingUntil = -1, loads = 0, waits = 0, waitedMs = 0, maxConcurrent = 0; boolean present = false;
            List<Long> inflight = new ArrayList<>();                             // finish times of loads in progress (no protection: one per missing reader)
            for (int t = 0; t < simMs; t++) {
                final int now = t; inflight.removeIf(f -> f <= now);
                if (loadingUntil >= 0 && loadingUntil <= t) { present = true; expires = t + ttlMs; loadingUntil = -1; }
                int arrivals = qps / 1000;
                for (int k = 0; k < arrivals; k++) {
                    boolean fresh = present && t < expires;
                    if (mode == 2 && fresh && loadingUntil < 0) {               // XFetch: refresh early with a probability that rises near expiry
                        double gap = expires - t; if (-loadMs * 1.0 * Math.log(r.nextDouble()) >= gap) { loadingUntil = t + loadMs; loads++; }
                    }
                    if (fresh) continue;
                    if (mode == 3 && present) {                                 // serve the stale value; one background refresh
                        if (loadingUntil < 0) { loadingUntil = t + loadMs; loads++; }
                        continue;
                    }
                    if (mode == 0) { inflight.add((long) t + loadMs); loads++; waits++; waitedMs += loadMs; maxConcurrent = Math.max(maxConcurrent, inflight.size()); if (loadingUntil < 0 || t + loadMs < loadingUntil) loadingUntil = t + loadMs; continue; }
                    if (loadingUntil < 0) { loadingUntil = t + loadMs; loads++; }
                    waits++; waitedMs += loadingUntil - t; maxConcurrent = Math.max(maxConcurrent, 1);
                }
            }
            System.out.printf("%-27s: %,6d database loads in 60 s, most at once %,4d, readers who waited %,6d (avg %.0f ms)%n", names[mode], loads, maxConcurrent, waits, waits == 0 ? 0.0 : waitedMs / (double) waits);
        }
        // TTL jitter: 1,000,000 keys all written at t=0 with a 600 s TTL
        int[] plain = new int[700], jit = new int[700]; Random j = new Random(7);
        for (int k = 0; k < 1_000_000; k++) { plain[600]++; jit[(int) (600 * (0.9 + 0.2 * j.nextDouble()))]++; }
        int pmax = Arrays.stream(plain).max().getAsInt(), jmax = Arrays.stream(jit).max().getAsInt();
        System.out.printf("1,000,000 keys cached at once with a 600 s TTL: peak expiries in one second %,d without jitter, %,d with +/-10%% jitter%n", pmax, jmax);
    }
}
```

Real output (JDK 21):

```text
no protection              :  6,000 database loads in 60 s, most at once 1,000, readers who waited  6,000 (avg 200 ms)
single-flight (one loader) :      6 database loads in 60 s, most at once    1, readers who waited  6,000 (avg 101 ms)
early refresh (XFetch)     :      8 database loads in 60 s, most at once    1, readers who waited  1,000 (avg 101 ms)
stale-while-revalidate     :      6 database loads in 60 s, most at once    1, readers who waited  1,000 (avg 101 ms)
1,000,000 keys cached at once with a 600 s TTL: peak expiries in one second 1,000,000 without jitter, 8,565 with +/-10% jitter
```

- **No protection:** every miss starts its own load, so each expiry sends 1,000 loads at the DB (5 per ms × 200 ms): 6,000 in a minute for one key.
- **Single-flight:** one load per expiry (6 in 60 s); readers still wait, 101 ms on average, half the load time.
- **XFetch:** readers refresh a little before expiry with a rising chance, so after the cold start nobody waits. It made 8 loads instead of 6 because some refreshes came early.
- **Stale-while-revalidate:** serve the old value while one refresh runs; 6 loads, and only the cold start waited. The price is a few hundred ms of stale data per refresh.
- **Jitter:** a million keys cached together with the same 600 s TTL all expired in the same second; with ±10% jitter the worst second had 8,565.

## 9. Deep dive: keeping the cache and the DB consistent
> **In one line:** with cache-aside, a slow reader can put an old value back after the writer's delete; versions or a delayed second delete close the gap.
>
> **Picture:** a waiter carrying a plate made from the old recipe puts it on the counter after the chef cleared it.

`StaleRace` models 100,000 races. In each, a reader misses, reads the DB at a random time in 0–100 ms and fills the cache up to 300 ms later; a writer changes the DB from 1 to 2 and touches the cache within 20 ms of that. A run is stale if the cache ends up holding 1.

```java
import java.util.*;
public class StaleRace {                                                        // cache-aside: a slow reader and a writer interleave; how often is the cache left stale?
    // each run: DB holds 1. A reader misses, reads the DB, and later sets the cache. A writer sets the DB to 2 and then updates the cache.
    // times are random; afterwards the cache is stale if it holds 1 while the DB holds 2.
    public static void main(String[] a) {
        String[] names = {"write DB, then delete cache", "delete cache, then write DB", "write DB, delete, delete again 500 ms later", "write DB, then set cache to new value", "versioned set (only if newer)"};
        int runs = 100_000; Random r = new Random(49);
        for (int mode = 0; mode < 5; mode++) {
            r.setSeed(49); int stale = 0;
            for (int i = 0; i < runs; i++) {
                double readDb = r.nextDouble() * 100, setCache = readDb + r.nextDouble() * 300;   // the reader may stall between reading and setting
                double first = r.nextDouble() * 100, second = first + r.nextDouble() * 20;         // the writer's two steps
                double writeDb = mode == 1 ? second : first, cacheStep = mode == 1 ? first : second;
                int seen = readDb < writeDb ? 1 : 2;                                               // what the reader read from the DB
                List<double[]> ev = new ArrayList<>();                                             // {time, kind}: 0 reader sets, 1 writer's cache step, 2 second delete
                ev.add(new double[]{setCache, 0}); ev.add(new double[]{cacheStep, 1}); if (mode == 2) ev.add(new double[]{second + 500, 2});
                ev.sort(Comparator.comparingDouble(e -> e[0]));
                int cache = 0, ver = 0;                                                            // 0 = empty
                for (double[] e : ev) switch ((int) e[1]) {
                    case 0 -> { if (mode != 4 || seen > ver) { cache = seen; ver = seen; } }
                    case 1 -> { if (mode == 3) { cache = 2; ver = 2; } else if (mode == 4) { cache = 2; ver = 2; } else { cache = 0; } }
                    default -> cache = 0;
                }
                if (cache == 1) stale++;
            }
            System.out.printf("%-44s: stale after %,6d of %,d runs (%.2f%%)%n", names[mode], stale, runs, 100.0 * stale / runs);
        }
    }
}
```

Real output (JDK 21):

```text
write DB, then delete cache                 : stale after 42,811 of 100,000 runs (42.81%)
delete cache, then write DB                 : stale after 53,862 of 100,000 runs (53.86%)
write DB, delete, delete again 500 ms later : stale after      0 of 100,000 runs (0.00%)
write DB, then set cache to new value       : stale after 42,811 of 100,000 runs (42.81%)
versioned set (only if newer)               : stale after      0 of 100,000 runs (0.00%)
```

- **These are not real-world rates.** Every run here is a race by construction, with long stalls; in production most reads don't overlap a write. What carries over is the comparison.
- **Delete-then-write is worse** (53.86% against 42.81%): a reader that misses between the delete and the DB write reads the old value and caches it.
- **Setting the new value instead of deleting** didn't help here (42,811 stale, the same as deleting), because the reader's late SET of the old value still lands last. Setting also costs a write per update even for keys nobody reads.
- **The delayed double delete gave 0 only because the model's 500 ms delay is longer than its longest stall (400 ms).** A real GC pause or network stall can be longer, so it narrows the window; it doesn't close it.
- **The versioned set gave 0:** the cache refuses a value older than the one it holds. It needs a version from the DB (a row version or a change-stream position) and an atomic compare on the cache side (a Lua script in Redis, or Memcached's CAS, as I know them).

## 10. Deep dive: what to evict
> **In one line:** keep what will be read again; frequency wins on a stable skewed load, recency adapts faster to change.
>
> **Picture:** the counter keeps the dishes ordered most, not just the last one ordered.

`EvictionHitRate` sends 2,000,000 requests over 100,000 keys with Zipf(0.9) popularity, plus a batch job that reads 100,000 one-off keys in the middle, through four eviction policies.

```java
import java.util.*;
public class EvictionHitRate {                                                  // hit rate of eviction policies on a Zipf-shaped trace with a burst of one-off keys
    public static void main(String[] a) {
        int N = 100_000, T = 2_000_000; Random r = new Random(49);
        double[] cdf = new double[N]; double z = 0; for (int i = 0; i < N; i++) { z += 1 / Math.pow(i + 1, 0.9); cdf[i] = z; }
        int[] trace = new int[T];
        for (int i = 0; i < T; i++) {
            if (i >= 1_000_000 && i < 1_200_000 && i % 2 == 0) { trace[i] = N + i; continue; }   // a scan: 100,000 one-off keys mixed in (a batch job)
            int k = Arrays.binarySearch(cdf, r.nextDouble() * z); trace[i] = k < 0 ? -k - 1 : k;
        }
        System.out.println("trace: 2,000,000 requests over 100,000 Zipf(0.9) keys, plus 100,000 one-off keys in the middle");
        for (int cap : new int[]{1_000, 10_000}) {
            StringBuilder sb = new StringBuilder();
            for (String p : new String[]{"LRU", "LFU", "FIFO", "random"}) sb.append(String.format(" %s %.2f%%;", p, 100.0 * run(p, cap, trace) / T));
            System.out.printf("cache %,6d (%4.1f%% of keys):%s%n", cap, 100.0 * cap / N, sb);
        }
    }
    static long run(String p, int cap, int[] trace) {
        long hits = 0; Random rr = new Random(1);
        if (p.equals("LRU") || p.equals("FIFO")) {
            boolean access = p.equals("LRU");
            LinkedHashMap<Integer, Boolean> m = new LinkedHashMap<>(cap * 2, 0.75f, access) { protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) { return size() > cap; } };
            for (int k : trace) { if (m.get(k) != null) hits++; else m.put(k, true); }
        } else if (p.equals("LFU")) {
            HashMap<Integer, Integer> cnt = new HashMap<>(); TreeSet<long[]> order = new TreeSet<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); HashMap<Integer, long[]> pos = new HashMap<>(); long tick = 0;
            for (int k : trace) {
                tick++; long[] e = pos.get(k);
                if (e != null) { hits++; order.remove(e); long[] n = {e[0] + 1, tick, k}; order.add(n); pos.put(k, n); continue; }
                if (pos.size() >= cap) { long[] v = order.pollFirst(); pos.remove((int) v[2]); }   // evict the least used (oldest on ties)
                long[] n = {1, tick, k}; order.add(n); pos.put(k, n);
            }
        } else {
            int[] slots = new int[cap]; HashMap<Integer, Integer> where = new HashMap<>(); int used = 0;
            for (int k : trace) {
                if (where.containsKey(k)) { hits++; continue; }
                int s = used < cap ? used++ : rr.nextInt(cap); if (used > cap || where.size() >= cap) where.remove(slots[s]);
                slots[s] = k; where.put(k, s);
            }
        }
        return hits;
    }
}
```

Real output (JDK 21):

```text
trace: 2,000,000 requests over 100,000 Zipf(0.9) keys, plus 100,000 one-off keys in the middle
cache  1,000 ( 1.0% of keys): LRU 32.08%; LFU 41.97%; FIFO 28.69%; random 28.68%;
cache 10,000 (10.0% of keys): LRU 56.65%; LFU 63.24%; FIFO 52.75%; random 52.75%;
```

- **LFU won at both sizes** (41.97% and 63.24%), because popularity doesn't change in this trace and the one-off keys never build up a count. LRU let the scan push hot keys out.
- **FIFO and random tied** (28.69% and 28.68%; 52.75% and 52.75%). As I know it, theory predicts they give the same hit rate when requests are independent, as they are here. On real traffic with bursts they can differ.
- **A 10× bigger cache gained 21–25 points**, not 10×; with a Zipf curve the extra slots hold ever colder keys.
- **Real systems mix the two:** LFU with counts that decay, or admission filters that reject a new key unless it is seen often (W-TinyLFU in Caffeine, as I know it), so trends are followed and scans don't wipe the cache.

## 11. Deep dive: a near cache inside each app (timed)
> **In one line:** a small in-process map in front of the network cache removes a network hop for the hottest keys, but only if reading it doesn't take a lock.
>
> **Picture:** each waiter keeps the two most-ordered sauces in an apron pocket.

`NearCacheTimed` has 8 threads read 2,000,000 random keys each from a 10,000-entry map, after one warm-up round.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
public class NearCacheTimed {                                                   // an in-process cache read by 8 threads: who holds a lock on every read?
    public static void main(String[] a) throws Exception {
        int keys = 10_000, threads = 8; long perThread = 2_000_000;
        Map<Integer, Integer> chm = new ConcurrentHashMap<>(); for (int i = 0; i < keys; i++) chm.put(i, i);
        Map<Integer, Integer> lruSync = Collections.synchronizedMap(new LinkedHashMap<>(keys * 2, 0.75f, true)); lruSync.putAll(chm);
        Map<Integer, Integer> plainSync = Collections.synchronizedMap(new HashMap<>(chm));
        String[] names = {"ConcurrentHashMap", "synchronized HashMap", "synchronized LRU (access order)"};
        List<Map<Integer, Integer>> maps = List.of(chm, plainSync, lruSync);
        for (int round = 0; round < 2; round++) for (int m = 0; m < 3; m++) {   // round 0 warms up
            Map<Integer, Integer> map = maps.get(m); AtomicLong sum = new AtomicLong(); ExecutorService ex = Executors.newFixedThreadPool(threads);
            long t0 = System.nanoTime(); List<Future<?>> fs = new ArrayList<>();
            for (int t = 0; t < threads; t++) { int seed = t; fs.add(ex.submit(() -> { long s = 0; int k = seed; for (long i = 0; i < perThread; i++) { k = (k * 1103515245 + 12345) & 0x7fffffff; s += map.get(k % keys); } sum.addAndGet(s); })); }
            for (Future<?> f : fs) f.get(); long ms = (System.nanoTime() - t0) / 1_000_000; ex.shutdown();
            if (round == 1) System.out.printf("%-32s: %,6d ms for %,d reads (%.1f M reads/s)%n", names[m], ms, threads * perThread, threads * perThread / (ms / 1000.0) / 1e6);
        }
    }
}
```

Real output (JDK 21):

```text
ConcurrentHashMap               :     20 ms for 16,000,000 reads (800.0 M reads/s)
synchronized HashMap            :  3,499 ms for 16,000,000 reads (4.6 M reads/s)
synchronized LRU (access order) :  4,556 ms for 16,000,000 reads (3.5 M reads/s)
```

| 16,000,000 reads, 8 threads (7 runs) | Time | Reads per second |
|---|---|---|
| `ConcurrentHashMap` | 15–27 ms | 592.6–1066.7 M |
| `Collections.synchronizedMap(HashMap)` | 2,326–3,783 ms | 4.2–6.9 M |
| synchronized access-order `LinkedHashMap` (LRU) | 3,854–7,219 ms | 2.2–4.2 M |

- **One lock in front of a map serialises every read:** the synchronized `HashMap` was 140–208× slower than `ConcurrentHashMap` across the runs.
- **An LRU map writes on every read** (it moves the entry to the end), so it needs a lock even for gets and was slowest in all 7 runs.
- **Hedge on the ConcurrentHashMap numbers:** under 30 ms for 16 M reads is about 7–14 ns per read in each thread (2,000,000 reads per thread). The map is tiny and stays in CPU caches, and the JIT may optimise the loop hard. The program does use every value (it sums them into an `AtomicLong`), so the reads aren't removed, but treat it as "lock-free reads are much faster", not as a real throughput figure.
- **Near caches cost staleness:** every app holds its own copy, so a write must reach them all (a pub/sub invalidation message) or they must use a very short TTL (1–5 s). Cache only hot, rarely changed keys there.

## 12. Deep dive: spreading keys and hot keys
> **In one line:** consistent hashing spreads keys and moves few on resize; a hot key needs copies, not a bigger node.
>
> **Picture:** labelled counter sections; the dish everyone wants gets put out at several sections.

- **Consistent hashing with virtual nodes:** in low-level design Day 49, 1,000 virtual nodes per server brought the busiest server to 1.03× the average (2.79× with one), and adding an 11th server moved 7.8% of keys, against 90.9% for `hash % N`.
- **A hot key:** a viral item at 10% of reads would be 200,000 reads/s, the whole of one node in section 4. Fixes:
  - a near cache in each app for that key (section 11);
  - copies under several names (`item:7#1` … `item:7#8`), each reader picking one at random, with writes deleting all copies;
  - more read replicas for that node.
- **Spotting hot keys:** sample the keys each node serves, or count them in the client, and alert on the top few.
- **Big values:** a 5 MB value blocks a node's network for milliseconds. Split it, compress it, or store it elsewhere and cache a pointer.

## 13. Write strategies compared
> **In one line:** cache-aside is the default; the others trade simplicity, freshness and data safety.
>
> **Picture:** who carries the dish to the counter and when.

| Strategy | Write path | Read after write | Risk |
|---|---|---|---|
| Cache-aside + delete | app writes DB, deletes key | next read misses and loads | the race in section 9 |
| Read-through | the cache loads on a miss | same as cache-aside | the cache needs DB access |
| Write-through | write cache and DB together | fresh | slower writes; caches cold data |
| Write-behind | write cache now, DB later in batches | fresh in cache | data loss if the cache dies before flushing |
| Refresh from the change stream | DB → CDC → set or delete | fresh after the stream lag | needs a CDC pipeline; ordering by version |

## 14. Failures
> **In one line:** a cache failure must look like a slower read, never like a DB outage.
>
> **Picture:** if the counter breaks, the chef serves fewer waiters at once rather than collapsing.

- **A node dies:** with replicas, the client moves to the copy. Without them, 9.1% of keys miss at once (section 4); protect the DB with single-flight, a DB-side concurrency limit, and gradual warm-up.
- **The whole cache restarts cold:** the DB would see every read. Warm it from a snapshot or let traffic in gradually; never restart all nodes together.
- **The cache is slow, not down:** short client timeouts (a few ms) and a circuit breaker; treat a timeout as a miss but limit how many misses may reach the DB.
- **Network partition:** some apps can't see some nodes and read the DB; others serve old values. Bound the damage with TTLs.
- **Lost deletes:** a crash between the DB write and the DEL leaves stale data until the TTL. The change-stream invalidator repairs it.
- **Penetration (keys that don't exist):** reads for missing ids always miss and hit the DB. Cache "not found" for a short TTL, or check a Bloom filter first.

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `LinkedHashMap(cap, 0.75f, true)` | a hash map that keeps entries in access order when the third argument is true | the LRU policy, the synchronized LRU near cache |
| `removeEldestEntry` | called after each put; returning true removes the oldest entry | capping LRU and FIFO at `cap` entries |
| `TreeSet` with a comparator | a sorted set; `pollFirst` removes the smallest | the LFU order (count, then age) |
| `ConcurrentHashMap` | a thread-safe map whose reads don't lock | the lock-free near cache |
| `Collections.synchronizedMap` | wraps a map so every call takes one lock | the locked near caches |
| `ExecutorService`, `Future.get()` | a thread pool; waits for a task | the 8 reader threads |
| `AtomicLong.addAndGet` | a thread-safe add | consuming every read so it isn't optimised away |
| `Arrays.binarySearch` | binary search; −(insertion point) − 1 if missing | sampling Zipf keys from a cumulative table |
| `Random(seed)`, `setSeed` | repeatable pseudo-random numbers | the same races for every strategy |
| `Math.log`, `Math.ceil`, `Math.pow` | log, round up, power | XFetch, node counts, Zipf weights |
| `List.removeIf`, `Comparator.comparingDouble` | remove matches; sort by a double | in-flight loads, ordering race events |

## 16. Common mistakes
> **In one line:** the slips that make a cache wrong or dangerous.
>
> **Picture:** the warning signs on the counter.

- **Treating the cache as the database:** it evicts and restarts; any data only in the cache will be lost.
- **No stampede protection:** one hot key made 1,000 DB loads at once in the model.
- **Same TTL for everything written together:** a million keys expired in one second; jitter cut that to 8,565.
- **Updating the cache before the DB, or deleting then writing:** 53.86% stale in the racing model.
- **Believing "write DB then delete" is always safe:** 42.81% stale in the same model; add versions or a CDC invalidator, and keep a TTL.
- **Locking the near cache on every read:** 140–208× slower than `ConcurrentHashMap` here.
- **Plain LRU with batch scans:** the scan evicts the hot set; use LFU-style admission.
- **`hash(key) % N`:** adding one node moves about 91% of keys (low-level design Day 49).
- **Long client timeouts:** a slow cache then slows every request.
- **Not caching "not found":** missing keys go to the DB every time.
- **Huge values and no hot-key plan:** one node becomes the bottleneck.

## 17. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Numbers: reads/s, writes/s, hot-set size, value size, target hit rate, DB headroom at that hit rate.
- [ ] Node count from memory, operations and network; replicas.
- [ ] Key spread: consistent hashing with virtual nodes; the client library.
- [ ] Write strategy and invalidation: DB first, then delete; versions; a CDC repair path; TTL as the backstop.
- [ ] Miss handling: single-flight, early refresh or stale-while-revalidate, jittered TTLs.
- [ ] Eviction policy and memory limit; big values.
- [ ] Hot keys: detection, near cache, key copies.
- [ ] Missing keys: negative caching or a Bloom filter.
- [ ] Failures: timeouts, circuit breaker, cold start, warm-up, DB concurrency limit.
- [ ] Security: no secrets in plain keys; network access only from the apps.
- [ ] Monitoring: hit rate per key prefix, evictions, memory, p99 latency, hot keys, DB load.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **Why put a cache in front of the database?** Reads from memory are fast and cheap; at a 98% hit rate the DB sees 2% of the reads (40,000/s instead of 2 M/s in section 4).
2. **Cache-aside or write-through?** Cache-aside is the default: simple, and only read keys are cached. Write-through keeps the cache fresh but slows writes and caches data nobody reads.
3. **On a write, update or delete the cache entry?** Delete, after the DB write. Deleting is idempotent and cheap; setting can put a value in the wrong order. Neither fully avoids the stale race; versions do.
4. **What is a cache stampede, and how do you stop it?** Many readers missing a hot key together and all loading it. Single-flight, early refresh (XFetch), serving stale while one refresh runs, and TTL jitter.
5. **How do you pick the node for a key?** Consistent hashing with virtual nodes, so nodes can join or leave and only about 1/N of the keys move.
6. **What about a hot key?** Near caches in the apps, several copies of the key under different names, or more replicas of that node.
7. **LRU or LFU?** LFU keeps steadily popular keys (it won by 6–10 points in section 10); LRU reacts faster to change. Modern caches combine them with decaying counts and admission filters.
8. **What happens when a cache node dies?** Its keys miss and the DB gets the extra load (about 178,182 reads/s in the example). Replicas, single-flight and DB-side limits keep it safe.
9. **How do you keep the cache consistent with the DB?** DB first, then delete; versioned sets; a CDC stream that re-deletes; and a TTL as the final bound on staleness.
10. **What is a near cache?** A small in-process cache in front of the shared one. It saves a network call for hot keys but needs invalidation messages or a very short TTL.
11. **How do you handle requests for keys that don't exist?** Cache the "not found" for a short time, or check a Bloom filter of existing keys first.
12. **Write-behind: when is it OK?** When losing the last few seconds of writes is acceptable (counters, view counts), because the DB write happens later.

## 19. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"The DB spikes to 100% CPU every 10 minutes."** Many keys were written together with the same TTL and expire together. Add jitter, refresh hot keys early, and use single-flight.
2. **"A celebrity posted, and one cache node is at 100%."** A hot key. Put it in the apps' near caches for a second or two, spread copies over several nodes, and alert on hot keys next time.
3. **"Users see their old profile name for minutes after changing it."** A lost delete or the stale race. Check the delete after the write; add a CDC invalidator and versioned sets; shorten the TTL for that key type.
4. **"After a deploy the cache was flushed and the DB fell over."** A cold start. Never flush everything; use a new key version (`v4`) and let it fill gradually; rate-limit DB loads.
5. **"Hit rate dropped from 98% to 90% overnight."** Look for a new batch job scanning keys, a key-format change, more memory per value, or evictions rising. Check hit rate by key prefix.
6. **"A bot requests random user ids that don't exist."** Penetration. Cache "not found" briefly, use a Bloom filter, and rate-limit the client.
7. **"We need to add 4 nodes during peak."** With consistent hashing about 4/15 of the keys move and miss once. Add one node at a time and watch the DB, or warm the new nodes first.

## 20. Practice tasks
> **In one line:** do these before the practice file.
>
> **Picture:** the warm-up laps.

1. Change `CacheEstimates` to a 99.5% hit rate and 4 KB values and redo the node count; which limit binds now?
2. Add a "single-flight with a 50 ms timeout, then serve stale" mode to `Stampede` and compare the waits.
3. In `StaleRace`, make the second delete 200 ms after the write and see how many races come back.
4. Add a TinyLFU-style admission rule to `EvictionHitRate` (admit a new key only if its count beats the victim's) and compare it with LRU on the scan.

**Practice:** [Day 49 practice problems](day-49-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 coding problems checked against independent Python versions.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Size by miss rate: 98% → 40,000 DB reads/s; 95% → 100,000/s. Nodes from memory, ops and network.
- Cache-aside: DB first, then delete; versions or CDC for the race; TTL as the backstop.
- Misses: single-flight, XFetch or stale-while-revalidate; TTL jitter.
- Eviction: LFU-style admission beats plain LRU on skewed loads with scans.
- Spread: consistent hashing with virtual nodes; hot keys go to near caches or copies.
- Failures: short timeouts, replicas, warm-up, DB concurrency limits, negative caching.
