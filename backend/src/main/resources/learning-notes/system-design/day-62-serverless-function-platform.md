# System Design Day 62: A Serverless Function Platform Like AWS Lambda (functions run on demand in isolated instances that scale from zero; 1 billion calls a day at 120 ms is only 1,389 running at once on average, but keeping just 1% of 500,000 functions warm costs as much memory as the whole peak load; on a seeded population of 2,000 functions, a fixed 10-minute keep-alive left 1.66% of calls cold and 91.5% for rarely called functions, while a per-function histogram of idle times cut that to 0.30% and made timers 0.0% cold; Erlang B for warm pools, checked by simulation within 2.0 standard errors, where 0.1% cold needs 6 instances for a load of 1 but only 1,072 for 1,000; a burst of 1,000 requests making 1,000 instances; and, timed, real JVM cold starts against warm calls)

**Goal:**
- Design a platform that runs users' code (functions) when an event or HTTP request arrives, in isolated sandboxes, scaling each function from zero to thousands of instances and back, billing by the millisecond.
- Know the choices that matter: the **cold start** and what it is made of, **keep-alive** and **pre-warming** policies, **warm pool sizing**, **concurrency per instance**, **burst scaling** and **concurrency limits**, **isolation** (containers or microVMs), **placement** on workers, and **routing** a request to a warm instance.
- Ready for: "Design AWS Lambda", "What is a cold start and how do you reduce it?", "How long should an idle instance stay warm?", "How many instances does a function need?", "A traffic spike made 1,000 cold starts. Why, and what do you do?", "Containers or microVMs?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The traffic, sizes and prices in the estimates are assumptions; the function population in `KeepAlive` is synthetic, shaped like what I know of the published Azure Functions trace (most functions called rarely, many on timers), not real data. What I say about AWS Lambda, Firecracker, Azure Functions, Google Cloud Run, Knative and OpenWhisk is as I know it from their documentation and papers; none of them was used today.
- `FaasEstimates`, `KeepAlive` and `PoolSizing` print the same output every run: the same md5 on 6 runs (`11563f57`, `d4bfe172` and `999f9e2d`), and the pasted output is a 7th. `KeepAlive` and `PoolSizing` are seeded simulations.
- `ColdStartBench` really launches new JVMs (one per "instance") and times them; its ranges come from 7 runs (6 before the build plus the one pasted), each the median of 5 launches per variant.
- It builds on [Day 19](day-19-distributed-job-scheduler.md) (scheduling work on a fleet), [Day 51](day-51-load-balancer.md) (routing), [Day 54](day-54-cluster-scheduler.md) (placing containers on machines) and [Day 6](day-06-message-queues-event-driven.md) (event sources). The cache-stampede numbers of backend [Day 65](../backend/day-65-in-process-caching-eviction-and-stampedes.md) are the same effect as section 9's burst.
- **Things I changed after a run:**
  - My first Erlang B check computed standard errors as if every request were independent, and two cases came out 3.8 and 3.3 standard errors from the formula. Blocked requests come in runs (when all instances are busy, the next request probably finds them busy too), so that error was too small. The standard error now comes from 100 batches of 20,000 requests, and every case is within 2.0.
  - My first burst simulation had a rule "never wait longer than a cold start would take" that couldn't fire, because the waiting limit (300 ms) was already shorter than a cold start (400 ms). I removed it; the output didn't change.
- **What the runs showed:**
  - **Concurrency is small, idle memory is not:** 1 billion calls a day at 120 ms is 1,389 instances busy on average and 5,556 at a 4× peak (2,778 GB). Keeping 1% of 500,000 functions warm is 2,500 GB, 0.9 times the whole peak; 10% is 9 times.
  - **Keep-alive is a trade-off, and one size fits nobody:** fixed windows of 1, 10 and 60 minutes left 15.84%, 1.66% and 0.24% of day-2 calls cold for 5,740, 11,449 and 16,022 GB-hours of idle memory. Timers every 15 minutes are always cold with a 10-minute window. A histogram of each function's idle times (pre-warm at its 5th percentile, keep until its 99th) got 0.30% cold for 12,354 GB-hours, timers 0.0%, and halved rarely called functions' cold share against a 10-minute window (59.2% against 91.5%).
  - **Pools have economies of scale:** for 0.1% of calls to find every warm instance busy, a load of 1 (rate × duration) needs 6 instances, 6 times the load; a load of 1,000 needs 1,072, 7% above it. A simulation agreed with Erlang B within 2.0 standard errors, for exponential and fixed durations alike.
  - **Bursts multiply instances:** 1,000 requests within 0.1 s made 1,000 instances, because every cold start (400 ms) outlasts the request (100 ms). Spread over 1 s, they made 515; letting a request wait up to 300 ms for a busy instance cut that to 214 and lowered the mean latency too (292 ms against 306).
  - **A JVM cold start, timed:** a new JVM reached `main` in 34.9–44.9 ms with default flags; its first call to a small handler took 12.76–14.85 ms more (loading regex, streams and `java.time`), against 2.50–4.32 µs for the same call in a warm JVM. C1-only compilation with the serial collector cut the time to exit from 119.8–151.0 ms to 79.2–90.3 ms; turning class data sharing off made the start 57.9–64.5 ms.

---

## 1. The problem
> **In one line:** run anyone's code on demand, isolated from everyone else's, from zero calls to thousands a second and back, and charge only for the time it runs.
>
> **Picture:** a kitchen of rented cooking stations: a station is set up only when an order for that dish arrives, kept ready a while in case another comes, and cleared when the dish goes quiet.

Developers upload a function (code plus a runtime: Java, Python, Node.js, a container image) and attach triggers: an HTTP route, a queue, a file upload, a timer. The platform runs the function for each event in a sandbox, scales the number of sandboxes with the traffic, and bills by memory × time. Users expect low latency (no surprise seconds-long pauses), isolation from other tenants, no servers to manage, and no charge when nothing runs. The platform's own cost is the memory and CPU of sandboxes, busy or idle.

## 2. Key definitions
> **In one line:** the words of a function platform.
>
> **Picture:** the kitchen's glossary.

