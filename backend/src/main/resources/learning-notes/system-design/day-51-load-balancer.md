# System Design Day 51: A Load Balancer (sizing an L7 tier for 500,000 requests/s by bandwidth, connections and TLS; round robin, random, weighted, least-outstanding and power-of-two-choices on unequal servers; five balancers with stale views; health checks that take 29.7 s or 43 ms to eject a dead server; a flaky check path that ejects a healthy server 182 times an hour; and the real cost of picking a backend from 8 threads)

**Goal:**
- Design the tier that spreads traffic over many servers: the L4/L7 load balancer behind every large site, and the client-side balancing inside service meshes and RPC libraries.
- Know the choices that matter: **where it sits** (DNS, L4, L7, client-side), **how it picks a server** (and what information that needs), **how it notices failures** (active and passive checks), **how it changes servers safely** (draining, slow start), and **how the balancer itself stays up**.
- Ready for: "Design a load balancer", "L4 or L7?", "Round robin or least connections?", "What is power of two choices?", "How do health checks work?", "How do you remove a server without dropping requests?", "How do you make the load balancer highly available?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic and capacities are assumptions. `LbAlgorithms` and `HealthChecks` are simulations with seeded randomness (a model of servers and time, not real servers or a real balancer). No HAProxy, NGINX, Envoy or cloud balancer was run; what I say about them is "as I know it".
- `LbEstimates`, `LbAlgorithms` and `HealthChecks` print the same output every run; each gave the same md5 on 3 runs.
- `LbPickCost` uses real threads; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Fixes I made along the way:** in my first `HealthChecks` the crash happened exactly on a check tick (10,000 ms), which made "check every 1 s, eject after 1 failure" look perfect (0 failed requests). I moved the crash to 10.35 s and recovery to 70.35 s, off the ticks. I also made passive ejection return a server after 5 s out (and eject it again if it still fails), which is how outlier ejection works as I know it; my first version kept it out until it recovered, which no balancer can know.
- **Three things a run showed me:**
  - **Round robin is fine until servers differ.** With 2 of 10 servers at half speed, round robin still sent them 20% of requests against 11.1% of the capacity; their queues grew for the whole run and p99 latency was 29,562.8 ms. With 10 equal servers, round robin's p99 was 53.4 ms. Least-outstanding gave 55.9 ms on the unequal servers.
  - **Least-outstanding with stale information herds.** Five balancers each refreshing their view every 100 ms all sent new requests to whichever server looked emptiest: p99 194.5 ms and a queue of 128. Power of two choices on the same stale views: p99 94.3 ms, longest queue 25.
  - **Counting is what costs, not choosing.** Picking at random took 3.2–3.6 ns from 8 threads; adding the shared per-backend counters that least-outstanding needs took it to 129.2–432.3 ns, the same order as one shared round-robin counter (188.2–224.3 ns). The counting variants swung widely from run to run, as contended atomics do on a shared box.
- Builds on system design [Day 2](day-02-scalability-basics.md) (scaling out), [Day 7](day-07-rate-limiting.md) (rate limits at the edge), [Day 8](day-08-api-design-gateway-auth.md) (API gateway), [Day 9](day-09-observability-reliability.md) (health and SLOs), [Day 33](day-33-content-delivery-network.md) (CDN, anycast), [Day 50](day-50-flash-sale.md) (waiting rooms); low-level design [Day 49](../low-level-design/day-49-consistent-hash-ring.md) (consistent hashing for sticky routing).

---

## 1. The problem
> **In one line:** many clients, many servers, and one place that decides which server answers each request.
>
> **Picture:** a bank with ten counters and a greeter at the door who sends each customer to a counter. A good greeter notices the slow clerk, the closed counter and the queue forming, and never becomes the queue herself.

- **Spread the load** so no server is overloaded while others idle.
- **Hide failures:** a dead server should cost a few requests, not thousands.
- **Change servers without downtime:** deploys, scaling, maintenance.
- **Stay out of the way:** the balancer must not be the bottleneck or the single point of failure.

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the signs in the bank's lobby.

| Term | Meaning |
|---|---|
| L4 balancer | balances TCP/UDP connections by address and port; doesn't read HTTP |
| L7 balancer | terminates HTTP (and usually TLS); routes by host, path, header, cookie |
| Backend / upstream | a server the balancer sends requests to |
| Outstanding requests | requests sent to a backend that haven't finished yet |
| Round robin / weighted | take backends in turn / in turn with more turns for bigger ones |
| Least outstanding (least connections) | send to the backend with the fewest outstanding requests |
| Power of two choices (P2C) | pick two backends at random, send to the less loaded one |
| Active health check | the balancer probes each backend (`GET /health`) on a timer |
| Passive check / outlier ejection | the balancer watches real responses and ejects a backend that keeps failing |
| Fall / rise thresholds | failures in a row to eject, successes in a row to return |
| Connection draining | stop sending new requests to a backend, let current ones finish |
| Slow start | ramp up traffic to a new backend over a short time |
| Sticky sessions | send one client to the same backend each time |
| Anycast / VIP | one IP address served from many places / a virtual IP that can move between machines |

## 3. Step 1: requirements
> **In one line:** spread evenly, survive failures, change servers safely, add almost no latency.
>
> **Picture:** the greeter's job description.

**Functional:**
- Accept client connections (HTTP/1.1, HTTP/2, gRPC), terminate TLS, route by host and path to pools of backends.
- Choose a backend per request; retry idempotent requests on another backend when one fails.
- Health-check backends; drain and add them without dropping requests.

**Non-functional (assumed):**
- 500,000 requests/s at peak; 2,000,000 open client connections.
- Added latency under 1 ms at p99 inside the balancer.
- 99.99% availability for the tier; no single balancer node is critical.

**Out of scope:** WAF rules, bot detection and caching (CDN, Day 33), authentication (gateway, Day 8).

