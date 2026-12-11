# System Design Day 11: Design a rate limiter service (requirements, estimates, API, rules and counters, library vs sidecar vs central service, rule matching, Redis sharding and hot keys, token leasing, hierarchical limits, global limits across regions, failure handling, shadow mode and safe rollout, observability)

**Goal:**
- Turn Day 7's algorithms into a shared, multi-tenant service that every team's API can call: rules configured centrally, decisions in about a millisecond, millions of checks per second.
- Work through the parts that only appear at service scale: matching the most specific rule, spreading counters over Redis shards, hot tenants, leasing tokens to cut calls, limits at several levels at once, limits shared by regions, and what happens when the limiter itself breaks.
- Launch limits safely: dark launch, kill switches, clear customer-facing behaviour.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, shard loads, leasing and region-sync numbers were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from the **Envoy documentation, "Global rate limiting"** (Envoy calls a global gRPC rate limit service per connection or per request; the reference implementation is written in Go with a Redis backend; a local token bucket can be used in front of it so limiting happens "in two stages"; a separate quota-based mode shares a global limit among Envoy instances using periodic load reports) and **Stripe's engineering blog, "Scaling your API with rate limiters" (March 2017)** (four limiters in production: a request rate limiter, a concurrent requests limiter, a fleet usage load shedder reserving capacity for critical requests, and a worker utilization load shedder; token buckets in Redis; fail open if the limiter breaks; kill switches; and "dark launch each rate limiter to watch the traffic they would block").

---

## 1. The problem
> **In one line:** build one service that every API in the company calls to ask "may this request proceed?", with limits per customer, plan, endpoint and region configured centrally, answering in about a millisecond for millions of requests per second, and never becoming the thing that takes the APIs down.
>
> **Picture:** a city's traffic-light control centre: every junction asks it when to turn green, rules differ by road and time of day, and if the centre goes dark the lights must fall back to a safe local cycle.

Day 7 built the algorithms in one process. A company with 50 services can't have each team reinvent them, store counters differently and return different errors. The service's hard parts are scale (every request in the company passes through it), latency (it adds to every request), correctness across many servers and regions, and safety (a limiter bug can block paying customers).

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the legend on the traffic control centre's wall map.

| Term | Meaning in plain words |
|---|---|
| Descriptor | The facts about a request the limit depends on: tenant, API key, plan, endpoint, method, IP, region. |
| Rule | "For requests matching these descriptor values, allow N per period (with burst B)." |
| Counter key | The Redis key holding one bucket's state, built from the rule and descriptor values (`rl:r3:key=k_42`). |
| Domain | A namespace of rules owned by one team or product. |
| Hits | How many units a request costs (1, or more for expensive calls). |
| Local limiter | An in-process bucket on each gateway; no network call. |
| Global limiter | A shared counter (Redis) seen by all gateways. |
| Lease | A batch of tokens a gateway takes from the global counter to spend locally. |
| Shadow mode (dark launch) | A rule that is evaluated and logged but never enforced. |
| Fail open / fail closed | What to do when the limiter can't decide: allow, or reject. |

## 3. Step 1: requirements
> **In one line:** decide per request in about a millisecond, support rich rules managed without deploys, scale to millions of checks per second, keep counts accurate enough (a few percent over is fine), and never take the APIs down.
>
> **Picture:** the control centre's contract: fast lights, rules that can change daily, and a safe fallback if it fails.

**Functional:**
1. `check(domain, descriptors, hits)` → allow or reject, plus remaining budget and reset time (for headers).
2. Rules by any combination of descriptors, with wildcards, priorities and overrides (a big customer gets more).
3. Several limits per request at once (per user **and** per organisation **and** per endpoint).
4. Algorithms: token bucket (default), sliding window counter, concurrency limits; quotas per day/month.
5. Rules managed through an admin API/UI with audit logs; shadow mode; kill switches.
6. Usage visible to customers (headers, dashboards) and to operators (metrics).

**Non-functional:**
- **Latency:** p99 under 1–2 ms added per request (same datacenter).
- **Throughput:** about 1 million requests per second at peak, growing.
- **Accuracy:** within a few percent of the limit; brief over-admission is fine, wrongly rejecting is worse.
- **Availability:** a limiter outage must never become an API outage: fail open with local fallbacks for ordinary limits.
- **Isolation:** one hot tenant must not slow checks for others.

**Out of scope:** DDoS protection at the network layer (handled by the edge provider), billing.

## 4. Step 2: estimates
> **In one line:** a million requests per second with two limits each means two million counter updates per second, which needs a sharded Redis cluster of about 40 primaries at comfortable load, or a tenth of that with token leasing; state for 20 million keys is only a few GB.
>
> **Picture:** counting the cars through every junction to decide how many control computers the centre needs.

Assumptions: 1,000,000 requests/s at peak through the gateways; 2 limits checked per request; one Redis primary handles about 100,000 simple script calls per second and we run them at 50%; 20 million active counter keys at about 128 bytes each (key, two numbers, TTL, overhead); a gateway-to-Redis round trip of 0.3 ms; leases of 20 tokens.

```java
public class Estimate {                                                         // rate limiter service sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        long rps = 1_000_000, limitsPerReq = 2, perShard = 100_000;             // traffic, limits per request, Redis capacity
        long ops = rps * limitsPerReq;                                          // counter updates per second
        System.out.printf("counter updates %,d/s -> %d primaries at 100%%, %d at 50%% load%n", ops, ops / perShard, ops * 2 / perShard); // shards needed
        System.out.printf("state: 20M keys x 128 B = %.2f GB (x2 replicas %.2f GB)%n", 20e6 * 128 / 1e9, 20e6 * 128 * 2 / 1e9); // memory
        long lease = 20;                                                        // tokens per lease
        System.out.printf("with leases of %d tokens: %,d Redis calls/s -> %d primaries at 50%%%n", lease, ops / lease, Math.max(1, ops / lease * 2 / perShard)); // leasing cuts calls
        System.out.printf("added latency: 2 sequential calls x 0.3 ms = %.1f ms; 2 limits in one script call = %.1f ms; local or leased = ~0 ms%n", 2 * 0.3, 0.3); // latency budget
        System.out.printf("decision logs if every check is logged at 200 B: %.1f TB/day; log only rejections (1%%): %.1f GB/day%n", rps * 200 * 86_400 / 1e12, rps * 0.01 * 200 * 86_400 / 1e9); // telemetry
    }                                                                           // end main
}                                                                               // end class
```

