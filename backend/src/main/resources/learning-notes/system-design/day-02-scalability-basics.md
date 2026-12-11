# System Design Day 2: Scalability basics (vertical vs horizontal scaling, why adding servers stops helping, stateless services and sessions, load balancers L4/L7, balancing algorithms simulated in Java, smooth weighted round robin, power of two choices, health checks and draining, sticky sessions and rehashing, autoscaling)

**Goal:**
- Explain the two ways to handle more load (a bigger machine or more machines), when each is right, and why adding machines eventually stops helping.
- Make services **stateless** so any server can handle any request, and know where the state goes instead.
- Explain what a load balancer does, the difference between layer 4 and layer 7, and how it finds and removes dead servers.
- Compare balancing algorithms (round robin, weighted, least connections, random, power of two choices, hashing) with real numbers from a simulation, not opinions.
- Explain autoscaling, and why it needs headroom.

**How this was verified, honestly:**
- No load balancer, cloud account or container platform is installed on this machine, and nothing was downloaded. Every mechanism here is **simulated in plain Java** and run with JDK 21; each program's real output is pasted under it. Simulations use `java.util.Random` with a fixed seed, so they print the same numbers every run.
- Product facts were read from public documentation on 4 Dec 2026: the nginx `ngx_http_upstream_module` page (weighted round robin is the default; `max_fails` defaults to 1 and `fail_timeout` to 10 s; `ip_hash` hashes the first three octets of an IPv4 address; `random two` picks two servers and then the one with fewer active connections) and the AWS Application Load Balancer guide (health-check defaults: every 30 s, 5 s timeout, 5 successes to become healthy, 2 failures to become unhealthy; if every target is unhealthy the load balancer "fails open" and sends to all; deregistration delay 300 s by default; routing algorithms round robin, least outstanding requests and weighted random).
- Configuration for real products is shown as `// not run` or in text blocks and was not executed.

---

## 1. Simple explanation
> **In one line:** when one server can't keep up, you either buy a bigger server or add more servers and put a load balancer in front to share the work.
>
> **Picture:** a bakery with a growing queue: hire a faster baker (bigger server) or open more counters with someone at the door pointing each customer to a free counter (more servers and a load balancer).

**Scalability** means the system can handle more load (more users, more data, more requests) by adding resources, without being redesigned. There are two directions:
- **Vertical scaling (scale up):** a bigger machine: more CPU cores, more memory, faster disks. Simple (no code changes), but there's a largest machine you can buy, it gets very expensive near the top, and it's still one machine that can fail.
- **Horizontal scaling (scale out):** more machines doing the same job. Nearly unlimited and survives one machine dying, but you need a **load balancer** to spread requests, and the servers must not keep important data only in their own memory (they must be **stateless**).

Most real systems do both: a few big database machines (hard to split) and many small, identical, stateless web servers (easy to clone).

## 2. Key definitions
> **In one line:** the words for scaling and load balancing, each in plain language.
>
> **Picture:** the labels on a control panel, before you touch any switch.

