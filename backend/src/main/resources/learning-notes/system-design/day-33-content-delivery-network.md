# System Design Day 33: Design a Content Delivery Network (CDN) (requirements, estimates for traffic, servers, origin offload and distance; routing users to a nearby PoP with DNS and anycast; cache keys and Cache-Control; a Zipf cache simulation of LRU vs LFU vs admit-on-second-request; tiered caching with an origin shield; a stampede of 600 origin fetches cut to 3 with request coalescing, and waiting cut with stale-while-revalidate; consistent hashing inside a PoP with virtual nodes; purging, TLS at the edge, security and failures)

**Goal:**
- Design the system that serves most of the internet's bytes: copies of images, video segments, scripts and API responses kept in hundreds of locations close to users, so the origin servers see a small part of the traffic.
- Be able to explain the hard parts: **how a user reaches a nearby server**, **what a cache key is and how long an object may be cached**, **which objects to keep when the disk is full**, **how to protect the origin** (shield tier, coalescing, stale content) and **how to spread objects over the servers of one site**.
- Ready for: "Design a CDN", "Design a video delivery system", "How would you cache this API at the edge?", "What happens when a popular object expires?", and as a building block in news feed, video streaming and e-commerce rounds.

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries. They are **simulations with fixed seeds** (Zipf popularity, a millisecond-step clock), so their numbers are exact and repeatable: every program printed the same output on repeated runs (same md5). CacheSim takes several seconds; the time varies by machine.
- Real CDNs differ in many details (eviction policies, hardware, routing). The DNS, anycast, HTTP header and purge behaviour in sections 8, 9 and 14 is **as I know it** and was **not run**; HTTP header names follow RFC 9111 (HTTP caching) as I know it.
- Builds on [Day 3](day-03-caching.md) (caching), [Day 7](day-07-rate-limiting.md) (protecting a backend), [Day 20](day-20-video-streaming-platform.md) (video delivery), [Day 24](day-24-distributed-key-value-store.md) (consistent hashing) and backend [Day 35](../backend/day-35-serialization-formats-compression.md) (compression).

---

## 1. The problem
> **In one line:** keep copies of content in many places near users, answer from the nearest copy, and go back to the real source (the origin) as rarely as possible.
>
> **Picture:** instead of everyone in the country driving to one big warehouse, the company keeps small shops in every town stocked with the things people buy most.

- A video site in one data centre: users far away wait for every round trip, and the data centre pays for every byte. A CDN puts **edge servers** in many **PoPs** (points of presence) near users.
- The interviewer wants: requirements, estimates, how users find a PoP, the caching rules, the cache itself, protecting the origin, and failures.

## 2. Key definitions
> **In one line:** the vocabulary of the CDN round.
>
> **Picture:** labels on the map of shops and the warehouse.

| Term | Meaning |
|---|---|
| Origin | the customer's real servers that hold the true content |
| PoP (point of presence) | a site with many edge servers in one city or exchange |
| Edge server | a server in a PoP that caches content and answers users |
| Cache hit / miss | the object was / was not in the cache |
| Hit ratio | hits ÷ requests; **byte** hit ratio counts bytes instead of requests |
| Origin offload | the share of traffic the origin no longer serves |
| TTL (time to live) | how long a cached copy counts as fresh |
| Stale | a cached copy past its TTL |
| Revalidation | asking the origin "has it changed?" (`If-None-Match` / `If-Modified-Since`, answered `304 Not Modified`) |
| Cache key | what identifies one cached object, usually host + path + chosen query parameters (+ chosen headers) |
| Origin shield / tier 2 | a middle cache layer that edge PoPs ask before the origin |
| Request coalescing | when many requests miss the same object at once, send **one** origin fetch and let the rest wait for it |
| Stale-while-revalidate | answer with the stale copy at once while one background fetch refreshes it |
| Purge / invalidation | removing an object (or a tag of objects) from caches before its TTL ends |
| Anycast | the same IP address announced from many PoPs; internet routing takes each user to a nearby one |
| Zipf popularity | a few objects get most requests; the k-th most popular gets about 1/k^s of the top one's traffic |

## 3. Step 1: requirements
> **In one line:** decide what is served, to whom, how fast, and what freshness means.
>
> **Picture:** the list the shop owner writes before opening shops.

**Functional:**
- Serve static files (images, scripts, downloads) and video segments over HTTPS from the edge.
- Cache by rules from the origin's headers (`Cache-Control`) and the customer's settings.
- Purge by URL, prefix or tag within seconds to a minute.
- Optional: cache some API responses for short times; serve stale copies when the origin is down.
- Logs and metrics per customer (hits, bytes, errors).

**Non-functional:**
- Low latency: the first byte in tens of milliseconds for most users.
- High hit ratio (often 90 % or more of bytes for static content), so the origin stays small.
- Availability above the origin's: a PoP or a server failing should not be visible.
- Huge bandwidth at peak (big events, game launches).
- Correctness: never serve one user's private response to another.

**Out of scope today:** video encoding, DRM, edge computing (running customer code), the billing system.

