# System Design Day 105: A Multi-Tenant SaaS Platform: Cells, Shuffle Sharding and Noisy Neighbours, like Slack, Salesforce, Atlassian Cloud or the AWS control planes (serve 200,000 customer companies from one fleet so that **one customer's poison request, traffic spike or a bad deploy can't take everyone down**: per-tenant quotas, shuffle shards, cells behind a thin router, deploys in waves, and moving a tenant between cells **without losing a write**)

**Goal:**
- Design the platform end to end: a **thin routing layer** that knows each tenant's home, **cells** (complete, independent copies of the stack, each serving a slice of the tenants), **shuffle sharding** inside a cell so that tenants share as few workers as possible, **per-tenant quotas** at the front door, **wave deploys** cell by cell, and a **tenant migration** protocol (freeze, copy, flip an epoch, fence the old cell).
- Understand the trade between **blast radius** and **efficiency**: why one shared pool lets one tenant hurt everyone, why static shards and cells cap the damage at one shard or one cell, and why shuffle sharding makes "every worker I use is down" almost impossible for anyone but the culprit, at the price of more tenants losing *one* of their workers.
- Know the numbers: about 700,000 requests a second at peak, 579 workers, 11 cells of 64, 635,376 possible shuffle shards of 4 in a cell (so an exact match is about 1 in 600,000), a 6.4 MB routing table, and what shard computation, routing lookups and token buckets cost in Java.
- Ready for: "Design a multi-tenant SaaS backend", "How do you stop a noisy neighbour?", "What is a cell-based architecture?", "What is shuffle sharding and why does it work?", "How do you deploy without breaking everyone?", "How do you move a big customer to another cell with no downtime?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real cloud, fleet or customer was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The tenants, their traffic, the poison and noisy tenants, the deploys and the migrations in the simulation are generated from seeds.
  - What I say about named systems (AWS's cell-based architecture and shuffle sharding, as described in the Amazon Builders' Library and re:Invent talks; Route 53 giving each hosted zone four name servers; Slack's move to cells; Salesforce's "instances" or pods) is as I know it from public documentation, blog posts and talks. I can't check their internals; check current sources before quoting details.