| Term | Meaning in plain words |
|---|---|
| Vertical scaling (scale up) | Make one machine bigger. |
| Horizontal scaling (scale out) | Add more machines that do the same job. |
| Stateless service | Keeps no client data between requests in its own memory; any server can serve any request. |
| Stateful service | Remembers something between requests (a session, a cache, a database's data); requests must reach the server that has it. |
| Session | Data about a logged-in user kept between requests (user id, cart). |
| Load balancer (LB) | Sits in front of servers and passes each request to one of them. |
| Layer 4 (L4) LB | Balances TCP/UDP connections by IP and port, without reading the request. Fast, simple. |
| Layer 7 (L7) LB | Reads the HTTP request (path, headers, cookies) and can route by them, terminate TLS, retry, and add headers. |
| Health check | A regular test request from the LB to each server; failing servers stop getting traffic. |
| Draining (deregistration delay) | When a server is being removed, the LB stops sending new requests but lets in-flight ones finish. |
| Sticky session (session affinity) | The LB keeps sending one client to the same server (by cookie or IP hash). |
| Autoscaling | Automatically adding or removing servers as load changes. |
| Single point of failure (SPOF) | One component whose failure takes the whole system down. |
| Throughput | Requests completed per second. |
| Tail latency | The slowest requests (p99, p99.9); what unlucky users feel. |

## 3. Vertical vs horizontal scaling
> **In one line:** scale up first because it's simple, scale out when you hit the biggest machine, need to survive failures, or need to grow without limit.
>
> **Picture:** one huge lorry vs a fleet of vans: the lorry is easier to manage, but if it breaks down nothing gets delivered, and you can't buy a lorry twice the size of the biggest one.

| | Vertical (scale up) | Horizontal (scale out) |
|---|---|---|
| How | Bigger CPU, more RAM, faster disk | More machines + a load balancer |
| Code changes | None | Services must be stateless; data must be shared or split |
| Limit | The biggest machine on sale | Practically none for stateless parts; data layers need sharding |
| Cost curve | Rises steeply near the top end | Roughly linear: twice the machines, twice the cost |
| Failure | One machine = single point of failure | One machine dies, the others carry on |
| Downtime to grow | Often a restart onto the bigger machine | Add machines while running |
| Good for | Databases early on, anything hard to split | Web and API servers, workers, caches |

**Why adding servers stops helping.** Doubling servers rarely doubles throughput, because servers share things: a database, a lock, a cache, a network link. Neil Gunther's **Universal Scalability Law** gives a simple model: with N servers, relative throughput is

`C(N) = N / (1 + α(N − 1) + βN(N − 1))`

where **α (contention)** is the share of work that waits in line for something shared (one database primary, a global lock) and **β (coherency)** is the cost of servers keeping each other in sync (cache invalidations, gossip, cross-node coordination), which grows with every *pair* of servers.

```java
public class Usl {                                                              // Universal Scalability Law: throughput vs servers
    static double c(int n, double alpha, double beta) {                         // relative throughput with n servers
        return n / (1 + alpha * (n - 1) + beta * n * (n - 1));                  // the USL formula
    }                                                                           // end c

    public static void main(String[] args) {                                    // compare three systems
        int[] ns = {1, 2, 4, 8, 16, 32, 64, 128};                               // server counts
        System.out.println("   N | perfect | alpha=0.05 | alpha=0.05, beta=0.001"); // header
        for (int n : ns) {                                                      // each size
            System.out.printf("%4d | %7d | %10.1f | %21.1f%n", n, n, c(n, 0.05, 0), c(n, 0.05, 0.001)); // the three curves
        }                                                                       // end sizes
        int best = 1;                                                           // where the third curve peaks
        for (int n = 1; n <= 1000; n++) if (c(n, 0.05, 0.001) > c(best, 0.05, 0.001)) best = n; // search
        System.out.printf("with beta=0.001 throughput peaks at N=%d (%.1fx) and then falls%n", best, c(best, 0.05, 0.001)); // the peak
        System.out.printf("with alpha=0.05 only, the ceiling is 1/alpha = %.0fx however many servers%n", 1 / 0.05); // the limit
    }                                                                           // end main
}                                                                               // end class
```

```text
   N | perfect | alpha=0.05 | alpha=0.05, beta=0.001
   1 |       1 |        1.0 |                   1.0
   2 |       2 |        1.9 |                   1.9
   4 |       4 |        3.5 |                   3.4
   8 |       8 |        5.9 |                   5.7
  16 |      16 |        9.1 |                   8.0
  32 |      32 |       12.5 |                   9.0
  64 |      64 |       15.4 |                   7.8
 128 |     128 |       17.4 |                   5.4
with beta=0.001 throughput peaks at N=31 (9.0x) and then falls
with alpha=0.05 only, the ceiling is 1/alpha = 20x however many servers
```

What to take from it:
- **Contention (α) puts a ceiling on growth:** with 5% of the work waiting for one shared thing, you can never go beyond 20× one server. In real systems, that shared thing is usually the database primary. That's why scaling the web tier is easy and scaling the data tier is the real work (Day 4).
- **Coherency (β) makes it worse than flat:** past a point, more servers *reduce* throughput, because they spend their time coordinating. Designs that need every node to talk to every node don't scale.
- **The fix is to remove sharing,** not to add servers: cache reads, split data so servers don't share one primary (sharding), avoid global locks, and make services independent.

## 4. Stateless services and where the state goes
> **In one line:** a stateless server keeps nothing about a client between requests, so any server can take any request; the state moves to a shared store (a database, a cache, or the client itself).
>
> **Picture:** a bank where your account lives in the central computer, so any counter can serve you, instead of each cashier keeping a private notebook.

If a server keeps sessions in its own memory, the load balancer must send each user back to the same server. Without that, the user logs in on server A and looks logged out on server B. The simulation shows it with round robin over two servers.

```java
import java.util.*;                                                             // maps and lists

public class Sessions {                                                         // in-memory sessions vs a shared store
    interface Store { void put(String sid, String user); String get(String sid); } // where a server keeps sessions

    static String run(String title, List<Store> perServer) {                    // log in, then make 4 more requests
        int[] next = {0};                                                       // round-robin pointer
        StringBuilder log = new StringBuilder(title + ": ");                    // what the user sees
        for (int req = 0; req < 5; req++) {                                     // 5 requests from one user
            int server = next[0]++ % perServer.size();                          // round robin picks the server
            Store s = perServer.get(server);                                    // that server's session store
            if (req == 0) { s.put("sid-42", "asha"); log.append("login@").append((char) ('A' + server)); } // first request logs in
            else log.append(" | ").append((char) ('A' + server)).append(s.get("sid-42") == null ? ":LOGGED OUT" : ":ok"); // later requests read the session
        }                                                                       // end requests
        return log.toString();                                                  // the user's experience
    }                                                                           // end run

    static Store memory() {                                                     // a store inside one server's memory
        Map<String, String> m = new HashMap<>();                                // private to this server
        return new Store() { public void put(String k, String v) { m.put(k, v); } public String get(String k) { return m.get(k); } }; // plain map
    }                                                                           // end memory

    public static void main(String[] args) {                                    // compare the two setups
        System.out.println(run("in-memory sessions", List.of(memory(), memory()))); // each server has its own map
        Store shared = memory();                                                // one store, like Redis, used by both
        System.out.println(run("shared store      ", List.of(shared, shared))); // both servers see the same sessions
    }                                                                           // end main
}                                                                               // end class
```

```text
in-memory sessions: login@A | B:LOGGED OUT | A:ok | B:LOGGED OUT | A:ok
shared store      : login@A | B:ok | A:ok | B:ok | A:ok
```

**Dry run of the session test:**

| Request | Round robin picks | In-memory: that server's own map | Shared store |
|---|---|---|---|
| 1 | A | login: A's map gets sid-42 | login: the shared map gets sid-42 |
| 2 | B | B's map is empty → LOGGED OUT | found → ok |
| 3 | A | A's map has it → ok | found → ok |
| 4 | B | empty → LOGGED OUT | found → ok |
| 5 | A | ok | ok |

**Where state can go** (each removes it from the web servers):

| Option | How | Gains | Costs |
|---|---|---|---|
| Shared session store | Sessions in Redis or Memcached, keyed by session id in a cookie | Any server works; sessions survive server restarts | One more system to run; ~0.5 ms per lookup |
| Database | Sessions in a table | Durable, no new system | Slower, adds load to the database |
| Client-side token | A signed token (JWT, or a signed cookie) carries the user id and claims | No lookup at all; scales trivially | Hard to revoke before expiry; token size on every request (Day 8) |
| Sticky sessions | The LB pins a user to one server (cookie or IP hash) | No code change | Uneven load; the user loses the session when that server dies; scaling in/out moves users |

**Rule:** make web and API servers stateless; keep state in systems built for it (databases, caches, object storage, queues). Sticky sessions are a stopgap, not a design.

What else counts as state, and must not live only on one server:
- **Uploaded files** written to local disk (put them in object storage).
- **In-memory caches** that must be consistent across servers (fine as a pure speed-up; never as the only copy).
- **Scheduled jobs** that should run once (with 10 servers they run 10 times unless you add a lock; Day 19).
- **WebSocket connections** (inherently tied to a server; route messages to whichever server holds the connection, Day 12).

## 5. Load balancers: what they do and where they sit
> **In one line:** a load balancer gives clients one address, spreads their requests over healthy servers, and hides servers being added, removed or dying.
>
> **Picture:** the host at a restaurant door who seats each group at a free table and skips the tables being cleaned.

What a load balancer does:
- **One stable address** (a DNS name or IP) in front of many servers that come and go.
- **Spreads load** using an algorithm (section 6).
- **Health checks:** stops sending to servers that fail checks (section 9).
- **Draining:** lets in-flight requests finish when a server is removed (deploys, scale-in).
- **TLS termination (L7):** decrypts HTTPS once at the LB, so servers get plain HTTP on the private network (or re-encrypts if required).
- **Routing (L7):** `/api/*` to the API fleet, `/images/*` to another, by host name, header or cookie; canary releases by percentage.
- **Protection:** connection limits, timeouts, sometimes rate limiting and a web application firewall.

**Layer 4 vs layer 7:**

| | L4 (transport) | L7 (application) |
|---|---|---|
| Looks at | IP addresses and ports | The HTTP request: path, host, headers, cookies |
| Balances | TCP connections (all requests on one connection go to one server) | Individual requests (even on one connection, with HTTP/2) |
| Can do | Very high throughput, any TCP/UDP protocol, preserves client IP | TLS termination, path routing, retries, header rewriting, sticky cookies, gRPC per-call balancing |
| Cost | Cheapest, lowest latency | More CPU per request |
| Examples | AWS Network Load Balancer, a Linux IPVS director | AWS Application Load Balancer, nginx, Envoy, HAProxy in HTTP mode |

**A trap with L4 and long-lived connections:** gRPC and HTTP/2 send many requests over one TCP connection. An L4 balancer picks a server per *connection*, so one busy client can pin all its requests to one server. Use an L7 balancer (or client-side balancing) for gRPC.

**Where load balancers sit:**

```text
users --DNS (GeoDNS: nearest region)--> region A          region B
                                          |                  |
                                  global/edge LB or CDN   (same layout)
                                          |
                               L7 LB (pair, active-active)
                              /        |        \
                        API server  API server  API server  (stateless, autoscaled)
                              \        |        /
                          internal LB or service mesh --> other services
```

**Isn't the load balancer itself a single point of failure?** Yes, unless it's redundant. Options: a pair of LBs sharing a **virtual IP** (one active, one standby that takes over the IP if the first dies, using a protocol such as VRRP), several active LBs behind DNS with multiple addresses, or a managed cloud LB that is redundant inside the provider. DNS itself can spread users over regions, but DNS answers are cached by clients for their TTL, so it reacts slowly (minutes).

## 6. Balancing algorithms, simulated
> **In one line:** round robin is fair only when servers and requests are alike; algorithms that look at current load (least connections, power of two choices) protect you from slow servers and uneven requests.
>
> **Picture:** supermarket tills: sending shoppers to tills in turn ignores that one cashier is slow and one shopper has a full trolley; joining the shortest queue doesn't.

| Algorithm | How it picks | Good when | Weak when |
|---|---|---|---|
| Round robin | Next server in turn | Identical servers, similar requests | One slow server or heavy requests: it keeps getting its share |
| Weighted round robin | In turn, in proportion to weights | Known capacity differences (big and small machines) | Weights are static; a server that becomes slow still gets its share |
| Random | Uniformly at random | Simple, stateless, many LBs at once | Same as round robin, plus random clumps |
| Least connections (least outstanding requests) | Server with the fewest in-flight requests | Requests of varying length, slow servers | Needs the LB to track counts; many independent LBs see only their own |
| Power of two choices | Pick two at random, send to the less loaded | Nearly as good as least connections with little state; works with many LBs | Slightly worse than full least connections |
| Least response time | Lowest recent latency (and connections) | Mixed hardware | Latency signals lag; can herd onto a server that just got fast |
| Hash (IP hash, consistent hash) | Hash of a key picks the server | Affinity: the same user or key on the same server (caches, sticky sessions) | Hot keys overload one server; adding servers moves keys (section 10) |

The simulation below sends 200,000 requests to 4 servers. Three servers handle 100 requests per second; one is an older machine at half speed (50 per second). Total capacity is 350 per second and requests arrive at 280 per second (80% of capacity). Service times and arrival gaps are random (exponential), like real traffic. Each server works on one request at a time, first come first served.

```java
import java.util.*;                                                             // Random, ArrayDeque, Arrays

public class LbSim {                                                            // compare balancing algorithms on a fleet with one slow server
    static final double[] SPEED = {1.0, 1.0, 1.0, 0.5};                         // relative speeds: server 3 is half speed

    static String simulate(String algo, long seed) {                            // run one algorithm and summarise latency
        Random rnd = new Random(seed);                                          // same traffic for every algorithm
        int n = SPEED.length, total = 200_000, rr = 0;                          // servers, requests, round-robin pointer
        double t = 0, arrivalRate = 280, meanService = 0.010;                   // clock (s), requests/s, 10 ms at speed 1
        double[] lastDone = new double[n];                                      // when each server finishes its queue
        List<ArrayDeque<Double>> open = new ArrayList<>();                      // completion times of in-flight requests
        for (int i = 0; i < n; i++) open.add(new ArrayDeque<>());               // one queue per server
        double[] lat = new double[total];                                       // each request's latency
        int[] sent = new int[n];                                                // requests per server
        for (int r = 0; r < total; r++) {                                       // each arriving request
            t += -Math.log(1 - rnd.nextDouble()) / arrivalRate;                 // next arrival (exponential gap)
            double work = -Math.log(1 - rnd.nextDouble()) * meanService;        // its work at speed 1
            for (ArrayDeque<Double> q : open) while (!q.isEmpty() && q.peekFirst() <= t) q.pollFirst(); // drop finished requests
            int pick = switch (algo) {                                          // choose a server
                case "round robin" -> rr++ % n;                                 // in turn
                case "random" -> rnd.nextInt(n);                                // uniformly
                case "least connections" -> {                                   // fewest in flight, lowest index on ties
                    int best = 0;                                               // start with server 0
                    for (int i = 1; i < n; i++) if (open.get(i).size() < open.get(best).size()) best = i; // compare counts
                    yield best;                                                 // the least busy
                }                                                               // end least connections
                default -> {                                                    // power of two choices
                    int a = rnd.nextInt(n), b = rnd.nextInt(n - 1);             // two different random servers
                    if (b >= a) b++;                                            // skip a
                    yield open.get(b).size() < open.get(a).size() ? b : a;      // the less busy of the two
                }                                                               // end two choices
            };                                                                  // end switch
            double start = Math.max(t, lastDone[pick]);                         // wait for the server's queue
            lastDone[pick] = start + work / SPEED[pick];                        // slower server takes longer
            open.get(pick).addLast(lastDone[pick]);                             // now in flight
            lat[r] = lastDone[pick] - t; sent[pick]++;                          // latency and count
        }                                                                       // end requests
        Arrays.sort(lat);                                                       // for percentiles
        double sum = 0; for (double x : lat) sum += x;                          // for the mean
        return String.format("%-18s mean %7.1f ms  p99 %8.1f ms  share to slow server %4.1f%%", algo, 1000 * sum / total, 1000 * lat[(int) Math.ceil(0.99 * total) - 1], 100.0 * sent[3] / total); // summary
    }                                                                           // end simulate

    public static void main(String[] args) {                                    // same seed for a fair comparison
        for (String a : new String[]{"round robin", "random", "least connections", "two choices"}) System.out.println(simulate(a, 7)); // four algorithms
    }                                                                           // end main
}                                                                               // end class
```

```text
round robin        mean 35886.6 ms  p99 279147.7 ms  share to slow server 25.0%
random             mean 36031.2 ms  p99 272669.7 ms  share to slow server 25.0%
least connections  mean    22.0 ms  p99    104.1 ms  share to slow server 13.7%
two choices        mean    29.4 ms  p99    144.4 ms  share to slow server 16.3%
```

**Reading the result:**
- **Round robin and random send 25% of requests to the slow server.** It can only handle 50 of the 70 per second it receives, so its queue grows for the whole run: the mean latency is about 36 seconds and p99 over 4 minutes, and it would keep climbing the longer the run. The fleet as a whole has spare capacity, but the algorithm can't see it.
- **Least connections and two choices notice the queue** and send the slow server only what it can handle (13.7% and 16.3% of requests, close to its 50 ÷ 350 ≈ 14% share of the capacity). The mean stays at 22–29 ms and p99 near 100–150 ms.
- **Two choices is almost as good as least connections** while looking at only two servers per request. That matters when there are many load balancers (each sees only its own connections) or thousands of servers.
- In real life a server doesn't need to be old to be slow: garbage-collection pauses, a noisy neighbour on the same host, a cold cache after a deploy or one heavy request all have the same effect. That's why load-aware algorithms are the safer default for APIs with uneven requests.

## 7. Weighted round robin, the smooth way
> **In one line:** nginx's weighted round robin gives each server a share proportional to its weight and spreads the picks evenly, instead of sending a server all its turns in a row.
>
> **Picture:** dealing cards to players by size of appetite, one card at a time, so the hungriest player gets most cards but never five in a row.

With weights 5, 1 and 1, a naive scheme sends `a a a a a b c`: five in a row to `a`, a burst, while `b` and `c` sit idle. nginx's "smooth weighted round robin" spreads them out. Each round: add every server's weight to its *current* score, pick the highest score, then subtract the total weight from the winner.

```java
public class SmoothWrr {                                                        // nginx-style smooth weighted round robin
    public static void main(String[] args) {                                    // weights a=5, b=1, c=1
        String[] name = {"a", "b", "c"};                                        // servers
        int[] weight = {5, 1, 1}, current = new int[3];                         // fixed weights, running scores
        int total = 5 + 1 + 1;                                                  // sum of weights
        StringBuilder order = new StringBuilder();                              // the picks
        System.out.println("round | scores after adding weights | pick | scores after subtracting " + total); // dry-run header
        for (int round = 1; round <= 7; round++) {                              // one full cycle
            for (int i = 0; i < 3; i++) current[i] += weight[i];                // everyone gains their weight
            int best = 0;                                                       // highest score, first on ties
            for (int i = 1; i < 3; i++) if (current[i] > current[best]) best = i; // find it
            String before = java.util.Arrays.toString(current);                 // for the table
            current[best] -= total;                                             // the winner pays the total
            System.out.printf("%5d | %-27s | %4s | %s%n", round, before, name[best], java.util.Arrays.toString(current)); // one row
            order.append(name[best]);                                           // record the pick
        }                                                                       // end rounds
        System.out.println("order: " + order + " (a gets 5 of 7; b and c sit between a's turns)"); // the result
    }                                                                           // end main
}                                                                               // end class
```

```text
round | scores after adding weights | pick | scores after subtracting 7
    1 | [5, 1, 1]                   |    a | [-2, 1, 1]
    2 | [3, 2, 2]                   |    a | [-4, 2, 2]
    3 | [1, 3, 3]                   |    b | [1, -4, 3]
    4 | [6, -3, 4]                  |    a | [-1, -3, 4]
    5 | [4, -2, 5]                  |    c | [4, -2, -2]
    6 | [9, -1, -1]                 |    a | [2, -1, -1]
    7 | [7, 0, 0]                   |    a | [0, 0, 0]
order: aabacaa (a gets 5 of 7; b and c sit between a's turns)
```

**Why it works:** the scores always add up to zero after each round (everyone gains a total of 7, the winner loses 7), so a server that was just picked drops far behind and has to climb back up. Over one cycle of 7 rounds, each server is picked exactly as many times as its weight, and the picks are spread as evenly as possible.

## 8. The power of two choices
> **In one line:** picking the less loaded of two random servers makes the busiest server dramatically less busy than picking one at random, at almost no cost.
>
> **Picture:** at a food court, glancing at just two queues and joining the shorter one beats joining a random queue, and you don't need to check every queue.

This is a classic result about throwing balls into bins: with one random choice, the fullest bin ends up well above average; with the better of two random choices, the fullest bin is barely above average. The program throws 100,000 requests at 1,000 servers (100 each on average).

```java
import java.util.*;                                                             // Random

public class TwoChoices {                                                       // balls into bins: one choice vs two
    static int maxLoad(int bins, int balls, int choices, long seed) {           // throw and report the fullest bin
        Random rnd = new Random(seed);                                          // fixed seed
        int[] load = new int[bins];                                             // requests per server
        for (int b = 0; b < balls; b++) {                                       // each request
            int best = rnd.nextInt(bins);                                       // first random choice
            for (int c = 1; c < choices; c++) { int other = rnd.nextInt(bins); if (load[other] < load[best]) best = other; } // compare more choices
            load[best]++;                                                       // place it
        }                                                                       // end requests
        return Arrays.stream(load).max().getAsInt();                            // the busiest server
    }                                                                           // end maxLoad

    public static void main(String[] args) {                                    // 1,000 servers, 100,000 requests
        for (int k = 1; k <= 3; k++) System.out.printf("%d choice(s): busiest server got %d (average 100)%n", k, maxLoad(1_000, 100_000, k, 42)); // compare
    }                                                                           // end main
}                                                                               // end class
```

```text
1 choice(s): busiest server got 136 (average 100)
2 choice(s): busiest server got 102 (average 100)
3 choice(s): busiest server got 101 (average 100)
```

**Dry run of two choices** on 4 servers whose in-flight counts start at [3, 0, 5, 1]:

| Request | Two random servers | Their loads | Pick (less loaded) | Loads after |
|---|---|---|---|---|
| 1 | s2, s0 | 5, 3 | s0 | [4, 0, 5, 1] |
| 2 | s1, s3 | 0, 1 | s1 | [4, 1, 5, 1] |
| 3 | s2, s3 | 5, 1 | s3 | [4, 1, 5, 2] |
| 4 | s0, s2 | 4, 5 | s0 | [5, 1, 5, 2] |

The busiest server (s2) was drawn twice but never picked, because it always lost the comparison. With one random choice it would have received both of those requests.

The jump from one choice to two is huge; from two to three is small. That's why "random two, then least connections" is a built-in nginx option (`random two least_conn`), and why many service meshes use it.

## 9. Health checks, failing open, and draining
> **In one line:** the LB probes every server on a timer, removes it after a few failures in a row, adds it back after several successes in a row, and lets in-flight requests finish when a server is removed on purpose.
>
> **Picture:** a team captain who benches a player after two bad games in a row, but wants five good practice sessions before playing them again.

**Active health checks:** the LB sends a request (say `GET /health`) to each server every *interval*; no answer within the *timeout*, or the wrong status code, counts as a failure. AWS's Application Load Balancer defaults are an interval of 30 s, a timeout of 5 s, **2 consecutive failures** to mark a target unhealthy and **5 consecutive successes** to mark it healthy again. The asymmetry is deliberate: remove quickly, return cautiously, so a flapping server doesn't keep coming back.

```java
public class HealthCheck {                                                      // consecutive-count health state machine
    public static void main(String[] args) {                                    // ALB defaults: 30 s interval, 2 down, 5 up
        int interval = 30, downAfter = 2, upAfter = 5;                          // settings
        boolean[] results = {true, true, false, true, false, false, false, true, true, true, true, true, true}; // each check's result
        boolean healthy = true; int fails = 0, oks = 0;                         // state and streaks
        System.out.println("time | check | fail streak | ok streak | state");  // dry-run header
        for (int i = 0; i < results.length; i++) {                              // one check per interval
            if (results[i]) { oks++; fails = 0; } else { fails++; oks = 0; }    // update the streaks
            String change = "";                                                 // note transitions
            if (healthy && fails >= downAfter) { healthy = false; change = "  <- removed from rotation"; } // two failures in a row
            if (!healthy && oks >= upAfter) { healthy = true; change = "  <- back in rotation"; } // five successes in a row
            System.out.printf("%3ds | %-5s | %11d | %9d | %s%s%n", i * interval, results[i] ? "ok" : "FAIL", fails, oks, healthy ? "healthy" : "unhealthy", change); // one row
        }                                                                       // end checks
        int worst = interval + (downAfter - 1) * interval + 5;                  // dies just after a check: wait for the next, then one more, plus the timeout
        System.out.printf("worst-case time to notice a dead server: about %d s; time to return after recovery: at least %d s%n", worst, (upAfter - 1) * interval); // the cost of the thresholds
    }                                                                           // end main
}                                                                               // end class
```

```text
time | check | fail streak | ok streak | state
  0s | ok    |           0 |         1 | healthy
 30s | ok    |           0 |         2 | healthy
 60s | FAIL  |           1 |         0 | healthy
 90s | ok    |           0 |         1 | healthy
120s | FAIL  |           1 |         0 | healthy
150s | FAIL  |           2 |         0 | unhealthy  <- removed from rotation
180s | FAIL  |           3 |         0 | unhealthy
210s | ok    |           0 |         1 | unhealthy
240s | ok    |           0 |         2 | unhealthy
270s | ok    |           0 |         3 | unhealthy
300s | ok    |           0 |         4 | unhealthy
330s | ok    |           0 |         5 | healthy  <- back in rotation
360s | ok    |           0 |         6 | healthy
worst-case time to notice a dead server: about 65 s; time to return after recovery: at least 120 s
```

What the dry run shows:
- The single failure at 60 s doesn't remove the server (the streak resets at 90 s). Two in a row (120 s and 150 s) do.
- It comes back only at 330 s, after five successes in a row.
- **Up to about 65 seconds pass before a dead server is noticed.** Requests sent to it in that window fail. Shorter intervals notice sooner but cost more probe traffic; that's why LBs also use **passive health checks**: watching real requests. nginx, for example, marks a server unavailable after `max_fails` failed requests (default 1) within `fail_timeout` (default 10 s), for `fail_timeout` seconds. Combined with retrying the failed request on another server (safe only for idempotent requests), users barely notice.

**What `/health` should check:**
- **Liveness ("am I running?")**: cheap, no dependencies. Used to restart a stuck process.
- **Readiness ("can I serve traffic?")**: checks what this server needs to answer requests, such as its own warm-up. Be careful about including shared dependencies: if every server's readiness fails because the database is slow, the LB removes *every* server and turns a slowdown into a full outage.
- AWS's ALB guards against that last case by **failing open**: if every target in a group is unhealthy, it sends traffic to all of them anyway. Not every load balancer does this, so know yours.

**Draining:** when you remove a server on purpose (a deploy or scale-in), the LB stops sending *new* requests but keeps existing ones going until they finish or a timeout passes (AWS calls it the deregistration delay; the default is 300 s). The server should also shut down gracefully: stop accepting, finish in-flight work, then exit. Without draining, every deploy cuts off some requests mid-flight.

## 10. Sticky sessions, hashing, and what happens when servers change
> **In one line:** hashing a key to `hash mod N` keeps a user on one server only while N stays the same; add one server and most users move, which is why consistent hashing exists.
>
> **Picture:** seating guests by "birthday mod number of tables": add one table and almost everyone has to change seats.

Sticky sessions keep a client on one server, by a cookie the LB sets or by hashing the client's IP (nginx's `ip_hash` uses the first three octets of an IPv4 address, so a whole /24 block shares a server). They also matter for server-side caches: sending the same key to the same server raises its cache hit rate. But simple modulo hashing breaks badly when the number of servers changes:

```java
public class ModRehash {                                                        // how many keys move when N changes
    static int mix(int x) {                                                     // a simple integer hash (spreads ids well)
        x ^= x >>> 16; x *= 0x7feb352d; x ^= x >>> 15; x *= 0x846ca68b; x ^= x >>> 16; // multiply and shift
        return x & 0x7fffffff;                                                  // non-negative
    }                                                                           // end mix

    public static void main(String[] args) {                                    // 100,000 user ids
        int keys = 100_000;                                                     // users
        for (int n : new int[]{2, 4, 10, 50}) {                                 // current number of servers
            int moved = 0;                                                      // users whose server changes
            for (int k = 0; k < keys; k++) if (mix(k) % n != mix(k) % (n + 1)) moved++; // compare N with N+1
            System.out.printf("%2d -> %2d servers: %4.1f%% of users move (ideal: %4.1f%%)%n", n, n + 1, 100.0 * moved / keys, 100.0 / (n + 1)); // vs the minimum possible
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
 2 ->  3 servers: 66.7% of users move (ideal: 33.3%)
 4 ->  5 servers: 80.0% of users move (ideal: 20.0%)
10 -> 11 servers: 90.9% of users move (ideal:  9.1%)
50 -> 51 servers: 98.0% of users move (ideal:  2.0%)
```