```text
counter updates 2,000,000/s -> 20 primaries at 100%, 40 at 50% load
state: 20M keys x 128 B = 2.56 GB (x2 replicas 5.12 GB)
with leases of 20 tokens: 100,000 Redis calls/s -> 2 primaries at 50%
added latency: 2 sequential calls x 0.3 ms = 0.6 ms; 2 limits in one script call = 0.3 ms; local or leased = ~0 ms
decision logs if every check is logged at 200 B: 17.3 TB/day; log only rejections (1%): 172.8 GB/day
```

What the numbers decide: **memory is trivial, operations per second are the cost**. Checking both limits in **one** Lua script call halves the round trips; **leasing** cuts Redis load by the lease size; local limiters in front absorb floods for free. Log rejections and samples, not every decision.

## 5. Step 3: the API
> **In one line:** one tiny, fast check call used by gateways and services (gRPC), and a separate admin API for rules, usage and kill switches.
>
> **Picture:** the junction's one question to the centre ("green?"), and the planners' office where the rules are written.

```text
gRPC  RateLimitService.Check(CheckRequest) -> CheckResponse
      CheckRequest  { domain: "public-api", hits: 1,
                      descriptors: [ {tenant: "acme"}, {api_key: "k_42", endpoint: "/v1/search"} ] }
      CheckResponse { decision: OK | OVER_LIMIT,
                      limits: [ {rule: "r3", limit: 10, remaining: 3, reset_ms: 41200, shadow: false} ] }

REST  GET    /admin/v1/domains/{d}/rules           list rules (versioned)
      POST   /admin/v1/domains/{d}/rules           create (validated, starts in shadow mode)
      PATCH  /admin/v1/rules/{id}                  change limit, enforce/shadow, priority
      POST   /admin/v1/killswitch {domain|rule}    disable enforcement now
      GET    /admin/v1/usage?tenant=acme&rule=r3   current usage and recent rejections
```

The gateway turns the response into the customer-facing contract from Day 7: `429` with `Retry-After`, plus `RateLimit-Limit`/`Remaining`/`Reset`-style headers. Descriptors are lists so one call can check several limits at once.

## 6. Step 4: the data model
> **In one line:** rules live in a small, versioned configuration store pushed to every limiter node; counters live in a sharded Redis cluster with TTLs; decisions go to logs and metrics.
>
> **Picture:** the rulebook is printed and handed to every junction; the running tallies live on the centre's whiteboards.

| Data | Where | Shape | Size and access |
|---|---|---|---|
| Rules | Config store (database + versioned snapshots), cached in memory on every limiter node | `{id, domain, match: {plan: "free", endpoint: "/v1/search"}, algorithm, limit, period, burst, priority, mode: shadow/enforce}` | Thousands of rules; read on every check from memory; changed rarely |
| Counters | Redis cluster, sharded by key hash | `rl:{rule}:{descriptor values}` → `{tokens, last_refill_ms}` with a TTL of a couple of periods | Millions of keys; read-modify-write per check |
| Overrides | Part of rules | per-tenant limits (`api_key=k_bigcorp`) | Hundreds |
| Decision events | Log pipeline / metrics | `{time, domain, rule, tenant, decision, shadow}` | Rejections + samples |

Counters expire on their own when a client goes quiet, so memory follows active clients. Rules are pushed as a whole versioned snapshot so every node switches atomically and a bad version can be rolled back.

## 7. Step 5: the high-level design
> **In one line:** gateways run a local limiter and a rules cache in-process, then ask a stateless limiter service (or Redis directly, through a shared library) for global decisions; Redis holds the counters; a control plane distributes rules.
>
> **Picture:** each junction has a simple timer of its own, checks with the centre for the shared plan, and gets new rulebooks from head office.

```text
 client ─► Gateway / sidecar (Envoy-like)
             1. local token bucket (coarse, per instance)  ── over? ─► 429 at once
             2. rules cache: which rules match?            
             3. global check (one call) ───────────────► Limiter service (stateless, many replicas)
                                                              │  one Lua script per check, all limits atomically
                                                              ▼
                                                        Redis cluster (sharded by counter key, replicas)
             4. allow ─► upstream service        Control plane: admin API ─► rules DB ─► versioned snapshot ─► push to all nodes
                                                 Telemetry: decisions ─► metrics + rejection logs ─► dashboards, alerts
```

Where should the logic live?

| Option | How it works | Good | Bad |
|---|---|---|---|
| Library in each service | Calls Redis directly | No extra hop | Every language needs the library; rules and Redis access spread everywhere |
| Sidecar / gateway filter | Envoy-style filter per instance | Language-independent, local limits free | One more process per instance |
| Central limiter service | Gateways call it over gRPC | One place for logic, easy to change | An extra hop (~0.3 ms) and a critical dependency |

A common answer is the **two-stage** setup Envoy describes: a local token bucket in the gateway absorbs big bursts, and a global service does the precise per-tenant limits behind it.

## 8. Deep dive: matching the most specific rule
> **In one line:** each rule matches some descriptor values and leaves the rest as wildcards; for each limit family, the rule that fixes the most values wins (ties broken by priority), so overrides for one customer beat plan rules, which beat defaults.
>
> **Picture:** a shop's pricing: the general price list, a member discount, and a special deal written for one named customer; the most specific one applies.