## 4. Step 2: estimates
> **In one line:** bandwidth decides the node count here; TLS handshakes decide it if keep-alive is off.
>
> **Picture:** counting customers, doors and pens before opening the bank.

```java
public class LbEstimates {                                                      // sizing the load-balancer tier; every input is an assumption
    public static void main(String[] args) {
        long rps = 500_000, reqKB = 2, respKB = 20, conns = 2_000_000, newConnPerSec = 50_000;
        double nicGbps = 25, nicUse = 0.6, tlsMsPerHandshake = 1.0; int cores = 32; double tlsCoreShare = 0.5;
        long connPerNode = 500_000, connMemKB = 10;
        double gbps = rps * (reqKB + respKB) * 8 / 1e6;                         // KB -> Gbit: x 8 / 1e6
        System.out.printf("traffic: %,d req/s x %d KB in + %d KB out = %.0f Gbit/s through the balancers%n", rps, reqKB, respKB, gbps);
        int byBw = (int) Math.ceil(gbps / (nicGbps * nicUse));
        System.out.printf("by bandwidth: %.0f Gbit/s NICs used to %.0f%% -> %d nodes%n", nicGbps, nicUse * 100, byBw);
        int byConn = (int) Math.ceil((double) conns / connPerNode);
        System.out.printf("by connections: %,d open connections, %,d per node -> %d nodes; memory %,d GB in total at %d KB each%n", conns, connPerNode, byConn, conns * connMemKB / 1_000_000, connMemKB);
        double tlsCores = newConnPerSec * tlsMsPerHandshake / 1000;
        int byTls = (int) Math.ceil(tlsCores / (cores * tlsCoreShare));
        System.out.printf("by TLS: %,d new connections/s x %.1f ms of CPU = %.0f cores; %d cores per node with %.0f%% for TLS -> %d nodes%n", newConnPerSec, tlsMsPerHandshake, tlsCores, cores, tlsCoreShare * 100, byTls);
        int need = Math.max(byBw, Math.max(byConn, byTls));
        System.out.printf("so %d nodes carry the peak; with 2 spare for a failure and a deploy: %d nodes, %,d req/s each at peak%n", need, need + 2, rps / need);
        System.out.printf("if a node dies, its %,d connections reconnect: %,d new TLS handshakes spread over the others%n", conns / (need + 2), conns / (need + 2));
        System.out.printf("keep-alive matters: without it every request is a new connection, %,d handshakes/s = %.0f cores of TLS%n", rps, rps * tlsMsPerHandshake / 1000);
    }
}
```

Real output (JDK 21):

```text
traffic: 500,000 req/s x 2 KB in + 20 KB out = 88 Gbit/s through the balancers
by bandwidth: 25 Gbit/s NICs used to 60% -> 6 nodes
by connections: 2,000,000 open connections, 500,000 per node -> 4 nodes; memory 20 GB in total at 10 KB each
by TLS: 50,000 new connections/s x 1.0 ms of CPU = 50 cores; 32 cores per node with 50% for TLS -> 4 nodes
so 6 nodes carry the peak; with 2 spare for a failure and a deploy: 8 nodes, 83,333 req/s each at peak
if a node dies, its 250,000 connections reconnect: 250,000 new TLS handshakes spread over the others
keep-alive matters: without it every request is a new connection, 500,000 handshakes/s = 500 cores of TLS
```

- **Bandwidth binds first:** 88 Gbit/s needs 6 nodes with 25 Gbit/s NICs used to 60%; connections and TLS would need 4 each.
- **Spare capacity is part of the design:** 8 nodes, so one can fail during a deploy.
- **A failed node's clients reconnect:** 250,000 TLS handshakes land on the others at once; the TLS budget must have room for it (or clients must back off with jitter).
- **Keep-alive is worth 450 cores:** without connection reuse every request is a handshake, 500,000 a second.

## 5. Step 3: the API (configuration)
> **In one line:** a balancer's "API" is its routing configuration and its health contract with backends.
>
> **Picture:** the greeter's rule book and the light above each counter.

```text
listener  :443 TLS (certs per host, HTTP/2 + HTTP/1.1)
route     host=api.example.com path=/orders/*  -> pool orders   (timeout 2 s, retry idempotent once)
route     host=api.example.com path=/*         -> pool web
pool      orders: algorithm=least_outstanding | p2c, slow_start=30 s, drain=30 s
health    GET /health every 5 s, timeout 1 s, fall 3, rise 2; outlier: 5 x 5xx in a row -> eject 30 s
backend   registers/deregisters through service discovery (or an API call)
```

- **The `/health` endpoint** answers "can I take traffic?", not "is the process alive?": it fails when the instance is draining or a hard dependency is down, and it is cheap.

## 6. Step 4: the data model
> **In one line:** a small, fast-changing view of backends and their state on every balancer node.
>
> **Picture:** the greeter's clipboard: counters, open or closed, queue length.

| State | Where | Note |
|---|---|---|
| backend list per pool (address, weight, zone) | from service discovery, pushed to every node | eventually consistent across nodes |
| health per backend (up/down, fails/passes in a row) | each node, from its own checks | nodes may disagree for a few seconds |
| outstanding requests per backend | each node, in memory | each node only knows its own traffic |
| connection table (client ↔ backend) | each node (L4) | lost if the node dies, unless shared |
| sticky-session map | a cookie, or a hash of the client | no shared table needed |

## 7. Step 5: the high-level design
> **In one line:** DNS or anycast to a group of L4 machines, L7 proxies behind them, backends behind those; client-side balancing inside the data centre.
>
> **Picture:** several doors into the bank, a greeter at each, ten counters behind them.

```text
clients --DNS (several IPs) / anycast--> L4 balancers (ECMP, consistent hashing of flows)
                                              |
                                              v
                                   L7 proxies (TLS, HTTP routing, retries, health checks)
                                              |
                     +------------------------+------------------------+
                     v                        v                        v
               pool: orders              pool: web                pool: search
          (least outstanding / P2C)
inside the data centre: service A --client-side P2C over discovery list--> service B
```