With `hash mod N`, going from N to N + 1 moves about N ÷ (N + 1) of all keys: almost everyone. The ideal is only 1 ÷ (N + 1) (just enough to fill the new server). For sticky sessions that means mass logouts; for caches, a sudden flood of misses onto the database. **Consistent hashing** (Day 4) gets close to the ideal.

## 11. Autoscaling, and why it needs headroom
> **In one line:** autoscaling adds servers when a metric (CPU, requests per server) passes a target and removes them when it falls, but new servers take minutes to start, so you must keep headroom for the spike that arrives before they're ready.
>
> **Picture:** calling in extra staff when the shop gets busy: they're helpful, but they arrive 20 minutes after the coach of tourists.

Common policies:
- **Target tracking:** keep a metric near a target (for example 60% CPU or 600 requests per second per server); the scaler computes how many servers that needs.
- **Step scaling:** add 2 servers above 70%, 5 above 90%.
- **Scheduled:** add servers before a known peak (8 AM, a sale, a match).
- **Predictive:** forecast from past days' curves.

Rules of thumb: **scale out fast, scale in slowly** (a cooldown stops flapping), set a **minimum** that survives a zone outage, and remember the **warm-up**: a new instance must boot, start the app, warm caches and pass health checks before it helps.

The simulation: each server handles 100 requests per second, the target is 60% utilisation, and traffic jumps from 300 to 900 requests per second at minute 10 and falls back at minute 30. Each minute, the scaler looks at that minute's load and launches what's missing; new servers serve only after the warm-up. Scale-in waits until the load has wanted fewer servers for 10 minutes in a row.