- **Function, invocation, instance:** a function is the user's code and settings (memory size, timeout, runtime); an invocation is one call; an instance (execution environment, sandbox) is one running copy that serves invocations.
- **Cold start:** an invocation that finds no idle instance, so the platform must create one: fetch the code, start the sandbox, start the runtime, run the user's initialisation. **Warm start:** an idle instance serves it at once.
- **Keep-alive (idle timeout):** how long an idle instance is kept before it is reclaimed. **Pre-warming:** starting an instance before an expected call. **Scale to zero:** no instances when there are no calls.
- **Offered load:** rate × mean duration, the average number of invocations running at once (Little's law). **Erlang B:** the probability that all n instances are busy when calls arrive at random, for offered load a; that share of calls would be cold (or rejected).
- **Concurrency per instance:** how many invocations one instance serves at once (1 in Lambda's model; configurable in Cloud Run and Knative, as I know them).
- **Concurrency limit:** the most instances a function or account may have at once; calls beyond it are throttled (rejected with 429, or queued for asynchronous calls). **Reserved concurrency** guarantees and caps a share; **provisioned concurrency** keeps instances initialised in advance, as I know Lambda's terms.
- **MicroVM:** a minimal virtual machine (Firecracker, as I know it, boots in about 125 ms with a few MB of overhead), giving a hardware boundary between tenants; a **container** shares the host kernel, which is a weaker boundary.
- **Snapshot restore:** start an instance from a memory snapshot taken after initialisation (Lambda SnapStart for Java, as I know it), skipping the runtime start and the user's initialisation.
- **Worker:** a host that runs sandboxes. **Placement:** choosing the worker for a new instance. **Frontend / router:** finds a warm instance for each invocation or asks for a new one.

## 3. Step 1: requirements
> **In one line:** deploy, invoke synchronously or asynchronously, scale per function from zero, isolate tenants, bill per millisecond.
>
> **Picture:** the kitchen's contract.

**Functional:**
- Create, update and version functions (code package or container image, runtime, memory 128 MB to 10 GB, timeout up to 15 minutes, environment variables, permissions); aliases pointing at versions.
- Invoke synchronously (HTTP, API call: the caller waits) or asynchronously (queue, events, timers: retries and a dead-letter queue).
- Scale automatically per function, including to zero; concurrency limits per function and per account.
- Logs, metrics and traces per invocation.

**Non-functional:**
- Warm invocation overhead of a few milliseconds; cold starts rare and as short as possible (well under a second for most runtimes).
- Strong isolation between tenants on shared hardware.
- Scale: hundreds of thousands of functions, billions of invocations a day, bursts of thousands of new instances a second across the fleet.
- Cost: high memory utilisation; idle warm instances and start-up work are pure overhead.
- At-least-once delivery for asynchronous invocations (so functions must be idempotent).

## 4. Step 2: estimates
> **In one line:** the busy load is small; the decision is how much idle memory to spend avoiding cold starts.
>
> **Picture:** the kitchen's budget sheet.

```java
public class FaasEstimates {                                                    // back-of-the-envelope sizing for a function platform; every input is an assumption
    public static void main(String[] args) {
        long perDay = 1_000_000_000L; int functions = 500_000; double peakFactor = 4, durS = 0.120, memGB = 0.5;
        double avg = perDay / 86_400.0, peak = avg * peakFactor;
        System.out.println("-- A. traffic and concurrency (Little's law: concurrency = rate x duration) --");
        System.out.printf("invocations: %,d a day = %,.0f a second on average, %,.0f at a peak of %.0fx%n", perDay, avg, peak, peakFactor);
        System.out.printf("running at once: %,.0f on average, %,.0f at peak (mean duration %.0f ms)%n", avg * durS, peak * durS, durS * 1000);
        System.out.printf("memory busy: %,.0f GB on average, %,.0f GB at peak (%.1f GB per instance)%n", avg * durS * memGB, peak * durS * memGB, memGB);
        System.out.println("-- B. workers (64 GB each, 4 GB for the host and its agent) --");
        double usable = 60; double busyPeak = peak * durS * memGB;
        for (double util : new double[]{1.0, 0.7, 0.5})
            System.out.printf("packed to %3.0f%% of usable memory: %,4.0f workers at peak%n", util * 100, Math.ceil(busyPeak / (usable * util)));
        System.out.println("-- C. what idle warm instances cost (each function keeps one instance warm for its keep-alive window) --");
        for (double frac : new double[]{0.01, 0.1, 0.5}) {
            double warm = functions * frac;
            System.out.printf("%4.0f%% of functions warm at any moment: %,8.0f instances = %,7.0f GB idle, %,4.0f workers, %4.1fx the busy memory at peak%n",
                    frac * 100, warm, warm * memGB, Math.ceil(warm * memGB / usable), warm * memGB / busyPeak);
        }
        System.out.println("-- D. billing (GB-seconds) --");
        double gbs = perDay * durS * memGB;
        System.out.printf("GB-seconds a day: %,.0f; at $0.0000166667 per GB-s: $%,.0f a day, plus $0.20 a million requests: $%,.0f%n", gbs, gbs * 0.0000166667, perDay / 1e6 * 0.20);
        System.out.println("-- E. cold starts --");
        for (double coldPct : new double[]{0.1, 1, 5})
            for (int coldMs : new int[]{100, 1000})
                System.out.printf("%4.1f%% cold, %,5d ms each: %,9.0f cold starts a day, mean latency +%5.1f ms, %,7.0f instance-seconds of start-up a day%n",
                        coldPct, coldMs, perDay * coldPct / 100, coldPct / 100 * coldMs, perDay * coldPct / 100 * coldMs / 1000);
    }
}
```

Real output (JDK 21):

```text
-- A. traffic and concurrency (Little's law: concurrency = rate x duration) --
invocations: 1,000,000,000 a day = 11,574 a second on average, 46,296 at a peak of 4x
running at once: 1,389 on average, 5,556 at peak (mean duration 120 ms)
memory busy: 694 GB on average, 2,778 GB at peak (0.5 GB per instance)
-- B. workers (64 GB each, 4 GB for the host and its agent) --
packed to 100% of usable memory:   47 workers at peak
packed to  70% of usable memory:   67 workers at peak
packed to  50% of usable memory:   93 workers at peak
-- C. what idle warm instances cost (each function keeps one instance warm for its keep-alive window) --
   1% of functions warm at any moment:    5,000 instances =   2,500 GB idle,   42 workers,  0.9x the busy memory at peak
  10% of functions warm at any moment:   50,000 instances =  25,000 GB idle,  417 workers,  9.0x the busy memory at peak
  50% of functions warm at any moment:  250,000 instances = 125,000 GB idle, 2,084 workers, 45.0x the busy memory at peak
-- D. billing (GB-seconds) --
GB-seconds a day: 60,000,000; at $0.0000166667 per GB-s: $1,000 a day, plus $0.20 a million requests: $200
-- E. cold starts --
 0.1% cold,   100 ms each: 1,000,000 cold starts a day, mean latency +  0.1 ms, 100,000 instance-seconds of start-up a day
 0.1% cold, 1,000 ms each: 1,000,000 cold starts a day, mean latency +  1.0 ms, 1,000,000 instance-seconds of start-up a day
 1.0% cold,   100 ms each: 10,000,000 cold starts a day, mean latency +  1.0 ms, 1,000,000 instance-seconds of start-up a day
 1.0% cold, 1,000 ms each: 10,000,000 cold starts a day, mean latency + 10.0 ms, 10,000,000 instance-seconds of start-up a day
 5.0% cold,   100 ms each: 50,000,000 cold starts a day, mean latency +  5.0 ms, 5,000,000 instance-seconds of start-up a day
 5.0% cold, 1,000 ms each: 50,000,000 cold starts a day, mean latency + 50.0 ms, 50,000,000 instance-seconds of start-up a day
```

What the numbers say:
- **Little's law turns calls into instances:** 11,574 calls a second at 120 ms is 1,389 running at once on average; at a 4× peak, 5,556. At 0.5 GB each, the peak needs 2,778 GB: 47 workers of 64 GB if packed perfectly, 93 at a more realistic 50%.
- **Idle warm instances dominate:** if just 1% of the 500,000 functions keeps one warm instance at any moment, that is 2,500 GB, 0.9 times the busy memory at peak; 10% is 25,000 GB, 9 times. The platform's cost is decided by keep-alive (section 8) more than by traffic.
- **Billing:** 60 million GB-seconds a day, about $1,000 a day at the list price I know for Lambda ($0.0000166667 per GB-second), plus $200 for requests. Idle time isn't billed, so it is the platform's cost, not the user's.
- **Cold starts are a latency problem more than a capacity one:** 1% cold at 1 s each adds 10 ms to the mean, but those 10 million calls a day each wait a full second, which is what users see in the p99. The start-up work itself (10 million instance-seconds a day) is about 116 instances' worth of continuous work, small next to the busy load.

## 5. Step 3: the API
> **In one line:** a control plane to manage functions, and a data plane to invoke them.
>
> **Picture:** the kitchen's order counter and its office.

- **Control plane:** `PUT /functions/{name}` (runtime, handler, memory, timeout, role, code location) → a version; `POST /functions/{name}/versions`; `PUT /functions/{name}/aliases/{alias}` (for example `prod` → version 42, or 90%/10% between two versions for a canary); `PUT /functions/{name}/concurrency` (reserved and provisioned).
- **Synchronous data plane:** `POST /functions/{name}:{alias}/invocations` with a JSON payload → the result, or `429` when throttled, `502` when the function crashed, `504` on timeout. HTTP triggers map a route to this.
- **Asynchronous:** `POST .../invocations?type=event` → `202 Accepted`; the platform queues the event and retries on failure (for example twice, with back-off), then sends it to a dead-letter queue.
- **Event source mappings:** `POST /event-source-mappings {function, source: queue or stream, batchSize}`: pollers owned by the platform read the source and invoke the function with batches.
- **Inside the function:** a handler `handle(event, context)`; `context` gives the remaining time, the request id and the memory limit; code outside the handler runs once per instance (initialisation), and its objects (connection pools, caches) are reused by warm invocations.

## 6. Step 4: the data model
> **In one line:** function metadata and code packages are durable; everything about instances is soft state that can be rebuilt.
>
> **Picture:** the recipe cards on file, and the whiteboard of which station is cooking what.

- **Functions (a replicated database):** `(account, name, version) -> {runtime, handler, memoryMB, timeoutS, role, env (encrypted), codeRef, sha256, created}`; `(account, name, alias) -> {version weights}`; concurrency settings per function and account.
- **Code (an object store, Day 61):** code packages and container images by content hash, cached on workers (a layered, lazily loaded image cache).
- **Instance table (in memory on the placement service, rebuilt from workers' reports):** `instanceId -> {function version, worker, state starting|idle|busy, lastUsed, memoryMB}`, and per function version a list of idle instances.
- **Worker table:** `worker -> {zone, free memory and CPU, instances, health}`.
- **Async queue:** events with attempt counts and deadlines (Day 6, Day 29).
- **Usage records:** `(account, function, minute) -> {invocations, GB-ms, errors}` for billing and metrics, aggregated as on Day 26.

## 7. Step 5: the high-level design
> **In one line:** a frontend checks and counts each call, a router finds an idle instance or asks placement for a new one, workers run sandboxes, and the whole instance state is soft.
>
> **Picture:** the order counter, the floor manager who knows which stations are free, and the stations themselves.

```text
 callers ──> frontend (auth, throttling, concurrency counting per function and account)
                │                                    │ async events
                ▼                                    ▼
             router ────── idle instance? ──────> event queue ──> pollers ──> router
                │  yes: send the call              
                │  no: ask placement ──> placement service (choose a worker: memory, spread, code cached?)
                ▼                                     │
             workers: sandboxes (microVMs) ◄──────────┘  start: fetch code (cached) → boot → runtime init → user init
             each sandbox: one function version; reused while warm; reclaimed after keep-alive
 background: keep-alive / pre-warm decisions per function · code cache · usage aggregation · health
```

- **A warm invocation:** the frontend authenticates, increments the function's concurrency count (rejecting with 429 above the limit), the router picks an idle instance of that version (spreading load, preferring one recently used) and forwards the payload; the instance runs the handler and returns; the router marks it idle again.
- **A cold invocation:** no idle instance, so placement chooses a worker with free memory (and ideally the code already cached), the worker starts a sandbox and the runtime, the user's initialisation runs, then the call. Section 11 times what that costs for a JVM.
- **Scaling down:** an instance idle longer than its keep-alive is reclaimed; section 8 measures the trade-off.
- **Isolation:** one tenant's instances never share a sandbox with another's; microVMs give each sandbox its own kernel, so a kernel exploit doesn't cross tenants, as I know Firecracker's design.

## 8. Deep dive: how long to keep an idle instance (cold starts against idle memory)
> **In one line:** a longer fixed keep-alive buys fewer cold starts with more idle memory, but timers and rare functions defeat any fixed window; learning each function's idle times does better on both.
>
> **Picture:** a station manager who learns that the soup order comes every 15 minutes, so he sets the soup station up at minute 13 instead of keeping it ready all the time.

`KeepAlive` builds 2,000 functions (seed 62) and two days of invocations:
- 60% **Poisson** at a rate log-uniform from once a day to once every 10 s (393 called less than once an hour, "rare", and 824 more often, "steady");
- 25% **timers**, every 1, 5, 15 or 60 minutes, each call up to 3 s late;
- 15% **bursty**: one to three busy periods of 10 minutes to 2 hours a day, silent in between.

Each function has one instance and a memory size of 128 MB to 1 GB; durations are ignored (calls are short next to idle gaps), so a call is warm if the gap since the last call falls inside the instance's window. Policies: no keep-alive; fixed windows of 1, 10 and 60 minutes; and a **histogram policy**: per function, a histogram of idle times in 1-minute buckets up to 4 hours; once it has 10 samples, unload the instance after each call, load it again at the 5th percentile of idle times (minus 10%), and keep it until the 99th percentile (plus 10%); with too few samples, or more than 10% of idle times beyond 4 hours, fall back to 10 minutes. Day 1 trains; day 2 is scored. The table gives the share of cold calls, the functions with more than half their calls cold, the idle memory (GB-hours while loaded but not running), and the cold share by kind.

```java
import java.util.*;

public class KeepAlive {                                                        // how long to keep an idle instance: cold starts against idle memory, on a seeded population of functions
    static final int DAY = 86_400;
    record Fn(String kind, int memMB, double[] t) {}
    static double[] poisson(Random r, double rate, double from, double to) {
        List<Double> l = new ArrayList<>(); double x = from;
        while ((x += -Math.log(1 - r.nextDouble()) / rate) < to) l.add(x);
        return l.stream().mapToDouble(Double::doubleValue).toArray();
    }
    static List<Fn> population(Random r) {
        List<Fn> fs = new ArrayList<>(); int[] mem = {128, 256, 512, 1024};
        for (int i = 0; i < 2_000; i++) {
            double u = r.nextDouble(); int m = mem[r.nextInt(4)];
            if (u < 0.6) {                                                      // Poisson, rate log-uniform from once a day to once every 10 s
                double rate = Math.exp(Math.log(1.0 / DAY) + r.nextDouble() * (Math.log(0.1) - Math.log(1.0 / DAY)));
                fs.add(new Fn(rate < 1.0 / 3600 ? "rare (< 1/hour)" : "steady (>= 1/hour)", m, poisson(r, rate, 0, 2 * DAY)));
            } else if (u < 0.85) {                                              // a timer: every 1, 5, 15 or 60 minutes, a few seconds late
                int[] per = {60, 300, 900, 3600}; int p = per[r.nextInt(4)]; double[] t = new double[2 * DAY / p];
                for (int k = 0; k < t.length; k++) t[k] = k * p + r.nextDouble() * 3;
                fs.add(new Fn("timer", m, t));
            } else {                                                            // bursty: a few busy hours a day, silence in between
                List<Double> l = new ArrayList<>();
                for (int d = 0; d < 2; d++) for (int b = 0; b < 1 + r.nextInt(3); b++) {
                    double start = d * DAY + r.nextDouble() * (DAY - 7200); for (double x : poisson(r, 0.05 + r.nextDouble() * 0.5, start, start + 600 + r.nextDouble() * 6600)) l.add(x);
                }
                fs.add(new Fn("bursty", m, l.stream().mapToDouble(Double::doubleValue).sorted().toArray()));
            }
        }
        return fs;
    }
    interface Policy { double[] window(Fn f, int i, double[] gapsSoFar, int nGaps); }   // {pre-warm after, keep until}, in seconds after the last invocation
    public static void main(String[] args) {
        List<Fn> fs = population(new Random(62));
        long total = 0; for (Fn f : fs) total += f.t().length;
        Map<String, Integer> kinds = new TreeMap<>(); for (Fn f : fs) kinds.merge(f.kind(), 1, Integer::sum);
        System.out.printf("-- 2,000 functions over 2 days, %,d invocations; scored on day 2 only (day 1 trains the histogram) --%n", total);
        System.out.println("   " + kinds);
        String[] names = {"no keep-alive", "fixed 1 min", "fixed 10 min", "fixed 60 min", "histogram (p5 / p99)"};
        double[][] fixed = {{0, 0}, {0, 60}, {0, 600}, {0, 3600}};
        System.out.println("policy                 | cold starts | functions >50% cold | idle GB-hours (day 2) | rare  steady  timer  bursty (cold %)");
        for (int p = 0; p < names.length; p++) {
            long cold = 0, n = 0; double idleMBs = 0; int badFns = 0; Map<String, long[]> byKind = new TreeMap<>();
            for (Fn f : fs) {
                double[] t = f.t(); int[] hist = new int[241]; int samples = 0, oob = 0; long fc = 0, fn = 0;   // 1-minute buckets up to 4 hours, plus "longer"
                for (int i = 1; i < t.length; i++) {
                    double gap = t[i] - t[i - 1], pre, keep;
                    if (p < 4) { pre = fixed[p][0]; keep = fixed[p][1]; }
                    else if (samples < 10 || oob * 10 > samples) { pre = 0; keep = 600; }   // too little history, or too many idle times beyond 4 h: fall back to 10 minutes
                    else { pre = pct(hist, samples, 0.05) * 60 * 0.9; keep = (pct(hist, samples, 0.99) + 1) * 60 * 1.1; }   // a 10% margin each side
                    boolean warm = gap >= pre && gap <= keep;
                    if (t[i] >= DAY) { n++; fn++; if (!warm) { cold++; fc++; } idleMBs += f.memMB() * Math.max(0, Math.min(gap, keep) - pre); }
                    int b = (int) (gap / 60); if (b < 240) hist[b]++; else { hist[240]++; oob++; } samples++;
                }
                if (fn > 0) { if (fc * 2 > fn) badFns++; long[] k = byKind.computeIfAbsent(f.kind(), x -> new long[2]); k[0] += fc; k[1] += fn; }
            }
            StringBuilder kb = new StringBuilder();
            for (String k : new String[]{"rare (< 1/hour)", "steady (>= 1/hour)", "timer", "bursty"}) { long[] v = byKind.get(k); kb.append(String.format(" %6.1f", 100.0 * v[0] / v[1])); }
            System.out.printf("%-22s | %10.2f%% | %19d | %21.1f |%s%n", names[p], 100.0 * cold / n, badFns, idleMBs / 1024 / 3600, kb);
        }
    }
    static double pct(int[] h, int n, double q) { int need = (int) Math.ceil(q * n), s = 0; for (int b = 0; b < h.length; b++) { s += h[b]; if (s >= need) return b; } return h.length - 1; }
}
```

Real output (JDK 21):

```text
-- 2,000 functions over 2 days, 4,241,439 invocations; scored on day 2 only (day 1 trains the histogram) --
   {bursty=277, rare (< 1/hour)=393, steady (>= 1/hour)=824, timer=506}
policy                 | cold starts | functions >50% cold | idle GB-hours (day 2) | rare  steady  timer  bursty (cold %)
no keep-alive          |     100.00% |                1973 |                   0.0 |  100.0  100.0  100.0  100.0
fixed 1 min            |      15.84% |                1323 |                5740.0 |   98.9   15.5   61.0    0.1
fixed 10 min           |       1.66% |                 837 |               11449.4 |   91.5    1.4    6.6    0.1
fixed 60 min           |       0.24% |                 353 |               16022.4 |   61.9    0.1    0.7    0.1
histogram (p5 / p99)   |       0.30% |                 293 |               12354.0 |   59.2    0.3    0.0    0.1
```

What the numbers say:
- **The fixed-window curve:** 1, 10 and 60 minutes gave 15.84%, 1.66% and 0.24% cold for 5,740, 11,449 and 16,022 GB-hours. Each step cuts cold starts by about 7 to 10 times for 40 to 100% more idle memory.
- **Timers break fixed windows:** a 15-minute timer is cold every time with a 10-minute window, and a 60-minute timer with anything shorter than 60 minutes. Timers were 61.0% cold at 1 minute and 6.6% at 10. The histogram policy learned each timer's period and made them 0.0% cold, while loading the instance only a little before each call.
- **Rare functions are cold under any affordable window:** called less than once an hour, they were 91.5% cold at 10 minutes and still 61.9% at 60. The histogram policy got 59.2%, a little better than 60 minutes: it learns windows for the rare functions whose idle times mostly fall within 4 hours, and falls back to 10 minutes when more than 10% are longer. For these, the remedy is a faster cold start (section 11), not keeping them warm.
- **Steady and bursty functions are easy:** the steady ones were 1.4% cold at 10 minutes, the bursty ones 0.1% under every window (inside a burst calls are seconds apart; only each burst's first call is cold).
- **The histogram policy dominates the 10-minute window:** 0.30% cold against 1.66%, for 12,354 GB-hours against 11,449 (8% more), and 293 functions mostly cold against 837. Against 60 minutes it had slightly more cold calls (0.30% against 0.24%) and 23% less idle memory. The published Azure Functions work used this kind of hybrid histogram policy, as I know it; my thresholds are my own.
- **What the model leaves out:** one instance per function (no concurrency), no start-up time, no limit on total memory, and a synthetic population. On a real platform the policy also decides *where* idle memory goes when workers are full.

## 9. Deep dive: how many warm instances a busy function needs (Erlang B)
> **In one line:** at random arrivals, the instances needed for a cold-start target grow like the load plus a few times its square root, so big functions are cheap to keep warm and small ones are expensive.
>
> **Picture:** a station manager counting cooks: with 1 order at a time on average he needs 6 cooks to almost never turn anyone away, with 1,000 at a time only 7% more cooks than orders.

`PoolSizing` part A uses the Erlang B formula (calls arrive at random, each instance serves one call, a call that finds all n busy is cold) to find the warm instances needed for 1% and 0.1% cold calls at offered loads from 0.1 to 1,000. Part B checks the formula with a simulation of 2,000,000 calls for exponential and fixed durations. Part C sends a burst of 1,000 calls to a function with no instances, with 100 ms calls and 400 ms cold starts, spread over 0 to 100 s, first creating an instance whenever none is idle, then letting a call wait up to 300 ms for a busy instance.

```java
import java.util.*;

public class PoolSizing {                                                       // how many warm instances a function needs, and how a burst multiplies them
    static double erlangB(int n, double a) { double b = 1; for (int k = 1; k <= n; k++) b = a * b / (k + a * b); return b; }   // P(all n busy) for offered load a = rate x duration
    static int need(double a, double target) { int n = 0; while (erlangB(n, a) > target) n++; return n; }
    public static void main(String[] args) {
        System.out.println("-- A. warm instances for a share of requests that find all of them busy (Erlang B; one request per instance) --");
        System.out.println("offered load (rate x duration) | for 1% cold | for 0.1% cold | extra over the load at 0.1% | per sqrt(load)");
        for (double a : new double[]{0.1, 1, 10, 100, 1000}) {
            int n1 = need(a, 0.01), n2 = need(a, 0.001);
            System.out.printf("%30.1f | %11d | %13d | %26.1f | %14.2f%n", a, n1, n2, n2 - a, (n2 - a) / Math.sqrt(a));
        }
        System.out.println("-- B. Erlang B against a simulation (seed 6262, 2,000,000 requests, durations exponential and fixed; standard errors from 100 batches) --");
        Random r = new Random(6262);
        for (int[] c : new int[][]{{10, 12}, {10, 18}, {100, 115}}) {
            double a = c[0]; int n = c[1];
            for (boolean expo : new boolean[]{true, false}) {
                PriorityQueue<Double> busy = new PriorityQueue<>(); double t = 0; long blocked = 0, N = 2_000_000; double[] batch = new double[100];
                for (long i = 0; i < N; i++) {
                    t += -Math.log(1 - r.nextDouble()) / a;                     // rate a per unit time, mean duration 1
                    while (!busy.isEmpty() && busy.peek() <= t) busy.poll();
                    if (busy.size() < n) busy.add(t + (expo ? -Math.log(1 - r.nextDouble()) : 1.0)); else { blocked++; batch[(int) (i / 20_000)]++; }
                }
                double p = (double) blocked / N, v = 0; for (double b : batch) v += Math.pow(b / 20_000 - p, 2);
                double se = Math.sqrt(v / 99 / 100);                           // batch means: blocked requests come in runs, so they aren't independent
                System.out.printf("load %5.0f, %3d instances, %-11s durations: simulated %.4f%%, Erlang B %.4f%%, %.1f standard errors apart%n",
                        a, n, expo ? "exponential" : "fixed", 100 * p, 100 * erlangB(n, a), Math.abs(p - erlangB(n, a)) / se);
            }
        }
        System.out.println("-- C. a burst of 1,000 requests to a cold function: requests take 100 ms, a cold start 400 ms --");
        System.out.println("arrivals spread over | instances created (start a new one if none idle) | if a request may wait up to 300 ms for a busy one | mean latency, ms (first / second)");
        for (double spread : new double[]{0, 0.1, 1, 10, 100}) {
            double[] at = new double[1_000]; Random q = new Random(62); for (int i = 0; i < at.length; i++) at[i] = q.nextDouble() * spread; Arrays.sort(at);
            double[] s1 = burst(at, 0), s2 = burst(at, 0.3);
            System.out.printf("%17.1f s | %48.0f | %49.0f | %8.0f / %.0f%n", spread, s1[0], s2[0], s1[1] * 1000, s2[1] * 1000);
        }
    }
    static double[] burst(double[] at, double maxWait) {                        // returns {instances, mean latency}; each instance is free at a time; new ones cost 0.4 s before serving
        List<Double> freeAt = new ArrayList<>(); double lat = 0;
        for (double t : at) {
            int best = -1; for (int i = 0; i < freeAt.size(); i++) if (freeAt.get(i) <= t + maxWait && (best < 0 || freeAt.get(i) < freeAt.get(best))) best = i;
            double start = best >= 0 ? Math.max(t, freeAt.get(best)) : t + 0.4;
            if (best >= 0) freeAt.set(best, start + 0.1); else freeAt.add(start + 0.1);
            lat += start + 0.1 - t;
        }
        return new double[]{freeAt.size(), lat / at.length};
    }
}
```

Real output (JDK 21):

```text
-- A. warm instances for a share of requests that find all of them busy (Erlang B; one request per instance) --
offered load (rate x duration) | for 1% cold | for 0.1% cold | extra over the load at 0.1% | per sqrt(load)
                           0.1 |           2 |             3 |                        2.9 |           9.17
                           1.0 |           5 |             6 |                        5.0 |           5.00
                          10.0 |          18 |            21 |                       11.0 |           3.48
                         100.0 |         117 |           128 |                       28.0 |           2.80
                        1000.0 |        1029 |          1072 |                       72.0 |           2.28
-- B. Erlang B against a simulation (seed 6262, 2,000,000 requests, durations exponential and fixed; standard errors from 100 batches) --
load    10,  12 instances, exponential durations: simulated 11.8869%, Erlang B 11.9739%, 2.0 standard errors apart
load    10,  12 instances, fixed       durations: simulated 11.9996%, Erlang B 11.9739%, 0.7 standard errors apart
load    10,  18 instances, exponential durations: simulated 0.7091%, Erlang B 0.7142%, 0.5 standard errors apart
load    10,  18 instances, fixed       durations: simulated 0.7174%, Erlang B 0.7142%, 0.3 standard errors apart
load   100, 115 instances, exponential durations: simulated 1.3847%, Erlang B 1.3575%, 0.9 standard errors apart
load   100, 115 instances, fixed       durations: simulated 1.3342%, Erlang B 1.3575%, 1.1 standard errors apart
-- C. a burst of 1,000 requests to a cold function: requests take 100 ms, a cold start 400 ms --
arrivals spread over | instances created (start a new one if none idle) | if a request may wait up to 300 ms for a busy one | mean latency, ms (first / second)
              0.0 s |                                             1000 |                                              1000 |      500 / 500
              0.1 s |                                             1000 |                                              1000 |      500 / 500
              1.0 s |                                              515 |                                               214 |      306 / 292
             10.0 s |                                               59 |                                                26 |      124 / 122
            100.0 s |                                                6 |                                                 5 |      102 / 102
```

What the numbers say:
- **Economies of scale:** for 0.1% cold, a load of 0.1 needs 3 instances (30 times the load), 1 needs 6, 10 needs 21, 100 needs 128, 1,000 needs 1,072. The extra over the load, divided by √load, fell from 9.17 at a load of 0.1 to 2.28 at 1,000: roughly "load + 2 to 3 √load" for big functions. Pooling many small functions' traffic is what makes a big shared platform cheaper than each user's own servers.
- **Erlang B is insensitive to the duration's distribution:** exponential and fixed durations gave the same blocking (11.89% and 12.00% against 11.97%; 0.71% and 0.72% against 0.71%), within 2.0 standard errors. That insensitivity is a known property of the formula, as I know it, which is why it can size pools without knowing the durations' shape.
- **The formula assumes random arrivals.** Timers and bursts are not random; section 8 and part C deal with those.
- **Bursts multiply instances:** with all 1,000 calls inside 0.1 s, every call found no idle instance (each was busy with its 400 ms start), so 1,000 instances were created and every call took 500 ms. Over 1 s, 515 were created; over 10 s, 59; over 100 s, 6.
- **Waiting a little for a busy instance helps both sides:** allowing a 300 ms wait (shorter than a cold start) cut instances from 515 to 214 over 1 s and from 59 to 26 over 10 s, and the mean latency fell too (292 against 306 ms, 122 against 124 ms), because waiting for an instance that frees in 100 ms beats a 400 ms start. As I know it, platforms that let one instance serve several calls at once (Cloud Run, Knative) get a similar effect.

## 10. Deep dive: scaling, limits and bursts
> **In one line:** limit how fast and how far each function scales, protect the fleet and other tenants, and smooth bursts with queues where callers can wait.
>
> **Picture:** the floor manager refuses to set up 1,000 soup stations in one second, and asks the take-away orders to wait in line.

- **Concurrency limits:** per account (a pool shared by its functions) and per function (reserved). Beyond the limit, synchronous calls get 429 and asynchronous ones wait in the queue. As I know it, Lambda's default account limit is 1,000 concurrent executions, and each function can add about 1,000 instances every 10 seconds; the numbers matter less than that limits exist.
- **Why limit the scale-up rate:** part C's burst created 1,000 instances in 0.1 s; across a fleet, thousands of simultaneous starts compete for code downloads, CPU for runtime start-up, and placement decisions. A token bucket per function (Day 7) on instance creation bounds that.
- **Downstream protection:** a function that scales to 1,000 instances opens 1,000 database connections (backend Day 65's stampede at fleet scale); reserved concurrency doubles as a cap that protects the database.
- **Asynchronous smoothing:** events queue and are drained at the function's concurrency, so a burst becomes a backlog instead of 1,000 cold starts.
- **Provisioned (pre-initialised) instances:** for functions whose callers can't tolerate a cold start, keep a fixed number initialised, sized with section 9's numbers, possibly on a schedule (more at 9 a.m.).

## 11. Deep dive: what a cold start is made of (timed)
> **In one line:** a new JVM took tens of milliseconds to reach `main` and more than ten milliseconds more on its first call, while a warm call took microseconds; start-up flags and class data sharing moved those numbers by a third or more.
>
> **Picture:** setting up a station (unpacking the tools), then cooking the first dish slowly because every ingredient must be found, against a warm cook who does it in seconds.

A cold start has layers: placement and code download (cached code helps), sandbox boot (a microVM in about 125 ms, as I know Firecracker), runtime start (the JVM here), the function's initialisation (frameworks, connection pools), and the slow first calls while classes load and the JIT warms up. `ColdStartBench` measures the runtime layers on this box: it launches a new JVM running a small handler (parse a query string with a regex, sum with a stream, format with `java.time`) and records the time from launch to `main`, the first call, a warm call (the mean of 1,000 calls after 2,000), and launch to exit, as the median of 5 launches per variant. It compares default flags, C1-only compilation (`-XX:TieredStopAtLevel=1`), C1 with the serial collector, and class data sharing turned off (`-Xshare:off`), then times the handler in its own warm JVM.

```java
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

public class ColdStartBench {                                                   // a real cold start: launch a new JVM per "instance", against calling a warm one
    static final Pattern KV = Pattern.compile("(\\w+)=([^&]*)");
    static String handler(String query) {                                       // a small "function": parse a query string, total the numbers, stamp a date
        Map<String, String> m = new TreeMap<>(); Matcher x = KV.matcher(query); while (x.find()) m.put(x.group(1), x.group(2));
        int sum = m.values().stream().filter(v -> v.matches("\\d+")).mapToInt(Integer::parseInt).sum();
        return String.format("%s keys=%d sum=%d", LocalDate.of(2026, 12, 6).plusDays(sum % 7).getDayOfWeek(), m.size(), sum);
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {                                                  // child: one instance
            System.out.println("ready"); System.out.flush();
            long t0 = System.nanoTime(); String r = handler("a=1&b=22&c=x"); long first = System.nanoTime() - t0;
            for (int i = 0; i < 2_000; i++) r = handler("a=" + i + "&b=22&c=x");
            t0 = System.nanoTime(); for (int i = 0; i < 1_000; i++) r = handler("a=" + i + "&b=22&c=x"); long warm = (System.nanoTime() - t0) / 1_000;
            System.out.println(first + " " + warm + " " + r.length()); return;
        }
        String java = System.getProperty("java.home") + "/bin/java", cp = System.getProperty("java.class.path");
        String[][] variants = {{}, {"-XX:TieredStopAtLevel=1"}, {"-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1"}, {"-Xshare:off"}};
        String[] names = {"default flags", "C1 only", "C1 only, serial GC", "class data sharing off"};
        System.out.println("-- 5 launches per variant (after 1 unmeasured launch); medians; the handler parses a query string with a regex, streams and java.time --");
        System.out.println("variant                    | launch to main() ms | first call ms | warm call us | launch to exit ms");
        launch(java, cp, new String[]{});
        for (int v = 0; v < variants.length; v++) {
            double[][] s = new double[4][5];
            for (int k = 0; k < 5; k++) { double[] x = launch(java, cp, variants[v]); for (int j = 0; j < 4; j++) s[j][k] = x[j]; }
            for (double[] a : s) Arrays.sort(a);
            System.out.printf("%-26s | %19.1f | %13.2f | %12.2f | %17.1f%n", names[v], s[0][2], s[1][2], s[2][2], s[3][2]);
        }
        for (int i = 0; i < 20_000; i++) handler("a=" + i + "&b=22&c=x");
        long t0 = System.nanoTime(); for (int i = 0; i < 10_000; i++) handler("a=" + i + "&b=22&c=x");
        System.out.printf("in this warm JVM (no launch): %.2f us a call%n", (System.nanoTime() - t0) / 10_000 / 1000.0);
    }
    static double[] launch(String java, String cp, String[] flags) throws Exception {   // {launch to "ready" ms, first call ms, warm call us, launch to exit ms}
        List<String> cmd = new ArrayList<>(List.of(java)); cmd.addAll(List.of(flags)); cmd.addAll(List.of("-cp", cp, "ColdStartBench", "child"));
        long t0 = System.nanoTime(); Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        String ready = r.readLine(); long tReady = System.nanoTime();
        String[] w = r.readLine().split(" "); p.waitFor(); long tExit = System.nanoTime();
        if (!"ready".equals(ready) || p.exitValue() != 0) throw new IllegalStateException("child failed: " + ready);
        return new double[]{(tReady - t0) / 1e6, Long.parseLong(w[0]) / 1e6, Long.parseLong(w[1]) / 1e3, (tExit - t0) / 1e6};
    }
}
```

Real output (JDK 21):

```text
-- 5 launches per variant (after 1 unmeasured launch); medians; the handler parses a query string with a regex, streams and java.time --
variant                    | launch to main() ms | first call ms | warm call us | launch to exit ms
default flags              |                35.4 |         13.41 |         6.37 |             124.1
C1 only                    |                34.8 |         12.27 |         4.29 |              86.4
C1 only, serial GC         |                31.5 |         14.54 |         4.10 |              86.0
class data sharing off     |                61.4 |         23.16 |         6.81 |             160.6
in this warm JVM (no launch): 4.32 us a call
```

What 7 runs showed:
- **Launch to `main`:** 34.9–44.9 ms with default flags, 34.8–35.8 ms with C1 only, 29.8–34.5 ms with C1 and the serial collector, and 57.9–64.5 ms with class data sharing off. Class data sharing (a memory-mapped archive of pre-parsed JDK classes, on by default) saved 19.6 to 26.0 ms of every start here (the difference per run). A function platform can go further with an application class-data archive or a snapshot.
- **The first call:** 12.76–14.85 ms with default flags, against 2.50–4.32 µs for the same call in a warm JVM, thousands of times slower: loading and initialising the regex, stream and `java.time` classes, interpreted bytecode. With class data sharing off it was 22.41–24.54 ms. This is why user initialisation that "pre-touches" the code path (or a snapshot taken after it) matters as much as the runtime's start.
- **Warm calls in a fresh instance** (5.96–8.40 µs with default flags, after only 2,000 calls) were still slower than in the long-lived JVM (2.50–4.32 µs): a new instance is slow for a while, not just on its first call.
- **Launch to exit** (start, 3,001 calls, shutdown): 119.8–151.0 ms by default, 86.4–90.7 ms with C1 only, 79.2–90.3 ms with C1 and the serial collector. For short-lived instances, C1 compiles sooner and more cheaply, and the serial collector starts fewer threads, as I know them; for long-lived ones, the default's C2 compiler eventually produces faster code. I measured only the short case.
- **Not measured here:** sandbox boot, code download and frameworks (Spring Boot's start-up is typically seconds, as I know it), which usually dominate a real Java cold start; and snapshot restore, which skips most of them.

## 12. Placement, isolation and routing
> **In one line:** pack instances by memory, spread each function's instances across workers and zones, keep code cached where it runs, and route calls to recently used warm instances.
>
> **Picture:** the floor plan: which station goes where, and which cook gets the next order.

- **Placement:** a bin-packing problem on memory (and CPU in proportion to memory, as Lambda allocates it, as I know it), like Day 54: best-fit packs tighter, but spreading a function's instances across workers and zones limits the blast radius of one worker failing. Prefer workers that already have the code or image cached; a missing image can cost seconds.
- **Isolation:** microVMs per function (or per tenant) on a hardened host; no sandbox reused across tenants; memory scrubbed before reuse; CPU limits per sandbox so one noisy function can't starve its neighbours.
- **Routing:** each frontend needs a fast view of idle instances per function version. Sending calls to the most recently used idle instance keeps fewer instances busy, so the others can be reclaimed; spreading evenly keeps all of them warm. A consistent mapping of function to a small set of routers (consistent hashing, Day 24) keeps that state local.
- **Instance reuse hazards:** global state survives between warm calls (good for connection pools, bad for per-request data left in a static field); a function's `/tmp` persists while the instance lives.

## 13. Failures
> **In one line:** every piece of instance state is soft; on failure, retry somewhere else and rebuild the state from workers' reports.
>
> **Picture:** if a station breaks, the order goes to another; if the floor manager forgets, he walks the floor and asks.

- **A worker dies:** its instances are lost; synchronous calls in flight fail (the caller or SDK retries), asynchronous ones are retried from the queue. Placement stops sending new instances there after missed heartbeats.
- **A function times out or crashes:** the invocation fails (504, 502), the instance is destroyed (its state may be corrupt), and async events are retried, then sent to the dead-letter queue.
- **A placement or router node restarts:** it rebuilds the instance table from the workers; calls meanwhile may make extra cold starts, which is acceptable.
- **A zone fails:** frontends and routers in other zones place new instances there; capacity planning must leave headroom for one zone's share (Day 9).
- **Duplicate deliveries:** at-least-once async delivery and retries mean the same event can run twice; functions must be idempotent (Day 17's idempotency keys).
- **A thundering herd of cold starts after a deploy or an outage:** new versions start with no warm instances; roll out gradually (aliases with weights) and pre-provision for hot functions.

## 14. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels on the kitchen's drawers.

- `ProcessBuilder(List<String>)`, `redirectErrorStream`, `start`, `Process.getInputStream`, `waitFor`, `exitValue`: launching and timing child JVMs. `System.getProperty("java.home")` and `"java.class.path"`: the same JDK and class path for the child.
- `BufferedReader`, `InputStreamReader`, `readLine`: reading the child's output line by line.
- `Pattern.compile`, `Matcher.find`, `group`, `String.matches`: the handler's parsing. `TreeMap`, streams (`stream`, `filter`, `mapToInt`, `sum`, `mapToDouble`, `sorted`, `toArray`), `LocalDate.of`, `plusDays`, `getDayOfWeek`, `String.format`.
- `PriorityQueue<Double>` (end times of busy instances in the Erlang simulation), `ArrayList`, `Arrays.sort`, `record`.
- `Random(seed)` with `nextDouble` and `nextInt`; `-Math.log(1 - u) / rate`: an exponential gap, so arrivals are a Poisson process. `Math.exp`, `Math.log` (log-uniform rates), `Math.sqrt`, `Math.pow`, `Math.ceil`; `System.nanoTime`.

## 15. Common mistakes
> **In one line:** the ways a function platform design goes wrong in an interview or in production.
>
> **Picture:** the kitchen's incident book.

- Sizing by calls a second instead of calls × duration (Little's law): 11,574 calls a second is only 1,389 instances at 120 ms.
- One fixed keep-alive for every function: timers every 15 minutes were always cold with 10 minutes.
- Forgetting that idle warm memory, not busy memory, dominates the cost (1% of functions warm ≈ the whole peak load).
- Assuming instances scale up instantly: a burst created 1,000 instances in 0.1 s, each with a 400 ms start.
- No concurrency limit, so one function's spike exhausts the fleet or its database.
- Sharing sandboxes or kernels between tenants without a hardware boundary.
- Heavy work in the handler instead of in initialisation (creating a client per call), or per-request data left in static fields between warm calls.
- Non-idempotent functions behind at-least-once delivery.
- Measuring only the runtime's start: the first call was another 12.76–14.85 ms here, and frameworks add more.

## 16. Every-corner checklist
> **In one line:** questions to answer before calling the design done.
>
> **Picture:** the inspector's list for the kitchen.

- [ ] Calls a second, duration and memory per function: what concurrency (Little's law), at average and at peak?
- [ ] What is a cold start made of here (placement, code download, boot, runtime, user init, first calls), and how long is each?
- [ ] Keep-alive: fixed, or learned per function? What about timers and rarely called functions?
- [ ] Warm pool sizes for hot functions, and for which cold-start target?
- [ ] Concurrency limits per account and function; scale-up rate limit; what a throttled caller gets.
- [ ] Isolation boundary between tenants; resource limits per sandbox.
- [ ] Placement: packing against spreading; code cache locality; zone headroom.
- [ ] Routing to warm instances; where the instance table lives and how it is rebuilt.
- [ ] Async: queue, retries, dead-letter queue, idempotency.
- [ ] Deploys: new versions without a herd of cold starts.
- [ ] Billing and metering: per millisecond, per GB; what the platform pays for (idle, start-up).

## 17. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the kitchen manager explaining the setup.

1. **What is a cold start?** A call that has to wait for a new instance: placement, code fetch, sandbox boot, runtime start, user initialisation, and slow first calls. Here a JVM took 34.9–44.9 ms to reach `main` and 12.76–14.85 ms more for its first call.
2. **How do you reduce cold starts?** Keep instances warm longer or learn when to pre-warm (section 8), pre-provision hot functions, make starts faster (snapshots, class data sharing, lighter runtimes, small packages, cached code), and avoid bursts of starts (limits, queues, waiting briefly for a busy instance).
3. **How long should an idle instance live?** It depends on the function: a per-function histogram of idle times got 0.30% cold against 1.66% for a fixed 10 minutes at 8% more idle memory.
4. **How many instances for a function at 500 calls a second and 200 ms?** A load of 100; for 0.1% cold, Erlang B says 128 (section 9).
5. **Why one call per instance?** Simple isolation of memory and CPU per call and simple billing. Several per instance (Cloud Run) saves instances for I/O-bound code but needs thread-safe code.
6. **Containers or microVMs?** MicroVMs for untrusted multi-tenant code: a kernel per sandbox, at a small cost in boot time and memory.
7. **A spike made 1,000 cold starts. What do you do?** Limit the scale-up rate, queue what can wait, let calls wait briefly for busy instances (515 → 214 instances here), and pre-provision for known peaks.
8. **What does the platform pay for that users don't?** Idle warm instances and start-up work.

## 18. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the kitchen manager.

- **A Java API on functions has a p99 of 3 seconds but a p50 of 20 ms.** Cold starts; measure their share and layers; snapshot restore or class-data archives, lighter frameworks, provisioned instances for the traffic's base.
- **A nightly job fans out 10,000 events at once and the database falls over.** The function scaled to thousands of instances, each with connections; cap its concurrency, use a connection proxy, drain from a queue.
- **The platform's memory bill doubled while traffic didn't change.** Keep-alive got longer or more functions stay warm; check idle GB-hours by policy and function kind.
- **A customer's cron-like function every 15 minutes is always slow.** A fixed 10-minute keep-alive; learn its period and pre-warm (0.0% cold for timers in section 8).
- **A security review asks how tenants are isolated.** MicroVM per sandbox, no reuse across tenants, scrubbed memory, per-sandbox CPU and network limits, minimal host.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has estimates, design questions and six coded problems on function platforms; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-62-practice-problems.md](day-62-practice-problems.md).

- Concurrency = rate × duration; idle warm memory dominates.
- Cold start = placement + code + boot + runtime + init + slow first calls.
- Keep-alive per function (histogram of idle times) beats one fixed window.
- Erlang B for warm pools: load + a few √load.
- Limit scale-up; queue what can wait; wait briefly for a busy instance.
- MicroVMs per tenant; soft instance state; idempotent functions.