```java
import java.util.*;                                                             // lists and maps

public class RuleMatcher {                                                      // most specific matching rule wins
    record Rule(String id, Map<String, String> match, int perMinute) {          // a rule: required descriptor values and its limit
        int specificity() { return match.size(); }                              // how many values it pins down
        boolean matches(Map<String, String> req) {                              // every required value must be present and equal
            return match.entrySet().stream().allMatch(e -> e.getValue().equals(req.get(e.getKey()))); // wildcard = not mentioned
        }                                                                       // end matches
    }                                                                           // end Rule

    static final List<Rule> RULES = List.of(                                    // in priority order (earlier wins a tie)
        new Rule("r1-default", Map.of(), 1_000),                                // everyone
        new Rule("r2-free", Map.of("plan", "free"), 100),                       // free plan
        new Rule("r3-free-search", new TreeMap<>(Map.of("plan", "free", "endpoint", "/search")), 10), // free plan on an expensive endpoint
        new Rule("r4-bigcorp", Map.of("key", "k_bigcorp"), 50_000),             // a negotiated override
        new Rule("r5-login", new TreeMap<>(Map.of("endpoint", "/login", "method", "POST")), 5)); // brute-force protection

    static Rule pick(Map<String, String> req) {                                 // choose the rule for one request
        Rule best = null;                                                       // best so far
        for (Rule r : RULES)                                                    // scan (a real service indexes rules by descriptor)
            if (r.matches(req) && (best == null || r.specificity() > best.specificity())) best = r; // strictly more specific wins; ties keep the earlier
        return best;                                                            // r1 always matches, so never null
    }                                                                           // end pick

    public static void main(String[] args) {                                    // five requests
        List<Map<String, String>> reqs = List.of(                               // descriptors per request
            Map.of("plan", "free", "key", "k_7", "endpoint", "/search", "method", "GET"),        // free user, expensive endpoint
            Map.of("plan", "free", "key", "k_7", "endpoint", "/orders", "method", "GET"),        // free user, ordinary endpoint
            Map.of("plan", "enterprise", "key", "k_bigcorp", "endpoint", "/search", "method", "GET"), // the customer with an override
            Map.of("plan", "enterprise", "key", "k_9", "endpoint", "/orders", "method", "GET"),  // enterprise, no special rule
            Map.of("plan", "free", "key", "k_7", "endpoint", "/login", "method", "POST"));       // a login attempt
        for (Map<String, String> q : reqs) {                                    // decide each
            Rule r = pick(q);                                                   // the winning rule
            System.out.printf("%-10s %-9s %-8s %-4s -> %-15s %,6d/min%n", q.get("plan"), q.get("key"), q.get("endpoint"), q.get("method"), r.id(), r.perMinute()); // result
        }                                                                       // end requests
    }                                                                           // end main
}                                                                               // end class
```

```text
free       k_7       /search  GET  -> r3-free-search      10/min
free       k_7       /orders  GET  -> r2-free            100/min
enterprise k_bigcorp /search  GET  -> r4-bigcorp      50,000/min
enterprise k_9       /orders  GET  -> r1-default       1,000/min
free       k_7       /login   POST -> r5-login             5/min
```

**Dry run for the last request (free, k_7, POST /login):**

| Rule | Matches? | Specificity | Best so far |
|---|---|---|---|
| r1-default | yes (no conditions) | 0 | r1 |
| r2-free | yes | 1 | r2 |
| r3-free-search | no (endpoint is /login) | – | r2 |
| r4-bigcorp | no | – | r2 |
| r5-login | yes | 2 | **r5** |

Real services group rules into **families** (one per limit purpose) and apply the winner of each family, so a request can be checked against a per-key limit *and* a per-endpoint limit *and* a per-IP limit at once (section 11). They index rules by descriptor values rather than scanning, and validate new rules for overlaps and typos before accepting them.

## 9. Deep dive: counters on Redis shards, and hot tenants
> **In one line:** counter keys spread over Redis shards by hash, which balances millions of small tenants, but one huge tenant's key lands on a single shard and can overload it; split that tenant's limit into sub-keys spread across shards.
>
> **Picture:** customers queue at whichever till their surname points to; one coach party with the same surname swamps one till unless you split it across several.

Redis Cluster maps every key to one of 16,384 hash slots, and each slot belongs to one primary, so all updates to one key go to one machine. The program models 16 shards and 1,000 tenants, where one tenant sends 30% of 1 million checks per second.

```java
import java.util.*;                                                             // arrays

public class HotKeySplit {                                                      // shard load before and after splitting a hot tenant
    static int shard(String key) { return Math.floorMod(key.hashCode(), 16); }  // 16 shards (a stand-in for Redis Cluster's slots)

    static void show(String label, Map<String, Double> opsPerKey) {             // add up load per shard
        double[] load = new double[16];                                         // ops/s per shard
        opsPerKey.forEach((k, v) -> load[shard(k)] += v);                       // each key's ops go to its shard
        double max = Arrays.stream(load).max().getAsDouble(), avg = Arrays.stream(load).sum() / 16; // busiest and average
        System.out.printf("%-26s busiest shard %,7.0f ops/s, average %,7.0f, busiest/average %.2f%n", label, max, avg, max / avg); // result
    }                                                                           // end show

    public static void main(String[] args) {                                    // 1,000,000 checks per second
        Map<String, Double> keys = new LinkedHashMap<>();                       // counter key -> ops/s
        keys.put("rl:r2:tenant=t0", 300_000.0);                                 // the hot tenant: 30% of all traffic
        for (int t = 1; t < 1_000; t++) keys.put("rl:r2:tenant=t" + t, 700_000.0 / 999); // everyone else shares 70%
        show("one key per tenant:", keys);                                      // before
        Map<String, Double> split = new LinkedHashMap<>(keys);                  // after: split t0 into 8 sub-buckets
        split.remove("rl:r2:tenant=t0");                                        // the single hot key goes
        for (int s = 0; s < 8; s++) split.put("rl:r2:tenant=t0#" + s, 300_000.0 / 8); // each sub-key gets 1/8 of the traffic and 1/8 of the limit
        show("hot tenant split 8 ways:", split);                                // after
        Set<Integer> used = new TreeSet<>(); for (int s = 0; s < 8; s++) used.add(shard("rl:r2:tenant=t0#" + s)); // where the sub-keys landed
        System.out.println("t0's sub-keys landed on shards " + used);           // spread out
    }                                                                           // end main
}                                                                               // end class
```