```java
public class Autoscaler {                                                       // target tracking with warm-up and scale-in cooldown
    static String run(int warmup, int minServers) {                             // simulate 60 minutes
        int cap = 100, active = Math.max(5, minServers), cooldown = 10;         // per-server capacity, starting fleet, scale-in wait
        int[] readyAt = new int[200]; int pendingTotal = 0;                     // servers becoming ready at each minute
        long dropped = 0, serverMinutes = 0; int overloaded = 0, lowStreak = 0; // results and the scale-in counter
        StringBuilder trace = new StringBuilder();                              // minutes 9 to 14
        for (int m = 0; m < 60; m++) {                                          // each minute
            active += readyAt[m]; pendingTotal -= readyAt[m];                   // warmed-up servers join
            int load = (m >= 10 && m < 30) ? 900 : 300;                         // requests per second this minute
            int served = Math.min(load, active * cap);                          // what the fleet can handle
            if (served < load) { overloaded++; dropped += (long) (load - served) * 60; } // overload: requests fail
            serverMinutes += active;                                            // cost
            if (m >= 9 && m <= 14) trace.append(String.format("  min %d: load %d, active %d, util %d%%%n", m, load, active, 100 * load / (active * cap))); // trace
            int desired = Math.max(minServers, (load + 59) / 60);              // servers for 60% utilisation: ceil(load / 60)
            if (desired > active + pendingTotal) {                              // scale out now
                int add = desired - active - pendingTotal;                      // missing servers
                if (warmup == 0) active += add; else { readyAt[m + warmup] += add; pendingTotal += add; } // instant or after warm-up
                lowStreak = 0;                                                  // reset scale-in
            } else if (desired < active && pendingTotal == 0) {                 // could scale in
                if (++lowStreak >= cooldown) { active = desired; lowStreak = 0; } // only after the cooldown
            } else lowStreak = 0;                                               // steady
        }                                                                       // end minutes
        return String.format("warm-up %d min, minimum %2d: overloaded %d min, %,d requests failed, %d server-minutes%n%s", warmup, minServers, overloaded, dropped, serverMinutes, trace); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // three setups
        System.out.print(run(0, 5));                                            // instant servers (not realistic)
        System.out.print(run(3, 5));                                            // 3-minute warm-up
        System.out.print(run(3, 9));                                            // 3-minute warm-up with headroom: never below 9 servers
    }                                                                           // end main
}                                                                               // end class
```

