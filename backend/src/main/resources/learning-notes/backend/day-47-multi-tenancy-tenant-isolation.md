# Backend Day 47: Multi-tenancy and tenant isolation (silo, bridge and pool, and what each costs; the "current tenant" in a ThreadLocal leaking to the next task on a pooled thread, and InheritableThreadLocal giving 192 of 300 tasks the wrong tenant; a forgotten tenant filter in 2 of 5 queries returning 157,579 foreign rows, against a scoped reader and a check on the way out; a cache key without the tenant serving 78.9% wrong prices at a 99% hit rate; per-tenant rate limits on a simulated clock, and why "equal split" wastes 63% of the server; noisy neighbours on 4 shared workers with FIFO, a per-tenant cap and fair round-robin (timed); and placing 2,000 tenants on shards by hash, consistent hashing or a directory, with one whale)

**Goal:**
- Build one service for many customer companies ("tenants") so that no tenant ever sees another's data, and no tenant can slow the others down.
- Know the three building blocks and where each goes wrong: who the current tenant is (context), what data a query may touch (filtering), and how much of the shared machine each tenant may use (quotas, scheduling, placement).
- Ready for: "How do you design a multi-tenant SaaS backend?", "Shared database or one per customer?", "How do you make sure a developer can't forget the tenant filter?", "One customer's batch job slows everybody down; what do you do?", "How do you rate-limit per customer?", "How do you shard by tenant when one tenant is huge?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK. There is no database here: the "table" is a Java list and the shards are arrays. So PostgreSQL row-level security, Hibernate's multi-tenancy, Spring's `TaskDecorator`, Citus or any cloud service are described "as I know them", and their snippets are marked "not run".
- Four programs print the same output every run: `TenantContext`, `TenantFilter`, `TenantQuota` (a simulated clock with seeded random arrivals) and `TenantPlacement`. Each gave the same md5 on 3 runs.
- `NoisyNeighbour` uses real threads and real sleeps; its ranges come from 7 runs (6 before the build plus the one pasted). The order of the three designs was the same in all 7 runs.
- **Three things a run showed me:**
  - **Evenly spaced arrivals gave a false 0%.** My first `TenantQuota` sent each tenant's requests at exact intervals. Under one global limit the flooding tenant then took every token the instant it refilled, and the small tenants got exactly 0 of 400. With random (Poisson) arrivals, which is closer to real traffic, they got 23–26%, the same share as the flooder (§6). Test rate limiters with random arrivals.
  - **My first rebalancing moved nothing.** When I added a 9th shard, the directory tried to move tenants off the fullest shard first, but that shard held only the whale tenant, which can't move. Trying the next-fullest shards fixed it: 8 tenants moved, 11.1% of the rows (§8).
  - **A per-tenant cap protected the small tenants but doubled the big tenant's time.** Capping bulk at 2 of 4 workers left the other 2 idle whenever only bulk had work: its last job finished at 1,871–1,884 ms instead of 936–953. Fair round-robin protected the small tenants just as well, and bulk finished at 1,043–1,049 ms (§7).
- Builds on backend [Day 16](day-16-security.md) (authentication), [Day 19](day-19-caching-scheduling-async-events.md) (caching and async), [Day 26](day-26-performance-pools-virtual-threads.md) (thread pools), [Day 29](day-29-resilience-patterns.md) (bulkheads, rate limits), [Day 34](day-34-java-memory-model-concurrency.md) (ThreadLocal, locks); system design (sharding, consistent hashing).

---

## 1. Simple explanation
> **In one line:** a multi-tenant service is one building with many companies inside; every door checks your company badge, and no company may take all the lifts.
>
> **Picture:** an office tower. Each company has its own floor or shares an open floor with labelled desks (how data is separated). The receptionist writes your company on your visitor badge when you come in, and takes it back when you leave (the current tenant). Every cupboard asks for the badge (filtering). The lifts serve everyone fairly, so one company moving offices doesn't block the rest (quotas and fair scheduling).

- **Tenant:** a customer company with its own users and data, in your one running service.
- **Separating data:** one database per tenant (silo), one schema per tenant (bridge), or one shared table with a `tenant_id` column (pool). The pool model is the cheapest, and the one where a single forgotten `WHERE tenant_id = ?` leaks data.
- **The current tenant:** found once per request (from the login token or the host name) and kept somewhere every layer can read. That "somewhere" must be cleared when the request ends.
- **Fair sharing:** limits and queues per tenant, so a big tenant's burst slows that tenant, not everyone.
- **Placement:** which database holds which tenant; small tenants share, the biggest may need their own.

## 2. Key definitions
> **In one line:** the words in every multi-tenant design review.
>
> **Picture:** the tower's floor plan, with labels.

| Term | Meaning |
|---|---|
| Tenant | a customer organisation; all its users and data belong together |
| Silo | each tenant has its own database (or its own whole stack) |
| Bridge | one database, a schema per tenant |
| Pool | all tenants share tables; each row carries `tenant_id` |
| Tenant context | where the current request's tenant id is kept (a `ThreadLocal`, a parameter, a scoped value) |
| Tenant filter | the condition `tenant_id = current tenant` that every query must include |
| Row-level security (RLS) | the database itself adds the tenant condition, from a session setting (PostgreSQL has it, as I know) |
| Noisy neighbour | a tenant whose load hurts other tenants on shared resources |
| Work-conserving | a scheduler that never leaves a worker idle while any job is waiting |
| Quota / rate limit | how much a tenant may use per second (requests, rows, CPU) |
| Token bucket | a limiter: tokens refill at a rate up to a burst size; each request takes one |
| Whale | a tenant much larger than the others |
| Directory (placement map) | a table saying which shard holds which tenant |
| Cross-tenant leak | any response, log, cache entry or job that shows one tenant's data to another |

## 3. Silo, bridge and pool
> **In one line:** the more you share, the cheaper each tenant is, and the more your code must do to keep them apart.
>
> **Picture:** separate houses, flats in one building, or labelled desks in one open office.

| | Silo (database per tenant) | Bridge (schema per tenant) | Pool (shared tables, `tenant_id`) |
|---|---|---|---|
| Isolation | strongest: a wrong query can't see others | strong, if the connection's schema is set right | only as good as every query's filter |
| Cost per tenant | highest: a database each, mostly idle | medium | lowest |
| Tenants you can run | hundreds, as I know typical setups | thousands | millions |
| Schema migrations | run N times; some tenants lag | run N times | run once |
| Noisy neighbour | contained to its own database | shares the server | shares everything |
| Per-tenant backup, restore, deletion | easy: drop the database | easy: drop the schema | a `DELETE ... WHERE tenant_id` across every table |
| Cross-tenant reports | hard: query N databases | medium | easy |
| Typical use | big enterprise customers, regulated data | mid-size | self-service, free tiers |

- **Most real products mix them,** as I know them: the pool for small tenants, a silo for the few big or regulated ones, behind the same code. The code must then never assume which model a tenant is on: it asks the placement directory (§8).
- **Everything below is about the pool**, because that's where the code carries the risk.