1. DNS returns several balancer IPs (or one anycast IP); routers spread flows over L4 machines with ECMP.
2. L4 machines hash each connection to an L7 proxy, consistently, so a proxy change moves few connections.
3. The L7 proxy terminates TLS, picks a pool by host and path, picks a backend, and forwards over a pooled keep-alive connection.
4. Health checks and outlier ejection keep the backend list current; discovery adds and removes backends.

### A dry run with 4 backends, one of them slow

| Request | Outstanding (A, B, C, D) before | Round robin | P2C picks two | P2C sends to |
|---|---|---|---|---|
| 1 | 0, 0, 0, 0 | A | B, D | B |
| 2 | 0, 1, 0, 0 | B | A, B | A |
| 3 | 1, 1, 0, 0 | C | C, D (D is slow, still 0) | C |
| 4 | 1, 1, 1, 0 | D | A, D | D |
| 5 | 1, 1, 1, 1 (A, B, C finished; D still busy) → 0, 0, 0, 1 | A | B, D | B |
| 6 | 0, 1, 0, 1 | B | D, C | C |

(The two random picks per request are made up for the example; ties go to the first one picked.) Round robin keeps giving D its turn whatever its backlog; P2C sends work to D only when D is no busier than the other one picked.

## 8. Deep dive: picking a backend
> **In one line:** use what you know about load; on unequal servers, round robin and random overload the slow ones.
>
> **Picture:** a greeter who counts heads in each queue, against one who just points at the next counter in turn.

`LbAlgorithms`: 10 servers with 4 workers each, two of them half speed; work per request is exponential with a 10 ms mean; 200,000 requests (about 69 s of traffic at 80%).

```java
import java.util.*;

public class LbAlgorithms {                                                     // a seeded simulation, not real servers
    static final int SERVERS = 10, WORKERS = 4, REQUESTS = 200_000;
    static double[] SPEED = {1, 1, 1, 1, 1, 1, 1, 1, 0.5, 0.5};                // two servers are half as fast
    static final double MEAN_WORK_MS = 10;
    interface Picker { int pick(int[] outstanding, int[] view, Random r); }
    static int rr = 0, wrr = 0;
    static int[] WEIGHTED = buildWeighted();
    static int[] buildWeighted() { List<Integer> l = new ArrayList<>(); for (int i = 0; i < SERVERS; i++) for (int k = 0; k < (SPEED[i] == 1 ? 2 : 1); k++) l.add(i); return l.stream().mapToInt(x -> x).toArray(); }
    static int least(int[] v, Random r) { int best = 0; for (int i = 1; i < SERVERS; i++) if (v[i] < v[best]) best = i; return best; }
    static int p2c(int[] v, Random r) { int a = r.nextInt(SERVERS), b = r.nextInt(SERVERS - 1); if (b >= a) b++; return v[a] <= v[b] ? a : b; }

    static String run(String name, Picker p, double load, double staleMs, int balancers) {
        Random arrivals = new Random(51), work = new Random(52), choice = new Random(53);
        double capacityPerMs = 0; for (double s : SPEED) capacityPerMs += WORKERS * s / MEAN_WORK_MS;
        double lambda = load * capacityPerMs;                                   // arrivals per ms
        int[] busy = new int[SERVERS], outstanding = new int[SERVERS]; List<ArrayDeque<double[]>> q = new ArrayList<>();
        for (int i = 0; i < SERVERS; i++) q.add(new ArrayDeque<>());
        int[][] views = new int[balancers][SERVERS]; double[] nextRefresh = new double[balancers];
        for (int b = 0; b < balancers; b++) nextRefresh[b] = staleMs * b / balancers;   // the balancers refresh at different moments
        PriorityQueue<double[]> done = new PriorityQueue<>(Comparator.comparingDouble(x -> x[0]));   // {finish, server, arrival}
        double[] lat = new double[REQUESTS]; int nLat = 0; int maxQ = 0; long[] served = new long[SERVERS]; rr = 0; wrr = 0;
        double t = 0;
        for (int i = 0; i < REQUESTS; i++) {
            t += -Math.log(1 - arrivals.nextDouble()) / lambda;
            double w = -Math.log(1 - work.nextDouble()) * MEAN_WORK_MS;
            while (!done.isEmpty() && done.peek()[0] <= t) {
                double[] d = done.poll(); int s = (int) d[1]; lat[nLat++] = d[0] - d[2]; outstanding[s]--;
                if (q.get(s).isEmpty()) busy[s]--; else { double[] nx = q.get(s).poll(); done.add(new double[]{d[0] + nx[1] / SPEED[s], s, nx[0]}); }
            }
            int lb = i % balancers;                                             // requests are spread over the balancers
            int[] view;
            if (staleMs <= 0) view = outstanding;
            else { while (t >= nextRefresh[lb]) { views[lb] = outstanding.clone(); nextRefresh[lb] += staleMs; } view = views[lb]; }
            int s = p.pick(outstanding, view, choice);
            outstanding[s]++; served[s]++;
            if (busy[s] < WORKERS) { busy[s]++; done.add(new double[]{t + w / SPEED[s], s, t}); }
            else { q.get(s).add(new double[]{t, w}); maxQ = Math.max(maxQ, q.get(s).size()); }
        }
        while (!done.isEmpty()) {
            double[] d = done.poll(); int s = (int) d[1]; lat[nLat++] = d[0] - d[2];
            if (!q.get(s).isEmpty()) { double[] nx = q.get(s).poll(); done.add(new double[]{d[0] + nx[1] / SPEED[s], s, nx[0]}); }
        }
        Arrays.sort(lat);
        double slowShare = (served[8] + served[9]) * 100.0 / REQUESTS;
        return String.format("  %-36s p50 %6.1f ms  p99 %7.1f ms  max %7.1f ms  longest queue %5d  servers 9+10 got %4.1f%%",
            name, lat[REQUESTS / 2], lat[(int) (REQUESTS * 0.99)], lat[REQUESTS - 1], maxQ, slowShare);
    }
    public static void main(String[] args) {
        System.out.printf("10 servers x 4 workers (2 of them half speed), work ~ exponential, mean 10 ms; 200,000 requests at 80%% of total capacity (about %.0f s of traffic)%n", REQUESTS / (0.8 * 3.6) / 1000);
        Picker roundRobin = (o, v, r) -> rr++ % SERVERS, random = (o, v, r) -> r.nextInt(SERVERS),
               weighted = (o, v, r) -> WEIGHTED[wrr++ % WEIGHTED.length], leastConn = (o, v, r) -> least(v, r), twoChoices = (o, v, r) -> p2c(v, r);
        System.out.println("one balancer that sees every server's outstanding requests exactly:");
        System.out.println(run("round robin", roundRobin, 0.8, 0, 1));
        System.out.println(run("random", random, 0.8, 0, 1));
        System.out.println(run("weighted round robin (2:1 by speed)", weighted, 0.8, 0, 1));
        System.out.println(run("least outstanding requests", leastConn, 0.8, 0, 1));
        System.out.println(run("power of two choices", twoChoices, 0.8, 0, 1));
        System.out.println("5 balancers, each with a view of the counts refreshed every 100 ms:");
        System.out.println(run("least outstanding (stale view)", leastConn, 0.8, 100, 5));
        System.out.println(run("power of two choices (stale view)", twoChoices, 0.8, 100, 5));
        System.out.println("the same at 95% of capacity:");
        System.out.println(run("round robin", roundRobin, 0.95, 0, 1));
        System.out.println(run("weighted round robin (2:1 by speed)", weighted, 0.95, 0, 1));
        System.out.println(run("least outstanding requests", leastConn, 0.95, 0, 1));
        System.out.println(run("power of two choices", twoChoices, 0.95, 0, 1));
        SPEED = new double[]{1, 1, 1, 1, 1, 1, 1, 1, 1, 1}; WEIGHTED = buildWeighted();
        System.out.println("all 10 servers at full speed, 80% of capacity:");
        System.out.println(run("round robin", roundRobin, 0.8, 0, 1));
        System.out.println(run("random", random, 0.8, 0, 1));
        System.out.println(run("least outstanding requests", leastConn, 0.8, 0, 1));
        System.out.println(run("power of two choices", twoChoices, 0.8, 0, 1));
    }
}
```

