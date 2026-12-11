# System Design Day 76: A DNS Service (the system that turns names into addresses: recursive resolvers that cache answers for an ISP or a public service, authoritative servers that hold the zones of millions of domains behind anycast, and the TTLs, caches and defences that connect them; 1.2 million queries a second for 20 million subscribers; a hit rate of 59.5% with one shared cache and 34.2% when 20 servers cache separately; a record move that left 75% of resolvers on the old address after 15 minutes unless the TTL was lowered a day before; prefetch that cut waiting answers from 5,957 to 104; serve-stale that turned 1.2 million SERVFAILs during an outage into stale answers; and a random-subdomain flood of 6 million queries that aggressive NSEC caching cut to 6,001)

**Goal:**
- Design DNS from both sides: **recursive resolvers** that answer clients from cache and walk the hierarchy on a miss, and an **authoritative DNS service** that hosts millions of zones and answers for them from points of presence around the world.
- Know the trade-offs: TTL length vs agility, one shared cache vs a cache per server, prefetching vs upstream load, serving stale data vs failing, rate limits vs collateral damage, and UDP's speed vs its spoofability.
- Ready for: "Design a DNS service like Route 53 or Cloudflare DNS", "Design a public resolver like 8.8.8.8", "What happens when you type a URL?", "Why did our migration take hours to take effect?", "How do you protect DNS from DDoS?", "What is cache poisoning and how is it prevented?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real DNS server was involved: query rates, popularity, TTLs, delays, capacities and resolver behaviour are assumptions fed to arithmetic or to a seeded simulation. What I say about RFCs, BIND, Unbound, Route 53, Cloudflare, Google Public DNS and past incidents is as I know them.
- `DnsEstimates` and `DnsSim` print the same output every run: the same md5 on 6 runs (`a5124b2b` and `6586ed6f`), and the pasted outputs are a 7th.
- `DnsBench` encodes and decodes real RFC 1035 wire-format messages in Java and checks 10,000 round trips; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`DnsSim`):**
  - **Cache hit rate:** 3,000,000 queries in one hour for 1,000,000 names with Zipf popularity (s = 0.9), every name with the same TTL, starting from an empty cache: TTLs of 30 s, 300 s and 1 hour; an LRU cache of 10,000 or 100,000 names; and 20 servers that each cache on their own with queries spread at random.
  - **Moving a record:** 10,000 resolvers each hold a copy of a popular record fetched at a random point of its life. Assumed: 97.5% honour TTLs, 2% stretch any TTL to at least an hour, 0.5% keep answers for 24 hours. Three plans: keep a TTL of 1 hour, lower it to 60 s at the move, or lower it to 60 s a day before.
  - **One hot name:** 2,000 queries a second spread over 20 resolver servers for an hour, TTL 60 s, 40 ms to the authoritative server. Three behaviours: every miss asks upstream; one fetch per server at a time (coalescing); coalescing plus a background refresh when a query arrives in the last 10% of the TTL (prefetch). Then the authoritative servers are unreachable from minute 20 to 30 (a fetch fails after 2 s), with and without serving the expired answer for 30 s after a failed refresh (serve-stale). Failures aren't cached and clients don't retry.
  - **A random-subdomain flood:** 20,000 queries a second for random 12-letter names under `victim.example` for 5 minutes, plus 500 a second for its 1,000 real names (TTL 60 s), through one resolver; the zone's servers answer at most 5,000 queries a second and drop the rest. Three resolver behaviours: no defence; aggressive use of cached NSEC records, which prove that no name exists between two real ones; and a limit of 1,000 fetches a second for the zone.
  - **Poisoning odds:** the formula for the chance of guessing a transaction ID, checked by 20,000 simulated attacks in a small space.
- **What I changed after a run:** nothing in the programs. Two results need care when read:
  - **"Lowered to 60 s at the move" equals "unchanged" by construction:** in the model, every copy cached before the move carries the old TTL. The simulation doesn't discover that; it shows its size.
  - **The 7 ns cache lookup** looks up the same `String` objects that were stored, so the hash is cached and `equals` is an identity check. The full path, which builds a new name from the packet, is the number to use.
- **What the runs showed:**
  - **Sizing:** 20 million subscribers sending 5,000 queries a day each are 1,157,407 queries a second on average and 2,314,815 at peak; at an 85% hit rate, 347,222 a second at peak go upstream. A managed authoritative provider with 10 million zones holds 75 GB of zone data at each of its 50 points of presence. A 1 Tb/s flood of 100-byte packets is 1.25 billion packets a second, 25 million per point of presence.
  - **Caching:** one shared cache answered 39.7%, 59.5% and 80.5% of queries from cache with TTLs of 30 s, 5 minutes and 1 hour; an LRU of 100,000 names, 58.9%; 20 servers with their own caches, 34.2%.
  - **Moving a record:** with a 1-hour TTL, 75.0% of resolvers still gave the old address after 15 minutes; lowering the TTL at the move changed nothing; lowering it a day before left 2.5% after 1 minute (the resolvers that stretch TTLs), and 0.5% (the 24-hour ones) until the end of the day.
  - **Hot names:** coalescing cut upstream fetches from 5,985 to 1,200; prefetch cut the answers that waited for upstream from 5,957 to 104 for 1,340 fetches. During the 10-minute outage, coalescing alone gave 1,199,150 SERVFAILs; with serve-stale, 0, and 1,215,366 stale answers.
  - **The flood:** with no defence the resolver sent 6,019,807 queries to the victim's servers and 90.2% of queries for real names were answered; with aggressive NSEC caching, 6,001 queries and 100%; with a per-zone limit, 300,000 queries and 59.3%.
  - **Poisoning:** with a 16-bit ID and 100 forged answers per race, 454 races give an attacker a 50% chance; with a random source port as well, 12,824,694. The simulation agreed with the formula: 50.5% within 69 races against 50.0%.
  - **Timed:** decoding a query's name, looking it up and encoding the answer took 200–225 ns in Java, about 4.4–5.0 million answers a second on one core, before any networking.
- It builds on Day 3 (caching), Day 33 (CDN), Day 49 (distributed cache), Day 51 (load balancer) and Day 63 (service discovery).

---

## 1. The problem
> **In one line:** answer billions of lookups a day in milliseconds, mostly from caches you don't control, for records whose owners want to change them at any moment.
>
> **Picture:** a country's directory enquiries: local operators who remember recent numbers, a chain of regional directories they ask when they don't, and the companies that publish their own numbers.

DNS is a hierarchy of delegation. The root servers know who answers for `.com`; the `.com` servers know who answers for `example.com`; `example.com`'s authoritative servers know the address of `www.example.com`. A **recursive resolver** (your ISP's, or a public one) walks that chain on a miss and caches every answer for as long as its **TTL** allows, so most queries never leave the resolver. Two different systems come out of this: resolvers, whose problem is caching, upstream load and abuse from clients, and authoritative services, whose problem is serving millions of zones from everywhere, absorbing floods, and making changes take effect. The TTL ties them together: it is the owner's promise of how long an answer may be reused, and the reason a change is never instant.