## 4. The current tenant: a ThreadLocal that outlives its request
> **In one line:** a `ThreadLocal` belongs to the thread, not the request; pooled threads run many requests, so whatever you set and don't clear in `finally` is seen by the next task.
>
> **Picture:** a visitor badge left clipped to the shared lab coat on the hook; the next person who puts on the coat becomes that company.

```java
import java.util.*;
import java.util.concurrent.*;

// Where the "current tenant" lives while a request runs, and how it leaks on pooled threads.
public class TenantContext {
    static final ThreadLocal<String> TENANT = new ThreadLocal<>();
    static final InheritableThreadLocal<String> INHERITED = new InheritableThreadLocal<>();
    static final String[] TENANTS = {"acme", "globex", "initech"};

    // One request: set the tenant, do work (which may throw), clear (or not).
    static String request(String tenant, boolean fails, String style) {
        if (style.equals("finally")) {
            TENANT.set(tenant);
            try { if (fails) throw new IllegalStateException("bad input"); return "ok"; }
            finally { TENANT.remove(); }
        }
        TENANT.set(tenant);
        if (fails) throw new IllegalStateException("bad input");   // the clear below never runs
        if (style.equals("clear at end")) TENANT.remove();
        return "ok";
    }

    // A system job (nightly clean-up) must run with NO tenant; if it sees one, it acts for that tenant.
    static String systemJob() { return TENANT.get(); }

    static void leakDemo(String style) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();   // one pooled thread, reused by every task
        Random r = new Random(4747);
        int requests = 0, failed = 0, jobs = 0, jobsWithTenant = 0; Map<String, Integer> seen = new TreeMap<>();
        for (int i = 0; i < 1000; i++) {
            if (r.nextInt(5) == 0) {                                  // 20% are system jobs
                jobs++;
                String t = pool.submit(TenantContext::systemJob).get();
                if (t != null) { jobsWithTenant++; seen.merge(t, 1, Integer::sum); }
            } else {
                requests++;
                String tenant = TENANTS[r.nextInt(3)]; boolean fails = r.nextInt(10) == 0;   // 10% throw
                try { pool.submit(() -> request(tenant, fails, style)).get(); }
                catch (ExecutionException e) { failed++; }
            }
        }
        pool.shutdown();
        System.out.printf("%-13s requests %d (%d threw), system jobs %d, jobs that saw a tenant %d %s%n",
                style, requests, failed, jobs, jobsWithTenant, seen);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. ThreadLocal on a reused pool thread: 1,000 tasks, 20% system jobs, 10% of requests throw ==");
        for (String s : List.of("never clear", "clear at end", "finally")) leakDemo(s);

        System.out.println();
        System.out.println("== 2. InheritableThreadLocal: the pool's thread is created during acme's request ==");
        ExecutorService pool = null; Random r = new Random(47);
        int wrongInherited = 0, wrongWrapped = 0, tasks = 0;
        for (int i = 0; i < 300; i++) {
            String tenant = i == 0 ? "acme" : TENANTS[r.nextInt(3)];
            INHERITED.set(tenant);                                    // the request thread sets its tenant
            if (pool == null) pool = Executors.newSingleThreadExecutor();   // created lazily: its thread is made on first submit
            String inherited = pool.submit(() -> INHERITED.get()).get();
            String captured = tenant;                                 // the fix: capture at submit, set in the task
            String wrapped = pool.submit(() -> { TENANT.set(captured); try { return TENANT.get(); } finally { TENANT.remove(); } }).get();
            tasks++;
            if (!inherited.equals(tenant)) wrongInherited++;
            if (!wrapped.equals(tenant)) wrongWrapped++;
            INHERITED.remove();
        }
        pool.shutdown();
        System.out.printf("tasks %d: inherited value wrong %d times (the thread kept acme); captured-and-set wrong %d times%n", tasks, wrongInherited, wrongWrapped);

        System.out.println();
        System.out.println("== 3. The same with new threads per task (InheritableThreadLocal copies at thread creation) ==");
        int wrongNew = 0; r = new Random(47);
        for (int i = 0; i < 300; i++) {
            String tenant = i == 0 ? "acme" : TENANTS[r.nextInt(3)];
            INHERITED.set(tenant);
            String[] got = new String[1];
            Thread t = new Thread(() -> got[0] = INHERITED.get()); t.start(); t.join();
            if (!got[0].equals(tenant)) wrongNew++;
            INHERITED.remove();
        }
        System.out.printf("tasks 300 on fresh threads: wrong %d times%n", wrongNew);
    }
}
```

Real output (JDK 21):

```text
== 1. ThreadLocal on a reused pool thread: 1,000 tasks, 20% system jobs, 10% of requests throw ==
never clear   requests 797 (86 threw), system jobs 203, jobs that saw a tenant 203 {acme=72, globex=56, initech=75}
clear at end  requests 797 (86 threw), system jobs 203, jobs that saw a tenant 18 {acme=6, globex=3, initech=9}
finally       requests 797 (86 threw), system jobs 203, jobs that saw a tenant 0 {}

== 2. InheritableThreadLocal: the pool's thread is created during acme's request ==
tasks 300: inherited value wrong 192 times (the thread kept acme); captured-and-set wrong 0 times

== 3. The same with new threads per task (InheritableThreadLocal copies at thread creation) ==
tasks 300 on fresh threads: wrong 0 times
```

- **Never clearing:** every one of the 203 system jobs ran as some leftover tenant. A nightly clean-up job that thinks it's "acme" would clean only acme, or write rows under acme's id.
- **Clearing at the end, but not in `finally`:** 86 requests threw before the clear, and 18 system jobs saw a leftover tenant: the ones that ran after a failed request and before the next successful one, which cleared it. This is the dangerous version: rare, and only after errors, so it passes every happy-path test.
- **`try/finally`:** 0. Set the tenant, then `try { ... } finally { remove(); }`, always as a pair. A servlet filter or an interceptor that wraps the whole request is the usual place.
- **`InheritableThreadLocal` and pools:** the value is copied once, when a thread is created. The pool's only thread was created during acme's request, so it kept "acme" forever: 192 of 300 tasks (all the non-acme ones) ran as acme. With a fresh thread per task it was right every time (0 of 300), which is why it looks fine in a quick test.
- **The fix for async work:** read the tenant when the task is submitted, and set it inside the task (with `finally`). Spring's `TaskDecorator` is the hook for this, as I know it. Java 21's `ScopedValue` (a preview feature in 21, not run here) binds a value for exactly one block of code, so it can't leak by design.
- **Simplest of all:** pass the tenant id as a parameter. It's verbose, but it can't leak and it shows up in every method signature.

## 5. Every query must filter by tenant
> **In one line:** with hand-written filters, isolation depends on every developer remembering every time; put the filter in one place, and check the rows on the way out.
>
> **Picture:** a shared filing cabinet. Either every clerk remembers to check the company label, or the cabinet only opens the drawer for your company.