Real output (JDK 21):

```text
10 servers x 4 workers (2 of them half speed), work ~ exponential, mean 10 ms; 200,000 requests at 80% of total capacity (about 69 s of traffic)
one balancer that sees every server's outstanding requests exactly:
  round robin                          p50   11.9 ms  p99 29562.8 ms  max 31872.2 ms  longest queue  6309  servers 9+10 got 20.0%
  random                               p50   14.9 ms  p99 29269.0 ms  max 31190.7 ms  longest queue  6111  servers 9+10 got 20.0%
  weighted round robin (2:1 by speed)  p50   11.1 ms  p99    66.2 ms  max   242.2 ms  longest queue    22  servers 9+10 got 11.1%
  least outstanding requests           p50    7.7 ms  p99    55.9 ms  max   209.5 ms  longest queue     3  servers 9+10 got 10.4%
  power of two choices                 p50    9.0 ms  p99    61.5 ms  max   218.8 ms  longest queue     7  servers 9+10 got 12.8%
5 balancers, each with a view of the counts refreshed every 100 ms:
  least outstanding (stale view)       p50   29.7 ms  p99   194.5 ms  max   384.0 ms  longest queue   128  servers 9+10 got 10.2%
  power of two choices (stale view)    p50   14.1 ms  p99    94.3 ms  max   267.8 ms  longest queue    25  servers 9+10 got 12.8%
the same at 95% of capacity:
  round robin                          p50   16.8 ms  p99 39908.0 ms  max 42813.0 ms  longest queue  8521  servers 9+10 got 20.0%
  weighted round robin (2:1 by speed)  p50   29.4 ms  p99   148.2 ms  max   283.1 ms  longest queue    74  servers 9+10 got 11.1%
  least outstanding requests           p50   11.8 ms  p99    64.7 ms  max   211.5 ms  longest queue    12  servers 9+10 got 10.8%
  power of two choices                 p50   15.6 ms  p99    78.3 ms  max   216.1 ms  longest queue    15  servers 9+10 got 11.5%
all 10 servers at full speed, 80% of capacity:
  round robin                          p50   10.3 ms  p99    53.4 ms  max   134.9 ms  longest queue    21  servers 9+10 got 20.0%
  random                               p50   13.8 ms  p99    70.8 ms  max   170.3 ms  longest queue    39  servers 9+10 got 20.0%
  least outstanding requests           p50    7.3 ms  p99    46.3 ms  max   123.1 ms  longest queue     3  servers 9+10 got 17.9%
  power of two choices                 p50    8.1 ms  p99    47.6 ms  max   123.1 ms  longest queue     6  servers 9+10 got 20.0%
```

| 80% load, unequal servers | p50 | p99 | Longest queue |
|---|---|---|---|
| round robin | 11.9 ms | 29,562.8 ms | 6,309 |
| random | 14.9 ms | 29,269.0 ms | 6,111 |
| weighted round robin (2:1) | 11.1 ms | 66.2 ms | 22 |
| least outstanding | 7.7 ms | 55.9 ms | 3 |
| power of two choices | 9.0 ms | 61.5 ms | 7 |