```text
one key per tenant:        busiest shard 338,539 ops/s, average  62,500, busiest/average 5.42
hot tenant split 8 ways:   busiest shard  92,155 ops/s, average  62,500, busiest/average 1.47
t0's sub-keys landed on shards [2, 3, 4, 5, 6, 7, 8, 9]
```

With one key, the hot tenant's shard runs several times hotter than average, and a shard sized for 100,000 ops/s would be badly overloaded. Splitting the tenant into 8 sub-buckets, each with an eighth of the limit, and picking a sub-bucket per request (by request id or gateway id) brings the busiest shard close to the average. The cost is accuracy: one sub-bucket can run dry while others still have tokens, so a client can be rejected at slightly below its full limit, or allowed slightly above it if sub-buckets borrow. Other fixes: **leasing** (next section) so the hot tenant makes 20× fewer calls, and a **local limiter** that absorbs its excess before it reaches Redis.

## 10. Deep dive: token leasing (fewer calls, small inaccuracy)
> **In one line:** instead of asking Redis for every request, a gateway takes a batch of tokens (a lease) and spends them locally, asking again only when they run out; calls drop by the batch size, but tokens leased to a quiet gateway sit unused while a busy one is rejected.
>
> **Picture:** each junction collects a stack of 10 green-light tokens from the centre instead of phoning for each car; a quiet junction may hold tokens a busy one needs.

Five gateways share a limit of 100 requests per second for one tenant, which actually sends 120: most through gateway 1.

```java
import java.util.*;                                                             // arrays

public class TokenLeasing {                                                     // central budget handed out in leases
    static String run(int lease) {                                              // simulate one second
        int[] rate = {60, 30, 20, 8, 2};                                        // requests per second at each gateway (120 in total)
        int[] held = new int[5], ok = new int[5];                               // leased tokens on hand, admitted per gateway
        int central = 100, calls = 0, rejected = 0;                             // the global budget for this second, calls to it
        for (int tick = 0; tick < 100; tick++)                                  // 100 ticks of 10 ms
            for (int g = 0; g < 5; g++) {                                       // each gateway
                int arrivals = (tick + 1) * rate[g] / 100 - tick * rate[g] / 100; // spreads rate[g] requests evenly over the second
                for (int a = 0; a < arrivals; a++) {                            // each request
                    if (held[g] == 0 && central > 0) { int grant = Math.min(lease, central); central -= grant; held[g] += grant; calls++; } // lease more
                    if (held[g] > 0) { held[g]--; ok[g]++; } else rejected++;   // spend a token or reject
                }                                                               // end requests
            }                                                                   // end gateways
        int admitted = Arrays.stream(ok).sum(), stranded = Arrays.stream(held).sum(); // totals
        return String.format("lease %3d: admitted %3d %s, rejected %2d, calls to the central counter %3d, tokens stranded at gateways %2d", lease, admitted, Arrays.toString(ok), rejected, calls, stranded); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare lease sizes
        for (int lease : new int[]{1, 10, 25, 50}) System.out.println(run(lease)); // 1 = a call per request
    }                                                                           // end main
}                                                                               // end class
```

```text
lease   1: admitted 100 [51, 25, 17, 6, 1], rejected 20, calls to the central counter 100, tokens stranded at gateways  0
lease  10: admitted  90 [40, 20, 20, 8, 2], rejected 30, calls to the central counter  10, tokens stranded at gateways 10
lease  25: admitted  78 [25, 25, 20, 8, 0], rejected 42, calls to the central counter   4, tokens stranded at gateways 22
lease  50: admitted  80 [50, 30, 0, 0, 0], rejected 40, calls to the central counter   2, tokens stranded at gateways 20
```

**Dry run for lease 10 (the first moments):**

| Time | Event | Gateway tokens on hand | Central budget left |
|---|---|---|---|
| tick 0–1 | gateway 1's first request: lease 10 | g1: 10 → 9 | 90 |
| tick 1–4 | gateways 2, 3 lease 10 each on their first requests | g2: 10, g3: 10 | 70 |
| … | gateway 1 burns through leases fastest | – | – |
| tick ~13 | gateway 4 leases 10 for its 8 requests | g4: 10 | – |
| tick ~50 | gateway 5 leases 10 for its 2 requests | g5: 10 | – |
| end | central budget is gone; g4 and g5 still hold unused tokens | stranded | 0 |

With lease 1 every admitted request is a call (100 calls) and exactly 100 are admitted, first come first served. Bigger leases slash calls (10, 4, 2) but leave tokens stranded on quiet gateways while gateway 1 is rejected: only 90, 78 and 80 requests got through, and with leases of 50 the first two gateways took the whole budget, so gateways 3–5 admitted nothing at all. Fixes: **lease sizes proportional to each gateway's recent rate**, short lease lifetimes (unused tokens return or expire after, say, 100 ms), and smaller leases as the budget runs low. This is what Envoy's quota-based mode does with periodic load reports.

## 11. Deep dive: several limits at once (user, organisation, endpoint)
> **In one line:** a request may need to pass a per-user, a per-organisation and a per-endpoint limit together; check them all in one atomic step and spend from all only if all allow, otherwise a token taken from one limit is wasted when another rejects.
>
> **Picture:** to board a flight you need both a ticket and a passport check; if the passport check fails, your ticket shouldn't be torn.

