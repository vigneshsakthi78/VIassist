# System Design Day 63: Service Discovery and Health Checking (how services find each other's live instances: a registry with leases, watches and DNS; renewals outnumber real changes 2,160 to 1; a rolling deploy pushing full lists to 3,000 watchers is 250 MB/s against 0.5 MB/s for deltas; one crashed instance cost 10,215 failed requests with a push watch, 25,093 with a 30 s DNS TTL and 53,545 when 5% of clients never re-resolved, and a single retry hid them all; a 5.5 s lease falsely expired 170,927 times a day in a 1,000-instance fleet against 16 at 15.5 s; gossip reached 100,000 members in about 29 rounds; and, timed, a lock-free snapshot served 42 to 55 times the lookups of a locked map)

**Goal:**
- Design the system that tells every service where the live instances of every other service are: a **registry** (like Consul, etcd-based Kubernetes endpoints, or Eureka, as I know them), how instances **register** and **renew leases**, how clients **watch** or **resolve** (DNS), how **health** is checked (active, passive, gossip), and how the answer reaches clients fast without overloading anyone.
- Know the trade-offs that decide outages: lease length against false evictions, push against DNS TTLs, full lists against deltas, central checks against per-client checks, and a consistent (CP) registry against an available (AP) one.
- Ready for: "Design service discovery", "How long until traffic stops going to a dead instance?", "Why did half the fleet disappear from the registry during a GC storm?", "DNS or a registry client?", "Why did a deploy melt the registry?", "What does a service mesh do here?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Fleet sizes, rates and the pause and loss models are assumptions; what I say about Consul, etcd, ZooKeeper, Eureka, Kubernetes, Envoy and the JVM's DNS cache is as I know them; none of them ran today.
- `DiscoveryEstimates`, `FailoverSim`, `FalsePositiveSim` and `GossipSim` print the same output every run: the same md5 on 6 runs (`ef2cc503`, `de834109`, `86b5288a` and `0031aa4e`), and the pasted output is a 7th. The three simulations are seeded.
- `RegistryBench` runs real threads for 1 s per design after a warm-up round; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- It builds on [Day 38](day-38-distributed-lock-leader-election.md) (leases and consensus), [Day 51](day-51-load-balancer.md) (load balancers and health checks), [Day 5](day-05-cap-pacelc-consistency.md) (CP and AP), [Day 24](day-24-distributed-key-value-store.md) (gossip) and backend [Day 29](../backend/day-29-resilience-patterns.md) (retries).
- **Things I changed after a run:**
  - My first `FailoverSim` reported the "last failure" of the last client simulated instead of the latest of all, so a 30 s DNS TTL seemed to stop failures at 15.0 s; it is the maximum now (39.9 s).
  - Its outlier ejection never fired: I reset a client's failure streak on any success, and round robin never sends two requests in a row to the same instance. The streak now counts failures of that endpoint only. I also made ejection temporary (30 s × the number of ejections, then the endpoint is tried again), as I know Envoy's to be, because permanent ejection hid the cost.
  - It drew one random detection time per scenario, which made active checks look slower or faster by luck; each mode now uses its mean (lease 10.0 s, checks 12.5 s). The 5% of stale clients are now exactly 50, not a random number near 50.
  - In `RegistryBench`, the snapshot design first indexed a `List` by number while the others hashed a boxed `Integer`, which flattered it (374.7 against 97.9 million lookups a second). It now uses an immutable `Map` too.
- **What the runs showed:**
  - **Load:** 20,000 instances renewing every 10 s make 2,000 writes a second against 0.93 real membership changes; watch fan-out is 139 notifications a second on average, but a rolling deploy of a 500-instance service watched by 3,000 clients is 250 MB/s with full lists against 0.5 MB/s with deltas. Per-client active health checks would be 600,000 a second against 2,000 for one central checker.
  - **Failover:** with one of 10 instances crashed, 1,000 clients at 10 requests a second sent 10,215 requests to it with a push watch (until 10.2 s), 25,093 with a 30 s DNS TTL (until 39.9 s), and 53,545 when 5% of clients never re-resolved (until the end). One retry on another instance hid all of them from users; ejecting an endpoint after 3 failures in a row cut them to 4,297.
  - **Lease length:** in a 1,000-instance fleet with 1% of heartbeats lost, a lease of 5.5 s (one interval) expired falsely 170,927 times a day, 10.5 s 1,752 times and 15.5 s 16 (the formula said 1.71 × 10^5, 1,752 and 17.1). GC pauses and rare 20 s stalls made longer leases expire too: 46 at 20.5 s and 11 at 30.5 s. A real crash is detected 2.5 s before the TTL on average.
  - **Gossip:** pushing to one random member per round reached everyone in 12.6 rounds for 100 members and 29.2 for 100,000 (log2 n + ln n gives 11.2 and 28.1); a fanout of 3 needed 13.1. SWIM-style probing found a dead member after 1.53 to 1.59 rounds on average, as 1 / (1 − 1/e) ≈ 1.58 predicts.
  - **Client cache, timed:** with 7 threads looking up endpoints and 1 thread applying 1,000 changes a second, a `synchronized` map served 4.7–6.5 million lookups a second and a read-write lock 4.5–5.8; a `ConcurrentHashMap` of immutable lists 118.3–218.6 and a volatile snapshot of the whole map 236.9–286.9, at 73.21–98.60 µs per change for copying it.

---

## 1. The problem
> **In one line:** instances come and go all the time, and every caller needs an up-to-date list of the live ones, now, without a central bottleneck.
>
> **Picture:** a hotel switchboard: guests check in and out every minute, and every caller wants the right room number. The switchboard must know who has left (no answer for a while), tell the operators quickly, and never send a call to an empty room for long.

In a microservice fleet, addresses are not fixed: containers are rescheduled, autoscaling adds and removes instances, deploys replace them all. A caller of `payments` needs the current set of healthy `payments` instances (address, port, zone, version), and wants to stop sending traffic to one that died, within seconds. The pieces are: instances **register** (or are registered by the scheduler), the registry **tracks health**, and callers **find** instances, either by asking the registry (client-side discovery), by asking DNS, or by going through a proxy that asks for them (server-side discovery, a service mesh).

## 2. Key definitions
> **In one line:** the words of discovery.
>
> **Picture:** the switchboard's register, its clock and its operators.