- **Round robin and random ignore capacity:** the two slow servers got 20.0% of requests and could serve 11.1%, so they ran at about 144% and their queues grew for 69 s. A real server would time out, fall over, or be ejected; in the model, the queue just grows.
- **Weights fix it only if they are right:** 2:1 matched the speeds exactly here. In production, speed changes with noisy neighbours, garbage collection and cache warmth; weights don't follow.
- **Least outstanding adapts by itself:** slow servers finish later, so they hold more outstanding requests and get fewer new ones (10.4%). It needs a count per backend and full information.
- **P2C is nearly as good with far less information:** 61.5 ms p99, looking at only two counts per request.
- **At 95% load** the gaps widen: round robin 39,908.0 ms p99, weighted 148.2 ms, least outstanding 64.7 ms, P2C 78.3 ms.
- **With equal servers** round robin is fine (53.4 ms p99); least outstanding still trims the tail (46.3 ms) because requests vary in size.

## 9. Deep dive: many balancers and stale information
> **In one line:** "send to the least loaded" goes wrong when several balancers act on the same old numbers; random choices among two spread the herd.
>
> **Picture:** five greeters each glancing at the queues every few seconds; all of them send the next customers to the counter that was empty at their last glance.

| 5 balancers, view refreshed every 100 ms | p50 | p99 | Longest queue |
|---|---|---|---|
| least outstanding (stale) | 29.7 ms | 194.5 ms | 128 |
| power of two choices (stale) | 14.1 ms | 94.3 ms | 25 |
| least outstanding (exact, one balancer) | 7.7 ms | 55.9 ms | 3 |

- **Herding:** every balancer sends everything to the same "emptiest" server until its next refresh, so that server's queue jumps to 128.
- **P2C degrades gracefully:** two random picks spread requests even when the counts are old, as I know the theory predicts. Many proxies and gRPC clients use P2C by default for this reason, as I know them.
- **In practice** each L7 node only knows its own outstanding counts (its share of traffic), which is a partial, not stale, view; P2C on local counts works well, and some systems add backend-reported load (as in "least request with server load reports").

## 10. Deep dive: health checks and outlier ejection
> **In one line:** active checks find a dead server in interval × fall seconds; passive ejection finds it in a few failed requests; thresholds stop a flaky path from flapping.
>
> **Picture:** the greeter knocks on each counter every few seconds; she also notices when the last five customers came back from one counter angry.

`HealthChecks`: 10 servers, 1,000 requests/s round robin; server 3 crashes at 10.35 s and recovers at 70.35 s.

```java
import java.util.*;

public class HealthChecks {                                                     // a seeded simulation in 1 ms steps
    static final int SERVERS = 10, RATE = 1_000; static final long CRASH = 10_350, RECOVER = 70_350;                                // requests per second, round robin over servers in rotation

    // a server crashes at 10.35 s (every request and check to it fails) and comes back at 70.35 s, off the check ticks
    static String crash(String name, int intervalMs, int fall, int rise, int passiveErrors) {
        boolean[] inRotation = new boolean[SERVERS]; Arrays.fill(inRotation, true);
        int[] failsInRow = new int[SERVERS], okInRow = new int[SERVERS], reqErrInRow = new int[SERVERS];
        long failed = 0, ejectedAt = -1, backAt = -1, ejectedUntil = -1; int rr = 0, ejections = 0;
        for (long ms = 0; ms < 120_000; ms++) {
            boolean down = ms >= CRASH && ms < RECOVER;
            if (intervalMs > 0 && ms % intervalMs == 0)                         // active check of every server, ejected ones too
                for (int s = 0; s < SERVERS; s++) {
                    boolean ok = !(s == 3 && down);
                    if (ok) { okInRow[s]++; failsInRow[s] = 0; } else { failsInRow[s]++; okInRow[s] = 0; }
                    if (inRotation[s] && failsInRow[s] >= fall) { inRotation[s] = false; if (s == 3) { ejections++; if (ejectedAt < 0) ejectedAt = ms; } }
                    if (!inRotation[s] && okInRow[s] >= rise) { inRotation[s] = true; reqErrInRow[s] = 0; if (s == 3 && ms >= RECOVER && backAt < 0) backAt = ms; }
                }
            if (passiveErrors > 0 && intervalMs <= 0 && !inRotation[3] && ms >= ejectedUntil) {   // passive only: try the server again after 5 s out
                inRotation[3] = true; reqErrInRow[3] = 0; if (ms >= RECOVER && backAt < 0) backAt = ms; }
            if (ms % (1000 / RATE) == 0) {
                int s; int tries = 0; do { s = rr++ % SERVERS; } while (!inRotation[s] && ++tries < SERVERS);
                if (s == 3 && down) {
                    failed++;
                    if (passiveErrors > 0 && ++reqErrInRow[3] >= passiveErrors && inRotation[3]) { inRotation[3] = false; ejections++; ejectedUntil = ms + 5_000; if (ejectedAt < 0) ejectedAt = ms; }
                } else reqErrInRow[s] = 0;
            }
        }
        return String.format("  %-48s failed %,6d   first ejected %s after the crash (%d ejection%s)   back %s after recovery",
            name, failed, ejectedAt < 0 ? "  never" : String.format("%,6d ms", ejectedAt - CRASH), ejections, ejections == 1 ? "" : "s", backAt < 0 ? "never" : String.format("%,6d ms", backAt - RECOVER));
    }

    // a healthy server whose checks fail 5% of the time at random (a lossy network path)
    static String flaky(String name, int intervalMs, int fall, int rise) {
        Random r = new Random(5151); boolean in = true; int failsInRow = 0, okInRow = 0, ejections = 0; long outMs = 0;
        for (long ms = 0; ms < 3_600_000; ms += intervalMs) {
            boolean ok = r.nextDouble() >= 0.05;
            if (ok) { okInRow++; failsInRow = 0; } else { failsInRow++; okInRow = 0; }
            if (in && failsInRow >= fall) { in = false; ejections++; }
            else if (!in && okInRow >= rise) in = true;
            if (!in) outMs += intervalMs;
        }
        return String.format("  %-48s ejected %,4d times in an hour, out of rotation %5.2f%% of the time", name, ejections, outMs * 100.0 / 3_600_000);
    }

    public static void main(String[] args) {
        System.out.println("10 servers, 1,000 requests/s round robin; server 3 crashes at 10.35 s and recovers at 70.35 s");
        System.out.println(crash("no health checks", 0, 0, 0, 0));
        System.out.println(crash("active: every 10 s, 3 fails, 2 passes back", 10_000, 3, 2, 0));
        System.out.println(crash("active: every 5 s, 3 fails, 2 passes back", 5_000, 3, 2, 0));
        System.out.println(crash("active: every 1 s, 3 fails, 2 passes back", 1_000, 3, 2, 0));
        System.out.println(crash("active: every 1 s, 1 fail, 1 pass", 1_000, 1, 1, 0));
        System.out.println(crash("passive: eject for 5 s after 5 errors in a row", 0, 0, 0, 5));
        System.out.println(crash("passive 5 errors + active every 5 s (3/2)", 5_000, 3, 2, 5));
        System.out.println("a healthy server whose checks fail 5% of the time at random, over one hour:");
        System.out.println(flaky("every 1 s, eject after 1 fail, 1 pass back", 1_000, 1, 1));
        System.out.println(flaky("every 1 s, eject after 3 fails, 2 passes back", 1_000, 3, 2));
        System.out.println(flaky("every 5 s, eject after 3 fails, 2 passes back", 5_000, 3, 2));
    }
}
```