## 4. Step 2: estimates
> **In one line:** the bandwidth is the big number; servers, origin offload and distance follow from it.
>
> **Picture:** counting trucks before building roads.

```java
// Back-of-the-envelope numbers for a CDN: peak egress, servers, origin load by hit ratio, and latency from distance.
public class CdnEstimates {
    public static void main(String[] a) {
        double users = 50e6, gbPerUserDay = 1.5, peakFactor = 3;              // assumptions to state out loud
        double avgGbps = users * gbPerUserDay * 8 / 86_400, peakTbps = avgGbps * peakFactor / 1000;
        System.out.printf("traffic: %,.0f users x %.1f GB/day = %,.0f Gbps on average, %.1f Tbps at a %.0fx peak%n", users, gbPerUserDay, avgGbps, peakTbps, peakFactor);
        double serverGbps = 40, util = 0.6;
        System.out.printf("servers: at %.0f Gbps each kept %.0f%% busy: %,.0f servers at peak (spread over PoPs, plus spares)%n", serverGbps, util * 100, Math.ceil(peakTbps * 1000 / (serverGbps * util)));
        for (double hit : new double[]{0.80, 0.90, 0.95, 0.99}) System.out.printf("  byte hit ratio %.0f%%: origin serves %,.0f Gbps at peak (%.0fx less than without a CDN)%n", hit * 100, peakTbps * 1000 * (1 - hit), 1 / (1 - hit));
        double fibreKmPerMs = 200;                                              // light in fibre: about 200,000 km/s
        for (double km : new double[]{50, 500, 2_000, 8_000, 14_000}) System.out.printf("  %,6.0f km away: round trip %.1f ms in fibre at best; a new connection needs 2 round trips (TCP, then TLS 1.3) before the request can be sent = %.0f ms%n", km, 2 * km / fibreKmPerMs, 4 * km / fibreKmPerMs);
        double objects = 100e6, avgMb = 2;
        System.out.printf("catalogue: %,.0f objects x %.0f MB = %.0f TB; an edge with 100 TB of disk can hold %.0f%% of it, so the hit ratio depends on popularity%n", objects, avgMb, objects * avgMb / 1e6, 100 / (objects * avgMb / 1e6) * 100);
    }
}
```

Real output (JDK 21):

```text
traffic: 50,000,000 users x 1.5 GB/day = 6,944 Gbps on average, 20.8 Tbps at a 3x peak
servers: at 40 Gbps each kept 60% busy: 869 servers at peak (spread over PoPs, plus spares)
  byte hit ratio 80%: origin serves 4,167 Gbps at peak (5x less than without a CDN)
  byte hit ratio 90%: origin serves 2,083 Gbps at peak (10x less than without a CDN)
  byte hit ratio 95%: origin serves 1,042 Gbps at peak (20x less than without a CDN)
  byte hit ratio 99%: origin serves 208 Gbps at peak (100x less than without a CDN)
      50 km away: round trip 0.5 ms in fibre at best; a new connection needs 2 round trips (TCP, then TLS 1.3) before the request can be sent = 1 ms
     500 km away: round trip 5.0 ms in fibre at best; a new connection needs 2 round trips (TCP, then TLS 1.3) before the request can be sent = 10 ms
   2,000 km away: round trip 20.0 ms in fibre at best; a new connection needs 2 round trips (TCP, then TLS 1.3) before the request can be sent = 40 ms
   8,000 km away: round trip 80.0 ms in fibre at best; a new connection needs 2 round trips (TCP, then TLS 1.3) before the request can be sent = 160 ms
  14,000 km away: round trip 140.0 ms in fibre at best; a new connection needs 2 round trips (TCP, then TLS 1.3) before the request can be sent = 280 ms
catalogue: 100,000,000 objects x 2 MB = 200 TB; an edge with 100 TB of disk can hold 50% of it, so the hit ratio depends on popularity
```

- **Bandwidth drives everything:** 50 M users × 1.5 GB a day averages about 6.9 Tbps; at a 3× peak that is 20.8 Tbps, about 869 servers of 40 Gbps kept 60 % busy (before spares and before splitting over PoPs).
- **Hit ratio is leverage:** going from 90 % to 99 % byte hit ratio cuts the origin's peak from 2,083 Gbps to 208 Gbps (10× less). Each extra "nine" matters more than it looks.
- **Distance:** light in fibre covers about 200 km per ms, so 8,000 km is at least an 80 ms round trip, and a new HTTPS connection needs 2 round trips before the request is even sent. Ending TCP and TLS at a PoP 50 km away turns 160 ms of handshakes into about 1 ms; the edge then uses already-open connections to the origin.
- **The catalogue doesn't fit:** 200 TB of objects vs 100 TB of disk per edge, so what gets kept (section 10) decides the hit ratio.

## 5. Step 3: the API
> **In one line:** users only see normal HTTP GETs; customers get a control API.
>
> **Picture:** the shop counter for shoppers and the back office for suppliers.