- `TenantEstimates` and `TenantSim` print the same output every run: the same md5 on 6 runs (`e2cf8cc1` and `53a8429a`), and the pasted outputs are a 7th run.
- `TenantBench` times shard computation, routing lookups and token buckets (best of 5 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`TenantSim`), with its checks:** 4 seeded worlds of 4,000 tenants on 64 workers, placed four ways: one shared pool, 16 static shards of 4 workers, 8 cells of 8 workers, and a shuffle shard of 4 workers per tenant. Each world runs five phases, each with its own random stream:
  1. **Poison:** every one of the 4,000 tenants in turn sends a request that crashes any worker it reaches, and keeps retrying on a healthy worker; how many *other* tenants are left with no worker at all?
  2. **Noisy neighbour:** 1,000 ticks of traffic from all tenants (0.10 or 0.25 requests a tick each, or 1% big tenants at 1.5 in the "skewed" world) plus one tenant sending 2,500 to 4,000 a tick against a fleet that serves 1,920 a tick, with and without a per-tenant token bucket (4 a tick, burst 20).
  3. **Bad deploy:** a broken build rolled out over the 8 cells in waves of 1, 1, 2 and 4, 30 ticks apart; the alarm fires 5 to 24 ticks after the first cell gets it.
  4. **Migrations:** 40 tenants (120 in the "churn" world) move to another cell while they write one record a tick, through routers that see the routing table up to 3, 6 or 10 ticks late.
  5. **Adding a 9th cell.**
  - **The checks:** every shuffle shard has 4 distinct workers and is the same when recomputed in another order (a router restart); a poison tenant never crashes a worker outside its own shard; no quiet tenant has a request dropped or rejected when the noisy one is limited; a bad deploy never reaches more tenants than the largest cell; every acknowledged write is in the tenant's data at its new cell exactly once, and none is left unacknowledged; and adding a cell moves no tenant that wasn't migrated.
  - **An independent check:** `xcheck.py` reads every shard, every poison tenant's crashed workers, the noisy phase's counters, the deploy waves, every migrated tenant's acknowledged writes and final data, and every tenant's cell before and after the 9th cell, from a dump mode of the same program, and re-derives everything in Python, including the overlap of all 32 million pairs of shards against the hypergeometric formula (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - **My first run showed one shared pool as perfectly safe** ("fully down 0%"): I had capped the poison tenant's retries at 8, so it crashed only 9 of the 64 shared workers and nobody lost *all* their workers. In a real incident the tenant's users and clients keep retrying for minutes, so the poison now retries until no healthy worker it can reach is left; the shared pool then goes 100% down, which is the point of the lesson.
  - **The shuffle-shard line printed "fully down 0.000%"**, hiding the real, tiny number. It now prints the average number of tenants fully down (0.006 to 0.011) as well as the percentage.
  - `xcheck.py` had a convoluted "writes out of order" condition; I replaced it with "the final data is in write order" before the run shown.
  - Two lines of `TenantEstimates` were reworded (a count printed as `0.0`, and an unclear sentence about the largest tenant).

## 1. The problem
> **In one line:** run one service for many customer companies (tenants) on shared machines, cheaply, without letting any one tenant's bad luck or bad behaviour become everyone's outage.
>
> **Picture:** a block of flats with shared plumbing: if one flat floods, you want the water to stay on its floor, not come through every ceiling in the building.

A business SaaS (chat, CRM, issue tracking, a cloud control plane) serves many **tenants**: companies, each with its own users and data. Sharing machines among them is what makes SaaS cheap: idle capacity of one tenant serves another. But sharing also means:
1. **A poison request:** one tenant's unusual data or query crashes the worker that handles it; their users retry, and it crashes the next worker, and the next.
2. **A noisy neighbour:** one tenant's traffic spike (a script gone wild, a migration, a DDoS against them) fills queues that everyone else's requests wait in.
3. **A bad deploy or config change:** pushed everywhere at once, it breaks every tenant at once.
4. **A big tenant outgrows its home** and must move, live, without losing data.

**What makes it harder than it looks:** you can't give every tenant its own machines (too expensive, and most tenants are tiny), and you can't predict which tenant will misbehave. The design must limit the damage of *any* tenant, automatically, while still pooling capacity.

## 2. Key definitions
> **In one line:** a tenant lives in a cell; inside the cell it is served by a shuffle shard of workers; a router sends its requests there; quotas stop it from taking more than its share.

| Term | Meaning |
|---|---|
| **Tenant** | One customer organisation, with its own users, data and limits |
| **Blast radius** | How many tenants (or what share of traffic) one failure can affect |
| **Shared pool** | Every tenant can be served by every worker: best utilisation, biggest blast radius |
| **Static shard** | A fixed group of workers; each tenant belongs to exactly one group |
| **Cell** | A complete, independent copy of the service stack (workers, database, queues, caches) serving a subset of tenants; cells share nothing but the router and the control plane |
| **Shuffle shard** | A per-tenant random subset of k workers out of n; two tenants rarely have the same subset |
| **Router (cell router)** | The thin layer in front that maps a tenant to its cell; it must be simple, because it is shared by everyone |
| **Control plane / data plane** | The parts that create, configure and move tenants versus the parts that serve their requests |
| **Quota / token bucket** | A per-tenant budget: tokens refill at a rate up to a burst; each request takes one, and with none left it is rejected (HTTP 429) |
| **Wave deploy** | Rolling a change out to one cell, waiting (baking), then more cells, stopping on an alarm |
| **Epoch (fencing token)** | A number in the routing record that goes up on every move; a cell accepts a tenant's writes only for the epoch at which it owns the tenant |

## 3. Step 1: requirements
> **In one line:** serve every tenant fast and cheaply, keep any single tenant's failure to a small blast radius, and move tenants between cells with no lost writes.

**Functional:**
- Route every request to the right place for its tenant (from a header, a subdomain or the auth token).
- Enforce per-tenant limits (requests per second, concurrent requests, storage) and tiers (free, business, enterprise).
- Create tenants, place them in a cell, move them between cells, and remove them.
- Roll out code and configuration changes gradually and stop on alarms.

**Non-functional:**
- **Isolation:** one tenant's poison request, spike or data can make at most a tiny share of other tenants fully unavailable.
- **Availability:** 99.99% per tenant; the router and control plane must not be single points of failure.
- **Efficiency:** shared capacity; no idle hardware per tenant except for those who pay for it.
- **Scale:** 200,000 tenants, 50 million users, about 700,000 requests a second at peak; add capacity by adding cells.
- **Live moves:** moving a tenant loses no acknowledged write and pauses its writes for at most seconds.

## 4. Step 2: estimates
> **In one line:** 579 workers in 11 cells of 64, about 18,000 tenants per cell, and with shuffle shards of 4 in a cell, two tenants have the same 4 workers about once in 600,000 pairs.
>
> **Picture:** a lottery with 635,376 possible tickets: the chance that your neighbour holds exactly your ticket is tiny, though many share one number with you.

```java
import java.math.BigInteger;

// Back-of-the-envelope numbers for a multi-tenant SaaS platform. Every input is an assumption, printed with the result.
public class TenantEstimates {
    static long comb(int n, int k) { BigInteger r = BigInteger.ONE; for (int i = 0; i < k; i++) r = r.multiply(BigInteger.valueOf(n - i)).divide(BigInteger.valueOf(i + 1)); return r.longValueExact(); }
    public static void main(String[] args) {
        long tenants = 200_000, users = 50_000_000, perUserDay = 400; double peakFactor = 3.0;
        double avg = users * perUserDay / 86_400.0, peak = avg * peakFactor;
        System.out.printf("tenants %,d, users %,d, %d requests per user per day%n", tenants, users, perUserDay);
        System.out.printf("requests: %,.0f a second on average, %,.0f at peak (x%.0f)%n", avg, peak, peakFactor);
        double biggestShare = 0.02;
        System.out.printf("largest tenant (%.0f%% of traffic): %,.0f requests a second at peak%n", biggestShare * 100, peak * biggestShare);
        int perWorker = 2_000; double target = 0.6; double usable = perWorker * target;
        long workers = (long) Math.ceil(peak / usable);
        System.out.printf("a worker serves %,d requests a second; planned at %.0f%% busy = %,.0f a second; workers needed %,d%n", perWorker, target * 100, usable, workers);
        int cellWorkers = 64; double cellCap = cellWorkers * usable;
        long cells = (long) Math.ceil(peak / cellCap);
        System.out.printf("cells of %d workers: %,.0f requests a second each; cells needed %d, plus 1 spare = %d; about %,d tenants a cell%n",
            cellWorkers, cellCap, cells, cells + 1, tenants / (cells + 1));
        System.out.printf("the largest tenant uses %.0f%% of one cell: it fits; a tenant above %.0f%% of all traffic would not%n",
            100 * peak * biggestShare / cellCap, 100 * cellCap / peak);
        int k = 4; long shards = comb(cellWorkers, k); long perCell = tenants / (cells + 1);
        System.out.printf("shuffle shards of %d out of %d workers: %,d different shards; with %,d tenants in a cell, other tenants with exactly my shard: %.3f expected%n",
            k, cellWorkers, shards, perCell, (perCell - 1) / (double) shards);
        System.out.println("chance that one other tenant shares j of my 4 workers (hypergeometric C(4,j) C(60,4-j) / C(64,4)):");
        for (int j = 0; j <= k; j++) {
            double p = (double) comb(k, j) * comb(cellWorkers - k, k - j) / shards;
            System.out.printf("  j = %d: %.6f%%, about %,.3f of the %,d other tenants in the cell%n", j, 100 * p, p * (perCell - 1), perCell - 1);
        }
        System.out.println("tenants fully down when one tenant's requests crash every worker they reach:");
        System.out.printf("  one shared pool 100%%; 16 static shards %.2f%%; one of %d cells %.2f%%; shuffle shards about %.3f tenants (%.5f%%)%n",
            100.0 / 16, cells + 1, 100.0 / (cells + 1), (perCell - 1) / (double) shards, 100.0 * (perCell - 1) / shards / tenants);
        double totalTB = 2_000, avgGB = totalTB * 1000 / tenants, bigTB = 2, copyMBs = 200;
        System.out.printf("data: %,.0f TB in all, %,.0f GB per tenant on average, the largest %.0f TB%n", totalTB, avgGB, bigTB);
        System.out.printf("moving a tenant at %.0f MB/s: average %.0f s, largest %.1f hours (so freeze only for the final catch-up, not the whole copy)%n",
            copyMBs, avgGB * 1000 / copyMBs, bigTB * 1e6 / copyMBs / 3600);
        int[] waves = {1, 1, 2, 4, (int) (cells + 1) - 8}; double bakeH = 1;
        System.out.printf("deploy waves of 1, 1, 2, 4, %d cells with %.0f hour of bake each: %.0f hours end to end; a bad build caught in the first wave hurts %.1f%% of tenants%n",
            waves[4], bakeH, waves.length * bakeH, 100.0 / (cells + 1));
        long bytesPerEntry = 32;
        System.out.printf("routing table: %,d tenants x %d bytes = %.1f MB, so every router keeps all of it in memory%n", tenants, bytesPerEntry, tenants * bytesPerEntry / 1e6);
    }
}
```

Real output (JDK 21):

```text
tenants 200,000, users 50,000,000, 400 requests per user per day
requests: 231,481 a second on average, 694,444 at peak (x3)
largest tenant (2% of traffic): 13,889 requests a second at peak
a worker serves 2,000 requests a second; planned at 60% busy = 1,200 a second; workers needed 579
cells of 64 workers: 76,800 requests a second each; cells needed 10, plus 1 spare = 11; about 18,181 tenants a cell
the largest tenant uses 18% of one cell: it fits; a tenant above 11% of all traffic would not
shuffle shards of 4 out of 64 workers: 635,376 different shards; with 18,181 tenants in a cell, other tenants with exactly my shard: 0.029 expected
chance that one other tenant shares j of my 4 workers (hypergeometric C(4,j) C(60,4-j) / C(64,4)):
  j = 0: 76.747469%, about 13,952.690 of the 18,180 other tenants in the cell
  j = 1: 21.543149%, about 3,916.545 of the 18,180 other tenants in the cell
  j = 2: 1.671451%, about 303.870 of the 18,180 other tenants in the cell
  j = 3: 0.037773%, about 6.867 of the 18,180 other tenants in the cell
  j = 4: 0.000157%, about 0.029 of the 18,180 other tenants in the cell
tenants fully down when one tenant's requests crash every worker they reach:
  one shared pool 100%; 16 static shards 6.25%; one of 11 cells 9.09%; shuffle shards about 0.029 tenants (0.00001%)
data: 2,000 TB in all, 10 GB per tenant on average, the largest 2 TB
moving a tenant at 200 MB/s: average 50 s, largest 2.8 hours (so freeze only for the final catch-up, not the whole copy)
deploy waves of 1, 1, 2, 4, 3 cells with 1 hour of bake each: 5 hours end to end; a bad build caught in the first wave hurts 9.1% of tenants
routing table: 200,000 tenants x 32 bytes = 6.4 MB, so every router keeps all of it in memory
```

**What follows from these numbers:**
- **Cells are the unit of scale:** 10 cells carry the peak at 60% busy; an 11th is spare. Growth means adding cells, not making cells bigger, so a cell's size (and its blast radius) stays fixed and tested.
- **The biggest tenant must fit in one cell:** at 2% of traffic it uses 18% of a cell. A tenant above about 11% of all traffic would need its own cell or an application-level split.
- **Shuffle sharding nearly removes "fully down":** 0.029 expected tenants share all 4 of my workers; but 22% share exactly one, so a crash of my workers degrades many tenants slightly (they lose a quarter of their capacity, and their retries go to their other 3 workers).
- **The routing table is tiny** (6.4 MB): every router keeps it in memory and refreshes it from the control plane; no lookup service on the request path.
- **Moving big tenants takes hours of copying:** freezing writes for the whole copy is fine for an average tenant (50 s) but not for the largest (2.8 hours), so big moves copy, then tail the change log, and freeze only for the last seconds.

## 5. Step 3: the API
```text
data plane (every request):
  ANY  https://{tenant}.app.example.com/...       auth token carries tenant_id -> router -> cell -> worker
       429 Too Many Requests  (Retry-After)       when the tenant's quota is exhausted
       503 + Retry-After                          when the tenant is frozen for a move (seconds)

control plane (admin, internal):
  POST   /tenants                     {name, tier, region}           -> {tenantId, cell}
  GET    /tenants/{id}/placement                                     -> {cell, epoch, shard[4], state: active|moving}
  POST   /tenants/{id}/moves          {targetCell}                   -> {moveId}   (freeze, copy, flip, fence)
  PUT    /tenants/{id}/limits         {rps, burst, concurrency, storageGb}
  POST   /deployments                 {build, waves: [[c3], [c7], [c1,c4], ...], bakeMinutes}
  POST   /deployments/{id}/halt
```
- **The tenant id comes from authentication**, not from a client-chosen header, so a request can't claim another tenant's cell or quota.
- **429 and 503 carry `Retry-After`**, so well-behaved clients back off instead of hammering.
- **Placement carries an epoch** so caches, routers and cells can tell which record is newer.

## 6. Step 4: the data model
```text
tenants        tenant_id PK, name, tier, region, created_at
placement      tenant_id PK, cell_id, epoch, state (active | moving), shard_seed      -- the routing record (control plane DB)
limits         tenant_id PK, rps, burst, concurrency, storage_gb
cells          cell_id PK, region, capacity, state (active | draining | new), build_version
moves          move_id PK, tenant_id, from_cell, to_cell, phase (freeze | copy | flip | cleanup), started_at
deployments    deploy_id PK, build, waves, current_wave, state, halted_reason
per cell:      the application's own tables, all keyed by tenant_id first
```
- **The placement table is the source of truth**; routers hold a cached copy (6.4 MB) refreshed by push plus periodic pull, and every record has an epoch.
- **Inside a cell, every table starts with `tenant_id`**, so a tenant's data can be copied out as a unit and every query is scoped to one tenant (row-level isolation; enterprise tenants may get their own schema or database).
- **The shuffle shard is computed, not stored:** a deterministic function of `(cell, tenant_id)` (or a stored seed), so every router computes the same 4 workers with no lookup.

## 7. Step 5: the high-level design
```text
                         control plane (placement DB, moves, deploys, limits)
                               │  push placement + limits (epoch-stamped)
                               ▼
 clients ──► edge / LB ──► router fleet (stateless; tenant → cell from an in-memory table; quota check)
                               │
             ┌─────────────────┼──────────────────┬───────────────────┐
             ▼                 ▼                  ▼                   ▼
          cell 1            cell 2     ...     cell 10            cell 11 (spare / new)
   ┌──────────────────┐
   │ cell front       │  tenant → shuffle shard of 4 of the cell's 64 workers
   │ 64 workers       │  per-tenant queues / fair scheduling
   │ database shards  │  rows keyed by tenant_id
   │ queues, caches   │
   └──────────────────┘
```
**One request, step by step:**
1. The client calls `acme.app.example.com/api/messages`. The edge terminates TLS and passes the request to a router.
2. The router reads the tenant from the auth token (`acme`), finds `acme → cell 7, epoch 12` in its in-memory table, and takes a token from acme's bucket. No token: 429 with `Retry-After`.
3. The cell's front computes acme's shuffle shard (workers 5, 18, 40, 61 of 64) and sends the request to one of them (the least loaded, or at random); if that one fails, it retries on another of the four, never outside them.
4. The worker serves it from cell 7's database, every query filtered by `tenant_id = acme`.
5. If acme is being moved, cell 7 answers 503 + `Retry-After` during the freeze, or "moved, epoch 13" after the flip; the router refreshes its table and resends to the new cell.

## 8. Deep dive: isolation: pools, static shards, cells and shuffle shards
> **In one line:** the fewer resources two tenants share, the less one can hurt the other; shuffle sharding gives every tenant a nearly private combination of shared workers.
>
> **Picture:** four ways to seat guests at a wedding where one guest will start a food fight: one big table (everyone gets food on them), fixed tables (one table does), separate rooms (one room does), or giving each guest four random seats across many tables (almost nobody has all four of their seats splattered).

**The four placements, with the simulation's numbers** (4,000 tenants, 64 workers, a poison tenant that crashes every worker it can reach):

| Placement | Other tenants fully down, on average | Other tenants that lost a worker | Why |
|---|---|---|---|
| One shared pool | 100% | 100% | The poison reaches every worker |
| 16 static shards of 4 | 6.24–6.25% | the same | The poison's shard-mates share all 4 workers |
| 8 cells of 8 | 12.49–12.50% | the same | The poison's cell-mates share all 8 |
| Shuffle shards of 4 | 0.006–0.011 tenants (0.0001–0.0003%), worst 1 | 23.23–23.26% | Only a tenant with exactly the same 4 workers is fully down |

**Why shuffle sharding works, with numbers:** with n = 64 workers and k = 4, there are C(64, 4) = 635,376 possible shards. For one other tenant, the chance of sharing j of my workers is hypergeometric: `C(4, j) × C(60, 4 − j) / C(64, 4)`: 76.7% share none, 21.5% one, 1.67% two, 0.038% three and 0.000157% all four. The simulation counted all 8 million pairs per world and Python matched the formula (section 9).

**The trade:** shuffle sharding turns a few tenants *fully* down into many tenants *slightly* degraded: 23% of tenants lose one of their 4 workers (a quarter of their capacity). That's acceptable only if the client or the cell front **retries on the tenant's other workers**, and workers have headroom. Retrying outside the shard (`RETRY_OUTSIDE_SHARD`) lets the poison crash the whole fleet: in the simulation every one of the 4,000 poison tenants then crashed workers outside its shard.

**The shard must be deterministic:** computed from (cell, tenant) alone, so every router and every restart agree. `SHUFFLE_ORDER_DEPENDENT` drew shards from one shared random stream in sign-up order; after a "restart" that loaded tenants in reverse, all 4,000 shards changed, which in production means every tenant's caches, connections and sticky sessions move at once. `SHUFFLE_WITH_REPLACEMENT` gave 357 tenants in the first world fewer than 4 distinct workers.

**Cells and shuffle sharding together:** cells cap the damage of things shuffle sharding can't: a bad deploy, a corrupted database, a broken cache cluster, a regional dependency. Shuffle sharding inside each cell caps the damage of per-tenant poison and overload. AWS describes using both (cells for many services, shuffle sharding for Route 53 and others); Route 53 gives each hosted zone four name servers from a large pool, so an attack on one domain's name servers rarely covers another domain's whole set.

## 9. The simulation: poison, noise, deploys, migrations and a new cell
> **In one line:** 4 worlds of 4,000 tenants on 64 workers; every tenant tried as the poison, one noisy tenant, a bad build, hundreds of live moves through lagging routers, and a 9th cell; every check passes, and every planted bug breaks one.
>
> **Picture:** the block of flats again: flood every flat in turn and count dry ceilings; play loud music in one; repaint one floor at a time; and move families between floors while they keep receiving post.

```java
import java.util.*;

// A multi-tenant fleet, simulated: 4,000 tenants on 64 workers placed four ways (one shared pool, 16 static shards of 4,
// 8 cells of 8, shuffle shards of 4 workers per tenant). Each of 4 seeded worlds runs five phases, each with its own Random:
// a poison tenant (every tenant tried once), a noisy tenant, a bad deploy over the cells, live tenant migrations between
// cells, and adding a 9th cell. Ten planted bugs must each fail a check.
public class TenantSim {
    enum Bug { NONE, SHUFFLE_WITH_REPLACEMENT, SHUFFLE_ORDER_DEPENDENT, RETRY_OUTSIDE_SHARD, NO_TENANT_QUOTA, ONE_SHARED_QUOTA,
               DEPLOY_ALL_AT_ONCE, MIGRATION_NO_FREEZE, FLIP_BEFORE_COPY_DONE, OLD_CELL_ACCEPTS_AFTER_FLIP, CELL_BY_HASH_MOD }
    static Bug bug = Bug.NONE;
    static final int W = 64, T = 4000, K = 4, CELLS = 8, TICKS = 1000, CAP = 30, QMAX = 100, RATE = 4, BURST = 20, BAKE = 30;
    record World(String name, long seed, double quiet, int noisy, int migrations, int routerLag, boolean skewed) {}
    static final World[] WORLDS = {
        new World("calm", 10501, 0.10, 3000, 40, 3, false), new World("busy", 10502, 0.25, 4000, 40, 3, false),
        new World("skewed", 10503, 0.10, 2500, 40, 6, true), new World("churn", 10504, 0.10, 3000, 120, 10, false) };
    static StringBuilder dump;

    static long mix(long z) {                                  // SplitMix64: a well-spread hash of a long
        z += 0x9E3779B97F4A7C15L; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31);
    }
    static int pick(long mask, Random r) {                     // a uniformly random set bit of mask
        int k = r.nextInt(Long.bitCount(mask));
        for (int i = 0; i < k; i++) mask &= mask - 1;
        return Long.numberOfTrailingZeros(mask);
    }

    // Shuffle sharding: each tenant's K workers come from a Random seeded by (world, tenant) alone, so any router, in any
    // order, after any restart, computes the same shard.
    static long[] shuffleShards(long seed, boolean reverse) {
        long[] m = new long[T]; Random shared = new Random(seed);
        for (int i = 0; i < T; i++) {
            int t = reverse ? T - 1 - i : i;
            Random r = bug == Bug.SHUFFLE_ORDER_DEPENDENT ? shared : new Random(mix(seed * 1_000_003L + t));
            long mask = 0;
            if (bug == Bug.SHUFFLE_WITH_REPLACEMENT) for (int j = 0; j < K; j++) mask |= 1L << r.nextInt(W);
            else {                                             // partial Fisher-Yates: K distinct workers
                int[] p = new int[W]; for (int j = 0; j < W; j++) p[j] = j;
                for (int j = 0; j < K; j++) { int x = j + r.nextInt(W - j); int s = p[j]; p[j] = p[x]; p[x] = s; mask |= 1L << p[j]; }
            }
            m[t] = mask;
        }
        return m;
    }
    static int[] cellTable(long seed) {                        // the router's table, written once when each tenant signs up
        int[] c = new int[T]; for (int t = 0; t < T; t++) c[t] = (int) Long.remainderUnsigned(mix(seed * 17 + t), CELLS); return c;
    }
    static int cellOf(int[] table, long seed, int t, int cells) {
        return bug == Bug.CELL_BY_HASH_MOD ? (int) Long.remainderUnsigned(mix(seed * 17 + t), cells) : table[t];
    }

    // The poison request crashes the worker it reaches; the client (and the tenant's other users) keep retrying on a healthy
    // worker, so in the end every worker the tenant can reach is down.
    static long poison(long[] masks, int p, Random r) {
        long crashed = 0; int w = pick(masks[p], r);
        for (int attempt = 0; attempt < W; attempt++) {
            crashed |= 1L << w;
            long healthy = (bug == Bug.RETRY_OUTSIDE_SHARD ? -1L : masks[p]) & ~crashed;
            if (healthy == 0) break;
            w = pick(healthy, r);
        }
        return crashed;
    }
    // returns {sum of tenants fully down, max fully down, sum of tenants hurt (lost at least one worker), poison choices whose crash left the shard}
    static long[] blast(long[] masks, Random r, boolean dumpIt) {
        long sumFull = 0, maxFull = 0, sumHurt = 0, outside = 0;
        for (int p = 0; p < T; p++) {
            long c = poison(masks, p, r);
            if ((c & ~masks[p]) != 0) outside++;
            if (dumpIt) dump.append("C ").append(p).append(' ').append(Long.toHexString(c)).append('\n');
            long full = 0, hurt = 0;
            for (int t = 0; t < T; t++) if (t != p) { if ((masks[t] & ~c) == 0) full++; if ((masks[t] & c) != 0) hurt++; }
            sumFull += full; sumHurt += hurt; maxFull = Math.max(maxFull, full);
        }
        return new long[] {sumFull, maxFull, sumHurt, outside};
    }

    // quota: 0 none, 1 a token bucket per tenant (RATE a tick, BURST), 2 one shared bucket (1,200 a tick, 2,400)
    // returns {quiet tenants hurt, quiet drops, quiet rejects, worst quiet wait x10, noisy accepted, noisy sent}
    static long[] noisy(long[] masks, int quota, World wd, int loud, Random r) {
        double[] rate = new double[T];
        Random rr = new Random(wd.seed() + 5);
        for (int t = 0; t < T; t++) rate[t] = wd.skewed() && rr.nextInt(100) == 0 ? 1.5 : wd.skewed() ? 0.05 : wd.quiet();
        double[] tok = new double[T]; Arrays.fill(tok, BURST); double shared = 2400;
        int[] q = new int[W]; boolean[] hurt = new boolean[T];
        long drops = 0, rejects = 0, worst = 0, nAcc = 0, nSent = 0;
        for (int tick = 0; tick < TICKS; tick++) {
            for (int t = 0; t < T; t++) tok[t] = Math.min(BURST, tok[t] + RATE);
            shared = Math.min(2400, shared + 1200);
            for (int pass = 0; pass < 2; pass++)               // the noisy tenant's requests arrive first: the worst case
                for (int t = 0; t < T; t++) {
                    if ((t == loud) != (pass == 0)) continue;
                    int n = t == loud ? wd.noisy() : (int) rate[t] + (r.nextDouble() < rate[t] - (int) rate[t] ? 1 : 0);
                    for (int i = 0; i < n; i++) {
                        if (t == loud) nSent++;
                        boolean ok = quota == 0 || (quota == 1 ? tok[t] >= 1 : shared >= 1);
                        if (!ok) { if (t != loud) { rejects++; hurt[t] = true; } continue; }
                        if (quota == 1) tok[t]--; else if (quota == 2) shared--;
                        int w = pick(masks[t], r);
                        if (q[w] >= QMAX) { if (t != loud) { drops++; hurt[t] = true; } continue; }
                        q[w]++; if (t == loud) nAcc++; else worst = Math.max(worst, (q[w] * 10L + CAP - 1) / CAP);
                    }
                }
            for (int w = 0; w < W; w++) q[w] = Math.max(0, q[w] - CAP);
        }
        long h = 0; for (int t = 0; t < T; t++) if (hurt[t]) h++;
        return new long[] {h, drops, rejects, worst, nAcc, nSent};
    }

    // A bad build goes out in waves over the cells, smallest cell first, BAKE ticks apart; the alarm fires `detect` ticks
    // after the first cell gets it and the rollout stops. returns {cells deployed, tenants affected, largest cell}
    static int[] deploy(int[] table, long seed, Random r) {
        int[] size = new int[CELLS]; for (int t = 0; t < T; t++) size[cellOf(table, seed, t, CELLS)]++;
        Integer[] order = new Integer[CELLS]; for (int c = 0; c < CELLS; c++) order[c] = c;
        Arrays.sort(order, Comparator.comparingInt((Integer c) -> size[c]).thenComparingInt(c -> c));
        int[] waves = bug == Bug.DEPLOY_ALL_AT_ONCE ? new int[] {8} : new int[] {1, 1, 2, 4};
        int detect = 5 + r.nextInt(20), start = 0, idx = 0, cells = 0, affected = 0, largest = 0;
        for (int c = 0; c < CELLS; c++) largest = Math.max(largest, size[c]);
        for (int wv : waves) {
            if (start > detect) break;
            for (int j = 0; j < wv; j++) { int c = order[idx++]; cells++; affected += size[c];
                if (dump != null) dump.append("D ").append(start).append(' ').append(c).append(' ').append(size[c]).append('\n'); }
            start += BAKE;
        }
        if (dump != null) dump.append("E ").append(detect).append(' ').append(largest).append('\n');
        return new int[] {cells, affected, largest};
    }

    // One tenant moves from cell a to cell b. At tick f cell a freezes the tenant (rejects its writes) and a copy of its data
    // as of f starts; it takes `copy` ticks. At f + copy the routing table flips to epoch 2 (cell b), cell b installs the copy and
    // starts accepting; cell a keeps a "moved" marker and rejects. Routers see the table up to `lag` ticks late. The client
    // writes one new record a tick, retries rejected ones next tick, in order, up to 3 tries a tick.
    // returns {acked, rejected tries, longest wait, lost, duplicated, never acked}
    static long[] migrate(int t, int a, int b, Random r, int lag) {
        int f = 30, copy = 10 + r.nextInt(20), flip = bug == Bug.FLIP_BEFORE_COPY_DONE ? f : f + copy, end = f + copy + 60;
        List<Integer> oldData = new ArrayList<>(), newData = new ArrayList<>(), acked = new ArrayList<>(), snapshot = null;
        ArrayDeque<int[]> pending = new ArrayDeque<>(); int nextId = 0; long rejected = 0, longest = 0;
        for (int tick = 0; tick < end; tick++) {
            if (tick == f) snapshot = new ArrayList<>(oldData);
            if (tick == f + copy) { List<Integer> nd = new ArrayList<>(snapshot); if (bug != Bug.FLIP_BEFORE_COPY_DONE) nd.addAll(newData); newData = nd; }
            if (tick < end - 40) pending.add(new int[] {nextId++, tick});
            for (int tries = 0; tries < 3 && !pending.isEmpty(); tries++) {
                int[] wr = pending.peek(); int view = tick - r.nextInt(lag + 1); int epoch = view >= flip ? 2 : 1;
                boolean ok;
                if (epoch == 1) ok = tick < f || (bug == Bug.MIGRATION_NO_FREEZE && tick < flip) || (bug == Bug.OLD_CELL_ACCEPTS_AFTER_FLIP && tick >= flip);
                else ok = tick >= flip;
                if (!ok) { rejected++; break; }
                (epoch == 1 ? oldData : newData).add(wr[0]); acked.add(wr[0]); longest = Math.max(longest, tick - wr[1]); pending.poll();
            }
        }
        Map<Integer, Integer> cnt = new HashMap<>(); for (int x : newData) cnt.merge(x, 1, Integer::sum);
        long lost = 0, dup = 0; for (int x : acked) if (!cnt.containsKey(x)) lost++;
        for (int v : cnt.values()) dup += v - 1;
        if (dump != null) { dump.append("G ").append(t).append(' ').append(a).append(' ').append(b);
            dump.append(" |"); for (int x : acked) dump.append(' ').append(x);
            dump.append(" |"); for (int x : newData) dump.append(' ').append(x);
            dump.append(" | ").append(pending.size()).append('\n'); }
        return new long[] {acked.size(), rejected, longest, lost, dup, pending.size()};
    }

    static List<String> run(World wd, boolean print) {
        List<String> fails = new ArrayList<>();
        long seed = wd.seed();
        long[] shuf = shuffleShards(seed, false), again = shuffleShards(seed, true);
        long repeated = 0, changed = 0; for (int t = 0; t < T; t++) { if (Long.bitCount(shuf[t]) != K) repeated++; if (shuf[t] != again[t]) changed++; }
        if (repeated > 0) fails.add("shards with repeated workers " + repeated);
        if (changed > 0) fails.add("shards changed after a restart " + changed);
        int[] table = cellTable(seed);
        if (dump != null) { dump.append("W ").append(wd.name()).append('\n');
            for (int t = 0; t < T; t++) dump.append("M ").append(t).append(' ').append(Long.toHexString(shuf[t])).append(' ').append(Long.toHexString(again[t])).append('\n'); }
        long[] pairs = new long[K + 1];
        for (int i = 0; i < T; i++) for (int j = i + 1; j < T; j++) { int o = Long.bitCount(shuf[i] & shuf[j]); if (o <= K) pairs[o]++; }
        long[] sb = blast(shuf, new Random(seed + 1), dump != null);
        if (sb[3] > 0) fails.add("poison crashed workers outside its shard " + sb[3]);
        if (dump != null) { for (int j = 0; j <= K; j++) dump.append("H ").append(j).append(' ').append(pairs[j]).append('\n');
            dump.append("F ").append(sb[0]).append(' ').append(sb[2]).append('\n'); }
        int loud = new Random(seed + 2).nextInt(T);
        int quota = bug == Bug.NO_TENANT_QUOTA ? 0 : bug == Bug.ONE_SHARED_QUOTA ? 2 : 1;
        long[] nq = noisy(shuf, quota, wd, loud, new Random(seed + 3));
        if (nq[0] > 0) fails.add("quiet tenants hurt by the noisy one " + nq[0]);
        if (dump != null) dump.append("N ").append(nq[1]).append(' ').append(nq[2]).append(' ').append(nq[4]).append(' ').append(TICKS).append(' ').append(RATE).append(' ').append(BURST).append(' ').append(quota).append('\n');
        int[] dp = deploy(table, seed, new Random(seed + 4));
        if (dp[1] > dp[2]) fails.add("bad deploy reached " + dp[1] + " tenants, more than the largest cell " + dp[2]);
        Random mr = new Random(seed + 6); long[] mig = new long[6]; boolean[] moved = new boolean[T];
        for (int i = 0; i < wd.migrations(); i++) {
            int t; do t = mr.nextInt(T); while (moved[t]); moved[t] = true;
            int a = table[t], b = (a + 1 + mr.nextInt(CELLS - 1)) % CELLS;
            long[] m = migrate(t, a, b, mr, wd.routerLag());
            for (int j = 0; j < 6; j++) mig[j] = j == 2 ? Math.max(mig[j], m[j]) : mig[j] + m[j];
        }
        if (mig[3] > 0) fails.add("lost writes " + mig[3]);
        if (mig[4] > 0) fails.add("duplicated writes " + mig[4]);
        if (mig[5] > 0) fails.add("writes never acknowledged " + mig[5]);
        long movedByResize = 0;
        for (int t = 0; t < T; t++) { int c8 = cellOf(table, seed, t, CELLS), c9 = cellOf(table, seed, t, CELLS + 1); if (c8 != c9) movedByResize++;
            if (dump != null) dump.append("R ").append(t).append(' ').append(c8).append(' ').append(c9).append('\n'); }
        if (movedByResize > 0) fails.add("tenants moved by adding a cell " + movedByResize);
        if (!print) return fails;

        System.out.printf("world %s: %,d tenants, %d workers; seed %d%n", wd.name(), T, W, seed);
        System.out.printf("  shuffle shards: every tenant has %d distinct workers: %b; the same after a restart in reverse order: %b%n", K, repeated == 0, changed == 0);
        long allPairs = (long) T * (T - 1) / 2; StringBuilder ps = new StringBuilder();
        for (int j = 0; j <= K; j++) ps.append(String.format("%s%d: %,d", j == 0 ? "" : ", ", j, pairs[j]));
        System.out.printf("  pairs of tenants sharing j workers (of %,d pairs): %s%n", allPairs, ps);
        long[] shared = new long[T]; Arrays.fill(shared, -1L);
        long[] stat = new long[T]; Random sr = new Random(seed + 7); for (int t = 0; t < T; t++) stat[t] = 0xFL << (4 * sr.nextInt(16));
        long[] cell = new long[T]; for (int t = 0; t < T; t++) cell[t] = 0xFFL << (8 * table[t]);
        System.out.println("  a poison tenant crashes every worker it reaches (each of the 4,000 tenants tried once); other tenants:");
        String[] names = {"one shared pool", "16 static shards of 4", "8 cells of 8", "shuffle shards of 4"};
        long[][] sets = {shared, stat, cell, shuf};
        for (int s = 0; s < 4; s++) {
            long[] b = s == 3 ? sb : blast(sets[s], new Random(seed + 1), false);
            System.out.printf("    %-22s fully down: %,9.3f tenants on average (%8.4f%%), worst %,d; lost a worker: %7.3f%%%n", names[s],
                (double) b[0] / T, 100.0 * b[0] / T / (T - 1), b[1], 100.0 * b[2] / T / (T - 1));
        }
        System.out.printf("  a noisy tenant sends %,d requests a tick (fleet capacity %,d a tick, queues of %d per worker):%n", wd.noisy(), W * CAP, QMAX);
        long[][] nr = {noisy(shared, 0, wd, loud, new Random(seed + 3)), noisy(shuf, 0, wd, loud, new Random(seed + 3)), nq};
        String[] nn = {"one shared pool, no quota", "shuffle shards, no quota", "shuffle shards, per-tenant quota"};
        for (int s = 0; s < 3; s++)
            System.out.printf("    %-33s quiet tenants hurt %,5d, requests dropped %,7d, rejected %,d, worst queue wait %.1f ticks; noisy accepted %,d%n",
                nn[s], nr[s][0], nr[s][1], nr[s][2], nr[s][3] / 10.0, nr[s][4]);
        System.out.printf("  bad deploy: waves of 1, 1, 2, 4 cells, %d ticks apart; alarm after the first cell: %d cell(s), %,d tenants hurt (largest cell %,d)%n", BAKE, dp[0], dp[1], dp[2]);
        System.out.printf("  migrations: %d tenants moved, %,d writes acknowledged, %,d tries rejected, longest wait %d ticks; lost %d, duplicated %d, never acknowledged %d%n",
            wd.migrations(), mig[0], mig[1], mig[2], mig[3], mig[4], mig[5]);
        long modMoved = 0; for (int t = 0; t < T; t++) if (Long.remainderUnsigned(mix(seed * 17 + t), CELLS + 1) != table[t]) modMoved++;
        System.out.printf("  adding a 9th cell: tenants moved without a migration %d (with cell = hash %% cells it would be %,d)%n", movedByResize, modMoved);
        System.out.println("  checks: " + (fails.isEmpty() ? "all pass" : String.join("; ", fails)));
        return fails;
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) {
            bug = args.length > 1 ? Bug.valueOf(args[1]) : Bug.NONE; dump = new StringBuilder();
            for (World w : WORLDS) run(w, false);
            System.out.print(dump); return;
        }
        for (World w : WORLDS) run(w, true);
        System.out.println("planted bugs (each must fail a check in some world):");
        int caught = 0; Bug[] bugs = Arrays.copyOfRange(Bug.values(), 1, Bug.values().length);
        for (Bug b : bugs) {
            bug = b; int failing = 0; String first = null;
            for (World w : WORLDS) { List<String> f = run(w, false); if (!f.isEmpty()) { failing++; if (first == null) first = w.name() + ": " + f; } }
            bug = Bug.NONE; if (failing > 0) caught++;
            System.out.printf("  %-28s worlds failing %d of 4 %s%n", b, failing, failing > 0 ? "(" + first + ")" : "NOT CAUGHT");
        }
        System.out.printf("  %d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
world calm: 4,000 tenants, 64 workers; seed 10501
  shuffle shards: every tenant has 4 distinct workers: true; the same after a restart in reverse order: true
  pairs of tenants sharing j workers (of 7,998,000 pairs): 0: 6,137,689, 1: 1,723,402, 2: 133,915, 3: 2,972, 4: 22
  a poison tenant crashes every worker it reaches (each of the 4,000 tenants tried once); other tenants:
    one shared pool        fully down: 3,999.000 tenants on average (100.0000%), worst 3,999; lost a worker: 100.000%
    16 static shards of 4  fully down:   250.061 tenants on average (  6.2531%), worst 282; lost a worker:   6.253%
    8 cells of 8           fully down:   499.598 tenants on average ( 12.4931%), worst 531; lost a worker:  12.493%
    shuffle shards of 4    fully down:     0.011 tenants on average (  0.0003%), worst 1; lost a worker:  23.260%
  a noisy tenant sends 3,000 requests a tick (fleet capacity 1,920 a tick, queues of 100 per worker):
    one shared pool, no quota         quiet tenants hurt 3,999, requests dropped 399,127, rejected 0, worst queue wait 3.4 ticks; noisy accepted 1,922,966
    shuffle shards, no quota          quiet tenants hurt   961, requests dropped  26,191, rejected 0, worst queue wait 0.7 ticks; noisy accepted 120,280
    shuffle shards, per-tenant quota  quiet tenants hurt     0, requests dropped       0, rejected 0, worst queue wait 0.7 ticks; noisy accepted 4,016
  bad deploy: waves of 1, 1, 2, 4 cells, 30 ticks apart; alarm after the first cell: 1 cell(s), 470 tenants hurt (largest cell 532)
  migrations: 40 tenants moved, 2,832 writes acknowledged, 928 tries rejected, longest wait 31 ticks; lost 0, duplicated 0, never acknowledged 0
  adding a 9th cell: tenants moved without a migration 0 (with cell = hash % cells it would be 3,584)
  checks: all pass
world busy: 4,000 tenants, 64 workers; seed 10502
  shuffle shards: every tenant has 4 distinct workers: true; the same after a restart in reverse order: true
  pairs of tenants sharing j workers (of 7,998,000 pairs): 0: 6,139,977, 1: 1,721,566, 2: 133,470, 3: 2,973, 4: 14
  a poison tenant crashes every worker it reaches (each of the 4,000 tenants tried once); other tenants:
    one shared pool        fully down: 3,999.000 tenants on average (100.0000%), worst 3,999; lost a worker: 100.000%
    16 static shards of 4  fully down:   249.792 tenants on average (  6.2463%), worst 269; lost a worker:   6.246%
    8 cells of 8           fully down:   499.663 tenants on average ( 12.4947%), worst 531; lost a worker:  12.495%
    shuffle shards of 4    fully down:     0.007 tenants on average (  0.0002%), worst 1; lost a worker:  23.231%
  a noisy tenant sends 4,000 requests a tick (fleet capacity 1,920 a tick, queues of 100 per worker):
    one shared pool, no quota         quiet tenants hurt 3,999, requests dropped 998,434, rejected 0, worst queue wait 3.4 ticks; noisy accepted 1,923,427
    shuffle shards, no quota          quiet tenants hurt   920, requests dropped  62,384, rejected 0, worst queue wait 1.2 ticks; noisy accepted 120,280
    shuffle shards, per-tenant quota  quiet tenants hurt     0, requests dropped       0, rejected 0, worst queue wait 1.1 ticks; noisy accepted 4,016
  bad deploy: waves of 1, 1, 2, 4 cells, 30 ticks apart; alarm after the first cell: 1 cell(s), 467 tenants hurt (largest cell 532)
  migrations: 40 tenants moved, 2,754 writes acknowledged, 857 tries rejected, longest wait 32 ticks; lost 0, duplicated 0, never acknowledged 0
  adding a 9th cell: tenants moved without a migration 0 (with cell = hash % cells it would be 3,583)
  checks: all pass
world skewed: 4,000 tenants, 64 workers; seed 10503
  shuffle shards: every tenant has 4 distinct workers: true; the same after a restart in reverse order: true
  pairs of tenants sharing j workers (of 7,998,000 pairs): 0: 6,139,040, 1: 1,721,658, 2: 134,246, 3: 3,045, 4: 11
  a poison tenant crashes every worker it reaches (each of the 4,000 tenants tried once); other tenants:
    one shared pool        fully down: 3,999.000 tenants on average (100.0000%), worst 3,999; lost a worker: 100.000%
    16 static shards of 4  fully down:   249.677 tenants on average (  6.2435%), worst 277; lost a worker:   6.243%
    8 cells of 8           fully down:   499.679 tenants on average ( 12.4951%), worst 531; lost a worker:  12.495%
    shuffle shards of 4    fully down:     0.006 tenants on average (  0.0001%), worst 1; lost a worker:  23.243%
  a noisy tenant sends 2,500 requests a tick (fleet capacity 1,920 a tick, queues of 100 per worker):
    one shared pool, no quota         quiet tenants hurt 3,999, requests dropped 257,432, rejected 0, worst queue wait 3.4 ticks; noisy accepted 1,914,459
    shuffle shards, no quota          quiet tenants hurt   916, requests dropped  16,287, rejected 0, worst queue wait 0.5 ticks; noisy accepted 120,280
    shuffle shards, per-tenant quota  quiet tenants hurt     0, requests dropped       0, rejected 0, worst queue wait 0.6 ticks; noisy accepted 4,016
  bad deploy: waves of 1, 1, 2, 4 cells, 30 ticks apart; alarm after the first cell: 1 cell(s), 466 tenants hurt (largest cell 532)
  migrations: 40 tenants moved, 2,742 writes acknowledged, 930 tries rejected, longest wait 32 ticks; lost 0, duplicated 0, never acknowledged 0
  adding a 9th cell: tenants moved without a migration 0 (with cell = hash % cells it would be 3,588)
  checks: all pass
world churn: 4,000 tenants, 64 workers; seed 10504
  shuffle shards: every tenant has 4 distinct workers: true; the same after a restart in reverse order: true
  pairs of tenants sharing j workers (of 7,998,000 pairs): 0: 6,138,267, 1: 1,723,319, 2: 133,455, 3: 2,946, 4: 13
  a poison tenant crashes every worker it reaches (each of the 4,000 tenants tried once); other tenants:
    one shared pool        fully down: 3,999.000 tenants on average (100.0000%), worst 3,999; lost a worker: 100.000%
    16 static shards of 4  fully down:   249.614 tenants on average (  6.2419%), worst 268; lost a worker:   6.242%
    8 cells of 8           fully down:   499.631 tenants on average ( 12.4939%), worst 529; lost a worker:  12.494%
    shuffle shards of 4    fully down:     0.007 tenants on average (  0.0002%), worst 1; lost a worker:  23.252%
  a noisy tenant sends 3,000 requests a tick (fleet capacity 1,920 a tick, queues of 100 per worker):
    one shared pool, no quota         quiet tenants hurt 3,999, requests dropped 398,765, rejected 0, worst queue wait 3.4 ticks; noisy accepted 1,922,986
    shuffle shards, no quota          quiet tenants hurt   931, requests dropped  24,977, rejected 0, worst queue wait 0.7 ticks; noisy accepted 120,280
    shuffle shards, per-tenant quota  quiet tenants hurt     0, requests dropped       0, rejected 0, worst queue wait 0.6 ticks; noisy accepted 4,016
  bad deploy: waves of 1, 1, 2, 4 cells, 30 ticks apart; alarm after the first cell: 1 cell(s), 465 tenants hurt (largest cell 530)
  migrations: 120 tenants moved, 8,266 writes acknowledged, 3,208 tries rejected, longest wait 36 ticks; lost 0, duplicated 0, never acknowledged 0
  adding a 9th cell: tenants moved without a migration 0 (with cell = hash % cells it would be 3,590)
  checks: all pass
planted bugs (each must fail a check in some world):
  SHUFFLE_WITH_REPLACEMENT     worlds failing 4 of 4 (calm: [shards with repeated workers 357])
  SHUFFLE_ORDER_DEPENDENT      worlds failing 4 of 4 (calm: [shards changed after a restart 4000])
  RETRY_OUTSIDE_SHARD          worlds failing 4 of 4 (calm: [poison crashed workers outside its shard 4000])
  NO_TENANT_QUOTA              worlds failing 4 of 4 (calm: [quiet tenants hurt by the noisy one 961])
  ONE_SHARED_QUOTA             worlds failing 4 of 4 (calm: [quiet tenants hurt by the noisy one 3999])
  DEPLOY_ALL_AT_ONCE           worlds failing 4 of 4 (calm: [bad deploy reached 4000 tenants, more than the largest cell 532])
  MIGRATION_NO_FREEZE          worlds failing 4 of 4 (calm: [lost writes 728])
  FLIP_BEFORE_COPY_DONE        worlds failing 4 of 4 (calm: [lost writes 803])
  OLD_CELL_ACCEPTS_AFTER_FLIP  worlds failing 4 of 4 (calm: [lost writes 177])
  CELL_BY_HASH_MOD             worlds failing 4 of 4 (calm: [tenants moved by adding a cell 3584])
  10/10 planted bugs caught
```

**Reading the output:**
- **Pairs:** about 6.14 million pairs share no worker, 1.72 million one, 134,000 two, 3,000 three, and 11 to 22 all four, per world (the formula says 12.6).
- **Poison:** the shared pool loses everyone; static shards lose about 250 tenants (6.25%), cells about 500 (12.5%); shuffle shards 0.006 to 0.011 tenants on average and never more than 1, but 23% of tenants lose one worker.
- **Noisy neighbour:** with no quota, the shared pool drops requests of all 3,999 quiet tenants (257,432 to 998,434 drops), because the noisy tenant fills every queue. Shuffle shards without a quota confine it to its 4 workers: 916 to 961 quiet tenants (those sharing one of its workers) lose some requests (16,287 to 62,384). With a **per-tenant token bucket**, no quiet tenant loses anything, and the noisy tenant got 4,016 requests through in 1,000 ticks: its burst of 20 plus 4 a tick, the most the bucket allows (4,020).
- **The quota must be per tenant:** `ONE_SHARED_QUOTA` (one bucket for everybody) let the noisy tenant drain it and 3,999 quiet tenants were rejected; `NO_TENANT_QUOTA` hurt 961.
- **Bad deploy:** the alarm (5 to 24 ticks) always fired before the second wave (30 ticks), so only the first, smallest cell got the build: 465 to 470 tenants of 4,000. `DEPLOY_ALL_AT_ONCE` hurt all 4,000.
- **Migrations:** 2,742 to 8,266 writes acknowledged per world, none lost, none duplicated, none left waiting. The cost: 857 to 3,208 rejected tries, and a write waited up to 31 to 36 ticks (the copy time plus router lag). The three migration bugs each lost writes: `MIGRATION_NO_FREEZE` (the old cell accepts during the copy, after the snapshot), `FLIP_BEFORE_COPY_DONE` (the new cell accepts, then the arriving copy overwrites those writes) and `OLD_CELL_ACCEPTS_AFTER_FLIP` (stale routers keep writing to the old cell, which has stopped owning the tenant).
- **Adding a cell:** with a routing table, 0 tenants move until you choose to migrate them; with `cell = hash % cells`, adding the 9th cell would have moved 3,583 to 3,590 of 4,000 (8/9 of them).

**The independent check (`xcheck.py`, Python, from the dump):**
```python
# Independent check of TenantSim from its dump (java TenantSim dump [BUG]). Python re-derives every number from the raw
# placement and logs: each tenant's shuffle shard (and the one recomputed in reverse order), the workers each poison tenant
# crashed, the noisy tenant's admitted requests, the deploy waves, every migrated tenant's acknowledged writes and final data,
# and each tenant's cell before and after adding a cell. It compares the pair overlaps with the hypergeometric formula.
import subprocess, platform
from math import comb
from collections import Counter, defaultdict

W, K = 64, 4
def check(text):
    bad = defaultdict(int); st = Counter(); worlds = []
    for block in text.split('W ')[1:]:
        lines = block.split('\n'); worlds.append(lines[0]); masks = {}; crashed = {}; hist = {}; waves = []; detect = largest = 0
        for l in lines[1:]:
            t = l.split()
            if not t: continue
            if t[0] == 'M':
                m, again = int(t[2], 16), int(t[3], 16); masks[int(t[1])] = m
                if bin(m).count('1') != K: bad['shard without 4 distinct workers'] += 1
                if m != again: bad['shard differs after restart'] += 1
            elif t[0] == 'C': crashed[int(t[1])] = int(t[2], 16)
            elif t[0] == 'H': hist[int(t[1])] = int(t[2])
            elif t[0] == 'F': rep_full, rep_hurt = int(t[1]), int(t[2])
            elif t[0] == 'N':
                drops, rejects, acc, ticks, rate, burst, quota = map(int, t[1:])
                if drops or rejects: bad['quiet tenant hurt'] += 1
                if quota != 1 or acc > burst + rate * ticks: bad['noisy tenant not limited per tenant'] += 1
                st['noisy accepted'] += acc
            elif t[0] == 'D': waves.append((int(t[1]), int(t[2]), int(t[3])))
            elif t[0] == 'E': detect, largest = int(t[1]), int(t[2])
            elif t[0] == 'G':
                parts = l.split('|'); acked = list(map(int, parts[1].split())); final = list(map(int, parts[2].split())); pending = int(parts[3])
                st['migrations'] += 1; st['acked'] += len(acked)
                c = Counter(final)
                bad['lost writes'] += sum(1 for x in acked if x not in c)
                bad['duplicated writes'] += sum(v - 1 for v in c.values())
                bad['never acknowledged'] += pending
                if final != sorted(final): bad['writes out of order'] += 1
            elif t[0] == 'R':
                if t[2] != t[3]: bad['moved by adding a cell'] += 1
        T = len(masks)
        # the poison: with retries until no healthy worker is left, it must have crashed exactly its own shard
        full = hurt = 0
        for p, c in crashed.items():
            if c & ~masks[p]: bad['poison crashed outside its shard'] += 1
            full += sum(1 for t, m in masks.items() if t != p and m & ~c == 0)
            hurt += sum(1 for t, m in masks.items() if t != p and m & c)
        if (full, hurt) != (rep_full, rep_hurt): bad['blast radius differs from Java'] += 1
        # pair overlaps: recount from the masks, compare with Java and with the hypergeometric expectation
        ms = list(masks.values()); mine = Counter()
        bycount = Counter(ms)
        for i in range(T):
            mi = ms[i]
            for j in range(i + 1, T): mine[bin(mi & ms[j]).count('1')] += 1
        if any(mine[j] != hist[j] for j in range(K + 1)): bad['pair overlaps differ from Java'] += 1
        for j in range(K + 1): st['pairs%d' % j] += mine[j]
        st['identical pairs'] += sum(comb(v, 2) for v in bycount.values())
        # deploy: waves BAKE apart, none started after the alarm, and the damage bounded by one cell
        starts = sorted(set(w[0] for w in waves))
        if any(s > detect for s in starts): bad['wave started after the alarm'] += 1
        if sum(w[2] for w in waves) > largest: bad['deploy beyond one cell'] += 1
        st['deploy hurt'] += sum(w[2] for w in waves)
    return worlds, bad, st

def main():
    print('Python', platform.python_version())
    pairs = 4000 * 3999 // 2
    exp = [pairs * comb(K, j) * comb(W - K, K - j) / comb(W, K) for j in range(K + 1)]
    print('expected pairs per world sharing j workers (hypergeometric):', ', '.join('%d: %.1f' % (j, e) for j, e in enumerate(exp)))
    for b in ['correct', 'SHUFFLE_WITH_REPLACEMENT', 'SHUFFLE_ORDER_DEPENDENT', 'RETRY_OUTSIDE_SHARD', 'NO_TENANT_QUOTA', 'ONE_SHARED_QUOTA',
              'DEPLOY_ALL_AT_ONCE', 'MIGRATION_NO_FREEZE', 'FLIP_BEFORE_COPY_DONE', 'OLD_CELL_ACCEPTS_AFTER_FLIP', 'CELL_BY_HASH_MOD']:
        args = ['java', 'TenantSim.java', 'dump'] + ([] if b == 'correct' else [b])
        worlds, bad, st = check(subprocess.run(args, capture_output=True, text=True, check=True).stdout)
        if b == 'correct':
            print('pairs over 4 worlds sharing j workers:', ', '.join('%d: %s' % (j, format(st['pairs%d' % j], ',')) for j in range(K + 1)),
                  '(expected', ', '.join('%.0f' % (4 * e) for e in exp) + ')')
        v = '; '.join('%s %s' % (k, format(n, ',')) for k, n in sorted(bad.items()) if n) or 'no violations'
        print('%-28s %d worlds, %s migrations, %s acked writes, deploy hurt %s tenants: %s' % (b, len(worlds), format(st['migrations'], ','),
              format(st['acked'], ','), format(st['deploy hurt'], ','), v))
main()
```

**Its output:**
```text
Python 3.13.5
expected pairs per world sharing j workers (hypergeometric): 0: 6138262.6, 1: 1723021.1, 2: 133682.7, 3: 3021.1, 4: 12.6
pairs over 4 worlds sharing j workers: 0: 24,554,973, 1: 6,889,945, 2: 535,086, 3: 11,936, 4: 60 (expected 24553050, 6892084, 534731, 12084, 50)
correct                      4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: no violations
SHUFFLE_WITH_REPLACEMENT     4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: shard without 4 distinct workers 1,456
SHUFFLE_ORDER_DEPENDENT      4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: shard differs after restart 16,000
RETRY_OUTSIDE_SHARD          4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: poison crashed outside its shard 16,000
NO_TENANT_QUOTA              4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: noisy tenant not limited per tenant 4; quiet tenant hurt 4
ONE_SHARED_QUOTA             4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: noisy tenant not limited per tenant 4; quiet tenant hurt 4
DEPLOY_ALL_AT_ONCE           4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 16,000 tenants: deploy beyond one cell 4
MIGRATION_NO_FREEZE          4 worlds, 240 migrations, 16,604 acked writes, deploy hurt 1,868 tenants: lost writes 4,604
FLIP_BEFORE_COPY_DONE        4 worlds, 240 migrations, 16,763 acked writes, deploy hurt 1,868 tenants: lost writes 4,755
OLD_CELL_ACCEPTS_AFTER_FLIP  4 worlds, 240 migrations, 16,726 acked writes, deploy hurt 1,868 tenants: lost writes 2,431
CELL_BY_HASH_MOD             4 worlds, 240 migrations, 16,594 acked writes, deploy hurt 1,868 tenants: moved by adding a cell 14,345
```
- Python agrees: no violations on the correct run, each bug shows up as its own kind of violation, and the pair overlaps over 4 worlds (60 identical pairs against 50 expected, 11,936 sharing three against 12,084) match the hypergeometric formula within normal random variation.

## 10. Deep dive: noisy neighbours: quotas, fair queues and admission
> **In one line:** limit each tenant at the front door with its own token bucket, schedule fairly inside, and shed load by tenant, not by arrival.
>
> **Picture:** a buffet with a plate size per guest: one hungry guest can't empty the trays, and the queue lets each guest take a turn.

- **Per-tenant token buckets at the router:** rate and burst from the tenant's tier (`limits`). One bucket per tenant, not one shared bucket: the simulation's shared bucket rejected all 3,999 quiet tenants. A request without a token gets 429 with `Retry-After`.
- **Distributed limits:** with many routers, either split each tenant's rate among routers (simple, slightly unfair for bursty tenants), keep counters in a fast shared store (Day 11), or use local buckets refilled by a periodic sync. Big tenants are pinned to fewer routers so their counters stay local.
- **Fair scheduling inside workers:** even within its quota a tenant can send expensive requests. Per-tenant queues with deficit round robin or weighted fair queueing (LLD Day 105) give each tenant a share of worker time; concurrency limits per tenant (e.g. at most 20 in flight) stop one tenant's slow requests from holding every thread.
- **Cost-based quotas:** count work, not requests: a search that scans 1 GB costs more tokens than a lookup. Many APIs charge "units" per call for this reason.
- **Load shedding by tenant:** when a worker is overloaded, reject from the tenants over their share first (or the lowest tier), never at random.
- **Isolation of storage:** a tenant's heavy queries on a shared database are the same problem; per-tenant connection pools, query timeouts, and moving the heaviest tenants to their own database shard.

## 11. Deep dive: the costs, timed
> **In one line:** everything the router does per request is nanoseconds; the only thing to avoid is one lock shared by every request.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// What the per-request work of a multi-tenant router costs: computing a shuffle shard, finding a tenant's cell, and
// a per-tenant token bucket, from one thread and from 8. Best of 5 rounds for each.
public class TenantBench {
    static long sink;
    static long mix(long z) { z += 0x9E3779B97F4A7C15L; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static long shardRandom(int t) {                           // the simulation's way: Random + partial Fisher-Yates
        Random r = new Random(mix(t)); int[] p = new int[64]; for (int j = 0; j < 64; j++) p[j] = j; long m = 0;
        for (int j = 0; j < 4; j++) { int x = j + r.nextInt(64 - j); int s = p[j]; p[j] = p[x]; p[x] = s; m |= 1L << p[j]; }
        return m;
    }
    static long shardHash(int t) {                             // hash rounds, skipping a worker already taken
        long m = 0, h = t;
        while (Long.bitCount(m) < 4) { h = mix(h); m |= 1L << (h & 63); }
        return m;
    }
    static final class Bucket {                                // lazy refill: tokens grow with time since the last call
        double tokens = 20; long last;
        synchronized boolean tryTake(long now) { tokens = Math.min(20, tokens + (now - last) * 4e-6); last = now; if (tokens >= 1) { tokens--; return true; } return false; }
        boolean tryTakeUnsync(long now) { tokens = Math.min(20, tokens + (now - last) * 4e-6); last = now; if (tokens >= 1) { tokens--; return true; } return false; }
    }
    static double best(Runnable r) { double b = Double.MAX_VALUE; for (int i = 0; i < 5; i++) { long s = System.nanoTime(); r.run(); b = Math.min(b, System.nanoTime() - s); } return b; }

    public static void main(String[] args) throws Exception {
        int n = 1_000_000;
        boolean same = true; for (int t = 0; t < 1000; t++) if (Long.bitCount(shardHash(t)) != 4 || Long.bitCount(shardRandom(t)) != 4) same = false;
        double a = best(() -> { long x = 0; for (int t = 0; t < n; t++) x += shardRandom(t); sink += x; }) / n;
        double b = best(() -> { long x = 0; for (int t = 0; t < n; t++) x += shardHash(t); sink += x; }) / n;
        System.out.printf("shuffle shard of 4 from 64 (both always 4 distinct: %b): Random + Fisher-Yates %.1f ns; hash rounds %.1f ns per tenant%n", same, a, b);

        int tenants = 200_000; int[] table = new int[tenants]; Map<String, Integer> map = new HashMap<>(); String[] ids = new String[tenants];
        for (int t = 0; t < tenants; t++) { table[t] = (int) Long.remainderUnsigned(mix(t), 11); ids[t] = "tenant-" + t; map.put(ids[t], table[t]); }
        int[] order = new int[n]; Random r = new Random(1); for (int i = 0; i < n; i++) order[i] = r.nextInt(tenants);
        double c = best(() -> { long x = 0; for (int i = 0; i < n; i++) x += table[order[i]]; sink += x; }) / n;
        double d = best(() -> { long x = 0; for (int i = 0; i < n; i++) x += map.get(ids[order[i]]); sink += x; }) / n;
        System.out.printf("cell lookup for %,d tenants, random order: int[] by number %.2f ns; HashMap<String, Integer> by name %.1f ns%n", tenants, c, d);

        Bucket[] bk = new Bucket[1000]; for (int i = 0; i < bk.length; i++) bk[i] = new Bucket();
        double e = best(() -> { long x = 0; for (int i = 0; i < n; i++) if (bk[order[i] % 1000].tryTakeUnsync(i * 100L)) x++; sink += x; }) / n;
        System.out.printf("token bucket, one thread: %.1f ns per request%n", e);

        int threads = 8, per = 2_000_000; ExecutorService ex = Executors.newFixedThreadPool(threads);
        ConcurrentHashMap<Integer, Bucket> chm = new ConcurrentHashMap<>(); for (int i = 0; i < 1000; i++) chm.put(i, new Bucket());
        Object lock = new Object(); Bucket[] plain = new Bucket[1000]; for (int i = 0; i < 1000; i++) plain[i] = new Bucket();
        double[] res = new double[2];
        for (int mode = 0; mode < 2; mode++) {
            final int md = mode; double bestNs = Double.MAX_VALUE;
            for (int round = 0; round < 5; round++) {
                CountDownLatch go = new CountDownLatch(1); List<Future<Long>> fs = new ArrayList<>();
                for (int th = 0; th < threads; th++) { final int seed = th; fs.add(ex.submit(() -> { go.await(); long ok = 0; long h = seed;
                    for (int i = 0; i < per; i++) { h = mix(h); int key = (int) ((h >>> 1) % 1000); long now = System.nanoTime();
                        if (md == 0) { if (chm.get(key).tryTake(now)) ok++; } else synchronized (lock) { if (plain[key].tryTakeUnsync(now)) ok++; } }
                    return ok; })); }
                long s = System.nanoTime(); go.countDown(); long ok = 0; for (Future<Long> f : fs) ok += f.get(); bestNs = Math.min(bestNs, System.nanoTime() - s); sink += ok;
            }
            res[mode] = threads * (double) per / bestNs * 1000;
        }
        ex.shutdown();
        System.out.printf("token buckets for 1,000 tenants from %d threads: a lock per bucket %.1f M requests/s; one lock for all %.1f M/s%n", threads, res[0], res[1]);
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
shuffle shard of 4 from 64 (both always 4 distinct: true): Random + Fisher-Yates 70.7 ns; hash rounds 8.7 ns per tenant
cell lookup for 200,000 tenants, random order: int[] by number 0.45 ns; HashMap<String, Integer> by name 19.4 ns
token bucket, one thread: 6.8 ns per request
token buckets for 1,000 tenants from 8 threads: a lock per bucket 42.5 M requests/s; one lock for all 3.4 M/s
(sink true)
```

- **Computing a shuffle shard:** 62.4–77.1 ns with `java.util.Random` and a partial Fisher-Yates shuffle (the simulation's way), 8.1–10.4 ns with hash rounds that skip a worker already taken. Either is cheap enough to compute per request; most systems compute it once per tenant and cache it with the placement.
- **Finding the cell:** an `int[]` indexed by a numeric tenant id costs 0.44–0.51 ns (including reading the next id from an array); a `HashMap<String, Integer>` keyed by the tenant's name 18.6–21.1 ns (hashing the string and following references). Both are tiny next to a network hop; the point is that the table is in memory, not behind another service.
- **A token bucket:** 6.3–6.8 ns per request from one thread with a lazy refill (`tokens += elapsed × rate`, capped at the burst).
- **From 8 threads on 1,000 tenants' buckets:** a lock per bucket 38.5–42.5 M requests/s, one lock for all buckets 3.3–4.6 M/s. A global lock is the noisy-neighbour problem inside the router: every tenant waits for every other.

## 12. Deep dive: cells: the router, deploys, moves and growth
> **In one line:** keep the shared parts (router, control plane) thin and boring, make every change go cell by cell, and move tenants with freeze, copy, flip and fence.

**The router is the one thing every tenant shares,** so it does almost nothing: authenticate (or read a verified token), look up the cell in memory, check the quota, forward. No business logic, no database on the request path, deployed separately and more carefully than anything else, and itself spread over several independent groups. If the control plane is down, routers keep serving with their last table (static stability): nobody can be moved, but everyone is served.

**Deploys in waves:** a change (code or config) goes to one cell (ideally a small or internal one), bakes while alarms watch error rates and latency per cell, then to 1, 2, 4 cells and the rest. In the simulation the alarm always fired during the first wave's bake, so only the smallest cell's 465 to 470 tenants were hurt; a deploy to all cells at once hurt all 4,000. Config changes (feature flags, limits) get the same treatment: many large outages were config pushes.

**Moving a tenant (the protocol the simulation checks):**
1. **Freeze:** the old cell stops accepting the tenant's writes (503 + `Retry-After`); reads may continue.
2. **Copy:** a snapshot of the tenant's data as of the freeze goes to the new cell. For big tenants: copy a snapshot *before* freezing, tail the change log to catch up, and freeze only for the last seconds of catch-up.
3. **Flip:** the control plane updates the placement record with a higher epoch (`cell 3, epoch 12` → `cell 8, epoch 13`) and pushes it; the new cell accepts writes stamped with epoch 13.
4. **Fence:** the old cell keeps a "moved to cell 8 at epoch 13" marker and rejects everything for the tenant, even from routers whose table is minutes old; they get "moved", refresh, and retry.
5. **Clean up** the old copy after a grace period.

Each step guards against one planted bug: without the freeze, writes after the snapshot are lost (4,604 lost over 4 worlds in Python's count); flipping before the copy has landed lets the new cell accept writes that the copy then overwrites (4,755); and an old cell that forgets the move accepts stale routers' writes into data nobody reads (2,431).

**Adding cells:** new cells start empty; the control plane places new tenants there and migrates some existing ones deliberately. Never place tenants with `hash(tenant) % cells`: adding a cell would move 8/9 of them at once (3,583 to 3,590 of 4,000 in the simulation). Consistent hashing (Days 4 and 24) would move only about 1/9, but an explicit table still wins, because it lets you place big tenants by hand and move tenants for reasons other than growth.

**Tenant tiers:** free tenants share cells densely; enterprise tenants may get dedicated cells or dedicated databases inside a cell, with their own keys (Day 58), regions (data residency) and maintenance windows. The design is the same: the routing record just points somewhere more private.

## 13. Failures
> **In one line:** design so that any one tenant, any one cell and any one deploy can fail without a platform-wide outage; the router and control plane get extra care because they are shared.

| Failure | What happens | Defence |
|---|---|---|
| Poison request (crashes workers) | Crashes every worker it reaches as users retry | Shuffle shards, retries only inside the shard, crash detection that quarantines the tenant or request pattern |
| Noisy tenant (traffic spike) | Fills queues others wait in | Per-tenant token bucket, per-tenant concurrency limits, fair queueing |
| Bad deploy or config | Breaks every tenant it reaches | Wave deploys per cell with bake time and automatic halt |
| A cell's database fails | That cell's tenants down | Replication inside the cell; the blast radius is one cell; restore or evacuate tenants |
| Router bug | Everyone affected | Keep it thin, deploy it in waves too, several independent router groups |
| Control plane down | No moves, no new tenants | Routers keep their last table (static stability); requests still served |
| Stale routing table | Requests go to the old cell | Epoch fencing: the old cell answers "moved"; the router refreshes |
| Lost write during a move | Data loss | Freeze, copy, flip after the copy, fence the old cell |
| One tenant outgrows a cell | The cell overloads | Move it to a bigger or dedicated cell; split it at the application level |
| Correlated failure across cells (shared dependency, region) | Many cells down | Keep cells independent (own databases, caches), spread cells over zones and regions |

## 14. Java built-ins used today, explained
| Built-in | What it does here | Note |
|---|---|---|
| `long` as a 64-bit set | A tenant's workers as bits of a `long` (64 workers) | `a & b` is the shared workers, `Long.bitCount` counts them |
| `Long.bitCount`, `Long.numberOfTrailingZeros` | Count and find set bits | Single CPU instructions on most machines |
| `mask & (mask - 1)` | Clears the lowest set bit | Used to pick the k-th worker of a shard |
| `java.util.Random(seed)` | A deterministic stream per (world, tenant) | The same seed gives the same shard on every router |
| `Long.remainderUnsigned` | A non-negative `hash % n` | `Math.floorMod` also works; plain `%` can be negative |
| `record` | `World(...)` settings | Immutable, with `equals` and `toString` |
| `ArrayDeque` | A client's pending writes, retried in order | `peek` then `poll` when acknowledged |
| `ConcurrentHashMap` + `synchronized` per bucket | One lock per tenant's bucket | Threads for different tenants don't wait for each other |
| `ExecutorService`, `CountDownLatch` | Start 8 threads together in the benchmark | Times the contended case fairly |

## 15. Common mistakes
1. **One shared pool for everything** "because utilisation is better", with no per-tenant limits.
2. **One global rate limit** instead of one per tenant.
3. **Retrying anywhere** after a failure: the poison spreads beyond its shard.
4. **Non-deterministic shard or cell assignment** (shared random state, sign-up order): routers disagree, restarts reshuffle everyone.
5. **`hash % cells` placement:** adding a cell moves almost every tenant.
6. **Deploying to all cells at once,** or treating config changes as safe.
7. **A smart router:** business logic, database calls or per-request lookups in the one shared layer.
8. **Moving a tenant without freezing**, or flipping before the copy has landed.
9. **No fencing:** the old cell keeps accepting writes from routers with an old table.
10. **Cells that share a database or cache**, so one cell's failure is everyone's.
11. **Ignoring the biggest tenants:** they need their own placement, limits and move plans.

## 16. Every-corner checklist
- [ ] Tenant id from authentication; every query scoped by tenant.
- [ ] Per-tenant token bucket (rate, burst) and concurrency limit; 429 with `Retry-After`.
- [ ] Shuffle shard deterministic from (cell, tenant), k distinct workers; retries only inside it.
- [ ] Cells independent: own databases, caches, queues; spread over zones.
- [ ] Router thin, in-memory table, static stability without the control plane.
- [ ] Wave deploys (code and config) with bake time and automatic halt.
- [ ] Migration: freeze (or catch-up), copy, flip with a higher epoch, fence the old cell, clean up later.
- [ ] Explicit placement table; new cells filled deliberately.
- [ ] Big tenants: fit in a cell, or dedicated cells.
- [ ] Per-cell and per-tenant dashboards, so you can see which tenant and which cell is hurting.

## 17. Interview questions with answers
1. **What is a noisy neighbour and how do you stop it?** A tenant whose load hurts others on shared resources. Per-tenant token buckets at the edge, per-tenant concurrency limits and fair queueing inside, and load shedding by tenant.
2. **What is a cell-based architecture?** Several complete, independent copies of the stack, each serving a subset of tenants, behind a thin router; a failure or bad deploy is limited to one cell.
3. **What is shuffle sharding?** Each tenant gets a random subset of k of n workers; two tenants rarely share all k, so one tenant's poison or overload makes almost no one else fully unavailable. With k = 4 of 64 there are 635,376 subsets.
4. **What does shuffle sharding cost?** More tenants are slightly degraded (they share one or two workers with the culprit), retries must stay within the shard, and capacity per tenant is k workers' worth.
5. **How big should a cell be?** Small enough that losing one is acceptable and it can be tested at full size; big enough that the largest tenant fits and per-cell overhead is small. Then scale by adding cells.
6. **How do you route to a cell?** A placement table (tenant → cell, epoch) held in memory by every router and pushed from the control plane; not `hash % cells`.
7. **How do you deploy safely?** In waves of cells with bake time and automatic halts; config too.
8. **How do you move a tenant without losing writes?** Freeze (or copy and catch up, then a short freeze), copy, flip the placement with a higher epoch, fence the old cell so stale routers' writes are rejected, then clean up.
9. **What if the control plane is down?** Routers serve from their last table; only moves and sign-ups stop.

## 18. Scenario-based questions
1. **"One customer's report query brings down workers one after another."** A poison request retried across the fleet. Retry only within the tenant's shuffle shard, quarantine the request pattern after N crashes, and fix the bug; check that the client's retries have backoff.
2. **"A big customer's import job made the API slow for everyone."** No per-tenant quota or concurrency limit. Add both, and a separate, rate-limited bulk queue for imports.
3. **"Last week's config push broke all customers for 20 minutes."** Config went everywhere at once. Route config through the same wave pipeline as code, with bake time and automatic halts.
4. **"During a tenant move, some messages sent in that minute vanished."** The old cell accepted writes after the snapshot or after the flip. Freeze before the snapshot (or catch up from the log) and fence with the epoch.
5. **"We added a cell and caches across the platform went cold."** Placement by `hash % cells` moved almost every tenant. Use a placement table; move tenants deliberately and gradually.
6. **"The router fleet had a memory leak and the whole platform went down."** The shared layer did too much or was deployed everywhere at once. Keep it thin, split it into independent groups, and deploy it in waves too.

## 19. Practice tasks and quick revision
**Practice:** [day-105-practice-problems.md](day-105-practice-problems.md) has 6 change requests with model answers and 6 Java problems: deterministic shuffle shards, the blast radius of a poison tenant, per-tenant token buckets, wave deploys, a tenant-move log checker, and filling cells by capacity. Each Java problem is checked against an independent Python model.

**Tasks:**
1. Add **least-loaded choice** inside the shuffle shard (pick the less busy of two of the tenant's workers) to the noisy phase and measure the quiet tenants' drops with no quota.
2. Make the migration **copy-then-catch-up**: snapshot without freezing, replay the writes made during the copy, and freeze only for the final catch-up; measure the longest wait.
3. Add **tiers**: enterprise tenants get shards of 8 and a higher quota; recompute the overlap table.
4. Model a **correlated failure**: one zone holding a third of each cell's workers goes down; compare cells spread over zones with cells in one zone.
5. Write the **cell placement** job: place new tenants in the least-loaded cell by expected traffic, and propose moves when a cell passes 70%.

**Quick revision:**
- Blast radius: pool 100%, static shard 1/shards, cell 1/cells, shuffle shard ≈ (tenants − 1) / C(n, k) tenants.
- Shuffle shard: deterministic per (cell, tenant), k distinct, retries inside.
- Quotas per tenant (token bucket + concurrency), never one shared bucket.
- Router thin, table in memory, epochs; control plane off the request path.
- Deploy code and config in waves with bake time.
- Move: freeze, copy, flip (epoch + 1), fence, clean up.