Two users in one organisation: each user may make 5 requests, the organisation 8 in total.

```java
import java.util.*;                                                             // maps

public class Hierarchy {                                                        // all-or-nothing vs spend-as-you-go across two limits
    static String run(boolean atomic) {                                         // replay the same requests
        Map<String, Integer> left = new TreeMap<>(Map.of("user:asha", 5, "user:ben", 5, "org:acme", 8)); // remaining budgets
        String[] users = {"asha", "asha", "asha", "asha", "ben", "ben", "ben", "ben", "ben", "asha", "ben", "ben"}; // 12 requests in order
        StringBuilder line = new StringBuilder();                               // decisions
        for (String u : users) {                                                // each request needs user AND org budget
            String uk = "user:" + u, ok = "org:acme";                           // the two counters
            boolean allowed;                                                    // decision
            if (atomic) {                                                       // check both first (one Lua script in Redis)
                allowed = left.get(uk) > 0 && left.get(ok) > 0;                 // both must have room
                if (allowed) { left.merge(uk, -1, Integer::sum); left.merge(ok, -1, Integer::sum); } // then spend from both
            } else {                                                            // naive: spend the user token, then try the org
                boolean userOk = left.get(uk) > 0;                              // user check
                if (userOk) left.merge(uk, -1, Integer::sum);                   // spent immediately...
                allowed = userOk && left.get(ok) > 0;                           // ...even if the org check then fails
                if (allowed) left.merge(ok, -1, Integer::sum);                  // spend org only when allowed
            }                                                                   // end modes
            line.append(allowed ? u.charAt(0) : '-');                           // a = asha allowed, b = ben allowed, - rejected
        }                                                                       // end requests
        return line + "  remaining " + left;                                    // timeline and leftovers
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        System.out.println("naive : " + run(false));                            // tokens leak
        System.out.println("atomic: " + run(true));                             // nothing wasted
    }                                                                           // end main
}                                                                               // end class
```

```text
naive : aaaabbbb----  remaining {org:acme=0, user:asha=0, user:ben=0}
atomic: aaaabbbb----  remaining {org:acme=0, user:asha=1, user:ben=1}
```

**Dry run (naive, from request 9):**

| Request | User budget before | Org budget before | What happens | Wasted |
|---|---|---|---|---|
| 9 (ben) | 1 | 0 | user token taken, org says no → rejected | ben's last token |
| 10 (asha) | 1 | 0 | user token taken, org says no → rejected | asha's last token |
| 11, 12 (ben) | 0 | 0 | rejected | – |