```text
Users (data plane):
  GET https://cdn.example.com/img/cat.jpg?w=400      -> 200 + body, or 304, with Age / Cache-Control headers
  GET .../video/123/seg-7.ts  Range: bytes=0-1048575 -> 206 Partial Content

Customers (control plane):
  PUT  /v1/services/{id}/config     { origin, cacheKeyRules, ttlRules, tls cert, ... }
  POST /v1/services/{id}/purge      { urls: [...] } | { prefix: "/img/" } | { tags: ["product-42"] }  -> purgeId
  GET  /v1/purges/{purgeId}         -> { status: "done", pops: 300/300 }
  GET  /v1/services/{id}/stats?from=&to=
```

## 6. Step 4: the data model
> **In one line:** each edge has a cache index in memory plus objects on disk; configs and purges are pushed from a central control plane.
>
> **Picture:** every shop has a stock list on the counter and boxes in the back room; head office sends price lists and recall notices.

| Data | Where | Shape |
|---|---|---|
| Cache index | edge RAM | cache key hash → { disk location, size, stored at, TTL, ETag, Vary } |
| Objects | edge SSD/HDD (hot ones in RAM) | bytes, often split into chunks (for example 1–2 MB) so ranges can be cached |
| Customer config | central DB, pushed to every PoP | origin address, rules, certificates |
| Purge requests | central log, pushed to every PoP | (customer, URL/prefix/tag, time) |
| Logs | streamed from edges to a pipeline | one line per request; aggregated per customer |

- Purge by tag needs the edge to remember the tags of each object (from a header such as `Surrogate-Key` or `Cache-Tag`, as I know them): tag → set of cache keys.

## 7. Step 5: the high-level design
> **In one line:** route the user to a nearby PoP, hash the URL to one server there, answer from cache or go up through the shield to the origin.
>
> **Picture:** the town shop, then the regional warehouse, then the factory.

```text
 user ──DNS / anycast──> PoP (Mumbai)
                          [load balancer] --hash(URL)--> edge server 7 (RAM + SSD cache)
                                                             | miss
                                                             v
                                                  regional shield (Singapore)  -- one shared cache for many PoPs
                                                             | miss
                                                             v
                                                          origin (customer)
 control plane: config, certificates, purges ──push──> every PoP ;  logs <──stream── every PoP
```

1. The user resolves `cdn.example.com`; DNS or anycast picks a nearby healthy PoP (section 8).
2. The PoP's load balancer hashes the cache key to one server, so each object is stored once per PoP (section 13).
3. That server checks its cache: fresh → answer; stale → revalidate or serve stale; missing → ask the shield.
4. The shield does the same and goes to the origin only on its own miss, with coalescing (section 12).

## 8. Deep dive: getting the user to a nearby PoP (as I know it, not run)
> **In one line:** either DNS answers with a different PoP's address per user, or every PoP announces the same address and routing picks the nearest.
>
> **Picture:** a phone operator that sends you to the nearest shop, versus one shop phone number that every shop answers.

| Method | How | Good | Weak |
|---|---|---|---|
| GeoDNS | the DNS server looks at the resolver's location (or the EDNS client subnet) and returns a nearby PoP's IP | fine control per customer, can steer away from busy PoPs | DNS caching (TTL) slows changes; the resolver may be far from the user |
| Anycast | the same IP announced via BGP from every PoP | simple, fast failover, absorbs DDoS across PoPs | routing picks "network-nearest", not always fastest; little control |
| Both | anycast for DNS servers, GeoDNS or anycast for content | common in practice | more moving parts |

- Health checks remove a failing PoP from DNS answers or withdraw its BGP announcement.

## 9. Deep dive: cache keys and how long to cache (as I know it, not run)
> **In one line:** the cache key decides what counts as "the same object"; `Cache-Control` decides whether and how long it may be cached.
>
> **Picture:** the label on the box, and the "best before" date on it.

**Cache key:**
- Default: scheme + host + path + query string. Normalise it: sort query parameters, drop tracking ones (`utm_*`), lower-case the host. Otherwise `?a=1&b=2` and `?b=2&a=1` are cached twice and the hit ratio falls.
- `Vary: Accept-Encoding` means separate copies per encoding (gzip / br). `Vary: User-Agent` or `Vary: Cookie` can split the cache into thousands of copies: normalise to a few buckets or avoid.

**Freshness from the origin's headers (RFC 9111):**

| Header | Meaning for a shared cache like a CDN |
|---|---|
| `Cache-Control: max-age=600` | fresh for 600 s |
| `s-maxage=3600` | overrides max-age for shared caches only |
| `no-store` | do not store at all |
| `no-cache` | may store, but must revalidate before every use |
| `private` | only the user's browser may store it; a CDN must not |
| `stale-while-revalidate=30` | may serve stale for 30 s while refreshing in the background |
| `stale-if-error=86400` | may serve stale for a day if the origin fails |
| `ETag` / `Last-Modified` | lets the edge revalidate cheaply and get a 304 |
| `Set-Cookie` in the response | most CDNs don't cache it by default |

- **Versioned URLs beat purges:** `app.3f9c2.js` can be cached for a year (`immutable`); a new release is a new URL, so no purge is needed.