- **Service registry:** a database of services and their instances (endpoints), with health status. Consul, etcd (behind Kubernetes Endpoints and EndpointSlices), ZooKeeper and Eureka are examples, as I know them.
- **Registration:** an instance adds itself (self-registration), or the platform adds it (third-party registration: Kubernetes adds a pod's address when it is ready).
- **Lease (TTL) and heartbeat:** a registration that expires unless renewed; the instance renews it every interval. A missed renewal for the TTL means "gone".
- **Active health check:** the registry (or a proxy) probes the instance (an HTTP `/health`, a TCP connect) every interval; it is marked down after N failures in a row.
- **Passive health check (outlier detection):** a client stops using an endpoint that returned M errors in a row, for a while, without asking anyone.
- **Watch (long poll, stream):** a client asks to be told of changes instead of polling. **Delta:** sending only what changed, not the whole list.
- **DNS-based discovery:** a service name resolves to the instances' addresses (A records, or SRV with ports); clients cache answers for the **TTL**, and some cache longer than told.
- **Gossip membership (SWIM):** members ping each other at random and spread news of joins and failures by piggybacking it on those messages, with no central registry (Consul's agents use it, as I know it).
- **Self-preservation (Eureka):** when too many leases expire at once, stop expiring them, on the theory that the network, not the instances, is broken (as I know it).
- **Client-side load balancing:** the client picks an instance from its cached list (round robin, least requests, zone-aware).

## 3. Step 1: requirements
> **In one line:** correct enough, fast to converge, and never the reason an outage spreads.
>
> **Picture:** the switchboard's job description.

**Functional:**
- Register, renew and deregister instances, with metadata (zone, version, weight).
- Look up the healthy instances of a service; watch a service for changes.
- Health: lease expiry, active checks, and a way to mark an instance draining (deploys).
- Discovery for clients that can't run a library: DNS, or a proxy.

**Non-functional (assumed):**
- 2,000 services, 20,000 instances; each instance calls 15 services.
- A dead instance stops receiving traffic within about 15 s; a deploy or a scale-out is visible within 1 s.
- Lookups are local (no network call per request); the registry may be down for minutes without breaking existing traffic.
- No false mass eviction: a network blip must not empty the registry.

## 4. Step 2: estimates
> **In one line:** renewals dominate writes, fan-out dominates bandwidth, and per-client probing doesn't scale.
>
> **Picture:** the switchboard's call log for one day.

```java
public class DiscoveryEstimates {                                               // back-of-envelope numbers for a service registry; every input is an assumption, printed
    static void row(String k, String v) { System.out.printf("  %-66s %s%n", k, v); }
    public static void main(String[] a) {
        long services = 2_000, instances = 20_000, depsPerInstance = 15;
        double hbEvery = 10, replacementsPerInstancePerDay = 2, entryBytes = 100;
        System.out.println("== Assumptions ==");
        row("services / instances (average per service)", String.format("%,d / %,d (%d)", services, instances, instances / services));
        row("services each instance calls", Long.toString(depsPerInstance));
        row("heartbeat interval", (int) hbEvery + " s");
        row("instance replacements per instance per day (deploys, scaling)", Double.toString(replacementsPerInstancePerDay));
        row("bytes per endpoint entry (address, port, zone, metadata)", (int) entryBytes + " B");

        System.out.println("\n== Registry write load ==");
        double hb = instances / hbEvery; row("heartbeats (lease renewals) per second", String.format("%,.0f", hb));
        double changesPerDay = instances * replacementsPerInstancePerDay * 2;  // each replacement: one deregister and one register
        row("membership changes per day / per second on average", String.format("%,.0f / %.2f", changesPerDay, changesPerDay / 86_400));
        System.out.println("  -> renewals outnumber real changes " + String.format("%,.0f", hb / (changesPerDay / 86_400)) + " to 1: keep renewals cheap (in memory, not a replicated write each)");

        System.out.println("\n== Watch fan-out ==");
        double watchers = (double) instances * depsPerInstance / services;
        row("watchers per service on average", String.format("%,.0f", watchers));
        row("notifications per second on average (changes x watchers)", String.format("%,.0f", changesPerDay / 86_400 * watchers));
        long big = 500, bigWatchers = 3_000; double deploySec = 600, changes = big * 2;
        double full = changes * bigWatchers * big * entryBytes, delta = changes * bigWatchers * entryBytes;
        row("rolling deploy of a 500-instance service watched by 3,000, 10 min", String.format("%,.0f changes", changes));
        row("  sending the full list on each change", String.format("%,.1f GB in total, %,.0f MB/s", full / 1e9, full / deploySec / 1e6));
        row("  sending only the change (a delta)", String.format("%,.1f MB in total, %,.2f MB/s", delta / 1e6, delta / deploySec / 1e6));
        row("  batching changes for 1 s, then the full list", String.format("%,.1f GB in total, %,.0f MB/s", deploySec * bigWatchers * big * entryBytes / 1e9, bigWatchers * big * entryBytes / 1e6));

        System.out.println("\n== DNS-based discovery ==");
        for (int ttl : new int[]{5, 30, 300}) row("queries per second with client caches, TTL " + ttl + " s", String.format("%,.0f", (double) instances * depsPerInstance / ttl));

        System.out.println("\n== Health checking ==");
        row("one central checker, every 10 s", String.format("%,.0f checks/s", instances / 10.0));
        row("every client sidecar checks what it calls, every 5 s", String.format("%,.0f checks/s", instances * depsPerInstance * (double) (instances / services) / 5));
        System.out.println("  -> per-client active checks grow with clients x endpoints; meshes check centrally and add passive checks (outlier ejection) in clients");
    }
}
```

Real output (JDK 21):

```text
== Assumptions ==
  services / instances (average per service)                         2,000 / 20,000 (10)
  services each instance calls                                       15
  heartbeat interval                                                 10 s
  instance replacements per instance per day (deploys, scaling)      2.0
  bytes per endpoint entry (address, port, zone, metadata)           100 B

== Registry write load ==
  heartbeats (lease renewals) per second                             2,000
  membership changes per day / per second on average                 80,000 / 0.93
  -> renewals outnumber real changes 2,160 to 1: keep renewals cheap (in memory, not a replicated write each)

== Watch fan-out ==
  watchers per service on average                                    150
  notifications per second on average (changes x watchers)           139
  rolling deploy of a 500-instance service watched by 3,000, 10 min  1,000 changes
    sending the full list on each change                             150.0 GB in total, 250 MB/s
    sending only the change (a delta)                                300.0 MB in total, 0.50 MB/s
    batching changes for 1 s, then the full list                     90.0 GB in total, 150 MB/s

== DNS-based discovery ==
  queries per second with client caches, TTL 5 s                     60,000
  queries per second with client caches, TTL 30 s                    10,000
  queries per second with client caches, TTL 300 s                   1,000

== Health checking ==
  one central checker, every 10 s                                    2,000 checks/s
  every client sidecar checks what it calls, every 5 s               600,000 checks/s
  -> per-client active checks grow with clients x endpoints; meshes check centrally and add passive checks (outlier ejection) in clients
```

- **Renewals are 2,160 times the real changes.** Making each renewal a replicated, fsynced write (a consensus round) wastes the registry's capacity on "nothing happened". Keep renewals cheap: Consul's agents check locally and report only changes, as I know it, and Kubernetes leases are renewed by the kubelet, not per pod per second; or renew one lease per machine or session (ZooKeeper's session covers all of a client's ephemeral nodes, as I know it).
- **Fan-out is where registries melt.** A 500-instance service watched by 3,000 clients, sent the full list on every change during a 10-minute rolling deploy, is 250 MB/s out of the registry. Deltas make it 0.5 MB/s. Batching changes for 1 s helps only 40% here, because changes arrive about every 0.6 s; it helps much more during bursts. As I know it, Kubernetes split Endpoints into EndpointSlices of 100 endpoints for exactly this reason.
- **DNS queries scale with 1/TTL:** 10,000 a second at 30 s, 60,000 at 5 s. Short TTLs are cheap for a DNS server but don't fix clients that ignore them (section 8).
- **Active checks from every client** (sidecars checking every endpoint they call) would be 600,000 a second; checking centrally is 2,000. Meshes check centrally (or let the scheduler's readiness probe decide) and add passive checks in each client, as I know them.

## 5. Step 3: the API
> **In one line:** register with a lease, renew it, watch with a version.
>
> **Picture:** the forms at the switchboard's desk.

```text
PUT    /v1/services/{service}/instances/{id}     {address, port, zone, version, meta}  -> {leaseId, ttl}
PUT    /v1/leases/{leaseId}/renew                                                       -> 200 | 404 (expired: register again)
DELETE /v1/services/{service}/instances/{id}                                            (graceful shutdown: deregister first)
PUT    /v1/services/{service}/instances/{id}/state  {state: DRAINING}                   (stop new traffic, keep serving in-flight)
GET    /v1/services/{service}/instances?healthy=true&zone=a   -> {instances: [...], index: 81234}
GET    /v1/services/{service}/instances?index=81234&wait=60s  -> changes after index 81234 (a long poll), or the same index on timeout
DNS    payments.service.internal  A / SRV                      -> healthy addresses, TTL 5–30 s
```

- The **index** (a version number) makes watches resumable: a client that reconnects asks for "changes after 81234" and gets a delta, or the full list if that version is too old.
- **Deregister before stopping**, and mark draining during deploys, so a planned shutdown costs no failed requests at all (backend Day 60).

## 6. Step 4: the data model
> **In one line:** instances with leases, and a change log with versions.
>
> **Picture:** the register's pages and its numbered list of corrections.

```text
instance(service, id, address, port, zone, version, meta, state: UP | DRAINING | DOWN, leaseId, registeredAt)
lease(leaseId, ttl, expiresAt)                        -- one lease may cover all of a machine's or session's instances
check(service, id, kind: HTTP | TCP | TTL, interval, failuresInARow, lastResult)
changelog(index, service, op: ADD | UPDATE | REMOVE, instance)   -- the source of watches and deltas, compacted after a while
```

- **Where it lives:** the instance table and change log in a consensus store (etcd, ZooKeeper, Consul's servers: CP), or replicated peer to peer with eventual consistency (Eureka: AP). Either way, everything fits in memory: 20,000 instances × 100 B is 2 MB.
- **Clients** keep a full local copy of the services they call (section 11), so a lookup is a memory read.

## 7. Step 5: the high-level design
> **In one line:** a small replicated registry, cheap health signals, change streams to clients, and clients that cope alone when the registry is away.
>
> **Picture:** a switchboard with three operators taking notes in one book, messengers running corrections to every floor, and floors that keep using their last copy if the messengers stop.

```text
 instances ── register / renew / deregister ──►  registry (3 or 5 nodes, consensus)  ◄── health checkers (per zone)
                                                   │ change log with versions
                    ┌──────────────────────────────┼────────────────────────────────┐
                    ▼                              ▼                                ▼
         client library (watch, local cache,   DNS front end (A / SRV,       mesh control plane ──► sidecar proxies
         round robin, outlier ejection)          TTL 5–30 s)                  (pushes deltas)        (local cache, ejection)
```

- **Writes** (register, deregister, health changes) go through the registry's leader and are replicated; reads can be served by followers for watches and DNS.
- **Health:** the platform's readiness check or a per-zone checker decides UP and DOWN; leases catch instances that vanish without saying goodbye (a machine dies); clients' passive checks catch the gap until the registry notices (section 8).
- **Distribution:** clients and sidecars watch only the services they call and receive deltas; DNS is offered for legacy clients and databases.
- **Static stability:** if the registry is down or partitioned, clients keep using their last copy and their own ejection; the registry refuses to expire a large fraction of instances at once (section 9).

## 8. Deep dive: how long traffic keeps going to a dead instance
> **In one line:** detection plus propagation, and the slowest client sets the tail; a retry hides it from users, ejection shortens it.
>
> **Picture:** a guest leaves without checking out; calls keep ringing in the empty room until the switchboard notices and every operator gets the note, and the operator who never reads notes keeps ringing for ever.

`FailoverSim` crashes one of 10 instances. 1,000 clients each send 10 requests a second, round robin over their view. Detection is the mean for each mode: a 15 s lease with 10 s heartbeats expires 5 to 15 s after a crash (10 s on average); active checks every 5 s with 3 failures expire 10 to 15 s after (12.5 s). Then the change reaches clients by a push watch (0.2 s), or by DNS (each client's cache expires at a random moment within the TTL).

```java
import java.util.*;

public class FailoverSim {                                                      // one of 10 instances crashes: how many requests still go to it, and for how long?
    record Scenario(String name, boolean activeChecks, double propagation, double dnsTtl, double staleShare, boolean retry, int ejectAfter) {}
    static final int CLIENTS = 1_000, INSTANCES = 10; static final double RATE = 10, HORIZON = 600;

    public static void main(String[] a) {
        Scenario[] sc = {
            new Scenario("heartbeat lease 15 s, push watch",                 false, 0.2, 0, 0, false, 0),
            new Scenario("heartbeat lease 15 s, DNS TTL 30 s",               false, 0, 30, 0, false, 0),
            new Scenario("  + 5% of clients cache DNS forever",              false, 0, 30, 0.05, false, 0),
            new Scenario("  + one retry on another instance",                false, 0, 30, 0.05, true, 0),
            new Scenario("  + clients eject after 3 failures in a row",      false, 0, 30, 0.05, false, 3),
            new Scenario("active checks 5 s x 3, push, retry, ejection",     true, 0.2, 0, 0, true, 3),
        };
        System.out.println("10 instances, 1,000 clients at 10 requests/s each, round robin over each client's view; instance 0 crashes at t = 0; 600 s simulated");
        System.out.println("scenario                                           detected at   failed first tries   failed for the user   last failure");
        for (Scenario s : sc) run(s);
        System.out.println("(detection uses each mode's mean; DNS caches expire at a uniformly random moment within one TTL after the registry drops the instance;");
        System.out.println(" the 5% are 50 clients that never re-resolve within the 600 s; an ejection lasts 30 s times the number of ejections, then the endpoint is tried again)");
    }

    static void run(Scenario s) {
        SplittableRandom r = new SplittableRandom(63);
        double detected = s.activeChecks ? 12.5 : 10.0;                        // the means: checks every 5 s fail the 3rd probe 10 to 15 s after the crash;
                                                                                // a 15 s lease expires 5 to 15 s after it (the last heartbeat was 0 to 10 s before)
        long firstFail = 0, userFail = 0; double last = -1;
        for (int c = 0; c < CLIENTS; c++) {
            double viewChange = s.dnsTtl > 0 ? (c < CLIENTS * s.staleShare ? Double.POSITIVE_INFINITY : detected + r.nextDouble() * s.dnsTtl) : detected + s.propagation;
            int rr = r.nextInt(INSTANCES); int streak = 0, ejections = 0; double ejectedUntil = -1, t = r.nextDouble() / RATE;
            for (; t < HORIZON; t += 1 / RATE) {
                boolean ejected = t < ejectedUntil, dropped = t >= viewChange || ejected;
                if (!ejected && ejectedUntil >= 0 && streak >= s.ejectAfter) streak = 0;   // back from ejection: count again from 0
                int n = dropped ? INSTANCES - 1 : INSTANCES;
                int pick = rr++ % n; int target = dropped ? pick + 1 : pick;       // instances 1..9 when 0 is dropped
                if (target != 0) continue;                                      // successes elsewhere don't reset instance 0's streak
                firstFail++; last = Math.max(last, t);
                if (++streak >= s.ejectAfter && s.ejectAfter > 0) ejectedUntil = t + 30 * ++ejections;   // ejected for 30 s x the number of ejections
                if (!s.retry) userFail++;                                       // a retry goes to the next instance, which is alive
            }
        }
        System.out.printf("%-50s %8.1f s   %,18d   %,19d   %10s%n", s.name, detected, firstFail, userFail, last < 0 ? "-" : String.format("%.1f s", last));
    }
}
```

Real output (JDK 21):

```text
10 instances, 1,000 clients at 10 requests/s each, round robin over each client's view; instance 0 crashes at t = 0; 600 s simulated
scenario                                           detected at   failed first tries   failed for the user   last failure
heartbeat lease 15 s, push watch                       10.0 s               10,215                10,215       10.2 s
heartbeat lease 15 s, DNS TTL 30 s                     10.0 s               25,093                25,093       39.9 s
  + 5% of clients cache DNS forever                    10.0 s               53,545                53,545      600.0 s
  + one retry on another instance                      10.0 s               53,545                     0      600.0 s
  + clients eject after 3 failures in a row            10.0 s                4,297                 4,297      465.0 s
active checks 5 s x 3, push, retry, ejection           12.5 s                3,000                     0        3.0 s
(detection uses each mode's mean; DNS caches expire at a uniformly random moment within one TTL after the registry drops the instance;
 the 5% are 50 clients that never re-resolve within the 600 s; an ejection lasts 30 s times the number of ejections, then the endpoint is tried again)
```

- **Push:** 10,215 failed requests, all before 10.2 s: the detection time × 1,000 requests a second to the dead instance. Detection dominates.
- **DNS TTL 30 s:** 25,093, until 39.9 s: each client adds on average half a TTL. Shorter TTLs help, at the cost of queries (section 4).
- **Clients that cache forever:** 50 clients (5%) more than doubled the total, to 53,545, and they kept failing until the end of the run. As I know it, older JVMs with a security manager cached successful lookups forever (`networkaddress.cache.ttl`), and connection pools that keep connections open never re-resolve at all; in practice, a long-lived connection to an address is the same as a DNS cache that never expires.
- **One retry on another instance** hid every failure from users (0), at the cost of extra load and latency, and only for requests that are safe to repeat (backend Day 29).
- **Ejecting after 3 failures in a row** cut the failures to 4,297, even for the clients that never re-resolved, because each client learns from its own traffic within 3 requests. The last failure was at 465.0 s: an ejected endpoint is tried again after 30 s, then 60, 90 and so on, costing 3 failures each time while the stale client still lists it.
- **All three together** (active checks, push, retry, ejection): 3,000 first-try failures (3 per client), none seen by users.

## 9. Deep dive: how short a lease can be
> **In one line:** one missed heartbeat must never evict; the lease should cover a few lost heartbeats and the usual pauses, and the rest is caught by clients.
>
> **Picture:** declaring a guest gone after one unanswered knock, against waiting for three.

`FalsePositiveSim` runs 1,000 *healthy* instances for a day, a heartbeat every 5 s, and counts how often a lease would have expired. Three models: 1% of heartbeats lost independently; plus GC pauses (one every 10 minutes on average, Pareto-distributed lengths with a 50 ms minimum, median about 80 ms, capped at 60 s), during which no heartbeat is sent; plus a rare 20 s stall (0.1% chance per instance per hour, standing in for swapping or a VM migration).

```java
import java.util.*;

public class FalsePositiveSim {                                                 // how short can a lease be? healthy instances with lost heartbeats and GC pauses, against detecting real crashes
    public static void main(String[] a) {
        int instances = 1_000; double day = 86_400, every = 5, loss = 0.01;
        double[] ttls = {5.5, 10.5, 15.5, 20.5, 30.5};
        String[] models = {"1% heartbeats lost, no pauses", "1% lost + GC pauses (Pareto, 1 per 10 min, median 80 ms)", "  + a 0.1% chance per hour of a 20 s stall (swap, VM migration)"};
        System.out.printf("%,d healthy instances for one day, a heartbeat every %.0f s; a lease expires after TTL seconds with no heartbeat received%n", instances, every);
        System.out.print("model                                                          ");
        for (double t : ttls) System.out.printf("  TTL %4.1f s", t);
        System.out.println("   longest gap");
        for (int m = 0; m < 3; m++) {
            SplittableRandom r = new SplittableRandom(6300 + m); long[] expiries = new long[ttls.length]; double longest = 0;
            for (int i = 0; i < instances; i++) {
                double t = r.nextDouble() * every, lastReceived = 0, nextPause = m > 0 ? -Math.log(1 - r.nextDouble()) * 600 : Double.POSITIVE_INFINITY;
                double nextStall = m > 1 ? -Math.log(1 - r.nextDouble()) * 3600 / 0.001 : Double.POSITIVE_INFINITY;
                while (t < day) {
                    if (t >= nextPause) {                                         // a stop-the-world pause: heartbeats wait until it ends
                        double len = Math.min(60, 0.05 / Math.pow(1 - r.nextDouble(), 1 / 1.5));   // Pareto, minimum 50 ms, alpha 1.5 (median about 80 ms), capped at 60 s
                        t = Math.max(t, nextPause + len); nextPause += len - Math.log(1 - r.nextDouble()) * 600;
                    }
                    if (t >= nextStall) { t = Math.max(t, nextStall + 20); nextStall += 20 - Math.log(1 - r.nextDouble()) * 3600 / 0.001; }
                    if (t >= day) break;
                    if (r.nextDouble() >= loss) {                                 // received
                        double gap = t - lastReceived; longest = Math.max(longest, gap);
                        for (int k = 0; k < ttls.length; k++) if (gap > ttls[k]) expiries[k]++;
                        lastReceived = t;
                    }
                    t += every;
                }
            }
            System.out.printf("%-62s", models[m]);
            for (long e : expiries) System.out.printf("  %,10d", e);
            System.out.printf("   %8.1f s%n", longest);
        }
        System.out.println("(false expirations in the whole fleet in one day; with only losses, a TTL between k and k+1 intervals expires after k lost in a row: 1,000 x 17,280 x 0.99 x 0.01^k a day)");
        System.out.print("expected from that formula, losses only:                       ");
        for (double t : ttls) { int k = (int) (t / every); System.out.printf("  %10.3g", instances * (day / every) * 0.99 * Math.pow(loss, k)); }
        System.out.println();
        System.out.print("time to detect a real crash (the TTL minus 0 to 5 s), mean:     ");
        for (double t : ttls) System.out.printf("  %8.1f s", t - every / 2);
        System.out.println();
    }
}
```

Real output (JDK 21):

```text
1,000 healthy instances for one day, a heartbeat every 5 s; a lease expires after TTL seconds with no heartbeat received
model                                                            TTL  5.5 s  TTL 10.5 s  TTL 15.5 s  TTL 20.5 s  TTL 30.5 s   longest gap
1% heartbeats lost, no pauses                                      170,927       1,752          16           0           0       20.0 s
1% lost + GC pauses (Pareto, 1 per 10 min, median 80 ms)           172,103       1,797          58          20          11       58.8 s
  + a 0.1% chance per hour of a 20 s stall (swap, VM migration)     171,506       1,776          81          46          11       68.8 s
(false expirations in the whole fleet in one day; with only losses, a TTL between k and k+1 intervals expires after k lost in a row: 1,000 x 17,280 x 0.99 x 0.01^k a day)
expected from that formula, losses only:                           1.71e+05    1.71e+03        17.1       0.171    1.71e-05
time to detect a real crash (the TTL minus 0 to 5 s), mean:            3.0 s       8.0 s      13.0 s      18.0 s      28.0 s
```

- **A lease of one interval is useless:** 170,927 false expirations a day, 171 per instance, exactly as the formula for one lost heartbeat predicts. Each one is a deregistration, a fan-out to every watcher, and a re-registration.
- **Each extra interval divides losses by 100** (1% loss): 1,752 at 10.5 s, 16 at 15.5 s, 0 at 20.5 s without pauses. The formula gave 1,752 and 17.1.
- **Pauses set the tail:** with GC pauses, 20.5 s and 30.5 s leases still expired 20 and 11 times; with stalls, 46 and 11. The longest gap between received heartbeats was 68.8 s. No lease length makes false expirations zero; it trades them for detection time (13.0 s on average at 15.5 s, 28.0 s at 30.5 s).
- **So:** a TTL of about 3 intervals is a common choice (Eureka's defaults, renewals every 30 s and expiry after 90 s, are 3, as I know them), and the remaining false positives must be harmless: a short eviction followed by re-registration, and the registry refusing to evict many instances at once (Eureka's self-preservation, or a cap on the fraction evicted per minute), because when many leases expire together, the registry's own network is the likelier cause.

## 10. Deep dive: gossip membership without a central registry
> **In one line:** news spreads to n members in about log n rounds, and random probing finds a dead member in about 1.6 rounds whatever the size.
>
> **Picture:** office rumours: each person who knows tells one random colleague each coffee break.

`GossipSim` runs push gossip (each informed member tells `fanout` random others per round) 20 times for each size, and SWIM-style probing (each live member pings one random other per round) 20,000 times.

```java
import java.util.*;

public class GossipSim {                                                        // how fast news spreads by gossip, and how soon SWIM notices a dead member
    static int rounds(int n, int fanout, SplittableRandom r) {                  // push gossip: every informed member tells `fanout` random others each round
        boolean[] knows = new boolean[n]; knows[0] = true; int informed = 1, rounds = 0; int[] list = new int[n]; list[0] = 0;
        while (informed < n) {
            int now = informed; rounds++;
            for (int i = 0; i < now; i++) for (int f = 0; f < fanout; f++) {
                int j = r.nextInt(n - 1); if (j >= list[i]) j++;               // anyone but itself
                if (!knows[j]) { knows[j] = true; list[informed++] = j; }
            }
        }
        return rounds;
    }
    public static void main(String[] a) {
        SplittableRandom r = new SplittableRandom(6363); int trials = 20;
        System.out.println("== Push gossip: rounds until every member has heard (mean and worst of " + trials + " runs) ==");
        System.out.println("members     fanout 1          fanout 2          fanout 3          log2(n) + ln(n)");
        for (int n : new int[]{100, 1_000, 10_000, 100_000}) {
            System.out.printf("%,7d", n);
            for (int f = 1; f <= 3; f++) { int sum = 0, worst = 0; for (int t = 0; t < trials; t++) { int x = rounds(n, f, r); sum += x; worst = Math.max(worst, x); } System.out.printf("   %5.1f (max %2d)", (double) sum / trials, worst); }
            System.out.printf("   %8.1f%n", Math.log(n) / Math.log(2) + Math.log(n));
        }
        System.out.println("\n== SWIM probing: each round, every live member pings one random other; rounds until the dead member is first pinged ==");
        System.out.println("members   mean rounds   max     P(pinged in a round), formula 1 - (1 - 1/(n-1))^(n-1)");
        for (int n : new int[]{10, 100, 1_000, 10_000}) {
            int runs = 20_000; long sum = 0; int max = 0;
            for (int t = 0; t < runs; t++) {
                int k = 0; boolean hit = false;
                while (!hit) { k++; for (int i = 1; i < n && !hit; i++) hit = r.nextInt(n - 1) == 0; }   // members 1..n-1 each pick one of the n-1 others; index 0 is the dead one
                sum += k; max = Math.max(max, k);
            }
            double p = 1 - Math.pow(1 - 1.0 / (n - 1), n - 1);
            System.out.printf("%,7d   %11.3f   %3d     %.4f (so %.3f rounds expected)%n", n, (double) sum / runs, max, p, 1 / p);
        }
        System.out.println("(the pick for member i is uniform over the n - 1 others, and 0 is one of them, so each picks 0 with probability 1/(n-1))");
    }
}
```

Real output (JDK 21):

```text
== Push gossip: rounds until every member has heard (mean and worst of 20 runs) ==
members     fanout 1          fanout 2          fanout 3          log2(n) + ln(n)
    100    12.6 (max 15)     7.2 (max  9)     6.0 (max  7)       11.2
  1,000    17.8 (max 23)    10.4 (max 12)     8.0 (max  8)       16.9
 10,000    24.0 (max 27)    13.5 (max 15)    10.8 (max 11)       22.5
100,000    29.2 (max 31)    17.0 (max 18)    13.1 (max 14)       28.1

== SWIM probing: each round, every live member pings one random other; rounds until the dead member is first pinged ==
members   mean rounds   max     P(pinged in a round), formula 1 - (1 - 1/(n-1))^(n-1)
     10         1.532    10     0.6536 (so 1.530 rounds expected)
    100         1.573    10     0.6340 (so 1.577 rounds expected)
  1,000         1.573    10     0.6323 (so 1.582 rounds expected)
 10,000         1.589    11     0.6321 (so 1.582 rounds expected)
(the pick for member i is uniform over the n - 1 others, and 0 is one of them, so each picks 0 with probability 1/(n-1))
```

- **Rounds grow with log n:** fanout 1 needed 12.6 rounds for 100 members and 29.2 for 100,000, close to log2 n + ln n (11.2 and 28.1; the known result for push gossip, as I know it). Multiplying the size by 1,000 added fewer than 17 rounds. With a 200 ms round, 100,000 members hear news in about 6 s.
- **Fanout trades messages for speed:** fanout 3 reached 100,000 in 13.1 rounds, at three times the messages per round.
- **SWIM probing:** each round a dead member is pinged by someone with probability 1 − (1 − 1/(n − 1))^(n − 1), about 0.632, so it is first probed after 1.58 rounds on average, the same for 10 or 10,000 members (1.532 to 1.589 here). The worst case was 10 or 11 rounds; SWIM bounds it by probing members in a shuffled round-robin order instead of at random, as I know it. A member that doesn't answer is probed indirectly through k others and then *suspected* for a while before being declared dead, which absorbs pauses like those in section 9.
- **When to use gossip:** inside a cluster of agents (Consul's LAN pool, Cassandra's membership, as I know them), where no single node may be a dependency. A central registry is simpler when there is one.

## 11. Deep dive: the client's local copy (timed)
> **In one line:** lookups happen on every request, changes a few times a second; make reads free and pay on writes.
>
> **Picture:** every operator keeps a printed copy of the room list and swaps in a new printout when a correction arrives, instead of queueing at one shared book.

`RegistryBench` keeps 2,000 services × 10 endpoints in four designs: a `synchronized` `HashMap`; a `HashMap` behind a `ReentrantReadWriteLock`; a `ConcurrentHashMap` whose values are immutable lists, replaced on change; and a `volatile` field holding an immutable `Map` of everything, replaced as a whole on change. Seven threads look up a random service and pick an endpoint; one thread applies about 1,000 changes a second. Each design runs 1 s after a warm-up round.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class RegistryBench {                                                    // a client's local copy of the registry: 2,000 services x 10 endpoints; 7 threads look up, 1 thread applies changes
    interface Registry { String pick(int service, int salt); void replace(int service, int slot, String ep); String name(); }
    static List<String> initial(int s) { List<String> l = new ArrayList<>(); for (int i = 0; i < 10; i++) l.add("10." + (s / 250) + "." + (s % 250) + "." + i + ":8080"); return l; }
    static final int SERVICES = 2_000;

    static final class Synced implements Registry {
        final Map<Integer, List<String>> m = new HashMap<>(); Synced() { for (int s = 0; s < SERVICES; s++) m.put(s, initial(s)); }
        public synchronized String pick(int s, int salt) { List<String> l = m.get(s); return l.get(Math.floorMod(salt, l.size())); }
        public synchronized void replace(int s, int slot, String ep) { m.get(s).set(slot, ep); }
        public String name() { return "synchronized HashMap"; }
    }
    static final class RwLock implements Registry {
        final Map<Integer, List<String>> m = new HashMap<>(); final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(); RwLock() { for (int s = 0; s < SERVICES; s++) m.put(s, initial(s)); }
        public String pick(int s, int salt) { lock.readLock().lock(); try { List<String> l = m.get(s); return l.get(Math.floorMod(salt, l.size())); } finally { lock.readLock().unlock(); } }
        public void replace(int s, int slot, String ep) { lock.writeLock().lock(); try { m.get(s).set(slot, ep); } finally { lock.writeLock().unlock(); } }
        public String name() { return "ReentrantReadWriteLock"; }
    }
    static final class Chm implements Registry {                                // per-service immutable lists, swapped atomically
        final ConcurrentHashMap<Integer, List<String>> m = new ConcurrentHashMap<>(); Chm() { for (int s = 0; s < SERVICES; s++) m.put(s, List.copyOf(initial(s))); }
        public String pick(int s, int salt) { List<String> l = m.get(s); return l.get(Math.floorMod(salt, l.size())); }
        public void replace(int s, int slot, String ep) { m.compute(s, (k, old) -> { List<String> n = new ArrayList<>(old); n.set(slot, ep); return List.copyOf(n); }); }
        public String name() { return "ConcurrentHashMap, immutable lists"; }
    }
    static final class Snapshot implements Registry {                           // one immutable snapshot of everything (Map.copyOf), replaced on each change
        volatile Map<Integer, List<String>> all; Snapshot() { Map<Integer, List<String>> m = new HashMap<>(); for (int s = 0; s < SERVICES; s++) m.put(s, List.copyOf(initial(s))); all = Map.copyOf(m); }
        public String pick(int s, int salt) { List<String> l = all.get(s); return l.get(Math.floorMod(salt, l.size())); }
        public synchronized void replace(int s, int slot, String ep) { Map<Integer, List<String>> n = new HashMap<>(all); List<String> e = new ArrayList<>(n.get(s)); e.set(slot, ep); n.put(s, List.copyOf(e)); all = Map.copyOf(n); }
        public String name() { return "volatile snapshot of the whole map"; }
    }

    static volatile boolean stop; static volatile int sink;
    static void bench(Registry reg, boolean print) throws Exception {
        stop = false; int readers = 7; long[] counts = new long[readers * 16]; Thread[] ts = new Thread[readers];
        for (int i = 0; i < readers; i++) { int slot = i * 16; ts[i] = new Thread(() -> { SplittableRandom r = new SplittableRandom(slot); long c = 0; int x = 0;
            while (!stop) { x ^= reg.pick(r.nextInt(SERVICES), r.nextInt()).length(); c++; } counts[slot] = c; sink ^= x; }); }
        long[] writes = {0}; long[] writeNanos = {0};
        Thread w = new Thread(() -> { SplittableRandom r = new SplittableRandom(99); long next = System.nanoTime();
            while (!stop) { next += 1_000_000; long a = System.nanoTime(); reg.replace(r.nextInt(SERVICES), r.nextInt(10), "10.9.9." + r.nextInt(250) + ":8080"); writeNanos[0] += System.nanoTime() - a; writes[0]++;
                long sleep = next - System.nanoTime(); if (sleep > 0) LockSupport.parkNanos(sleep); } });   // about 1,000 changes a second
        long t0 = System.nanoTime(); for (Thread t : ts) t.start(); w.start();
        Thread.sleep(1000); stop = true; for (Thread t : ts) t.join(); w.join(); double secs = (System.nanoTime() - t0) / 1e9;
        long sum = 0; for (long c : counts) sum += c;
        if (print) System.out.printf("%-36s %8.1f M lookups/s   %,6d changes, %8.2f us each%n", reg.name(), sum / secs / 1e6, writes[0], writeNanos[0] / 1e3 / writes[0]);
    }
    public static void main(String[] a) throws Exception {
        for (int round = 1; round <= 2; round++) {
            if (round == 2) System.out.println("-- 7 lookup threads, 1 writer at about 1,000 changes/s, 1 s each; second of two rounds (" + Runtime.getRuntime().availableProcessors() + " CPUs) --");
            for (Registry reg : new Registry[]{new Synced(), new RwLock(), new Chm(), new Snapshot()}) bench(reg, round == 2);
        }
    }
}
```

Real output (JDK 21):

```text
-- 7 lookup threads, 1 writer at about 1,000 changes/s, 1 s each; second of two rounds (8 CPUs) --
synchronized HashMap                      5.3 M lookups/s    1,000 changes,    16.26 us each
ReentrantReadWriteLock                    5.8 M lookups/s    1,002 changes,   123.23 us each
ConcurrentHashMap, immutable lists      218.6 M lookups/s    1,002 changes,    11.71 us each
volatile snapshot of the whole map      236.9 M lookups/s    1,000 changes,    85.90 us each
```

- **Locks cap lookups:** 4.7–6.5 million a second with `synchronized` and 4.5–5.8 with the read-write lock, which was no faster: as I know it, taking the read lock updates a shared counter with a compare-and-set on every lookup, so readers still contend, and its writer waited longest (123.23–415.10 µs per change).
- **Lock-free reads:** the `ConcurrentHashMap` of immutable lists served 118.3–218.6 million lookups a second (22 to 41 times the `synchronized` map in the same run), and the whole-map snapshot 236.9–286.9 million (42 to 55 times). The snapshot paid on the write side: 73.21–98.60 µs per change to copy 2,000 entries, against 6.42–18.20 µs for one list. At 1,000 changes a second that is under a tenth of one core; at a much higher change rate, or with far more services, per-service replacement is the better trade.
- **So:** clients keep immutable snapshots per service (or per everything), swapped atomically when a delta arrives; a lookup never takes a lock or makes a network call, and if the registry vanishes, the last snapshot keeps working.

## 12. Consistency: CP or AP registry
> **In one line:** registration and leader election want consistency; lookups want availability; give each what it needs.
>
> **Picture:** the official guest book against each floor's own copy.

- **CP (etcd, ZooKeeper, Consul servers):** writes need a majority (Day 38). During a partition, the minority side can't register or deregister, and, if clients read strictly, can't even look up. Good for leader election and locks; for discovery, clients should read from their cache or allow stale reads (Consul's `stale` mode, as I know it).
- **AP (Eureka, gossip):** every node accepts registrations and replicates them eventually; a partition gives different answers on each side, which for discovery is usually fine: a slightly stale list plus client ejection beats no list.
- **Either way,** the data path must not depend on the registry being reachable *now*: clients cache, DNS answers are cached, and a registry outage should freeze the picture, not empty it.

## 13. Failures
> **In one line:** what goes wrong, and what saves you.
>
> **Picture:** the switchboard's emergency drill.

- **An instance crashes:** the lease or checks remove it in about 10 to 15 s; clients' ejection and retries cover the gap (section 8).
- **A machine with many instances dies:** many leases expire at once; that is real, but it looks like a partition. A cap on evictions per minute protects against the false version.
- **A network partition isolates the registry from instances:** every lease would expire. Self-preservation (stop expiring above a threshold), or leases kept by a local agent that can still see its instances.
- **The registry is down:** no new registrations; clients keep their snapshot; deploys should pause. Never make startup depend on a registry lookup succeeding without a cached fallback.
- **A deploy floods watchers:** deltas, batching and pagination (EndpointSlices); rate-limit watch reconnections (with jitter) after a registry restart, or every client re-reads the full state at once (the stampede of backend Day 65).
- **A zombie instance** (hung, but its agent keeps renewing): only checks of the real thing (an HTTP health endpoint that exercises the dependencies, or client-side ejection) catch it; a lease alone doesn't.
- **A stale client** (cached DNS forever, long-lived connections): connection max-age (recycle connections every few minutes) and re-resolution on connection errors.

## 14. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the switchboard's toolbox.

- `SplittableRandom` (seeded, fast, one per simulation or thread); `-Math.log(1 - u) * mean` (an exponential time between events); `0.05 / Math.pow(1 - u, 1 / 1.5)` (a Pareto length).
- `record` (the scenarios), `Double.POSITIVE_INFINITY` (a client that never re-resolves), `Math.floorMod` (a non-negative index from a random `int`).
- `HashMap`, `List.copyOf` and `Map.copyOf` (immutable copies; `get` on them never locks), `ConcurrentHashMap.compute` (an atomic per-key replacement), `volatile` (publishing a new snapshot safely, Day 34 of backend), `synchronized`, `ReentrantReadWriteLock` (`readLock`, `writeLock`).
- `Thread`, `join`, `LockSupport.parkNanos` (pacing the writer to about 1,000 changes a second), `System.nanoTime`, `Runtime.availableProcessors`; `String.format` and `printf` with `%,d`.

## 15. Common mistakes
> **In one line:** discovery bugs that turn small failures into outages.
>
> **Picture:** the switchboard's incident book.

- A lease of one heartbeat interval: constant flapping (170,927 false expirations a day here).
- Letting the registry evict everyone during a partition; no cap on mass expiry.
- Sending full endpoint lists on every change to every watcher (250 MB/s here).
- Relying on DNS TTLs for failover while clients cache forever or hold connections for hours.
- No retries and no outlier ejection in clients, so every failover costs users errors.
- Health checks that only test "the process is up", missing a hung or broken instance; or checks that test every dependency, so one database blip marks every instance down at once.
- A lookup that calls the registry over the network on every request, or takes a global lock.
- Making service startup or every request depend on the registry being reachable.
- Not deregistering on shutdown, so every deploy costs a lease TTL of failed requests.
- All clients reconnecting and re-reading everything at the same instant after a registry restart.

## 16. Every-corner checklist
> **In one line:** questions to answer before you ship discovery.
>
> **Picture:** the inspector's list for the switchboard.

- [ ] Who registers instances, and when are they ready for traffic?
- [ ] Lease TTL as a multiple of the heartbeat interval; what pauses and loss does it tolerate?
- [ ] What fraction of instances may expire per minute before the registry stops evicting?
- [ ] Active checks: where from, how often, how many failures, and what does `/health` test?
- [ ] Do clients eject failing endpoints, and for how long? Do they retry idempotent requests on another instance?
- [ ] How do changes reach clients: watches with deltas, DNS with what TTL, a mesh control plane?
- [ ] Do clients ignore TTLs or hold connections forever? Is there a connection max-age?
- [ ] What happens to lookups, startups and deploys when the registry is down or partitioned?
- [ ] Graceful shutdown: deregister or drain before stopping?
- [ ] Reconnection after a registry restart: backoff with jitter, and resume from a version?

## 17. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the switchboard manager on the phone.

1. **Client-side or server-side discovery?** Client-side (a library or sidecar with a local copy) avoids an extra hop and lets the client balance and eject; server-side (a load balancer or DNS) keeps clients simple. Meshes do client-side in a sidecar.
2. **How fast does traffic stop going to a dead instance?** Detection (about a lease TTL) plus propagation (a push: under a second; DNS: up to a TTL, or never for stale clients). Clients' ejection and retries hide the gap.
3. **Why not a 1-second lease?** Lost heartbeats and pauses make it flap; each heartbeat lost evicts a healthy instance (171 times per instance per day at 1% loss here).
4. **What is self-preservation?** Stopping expiry when too many leases lapse at once, assuming a network problem.
5. **Why deltas?** Fan-out: a deploy of a big service sends a list to every watcher on every change (250 MB/s here against 0.5 MB/s).
6. **CP or AP for discovery?** Writes and leader election want CP; lookups should tolerate staleness, so read from caches or followers.
7. **How does gossip scale?** News reaches n members in about log2 n + ln n rounds (29 rounds for 100,000 here); SWIM finds a dead member in about 1.6 rounds.
8. **How should the client store the list?** An immutable snapshot swapped atomically: lock-free lookups, 42 to 55 times a `synchronized` map here.

## 18. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the switchboard.

- **During a deploy, the registry's CPU and network spiked and watchers timed out.** Full lists on every change to thousands of watchers; send deltas, batch, split big services into slices.
- **After a network blip, half the fleet vanished from the registry and traffic piled onto the rest.** Mass lease expiry; cap evictions per minute or enable self-preservation, and lengthen leases to 3 intervals.
- **Ten minutes after an instance died, one client still errors.** It caches DNS forever or holds a pooled connection; set a connection max-age and re-resolve on connection errors; add ejection.
- **Instances flap in and out every few minutes.** A lease of about one heartbeat; heartbeats delayed by GC; lengthen the lease, renew from a separate thread or agent.
- **A hung instance keeps receiving traffic, and the registry says it is healthy.** Its agent renews, but it can't serve; check the service itself and eject on errors in clients.
- **The registry cluster is down for 20 minutes.** Traffic should continue on cached snapshots; block deploys and scale-ups, and make sure startup can use a cached list.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has estimates, design questions and 6 Java problems; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-63-practice-problems.md](day-63-practice-problems.md).

- Registry: leases, checks, versions; renewals cheap, changes as deltas.
- Lease = a few heartbeat intervals; cap mass expiry.
- Failover = detection + propagation; DNS TTLs and stale clients make the tail.
- Clients: local immutable snapshot, retry on another instance, eject on errors.
- Gossip: about log n rounds; SWIM about 1.6 rounds to probe a dead member.
- Registry down = freeze the picture, never empty it.