Real output (JDK 21):

```text
10 servers, 1,000 requests/s round robin; server 3 crashes at 10.35 s and recovers at 70.35 s
  no health checks                                 failed  6,000   first ejected   never after the crash (0 ejections)   back never after recovery
  active: every 10 s, 3 fails, 2 passes back       failed  2,965   first ejected 29,650 ms after the crash (1 ejection)   back 19,650 ms after recovery
  active: every 5 s, 3 fails, 2 passes back        failed  1,465   first ejected 14,650 ms after the crash (1 ejection)   back  9,650 ms after recovery
  active: every 1 s, 3 fails, 2 passes back        failed    265   first ejected  2,650 ms after the crash (1 ejection)   back  1,650 ms after recovery
  active: every 1 s, 1 fail, 1 pass                failed     65   first ejected    650 ms after the crash (1 ejection)   back    650 ms after recovery
  passive: eject for 5 s after 5 errors in a row   failed     60   first ejected     43 ms after the crash (12 ejections)   back    538 ms after recovery
  passive 5 errors + active every 5 s (3/2)        failed      5   first ejected     43 ms after the crash (1 ejection)   back  9,650 ms after recovery
a healthy server whose checks fail 5% of the time at random, over one hour:
  every 1 s, eject after 1 fail, 1 pass back       ejected  182 times in an hour, out of rotation  5.33% of the time
  every 1 s, eject after 3 fails, 2 passes back    ejected    0 times in an hour, out of rotation  0.00% of the time
  every 5 s, eject after 3 fails, 2 passes back    ejected    0 times in an hour, out of rotation  0.00% of the time
```

| Server 3 down for 60 s | Failed requests | Ejected after | Back after recovery |
|---|---|---|---|
| no checks | 6,000 | never | – |
| active every 10 s, 3 fails / 2 passes | 2,965 | 29,650 ms | 19,650 ms |
| active every 5 s, 3 / 2 | 1,465 | 14,650 ms | 9,650 ms |
| active every 1 s, 3 / 2 | 265 | 2,650 ms | 1,650 ms |
| active every 1 s, 1 / 1 | 65 | 650 ms | 650 ms |
| passive: 5 errors in a row → out for 5 s | 60 (12 ejections) | 43 ms | 538 ms |
| passive + active every 5 s (3 / 2) | 5 | 43 ms | 9,650 ms |

- **Active detection time ≈ interval × fall:** 10 s × 3 cost 2,965 failed requests.
- **Passive ejection is fast** (5 failed requests), because real traffic is the probe. Alone, it has to retry the server to find out it's back: 5 more failures every 5 s, 60 in all.
- **Both together:** passive takes it out within 5 requests, active checks bring it back once it really passes (2 in a row).
- **Tight thresholds flap:** a healthy server whose checks failed 5% of the time (a lossy path) was ejected 182 times an hour with "1 fail" and out of rotation 5.33% of the time; with "3 fails, 2 passes" it was never ejected.
- **Don't eject everyone:** if most backends fail checks at once, the problem is likely the checks or a shared dependency; balancers have a "panic" threshold that keeps sending to all backends, as I know Envoy does, rather than to none.

## 11. Deep dive: the cost of choosing (timed)
> **In one line:** the choice itself is nanoseconds; shared counters updated from many threads cost hundreds.
>
> **Picture:** one tally board that all the greeters must walk to and update.

`LbPickCost`: 8 threads each pick 2,000,000 times among 100 backends; for the counting variants each pick also increments and decrements that backend's outstanding count (a request starting and ending). Ranges over 7 runs:

```java
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class LbPickCost {                                                       // the cost of choosing a backend, 8 threads at once
    static final int BACKENDS = 100, THREADS = 8, PICKS = 2_000_000;
    interface Pick { int pick(); }
    static final AtomicInteger rr = new AtomicInteger();
    static final AtomicIntegerArray outstanding = new AtomicIntegerArray(BACKENDS);
    static long timeIt(Pick p, boolean track) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1);
        Future<?>[] fs = new Future<?>[THREADS]; long[] sink = new long[THREADS * 16];
        for (int t = 0; t < THREADS; t++) {
            final int id = t;
            fs[t] = pool.submit(() -> {
                go.await(); long s = 0;
                for (int i = 0; i < PICKS; i++) {
                    int b = p.pick(); s += b;
                    if (track) { outstanding.incrementAndGet(b); outstanding.decrementAndGet(b); }   // the request starts and ends
                }
                sink[id * 16] = s; return null;
            });
        }
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> f : fs) f.get(); long ns = System.nanoTime() - t0; pool.shutdown();
        return ns;
    }
    static int p2c() {
        ThreadLocalRandom r = ThreadLocalRandom.current(); int a = r.nextInt(BACKENDS), b = r.nextInt(BACKENDS - 1); if (b >= a) b++;
        return outstanding.get(a) <= outstanding.get(b) ? a : b;
    }
    static int leastScan() { int best = 0, bv = outstanding.get(0); for (int i = 1; i < BACKENDS; i++) { int v = outstanding.get(i); if (v < bv) { bv = v; best = i; } } return best; }
    public static void main(String[] args) throws Exception {
        Pick rnd = () -> ThreadLocalRandom.current().nextInt(BACKENDS);
        Pick[] picks = {() -> Math.floorMod(rr.getAndIncrement(), BACKENDS), rnd, rnd, LbPickCost::p2c, LbPickCost::leastScan};
        String[] names = {"round robin (one shared AtomicInteger)", "random (ThreadLocalRandom)", "random + counting outstanding requests", "power of two choices + counts", "least outstanding: scan 100 counts"};
        boolean[] track = {false, false, true, true, true};
        for (int w = 0; w < 2; w++) for (int i = 0; i < 5; i++) timeIt(picks[i], track[i]);   // warm-up
        System.out.printf("%d threads x %,d picks over %d backends (best of 3 after warm-up); time per pick per thread:%n", THREADS, PICKS, BACKENDS);
        for (int i = 0; i < 5; i++) {
            long best = Long.MAX_VALUE; for (int k = 0; k < 3; k++) best = Math.min(best, timeIt(picks[i], track[i]));
            System.out.printf("  %-40s %6.1f ns%n", names[i], best / (double) PICKS);
        }
    }
}
```

Real output (JDK 21):

```text
8 threads x 2,000,000 picks over 100 backends (best of 3 after warm-up); time per pick per thread:
  round robin (one shared AtomicInteger)    188.2 ns
  random (ThreadLocalRandom)                  3.3 ns
  random + counting outstanding requests    152.4 ns
  power of two choices + counts             320.1 ns
  least outstanding: scan 100 counts        937.3 ns
```

| 8 threads, 100 backends | Time per pick |
|---|---|
| round robin (one shared `AtomicInteger`) | 188.2–224.3 ns |
| random (`ThreadLocalRandom`) | 3.2–3.6 ns |
| random + counting outstanding requests | 129.2–432.3 ns |
| power of two choices + counts | 292.2–850.5 ns |
| least outstanding: scan 100 counts | 869.5–1,416.1 ns |

- **Shared counters are the cost:** all threads write the same few cache lines (100 counters fit in about 7 lines), so each update waits for the line to move between cores. One shared round-robin counter costs the same for the same reason.
- **Scanning all 100 counts** reads every line other threads keep changing: 869.5–1,416.1 ns.
- **Still small:** even the slowest is about a microsecond (869.5–1,416.1 ns), against requests that take milliseconds. Real proxies keep counts per worker thread or per core and spread the load across connections, as I know them.

## 12. Changing backends safely
> **In one line:** drain before removing, warm up before full traffic, and retry only what is safe.
>
> **Picture:** closing a counter by letting its queue finish; opening a new one with a trainee who gets fewer customers at first.

- **Draining:** mark the backend as draining (health check fails, or deregister); the balancer stops new requests; in-flight requests finish within a drain timeout (30 s); then the process stops. For HTTP/2 and gRPC, the server sends GOAWAY so clients move their streams, as I know it.
- **Slow start:** a new backend gets a rising share over 30–60 s, so cold caches and JIT warm-up don't meet full load. Least outstanding without slow start sends a flood to the new, empty server.
- **Retries:** retry idempotent requests once on a *different* backend, with a retry budget (say 10% extra traffic at most), so a sick pool isn't hit by a retry storm (Day 50).
- **Timeouts:** per route, shorter than the client's; a hung backend must not hold the balancer's connections.

## 13. Sticky sessions and consistent hashing
> **In one line:** stick only when you must, and use hashing so a backend change moves few clients.
>
> **Picture:** returning customers who must see the same clerk because their papers are on her desk.

- **Prefer stateless backends:** session state in a shared store (Redis) means any backend can serve any request.
- **When stickiness is needed** (local caches, WebSockets, in-memory game state): a cookie naming the backend, or consistent hashing of a key (user id) over the backends (LLD Day 49), so removing one backend only moves its own clients.
- **Stickiness fights balancing:** a heavy client pins one backend; bounded-load consistent hashing caps each backend's share, as I know it.

## 14. Keeping the balancer itself up
> **In one line:** many balancer nodes, no shared state on the request path, and a way to move traffic off a node fast.
>
> **Picture:** several greeters, any of whom can be sent home without closing the bank.

- **Several L7 nodes behind L4**, L4 behind ECMP or anycast: losing a node moves its flows to the others (clients reconnect).
- **Active-passive pairs with a floating VIP** (VRRP/keepalived, as I know it) for smaller setups: the standby takes the IP within seconds.
- **DNS** gives several addresses; low TTLs let you pull a region, but clients cache DNS longer than you'd like.
- **Configuration pushed, not pulled per request**; if the control plane dies, nodes keep serving their last good configuration.
- **Capacity for a node failure** (section 4): 8 nodes where 6 suffice.

## 15. Failures
> **In one line:** every failure should cost a few requests, not an outage.
>
> **Picture:** the bank's rules for a broken counter, a sick greeter and a power cut.