## 2. Key definitions
> **In one line:** the vocabulary of DNS.
>
> **Picture:** the directory's labels.

- **Zone:** the part of the name space one set of authoritative servers answers for, such as `example.com`.
- **Resource record (RR):** name, type, class, TTL and data: `A` (IPv4 address), `AAAA` (IPv6), `CNAME` (alias), `NS` (delegation), `MX` (mail), `TXT`, `SOA` (zone metadata), `DS` and `DNSKEY` (DNSSEC).
- **Authoritative server:** answers for its zones from its own data. **Recursive resolver:** answers clients by asking authoritative servers and caching. **Stub resolver:** the library on a device that asks a recursive resolver.
- **Referral:** an answer that says "ask these servers" (NS records plus their addresses, the **glue**).
- **TTL:** seconds an answer may be cached. **Negative caching:** caching "no such name" (NXDOMAIN) for the time the zone's SOA allows (RFC 2308).
- **Anycast:** many servers announcing the same IP address, so routing sends each client to a nearby one.
- **DNSSEC:** signatures over record sets, checked from the root down; **NSEC/NSEC3** records prove that a name doesn't exist by naming the existing names on either side of the gap.
- **SERVFAIL:** the resolver couldn't get an answer; **NXDOMAIN:** the name doesn't exist.

## 3. Step 1: requirements
> **In one line:** fast answers from cache, correct answers after changes, and survival under floods.
>
> **Picture:** the directory's service promises.