```java
import java.util.*;
import java.util.function.*;

// One shared table for all tenants ("pool" model). Every query must filter by tenant; what happens when one forgets.
public class TenantFilter {
    record Order(int id, String tenant, String status, int amount) {}
    static final String[] TENANTS = {"t1", "t2", "t3", "t4", "t5"};
    static final String[] STATUS = {"NEW", "PAID", "SHIPPED"};
    static final List<Order> TABLE = new ArrayList<>();

    // Style A: every method adds the tenant by hand. Two of five forgot.
    static class HandWritten {
        List<Order> byStatus(String tenant, String s) { return TABLE.stream().filter(o -> o.tenant().equals(tenant) && o.status().equals(s)).toList(); }
        List<Order> byId(String tenant, int id) { return TABLE.stream().filter(o -> o.id() == id).toList(); }            // forgot the tenant
        List<Order> bigOnes(String tenant, int min) { return TABLE.stream().filter(o -> o.tenant().equals(tenant) && o.amount() >= min).toList(); }
        List<Order> recent(String tenant, int n) { return TABLE.stream().filter(o -> o.tenant().equals(tenant)).sorted(Comparator.comparingInt(Order::id).reversed()).limit(n).toList(); }
        List<Order> byStatusAndMin(String tenant, String s, int min) { return TABLE.stream().filter(o -> o.status().equals(s) && o.amount() >= min).toList(); }   // forgot too
    }

    // Style B: one place reads the table, and it always adds the tenant (like a Hibernate filter or row-level security).
    static class Scoped {
        final String tenant; Scoped(String t) { tenant = t; }
        List<Order> where(Predicate<Order> p) { return TABLE.stream().filter(o -> o.tenant().equals(tenant)).filter(p).toList(); }
        List<Order> byStatus(String s) { return where(o -> o.status().equals(s)); }
        List<Order> byId(int id) { return where(o -> o.id() == id); }                       // the same mistake can't be written
        List<Order> bigOnes(int min) { return where(o -> o.amount() >= min); }
        List<Order> recent(int n) { return where(o -> true).stream().sorted(Comparator.comparingInt(Order::id).reversed()).limit(n).toList(); }
        List<Order> byStatusAndMin(String s, int min) { return where(o -> o.status().equals(s) && o.amount() >= min); }
    }

    // Style C: keep the hand-written queries, but check every row on the way out.
    static List<Order> checked(String tenant, List<Order> rows) {
        for (Order o : rows) if (!o.tenant().equals(tenant)) throw new SecurityException("row " + o.id() + " belongs to " + o.tenant() + ", caller is " + tenant);
        return rows;
    }

    public static void main(String[] args) {
        Random r = new Random(4747);
        for (int i = 1; i <= 3000; i++) TABLE.add(new Order(i, TENANTS[r.nextInt(5)], STATUS[r.nextInt(3)], 10 * (1 + r.nextInt(100))));
        System.out.println("== 1. 2,000 random queries from random tenants against one table of 3,000 orders ==");
        HandWritten a = new HandWritten();
        int[] callsA = new int[5], leakyA = new int[5], rowsA = new int[5]; int leakyB = 0, caughtC = 0; String firstC = null; int firstCAt = -1;
        String[] names = {"byStatus", "byId", "bigOnes", "recent", "byStatusAndMin"};
        for (int q = 1; q <= 2000; q++) {
            String t = TENANTS[r.nextInt(5)]; int m = r.nextInt(5); String s = STATUS[r.nextInt(3)]; int id = 1 + r.nextInt(3000), min = 10 * (1 + r.nextInt(100));
            List<Order> ra = switch (m) { case 0 -> a.byStatus(t, s); case 1 -> a.byId(t, id); case 2 -> a.bigOnes(t, min); case 3 -> a.recent(t, 10); default -> a.byStatusAndMin(t, s, min); };
            Scoped b = new Scoped(t);
            List<Order> rb = switch (m) { case 0 -> b.byStatus(s); case 1 -> b.byId(id); case 2 -> b.bigOnes(min); case 3 -> b.recent(10); default -> b.byStatusAndMin(s, min); };
            callsA[m]++;
            long foreign = ra.stream().filter(o -> !o.tenant().equals(t)).count();
            if (foreign > 0) { leakyA[m]++; rowsA[m] += foreign; }
            if (rb.stream().anyMatch(o -> !o.tenant().equals(t))) leakyB++;
            try { checked(t, ra); } catch (SecurityException e) { caughtC++; if (firstC == null) { firstC = e.getMessage(); firstCAt = q; } }
        }
        System.out.println("hand-written queries:");
        for (int m = 0; m < 5; m++) System.out.printf("  %-15s calls %3d, calls returning another tenant's rows %3d, foreign rows %5d%n", names[m], callsA[m], leakyA[m], rowsA[m]);
        System.out.printf("scoped reader: calls returning another tenant's rows %d%n", leakyB);
        System.out.printf("checked on the way out: refused %d calls; the first at call %d: %s%n", caughtC, firstCAt, firstC);

        System.out.println();
        System.out.println("== 2. A price cache keyed by product only, while each tenant has its own price list ==");
        Map<String, Integer> prices = new HashMap<>();
        for (String t : TENANTS) for (int p = 1; p <= 200; p++) prices.put(t + "/" + p, 100 + r.nextInt(900));
        Map<String, Integer> byProduct = new HashMap<>(), byTenantProduct = new HashMap<>();
        int wrong1 = 0, hits1 = 0, wrong2 = 0, hits2 = 0, n = 20000;
        for (int q = 0; q < n; q++) {
            String t = TENANTS[r.nextInt(5)]; int p = 1 + r.nextInt(200); int truth = prices.get(t + "/" + p);
            Integer c1 = byProduct.get("" + p); if (c1 == null) byProduct.put("" + p, c1 = truth); else hits1++;
            if (c1 != truth) wrong1++;
            Integer c2 = byTenantProduct.get(t + "/" + p); if (c2 == null) byTenantProduct.put(t + "/" + p, c2 = truth); else hits2++;
            if (c2 != truth) wrong2++;
        }
        System.out.printf("key = product:          hit rate %.1f%%, wrong prices %d of %d (%.1f%%), entries %d%n", 100.0 * hits1 / n, wrong1, n, 100.0 * wrong1 / n, byProduct.size());
        System.out.printf("key = tenant + product: hit rate %.1f%%, wrong prices %d of %d, entries %d%n", 100.0 * hits2 / n, wrong2, n, byTenantProduct.size());
    }
}
```

Real output (JDK 21):

