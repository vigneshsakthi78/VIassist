# Backend Day 27: Redis in depth for backend developers (data types and when to use each, RESP and pipelining, TTL and how expiry really works, cache-aside with Spring Boot, stampedes, single-flight and TTL jitter, eviction policies and sampled LRU/LFU, distributed locks with leases and fencing tokens, persistence RDB/AOF, replication, Sentinel and Cluster hash slots)

**Goal:**
- Pick the right Redis **data type** for a job (string, hash, list, set, sorted set, stream) and know the cost of each command.
- Use Redis as a **cache** safely: cache-aside, TTLs with **jitter**, protection against a **stampede**, and the right **eviction policy**.
- Know what Redis **cannot** promise: a lock with a lease can be held by two clients at once, so writes need a **fencing token**; replication is asynchronous, so a failover can lose recent writes.

**How this was verified, honestly:**
- **Redis and Spring Boot are not installed on this machine, and nothing was downloaded.** Commands typed at `redis-cli` and Spring snippets are marked `# not run` / `// not run`; behaviour and defaults quoted for them are as I know them from the Redis and Spring docs, not re-read online today.
- What *was* run with JDK 21 (21.0.13, 8 cores) on 5 Dec 2026, with real outputs pasted: the Redis Cluster CRC16 slot function checked against the spec's check value `0x31C3`; a model of lazy vs active expiry; a real 1,000-thread stampede with and without single-flight; TTL jitter; exact LRU vs sampled LRU vs sampled LFU on the same Zipf traffic; a lock-lease timeline with and without fencing; and a tiny RESP server speaking real RESP over a loopback socket, one-by-one vs pipelined.
- Builds on [Day 19](day-19-caching-scheduling-async-events.md) (`@Cacheable`), [Day 20](day-20-microservices-messaging.md) (timeouts, idempotency) and [Day 26](day-26-performance-pools-virtual-threads.md) (pools, Little's law).

---

## 1. Simple explanation
> **In one line:** Redis is a very fast dictionary that lives in memory on another machine, with clever value types and an expiry timer on every key.
>
> **Picture:** a receptionist's whiteboard next to the filing room: quick to read, wiped when it gets full, and anything written on it can also be found (slowly) in the filing room (the database).

- Your app keeps its **real data in the database**; Redis keeps **copies** (cache), **counters** (rate limits), **short-lived things** (sessions, OTPs, locks) and **ordered things** (leaderboards, queues).
- Everything is in RAM and one main thread runs commands **one at a time**, so each command is atomic and most are O(1) or O(log n). A single slow command (e.g. `KEYS *`) blocks everyone.
- Every key can have a **TTL**; when memory is full, a **policy** decides what to throw away.

## 2. Key definitions
> **In one line:** the words used whenever Redis comes up.
>
> **Picture:** the labels on the whiteboard's corners.

| Term | Meaning |
|---|---|
| Key / value | A binary-safe string key; the value has a type (string, hash, list, set, zset, stream...). |
| TTL | Time to live: seconds (or ms) until the key is deleted. `-1` = no TTL, `-2` = no such key. |
| Lazy expiry | An expired key is deleted when someone touches it. |
| Active expiry | A background cycle samples keys with a TTL and deletes the expired ones. |
| `maxmemory` | The memory limit; above it, the eviction policy runs on writes. |
| Eviction policy | `noeviction`, `allkeys-lru`, `volatile-lru`, `allkeys-lfu`, `volatile-ttl`, `allkeys-random`... |
| RESP | REdis Serialization Protocol: the text-like wire format (`*3\r\n$3\r\nSET...`). |
| Pipelining | Sending many commands before reading replies, to pay the network round trip once. |
| `MULTI`/`EXEC` | Queue commands and run them together, with no other client's command in between. |
| Lua script / function | Code run inside Redis atomically (`EVAL`). |
| Cache-aside | The app reads the cache, and on a miss reads the DB and fills the cache. |
| Stampede | Many requests miss the same key at once and all hit the DB. |
| Single-flight | Only one caller loads a missing key; the others wait for its result. |
| Fencing token | A number that grows with every lock grant; storage rejects writes with an older one. |
| RDB / AOF | Snapshot file / append-only log of writes: the two ways Redis saves to disk. |
| Replica | A copy that receives the master's writes asynchronously. |
| Sentinel | Processes that watch a master and promote a replica if it dies. |
| Cluster / hash slot | Keys are split into 16,384 slots by CRC16; each master owns a range. |
| Hash tag | `{...}` in a key: only that part is hashed, so related keys share a slot. |

## 3. Data types and when to use each
> **In one line:** choose the type whose commands already do what you need, so Redis does the work atomically.
>
> **Picture:** a toolbox: you don't hammer a screw.

| Type | Typical commands (cost) | Use it for |
|---|---|---|
| String | `SET k v EX 60 NX`, `GET`, `INCR` (O(1)) | cached JSON, counters, flags, locks |
| Hash | `HSET`, `HGET`, `HINCRBY` (O(1)), `HGETALL` (O(n)) | one object's fields (a cart: item → qty) |
| List | `LPUSH`, `RPOP`, `LRANGE 0 9` (O(1) at the ends) | recent items, simple queues |
| Set | `SADD`, `SISMEMBER` (O(1)), `SINTER` | unique visitors, tags, "who liked" |
| Sorted set | `ZADD`, `ZINCRBY`, `ZREVRANGE`, `ZRANK` (O(log n)) | leaderboards, sliding-window logs, delayed jobs by time |
| Stream | `XADD`, `XREADGROUP`, `XACK` | an event log with consumer groups (a small Kafka) |
| HyperLogLog | `PFADD`, `PFCOUNT` (12 KB, ~0.81% error) | approximate unique counts |
| Bitmap | `SETBIT`, `BITCOUNT` | daily active flags per user id |

```bash
# not run: redis-cli
SET otp:+919800000000 482913 EX 300 NX     # only if absent, expires in 5 minutes
INCR rate:u42:202612052351                  # a counter per user per minute
EXPIRE rate:u42:202612052351 60
HSET cart:u42 sku:7 2 sku:9 1
ZADD board 1500 vignesh 1720 asha
ZREVRANGE board 0 9 WITHSCORES              # top 10
```

Dry run of the rate-limit pair: the first request in that minute makes the counter 1 and sets a 60 s TTL; the 101st request sees 101 > 100 and is refused; one minute later the key is gone and counting starts again. (`INCR` then `EXPIRE` is two commands: if the app dies between them the key never expires, so use a Lua script or `SET k 0 EX 60 NX` first.)

## 4. RESP and pipelining
> **In one line:** every command is an array of strings in RESP; sending many before reading the replies pays the network delay once instead of once per command.
>
> **Picture:** posting 2,000 letters in one big envelope instead of walking to the post box 2,000 times.

RESP (version 2) is short:
- Command: `*<count>\r\n` then for each argument `$<byte length>\r\n<bytes>\r\n`.
- Replies: `+OK` (simple string), `-ERR ...` (error), `:42` (integer), `$7\r\nvignesh` (bulk string), `$-1` (null), `*N` (array).

The program below is a tiny server that speaks real RESP over a loopback socket, with a **simulated 0.2 ms network delay** before each batch of replies. The client sends 2,000 `INCR` one by one (waiting for each reply), then the same 2,000 in one write:

```java
import java.io.*;                                                               // streams
import java.net.*;                                                              // ServerSocket, Socket
import java.nio.charset.StandardCharsets;
import java.util.*;                                                             // HashMap

public class RespPipeline {                                                     // a tiny RESP server (SET/GET/INCR/PING) and a client, one by one vs pipelined
    static final int DELAY_US = 200; static final java.util.concurrent.atomic.AtomicInteger flushes = new java.util.concurrent.atomic.AtomicInteger();                                            // a simulated 0.2 ms network delay before each reply batch
    static String readCommand(BufferedInputStream in, List<String> out) throws IOException { // *N\r\n then N times $len\r\nbytes\r\n
        String head = line(in); if (head == null) return null; int n = Integer.parseInt(head.substring(1)); out.clear();
        for (int i = 0; i < n; i++) { int len = Integer.parseInt(line(in).substring(1)); out.add(new String(in.readNBytes(len), StandardCharsets.UTF_8)); in.read(); in.read(); }
        return "ok";
    }
    static String line(InputStream in) throws IOException { StringBuilder b = new StringBuilder(); int c; while ((c = in.read()) != -1) { if (c == '\r') { in.read(); return b.toString(); } b.append((char) c); } return null; }
    static String encode(String... args) { StringBuilder b = new StringBuilder("*" + args.length + "\r\n"); for (String s : args) b.append('$').append(s.getBytes(StandardCharsets.UTF_8).length).append("\r\n").append(s).append("\r\n"); return b.toString(); }
    static void serve(Socket s) {
        Map<String, String> db = new HashMap<>();
        try (s; BufferedInputStream in = new BufferedInputStream(s.getInputStream()); OutputStream out = new BufferedOutputStream(s.getOutputStream())) {
            List<String> cmd = new ArrayList<>();
            while (readCommand(in, cmd) != null) {
                String r = switch (cmd.get(0)) {
                    case "PING" -> "+PONG\r\n";
                    case "SET" -> { db.put(cmd.get(1), cmd.get(2)); yield "+OK\r\n"; }
                    case "GET" -> { String v = db.get(cmd.get(1)); yield v == null ? "$-1\r\n" : "$" + v.length() + "\r\n" + v + "\r\n"; }
                    case "INCR" -> { long v = Long.parseLong(db.getOrDefault(cmd.get(1), "0")) + 1; db.put(cmd.get(1), "" + v); yield ":" + v + "\r\n"; }
                    default -> "-ERR unknown command '" + cmd.get(0) + "'\r\n";
                };
                out.write(r.getBytes(StandardCharsets.UTF_8));
                if (in.available() == 0) { long end = System.nanoTime() + DELAY_US * 1000L; while (System.nanoTime() < end) Thread.onSpinWait(); out.flush(); flushes.incrementAndGet(); } // send when nothing more is queued
            }
        } catch (IOException e) {}
    }
    public static void main(String[] a) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofPlatform().daemon().start(() -> { try { while (true) { Socket c = ss.accept(); Thread.ofPlatform().daemon().start(() -> serve(c)); } } catch (IOException e) {} });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort()); OutputStream out = c.getOutputStream(); BufferedInputStream in = new BufferedInputStream(c.getInputStream())) {
                c.setTcpNoDelay(true);
                System.out.print("RESP for SET user:1 vignesh = " + encode("SET", "user:1", "vignesh").replace("\r\n", "\\r\\n") + "\n");
                out.write((encode("SET", "user:1", "vignesh") + encode("GET", "user:1") + encode("GET", "nope") + encode("INCR", "hits") + encode("FLY")).getBytes()); out.flush();
                for (int i = 0; i < 5; i++) { String l = line(in); if (l.startsWith("$") && !l.equals("$-1")) l += " " + line(in); System.out.println("reply: " + l); }
                int n = 2_000;
                for (int round = 0; round < 2; round++) {                       // round 0 warms up the JIT
                    long t0 = System.nanoTime(); int f0 = flushes.get();
                    for (int i = 0; i < n; i++) { out.write(encode("INCR", "a" + round).getBytes()); out.flush(); line(in); }
                    long t1 = System.nanoTime(); int f1 = flushes.get();
                    StringBuilder batch = new StringBuilder(); for (int i = 0; i < n; i++) batch.append(encode("INCR", "b" + round));
                    out.write(batch.toString().getBytes()); out.flush(); String last = null; for (int i = 0; i < n; i++) last = line(in);
                    long t2 = System.nanoTime();
                    if (round == 1) { System.out.printf("%,d INCRs one by one: %.0f ms, %,d reply batches (ideal ≥ %d × 0.2 ms = %d ms)%n", n, (t1 - t0) / 1e6, f1 - f0, n, n * DELAY_US / 1000);
                        System.out.printf("%,d INCRs pipelined:  %.1f ms, %,d reply batches, last reply %s%n", n, (t2 - t1) / 1e6, flushes.get() - f1, last); }
                }
            }
        }
    }
}
```

Real output (JDK 21):

```text
RESP for SET user:1 vignesh = *3\r\n$3\r\nSET\r\n$6\r\nuser:1\r\n$7\r\nvignesh\r\n
reply: +OK
reply: $7 vignesh
reply: $-1
reply: :1
reply: -ERR unknown command 'FLY'
2,000 INCRs one by one: 482 ms, 2,000 reply batches (ideal ≥ 2000 × 0.2 ms = 400 ms)
2,000 INCRs pipelined:  45.9 ms, 1 reply batches, last reply :2000
```

What it shows:
- One by one: 2,000 round trips × 0.2 ms = at least 400 ms; measured a bit more.
- Pipelined: **one** reply batch, so the network delay is paid once; the rest is this toy server's byte-by-byte parsing, not the network.
- The replies still come back **in order**, one per command; pipelining is not a transaction (another client's commands may run in between). Use `MULTI`/`EXEC` or a Lua script when the group must be atomic.
- Spring's `RedisTemplate.executePipelined(...)` (as I know it) and Lettuce's async API pipeline for you.

## 5. TTL and how expiry really works
> **In one line:** an expired key is invisible at once, but its memory is freed only when someone touches it (lazy) or the background cycle samples it (active).
>
> **Picture:** milk past its date is never served, but it stays in the fridge until someone checks the shelf.

As I know it, the active cycle runs about 10 times a second: it samples 20 keys that have a TTL, deletes the expired ones, and repeats if more than 25% were expired (with a time limit). The model below writes 200 keys per 100 ms with TTLs of 1-60 s, reads a few at random, and measures how many **expired keys are still stored** with lazy deletion only vs lazy + the sampling cycle:

```java
import java.util.*;                                                             // HashMap, ArrayList, Random

public class ExpiryModel {                                                      // how many dead keys still use memory: lazy-only vs lazy + active sampling
    public static void main(String[] a) {
        for (boolean active : new boolean[]{false, true}) {
            Random r = new Random(1); Map<Integer, Integer> exp = new HashMap<>(); List<Integer> keys = new ArrayList<>(); int next = 0; long deadSum = 0; int peak = 0;
            for (int t = 0; t < 3_000; t++) {                                   // one tick = 100 ms; 200 writes per tick, TTL 1 to 60 s
                for (int i = 0; i < 200; i++) { exp.put(next, t + 10 + r.nextInt(591)); keys.add(next++); }
                for (int i = 0; i < 50; i++) { int k = r.nextInt(next); Integer e = exp.get(k); if (e != null && e <= t) exp.remove(k); } // reads: lazy delete
                if (active) {                                                   // Redis-style cycle: sample 20 keys with a TTL, repeat while > 25% were expired
                    int rounds = 0, expired;
                    do {
                        expired = 0;
                        for (int i = 0; i < 20 && !keys.isEmpty(); i++) {
                            int idx = r.nextInt(keys.size()); int k = keys.get(idx); Integer e = exp.get(k);
                            if (e == null || e <= t) { exp.remove(k); keys.set(idx, keys.get(keys.size() - 1)); keys.remove(keys.size() - 1); if (e != null) expired++; }
                        }
                    } while (expired > 5 && ++rounds < 100);                    // cap the work per tick (Redis caps by time)
                }
                int dead = 0; for (int e : exp.values()) if (e <= t) dead++;     // the gauge: expired but still stored
                if (t >= 1_000) { deadSum += dead; peak = Math.max(peak, dead); }
            }
            System.out.printf("%-22s stored keys at end=%,d  expired-but-stored avg=%,d peak=%,d%n", active ? "lazy + active cycle:" : "lazy only:", exp.size(), deadSum / 2_000, peak);
        }
    }
}
```

Real output (JDK 21):

```text
lazy only:             stored keys at end=511,979  expired-but-stored avg=287,535 peak=450,790
lazy + active cycle:   stored keys at end=114,732  expired-but-stored avg=54,042 peak=57,782
```

What it shows:
- Lazy only: most keys are never read again, so memory fills with dead keys (here over 450,000 of them).
- With the active cycle the dead keys drop about 5× on average (287,535 → 54,042) and stop growing, but they don't reach zero: the cycle stops as soon as a sample looks mostly clean. Redis trades some memory for never scanning everything.
- **Consequence:** `DBSIZE` and memory include some expired keys; a sudden mass expiry makes the cycle work hard (CPU spike), another reason for TTL jitter (section 7).

## 6. Cache-aside with Spring Boot
> **In one line:** read the cache, on a miss load from the DB and store with a TTL; on update, write the DB then **delete** the cache key.
>
> **Picture:** check the whiteboard; if it's blank, walk to the filing room, copy it back onto the whiteboard with "valid till 10:15".

```java
// not run: Spring Boot with spring-boot-starter-data-redis and spring-boot-starter-cache
@Configuration @EnableCaching
class CacheConfig {
    @Bean RedisCacheManager cacheManager(RedisConnectionFactory cf) {
        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
            .entryTtl(Duration.ofMinutes(10))                                   // never cache without a TTL
            .disableCachingNullValues()
            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(new GenericJackson2JsonRedisSerializer())); // JSON, not Java serialization
        return RedisCacheManager.builder(cf).cacheDefaults(base)
            .withCacheConfiguration("products", base.entryTtl(Duration.ofMinutes(30))).build();
    }
}
@Service class ProductService {
    @Cacheable(cacheNames = "products", key = "#id", sync = true)          // sync = true: one loader per key per JVM
    public Product find(long id) { return repo.findById(id).orElseThrow(); }
    @CacheEvict(cacheNames = "products", key = "#p.id")
    @Transactional public Product update(Product p) { return repo.save(p); }
}
```

Why **delete, not update**, the cache on writes: two writers updating the cache can finish in the opposite order to their DB commits and leave the old value cached until the TTL. Deleting means the next reader loads the committed value. A small race remains (a reader loads the old row just before the commit and writes it after the delete); TTLs bound it, and "delete again after a short delay" narrows it further.

```yaml
# not run: application.yml
spring:
  data:
    redis:
      host: redis.internal
      port: 6379
      timeout: 200ms        # a cache that answers in 2 s is worse than no cache
```

## 7. Stampedes, single-flight and TTL jitter
> **In one line:** when a hot key expires, let **one** request reload it; and spread TTLs so many keys don't expire in the same second.
>
> **Picture:** the whiteboard entry for "today's menu" is wiped and 1,000 waiters run to the kitchen at once; better: the first waiter goes, the others wait at the door.

Real run: 1,000 virtual threads ask for the same expired key at the same moment; the "database" takes 50 ms:

```java
import java.util.*;                                                             // List, Map
import java.util.concurrent.*;                                                  // ConcurrentHashMap, CompletableFuture, CountDownLatch
import java.util.concurrent.atomic.AtomicInteger;

public class Stampede {                                                         // a hot key expires: how many requests hit the database?
    static final AtomicInteger dbCalls = new AtomicInteger();
    static String db(String key) { dbCalls.incrementAndGet(); try { Thread.sleep(50); } catch (InterruptedException e) {} return "v:" + key; } // a 50 ms query
    static final Map<String, String> cache = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, CompletableFuture<String>> inFlight = new ConcurrentHashMap<>();
    static String naive(String k) { String v = cache.get(k); if (v == null) { v = db(k); cache.put(k, v); } return v; }
    static String singleFlight(String k) {
        String v = cache.get(k); if (v != null) return v;
        CompletableFuture<String> mine = new CompletableFuture<>();
        CompletableFuture<String> f = inFlight.putIfAbsent(k, mine);            // the first caller wins the right to load
        if (f != null) return f.join();                                         // everyone else waits for that one load
        try { String r = db(k); cache.put(k, r); mine.complete(r); return r; } finally { inFlight.remove(k); }
    }
    static int run(boolean sf) throws Exception {
        cache.clear(); dbCalls.set(0); CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 1_000; i++) ex.submit(() -> { go.await(); return sf ? singleFlight("product:42") : naive("product:42"); });
            go.countDown();                                                     // 1,000 requests arrive at the same moment
        }
        return dbCalls.get();
    }
    public static void main(String[] a) throws Exception {
        System.out.println("1,000 requests for an expired key, cache-aside:  DB calls = " + run(false));
        System.out.println("1,000 requests for an expired key, single-flight: DB calls = " + run(true));
        for (int jitter : new int[]{0, 60}) {                                   // 100,000 keys written in a 10 s warm-up, TTL 600 s
            Random r = new Random(5); int[] perSec = new int[700];
            for (int i = 0; i < 100_000; i++) { int written = r.nextInt(10); perSec[written + 600 + (jitter == 0 ? 0 : r.nextInt(jitter + 1))]++; }
            int max = Arrays.stream(perSec).max().getAsInt();
            System.out.printf("TTL 600 s + random 0..%d s: busiest second has %,d expiries (%,d keys / %d s spread)%n", jitter, max, 100_000, jitter + 10);
        }
    }
}
```

Real output (JDK 21):

```text
1,000 requests for an expired key, cache-aside:  DB calls = 1000
1,000 requests for an expired key, single-flight: DB calls = 1
TTL 600 s + random 0..0 s: busiest second has 10,152 expiries (100,000 keys / 10 s spread)
TTL 600 s + random 0..60 s: busiest second has 1,727 expiries (100,000 keys / 70 s spread)
```

What it shows:
- Plain cache-aside: **1,000 DB queries** for one key: every request saw the miss before the first load finished.
- Single-flight (a `ConcurrentHashMap` of in-flight `CompletableFuture`s): **1 query**; 999 requests wait ~50 ms for its result.
- 100,000 keys warmed in 10 s with the same 600 s TTL expire in a 10-second wave (over 10,000 per second, all becoming DB loads). Adding random 0-60 s spreads them over 70 s and cuts the busiest second about 6×.

Dry run of single-flight with 3 requests R1, R2, R3:
1. R1 misses, `putIfAbsent(key, f1)` returns null, so R1 loads.
2. R2 misses, `putIfAbsent` returns f1, so R2 calls `f1.join()` and waits.
3. R1 finishes: puts the value in the cache, completes f1 (R2 wakes with the value), removes the entry.
4. R3 arrives later and hits the cache.

Across many app instances, single-flight in one JVM still allows one load **per instance**. Options for a fleet: a short Redis lock per key (`SET lock:k 1 NX PX 3000`) so one instance reloads while others serve the old value; or refresh early ("refresh ahead") when the TTL is nearly over.

## 8. Eviction policies and sampled LRU
> **In one line:** when memory is full Redis evicts by sampling a few keys and dropping the oldest (LRU) or least used (LFU) of the sample, which is nearly as good as exact LRU and much cheaper.
>
> **Picture:** instead of ranking every book in the library to find the least borrowed, pick 5 at random and remove the dustiest of those.

Policies (as I know them): `noeviction` (writes fail with an OOM error: right for data you can't lose, like queues), `allkeys-lru`/`allkeys-lfu` (pure caches), `volatile-*` (only keys with a TTL), `volatile-ttl` (soonest to expire), `allkeys-random`. `maxmemory-samples` defaults to 5.

Same 1,000,000 requests over 100,000 keys with a popularity skew (Zipf), a cache of 5,000 keys:

```java
import java.util.*;                                                             // LinkedHashMap, HashMap, ArrayList, Random

public class EvictionHitRate {                                                  // exact LRU vs Redis-style sampled LRU vs a frequency policy, same Zipf traffic
    public static void main(String[] a) {
        int keys = 100_000, cap = 5_000, reqs = 1_000_000; double[] cdf = new double[keys]; double s = 0;
        for (int i = 0; i < keys; i++) { s += 1.0 / Math.pow(i + 1, 0.9); cdf[i] = s; }       // Zipf: key i is requested ∝ 1/(i+1)^0.9
        int[] trace = new int[reqs]; Random r = new Random(9);
        for (int i = 0; i < reqs; i++) { int k = Arrays.binarySearch(cdf, r.nextDouble() * s); trace[i] = k < 0 ? -k - 1 : k; }
        LinkedHashMap<Integer, Boolean> lru = new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) { return size() > cap; } };
        int hit = 0; for (int k : trace) { if (lru.get(k) != null) hit++; else lru.put(k, true); }
        System.out.printf("exact LRU (LinkedHashMap access order): hit rate %.1f%%%n", 100.0 * hit / reqs);
        for (int samples : new int[]{1, 5, 10}) System.out.printf("sampled LRU, %2d samples per eviction:  hit rate %.1f%%%n", samples, 100.0 * sampled(trace, cap, samples, false) / reqs);
        System.out.printf("sampled LFU, 5 samples (count of uses):  hit rate %.1f%%%n", 100.0 * sampled(trace, cap, 5, true) / reqs);
    }
    static int sampled(int[] trace, int cap, int n, boolean lfu) {              // evict the "worst" of n random stored keys
        Map<Integer, Integer> pos = new HashMap<>(); List<Integer> ks = new ArrayList<>(); Map<Integer, Long> score = new HashMap<>(); Random r = new Random(3); int hit = 0; long clock = 0;
        for (int k : trace) {
            clock++;
            if (pos.containsKey(k)) { hit++; score.put(k, lfu ? score.get(k) + 1 : clock); continue; }
            if (ks.size() == cap) {
                int worst = -1; long ws = Long.MAX_VALUE;
                for (int i = 0; i < n; i++) { int c = ks.get(r.nextInt(ks.size())); if (score.get(c) < ws) { ws = score.get(c); worst = c; } }
                int p = pos.remove(worst); int last = ks.remove(ks.size() - 1); if (last != worst) { ks.set(p, last); pos.put(last, p); } score.remove(worst);
            }
            pos.put(k, ks.size()); ks.add(k); score.put(k, lfu ? 1L : clock);
        }
        return hit;
    }
}
```

Real output (JDK 21):

```text
exact LRU (LinkedHashMap access order): hit rate 51.4%
sampled LRU,  1 samples per eviction:  hit rate 47.4%
sampled LRU,  5 samples per eviction:  hit rate 51.0%
sampled LRU, 10 samples per eviction:  hit rate 51.3%
sampled LFU, 5 samples (count of uses):  hit rate 56.7%
```

What it shows:
- Sampling 5 keys gets within half a point of exact LRU; 10 samples are almost identical. 1 sample (random eviction) loses ~4 points.
- On this steady skewed traffic **LFU wins by about 5 points**: a key used once recently can't push out a favourite used thousands of times. (LFU's weakness is the opposite case: yesterday's favourite stays too long, which is why real Redis LFU uses a small logarithmic counter that also decays over time, as I know it.)
- Exact LRU needs a linked list over all keys (16 bytes of pointers per key and a lock-step update on every read); sampling needs only a 24-bit clock per key.

## 9. Distributed locks: leases and fencing tokens
> **In one line:** `SET lock val NX PX ttl` gives a lock that expires by itself, but a paused holder can wake up after expiry and still think it holds it, so the resource must reject stale holders with a fencing token.
>
> **Picture:** a parking-ticket lock: the ticket says "valid till 10:10"; the guard at the gate must check the ticket number, not just trust the driver.

```java
import java.util.*;                                                             // ArrayList, List

public class LockFencing {                                                      // a lease lock expires while its holder is paused: who may write?
    static long now = 0; static String holder = null; static long until = 0, token = 0;
    static Long acquire(String c, long ttl) {                                   // SET lock c NX PX ttl, plus INCR for a fencing token
        if (holder != null && now < until) return null;
        holder = c; until = now + ttl; return ++token;
    }
    static boolean release(String c, boolean checkOwner) {                      // the Lua script compares the value before DEL
        if (checkOwner && !c.equals(holder)) return false;
        holder = null; return true;
    }
    public static void main(String[] a) {
        for (boolean fencing : new boolean[]{false, true}) {
            now = 0; holder = null; token = 0; List<String> log = new ArrayList<>(); long[] highest = {0};
            java.util.function.BiConsumer<String, Long> write = (c, t) -> {    // the storage either checks tokens or trusts everyone
                if (fencing && t < highest[0]) { log.add("t=" + now + " " + c + " write REJECTED (token " + t + " < " + highest[0] + ")"); return; }
                highest[0] = Math.max(highest[0], t); log.add("t=" + now + " " + c + " write accepted (token " + t + ")");
            };
            long ta = acquire("A", 10_000); log.add("t=0 A gets the lock, token " + ta + ", lease 10 s");
            now = 3_000;  log.add("t=3000 A stops for a 12 s GC pause");
            now = 11_000; long tb = acquire("B", 10_000); log.add("t=11000 lease expired; B gets the lock, token " + tb);
            now = 12_000; write.accept("B", tb);
            now = 15_000; write.accept("A", ta);                                // A wakes up, still believing it holds the lock
            log.add("t=15000 A releases: plain DEL would delete B's lock; with the value check: " + (release("A", true) ? "deleted" : "refused, B keeps it"));
            System.out.println(fencing ? "== storage checks fencing tokens ==" : "== storage trusts the lock ==");
            log.forEach(System.out::println);
        }
    }
}
```

Real output (JDK 21):

```text
== storage trusts the lock ==
t=0 A gets the lock, token 1, lease 10 s
t=3000 A stops for a 12 s GC pause
t=11000 lease expired; B gets the lock, token 2
t=12000 B write accepted (token 2)
t=15000 A write accepted (token 1)
t=15000 A releases: plain DEL would delete B's lock; with the value check: refused, B keeps it
== storage checks fencing tokens ==
t=0 A gets the lock, token 1, lease 10 s
t=3000 A stops for a 12 s GC pause
t=11000 lease expired; B gets the lock, token 2
t=12000 B write accepted (token 2)
t=15000 A write REJECTED (token 1 < 2)
t=15000 A releases: plain DEL would delete B's lock; with the value check: refused, B keeps it
```

What it shows:
- Without fencing, **A and B both write** even though Redis only ever had one holder at a time: A's 12 s pause outlived its 10 s lease.
- With a fencing token (here an `INCR` taken with the lock; the storage remembers the highest token it has seen) A's late write is **rejected**.
- Release must check ownership: plain `DEL lock` from A would delete **B's** lock. Use a Lua script:

```lua
-- not run: release only if I still own the lock
if redis.call("GET", KEYS[1]) == ARGV[1] then return redis.call("DEL", KEYS[1]) else return 0 end
```

- Redlock (locking on a majority of independent Redis masters) reduces the chance of losing the lock on a crash, but it still depends on time and pauses; for correctness use fencing, or a database row lock / `SELECT ... FOR UPDATE`, or a consensus system (ZooKeeper, etcd). Use Redis locks for **efficiency** (avoid doing work twice), not for correctness.

## 10. Persistence, replication, Sentinel and Cluster
> **In one line:** Redis can save to disk and copy to replicas, but replication is asynchronous, so a failover can lose the last writes; Cluster splits keys into 16,384 slots.
>
> **Picture:** the receptionist photographs the whiteboard every few minutes (RDB) and also writes each change in a notebook (AOF); a second receptionist copies the board a moment late (replica).

| Feature | What it gives | What it doesn't |
|---|---|---|
| RDB snapshot | compact file, fast restart | loses writes since the last snapshot |
| AOF (`appendfsync everysec`) | loses at most about 1 s of writes | bigger files, rewrites needed |
| Replica | read scaling, a standby | asynchronous: acknowledged writes can be lost on failover (`WAIT` reduces this) |
| Sentinel | automatic failover for one master | does not shard data |
| Cluster | shards over many masters by hash slot | multi-key commands only within one slot |

The slot of a key is `CRC16(key) mod 16384`; if the key has a non-empty `{...}` only that part is hashed. Real run of the slot function:

```java
import java.nio.charset.StandardCharsets;                                       // getBytes(UTF_8)
import java.util.*;                                                             // TreeMap

public class HashSlots {                                                        // Redis Cluster: slot = CRC16(key) mod 16384, with {hash tags}
    static int crc16(byte[] b) {                                                // CRC-16/XMODEM: polynomial 0x1021, start 0, no reflection
        int crc = 0;
        for (byte x : b) {
            crc ^= (x & 0xFF) << 8;                                             // bring the next byte into the top 8 bits
            for (int i = 0; i < 8; i++) crc = (crc & 0x8000) != 0 ? ((crc << 1) ^ 0x1021) & 0xFFFF : (crc << 1) & 0xFFFF;
        }
        return crc;
    }
    static String hashPart(String key) {                                        // only the text inside the first {...} is hashed, if it is not empty
        int s = key.indexOf('{');
        if (s >= 0) { int e = key.indexOf('}', s + 1); if (e > s + 1) return key.substring(s + 1, e); }
        return key;
    }
    static int slot(String key) { return crc16(hashPart(key).getBytes(StandardCharsets.UTF_8)) & 16383; } // & 16383 = mod 16384
    public static void main(String[] a) {
        System.out.printf("CRC16(\"123456789\") = 0x%04X (the check value in the cluster spec is 0x31C3)%n", crc16("123456789".getBytes(StandardCharsets.UTF_8)));
        for (String k : List.of("user:1000", "user:1001", "{user:1000}:cart", "{user:1000}:orders", "foo{}{bar}", "foo{{bar}}zap", "{}x"))
            System.out.printf("%-20s hashes \"%s\" -> slot %d%n", k, hashPart(k), slot(k));
        int[] perNode = new int[3]; Random r = new Random(27);                  // 3 masters: slots 0-5460, 5461-10922, 10923-16383
        for (int i = 0; i < 300_000; i++) { int s = slot("order:" + r.nextInt(10_000_000)); perNode[s <= 5460 ? 0 : s <= 10922 ? 1 : 2]++; }
        System.out.println("300,000 random keys on 3 masters: " + Arrays.toString(perNode) + " (ideal 100,000 each)");
    }
}
```

Real output (JDK 21):

```text
CRC16("123456789") = 0x31C3 (the check value in the cluster spec is 0x31C3)
user:1000            hashes "user:1000" -> slot 1649
user:1001            hashes "user:1001" -> slot 5712
{user:1000}:cart     hashes "user:1000" -> slot 1649
{user:1000}:orders   hashes "user:1000" -> slot 1649
foo{}{bar}           hashes "foo{}{bar}" -> slot 8363
foo{{bar}}zap        hashes "{bar" -> slot 4015
{}x                  hashes "{}x" -> slot 10595
300,000 random keys on 3 masters: [100119, 100286, 99595] (ideal 100,000 each)
```

What it shows:
- The CRC matches the check value in the Cluster spec, so the function is right.
- `{user:1000}:cart` and `{user:1000}:orders` land in the **same slot**, so `MULTI`, Lua and `MGET` can use both. `foo{}{bar}` hashes the whole key (the first `{}` is empty); `foo{{bar}}zap` hashes `{bar`.
- Random keys spread evenly over 3 masters (within 0.5%); a single hot hash tag puts all its traffic on **one** master, so don't tag everything with the same id.

## 11. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `ConcurrentHashMap.putIfAbsent(k, v)` | locks only the bin of k, puts v if no mapping, returns the old value | `synchronized(bin) { old = get(k); if (old == null) put(k, v); return old; }` | O(1) average |
| `CompletableFuture.complete(v)` / `join()` | complete sets the result once and wakes waiters; join parks until done | a value + a `CountDownLatch(1)` | O(waiters) to wake |
| `LinkedHashMap(..., true)` + `removeEldestEntry` | access order: every `get` moves the entry to the tail; after `put` the head is dropped if the method says so | a HashMap plus a doubly linked list (Day 10 LRU) | O(1) |
| `Arrays.binarySearch(cdf, x)` | returns the index, or `-(insertion point) - 1` if absent | a lower-bound loop | O(log n) |
| `InputStream.readNBytes(n)` | loops `read` until n bytes or end of stream | `while (got < n) got += in.read(buf, got, n - got)` | O(n) |
| `Executors.newVirtualThreadPerTaskExecutor()` in try-with-resources | one virtual thread per task; `close()` waits for all | start threads, then join them | O(tasks) |
| `x & 16383` | keeps the low 14 bits | `x % 16384` for x ≥ 0 | O(1) |

Equivalent code for the CRC16 used by Redis Cluster (the XMODEM variant), one bit at a time:

```java
int crc = 0;
for (byte b : bytes) { crc ^= (b & 0xFF) << 8; for (int i = 0; i < 8; i++) crc = (crc & 0x8000) != 0 ? ((crc << 1) ^ 0x1021) & 0xFFFF : (crc << 1) & 0xFFFF; }
```

Redis itself uses a 256-entry lookup table that does the 8 inner steps in one, same result.

## 12. Common mistakes
> **In one line:** the ways Redis use goes wrong in production.
>
> **Picture:** the whiteboard covered in notes nobody can find.

1. **No TTL on cache keys.** Memory fills with stale values; always set one (and jitter it).
2. **`KEYS *` in production.** It scans everything on the single command thread; use `SCAN` with a cursor.
3. **Big values and big collections.** A 10 MB value or a 5-million-member set makes one command slow for everyone; split it.
4. **Treating the cache as the source of truth.** Eviction or failover loses it; the database must be able to rebuild it.
5. **`INCR` then `EXPIRE` as two calls.** A crash between them leaves a counter that never resets; use one Lua script.
6. **Releasing a lock with plain `DEL`.** Deletes someone else's lock after your lease expired; compare the value first.
7. **Trusting a lease lock for correctness.** Pauses and clock jumps let two holders write; use fencing tokens.
8. **Java serialization for cached objects.** Class changes break reads after deploys; use JSON with a version.
9. **Caching nulls forever (or never).** Not caching "not found" lets attackers hammer the DB with missing ids; cache them briefly.
10. **No timeout on the Redis client.** A slow Redis then makes every request slow; the cache must fail fast and fall back to the DB.

## 13. Every-corner checklist
> **In one line:** questions to ask before shipping a Redis feature.
>
> **Picture:** the pilot's checklist.

- What happens if Redis is **down**? (fall back, or fail closed for rate limits?)
- Does every key have a **TTL**, with jitter? What is the **max size** of each value?
- What is the **eviction policy**, and does it match what is stored (caches vs queues)?
- Can a hot key cause a **stampede**? Is there single-flight or early refresh?
- Are multi-step updates **atomic** (Lua, `MULTI`), and are multi-key commands within one **slot**?
- Are locks released with an ownership check, and are writes **fenced**?
- What can be lost on **failover**, and is that acceptable?
- Is there a client **timeout** and a connection pool limit?
- Are keys **namespaced** (`service:type:id`) and is there a way to find big keys (`--bigkeys`, as I know it)?

## 14. Interview questions with answers
> **In one line:** short answers that show you've run Redis in production.
>
> **Picture:** the whiteboard round.

1. **Why is Redis fast?** RAM, simple data structures, one command thread with no locks, non-blocking I/O; many clients are multiplexed by an event loop.
2. **Is Redis single-threaded?** Commands run on one main thread; since Redis 6, network I/O can use extra threads (as I know it), and background tasks (saving, freeing big keys with `UNLINK`) use other threads.
3. **How does expiry work?** Lazy on access plus an active cycle that samples 20 keys with a TTL about 10 times a second and repeats while > 25% were expired.
4. **What eviction policy for a cache?** `allkeys-lru`, or `allkeys-lfu` for skewed traffic; `noeviction` where losing data is wrong.
5. **Cache-aside vs write-through vs write-behind?** Cache-aside: app loads on miss (simple, common). Write-through: write cache and DB together. Write-behind: write cache, DB later (fast, can lose data).
6. **Why delete instead of update the cache on write?** Concurrent updates can leave the older value in the cache; delete makes the next read load the committed value.
7. **How do you prevent a cache stampede?** Single-flight per key, a short reload lock across instances, early refresh, and TTL jitter.
8. **What is pipelining vs `MULTI`?** Pipelining saves round trips; `MULTI`/`EXEC` makes a group run without interleaving. They combine well.
9. **How do you implement a rate limiter?** Fixed window with `INCR`+`EXPIRE` in Lua, or a sliding log in a sorted set (`ZREMRANGEBYSCORE`, `ZCARD`, `ZADD`), or a token bucket in Lua.
10. **Is a Redis lock safe?** Not for correctness on its own: a paused holder can outlive its lease. Use fencing tokens or a DB/consensus lock.
11. **How does Redis Cluster shard?** 16,384 hash slots by CRC16; hash tags keep related keys together; clients follow `MOVED` redirects.
12. **Can Redis lose acknowledged writes?** Yes: replication is asynchronous and AOF `everysec` can lose about 1 s; `WAIT` narrows but doesn't remove the window.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Every day at 00:00 the DB CPU jumps to 100% for a minute.** A nightly job warms all keys with the same TTL, so they expire together. Add random jitter to TTLs and single-flight the reload.
2. **Redis latency spikes to 300 ms every few minutes.** Someone runs `KEYS` or `HGETALL` on a huge hash, or a big key is deleted with `DEL`. Use `SCAN`, split big keys, delete with `UNLINK`.
3. **A product's price stays wrong for 10 minutes after an update.** The update wrote the cache before the DB transaction committed and a reader re-cached the old row. Evict after commit (`@TransactionalEventListener(AFTER_COMMIT)`) and keep TTLs short.
4. **Two pods both processed the same nightly payout.** The Redis lock lease (30 s) was shorter than the job (2 min). Use fencing tokens on the payout table, a unique constraint per payout date, or renew the lease while working.
5. **After a failover some rate-limit counters reset and users got extra requests.** Asynchronous replication lost the latest `INCR`s. Accept it (rate limits are approximate) or allow a small margin.
6. **The app hangs when Redis is unreachable.** No client timeout. Set connect and command timeouts and a circuit breaker; serve from the DB.
7. **Memory keeps growing though every key has a TTL.** Huge numbers of keys with long TTLs written faster than they expire; check `INFO keyspace`, shorten TTLs, set `maxmemory` with an eviction policy.
8. **`CROSSSLOT` errors after moving to Cluster.** A Lua script touches `cart:42` and `orders:42`. Rename to `{u42}:cart` and `{u42}:orders`.

## 16. Practice tasks
> **In one line:** the 12-problem set is [day-27-practice-problems.md](day-27-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- RESP encoding and parsing, cluster hash slots with hash tags, TTL replies, a fixed-window and a sliding-window rate limiter, `volatile-ttl` eviction, counting DB loads in a stampede, TTL jitter by key hash, lock leases with fencing, pipelining cost, and a sorted-set leaderboard with Redis's tie order.

## 17. Quick revision
> **In one line:** Redis on one card.
>
> **Picture:** the sticky note on the monitor.

- One command thread: everything atomic, one slow command blocks all. `SCAN`, not `KEYS`.
- Pick the type: string (counters, locks), hash (objects), zset (rankings, windows), stream (events).
- Every cache key gets a TTL + jitter; delete on write; single-flight hot keys.
- Expiry = lazy + sampled active cycle; eviction = sampled LRU/LFU (5 samples ≈ exact).
- Locks: `SET NX PX`, release with a value check, fence the writes.
- Pipelining saves round trips; `MULTI`/Lua gives atomic groups.
- Async replication can lose writes; Cluster = 16,384 CRC16 slots, `{tags}` to group keys.