- **Resolver, functional:** answer A, AAAA, CNAME, MX, TXT and other queries over UDP and TCP (and DNS over TLS or HTTPS); recurse from the root with caching; validate DNSSEC; negative caching; filtering or policy (malware blocklists) for an ISP.
- **Authoritative service, functional:** host zones with an API and a console; changes visible at every point of presence within seconds; health-checked records and failover; weighted, latency-based and geographic answers; DNSSEC signing; zone transfers or import.
- **Non-functional (assumed):** resolver answers from cache in under 1 ms of server time and misses in under 100 ms typically; authoritative answers in under 10 ms from the nearest point of presence; 100% availability as the goal for authoritative DNS (a domain that doesn't resolve is down); absorb floods of 1 Tb/s.
- **Out of scope:** domain registration (registrars and registries) and the root and TLD servers themselves.

## 4. Step 2: estimates
> **In one line:** queries per subscriber, the cache hit rate, zone data per point of presence, and the size of floods.
>
> **Picture:** the directory's back-of-envelope ledger.

```java
public class DnsEstimates {                                                     // back-of-envelope sizing for DNS: an ISP's resolvers and a managed authoritative provider; every input is an assumption
    static final double K = 1e3, M = 1e6, G = 1e9;
    public static void main(String[] a) {
        System.out.println("1. an ISP's recursive resolvers");
        double subs = 20 * M, perSubDay = 5_000, peak = 2;                          // 20 million subscribers; 5,000 queries a day each reach the ISP (after device caches)
        double qps = subs * perSubDay / 86_400, hit = 0.85, perCore = 50 * K;       // an 85% cache hit rate; 50,000 queries a second per core including the network stack
        System.out.printf("   %,.0f subscribers x %,.0f queries a day = %,.0f a second on average, %,.0f at peak (x%.0f)%n", subs, perSubDay, qps, qps * peak, peak);
        System.out.printf("   cache hit rate %.0f%%: %,.0f queries a second go upstream at peak; misses wait for 1 to 3 round trips to authoritative servers%n", hit * 100, qps * peak * (1 - hit));
        double bytesPerQ = (40 + 28) + (100 + 28);                                  // a 40-byte question and a 100-byte answer, each with 28 bytes of IPv4 + UDP headers
        System.out.printf("   at %,.0f queries a second per core: %,.0f cores at peak, %d sites x (%d + 2 spare) servers of 16 cores%n", perCore, qps * peak / perCore, 6, (int) Math.ceil(qps * peak / perCore / 6 / 16));
        System.out.printf("   bandwidth: %.0f bytes per query and answer = %.1f Gb/s at peak%n", bytesPerQ, qps * peak * bytesPerQ * 8 / G);
        double live = 30 * M, entryB = 300;                                         // 30 million names live in the cache at once, 300 bytes each with overhead
        System.out.printf("   cache: %,.0f live names x %.0f B = %.1f GB per resolver if each holds everything; a shared cache layer or consistent hashing of names (Day 49) avoids a copy per server%n", live, entryB, live * entryB / G);

        System.out.println("2. a managed authoritative DNS provider");
        double zones = 10 * M, recs = 50, recB = 150, authQps = 1 * M, authPeak = 3, pops = 50;
        System.out.printf("   %,.0f zones x %.0f records x %.0f B = %.0f GB of zone data, held in memory at every point of presence%n", zones, recs, recB, zones * recs * recB / G);
        System.out.printf("   %,.0f queries a second on average, %,.0f at peak; over %.0f anycast points of presence %,.0f each at peak if evenly spread (they aren't)%n", authQps, authQps * authPeak, pops, authQps * authPeak / pops);
        double changes = 2_000;                                                     // record changes a second across all customers
        System.out.printf("   %,.0f record changes a second pushed to %.0f points of presence = %,.0f deliveries a second; a change visible everywhere in seconds, but cached answers live until their TTL ends%n", changes, pops, changes * pops);

        System.out.println("3. attacks");
        double attackTbps = 1.0, pkt = 100, popShare = 1 / pops, dropPps = 10 * M;  // a 1 Tb/s flood of 100-byte packets; a server drops 10 million packets a second in the kernel's fast path
        double pps = attackTbps * 1e12 / 8 / pkt;
        System.out.printf("   a %.0f Tb/s flood of %.0f-byte packets = %,.0f packets a second; spread over %.0f POPs by anycast %,.0f each = %.1f servers per POP just to drop it%n", attackTbps, pkt, pps, pops, pps * popShare, pps * popShare / dropPps);
        double q = 60, r = 3_000;                                                   // a 60-byte query with a spoofed source; a 3,000-byte answer (DNSSEC, ANY, large TXT)
        System.out.printf("   amplification through open resolvers: a %.0f B query, a %,.0f B answer = %.0fx; 10 Gb/s of spoofed queries becomes %.0f Gb/s at the victim%n", q, r, r / q, 10 * r / q);

        System.out.println("4. cache poisoning odds (an attacker races the real answer with N forged answers per attempt)");
        double n = 100, txid = 65_536, ports = 28_232;                              // 100 forged answers per race; a 16-bit ID; Linux's default ephemeral port range 32768-60999
        for (double space : new double[] { txid, txid * ports }) {
            double p = n / space, races = Math.log(0.5) / Math.log(1 - p);
            System.out.printf("   guess space %,.0f: %.6f%% per race, %,.0f races for a 50%% chance%s%n", space, p * 100, races, space == txid ? " (ID only)" : " (ID x source port)");
        }
    }
}
```

Real output (JDK 21):

```text
1. an ISP's recursive resolvers
   20,000,000 subscribers x 5,000 queries a day = 1,157,407 a second on average, 2,314,815 at peak (x2)
   cache hit rate 85%: 347,222 queries a second go upstream at peak; misses wait for 1 to 3 round trips to authoritative servers
   at 50,000 queries a second per core: 46 cores at peak, 6 sites x (1 + 2 spare) servers of 16 cores
   bandwidth: 196 bytes per query and answer = 3.6 Gb/s at peak
   cache: 30,000,000 live names x 300 B = 9.0 GB per resolver if each holds everything; a shared cache layer or consistent hashing of names (Day 49) avoids a copy per server
2. a managed authoritative DNS provider
   10,000,000 zones x 50 records x 150 B = 75 GB of zone data, held in memory at every point of presence
   1,000,000 queries a second on average, 3,000,000 at peak; over 50 anycast points of presence 60,000 each at peak if evenly spread (they aren't)
   2,000 record changes a second pushed to 50 points of presence = 100,000 deliveries a second; a change visible everywhere in seconds, but cached answers live until their TTL ends
3. attacks
   a 1 Tb/s flood of 100-byte packets = 1,250,000,000 packets a second; spread over 50 POPs by anycast 25,000,000 each = 2.5 servers per POP just to drop it
   amplification through open resolvers: a 60 B query, a 3,000 B answer = 50x; 10 Gb/s of spoofed queries becomes 500 Gb/s at the victim
4. cache poisoning odds (an attacker races the real answer with N forged answers per attempt)
   guess space 65,536: 0.152588% per race, 454 races for a 50% chance (ID only)
   guess space 1,850,212,352: 0.000005% per race, 12,824,694 races for a 50% chance (ID x source port)
```

- **Resolvers are small per query but huge in count:** 2.3 million queries a second at peak need about 46 cores at an assumed 50,000 queries a second per core including the network stack; the in-process work alone measured 89–100 times cheaper (section 11), and the rest of that allowance is an assumption. Six sites with spare servers are for latency and failure, not for capacity.
- **The hit rate sets the upstream load:** at 85%, 347,222 queries a second at peak leave the ISP; at 60% it would be 926,000.
- **Authoritative data fits in memory:** 75 GB at each point of presence, so every server answers without a database lookup; changes are pushed out, not pulled per query.
- **Floods dominate capacity planning:** 25 million packets a second per point of presence from one 1 Tb/s attack, and a 50x amplification turns 10 Gb/s of spoofed queries into 500 Gb/s at a victim, which is why open resolvers and large answers are a problem for everyone.

## 5. Step 3: the API
> **In one line:** the DNS protocol for queries, and a management API for zones and records.
>
> **Picture:** the enquiry line and the publishing desk.

As I know RFC 1035 and its successors:
```text
query (UDP port 53, TCP if the answer is truncated or large; DoT port 853; DoH over HTTPS):
  header: ID (16 bits), flags (QR, opcode, AA, TC, RD, RA, rcode), counts
  question: name as length-prefixed labels, type, class
  answer / authority / additional sections: records, names compressed with pointers
  EDNS(0): larger UDP sizes, the DO bit for DNSSEC, client subnet (ECS), cookies

management API (a managed provider):
  POST   /zones                              {name}                 -> zone id, assigned name servers
  GET    /zones/{id}/records?name=&type=
  PUT    /zones/{id}/records                 {name, type, ttl, values, routing policy, health check}  -> change id
  GET    /changes/{id}                       -> PENDING or INSYNC (visible at every point of presence)
  POST   /zones/{id}/dnssec                  -> keys; the DS record to publish at the parent
```
- **Changes are asynchronous:** an API call returns a change ID; "in sync" means every point of presence serves it, not that every resolver has forgotten the old answer.
- **Queries are idempotent and tiny:** one UDP packet each way for most answers (33 and 65 bytes for `www.example.com` with two addresses, section 11).

## 6. Step 4: the data model
> **In one line:** zones as record sets keyed by name and type, a change log, and in-memory copies at the edge.
>
> **Picture:** the master directory, its list of amendments, and a printed copy at every office.

- **`zone(id, name, account, serial, dnssec_keys, name_servers)`.**
- **`record_set(zone_id, name, type, ttl, values[], routing_policy, health_check_id)`:** the unit of change and of answering; one name and type, several values.
- **`change(id, zone_id, record_sets_before/after, created_at, status)`:** the ordered log that edge servers apply; the zone serial increases with each change.
- **Edge copy:** each point of presence holds every zone (or its shard) in memory, as a map from name to record sets plus a sorted name list for NSEC answers and wildcard lookups.
- **Resolver cache:** `(name, type, class) -> (records, expires_at, DNSSEC status)`, plus negative entries and the NS and glue it learned, in memory.

## 7. Step 5: the high-level design
> **In one line:** a control plane that stores zones and pushes changes, an anycast data plane that answers from memory, and resolvers with shared caches in front of clients.
>
> **Picture:** the head office prints amendments and sends them to every branch; the branches answer the phones.

```text
customers --API--> [control plane: zone DB + change log] --push changes--> [distribution: per-POP message streams]
                                                                                   |
   anycast IP (same address at 50 POPs)  <----------------------------------------- [POP: load balancer -> authoritative servers, zones in memory]
          ^
          | queries on a miss (1 to 3 round trips: root, TLD, zone; cached NS shortcut most of them)
          |
 [ISP / public resolver site: anycast front -> resolver servers -> shared cache layer (or consistent hashing by name)]
          ^
          | stub queries (UDP/TCP/DoT/DoH)
       devices
```
- **Authoritative POPs** are identical and stateless apart from the zone copies; anycast sends each resolver to a nearby one, and a POP that fails stops announcing the route.
- **Resolver sites** put many servers behind one anycast address; a **shared cache**, or sending each name to one server by consistent hashing, keeps the hit rate of one big cache (59.5% against 34.2% for 20 separate caches here).
- **Health-checked records:** health checkers from several regions decide whether a record is served, and the change goes out like any other.

## 8. Deep dive: caching and TTLs
> **In one line:** longer TTLs and one shared cache raise the hit rate, but a change takes effect only when the copies cached before it expire, so lower the TTL well before you move.
>
> **Picture:** operators who copied a number into their notebooks keep using it until the date they wrote next to it.

```java
import java.util.*;

public class DnsSim {                                                           // DNS caching, TTLs and resolver behaviour under load and attack; every number is an assumption fed to a seeded simulation
    static double exp(Random r, double mean) { return -Math.log(1 - r.nextDouble()) * mean; }

    // ---- A. cache hit rate against TTL, cache size, and caches per server ----
    static int[] qName; static double[] qTime; static int[] qServer;
    static double hitRate(double ttl, int capacity, int servers) {
        List<Map<Integer, Double>> caches = new ArrayList<>();
        for (int s = 0; s < servers; s++) caches.add(capacity == 0 ? new HashMap<>() : new LinkedHashMap<Integer, Double>(16, 0.75f, true) {
            protected boolean removeEldestEntry(Map.Entry<Integer, Double> e) { return size() > capacity; } });
        long hits = 0;
        for (int i = 0; i < qName.length; i++) {
            Map<Integer, Double> c = caches.get(servers == 1 ? 0 : qServer[i] % servers); Double exp = c.get(qName[i]);
            if (exp != null && exp > qTime[i]) hits++; else c.put(qName[i], qTime[i] + ttl);
        }
        return hits / (double) qName.length;
    }

    public static void main(String[] a) {
        Random r = new Random(76);
        int names = 1_000_000, q = 3_000_000; double s = 0.9, hour = 3_600;
        double[] cdf = new double[names]; double sum = 0; for (int i = 0; i < names; i++) { sum += 1 / Math.pow(i + 1, s); cdf[i] = sum; }
        qName = new int[q]; qTime = new double[q]; qServer = new int[q]; double t = 0;
        for (int i = 0; i < q; i++) { t += exp(r, hour / q); qTime[i] = t; int k = Arrays.binarySearch(cdf, r.nextDouble() * sum); qName[i] = k < 0 ? -k - 1 : k; qServer[i] = r.nextInt(20); }
        int distinct = (int) Arrays.stream(qName).distinct().count();
        System.out.printf("A. cache hit rate: %,d queries in 1 hour (%,.0f a second) for %,d names, Zipf popularity (s = %.1f), %,d distinct names asked; the cache starts empty%n", q, q / hour, names, s, distinct);
        for (double ttl : new double[] { 30, 300, 3_600 }) System.out.printf("   TTL %,5.0f s, one shared cache, no size limit : hit rate %.1f%%%n", ttl, 100 * hitRate(ttl, 0, 1));
        for (int cap : new int[] { 10_000, 100_000 }) System.out.printf("   TTL   300 s, one shared cache, LRU of %,7d : hit rate %.1f%%%n", cap, 100 * hitRate(300, cap, 1));
        System.out.printf("   TTL   300 s, 20 servers each with its own cache: hit rate %.1f%% (queries spread at random)%n", 100 * hitRate(300, 0, 20));

        // ---- B. what a TTL means when you move a record ----
        System.out.println("\nB. moving a record to a new address at t = 0: share of 10,000 resolvers still answering with the old address");
        int res = 10_000; double[] mins = { 1, 5, 15, 60, 120, 1_440 };
        String[] plans = { "TTL 3,600 s, unchanged", "TTL lowered to 60 s at the move", "TTL lowered to 60 s a day before" };
        System.out.println("   minutes after the move:              " + String.join("", Arrays.stream(mins).mapToObj(m -> String.format("%8s", m >= 60 ? (int) (m / 60) + " h" : (int) m + " min")).toArray(String[]::new)));
        for (int plan = 0; plan < 3; plan++) {
            Random rr = new Random(760); double[] left = new double[res];                // seconds each resolver keeps the old answer after t = 0
            for (int i = 0; i < res; i++) {
                double u = rr.nextDouble(), kind = rr.nextDouble();                  // assumed: 97.5% honour TTLs, 2% stretch any TTL to at least 1 hour, 0.5% keep answers 24 hours
                double ttlCached = plan == 2 ? 60 : 3_600;                           // the TTL on the copy each resolver holds at t = 0
                double eff = kind < 0.975 ? ttlCached : kind < 0.995 ? Math.max(ttlCached, 3_600) : 86_400;
                left[i] = u * eff;                                                   // a popular name: each copy was fetched at a uniformly random point of its life
            }
            StringBuilder sb = new StringBuilder();
            for (double m : mins) { int c = 0; for (double l : left) if (l > m * 60) c++; sb.append(String.format("%7.1f%%", 100.0 * c / res)); }
            System.out.printf("   %-36s%s%n", plans[plan] + ":", sb);
        }

        // ---- C. one hot name: expiry, coalescing, prefetch, serve-stale ----
        System.out.println("\nC. one hot name, 2,000 queries a second over 20 resolver servers, TTL 60 s, 40 ms to the authoritative server, 1 hour");
        Random rc = new Random(7600); int n = 7_200_000; double[] ct = new double[n]; int[] cs = new int[n]; t = 0;
        for (int i = 0; i < n; i++) { t += exp(rc, 1 / 2_000.0); ct[i] = t; cs[i] = rc.nextInt(20); }
        String[] modes = { "no coalescing", "coalescing", "coalescing + prefetch" };
        for (int outage = 0; outage < 2; outage++) {
            if (outage == 1) System.out.println("   the authoritative servers unreachable from minute 20 to 30 (a fetch fails after 2 s):");
            for (int mode = 0; mode < 3; mode++) {
                if (outage == 1 && mode == 0) continue;
                for (int stale = 0; stale <= (outage == 1 ? 1 : 0); stale++) System.out.println("   " + hot(ct, cs, mode, outage == 1, stale == 1, modes[mode] + (stale == 1 ? " + serve-stale" : "")));
            }
        }

        // ---- D. a random-subdomain flood ----
        System.out.println("\nD. a random-subdomain flood on victim.example: 20,000 queries a second for random names for 5 minutes, plus 500 a second for its 1,000 real names (TTL 60 s); its servers answer 5,000 a second");
        for (int mode = 0; mode < 3; mode++) System.out.println("   " + flood(mode));

        // ---- E. cache poisoning odds, checked by simulation ----
        Random rp = new Random(7676); int trials = 20_000, space = 2_000, guesses = 20, within = 0; long total = 0;
        double formula50 = Math.log(0.5) / Math.log(1 - (double) guesses / space); int k50 = (int) Math.round(formula50);
        for (int tr = 0; tr < trials; tr++) {
            int races = 0;
            while (true) { races++; int secret = rp.nextInt(space); Set<Integer> g = new HashSet<>(); while (g.size() < guesses) g.add(rp.nextInt(space)); if (g.contains(secret)) break; }
            total += races; if (races <= k50) within++;
        }
        System.out.printf("%nE. poisoning races, simulated in a small space: %d distinct forged guesses per race out of %,d values; formula: 50%% chance within %.1f races%n", guesses, space, formula50);
        System.out.printf("   %,d simulated attacks: %.1f%% succeeded within %d races (formula %.1f%%), %.1f races on average (formula %.1f)%n", trials, 100.0 * within / trials, k50, 100 * (1 - Math.pow(1 - (double) guesses / space, k50)), total / (double) trials, (double) space / guesses);
    }

    static String hot(double[] ct, int[] cs, int mode, boolean outage, boolean serveStale, String label) {
        double ttl = 60, rtt = 0.040, timeout = 2.0, staleTtl = 30;
        double[] expiry = new double[20], staleUntil = new double[20]; Arrays.fill(expiry, -1);
        double[] inflight = new double[20]; boolean[] infFail = new boolean[20]; Arrays.fill(inflight, -1);
        List<List<Double>> waiting = new ArrayList<>(); for (int i = 0; i < 20; i++) waiting.add(new ArrayList<>());
        List<PriorityQueue<Double>> own = new ArrayList<>(); for (int i = 0; i < 20; i++) own.add(new PriorityQueue<>());   // no coalescing: each miss's own fetch
        long upstream = 0, slow = 0, servfail = 0, staleAns = 0; double waitSum = 0;
        for (int i = 0; i < ct.length; i++) {
            double t = ct[i]; int sv = cs[i];
            while (!own.get(sv).isEmpty() && own.get(sv).peek() <= t) { double d = own.get(sv).poll(); expiry[sv] = Math.max(expiry[sv], d + ttl); }
            if (inflight[sv] >= 0 && inflight[sv] <= t) {                           // the coalesced fetch finished
                double d = inflight[sv];
                if (!infFail[sv]) { expiry[sv] = d + ttl; for (double w : waiting.get(sv)) { slow++; waitSum += d - w; } }
                else for (double w : waiting.get(sv)) { slow++; waitSum += d - w; if (serveStale && expiry[sv] > 0) staleAns++; else servfail++; }
                if (infFail[sv] && serveStale && expiry[sv] > 0) staleUntil[sv] = d + staleTtl;
                waiting.get(sv).clear(); inflight[sv] = -1;
            }
            boolean down = outage && t >= 1_200 && t < 1_800;
            if (expiry[sv] > t) {                                                   // a hit
                if (mode == 2 && expiry[sv] - t < 0.1 * ttl && inflight[sv] < 0) { upstream++; inflight[sv] = t + (down ? timeout : rtt); infFail[sv] = down; }
                continue;
            }
            if (serveStale && staleUntil[sv] > t) { staleAns++; continue; }          // expired, refresh failed recently: answer from the stale copy at once
            if (mode == 0) { upstream++; slow++; waitSum += rtt; own.get(sv).add(t + rtt); continue; }
            if (inflight[sv] < 0) { upstream++; inflight[sv] = t + (down ? timeout : rtt); infFail[sv] = down; }
            waiting.get(sv).add(t);
        }
        return String.format("%-36s upstream %,7d, answers that waited %,7d (mean %4.0f ms), SERVFAIL %,7d, stale answers %,7d", label + ":", upstream, slow, slow == 0 ? 0 : 1000 * waitSum / slow, servfail, staleAns);
    }

    static String flood(int mode) {
        Random r = new Random(7601); int real = 1_000; String[] zone = new String[real];
        Set<String> seen = new HashSet<>(); for (int i = 0; i < real; i++) { String x; do x = label(r, 6 + r.nextInt(6)); while (!seen.add(x)); zone[i] = x; } Arrays.sort(zone);
        double dur = 300, attack = 20_000, legit = 500, cap = 5_000, limit = 1_000, ttl = 60, nsecTtl = 3_600;
        Map<String, Double> pos = new HashMap<>(); double[] nsec = new double[real + 1]; Arrays.fill(nsec, -1);   // gap g covers names between zone[g-1] and zone[g]
        long legitQ = 0, legitOk = 0, upTotal = 0, upLastMin = 0, attackLocal = 0; int sec = -1, used = 0, limitUsed = 0;
        double t = 0; long count = (long) ((attack + legit) * dur);
        for (long i = 0; i < count; i++) {
            t += exp(r, 1 / (attack + legit)); if ((int) t != sec) { sec = (int) t; used = 0; limitUsed = 0; }
            boolean isLegit = r.nextDouble() < legit / (attack + legit); String name = isLegit ? zone[r.nextInt(real)] : label(r, 12);
            if (isLegit) { legitQ++; Double e = pos.get(name); if (e != null && e > t) { legitOk++; continue; } }
            int gap = -1;
            if (!isLegit) { int k = Arrays.binarySearch(zone, name); if (k >= 0) continue; gap = -k - 1; if (mode == 1 && nsec[gap] > t) { attackLocal++; continue; } }   // aggressive NSEC: a cached record proves it doesn't exist
            if (mode == 2) { if (limitUsed >= limit) continue; limitUsed++; }      // per-zone fetch limit: beyond it, SERVFAIL without asking
            upTotal++; if (t >= dur - 60) upLastMin++;
            if (used >= cap) continue;                                             // the zone's servers are saturated: the query is dropped
            used++;
            if (isLegit) { legitOk++; pos.put(name, t + ttl); } else if (mode == 1) nsec[gap] = t + nsecTtl;
        }
        String[] lbl = { "no defence", "aggressive NSEC caching (RFC 8198)", "per-zone fetch limit, 1,000 a second" };
        return String.format("%-38s queries sent to victim.example's servers %,9d (%,6.0f a second in the last minute); real names answered %.1f%%; random names answered from cache %,d", lbl[mode] + ":", upTotal, upLastMin / 60.0, 100.0 * legitOk / legitQ, attackLocal);
    }
    static String label(Random r, int len) { char[] c = new char[len]; for (int i = 0; i < len; i++) c[i] = (char) ('a' + r.nextInt(26)); return new String(c); }
}
```

Real output (JDK 21):

```text
A. cache hit rate: 3,000,000 queries in 1 hour (833 a second) for 1,000,000 names, Zipf popularity (s = 0.9), 584,043 distinct names asked; the cache starts empty
   TTL    30 s, one shared cache, no size limit : hit rate 39.7%
   TTL   300 s, one shared cache, no size limit : hit rate 59.5%
   TTL 3,600 s, one shared cache, no size limit : hit rate 80.5%
   TTL   300 s, one shared cache, LRU of  10,000 : hit rate 39.3%
   TTL   300 s, one shared cache, LRU of 100,000 : hit rate 58.9%
   TTL   300 s, 20 servers each with its own cache: hit rate 34.2% (queries spread at random)

B. moving a record to a new address at t = 0: share of 10,000 resolvers still answering with the old address
   minutes after the move:                 1 min   5 min  15 min     1 h     2 h    24 h
   TTL 3,600 s, unchanged:                98.2%   91.7%   75.0%    0.5%    0.5%    0.0%
   TTL lowered to 60 s at the move:       98.2%   91.7%   75.0%    0.5%    0.5%    0.0%
   TTL lowered to 60 s a day before:       2.5%    2.4%    2.0%    0.5%    0.5%    0.0%

C. one hot name, 2,000 queries a second over 20 resolver servers, TTL 60 s, 40 ms to the authoritative server, 1 hour
   no coalescing:                       upstream   5,985, answers that waited   5,985 (mean   40 ms), SERVFAIL       0, stale answers       0
   coalescing:                          upstream   1,200, answers that waited   5,957 (mean   24 ms), SERVFAIL       0, stale answers       0
   coalescing + prefetch:               upstream   1,340, answers that waited     104 (mean   24 ms), SERVFAIL       0, stale answers       0
   the authoritative servers unreachable from minute 20 to 30 (a fetch fails after 2 s):
   coalescing:                          upstream   6,970, answers that waited 1,204,112 (mean 1001 ms), SERVFAIL 1,199,150, stale answers       0
   coalescing + serve-stale:            upstream   1,380, answers that waited  81,477 (mean  945 ms), SERVFAIL       0, stale answers 1,215,366
   coalescing + prefetch:               upstream   6,693, answers that waited 1,104,010 (mean 1004 ms), SERVFAIL 1,103,808, stale answers       0
   coalescing + prefetch + serve-stale: upstream   1,520, answers that waited  68,652 (mean 1002 ms), SERVFAIL       0, stale answers 1,147,759

D. a random-subdomain flood on victim.example: 20,000 queries a second for random names for 5 minutes, plus 500 a second for its 1,000 real names (TTL 60 s); its servers answer 5,000 a second
   no defence:                            queries sent to victim.example's servers 6,019,807 (20,044 a second in the last minute); real names answered 90.2%; random names answered from cache 0
   aggressive NSEC caching (RFC 8198):    queries sent to victim.example's servers     6,001 (    17 a second in the last minute); real names answered 100.0%; random names answered from cache 5,999,288
   per-zone fetch limit, 1,000 a second:  queries sent to victim.example's servers   300,000 ( 1,000 a second in the last minute); real names answered 59.3%; random names answered from cache 0

E. poisoning races, simulated in a small space: 20 distinct forged guesses per race out of 2,000 values; formula: 50% chance within 69.0 races
   20,000 simulated attacks: 50.5% succeeded within 69 races (formula 50.0%), 99.3 races on average (formula 100.0)
```

- **TTL and hit rate:** 39.7% at 30 s, 59.5% at 5 minutes and 80.5% at 1 hour, from a cold cache over one hour of a long-tailed workload (584,043 distinct names in 3 million queries). The tail of names asked once can never hit; longer TTLs only help the names asked again.
- **Cache size:** an LRU of 100,000 names gave 58.9%, almost the 59.5% of an unlimited cache, while 10,000 gave 39.3%. Popular names stay in a modest cache; the rest wouldn't hit anyway.
- **One cache, not 20:** 20 servers caching separately hit 34.2%, because each popular name has to be fetched by each server. Hash names to servers, or share a cache layer.
- **Moving a record:** with a TTL of 1 hour, 91.7% of resolvers still answered with the old address after 5 minutes and 75.0% after 15. Lowering the TTL at the moment of the move didn't help: copies cached before it carry the old TTL (by construction in this model, and by the protocol). Lowering it to 60 s a day before (at least one old TTL before) left only the 2.5% of resolvers assumed to stretch TTLs after a minute, and the 0.5% that keep answers 24 hours until the end of the day. Keep the old address serving until those are gone.
- **Negative caching:** a typo or a record created after someone asked for it is cached as "no such name" for the SOA's negative TTL, so creating a record isn't instant either for resolvers that asked before.

## 9. Deep dive: hot names, outages and serving stale answers
> **In one line:** coalesce fetches, refresh popular names before they expire, and keep serving the last good answer when the authoritative servers are unreachable.
>
> **Picture:** one operator calls the head office while the others wait, she calls back a little before the notebook entry runs out, and if the line is dead she reads out yesterday's number rather than saying "unknown".

- **No coalescing:** each of the 20 servers sent about 5 fetches every time the name expired (5,985 in an hour), one per query that arrived during the 40 ms round trip.
- **Coalescing** (one fetch per server at a time): 1,200 fetches, one per server per expiry, but 5,957 answers still waited for upstream, a mean of 24 ms each.
- **Prefetch** (a query in the last 10% of the TTL starts a background refresh): 1,340 fetches, 12% more because each refresh comes a little early, and only 104 answers waited, the first ones after the cold start. Popular names never expire in the cache. As I know them, Unbound's `prefetch` and BIND's `prefetch` options do this.
- **During an outage:** coalescing alone answered 1,199,150 queries with SERVFAIL, nearly every query for 10 minutes, after a wait of about a second each. With serve-stale (RFC 8767, as I know it), 0 SERVFAILs and 1,215,366 stale answers; 81,477 answers still waited up to 2 s for the failing refresh, once per server every 32 seconds. Prefetch doesn't help in an outage by itself: the refreshes fail too.
- **The authoritative side of this:** a short TTL makes every resolver ask more often; a TTL of 60 s on a name with a billion daily queries is a large share of an authoritative provider's traffic.

## 10. Deep dive: attacks and defences
> **In one line:** absorb floods with anycast, stop random-subdomain floods with aggressive NSEC caching, refuse to be an amplifier, and make forged answers too hard to guess.
>
> **Picture:** a directory that can take a million prank calls, recognise "no such company" without phoning the company, refuse to call strangers back, and check that every answer quotes a secret reference number.

- **Volumetric floods:** anycast spreads a 1 Tb/s flood over 50 points of presence (25 million packets a second each, by the estimate); servers drop junk in the kernel's fast path (XDP or similar), and scrubbing services take the rest, as I know it. Response rate limiting (RRL) stops an authoritative server from being used to reflect at a victim.
- **Random-subdomain ("water torture") floods:** each random name misses every cache, so with no defence the resolver forwarded 6,019,807 queries, 20,044 a second, to servers that answer 5,000. Real names still got 90.2% of answers because most were cache hits; the misses mostly failed.
  - **Aggressive NSEC caching** (RFC 8198, as I know it): a signed zone's NXDOMAIN answer includes an NSEC record covering the gap between two real names; the resolver answers later random names in that gap itself. After learning the zone's 1,000 gaps it forwarded 17 queries a second, the refreshes of real names: 6,001 in all, and 100% of real names answered.
  - **A per-zone fetch limit** of 1,000 a second (like BIND's `fetches-per-zone`, as I know it) protected the victim's servers (300,000 queries) but served this resolver's users worse: 59.3% of real names, because the attack used up the budget. Limits help the victim, not your users.
- **Amplification:** an open resolver answering anyone turns a 60-byte spoofed query into a 3,000-byte answer at the victim, 50x. Answer only your own clients, limit response sizes, and use RRL.
- **Cache poisoning:** a forged answer is accepted if it matches the question and the 16-bit ID before the real one arrives. With 100 forgeries per race, 454 races give a 50% chance; the Kaminsky attack, as I know it, made races cheap by asking for random names, so this was practical. A random source port multiplies the space by about 28,000 (12.8 million races for 50%), and 0x20 case randomisation, DNS cookies and DNSSEC validation add more, as I know them; DNSSEC is the only one that makes forgery cryptographically hard.
- **Privacy:** DoT and DoH encrypt the stub-to-resolver hop; QNAME minimisation (RFC 7816, as I know it) sends each authoritative server only the part of the name it needs.

## 11. Deep dive: the cost of answering from cache, timed
> **In one line:** the work inside the process is a fraction of a microsecond; the kernel and the network cost more, which is why resolver capacity is quoted per core with networking included.
>
> **Picture:** finding the number in the notebook takes a second; picking up the phone and speaking takes longer.

```java
import java.nio.*; import java.util.*; import java.util.function.*;

public class DnsBench {                                                         // the in-process cost of answering from cache: decode a query, look the name up, encode the answer (RFC 1035 wire format); times change every run
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    static byte[] query(int id, String name) {                                  // header (12 bytes) + name as length-prefixed labels + type A + class IN
        ByteBuffer b = ByteBuffer.allocate(512); b.putShort((short) id).putShort((short) 0x0100).putShort((short) 1).putShort((short) 0).putShort((short) 0).putShort((short) 0);
        for (String l : name.split("\\.")) { b.put((byte) l.length()); for (int i = 0; i < l.length(); i++) b.put((byte) l.charAt(i)); }
        b.put((byte) 0).putShort((short) 1).putShort((short) 1); return Arrays.copyOf(b.array(), b.position());
    }
    static String readName(ByteBuffer b) {                                      // labels, following compression pointers (two top bits set)
        StringBuilder sb = new StringBuilder(); int pos = b.position(), jumped = -1;
        while (true) {
            int len = b.get(pos) & 0xff;
            if ((len & 0xc0) == 0xc0) { if (jumped < 0) jumped = pos + 2; pos = ((len & 0x3f) << 8) | (b.get(pos + 1) & 0xff); continue; }
            pos++; if (len == 0) break;
            if (sb.length() > 0) sb.append('.');
            for (int i = 0; i < len; i++) sb.append((char) Character.toLowerCase(b.get(pos + i))); pos += len;
        }
        b.position(jumped >= 0 ? jumped : pos); return sb.toString();
    }
    static byte[] answer(byte[] q, int[] ips, int ttl) {                        // copy the question, then one A record per address, its name a pointer to offset 12
        ByteBuffer b = ByteBuffer.allocate(q.length + ips.length * 16); b.put(q); b.putShort(2, (short) 0x8180); b.putShort(6, (short) ips.length);
        for (int ip : ips) b.putShort((short) 0xc00c).putShort((short) 1).putShort((short) 1).putInt(ttl).putShort((short) 4).putInt(ip);
        return b.array();
    }
    static int[] decodeAnswer(byte[] m) {
        ByteBuffer b = ByteBuffer.wrap(m); int an = b.getShort(6) & 0xffff; b.position(12); readName(b); b.position(b.position() + 4);
        int[] ips = new int[an]; for (int i = 0; i < an; i++) { readName(b); int type = b.getShort(); b.getShort(); b.getInt(); int len = b.getShort(); if (type == 1 && len == 4) ips[i] = b.getInt(); else b.position(b.position() + len); }
        return ips;
    }
    public static void main(String[] a) {
        int n = 10_000, ops = 2_000_000; String[] names = new String[n]; Map<String, int[]> cache = new HashMap<>(); Random r = new Random(7676);
        for (int i = 0; i < n; i++) { names[i] = "host" + i + ".service" + (i % 97) + ".example.com"; cache.put(names[i], new int[] { r.nextInt(), r.nextInt() }); }
        byte[][] qs = new byte[n][]; for (int i = 0; i < n; i++) qs[i] = query(i, names[i]);
        byte[] q0 = query(1, "www.example.com"), a0 = answer(q0, new int[] { 0x5db8d822, 0x5db8d823 }, 300); int[] back = decodeAnswer(a0);
        System.out.printf("www.example.com: query %d bytes, answer with 2 addresses %d bytes; decoded %s%n", q0.length, a0.length, Arrays.stream(back).mapToObj(ip -> (ip >>> 24) + "." + (ip >>> 16 & 255) + "." + (ip >>> 8 & 255) + "." + (ip & 255)).toList());
        int bad = 0; for (int i = 0; i < n; i++) if (!Arrays.equals(decodeAnswer(answer(qs[i], cache.get(names[i]), 60)), cache.get(names[i]))) bad++;
        System.out.printf("round trip of %,d answers: %d wrong%n", n, bad);
        double enc = median(() -> { long t0 = System.nanoTime(); for (int i = 0; i < ops; i++) sink += query(i, names[i % n]).length; return (System.nanoTime() - t0) / (double) ops; });
        double dec = median(() -> { long t0 = System.nanoTime(); for (int i = 0; i < ops; i++) { ByteBuffer b = ByteBuffer.wrap(qs[i % n]); b.position(12); sink += readName(b).length(); } return (System.nanoTime() - t0) / (double) ops; });
        double get = median(() -> { long t0 = System.nanoTime(); for (int i = 0; i < ops; i++) sink += cache.get(names[(i * 7) % n])[0]; return (System.nanoTime() - t0) / (double) ops; });
        double full = median(() -> { long t0 = System.nanoTime(); for (int i = 0; i < ops; i++) { byte[] q = qs[(i * 7) % n]; ByteBuffer b = ByteBuffer.wrap(q); b.position(12); String nm = readName(b); sink += answer(q, cache.get(nm), 60).length; } return (System.nanoTime() - t0) / (double) ops; });
        System.out.printf("encode a query %5.0f ns; decode its name %5.0f ns; cache lookup %5.0f ns; decode + lookup + encode the answer %5.0f ns = %,.0f answers a second on one core%n", enc, dec, get, full, 1e9 / full);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
www.example.com: query 33 bytes, answer with 2 addresses 65 bytes; decoded [93.184.216.34, 93.184.216.35]
round trip of 10,000 answers: 0 wrong
encode a query   174 ns; decode its name   109 ns; cache lookup     7 ns; decode + lookup + encode the answer   201 ns = 4,981,319 answers a second on one core
```

- **Over 7 runs:** encoding a query took 174–201 ns (it splits the name with a regular expression and allocates a 512-byte buffer), decoding a name from a packet 109–123 ns, and decoding a query, looking it up and encoding the answer 200–225 ns, about 4.4–5.0 million answers a second on one core.
- **What follows:** the estimate's 50,000 queries a second per core is about 89–100 times slower than this in-process work, an assumed allowance for system calls, packet processing, logging and DNSSEC. As I know it, high-performance DNS servers batch packets (`recvmmsg`, `SO_REUSEPORT`, XDP) because the network stack, not the lookup, is the cost.
- **Name compression:** the answer's records point back to the question's name (offset 12) instead of repeating it, which kept the answer for two addresses at 65 bytes. The decoder follows such pointers; a real one must also reject pointer loops.

## 12. Anycast, traffic steering, propagation and scaling
> **In one line:** anycast for reach and resilience, answers that depend on the resolver's location or health, changes pushed to every POP in seconds, and caches that decide how fast the world notices.
>
> **Picture:** the same phone number reaches the nearest branch; the branch can say "our Paris office" to callers from France; head office faxes amendments to every branch at once.

- **Anycast:** every POP announces the same prefixes; BGP sends a resolver to a nearby one. TCP over anycast works because routes rarely change mid-connection, and DNS's TCP connections are short.
- **Steering:** weighted answers, latency-based answers (by the resolver's location, or the client subnet if the resolver sends ECS, RFC 7871), geographic answers, and failover driven by health checks. They act on resolvers, not on users: everyone behind one resolver gets the same cached answer until its TTL ends.
- **Propagation:** the control plane appends a change to the log and every POP applies it; "in sync" in seconds. What users see also depends on the TTLs of answers already cached (section 8).
- **Scaling resolvers:** anycast in front, shared caches or hashing by name, and capacity for floods, not for the average.
- **Scaling an authoritative service:** shard zones across server groups if memory requires; each customer gets several name servers in different networks (and, as I know Route 53's practice, different top-level domains) so one failure can't take a zone out.

## 13. Failures and changes
> **In one line:** DNS failures look like the whole internet is down, so plan for each layer to keep answering.
>
> **Picture:** the directory's emergency plan.

- **The authoritative provider is down:** resolvers answer from cache until TTLs end; serve-stale stretches that (0 SERVFAILs for a 10-minute outage here). Using two providers for a zone is the safeguard, with records kept identical.
- **A POP is lost:** anycast routes its traffic to the next nearest; capacity elsewhere must absorb it.
- **A bad change is pushed:** the change log allows a rollback, but resolvers keep the bad answer until its TTL ends; validate changes (and DNSSEC signatures) before they go out.
- **DNSSEC keys expire or a rollover breaks:** validating resolvers return SERVFAIL for the whole zone; automate rollovers and monitor signature expiry.
- **The resolver farm is overloaded:** a flood or a popular name expiring at once; coalescing, prefetch and rate limits per client.
- **Migrations:** lower TTLs at least one old TTL before; keep the old target serving until the stragglers (0.5% here, for a day) are gone.

## 14. Java built-ins used today, explained
> **In one line:** a byte buffer, an access-ordered map, and seeded randomness.
>
> **Picture:** the directory's notepad, card index and dice.

- **`ByteBuffer`:** reads and writes big-endian shorts and ints at a position or an absolute index, which is exactly DNS's wire format.
- **`LinkedHashMap(capacity, 0.75f, true)` with `removeEldestEntry`:** an LRU cache in a few lines (Day 49).
- **`Arrays.binarySearch`:** on the cumulative popularity array to draw Zipf names, and on the sorted zone to find the NSEC gap a name falls in (its insertion point).
- **`Random` with fixed seeds** and `-Math.log(1 - u) * mean` for exponential gaps between queries.
- **`InetAddress.getByName`** is the stub resolver in the JDK; as I know it, the JVM caches successful lookups (`networkaddress.cache.ttl`, 30 s by default without a security manager), which is worth checking when a Java service doesn't notice a DNS change.

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from the estimates.
>
> **Picture:** the enquiries that went wrong.

1. **Lowering the TTL at the moment of a migration** (75.0% still on the old address after 15 minutes).
2. **A cache per resolver server** (34.2% hit rate against 59.5%).
3. **No coalescing** (5 upstream fetches per server per expiry).
4. **No prefetch for hot names** (5,957 answers waiting against 104).
5. **No serve-stale** (1.2 million SERVFAILs in a 10-minute outage).
6. **Rate-limiting a victim zone and calling it protection** (59.3% of real names answered against 90.2% with no defence).
7. **Running an open resolver** (a 50x amplifier for anyone).
8. **Predictable source ports or IDs** (454 races for a 50% chance of poisoning).
9. **Very short TTLs everywhere** (39.7% hit rate at 30 s, and more load on everyone's servers).
10. **Trusting one provider for authoritative DNS** with no plan for its outage.

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the directory manager's form.

- [ ] Resolver: shared cache or hashing by name; coalescing; prefetch; serve-stale; negative caching.
- [ ] Resolver: random source ports and IDs; DNSSEC validation; aggressive NSEC; QNAME minimisation; answers only its own clients.
- [ ] Resolver: per-client rate limits and per-zone fetch limits, knowing what each protects.
- [ ] Authoritative: zones in memory at every POP; anycast; changes as an ordered log with "in sync" status.
- [ ] Authoritative: RRL; flood capacity per POP; DNSSEC signing with automated rollovers.
- [ ] Health checks from several regions; failover records with TTLs short enough to matter.
- [ ] Migrations: TTLs lowered at least one old TTL ahead; old targets kept until stragglers are gone.
- [ ] Two independent authoritative providers or name servers in separate networks.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the directory's FAQ.

1. **What happens when you resolve `www.example.com`?** The stub asks a recursive resolver; on a miss it asks a root server for `.com`'s servers, a `.com` server for `example.com`'s, and those for the address, caching each answer for its TTL.
2. **Why did my DNS change take an hour?** Resolvers had cached the old answer with a 1-hour TTL; lower the TTL at least one old TTL before the change.
3. **How do you scale a resolver?** Anycast in front, many servers, a shared cache (or names hashed to servers), coalescing and prefetch.
4. **How does an authoritative provider serve millions of zones?** Zones in memory at every anycast POP, changes pushed from a control plane as a log.
5. **What is anycast and why use it for DNS?** One address announced from many places; the nearest answers, floods are spread, and a failed site withdraws its route.
6. **How do you defend against DNS floods?** Anycast capacity, kernel-level filtering, RRL, aggressive NSEC for random subdomains, and not running open resolvers.
7. **What is cache poisoning?** Forging an answer that a resolver accepts; random IDs and source ports make guessing hard (12.8 million races for 50% instead of 454), DNSSEC makes it impossible without the keys.
8. **What is serve-stale?** Answering with an expired record when the authoritative servers can't be reached, instead of failing.
9. **Why might two users get different answers?** Different resolvers cached at different times, or the provider steers by resolver location, client subnet, weight or health.
10. **UDP or TCP?** UDP for most queries; TCP when the answer is truncated, for zone transfers, and as the base of DoT and DoH.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the directory's incident log.

1. **"After the migration, some users hit the old servers for a day."** Resolvers that stretch or ignore TTLs, and the old TTL at the time; keep the old target alive and check the TTL history.
2. **"Our resolver's upstream traffic spikes every minute."** A hot name with a 60 s TTL expiring on every server; coalescing and prefetch.
3. **"Users can't reach anything during our DNS provider's outage."** No serve-stale and short TTLs; add a second provider.
4. **"The resolver is melting with NXDOMAIN answers for one zone."** A random-subdomain flood; aggressive NSEC (if the zone is signed), per-client limits, and alert the zone's owner.
5. **"Our authoritative servers are sending huge traffic to one address."** They are being used for reflection; enable RRL and trim large answers.
6. **"A Java service keeps calling the old address."** The JVM's own DNS cache or a connection pool holding old connections.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the directory's training day and pocket card.

- **Practice:** [Day 76 practice problems](day-76-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (a TTL cache that counts down, coalescing and prefetch, negative caching from the SOA, iterative resolution through referrals, name compression, and aggressive NSEC answers).
- **Quick revision:**
  - Resolver: cache by TTL, one shared cache, coalesce, prefetch, serve stale.
  - Changes: lower TTLs one old TTL ahead; the old answer lives until it expires.
  - Authoritative: zones in memory, anycast POPs, changes as a pushed log.
  - Floods: anycast, RRL, aggressive NSEC; no open resolvers.
  - Poisoning: random IDs and ports, DNSSEC.