```text
warm-up 0 min, minimum  5: overloaded 1 min, 24,000 requests failed, 590 server-minutes
  min 9: load 300, active 5, util 60%
  min 10: load 900, active 5, util 180%
  min 11: load 900, active 15, util 60%
  min 12: load 900, active 15, util 60%
  min 13: load 900, active 15, util 60%
  min 14: load 900, active 15, util 60%
warm-up 3 min, minimum  5: overloaded 3 min, 72,000 requests failed, 570 server-minutes
  min 9: load 300, active 5, util 60%
  min 10: load 900, active 5, util 180%
  min 11: load 900, active 5, util 180%
  min 12: load 900, active 5, util 180%
  min 13: load 900, active 15, util 60%
  min 14: load 900, active 15, util 60%
warm-up 3 min, minimum  9: overloaded 0 min, 0 requests failed, 702 server-minutes
  min 9: load 300, active 9, util 33%
  min 10: load 900, active 9, util 100%
  min 11: load 900, active 9, util 100%
  min 12: load 900, active 9, util 100%
  min 13: load 900, active 15, util 60%
  min 14: load 900, active 15, util 60%
```

What the numbers say:
- **Even with instant servers**, minute 10 is overloaded: the scaler reacts to load it has already seen. Real scalers also wait for metrics (often a minute or more), so the gap is longer.
- **With a 3-minute warm-up**, the fleet is overloaded for 3 minutes and tens of thousands of requests fail.
- **With headroom** (never fewer than 9 servers, so 900 requests per second fits at 100%), nothing fails, at the cost of more server-minutes. Headroom, scheduled scaling before known peaks, and fast-starting instances are how real systems close the gap; load shedding and rate limiting (Day 7) protect what's left.

## 12. Scaling the whole system: the scale cube
> **In one line:** there are three ways to split work: clone the same service (X), split by function into services (Y), and split by data into shards (Z).
>
> **Picture:** a busy restaurant can add identical cooks (X), give each cook one station like grill or pastry (Y), or open branches that each serve one neighbourhood (Z).