## 10. Deep dive: what to keep when the disk is full
> **In one line:** popularity is very skewed, so a small cache catches a big share; LFU does best on steady popularity, and refusing one-hit wonders helps small caches.
>
> **Picture:** a shop shelf: keep the bestsellers, and don't fill the shelf with something one customer asked for once.

```java
import java.util.*;

// Zipf-popular requests against an edge cache: LRU vs LFU vs LRU that admits an object only on its second request.
public class CacheSim {
    static int[] zipf(int n, double s, int count, long seed) {                  // inverse-CDF sampling from a precomputed table
        double[] cdf = new double[n]; double sum = 0; for (int i = 0; i < n; i++) { sum += 1 / Math.pow(i + 1, s); cdf[i] = sum; }
        Random r = new Random(seed); int[] out = new int[count];
        for (int k = 0; k < count; k++) { double u = r.nextDouble() * sum; int lo = 0, hi = n - 1; while (lo < hi) { int m = (lo + hi) >>> 1; if (cdf[m] < u) lo = m + 1; else hi = m; } out[k] = lo; }
        return out;
    }
    static double lru(int[] req, int cap, boolean secondHit) {
        LinkedHashMap<Integer, Boolean> c = new LinkedHashMap<>(16, 0.75f, true); Set<Integer> seen = new HashSet<>(); long hit = 0;
        for (int x : req) {
            if (c.get(x) != null) { hit++; continue; }
            if (secondHit && seen.add(x)) continue;                             // first sighting: remember it, don't cache it yet
            c.put(x, true); if (c.size() > cap) { Iterator<Integer> it = c.keySet().iterator(); it.next(); it.remove(); }
        }
        return (double) hit / req.length;
    }
    static double lfu(int[] req, int cap) {                                     // evict the smallest count (ties: oldest insert)
        Map<Integer, long[]> c = new HashMap<>(); TreeSet<long[]> order = new TreeSet<>((p, q) -> p[0] != q[0] ? Long.compare(p[0], q[0]) : Long.compare(p[1], q[1]));
        long hit = 0, tick = 0;
        for (int x : req) {
            long[] e = c.get(x); tick++;
            if (e != null) { hit++; order.remove(e); e[0]++; order.add(e); continue; }
            if (c.size() == cap) { long[] v = order.pollFirst(); c.remove((int) v[2]); }
            e = new long[]{1, tick, x}; c.put(x, e); order.add(e);
        }
        return (double) hit / req.length;
    }
    public static void main(String[] a) {
        int n = 1_000_000, count = 5_000_000; int[] req = zipf(n, 0.9, count, 33);
        Map<Integer, Integer> freq = new HashMap<>(); for (int x : req) freq.merge(x, 1, Integer::sum);
        long once = freq.values().stream().filter(v -> v == 1).count();
        int[] top = freq.values().stream().sorted(Comparator.reverseOrder()).mapToInt(Integer::intValue).toArray(); long top1 = 0; for (int i = 0; i < n / 100 && i < top.length; i++) top1 += top[i];
        System.out.printf("%,d requests over %,d objects (Zipf s = 0.9): %,d distinct objects requested, %,d of them only once; the top 1%% of objects get %.1f%% of requests%n",
            count, n, freq.size(), once, 100.0 * top1 / count);
        System.out.println("cache size (objects)   LRU      LFU      LRU + admit on 2nd request");
        for (int cap : new int[]{10_000, 50_000, 100_000, 200_000}) System.out.printf("  %,8d (%4.1f%%)   %5.1f%%   %5.1f%%   %5.1f%%%n", cap, 100.0 * cap / n, 100 * lru(req, cap, false), 100 * lfu(req, cap), 100 * lru(req, cap, true));
    }
}
```

Real output (JDK 21):

```text
5,000,000 requests over 1,000,000 objects (Zipf s = 0.9): 731,553 distinct objects requested, 278,599 of them only once; the top 1% of objects get 51.7% of requests
cache size (objects)   LRU      LFU      LRU + admit on 2nd request
    10,000 ( 1.0%)    39.5%    48.3%    41.6%
    50,000 ( 5.0%)    55.3%    61.6%    57.5%
   100,000 (10.0%)    63.3%    67.8%    64.9%
   200,000 (20.0%)    72.0%    74.5%    71.8%
```