```text
== 1. 2,000 random queries from random tenants against one table of 3,000 orders ==
hand-written queries:
  byStatus        calls 420, calls returning another tenant's rows   0, foreign rows     0
  byId            calls 397, calls returning another tenant's rows 333, foreign rows   333
  bigOnes         calls 413, calls returning another tenant's rows   0, foreign rows     0
  recent          calls 375, calls returning another tenant's rows   0, foreign rows     0
  byStatusAndMin  calls 395, calls returning another tenant's rows 395, foreign rows 157579
scoped reader: calls returning another tenant's rows 0
checked on the way out: refused 728 calls; the first at call 4: row 4 belongs to t5, caller is t3

== 2. A price cache keyed by product only, while each tenant has its own price list ==
key = product:          hit rate 99.0%, wrong prices 15785 of 20000 (78.9%), entries 200
key = tenant + product: hit rate 95.0%, wrong prices 0 of 20000, entries 1000
```

- **Hand-written:** 3 of 5 queries were right, and they stayed right on all their calls. `byId` forgot the tenant and returned someone else's order in 333 of 397 calls (about 4 in 5, because there are 5 tenants). `byStatusAndMin` leaked on every call: 157,579 foreign rows. Ordinary tests that use one tenant never see either bug.
- **Scoped reader:** the only way to read the table adds the tenant first, so `byId` written the same lazy way is still safe: 0 leaks. ORMs offer this: Hibernate filters or its tenant id support, as I know them (not run here). Row-level security does it inside the database:

```sql
-- PostgreSQL row-level security (a sketch as I know it, not run here)
ALTER TABLE orders ENABLE ROW LEVEL SECURITY;
ALTER TABLE orders FORCE ROW LEVEL SECURITY;          -- also applies to the table's owner
CREATE POLICY tenant_only ON orders
  USING (tenant_id = current_setting('app.tenant_id')::bigint);
-- at the start of each transaction, from the request's tenant:
-- SET LOCAL app.tenant_id = '42';
```

- **Checked on the way out:** the leaky queries stayed, but a check on every returned row refused all 728 leaking calls (333 + 395). It found the first one at call 4 of 2,000. A guard like this works as a safety net and as a test oracle; it doesn't help with `UPDATE` or `DELETE`, or with counts that never return rows.
- **Ids from the URL:** `GET /orders/4` must check that order 4 belongs to the caller's tenant, not just that it exists. This is the `byId` bug, and in API security it's called an IDOR (insecure direct object reference).
- **The cache:** keyed by product only, the cache had a better hit rate (99.0% vs 95.0%) and served the wrong tenant's price 78.9% of the time. Every cache key, file path, queue name and log line that holds tenant data needs the tenant id in it.

## 6. Rate limits per tenant
> **In one line:** one global limit lets a flood take everyone's share; an equal split wastes what quiet tenants don't use; per-tenant plans plus a global limit work, and a small reserve protects tenants within their fair share.
>
> **Picture:** a tap that fills 1,000 glasses a second for four people: one person with a hose shouldn't leave the others thirsty, but the water shouldn't run down the drain when the others aren't drinking.

```java
import java.util.*;

// Rate limits for many tenants on one server that can take 1,000 requests a second. Simulated clock, so the output is exact.
public class TenantQuota {
    static class Bucket {
        final double perMicro, burst; double tokens; long last = 0;
        Bucket(double perSecond, double burst) { perMicro = perSecond / 1e6; this.burst = burst; tokens = burst; }
        void refill(long now) { tokens = Math.min(burst, tokens + (now - last) * perMicro); last = now; }
        boolean has(long now) { refill(now); return tokens >= 1; }
        void take() { tokens -= 1; }
    }
    record Tenant(String name, int perSecond, long offset) {}

    static void run(String title, List<Tenant> tenants, String policy) {
        long end = 10_000_000;   // 10 simulated seconds, in microseconds
        Bucket global = new Bucket(1000, 50);
        Map<String, Bucket> own = new HashMap<>(), fair = new HashMap<>();
        for (Tenant t : tenants) {
            double rate = switch (policy) {
                case "global only" -> 0;
                case "equal split" -> 1000.0 / tenants.size();
                default -> t.name().equals("bulk") ? 900 : 100;   // "plans + global"
            };
            own.put(t.name(), new Bucket(rate, Math.max(1, rate / 20)));
            fair.put(t.name(), new Bucket(1000.0 / tenants.size(), 1000.0 / tenants.size() / 20));   // each tenant's fair share
        }
        // all arrivals, sorted by time (ties by tenant order)
        List<long[]> ev = new ArrayList<>();
        Random r = new Random(4747);   // random (Poisson) arrivals: gaps drawn from an exponential distribution
        for (int i = 0; i < tenants.size(); i++) { Tenant t = tenants.get(i); double mean = 1e6 / t.perSecond(); for (double at = t.offset() + -Math.log(1 - r.nextDouble()) * mean; at < end; at += -Math.log(1 - r.nextDouble()) * mean) ev.add(new long[]{(long) at, i}); }
        ev.sort(Comparator.<long[]>comparingLong(e -> e[0]).thenComparingLong(e -> e[1]));
        int[] sent = new int[tenants.size()], ok = new int[tenants.size()];
        for (long[] e : ev) {
            int i = (int) e[1]; long now = e[0]; Tenant t = tenants.get(i); sent[i]++;
            boolean admit = switch (policy) {
                case "global only" -> { if (global.has(now)) { global.take(); yield true; } yield false; }
                case "equal split" -> { Bucket b = own.get(t.name()); if (b.has(now)) { b.take(); yield true; } yield false; }
                case "plans + global" -> { Bucket b = own.get(t.name()); if (b.has(now) && global.has(now)) { b.take(); global.take(); yield true; } yield false; }
                default -> {   // "plans + reserve": the last 20 global tokens only go to a tenant still within its fair share
                    Bucket b = own.get(t.name()), f = fair.get(t.name()); boolean inShare = f.has(now);
                    if (b.has(now) && global.has(now) && (global.tokens >= 20 || inShare)) { b.take(); global.take(); if (inShare) f.take(); yield true; }
                    yield false;
                }
            };
            if (admit) ok[i]++;
        }
        StringBuilder sb = new StringBuilder(); int total = 0;
        for (int i = 0; i < tenants.size(); i++) { total += ok[i]; sb.append(String.format(" %s %d/%d (%.0f%%)", tenants.get(i).name(), ok[i], sent[i], 100.0 * ok[i] / sent[i])); }
        System.out.printf("%-16s %-15s server busy %5.1f%% |%s%n", title, policy, total / 10.0 / 10, sb);
    }

    public static void main(String[] args) {
        List<Tenant> flood = List.of(new Tenant("bulk", 4000, 0), new Tenant("s1", 40, 1000), new Tenant("s2", 40, 9000), new Tenant("s3", 40, 17000));
        List<Tenant> quiet = List.of(new Tenant("bulk", 600, 0), new Tenant("s1", 40, 1000), new Tenant("s2", 40, 9000), new Tenant("s3", 40, 17000));
        List<Tenant> spike = List.of(new Tenant("bulk", 4000, 0), new Tenant("s1", 2000, 1000), new Tenant("s2", 40, 9000), new Tenant("s3", 40, 17000));
        System.out.println("10 simulated seconds; the server can take 1,000 requests/s; admitted/sent per tenant");
        for (String p : List.of("global only", "equal split", "plans + global", "plans + reserve")) run("bulk floods", flood, p);
        for (String p : List.of("global only", "equal split", "plans + global", "plans + reserve")) run("bulk at 600/s", quiet, p);
        for (String p : List.of("global only", "equal split", "plans + global", "plans + reserve")) run("bulk + s1 flood", spike, p);
    }
}
```