| Axis | What it means | Example | Main difficulty |
|---|---|---|---|
| X: clone | Many identical copies behind a load balancer | 50 stateless API servers | State must live elsewhere |
| Y: split by function | Separate services for separate jobs | Users, orders and payments services | Calls between services, data ownership, more moving parts |
| Z: split by data | Each copy handles a slice of the data | Users A–M on shard 1, N–Z on shard 2; or by region | Cross-shard queries, rebalancing, hot shards |

A typical growth path:
1. One server running the app and the database.
2. Move the database to its own machine; scale it up.
3. Put a load balancer in front of several stateless app servers (X).
4. Add a cache and read replicas to take reads off the database.
5. Put static files and media on a CDN.
6. Move slow work to queues and workers.
7. Split the busiest parts into separate services (Y) when teams or scaling needs differ.
8. Shard the database when one primary can't take the writes or the data (Z, Day 4).
9. Go multi-region for latency and disaster recovery.

Each step solves a measured problem. Jumping to step 9 on day one adds cost and complexity with no benefit.

## 13. Common mistakes
> **In one line:** the scaling slips that show up in interviews and in production.
>
> **Picture:** the warning signs on a mountain road, placed where cars actually went off.

1. **Scaling out a stateful server.** Sessions, uploads or caches in local memory break as soon as there are two servers. Move state out first.
2. **Forgetting the load balancer is a single point of failure.** Use a redundant pair, several LBs, or a managed LB.
3. **Round robin for uneven work.** One slow server or a few heavy requests make round robin pile up queues; prefer least outstanding requests or power of two choices.
4. **Readiness checks that test shared dependencies.** A slow database marks every server unhealthy and the LB empties the whole pool.
5. **No draining on deploys.** In-flight requests are cut off every release.
6. **Sticky sessions as the "fix" for state.** Uneven load, lost sessions on failure, mass moves on scaling.
7. **`hash mod N` for anything that must stay put.** Adding one server moves almost every key; use consistent hashing.
8. **Autoscaling with no headroom.** The spike arrives before the new servers are ready; keep a minimum, scale on schedule for known peaks.
9. **Scaling in too eagerly.** Flapping (add, remove, add) wastes money and drops connections; cool down before removing.
10. **Thinking more web servers fix a database bottleneck.** If the shared database is the contention point, more servers make it worse (USL).
11. **L4 balancing for gRPC/HTTP/2.** One long connection pins a client's whole load to one server.
12. **DNS as the only failover.** Clients cache answers for the TTL (and some ignore it), so DNS failover takes minutes.

## 14. Every-corner checklist
> **In one line:** tick these before saying "the web tier scales".
>
> **Picture:** the checklist taped inside a server room door.

- [ ] Web/API servers are stateless; sessions, files and job locks live in shared systems.
- [ ] A load balancer in front, and it is itself redundant (pair, several, or managed).
- [ ] L4 vs L7 chosen for a reason (TLS termination, path routing, gRPC → L7).
- [ ] Algorithm chosen for the traffic: least outstanding requests or two choices for uneven work; weights for mixed hardware; hashing only for affinity.
- [ ] Active health checks with sensible interval, timeout and thresholds; passive checks or retries for idempotent requests.
- [ ] Liveness vs readiness separated; readiness doesn't take down every server when a shared dependency is slow; you know whether your LB fails open.
- [ ] Draining (deregistration delay) and graceful shutdown on deploys and scale-in.
- [ ] Sticky sessions avoided, or their failure behaviour accepted.
- [ ] Hash-based routing uses consistent hashing if servers change.
- [ ] Autoscaling: metric, target, warm-up, cooldown, minimum that survives a zone outage, scheduled scaling for known peaks.
- [ ] The shared bottleneck (usually the database) is identified, and there's a plan for it (cache, replicas, sharding).
- [ ] Multiple availability zones; DNS or a global LB for multiple regions, with DNS TTLs in mind.

## 15. Interview questions with answers
> **In one line:** short answers to the questions interviewers ask about scaling and load balancing.
>
> **Picture:** a cheat sheet you've memorised, so you don't need the sheet.

1. **Vertical vs horizontal scaling?** Vertical: a bigger machine; simple, but limited and a single point of failure. Horizontal: more machines behind a load balancer; nearly unlimited and fault-tolerant, but servers must be stateless and data must be shared or split.
2. **What does "stateless" mean, and why does it matter?** The server keeps no client data between requests in its own memory, so any server can handle any request. That allows simple load balancing, autoscaling and surviving server failures.
3. **Where do sessions go in a stateless design?** A shared store (Redis), the database, or a signed client token (JWT). Sticky sessions are a fallback with real downsides.
4. **L4 vs L7 load balancing?** L4 balances TCP connections by IP/port, fast and protocol-agnostic. L7 reads HTTP: routes by path/host/header, terminates TLS, retries, balances per request (important for HTTP/2 and gRPC).
5. **Name load-balancing algorithms and when to use each.** Round robin (identical servers and requests), weighted round robin (mixed capacity), least connections / least outstanding requests (uneven requests, slow servers), power of two choices (near least-connections quality with little state), hashing (affinity for caches or sessions).
6. **Why is power of two choices so effective?** Comparing just two random servers avoids the worst clumps that pure random creates; the busiest server ends up barely above average, and it needs no global view, so it works with many LBs.
7. **How do health checks work?** The LB probes each server on an interval; after N consecutive failures it stops routing to it, and after M consecutive successes it adds it back (AWS ALB defaults: 30 s, 5 s timeout, 2 down, 5 up). Passive checks watch real traffic too.
8. **What is connection draining?** When removing a server, the LB stops sending new requests but lets in-flight ones finish (up to a timeout, 300 s by default on AWS), so deploys don't cut requests off.
9. **Isn't the load balancer a single point of failure?** It is unless made redundant: an active-standby pair with a virtual IP, several active LBs behind DNS, or a managed cloud LB.
10. **What's wrong with sticky sessions?** Uneven load, lost sessions when the server dies, and with hash-based stickiness, adding or removing servers moves most users.
11. **Why do you need headroom if you have autoscaling?** New servers take minutes to boot and warm up, and scalers react after the metric rises, so the spike lands on the existing fleet first.
12. **Why doesn't adding servers scale forever?** Shared resources cause contention (a ceiling of 1/α) and coordination costs grow with pairs of servers (throughput can fall), as the Universal Scalability Law shows. Remove the sharing: cache, shard, avoid global locks.
13. **What is the scale cube?** X: clone services behind an LB; Y: split by function into services; Z: split by data into shards.
14. **How would you scale a web app from 1 to 10 million users?** Separate the database, add an LB and stateless app servers, add a cache and read replicas, a CDN for static files, queues for slow work, then split services and shard data as measurements demand, and finally multi-region.