- **Skew:** the top 1 % of objects got 51.7 % of requests, and 278,599 objects were asked for exactly once. Caching those one-time objects only pushes useful ones out.
- **Size vs hit ratio:** caching 1 % of the catalogue gave 39.5–48.3 % hits; 20 % gave 72–74.5 %. Returns diminish: each doubling adds less.
- **LFU beat LRU at every size here** because the simulated popularity never changes. Real popularity shifts (today's news, a new episode), and plain LFU keeps old favourites too long, so real caches use mixes (as I know it: LFU with ageing, segmented LRU, TinyLFU-style admission).
- **Admit on second request** helped the small caches (39.5 → 41.6 % at 10,000 objects) but was slightly **worse** at 200,000 (72.0 → 71.8 %): with a big cache, the first miss it refuses to store costs more than the pollution it avoids. Measure; don't assume. (The program remembers "seen once" in an unbounded set; real systems use a Bloom filter or a small counting sketch.)
- Byte hit ratio needs sizes too: a 4 GB file and a 4 KB icon both count as one hit here.

## 11. Deep dive: tiered caching with an origin shield
> **In one line:** many PoPs each miss the same objects separately; a shared middle tier turns those many misses into one origin fetch.
>
> **Picture:** twenty town shops order from one regional warehouse instead of each phoning the factory.

```java
import java.util.*;

// 20 edge PoPs with their own caches, with and without a regional shield cache in front of the origin.
public class Tiered {
    static final class Lru { final int cap; final LinkedHashMap<Integer, Boolean> m = new LinkedHashMap<>(16, 0.75f, true);
        Lru(int cap) { this.cap = cap; }
        boolean get(int k) { if (m.get(k) != null) return true; m.put(k, true); if (m.size() > cap) { var it = m.keySet().iterator(); it.next(); it.remove(); } return false; } }   // miss: fetch and keep
    public static void main(String[] a) {
        int n = 1_000_000, pops = 20, perPop = 250_000; int[] req = CacheSim.zipf(n, 0.9, pops * perPop, 34);
        for (int shieldCap : new int[]{0, 100_000, 300_000}) {
            Lru[] edge = new Lru[pops]; for (int i = 0; i < pops; i++) edge[i] = new Lru(20_000); Lru shield = shieldCap > 0 ? new Lru(shieldCap) : null;
            long edgeMiss = 0, origin = 0;
            for (int k = 0; k < req.length; k++) {
                int pop = k % pops;                                             // requests spread evenly over the PoPs
                if (edge[pop].get(req[k])) continue;
                edgeMiss++;
                if (shield == null || !shield.get(req[k])) origin++;
            }
            System.out.printf("%s: edge hit ratio %.1f%%, origin fetches %,d (%.1f%% of %,d requests)%n", shieldCap == 0 ? "no shield                 " : String.format("shield of %,7d objects", shieldCap),
                100 - 100.0 * edgeMiss / req.length, origin, 100.0 * origin / req.length, req.length);
        }
        Lru one = new Lru(20 * 20_000); long miss = 0; for (int x : req) if (!one.get(x)) miss++;
        System.out.printf("for comparison, one cache with all 20 PoPs' space (400,000 objects): hit ratio %.1f%% (each PoP caches the same popular objects again)%n", 100 - 100.0 * miss / req.length);
    }
}
```

Real output (JDK 21):

```text
no shield                 : edge hit ratio 44.9%, origin fetches 2,756,343 (55.1% of 5,000,000 requests)
shield of 100,000 objects: edge hit ratio 44.9%, origin fetches 1,832,814 (36.7% of 5,000,000 requests)
shield of 300,000 objects: edge hit ratio 44.9%, origin fetches 1,139,638 (22.8% of 5,000,000 requests)
for comparison, one cache with all 20 PoPs' space (400,000 objects): hit ratio 80.8% (each PoP caches the same popular objects again)
```

- With 20 PoPs of 20,000 objects each, the edges hit 44.9 % in every case (the shield doesn't change the edges); without a shield **55.1 %** of all requests went to the origin.
- A shield of 100,000 objects cut that to 36.7 %, and 300,000 to 22.8 %. The origin sees fewer, more predictable fetches from a few shield locations instead of hundreds of PoPs.
- **Why one big cache would do better (80.8 %):** the 20 PoPs each keep their own copy of the same popular objects, so the total space holds far fewer distinct objects. That's the price of being close to users; the shield gets some of it back.
- Cost: a shield miss adds a hop (more latency on misses), and the shield must not become a single point of failure (two shields, fall back to the origin).

## 12. Deep dive: when a popular object expires (the stampede)
> **In one line:** at the moment a hot object expires, every request misses together; without protection they all go to the origin.
>
> **Picture:** the shop's last newspaper is sold, and every customer in the queue phones the printer separately.

```java
import java.util.*;

// One popular object, 2 requests every millisecond for 30 s, a 10 s TTL and an origin that takes 300 ms:
// no protection vs request coalescing vs stale-while-revalidate.
public class Coalescing {
    public static void main(String[] a) {
        int perMs = 2, originMs = 300, ttlMs = 10_000, durationMs = 30_000;
        for (String mode : new String[]{"no protection", "coalescing", "stale-while-revalidate"}) {
            long freshUntil = -1; boolean haveCopy = false; List<Long> inFlight = new ArrayList<>();
            long fetches = 0, waited = 0, stale = 0, fresh = 0, maxInFlight = 0;
            for (long t = 0; t < durationMs; t++) {
                for (Iterator<Long> it = inFlight.iterator(); it.hasNext(); ) { long end = it.next(); if (end <= t) { it.remove(); freshUntil = Math.max(freshUntil, end + ttlMs); haveCopy = true; } }
                for (int i = 0; i < perMs; i++) {
                    if (t < freshUntil) { fresh++; continue; }
                    boolean fetching = !inFlight.isEmpty();
                    switch (mode) {
                        case "no protection" -> { inFlight.add(t + originMs); fetches++; waited++; }           // every miss goes to the origin
                        case "coalescing" -> { if (!fetching) { inFlight.add(t + originMs); fetches++; } waited++; }   // one fetch, everyone waits for it
                        default -> {
                            if (!fetching) { inFlight.add(t + originMs); fetches++; }
                            if (haveCopy) stale++; else waited++;                // serve the old copy at once while refreshing
                        }
                    }
                }
                maxInFlight = Math.max(maxInFlight, inFlight.size());
            }
            System.out.printf("%-23s origin fetches %,5d (at most %,4d at once); requests: %,6d fresh, %,5d waited for the origin, %,4d answered stale%n", mode, fetches, maxInFlight, fresh, waited, stale);
        }
    }
}
```

Real output (JDK 21):

```text
no protection           origin fetches 1,800 (at most  600 at once); requests: 58,200 fresh, 1,800 waited for the origin,    0 answered stale
coalescing              origin fetches     3 (at most    1 at once); requests: 58,200 fresh, 1,800 waited for the origin,    0 answered stale
stale-while-revalidate  origin fetches     3 (at most    1 at once); requests: 58,200 fresh,   600 waited for the origin, 1,200 answered stale
```

- One object, 2 requests per ms, 300 ms origin time, 10 s TTL, 30 s run. **No protection:** each expiry sends 600 requests to the origin at once (2/ms × 300 ms), 1,800 fetches in total. A busy origin under that load slows down, which makes the window longer and the pile bigger.
- **Coalescing:** only 3 origin fetches (one per expiry), but the 1,800 requests still **wait** 0–300 ms for that fetch. The origin is safe; users still see slow responses at each expiry.
- **Stale-while-revalidate:** after the first cold start (600 waits, nothing stale to serve yet), the 1,200 requests at the next two expiries were answered at once with the old copy while one fetch refreshed it. Also 3 fetches.
- Per server is not enough: the same stampede happens across servers and PoPs, which the shield (section 11) coalesces again.
- Other tools (as I know them): refresh early with a little randomness before expiry; `stale-if-error` to ride out origin outages; rate-limit origin fetches per customer.

## 13. Deep dive: spreading objects over the servers of one PoP
> **In one line:** hash the URL to pick the server so each object lives on one server; a consistent-hash ring keeps most objects in place when servers come and go.
>
> **Picture:** shelves in a big shop: each product has its own shelf, and adding a shelf should move only a few products.

```java
import java.util.*;

// Spreading URLs over the servers of one PoP: modulo N vs a consistent-hash ring, when a server is added, and load balance with virtual nodes.
public class HashRing {
    static long h(String s) { long x = 1125899906842597L; for (int i = 0; i < s.length(); i++) x = 31 * x + s.charAt(i); x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; return x; }
    static TreeMap<Long, Integer> ring(int servers, int vnodes) { TreeMap<Long, Integer> r = new TreeMap<>(); for (int s = 0; s < servers; s++) for (int v = 0; v < vnodes; v++) r.put(h("server-" + s + "#" + v), s); return r; }
    static int owner(TreeMap<Long, Integer> r, long k) { Map.Entry<Long, Integer> e = r.ceilingEntry(k); return (e != null ? e : r.firstEntry()).getValue(); }
    public static void main(String[] a) {
        int keys = 200_000; long[] k = new long[keys]; for (int i = 0; i < keys; i++) k[i] = h("/video/" + i + "/seg-7.ts");
        int moved = 0; for (long x : k) if (Math.floorMod(x, 10) != Math.floorMod(x, 11)) moved++;
        System.out.printf("10 -> 11 servers, hash mod N: %.1f%% of URLs move to another server (their caches start cold)%n", 100.0 * moved / keys);
        for (int vn : new int[]{1, 10, 100, 1000}) {
            TreeMap<Long, Integer> r10 = ring(10, vn), r11 = ring(11, vn); int mv = 0; int[] load = new int[10];
            for (long x : k) { int o = owner(r10, x); load[o]++; if (o != owner(r11, x)) mv++; }
            int mx = Arrays.stream(load).max().getAsInt(), mn = Arrays.stream(load).min().getAsInt();
            System.out.printf("ring with %4d virtual nodes per server: %.1f%% move (ideal 1/11 = 9.1%%); busiest server %.2fx the average, quietest %.2fx%n", vn, 100.0 * mv / keys, mx / (keys / 10.0), mn / (keys / 10.0));
        }
    }
}
```

Real output (JDK 21):

```text
10 -> 11 servers, hash mod N: 90.9% of URLs move to another server (their caches start cold)
ring with    1 virtual nodes per server: 18.2% move (ideal 1/11 = 9.1%); busiest server 2.10x the average, quietest 0.02x
ring with   10 virtual nodes per server: 8.0% move (ideal 1/11 = 9.1%); busiest server 1.65x the average, quietest 0.60x
ring with  100 virtual nodes per server: 8.7% move (ideal 1/11 = 9.1%); busiest server 1.13x the average, quietest 0.90x
ring with 1000 virtual nodes per server: 9.5% move (ideal 1/11 = 9.1%); busiest server 1.06x the average, quietest 0.94x
```

- **Modulo N:** adding an 11th server moved 90.9 % of URLs to a different server; their caches start cold and the origin is flooded.
- **Ring:** with 100–1,000 virtual nodes per server, 8.7–9.5 % moved, close to the ideal 1/11 = 9.1 %, and the busiest server held 1.06–1.13× the average. With one point per server the load was very uneven (2.10× vs 0.02×) and 18.2 % moved.
- **Hot objects:** one viral video can overload its single server; real systems copy very hot objects to several servers or keep them in every server's RAM (as I know it). Rendezvous (highest-random-weight) hashing is another common choice.

## 14. Purging, TLS and security (as I know it, not run)
> **In one line:** purges are pushed to every PoP; the edge holds customers' TLS keys and is the first line against attacks.
>
> **Picture:** a recall notice sent to every shop; locks and guards at each shop door.

- **Purge:** the control plane writes the purge to a log and pushes it to all PoPs (fan-out, retries, an acknowledgment per PoP); a status API reports progress. "Soft purge" marks objects stale (revalidate) instead of deleting, so the origin isn't hit by a full refetch.
- **TLS at the edge:** certificates and keys are stored in every PoP (or kept in a key server the edge asks for each handshake); automatic renewal is needed for thousands of customers.
- **Private data:** never cache responses with `private`, `Set-Cookie` or `Authorization` unless the customer explicitly says so; a cache-key mistake here leaks one user's page to others ("web cache deception").
- **Cache poisoning:** if an unkeyed header (for example `X-Forwarded-Host`) changes the response, an attacker can store a bad response for everyone; only cache on keyed inputs.
- **DDoS:** anycast spreads attack traffic over all PoPs; rate limits and WAF rules run at the edge; origins accept traffic only from CDN addresses.
- **Signed URLs / tokens:** for paid or private content, the edge checks an expiring signature (HMAC over path + expiry) without asking the origin.

## 15. Failures
> **In one line:** every layer fails; the user should mostly not notice.
>
> **Picture:** the shops' plan for storms, closed roads and a closed factory.

| Failure | Effect | Handling |
|---|---|---|
| One edge server dies | its share of objects is missing in that PoP | the ring moves only its share (section 13); health checks |
| A whole PoP fails | users there lose service | DNS/anycast send them to the next PoP |
| Shield down | edge misses go straight to the origin | a second shield; origin capacity for a while |
| Origin down | misses fail | serve stale (`stale-if-error`), custom error pages |
| Origin slow | misses pile up | coalescing, timeouts, limit concurrent origin fetches |
| Bad config pushed everywhere | global outage | staged rollouts (one PoP, one region, then all), fast rollback |
| Purge didn't reach some PoPs | old content in some cities | acknowledgments per PoP, retries, versioned URLs |
| Hot object | one server overloaded | copy hot objects to more servers, RAM tier |
| Disk fills with one-hit objects | hit ratio drops | admission filtering (section 10) |

## 16. Java built-ins used today, explained
> **In one line:** the library pieces in today's programs, what they do inside, and their cost.
>
> **Picture:** the tools in the shop's back room.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `new LinkedHashMap<>(16, 0.75f, true)` | a hash map plus a doubly linked list in **access order**; `get` moves the entry to the end | a hand-written LRU with a map + list | O(1) get/put |
| `keySet().iterator().next()` then `remove()` | the first entry = least recently used, removed | `removeEldestEntry` override | O(1) |
| `TreeSet<long[]>` with a comparator | a red-black tree ordered by (count, insert time) for LFU | frequency buckets (O(1) LFU) | O(log n) per change |
| `TreeMap.ceilingEntry(k)` | the first ring point ≥ k (wrap to `firstEntry`) | binary search over a sorted array | O(log points) |
| `Math.floorMod(x, n)` | modulo that is never negative for negative `x` | `((x % n) + n) % n` | O(1) |
| `Random(seed).nextDouble()` | the same sequence for the same seed | `SplittableRandom` | O(1) |
| binary search over a CDF array | inverse-CDF sampling of Zipf | alias method (O(1) per sample) | O(log n) per sample |
| `Map.merge(x, 1, Integer::sum)` | counts occurrences in one call | `getOrDefault` + `put` | O(1) average |
| `Iterator.remove()` | removes the current element during a loop without `ConcurrentModificationException` | `removeIf` | O(n) per remove on an `ArrayList` (elements shift); fine for the 0–600 in-flight fetches here |

## 17. Common mistakes
> **In one line:** what loses points in the round.
>
> **Picture:** the shops that went out of business.

1. Saying "just add a cache" without how users reach a nearby PoP.
2. Ignoring cache keys: query parameter order, tracking parameters and `Vary` splitting the cache.
3. Caching `private` or cookie-carrying responses for everyone.
4. Forgetting what happens when a hot object expires (stampede) or the origin is down (stale).
5. Placing objects with `hash mod N` inside a PoP.
6. Relying on purges for every release instead of versioned URLs.
7. Quoting only request hit ratio when the bill and origin load depend on **bytes**.
8. No shield, so hundreds of PoPs hit the origin for the same miss.
9. Pushing a config change to all PoPs at once.
10. Assuming LRU is always best, or that one trick (admission) always helps.

## 18. Every-corner checklist
> **In one line:** questions to settle before you finish.
>
> **Picture:** the shop inspector's list.

- What content: static, video, API? Sizes and popularity? Private parts?
- Peak bandwidth, number of PoPs, servers per PoP, disk per server.
- Routing: GeoDNS, anycast, both; failover time.
- Cache key normalisation and `Vary`; which headers and cookies are ignored.
- TTL rules, revalidation, stale-while-revalidate, stale-if-error.
- Eviction and admission; RAM vs disk tiers; byte vs request hit ratio.
- Shield tier and coalescing at each layer.
- Placement inside a PoP: consistent hashing, hot object copies.
- Purge: by URL/prefix/tag, how fast, how confirmed; soft purge.
- TLS keys, signed URLs, cache poisoning, DDoS, origin lock-down.
- Config rollout and rollback; logs and metrics.

## 19. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **Why does a CDN make pages faster?** Shorter round trips (handshakes end nearby), fewer bytes from the far origin, and warm connections from the edge to the origin.
2. **How does a user get to a nearby PoP?** GeoDNS returns a nearby IP, or anycast announces one IP from all PoPs and routing chooses.
3. **What is in a cache key?** Host, path and selected query parameters, plus any `Vary` headers; normalised so equal requests share an entry.
4. **max-age vs s-maxage vs no-cache vs no-store?** Freshness for all caches; for shared caches only; store but revalidate every time; never store.
5. **How do you update a cached file?** Prefer a new versioned URL; otherwise purge by URL or tag, or wait for the TTL.
6. **What is an origin shield?** A middle cache that PoPs ask before the origin, so one miss reaches the origin instead of one per PoP.
7. **What happens when a hot object expires?** All requests miss together; coalesce into one fetch and serve stale while revalidating.
8. **Why consistent hashing inside a PoP?** Adding a server moves about 1/N of objects instead of almost all.
9. **LRU or LFU?** LFU wins on steady popularity, LRU adapts to changes; real caches combine them, with admission filters.
10. **What is a one-hit wonder and why care?** An object requested once; storing it pushes useful objects out. Admit on the second request (it helped small caches in our run, not large ones).
11. **How do you serve private or paid content?** Signed URLs/tokens checked at the edge; never cache `private` responses for others.
12. **How do you cache big video files?** In chunks with range requests, so a seek fetches only the needed chunks.

## 20. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the shops' incident log.

1. **Origin CPU spikes every 10 minutes exactly.** A hot object's TTL expires and the stampede hits the origin: coalescing, stale-while-revalidate, jitter on TTLs.
2. **Hit ratio dropped from 95 % to 60 % after a marketing launch.** Links carry `utm_*` parameters that are part of the cache key: strip them from the key.
3. **A user saw another user's account page.** A response with `Set-Cookie`/private data was cached: honour `private`, never cache authenticated responses by default, purge.
4. **After adding servers to a PoP, the origin was flooded for an hour.** Placement used `hash mod N`: move to a consistent-hash ring.
5. **A new JS bundle was released but some users still get the old one.** Same URL, long TTL, purge missed PoPs: versioned file names.
6. **One viral video makes one edge server hot.** Copy the hot object to several servers or the RAM tier, or spread its chunks.
7. **The origin is down for 20 minutes; the site should stay up.** `stale-if-error` and a long stale window for static content.

## 21. Practice tasks
> **In one line:** estimates, designs and six Java problems are in [day-33-practice-problems.md](day-33-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A estimates, Part B designs (a video CDN, caching an API at the edge, a global purge system), Part C Java problems on an LRU cache with TTL, cache-key normalisation, `Cache-Control` decisions, a coalescing replay, a consistent-hash ring with virtual nodes and range/chunk caching.

## 22. Quick revision
> **In one line:** the CDN design on one card.
>
> **Picture:** the sticky note on the shop counter.

- PoPs near users; GeoDNS or anycast to get there; end TCP/TLS nearby (160 ms of handshakes at 8,000 km became about 1 ms at 50 km).
- Bandwidth sizes everything: 20.8 Tbps peak → about 869 servers of 40 Gbps; 99 % vs 90 % byte hit ratio = 10× less origin traffic.
- Cache key: normalise query parameters, careful with `Vary`; `Cache-Control`: max-age, s-maxage, no-cache, no-store, private, stale-while-revalidate, stale-if-error.
- Skew: top 1 % of objects = 51.7 % of requests; LFU > LRU on steady popularity; admit-on-2nd helps small caches only (in our run).
- Shield: origin share 55.1 % → 22.8 % with a 300,000-object shield.
- Stampede: 1,800 origin fetches → 3 with coalescing; stale-while-revalidate also removes the waiting.
- Placement: mod N moves 90.9 %; a ring with 100+ vnodes moves about 9 % with even load.
- Versioned URLs instead of purges; staged config rollouts; never cache private responses.