Real output (JDK 21):

```text
10 simulated seconds; the server can take 1,000 requests/s; admitted/sent per tenant
bulk floods      global only     server busy 100.5% | bulk 9756/39877 (24%) s1 96/418 (23%) s2 98/397 (25%) s3 99/381 (26%)
bulk floods      equal split     server busy  37.1% | bulk 2512/39877 (6%) s1 418/418 (100%) s2 397/397 (100%) s3 381/381 (100%)
bulk floods      plans + global  server busy 100.5% | bulk 9044/39877 (23%) s1 337/418 (81%) s2 339/397 (85%) s3 326/381 (86%)
bulk floods      plans + reserve server busy 100.3% | bulk 8834/39877 (22%) s1 418/418 (100%) s2 397/397 (100%) s3 381/381 (100%)
bulk at 600/s    global only     server busy  71.6% | bulk 5973/5973 (100%) s1 421/421 (100%) s2 401/401 (100%) s3 362/362 (100%)
bulk at 600/s    equal split     server busy  37.0% | bulk 2512/5973 (42%) s1 421/421 (100%) s2 401/401 (100%) s3 362/362 (100%)
bulk at 600/s    plans + global  server busy  71.6% | bulk 5973/5973 (100%) s1 421/421 (100%) s2 401/401 (100%) s3 362/362 (100%)
bulk at 600/s    plans + reserve server busy  71.6% | bulk 5973/5973 (100%) s1 421/421 (100%) s2 401/401 (100%) s3 362/362 (100%)
bulk + s1 flood  global only     server busy 100.5% | bulk 6572/39877 (16%) s1 3358/19870 (17%) s2 62/405 (15%) s3 57/386 (15%)
bulk + s1 flood  equal split     server busy  58.2% | bulk 2512/39877 (6%) s1 2512/19870 (13%) s2 405/405 (100%) s3 386/386 (100%)
bulk + s1 flood  plans + global  server busy 100.5% | bulk 8879/39877 (22%) s1 1004/19870 (5%) s2 86/405 (21%) s3 80/386 (21%)
bulk + s1 flood  plans + reserve server busy 100.3% | bulk 8235/39877 (21%) s1 1004/19870 (5%) s2 405/405 (100%) s3 386/386 (100%)
```

| Policy | Bulk floods | Bulk at 600/s (no flood) | Bulk and s1 flood |
|---|---|---|---|
| Global only (1,000/s) | small tenants get 23–26%, like the flooder | everyone 100% | everyone 15–17% |
| Equal split (250/s each) | small 100%, but the server is 37.1% busy | bulk refused 58% while the server is 37.0% busy | s2, s3 100%, server 58.2% busy |
| Plans (bulk 900, small 100) + global | small 81–86%: the plans add up to 1,200 > 1,000 | everyone 100% | s2, s3 only 21% |
| Plans + reserve of 20 tokens | small 100%, server 100.3% busy | everyone 100% | s2, s3 100%; s1 held to its plan (1,004 admitted) |

- **Why "global only" fails:** a limiter that doesn't know tenants refuses requests in proportion to who sends them; the flooder sends 97% of the requests, so it gets 97% of the capacity.
- **Why "equal split" fails:** each tenant's 250/s is reserved even when unused. In the second row bulk was refused 58% of the time while the server sat 63% idle.
- **Why "plans + global" isn't enough:** plans are usually sold so that their sum exceeds the capacity (here 1,200 > 1,000), because tenants rarely peak together. When they do, the global limit decides, and it favours whoever sends most.
- **The reserve:** the last 20 global tokens go only to a tenant still within its fair share (1,000 / 4 = 250/s). The flooders can use everything spare, but can't use the last bit of capacity, so the small tenants always get in.
- **About "100.5% busy":** each bucket starts full. The global bucket's 50 starting tokens add 50 requests over the 10 seconds, so 10,050 got in, on a server rated at 10,000.
- **Where it runs:** at the API gateway or in a shared store (Redis), keyed by tenant id, so that all server instances share one count. Answer `429 Too Many Requests` with `Retry-After` (backend Day 29).

## 7. Noisy neighbours on shared workers (timed)
> **In one line:** a shared FIFO queue makes everyone wait behind the biggest tenant's backlog; capping a tenant wastes workers; round-robin over tenants keeps small jobs fast and the workers busy.
>
> **Picture:** one checkout line where a shopper with 1,200 items sits in front of you; a separate lane per shopper, served in turn, gets you out in seconds.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

// 4 workers shared by all tenants. "bulk" drops 1,200 jobs at once; three small tenants send one job every 20 ms.
// How long do the small tenants' jobs wait under three ways of picking the next job? Real threads and sleeps.
public class NoisyNeighbour {
    record Job(String tenant, long submitted, int ms) {}
    static class Scheduler {
        final String mode; final ReentrantLock lock = new ReentrantLock(); final Condition ready = lock.newCondition();
        final ArrayDeque<Job> fifo = new ArrayDeque<>(); final LinkedHashMap<String, ArrayDeque<Job>> perTenant = new LinkedHashMap<>();
        final Map<String, Integer> running = new HashMap<>(); final int cap; int rr = 0; boolean closed = false;
        Scheduler(String mode, int cap) { this.mode = mode; this.cap = cap; }
        void submit(Job j) {
            lock.lock();
            try { if (mode.equals("fair")) perTenant.computeIfAbsent(j.tenant(), k -> new ArrayDeque<>()).add(j); else fifo.add(j); ready.signal(); }
            finally { lock.unlock(); }
        }
        Job pick() {
            if (mode.equals("fifo")) return fifo.poll();
            if (mode.equals("cap")) {   // first job in line whose tenant has fewer than cap jobs running
                for (Iterator<Job> it = fifo.iterator(); it.hasNext(); ) { Job j = it.next(); if (running.getOrDefault(j.tenant(), 0) < cap) { it.remove(); return j; } }
                return null;
            }
            List<String> keys = new ArrayList<>(perTenant.keySet());   // fair: round-robin over tenants that have work
            for (int k = 0; k < keys.size(); k++) { String t = keys.get((rr + k) % keys.size()); ArrayDeque<Job> q = perTenant.get(t); if (!q.isEmpty()) { rr = (rr + k + 1) % keys.size(); return q.poll(); } }
            return null;
        }
        Job take() throws InterruptedException {
            lock.lock();
            try {
                while (true) { Job j = pick(); if (j != null) { running.merge(j.tenant(), 1, Integer::sum); return j; } if (closed) return null; ready.await(); }
            } finally { lock.unlock(); }
        }
        void done(Job j) { lock.lock(); try { running.merge(j.tenant(), -1, Integer::sum); ready.signalAll(); } finally { lock.unlock(); } }
        void close() { lock.lock(); try { closed = true; ready.signalAll(); } finally { lock.unlock(); } }
    }