- **A backend dies:** passive ejection within a few requests; active checks bring it back. Retries move idempotent requests.
- **A backend is slow, not dead:** least outstanding and P2C send it less; outlier detection on latency can eject it.
- **Every backend fails checks:** suspect the checks or a dependency; panic mode keeps serving; page someone.
- **A balancer node dies:** its connections reset; clients reconnect to others (handshake burst, section 4).
- **Service discovery is wrong or down:** keep the last good list; never empty a pool because discovery returned nothing.
- **A bad config push:** canary it on one node; keep the previous version to roll back.

## 16. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `PriorityQueue<double[]>` with `Comparator.comparingDouble` | the earliest finishing request first | the event simulation |
| `ArrayDeque` | a FIFO queue per server | waiting requests |
| `Random(seed)` and `-Math.log(1 - u) / λ` | repeatable random numbers; exponential gaps and work | arrivals and service times |
| `AtomicInteger.getAndIncrement` | one shared, thread-safe counter | round robin |
| `ThreadLocalRandom.current()` | a random generator per thread, no sharing | random and P2C picks |
| `AtomicIntegerArray` | an array of atomic ints | outstanding counts per backend |
| `ExecutorService`, `CountDownLatch`, `Future.get` | thread pool, start gate, wait for all | the timed picks |
| `Math.floorMod` | a remainder that is never negative | round robin after the counter overflows |

## 17. Common mistakes
> **In one line:** the slips that overload servers or the balancer.
>
> **Picture:** the warning signs at the greeter's desk.

- **Round robin on unequal servers:** p99 29,562.8 ms in the model.
- **Least connections across many balancers with old numbers:** herding, p99 194.5 ms against 94.3 ms for P2C.
- **Health checks every 10 s with 3 failures to eject:** about 30 s of errors per crash.
- **"1 failure ejects" on a lossy path:** 182 ejections an hour of a healthy server.
- **`/health` that only says "the process is up":** traffic goes to an instance whose database is gone.
- **No draining:** deploys cut in-flight requests.
- **No slow start with least outstanding:** a new, cold server gets flooded.
- **Retries without a budget:** a failing pool gets double the traffic.
- **No keep-alive between balancer and backends:** a TLS or TCP handshake per request.
- **One balancer node:** the thing that was supposed to remove single points of failure is one.

## 18. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Numbers: requests/s, bandwidth, open connections, new connections/s, nodes + spare.
- [ ] Layers: DNS/anycast, L4, L7, client-side; where TLS ends.
- [ ] Algorithm: least outstanding or P2C (weighted if sizes differ); why not round robin.
- [ ] Health: active (interval, timeout, fall, rise), passive ejection, panic threshold.
- [ ] Changes: draining, slow start, connection reuse, timeouts, retry budget.
- [ ] Stickiness only if needed; consistent hashing if so.
- [ ] The balancer's own availability: many nodes, VIP/anycast, config fallback.
- [ ] Observability: per-backend latency, errors, outstanding, ejections; balancer CPU and connections.

## 19. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **L4 or L7?** L4 is fast and protocol-agnostic (connections only); L7 reads HTTP, so it can route by path, retry, terminate TLS and balance per request. Large sites use L4 in front of L7.
2. **Round robin or least connections?** Least outstanding (or P2C) when servers or requests differ; round robin only for equal servers and similar requests. The model: 29,562.8 ms against 55.9 ms p99 on unequal servers.
3. **What is power of two choices?** Pick two backends at random and use the less loaded; nearly as good as least-loaded with far less information, and robust to stale counts (94.3 ms against 194.5 ms p99).
4. **How do health checks work?** Probe `/health` every few seconds; eject after N failures in a row, return after M successes; add passive ejection on real errors for speed.
5. **How fast is a dead server removed?** About interval × fall with active checks (29.7 s for 10 s × 3), a few requests with passive ejection (43 ms here).
6. **How do you deploy without errors?** Drain (stop new requests, finish old ones), then stop; add new instances with slow start.
7. **How do you make the balancer highly available?** Several nodes, anycast or ECMP or a floating VIP, no shared request-path state, spare capacity for a node loss.
8. **Sticky sessions?** Avoid with stateless backends; if needed, a cookie or consistent hashing, with load bounds.
9. **Client-side or server-side balancing?** Client-side (a library with a discovery list) avoids a hop and suits service-to-service calls; server-side suits the internet edge and clients you don't control.
10. **What does the balancer need to know per backend?** Health, weight and its own outstanding count; ideally latency or backend-reported load.
11. **How do you avoid retry storms?** Retry only idempotent requests, once, on another backend, within a budget.
12. **Is the choice expensive?** No: a few ns to choose (3.2–3.6 ns), hundreds of ns to about a microsecond when shared counters are updated from 8 threads, against milliseconds per request.

## 20. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Two servers on older hardware time out under load."** Round robin gives them equal shares; switch to least outstanding or P2C, or weight them.
2. **"Every deploy causes a spike of 502s."** No draining or the health check doesn't fail during shutdown; add a pre-stop step that fails the check and waits for the drain timeout.
3. **"New instances get hammered right after scale-out."** Least outstanding sends them everything; add slow start.
4. **"A server is up and down every few minutes in the balancer."** Flapping from a 1-failure threshold or a too-short timeout; use 3/2 thresholds and a sensible timeout.
5. **"All backends were ejected and the site went down."** A shared dependency made every `/health` fail; use panic thresholds and make `/health` reflect only what the instance can fix.
6. **"Latency doubled after adding a second balancer region with least-connections."** Herding on stale views; use P2C.
7. **"One customer's traffic overloads one backend."** Sticky hashing on customer id; add bounded load or remove stickiness.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- L4 (connections) in front of L7 (HTTP, TLS, retries); client-side inside.
- Least outstanding or P2C; round robin only for equal servers.
- Many balancers or stale data: P2C.
- Active checks (interval × fall) + passive ejection; 3/2 thresholds; panic mode.
- Drain, slow start, keep-alive, timeouts, retry budget.
- Many balancer nodes; spare capacity; config fallback.