## 16. Scenario-based questions
> **In one line:** practical situations with what to check and what to do.
>
> **Picture:** a fire drill: you practise the exits before there's smoke.

1. **After adding a second app server, users randomly get logged out.** Sessions are in each server's memory and the LB alternates servers. Move sessions to a shared store (Redis) or use signed tokens; sticky sessions only as a temporary patch.
2. **One of five servers has p99 latency 10× the others and errors are rising there.** Round robin keeps feeding it 20% of traffic. Short term: take it out of rotation (or lower its weight), and switch the LB to least outstanding requests so slow servers get less. Then find the cause (GC pauses, noisy neighbour, bad disk, a stuck thread pool).
3. **The database had a 30-second slowdown and the whole site went down, even though the database recovered.** Readiness checks included the database, so every server failed them and the LB removed the whole pool; after recovery, servers needed 5 successes each to return. Make readiness check only the server itself, or rely on an LB that fails open; handle database slowness with timeouts and circuit breakers (Day 9).
4. **Every deploy causes a burst of 502 errors.** Servers are killed while handling requests, or before the LB stops sending to them. Enable draining (deregistration delay), make the app stop accepting, finish in-flight work and then exit, and make sure the new instance passes readiness before it gets traffic.
5. **A big marketing push at 9 AM: autoscaling worked but the first 5 minutes were full of errors.** Warm-up gap. Use scheduled scaling before 9 AM, a higher minimum, faster-booting images, and load shedding or rate limiting for non-critical endpoints during the ramp.
6. **The cloud bill doubled; the fleet keeps scaling out and in every few minutes.** Flapping: the scale-in policy is too eager, or the metric is noisy. Add a scale-in cooldown, use a smoother metric (average over several minutes), and set different thresholds for out and in.
7. **gRPC service: four servers, but one is at 90% CPU and the others at 10%.** An L4 balancer (or connection-level balancing) pinned long-lived HTTP/2 connections. Use an L7 LB or client-side load balancing that balances per call, and cap connection age so clients reconnect.
8. **You added a 6th cache server behind `hash mod N` routing and the database load spiked 5×.** About 5/6 of keys moved to a different cache server, so most lookups missed. Use consistent hashing (Day 4) so only about 1/6 of keys move, and add servers during quiet hours with warm-up.
9. **Users behind one big corporate network all land on one server.** IP-hash stickiness (nginx `ip_hash` uses the first three octets) maps the whole office to the same server. Use cookie-based affinity or, better, no affinity with shared state.
10. **The primary LB failed and the site was down until someone fixed it manually.** No LB redundancy. Run an active-standby pair with a virtual IP and automatic failover, or several active LBs, or a managed LB; test the failover.
11. **A region outage: DNS was switched to the other region, but some users kept failing for 30 minutes.** Clients and resolvers cached the old DNS answers. Lower TTLs before planned changes, use a global anycast LB or health-checked DNS, and make clients retry against alternate endpoints.
12. **Adding more app servers made checkout slower, not faster.** Contention on a shared resource (a single database primary, a row lock on stock counts, a global lock). Measure where time is spent; reduce sharing (cache reads, shard, shorten transactions, queue writes) rather than adding servers.
13. **The interviewer asks: "Your LB uses least connections; you now have 20 LB nodes. Still good?"** Each LB node only sees its own connections, so they can all pick the same "idle" server at once. Power of two choices handles this well; so does a shared view through a service mesh.
14. **A memory leak makes servers slow after 2 days; restarting fixes it.** Short term: health checks plus automatic replacement (or scheduled rolling restarts) keep users safe while you find the leak with heap dumps. Don't let the workaround become permanent.

## 17. Practice tasks
> **In one line:** short exercises to do before opening the practice set.
>
> **Picture:** warm-up stretches before the run.

1. Compute the USL throughput for N = 10 and N = 100 with α = 0.02, β = 0.0005, and find the peak N (it's √((1 − α) ÷ β)).
2. Run `SmoothWrr` by hand for weights 3, 2, 1 for six rounds and write the order.
3. Explain to a friend why round robin collapsed in the `LbSim` output and least connections didn't, in three sentences.
4. With a 10 s interval, 2 s timeout, 3 failures to go down and 2 successes to come up, what's the worst-case time to notice a dead server?
5. 12 servers with `hash mod N`: what fraction of keys move when one server is removed?
6. Design the health and readiness endpoints for an API that uses a database and a cache. What does each check, and why?
7. Do the full set in [day-02-practice-problems.md](day-02-practice-problems.md).

## 18. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the index card you read on the train.

- **Scale up** = bigger machine (simple, limited, SPOF). **Scale out** = more machines + LB (needs stateless servers).
- **USL:** C(N) = N / (1 + α(N−1) + βN(N−1)); contention caps at 1/α; coherency makes it fall after √((1−α)/β). Remove sharing.
- **Stateless:** sessions in Redis/DB/signed token; files in object storage; job locks shared; sticky sessions are a stopgap.
- **L4** = connections by IP/port (fast, any protocol). **L7** = HTTP requests (TLS, paths, headers, retries, per-call for gRPC).
- **Algorithms:** round robin (equal everything), weighted (mixed capacity, nginx smooth WRR spreads picks), least connections / least outstanding (uneven work), two choices (near-optimal, little state), hash (affinity).
- **Simulation:** with one half-speed server, round robin/random → queues grow without limit; least connections/two choices → ~14–16% to the slow server and low latency.
- **Health checks:** interval, timeout, N down / M up (ALB: 30 s, 5 s, 2, 5); passive checks; liveness vs readiness; fail open; draining (300 s default on ALB).
- **`hash mod N`:** N → N+1 moves N/(N+1) of keys; consistent hashing moves ~1/(N+1).
- **Autoscaling:** target tracking, scale out fast, in slowly; warm-up gap → headroom, minimums, scheduled scaling.
- **Scale cube:** X clone, Y split by function, Z split by data.
- **LB redundancy:** pair + virtual IP, several LBs, or managed; DNS failover is slow (TTL caching).

---

**Next:** [Day 2 practice](day-02-practice-problems.md), then [Day 3: Caching](day-03-caching.md).