    static void run(String mode) throws Exception {
        Scheduler s = new Scheduler(mode, 2);
        ConcurrentLinkedQueue<long[]> smallWaits = new ConcurrentLinkedQueue<>(); long[] bulkLast = {0};
        long t0 = System.nanoTime();
        Thread[] workers = new Thread[4];
        for (int w = 0; w < 4; w++) {
            workers[w] = new Thread(() -> {
                try {
                    Job j;
                    while ((j = s.take()) != null) {
                        long start = System.nanoTime();
                        if (!j.tenant().equals("bulk")) smallWaits.add(new long[]{start - j.submitted()});
                        Thread.sleep(j.ms());                                  // the job's work (an I/O call)
                        if (j.tenant().equals("bulk")) synchronized (bulkLast) { bulkLast[0] = Math.max(bulkLast[0], System.nanoTime() - t0); }
                        s.done(j);
                    }
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            workers[w].start();
        }
        for (int i = 0; i < 1200; i++) s.submit(new Job("bulk", System.nanoTime(), 3));
        String[] small = {"s1", "s2", "s3"};
        for (int k = 0; k < 45; k++) {                                         // 45 rounds, 20 ms apart: 900 ms
            long due = t0 + k * 20_000_000L;
            while (System.nanoTime() < due) Thread.sleep(1);
            for (String t : small) s.submit(new Job(t, System.nanoTime(), 3));
        }
        while (smallWaits.size() < 135) Thread.sleep(5);
        s.close(); for (Thread w : workers) w.join();
        double[] ms = smallWaits.stream().mapToDouble(a -> a[0] / 1e6).sorted().toArray();
        System.out.printf("%-5s small tenants' wait: median %6.1f ms, p99 %6.1f ms, max %6.1f ms (%d jobs) | bulk's last job finished at %4.0f ms%n",
                mode, ms[ms.length / 2], ms[(int) Math.ceil(ms.length * 0.99) - 1], ms[ms.length - 1], ms.length, bulkLast[0] / 1e6);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("4 workers; bulk: 1,200 jobs of 3 ms at once; s1, s2, s3: one 3 ms job each every 20 ms for 900 ms");
        run("fifo"); run("cap"); run("fair");
    }
}
```

Real output (JDK 21):

```text
4 workers; bulk: 1,200 jobs of 3 ms at once; s1, s2, s3: one 3 ms job each every 20 ms for 900 ms
fifo  small tenants' wait: median  556.9 ms, p99  937.0 ms, max  939.2 ms (135 jobs) | bulk's last job finished at  948 ms
cap   small tenants' wait: median    0.3 ms, p99    3.3 ms, max    3.4 ms (135 jobs) | bulk's last job finished at 1884 ms
fair  small tenants' wait: median    1.2 ms, p99    2.9 ms, max    2.9 ms (135 jobs) | bulk's last job finished at 1043 ms
```

Over 7 runs:

| Scheduler | Small tenants' median wait | p99 wait | Bulk's last job finished |
|---|---|---|---|
| FIFO (one shared queue) | 545.9–573.3 ms | 926.2–942.2 ms | 936–953 ms |
| Cap (bulk at most 2 of 4 workers) | 0.2–0.3 ms | 3.3–3.4 ms | 1,871–1,884 ms |
| Fair (round-robin over tenants) | 1.1–1.4 ms | 2.8–3.0 ms | 1,043–1,049 ms |

- **FIFO:** a small job waited for everything bulk had queued before it, up to about 0.9 s for a 3 ms job. On a real system that's a timeout for the small tenant, caused by another company.
- **Cap:** the small tenants' jobs started almost at once, because 2 workers were always free for them. But for most of the run only bulk had work, so 2 workers sat idle. Bulk took 1.97–2.00 times as long. A cap isn't work-conserving.
- **Fair:** each turn takes the next job from the next tenant that has work, so a small job waits at most about one job length (p99 2.8–3.0 ms for 3 ms jobs). No worker is ever idle while jobs wait, so bulk finished only 90–113 ms later than with FIFO (1,043–1,049 vs 936–953 ms). That is about the time the 135 small jobs took on 4 workers (135 × 3 ms / 4 ≈ 101 ms): with FIFO they ran after bulk's backlog, and here they ran in between.
- **In practice:** per-tenant queues with round-robin or weighted fair queueing; or one Kafka partition key per tenant, with care, because a whale's partition becomes a hot spot; or a separate pool for the few biggest tenants (a bulkhead, backend Day 29).

## 8. Placing tenants on shards
> **In one line:** hashing the tenant id is simple but blind to size and moves almost everything when you add a shard; a directory places by size, moves only what's needed, and has to be stored and looked up.
>
> **Picture:** seating wedding guests. By surname letter is easy, but one family of 40 sinks a table; a seating chart takes work, but you can fit families and move only a few when you add a table.

```java
import java.util.*;

// Which database shard holds which tenant: hash the tenant id, or keep a directory (a lookup table).
public class TenantPlacement {
    static int hashShard(String tenant, int shards) { return Math.floorMod(tenant.hashCode() * 0x9E3779B1, shards); }

    static String loads(long[] load) {
        long total = Arrays.stream(load).sum(), max = Arrays.stream(load).max().getAsLong(), min = Arrays.stream(load).min().getAsLong();
        double mean = (double) total / load.length;
        return String.format("biggest shard %.2fx the average, smallest %.2fx", max / mean, min / mean);
    }

    public static void main(String[] args) {
        int n = 2000; Random r = new Random(4747);
        String[] id = new String[n]; long[] rows = new long[n];
        for (int i = 0; i < n; i++) { id[i] = "tenant-" + (100000 + r.nextInt(900000)) + "-" + i; rows[i] = Math.round(2_000_000 / Math.pow(i + 1, 1.1)) + 1000; }   // Zipf-like sizes: a few huge tenants
        long total = Arrays.stream(rows).sum();
        System.out.printf("%d tenants, %,d rows; the biggest tenant has %.1f%% of all rows, the top 10 have %.1f%%, the smallest 1,000 have %.1f%%%n",
                n, total, 100.0 * rows[0] / total, 100.0 * Arrays.stream(rows, 0, 10).sum() / total, 100.0 * Arrays.stream(rows, 1000, 2000).sum() / total);

        System.out.println();
        System.out.println("== 1. 8 shards ==");
        long[] byHash = new long[8]; for (int i = 0; i < n; i++) byHash[hashShard(id[i], 8)] += rows[i];
        System.out.println("hash % 8:                      " + loads(byHash));
        long[] dir = new long[8]; int[] where = new int[n];
        for (int i = 0; i < n; i++) { int best = 0; for (int s = 1; s < 8; s++) if (dir[s] < dir[best]) best = s; dir[best] += rows[i]; where[i] = best; }   // biggest first (sizes are already sorted)
        System.out.println("directory, biggest first:      " + loads(dir));
        System.out.printf("the biggest tenant alone is %.2fx the average shard: no placement can make that shard smaller than it%n", rows[0] / (total / 8.0));

        System.out.println();
        System.out.println("== 2. Add a 9th shard ==");
        long movedHash = 0; int movedHashT = 0; long[] h9 = new long[9];
        for (int i = 0; i < n; i++) { int s = hashShard(id[i], 9); h9[s] += rows[i]; if (s != hashShard(id[i], 8)) { movedHash += rows[i]; movedHashT++; } }
        System.out.printf("hash %% 9:  moved %d of %d tenants, %.1f%% of all rows; %s%n", movedHashT, n, 100.0 * movedHash / total, loads(h9));
        long[] d9 = Arrays.copyOf(dir, 9); long target = total / 9; long movedDir = 0; int movedDirT = 0;
        // fill the new shard up to the average: take from the fullest shards first, the largest tenant that fits,
        // as long as the old shard stays at least as full as the new one
        boolean movedAny = true;
        while (movedAny) {
            movedAny = false;
            Integer[] order = {0, 1, 2, 3, 4, 5, 6, 7}; final long[] cur = d9; Arrays.sort(order, (x, y) -> Long.compare(cur[y], cur[x]));
            search:
            for (int from : order) for (int i = 0; i < n; i++)
                if (where[i] == from && d9[8] + rows[i] <= target && d9[from] - rows[i] >= d9[8] + rows[i]) { where[i] = 8; d9[from] -= rows[i]; d9[8] += rows[i]; movedDir += rows[i]; movedDirT++; movedAny = true; break search; }
        }
        System.out.printf("directory: moved %d of %d tenants, %.1f%% of all rows; %s%n", movedDirT, n, 100.0 * movedDir / total, loads(d9));

        System.out.println();
        System.out.println("== 3. Consistent hashing (100 points per shard) for comparison ==");
        TreeMap<Integer, Integer> ring8 = new TreeMap<>(), ring9 = new TreeMap<>();
        for (int s = 0; s < 9; s++) for (int v = 0; v < 100; v++) { int p = ("shard-" + s + "#" + v).hashCode() * 0x9E3779B1; if (s < 8) ring8.put(p, s); ring9.put(p, s); }
        long movedRing = 0; int movedRingT = 0; long[] c8 = new long[8], c9 = new long[9];
        for (int i = 0; i < n; i++) {
            int p = id[i].hashCode() * 0x9E3779B1;
            Map.Entry<Integer, Integer> e8 = ring8.ceilingEntry(p); if (e8 == null) e8 = ring8.firstEntry();
            Map.Entry<Integer, Integer> e9 = ring9.ceilingEntry(p); if (e9 == null) e9 = ring9.firstEntry();
            c8[e8.getValue()] += rows[i]; c9[e9.getValue()] += rows[i];
            if (!e8.getValue().equals(e9.getValue())) { movedRing += rows[i]; movedRingT++; }
        }
        System.out.printf("ring, 8 shards: %s%n", loads(c8));
        System.out.printf("ring, add 9th:  moved %d of %d tenants, %.1f%% of all rows; %s%n", movedRingT, n, 100.0 * movedRing / total, loads(c9));
    }
}
```

Real output (JDK 21):

```text
2000 tenants, 13,816,639 rows; the biggest tenant has 14.5% of all rows, the top 10 have 38.9%, the smallest 1,000 have 12.1%

== 1. 8 shards ==
hash % 8:                      biggest shard 1.95x the average, smallest 0.52x
directory, biggest first:      biggest shard 1.16x the average, smallest 0.98x
the biggest tenant alone is 1.16x the average shard: no placement can make that shard smaller than it

== 2. Add a 9th shard ==
hash % 9:  moved 1805 of 2000 tenants, 95.6% of all rows; biggest shard 2.61x the average, smallest 0.54x
directory: moved 8 of 2000 tenants, 11.1% of all rows; biggest shard 1.30x the average, smallest 0.71x

== 3. Consistent hashing (100 points per shard) for comparison ==
ring, 8 shards: biggest shard 2.10x the average, smallest 0.44x
ring, add 9th:  moved 211 of 2000 tenants, 19.6% of all rows; biggest shard 1.76x the average, smallest 0.46x
```

- **Sizes are skewed:** with these Zipf-like sizes the biggest tenant had 14.5% of all rows and the top 10 had 38.9%. Real SaaS data looks similar, as I know it: a few customers are most of the data.
- **Hash % N:** blind to size, so the biggest shard got 1.95x the average and the smallest 0.52x. Adding a 9th shard moved 1,805 of 2,000 tenants (95.6% of the rows). Moving a tenant means copying its data live, so that's a migration of almost everything.
- **Consistent hashing:** adding a shard moved only 19.6% of the rows (211 tenants), but placement was still blind to size (2.10x the average with 8 shards).
- **Directory:** placing biggest first on the least-loaded shard gave 1.16x, and that 1.16x is the whale itself. Adding a shard moved 8 tenants, 11.1% of the rows, which is the least possible for 9 equal shards (1/9). The cost: a placement table that every request reads (cache it), and a move procedure (copy, catch up, switch, delete).
- **The whale:** at 14.5% of the rows, one tenant is bigger than an average shard (1/8 = 12.5%; 1/9 = 11.1%). No placement fixes that. Give it its own database (a silo), or shard within the tenant by another key, such as its user or project ids.

## 9. Real systems (as I know them, not run)
> **In one line:** the same three problems (context, filtering, sharing) solved by the tools you'll meet.
>
> **Picture:** the tower's maintenance manual.

| Tool | What it does for tenants |
|---|---|
| PostgreSQL row-level security | the database adds `tenant_id = setting` to every query on the table; set per transaction with `SET LOCAL` |
| Hibernate 6 | `@TenantId` on an entity column and a `CurrentTenantIdentifierResolver`; also schema or database per tenant through a connection provider |
| Spring | `TaskDecorator` to copy the tenant into async tasks; a filter or interceptor to set and clear it per request |
| Java 21 `ScopedValue` | preview in 21: a value bound for one block of code, and readable by tasks started inside it (with structured concurrency) |
| Citus (PostgreSQL extension) | distributes tables by `tenant_id`; can isolate a big tenant onto its own shard |
| Kafka | quotas per client id or user; partition by tenant for ordering, minding hot partitions |
| API gateways | rate limits and quotas per API key or tenant |
| Cloud SaaS guides | the silo, bridge and pool vocabulary used above |

## 10. Java built-ins used today, explained
> **In one line:** the JDK parts behind the five programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `ThreadLocal<T>` | one value per thread; `set`, `get`, `remove` | the current tenant (§4) |
| `InheritableThreadLocal<T>` | copied into a thread when it's created | showing the pool problem (§4) |
| `Executors.newSingleThreadExecutor()` | one reused worker thread | making the leak repeatable |
| `Future.get()` / `ExecutionException` | waits for a task; wraps what it threw | counting failed requests |
| `Stream.filter(...).toList()` | the queries over the list "table" | §5 |
| `Predicate<T>` | a condition as a value | the scoped reader's `where` |
| `ReentrantLock` + `Condition` | a lock with explicit waiting and signalling | the scheduler in §7 |
| `ArrayDeque`, `LinkedHashMap` | queues; tenants in first-seen order | FIFO and per-tenant queues |
| `ConcurrentLinkedQueue` | a lock-free queue | collecting waits from 4 workers |
| `System.nanoTime()` | a clock for measuring intervals | waits and finish times |
| `Math.floorMod`, `TreeMap.ceilingEntry` | a non-negative modulo; the next point on a ring | hash and consistent-hash placement |
| `Random(seed)`, `-log(1 − u) × mean` | repeatable random numbers; exponential gaps for Poisson arrivals | §5, §6, §8 |

## 11. Common mistakes
> **In one line:** each of these has leaked a real customer's data or taken down their neighbours somewhere.
>
> **Picture:** the incident board.

1. Setting the tenant in a `ThreadLocal` and clearing it at the end, but not in `finally` (§4: 18 leaks, only after errors).
2. Using `InheritableThreadLocal` with thread pools (§4: 192 of 300 wrong).
3. Starting async work (`@Async`, `CompletableFuture`, a message listener) without passing the tenant explicitly.
4. A query, a count or an `UPDATE` without the tenant condition (§5).
5. Loading an object by id from the URL without checking its tenant (IDOR).
6. Cache keys, file paths, search indexes, metrics labels or temp files without the tenant id (§5: 78.9% wrong prices).
7. Background jobs that loop over "all rows" with a leftover tenant context, or with none when one is needed.
8. One global rate limit, or one shared FIFO queue, for all tenants (§6, §7).
9. Equal hard caps that waste capacity (§6: 37% busy; §7: bulk took twice as long).
10. Hash-mod-N placement, then adding a shard (§8: 95.6% of rows moved).
11. Ignoring the whale until its shard falls over.
12. Logging full requests that include another tenant's data in shared log indexes that support staff can search.
13. Tests that use a single tenant, so leaks can't show up.

## 12. Every-corner checklist
> **In one line:** go through this before a multi-tenant feature ships.
>
> **Picture:** the pre-flight card.

- [ ] Where does the tenant come from (token claim, subdomain, header)? Is it verified, never taken from the request body?
- [ ] Set once per request, cleared in `finally`; passed explicitly into every async task, scheduled job and message.
- [ ] Every read, count, update and delete is scoped: one scoped repository, ORM filter or RLS, plus tests with two tenants.
- [ ] Every id from a URL or message is checked against the tenant.
- [ ] Every cache key, file path, queue, index and metric that carries tenant data includes the tenant id.
- [ ] Per-tenant rate limits and quotas, with a global limit and a reserve; `429` with `Retry-After`.
- [ ] Per-tenant fairness in queues and worker pools; whales in their own pool if needed.
- [ ] Placement directory with a move procedure; the whale plan.
- [ ] Per-tenant export and deletion (contract end, privacy law).
- [ ] Per-tenant metrics (latency, errors, usage) to find the noisy neighbour quickly.
- [ ] Support staff access across tenants is explicit, logged and time-limited.

## 13. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **Shared database or database per tenant?** Pool for many small tenants (cheapest, one migration); silo for big, regulated or noisy ones; many products mix them behind a placement directory.
2. **How do you know the current tenant?** From the verified token (a claim) or the host name, set in a filter at the start of the request, cleared in `finally`, never from user input.
3. **Why is `ThreadLocal` risky?** Pool threads are reused: a value not removed in `finally` is seen by the next task (§4). For async work, capture the tenant at submit and set it inside the task.
4. **How do you stop developers forgetting the tenant filter?** Make the unscoped path impossible: a scoped repository, Hibernate's tenant support, or row-level security; add a check on returned rows and tests with two tenants.
5. **What's a noisy neighbour, and how do you deal with it?** A tenant whose load hurts others. Per-tenant rate limits, fair queueing across tenants, bulkheads for the biggest, and moving it to its own resources if needed.
6. **Per-tenant limits: equal or by plan?** By plan, with a global limit that protects the server, and a reserve so tenants within their fair share always get in (§6).
7. **How do you shard by tenant?** Keep all of a tenant's data on one shard (so its queries stay local), choose the shard with a directory, and give whales their own.
8. **What changes when you add a shard?** With mod-N hashing almost everything moves; with a directory you choose which tenants move: copy, catch up, switch, then delete.
9. **How do you delete a tenant?** Silo: drop the database. Pool: delete by `tenant_id` in every table, the caches and the search indexes, in batches; also the backups, according to your retention policy.
10. **How do you test isolation?** Two or more tenants in every integration test; a "foreign row" check in the data layer during tests; and an automated test that calls every endpoint as tenant A with tenant B's ids.

## 14. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **"A customer saw another company's order, once, and we can't reproduce it."** A tenant context left on a pooled thread after an exception (§4), or a cache key without the tenant. Check the `finally`, and every cache key.
2. **"Every morning at 9 the small customers time out."** A big tenant's batch fills a shared FIFO queue (§7). Use per-tenant queues with round-robin, or a separate pool for batch work.
3. **"The nightly clean-up only cleaned one customer's data."** The job inherited a leftover tenant context (§4: 203 of 203 jobs with "never clear").
4. **"Our biggest customer's dashboard is slow, and its shard is always at 90%."** A whale on a shared shard (§8). Move it to its own database, or shard it by its own key.
5. **"We added a database server and the migration has been running for three days."** Mod-N placement moved almost everything (§8: 95.6%). Switch to a directory and move only what's needed.
6. **"One customer was rate-limited although the server was half idle."** Equal hard limits (§6). Use plan limits plus a global limit and a reserve.
7. **"A security researcher fetched other customers' invoices by changing the id in the URL."** IDOR: load by id and tenant, return 404 for other tenants' ids.

## 15. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 47 practice problems](day-47-practice-problems.md): 12 problems that implement these rules by hand.

**Quick revision:**
- Silo, bridge, pool: isolation against cost; mix them behind a directory.
- Tenant from the verified token; set, then `try/finally` remove; capture into async tasks; no `InheritableThreadLocal` with pools.
- One scoped way to read data (repository, ORM filter, RLS); check rows on the way out in tests; check ids from URLs.
- The tenant in every cache key, path, queue and index.
- Limits per plan, plus a global limit and a reserve; `429` with `Retry-After`; test with random arrivals.
- Fair round-robin across tenants (work-conserving); caps waste workers.
- Directory placement; move little; the whale gets its own.