Both runs admit 8 (the organisation's limit) here, but the naive run burned users' tokens on requests that were rejected anyway: their remaining budgets show 0 when they should show 1. If the organisation limit had refilled sooner than the user limits, those users would be rejected wrongly. In Redis, one Lua script reads all the counters in the request, decides, and updates them together; in Redis Cluster all those keys must live in the same hash slot (use a **hash tag** such as `rl:{acme}:user:asha` and `rl:{acme}:org`) or the script can't touch them atomically.

## 12. Deep dive: one limit shared by several regions
> **In one line:** a tenant's global limit can't be checked against one counter on another continent for every request (100+ ms), so each region enforces a share; a static split wastes budget when traffic moves, while re-dividing shares every second by recent demand follows it with a one-second lag.
>
> **Picture:** three branch offices sharing one monthly stationery budget: fixed thirds leave the busy branch short, while weekly re-division by last week's use mostly keeps up.

A tenant may send 300 requests per second in total across three regions. Its traffic moves from region A to region B.

```java
import java.util.*;                                                             // arrays

public class GlobalSync {                                                       // static split vs demand-based shares, re-divided every second
    public static void main(String[] args) {                                    // six seconds of demand per region
        int limit = 300;                                                        // the tenant's global limit per second
        int[][] demand = {{250, 30, 20}, {250, 30, 20}, {100, 100, 100}, {20, 260, 20}, {20, 260, 20}, {20, 260, 20}}; // requests per region per second
        int[] share = {100, 100, 100};                                          // the synced shares start equal
        System.out.println("sec  demand          ideal  static  synced (shares)");  // header
        for (int s = 0; s < demand.length; s++) {                               // each second
            int[] d = demand[s]; int total = d[0] + d[1] + d[2];                // this second's demand
            int ideal = Math.min(limit, total);                                 // a perfect global counter
            int stat = 0, sync = 0;                                             // admitted by each approach
            for (int r = 0; r < 3; r++) { stat += Math.min(d[r], limit / 3); sync += Math.min(d[r], share[r]); } // each region enforces its share
            System.out.printf("%d    %-15s %5d  %6d  %6d  %s%n", s, Arrays.toString(d), ideal, stat, sync, Arrays.toString(share)); // one row
            for (int r = 0; r < 3; r++) share[r] = limit * d[r] / total;        // next second: shares proportional to this second's demand
        }                                                                       // end seconds
    }                                                                           // end main
}                                                                               // end class
```

```text
sec  demand          ideal  static  synced (shares)
0    [250, 30, 20]     300     150     150  [100, 100, 100]
1    [250, 30, 20]     300     150     300  [250, 30, 20]
2    [100, 100, 100]   300     300     150  [250, 30, 20]
3    [20, 260, 20]     300     140     140  [100, 100, 100]
4    [20, 260, 20]     300     140     300  [20, 260, 20]
5    [20, 260, 20]     300     140     300  [20, 260, 20]
```

The static split admits only 150 while region A is busy; synced shares reach the ideal one second after the traffic settles, and fall short for one second every time it moves (seconds 0, 2 and 3). Ways to improve: give each region a small extra allowance (accepting brief over-admission), sync more often, or keep a central "spare" pool regions can borrow from. For limits that must be exact (a paid monthly quota), count asynchronously in one place and accept that the cut-off may lag by seconds. Most tenants are served mainly from one region anyway, so many systems simply enforce limits **per region** and document it.

## 13. Deep dive: when the limiter itself fails
> **In one line:** set a tight timeout on the global check (a few milliseconds); on timeout or error, fall back to the local limiter (the global limit divided by the number of gateways) for ordinary limits, fail closed for security limits, and alert; never let the limiter turn into an outage.
>
> **Picture:** when the traffic control centre goes dark, each junction runs a safe fixed cycle on its own.

A tenant's limit is 1,000 requests per second across 20 gateways, and Redis is down. The program compares fallbacks for two traffic shapes.

```java
public class FailOpen {                                                         // what each fallback admits while Redis is down
    public static void main(String[] args) {                                    // 20 gateways, limit 1,000/s
        int gateways = 20, limit = 1_000, local = limit / gateways;             // local fallback = 50/s per gateway
        int[][] traffic = {new int[20], new int[20]};                           // two traffic shapes, requests/s per gateway
        java.util.Arrays.fill(traffic[0], 150);                                 // even: 3,000/s spread over all gateways
        for (int g = 0; g < 4; g++) traffic[1][g] = 750;                        // concentrated: 3,000/s on 4 gateways (sticky clients)
        String[] names = {"even traffic", "on 4 gateways"};                     // labels
        for (int i = 0; i < 2; i++) {                                           // each shape
            int open = 0, fallback = 0, closed = 0;                             // admitted per policy
            for (int g = 0; g < gateways; g++) { open += traffic[i][g]; fallback += Math.min(traffic[i][g], local); } // no limit vs local limit
            System.out.printf("%-14s fail open %,5d/s | local fallback %,5d/s | fail closed %d/s | limit %,d/s%n", names[i], open, fallback, closed, limit); // compare
        }                                                                       // end shapes
    }                                                                           // end main
}                                                                               // end class
```

```text
even traffic   fail open 3,000/s | local fallback 1,000/s | fail closed 0/s | limit 1,000/s
on 4 gateways  fail open 3,000/s | local fallback   200/s | fail closed 0/s | limit 1,000/s
```

Fail-open alone lets an abusive tenant through at 3× its limit; fail-closed rejects everyone (an outage caused by the limiter); the local fallback holds the limit exactly when traffic is even and under-admits when it's concentrated (200 instead of 1,000), which is a fair price for a short Redis outage. Also:
- **Timeouts:** 2–5 ms on the check; a slow limiter is a failed limiter.
- **Circuit breaker** around Redis so gateways stop waiting on it (Day 9), and **bulkheads** so the limiter's connection pool can't starve request handling.
- **Redis replicas with automatic failover**; counters lost in a failover reset a few buckets, which only means some clients briefly get extra budget.
- **Security limits** (login attempts, OTP sends) fail closed or fall back to strict local limits (Day 7).
- **Alert** on fallback mode; it's an incident even if users don't notice.

## 14. Deep dive: shadow mode, safe rollout and kill switches
> **In one line:** every new or tightened rule starts in shadow mode, logging whom it *would* have rejected; owners review the list, contact affected customers or adjust the limit, then enforce gradually; a kill switch can disable any rule instantly.
>
> **Picture:** a new speed camera that only records for a month before it starts issuing fines, so you can see who'd be caught and whether the limit makes sense.

A new rule "free plan: at most 20 exports per minute" is evaluated in shadow mode against an hour of traffic from five tenants.

```java
import java.util.*;                                                             // maps

public class ShadowMode {                                                       // who would a new limit hit?
    public static void main(String[] args) {                                    // one hour, minute by minute
        int limit = 20;                                                         // proposed: 20 exports per minute
        Map<String, int[]> perMinute = new LinkedHashMap<>();                   // tenant -> exports in each of 60 minutes
        for (String t : List.of("acme", "globex", "initech", "umbrella", "hooli")) perMinute.put(t, new int[60]); // five tenants
        for (int m = 0; m < 60; m++) {                                          // deterministic traffic patterns
            perMinute.get("acme")[m] = 5 + m % 4;                               // steady and light
            perMinute.get("globex")[m] = (m % 15 == 0) ? 45 : 3;                // a batch job every 15 minutes
            perMinute.get("initech")[m] = 18 + m % 5;                           // runs right at the limit
            perMinute.get("umbrella")[m] = 120;                                 // a runaway script
            perMinute.get("hooli")[m] = (m >= 30 && m < 35) ? 25 : 0;           // a short burst
        }                                                                       // end traffic
        System.out.println("tenant     requests  would reject  minutes over limit");  // header
        for (var e : perMinute.entrySet()) {                                    // evaluate per tenant
            int total = 0, rejected = 0, minutes = 0;                           // counters
            for (int x : e.getValue()) { total += x; if (x > limit) { rejected += x - limit; minutes++; } } // the shadow decision
            System.out.printf("%-10s %8d  %12d  %18d%n", e.getKey(), total, rejected, minutes); // one row
        }                                                                       // end tenants
    }                                                                           // end main
}                                                                               // end class
```

```text
tenant     requests  would reject  minutes over limit
acme            390             0                   0
globex          348           100                   4
initech        1200            36                  24
umbrella       7200          6000                  60
hooli           125            25                   5
```

What the shadow run tells you: `umbrella` is the intended target (a runaway script); `globex`'s batch job would be cut every 15 minutes, so tell them to spread it out or give them a burst allowance (a token bucket with capacity 45 would let it through); `initech` hovers around the limit and would be over it in 24 of the 60 minutes, though only 36 requests (3%) would be rejected, so ask whether a slightly higher limit or a burst allowance fits their plan; `hooli`'s five-minute burst would lose 25 requests; `acme` is untouched. Then enforce for 1% of tenants, then all, watching rejections and support tickets. Stripe's post recommends exactly this ("dark launch each rate limiter"), plus kill switches and alerts.

**Config safety:** rules are versioned snapshots, validated (no zero limits, no typos in descriptor names, no rule matching everyone by accident), rolled out to a canary set of gateways first, and rolled back in one step.

## 15. Deep dive: observability, customers and load shedding
> **In one line:** measure the limiter itself (latency, errors, fallback mode) and its effect (rejections per rule and tenant), show customers their limits and usage, and add load shedders that protect the fleet as a whole, which per-customer limits can't.
>
> **Picture:** the control centre's own health board, a sign at each junction showing how long until green, and a city-wide plan for emergencies.

- **Limiter metrics:** check latency p50/p99, Redis errors and timeouts, fallback-mode time, rule-cache version per node, lease calls per second.
- **Effect metrics:** allowed vs rejected per rule, tenant and endpoint; top limited tenants; shadow-mode would-be rejections. Alert when a big customer suddenly starts getting rejected (a misconfigured rule looks exactly like that).
- **Customer view:** response headers (limit, remaining, reset), a usage dashboard per API key, documented limits per plan, and a way to request increases.
- **Load shedding beyond per-tenant limits:** Stripe runs a *fleet usage* shedder (reserve, say, 20% of capacity for critical methods such as creating charges, rejecting non-critical requests beyond their 80% with 503) and a *worker utilization* shedder that drops lower-priority traffic (test mode first, then GETs, then POSTs) when workers are saturated, bringing traffic back slowly to avoid flapping.
- **Concurrency limits** per tenant for expensive endpoints ("20 requests in progress"), which Stripe describes as solving resource contention on CPU-heavy endpoints.

## 16. Common mistakes
> **In one line:** the usual slips are a network call per limit per request, one hot key on one shard, failing closed by accident, wasting tokens across nested limits, and launching a new limit straight into enforcement.
>
> **Picture:** a control centre that phones every junction for every car, sends all coaches to one till, and turns every light red when its own power flickers.

1. **Skipping estimates**: the cost is operations per second (2 million counter updates), not memory (a few GB).
2. **One Redis call per limit, one after another**, instead of one script call that checks every limit together.
3. **A hot tenant's key on one shard**, overloading it (5.42× the average shard load in `HotKeySplit`).
4. **Big fixed leases**, stranding tokens on quiet gateways (only 78 of 100 admitted with leases of 25).
5. **Spending from one limit before checking the next**, so tokens leak when a later limit rejects.
6. **Splitting a global limit evenly across regions** and never rebalancing (150 admitted out of a possible 300).
7. **No decision on failure**: a Redis timeout bubbles up as a 500 and the limiter takes the API down.
8. **Fail-open everywhere**, including login and OTP limits that protect against attacks.
9. **Enforcing a new rule on day one** without a shadow run, then blocking a big customer's nightly batch.
10. **Rules deployed with code** instead of versioned, validated snapshots with one-step rollback.
11. **Logging every decision** (17 TB a day at a million checks per second).
12. **No `Retry-After` or limit headers**, so clients retry blindly and make the flood worse.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call the rate limiter service designed.
>
> **Picture:** the control centre's opening checklist before the morning rush.

- [ ] Requirements: which descriptors (tenant, key, plan, endpoint, IP, region)? Algorithms? Quotas per day or month? Accuracy allowed?
- [ ] Estimates: checks per second, limits per check, Redis operations per second, shards, memory, added latency, log volume?
- [ ] API: one `check` call carrying all limits, decision plus remaining and reset; admin API for rules, usage and kill switches?
- [ ] Placement: library, sidecar or central service; local limiter in front (two-stage)?
- [ ] Rules: most specific match wins, priorities, overrides, versioned snapshots pushed to every node, validation, audit log?
- [ ] Counters: sharded Redis with TTLs, one atomic script per check, hot-key splitting?
- [ ] Leasing: lease size, lease lifetime, sizes proportional to demand?
- [ ] Nested limits: checked all-or-nothing in one script?
- [ ] Regions: per-region limits, demand-based shares, or a central count with lag?
- [ ] Failures: timeouts of a few ms, circuit breaker, local fallback, fail open for ordinary limits and closed for security limits, alerts on fallback?
- [ ] Rollout: shadow mode, gradual enforcement, kill switch, canary gateways?
- [ ] Observability and customers: limiter latency and errors, rejections per rule and tenant, headers, dashboards, load shedding for the fleet?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Where would you put the rate limiter?**
In the gateway or a sidecar, so services don't each reimplement it: a local token bucket per instance for coarse protection, then one call to a central limiter service (or Redis through a shared library) for precise per-tenant limits. Envoy calls this two-stage limiting.

**Q2. Which algorithm would you use?**
A token bucket by default: it allows bursts up to the bucket size and a steady rate, and needs only two numbers per key. A sliding window counter where smooth per-window counts matter, concurrency limits for expensive endpoints, and daily or monthly counters for quotas (Day 7).

**Q3. How do you keep the check atomic across many gateways?**
Keep the counter in Redis and do the read, refill, decide and write in one Lua script, so two gateways can't both spend the last token. Check all of a request's limits in the same script.

**Q4. How do you scale to millions of checks per second?**
Shard counters across a Redis cluster by key hash (about 40 primaries at 50% load for 2 million updates per second), keep the limiter service stateless, and cut calls with local limiters and token leasing (leases of 20 cut calls 20 times).

**Q5. What about one enormous tenant?**
Its key lands on one shard. Split its limit into sub-keys on different shards (each with a share of the limit), lease tokens so it calls less often, and let the local limiter absorb its excess first.

**Q6. What happens if Redis is down?**
Never fail the API. After a short timeout, fall back to a local limit on each gateway (the global limit divided by the number of gateways), fail closed only for security limits such as logins, and alert. A circuit breaker stops gateways from waiting on Redis.

**Q7. How do rules work?**
Rules match on descriptor values with wildcards; the most specific match wins (an override for one API key beats a plan rule, which beats the default). Rules live in a database, are validated, and are pushed to every node as a versioned snapshot, with an audit log and rollback.

**Q8. How do you enforce a limit across regions?**
Usually per region, which is cheap and documented. If one global number is needed, give each region a share based on its recent demand and rebalance every second or so, or count centrally and accept a lag of seconds for quotas.

**Q9. How accurate is it?**
Within a few percent: leasing, sub-keys, regional shares and fallbacks all trade a little accuracy for speed and availability. Brief over-admission is fine; wrongly rejecting paying customers is worse.

**Q10. How do you launch a new limit safely?**
Shadow mode first: evaluate and log would-be rejections without enforcing, review who would be hit, then enforce for a small slice of tenants, then all, with a kill switch ready. Stripe recommends dark launching every limiter.

**Q11. What does the client see?**
`429 Too Many Requests` with `Retry-After`, plus headers for limit, remaining and reset, documented limits per plan, a usage dashboard, and a way to ask for more.

**Q12. Are per-tenant limits enough to protect the system?**
No: many tenants each within their limits can still overload the fleet. Add load shedders that reserve capacity for critical requests and drop low-priority traffic when workers are saturated, plus concurrency limits on expensive endpoints.

## 19. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for limiter trouble.

1. **A new limit went live and your biggest customer's nightly job started failing.** Turn on the kill switch or put the rule back into shadow mode, give them an override or burst allowance, and from now on shadow-launch every rule.
2. **One Redis shard is at 100% CPU while the others are at 20%.** A hot tenant's key; split it into sub-keys across shards, lease tokens, and let local limiters absorb its excess.
3. **The limiter adds 4 ms to every request.** Sequential calls per limit; check every limit in one script call, keep the service in the same zone, and lease tokens or use local limits for hot tenants.
4. **Redis failed over and some clients got extra requests for a minute.** Expected: counters on the old primary were lost. Acceptable for ordinary limits; for strict quotas, keep a durable count and reconcile it.
5. **Redis is unreachable for five minutes.** Gateways switch to local limits after a short timeout, alert, keep security limits strict, and return to global limits gradually when Redis is back.
6. **Users of one organisation are rejected even though each user is under their own limit.** The organisation limit is exhausted; show both limits in the headers and the dashboard so they know which one hit, and make sure tokens aren't leaking from a non-atomic check.
7. **Customers complain they're limited at about 80% of their advertised limit.** Leases stranded on quiet gateways, or sub-keys running dry unevenly; size leases by demand, shorten lease lifetimes, let sub-keys borrow.
8. **A customer in two regions gets twice their limit.** Limits are enforced per region; either document it, or switch them to demand-based shares of one global limit.
9. **A login brute-force attack hits while Redis is down.** Security limits must fail closed or fall back to strict local limits; add per-IP and per-account limits at the edge.
10. **A typo in a rule matched every request and rejected all traffic.** Validate rules (no match-everything rule without approval), canary them on a few gateways, and roll back the snapshot in one step.
11. **Thousands of clients retry at the same instant after a 429.** Send `Retry-After` with a little jitter and document exponential backoff (Day 9).
12. **Black Friday: every tenant is within limits but the fleet is overloaded.** Fleet load shedding: reserve capacity for critical requests (checkout), shed low-priority traffic first, bring it back slowly.
13. **Finance wants monthly API quotas billed exactly.** Use a durable counter (database or a log aggregated asynchronously), not the fast Redis buckets, and accept a cut-off that lags by seconds.
14. **A team wants a new limit by API key and endpoint, today.** Add a rule through the admin API in shadow mode, check the would-be rejections for an hour, then enforce; no deploy needed.

## 20. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `Estimate`, make each request check 4 limits and leases 50 tokens. How many primaries now?
2. In `RuleMatcher`, add a rule for `plan=free, endpoint=/search, method=POST`. Which requests does it change?
3. In `HotKeySplit`, give the hot tenant 50% of traffic. How many sub-keys do you need to bring busiest/average under 2?
4. In `TokenLeasing`, make the lease size each gateway's rate divided by 5. How many are admitted and how many calls are made?
5. In `Hierarchy`, add a per-endpoint limit of 6. Trace the naive and atomic runs.
6. In `GlobalSync`, give each region 10% extra on top of its share. How much does it over-admit, and when?
7. In `FailOpen`, put all 3,000 requests on 2 gateways. What does each policy admit?
8. In `ShadowMode`, replace the limit with a token bucket of 20 per minute and capacity 45. Who is still rejected?
9. Practice set: `day-11-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole design in a few lines.
>
> **Picture:** the back of a postcard.

- Requirements: decide in about a millisecond, rich rules without deploys, several limits per request, a few percent accuracy, never take the API down.
- Estimates: 1 million requests/s × 2 limits = 2 million updates/s → ~40 Redis primaries at 50% (2 with leases of 20); 20 million keys ≈ 2.6 GB.
- API: one gRPC `check(domain, descriptors, hits)` → decision, remaining, reset; admin API with shadow mode and kill switches.
- Design: two stages (local bucket in the gateway, then a stateless limiter service over sharded Redis); rules pushed as versioned snapshots.
- Rules: most specific match wins; overrides per key.
- Hot tenants: split into sub-keys (5.42× → 1.47× the average shard load); leases cut calls but strand tokens.
- Nested limits: one atomic script, all or nothing.
- Regions: per-region limits, or demand-based shares rebalanced every second.
- Failures: short timeouts, local fallback (limit ÷ gateways), fail closed only for security limits, alert.
- Rollout: shadow first, then gradual enforcement; customers get 429 + `Retry-After` + headers; fleet load shedding on top.

---

**Next:** [Day 12: design a chat app](day-12-chat-app.md): one-to-one and group messaging, delivery and presence at scale.
