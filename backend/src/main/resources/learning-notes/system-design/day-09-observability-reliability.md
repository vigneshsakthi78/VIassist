# System Design Day 9: Observability and reliability (metrics, logs and traces, percentiles and tail latency, fan-out, distributed tracing, SLIs, SLOs and error budgets, burn-rate alerts, timeouts and deadlines, retry amplification and retry budgets, circuit breakers, bulkheads, hedged requests, graceful degradation, health checks, incidents and postmortems)

**Goal:**
- See what's happening inside a system: the three kinds of telemetry, why averages lie, and how one slow server ruins a fan-out request.
- Define reliability with numbers (SLIs, SLOs, error budgets) and alert on them without paging people for nothing.
- Stop small failures from spreading: timeouts, retry budgets, circuit breakers, bulkheads, hedged requests and graceful degradation, each built in Java.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed, deterministic data, with real outputs pasted under it; the percentile, fan-out, error-budget, burn-rate, retry and hedging numbers were recomputed in Python.
- Facts were read from primary sources on 5 Dec 2026 (IST): **Google's SRE Workbook, chapter "Alerting on SLOs"** (burn rate is how fast the error budget is consumed relative to the SLO; recommended pages at **2% of the 30-day budget in 1 hour (burn rate 14.4)** and **5% in 6 hours (burn rate 6)**, a ticket at **10% in 3 days (burn rate 1)**; a short window of 1/12 of the long window; and an example where 15% errors for 10 minutes make the short window fire at once and stop 5 minutes after the errors stop); **Dean and Barroso, "The Tail at Scale", CACM, February 2013** (if 1 in 100 requests to a server takes 1 s, a request fanning out to 100 servers is slow 63% of the time; in a BigTable benchmark, hedging after 10 ms cut the 99.9th-percentile latency from 1,800 ms to 74 ms while sending just 2% more requests); and the **Resilience4j CircuitBreaker documentation** (defaults: failure rate threshold 50%, sliding window of 100 calls, minimum 100 calls before calculating, 60,000 ms in the open state, 10 permitted calls when half-open).

---

## 1. Simple explanation
> **In one line:** observability is being able to ask "what is happening and why?" from the outside, using metrics, logs and traces; reliability is keeping a promised level of service by setting targets and containing failures so one broken part doesn't take everything down.
>
> **Picture:** a car's dashboard and black box (observability), plus seat belts, fuses and a spare tyre (reliability patterns).

At scale, something is always broken: a disk, a node, a slow dependency, a bad deploy. The questions are:
- **Do we notice quickly**, from the user's point of view, and can we find the cause? (observability)
- **How good is good enough**, in numbers? (SLOs and error budgets)
- **Does the failure stay small?** (timeouts, retries done right, circuit breakers, bulkheads, degradation)

## 2. Key definitions
> **In one line:** the vocabulary of watching and protecting systems.
>
> **Picture:** the legend on a weather map, read before you look at the storms.

| Term | Meaning in plain words |
|---|---|
| Metric | A number measured over time (requests per second, error rate, p99 latency, CPU). Cheap to store and alert on. |
| Log | A timestamped record of one event, best as structured JSON with a request id. |
| Trace | The path of one request through every service, made of timed **spans** with parent links. |
| Percentile (p99) | 99% of requests are faster than this value. |
| SLI | Service level **indicator**: a measured ratio of good events, such as successful requests under 300 ms ÷ all requests. |
| SLO | Service level **objective**: the target for an SLI over a window, such as 99.9% over 30 days. |
| SLA | Service level **agreement**: a contract with penalties, set looser than the SLO. |
| Error budget | 100% − SLO: the failures you're allowed (0.1% of requests, or 43.2 minutes per 30 days). |
| Burn rate | How fast the budget is being spent; 1 means it lasts exactly the window. |
| Timeout / deadline | The longest you'll wait for a call / an absolute time by which the whole request must finish. |
| Circuit breaker | Stops calling a failing dependency for a while, failing fast instead. |
| Bulkhead | Separate pools of resources so one slow dependency can't use them all. |
| Hedged request | Sending a second copy of a slow request to another replica and using whichever answers first. |
| Graceful degradation | Serving a reduced but useful response when parts are failing. |

## 3. Metrics, logs and traces, and why averages lie
> **In one line:** metrics tell you **that** something is wrong, traces tell you **where**, logs tell you **why**; and latency must be watched as percentiles, because an average hides the slow requests users actually feel.
>
> **Picture:** a thermometer (metrics), a GPS track of one journey (traces), and a diary (logs).

What to measure:
- **The four golden signals** (Google SRE): latency, traffic, errors, saturation.
- **RED** for every service: **R**ate, **E**rrors, **D**uration (as percentiles).
- **USE** for every resource: **U**tilisation, **S**aturation (queue length), **E**rrors.
- Logs as **structured JSON** with `request_id`, `trace_id`, `user_id`, status and duration, so you can search and join them. Sample noisy debug logs; never log secrets or full card numbers.

The program builds 1,000 request latencies where 2% are slow (about a second, like a garbage-collection pause or a cold cache), and compares the mean with percentiles.

```java
import java.util.*;                                                             // arrays

public class Percentiles {                                                      // why the average hides the tail
    static long pct(long[] sorted, double p) {                                  // nearest-rank percentile
        int rank = (int) Math.ceil(p / 100.0 * sorted.length);                  // the rank that covers p% of requests
        return sorted[Math.max(rank, 1) - 1];                                   // that request's latency
    }                                                                           // end pct

    public static void main(String[] args) {                                    // 1,000 requests
        long[] ms = new long[1_000];                                            // latencies in milliseconds
        for (int i = 0; i < ms.length; i++)                                     // fill deterministically
            ms[i] = (i % 50 == 0) ? 900 + (i % 7) * 50 : 20 + (i * 37 % 41);    // every 50th request is slow (900-1,200 ms); the rest 20-60 ms
        long sum = 0; for (long x : ms) sum += x;                               // total
        long[] s = ms.clone(); Arrays.sort(s);                                  // sorted copy for percentiles
        System.out.printf("mean %.1f ms%n", sum / (double) ms.length);          // the average
        System.out.println("p50 " + pct(s, 50) + " ms, p90 " + pct(s, 90) + " ms, p98 " + pct(s, 98) + " ms, p99 " + pct(s, 99) + " ms, p99.9 " + pct(s, 99.9) + " ms, max " + s[s.length - 1] + " ms"); // the shape
        long over = Arrays.stream(ms).filter(x -> x > 300).count();             // how many users waited too long
        System.out.println(over + " of 1,000 requests took over 300 ms");       // the users the mean hides
    }                                                                           // end main
}                                                                               // end class
```

```text
mean 60.1 ms
p50 41 ms, p90 57 ms, p98 60 ms, p99 1050 ms, p99.9 1200 ms, max 1200 ms
20 of 1,000 requests took over 300 ms
```

The mean looks fine and the median looks great, yet 20 users in every 1,000 waited about a second. Rules:
- **Alert and set SLOs on percentiles** (p99, p99.9) or on "fraction of requests under X ms", never on the mean.
- **Don't average percentiles** across servers (the average of ten servers' p99s isn't the fleet's p99). Store histograms (buckets) and compute percentiles from the merged histogram.
- A user's page load makes many requests, so a "rare" p99 is met by most users every session.

## 4. Tail latency at fan-out
> **In one line:** if a request waits for N servers in parallel, it's as slow as the slowest one, so a 1-in-100 slow server makes most fan-out requests slow once N is large.
>
> **Picture:** a group dinner where the bill comes only after the last of 100 dishes arrives; one slow cook delays every table.

Probability that at least one of N servers is slow = 1 − (1 − p)^N.

```java
public class FanOut {                                                           // chance a fan-out request hits at least one slow server
    public static void main(String[] args) {                                    // p = chance one server's reply is slow
        int[] fan = {1, 10, 100, 1_000, 2_000};                                 // servers per request
        for (int oneIn : new int[]{100, 10_000}) {                              // 1 in 100, 1 in 10,000
            double p = 1.0 / oneIn;                                             // as a probability
            StringBuilder line = new StringBuilder(String.format("1 in %,d slow:", oneIn)); // one row per p
            for (int n : fan) line.append(String.format("  N=%,d %.2f%%", n, 100 * (1 - Math.pow(1 - p, n)))); // 1 - (1-p)^N
            System.out.println(line);                                           // print the row
        }                                                                       // end p
    }                                                                           // end main
}                                                                               // end class
```

```text
1 in 100 slow:  N=1 1.00%  N=10 9.56%  N=100 63.40%  N=1,000 100.00%  N=2,000 100.00%
1 in 10,000 slow:  N=1 0.01%  N=10 0.10%  N=100 1.00%  N=1,000 9.52%  N=2,000 18.13%
```

This reproduces the paper's numbers: 63% at 100 servers for a 1-in-100 slow server, and almost 1 in 5 (18%) at 2,000 servers even for a 1-in-10,000 one. Ways out: fewer servers per request (bigger shards), **hedged requests** (section 12), **partial results** ("good enough" search results after 100 ms, skipping the stragglers), and removing causes of variability (background jobs, GC pauses, noisy neighbours).

## 5. Distributed tracing: where did the time go?
> **In one line:** every request gets a trace id that every service passes on; each unit of work records a span (start, duration, parent), and drawing the spans shows which call was on the critical path.
>
> **Picture:** a relay race timed lap by lap: you can see exactly which runner was slow.

How it works: the first service creates a `trace_id` and a span; each outgoing call sends the ids in a header (the W3C `traceparent` header: version, trace id, parent span id, flags); the next service creates a child span. Spans go to a collector (OpenTelemetry → Jaeger, Tempo, Zipkin or a vendor). Because tracing every request is expensive, systems **sample** (1% of requests, plus every error and every slow one with **tail-based sampling**).

The program draws a checkout request's spans as a waterfall (one character = 20 ms) and finds the critical path by walking backwards: what finished last before the root ended, what finished last before *that* started, and so on, looking inside each critical span the same way.

```java
import java.util.*;                                                             // lists and maps

public class Tracing {                                                          // a trace waterfall and its critical path
    record Span(String id, String parent, String name, int start, int dur) { int end() { return start + dur; } } // one unit of work, times in ms

    static void walk(Span s, Map<String, List<Span>> kids, List<Span> crit) {   // backwards from the end: what was each span waiting for?
        long t = s.end();                                                       // look for the child that finished last before t
        while (true) {                                                          // step back through the children
            final long limit = t;                                               // for the lambda
            Optional<Span> last = kids.getOrDefault(s.id(), List.of()).stream().filter(c -> c.end() <= limit).max(Comparator.comparingInt(Span::end)); // latest finisher
            if (last.isEmpty()) return;                                         // nothing earlier: the rest was the span's own work
            crit.add(last.get()); walk(last.get(), kids, crit);                 // it's critical; look inside it too
            t = last.get().start();                                             // then what happened before it started?
        }                                                                       // end loop
    }                                                                           // end walk

    public static void main(String[] args) {                                    // one checkout request
        List<Span> spans = List.of(                                             // as a collector would receive them
            new Span("a", null, "gateway  POST /checkout", 0, 480),             // root span
            new Span("b", "a", "auth     verify token", 5, 20),                 // child of the gateway
            new Span("c", "a", "cart     load cart", 30, 80),                   // child of the gateway
            new Span("d", "c", "cart-db  SELECT items", 40, 60),                // inside cart
            new Span("e", "a", "pricing  quote", 115, 340),                     // child of the gateway
            new Span("f", "e", "tax      calculate", 120, 60),                  // in parallel with promo
            new Span("g", "e", "promo    check coupons", 120, 330),             // the slow one
            new Span("h", "a", "orders   create", 460, 15));                    // after pricing
        for (Span s : spans) {                                                  // waterfall: one line per span
            String bar = " ".repeat(s.start() / 20) + "#".repeat(Math.max(1, s.dur() / 20)); // offset and length in 20 ms steps
            System.out.printf("%-26s %4d ms |%s%n", s.name(), s.dur(), bar);    // name, duration, bar
        }                                                                       // end waterfall
        Map<String, List<Span>> kids = new LinkedHashMap<>();                   // parent -> children
        for (Span s : spans) if (s.parent() != null) kids.computeIfAbsent(s.parent(), k -> new ArrayList<>()).add(s); // build the tree
        List<Span> crit = new ArrayList<>(); walk(spans.get(0), kids, crit);    // collect the critical spans
        crit.sort(Comparator.comparingInt(Span::start));                        // in time order
        StringJoiner path = new StringJoiner(" -> ");                           // printable path
        for (Span s : crit) path.add(s.name().split(" ")[0] + " " + s.dur());   // service and its duration
        System.out.println("critical path: " + path);                           // where the time went
    }                                                                           // end main
}                                                                               // end class
```

```text
gateway  POST /checkout     480 ms |########################
auth     verify token        20 ms |#
cart     load cart           80 ms | ####
cart-db  SELECT items        60 ms |  ###
pricing  quote              340 ms |     #################
tax      calculate           60 ms |      ###
promo    check coupons      330 ms |      ################
orders   create              15 ms |                       #
critical path: auth 20 -> cart 80 -> cart-db 60 -> pricing 340 -> promo 330 -> orders 15
```

**Dry run of the critical-path walk:**

| Looking inside | Time limit | Latest child finishing by then | Critical? |
|---|---|---|---|
| gateway (ends 480) | 480 | orders (ends 475) | yes; then look before 460 |
| gateway | 460 | pricing (ends 455) | yes; look inside pricing |
| pricing (ends 455) | 455 | promo (ends 450) | yes; then before 120: nothing, so pricing's own work |
| gateway | 115 | cart (ends 110) | yes; inside cart: cart-db (ends 100) |
| gateway | 30 | auth (ends 25) | yes; before 5: nothing |

`tax` ran in parallel with `promo` and finished early, so making tax faster would change nothing. **Promo is 330 of the 480 ms**: that's where to look (a missing index? calling an external coupon service with no timeout?). The trace also shows gaps (gateway work between spans) and fan-out shape that no metric can.

## 6. SLIs, SLOs and error budgets
> **In one line:** pick an indicator users feel (successful requests under a latency threshold), set a target a little below perfect (99.9%), and treat the remainder as a budget to spend on releases and experiments; when it's used up, slow down and fix reliability.
>
> **Picture:** a monthly allowance for mistakes: spend it on bold moves, but when it's gone, no more risky changes until next month.

Good SLIs are ratios of good events to all events, measured as close to the user as possible (at the load balancer or in the client):
- **Availability:** non-5xx responses ÷ all responses.
- **Latency:** requests under 300 ms ÷ all requests (a threshold, not an average).
- **Freshness** (data pipelines): records updated within 10 minutes ÷ all records.
- **Correctness:** answers that match a reference check ÷ checked answers.

Why not 100%? Users can't tell 99.99% from 100% through their own Wi-Fi and phones, each extra nine costs roughly 10× more effort, and a 100% target freezes all change. Agree on what happens when the budget runs out (a "reliability sprint", a release freeze except fixes) **before** it runs out.

```java
public class ErrorBudget {                                                      // what each SLO allows, and how parts combine
    public static void main(String[] args) {                                    // budgets per 30 days and per year
        double month = 30 * 24 * 60, year = 365 * 24 * 60;                      // minutes
        long requests = 1_000_000_000L;                                         // requests per 30 days
        for (double slo : new double[]{99.0, 99.9, 99.95, 99.99, 99.999}) {     // common targets
            double bad = 1 - slo / 100;                                         // the error budget as a fraction
            System.out.printf("%7.3f%%: %8.2f min per 30 days, %6.2f h per year, %,11d failed requests of 1 billion%n", slo, month * bad, year * bad / 60, Math.round(requests * bad)); // the budget three ways
        }                                                                       // end targets
        double a = 0.999;                                                       // each dependency is 99.9% available
        System.out.printf("3 dependencies in series (all needed): %.2f%%%n", 100 * a * a * a); // availabilities multiply
        System.out.printf("2 independent replicas at 99%% in parallel (either works): %.2f%%%n", 100 * (1 - 0.01 * 0.01)); // both must fail
        System.out.printf("10 dependencies at 99.9%% in series: %.2f%%%n", 100 * Math.pow(a, 10)); // why deep call chains hurt
    }                                                                           // end main
}                                                                               // end class
```

```text
 99.000%:   432.00 min per 30 days,  87.60 h per year,  10,000,000 failed requests of 1 billion
 99.900%:    43.20 min per 30 days,   8.76 h per year,   1,000,000 failed requests of 1 billion
 99.950%:    21.60 min per 30 days,   4.38 h per year,     500,000 failed requests of 1 billion
 99.990%:     4.32 min per 30 days,   0.88 h per year,     100,000 failed requests of 1 billion
 99.999%:     0.43 min per 30 days,   0.09 h per year,      10,000 failed requests of 1 billion
3 dependencies in series (all needed): 99.70%
2 independent replicas at 99% in parallel (either works): 99.99%
10 dependencies at 99.9% in series: 99.00%
```

Lessons:
- **99.9% is 43.2 minutes a month**, about one bad deploy. 99.99% is 4.32 minutes, which is faster than most humans can even be paged, so it needs automated rollback and failover.
- **Dependencies multiply:** a service can't be more available than the things it hard-depends on. Ten 99.9% dependencies in series give 99.0%, so remove hard dependencies (cache, degrade, make calls asynchronous) or make each far more reliable.
- **Redundancy adds nines** only if failures are independent: two replicas in the same rack, region or deploy pipeline fail together.
- **SLA < SLO:** promise customers 99.9% while aiming internally for 99.95%, so you notice trouble before it costs money.

## 7. Alerting on SLOs: burn rates
> **In one line:** page a human only when the error budget is burning fast enough to matter (2% of the month's budget in an hour, or 5% in six hours), confirmed by a short window so the alert stops soon after the problem does; slow burns become tickets.
>
> **Picture:** a smoke alarm that ignores burnt toast but goes off for a real fire, and stops ringing once the fire is out.

Naive alerts ("error rate above 0.1% for 5 minutes") either page for every blip or miss slow leaks. The SRE Workbook's multi-window, multi-burn-rate alerts for a 99.9% SLO:

| Severity | Long window | Short window | Burn rate | Budget spent when it fires |
|---|---|---|---|---|
| Page | 1 hour | 5 minutes | 14.4 (error rate > 1.44%) | 2% |
| Page | 6 hours | 30 minutes | 6 (error rate > 0.6%) | 5% |
| Ticket | 3 days | 6 hours | 1 (error rate > 0.1%) | 10% |

The program replays three incidents minute by minute (100,000 requests per minute) and applies both these rules and the naive rule.

```java
public class BurnRate {                                                         // multi-window burn-rate alerts vs a naive threshold
    static final long RPM = 100_000;                                            // requests per minute (constant)
    static final double BUDGET = 0.001 * 30 * 24 * 60 * RPM;                    // 99.9% SLO: allowed errors in 30 days = 4,320,000

    static long sum(long[] e, int t, int w) {                                   // errors in the last w minutes ending at t
        long s = 0; for (int i = Math.max(0, t - w + 1); i <= t; i++) s += e[i]; // minutes before 0 had no errors
        return s;                                                               // total
    }                                                                           // end sum

    static boolean over(long[] e, int t, int w, long num, long den) {           // error rate over w minutes > num/den ?
        return sum(e, t, w) * den > num * w * RPM;                              // integer comparison, no rounding
    }                                                                           // end over

    static void replay(String name, long[] e) {                                 // run the alert rules over one incident
        int firstPage = -1, lastPage = -1, firstTicket = -1, naive = 0; long spent = 0; double atPage = 0, atTicket = 0; // results
        for (int t = 0; t < e.length; t++) {                                    // each minute
            spent += e[t];                                                      // budget used so far
            boolean page = (over(e, t, 60, 144, 10_000) && over(e, t, 5, 144, 10_000)) || (over(e, t, 360, 6, 1_000) && over(e, t, 30, 6, 1_000)); // the two page rules
            boolean ticket = over(e, t, 4_320, 1, 1_000) && over(e, t, 360, 1, 1_000); // the ticket rule
            if (page) { if (firstPage < 0) { firstPage = t; atPage = 100 * spent / BUDGET; } lastPage = t; } // track paging
            if (ticket && firstTicket < 0) { firstTicket = t; atTicket = 100 * spent / BUDGET; } // first ticket
            if (over(e, t, 5, 1, 1_000)) naive++;                               // naive: 5-minute error rate above 0.1%
        }                                                                       // end minutes
        System.out.println(name);                                               // the scenario
        System.out.println("  page:   " + (firstPage < 0 ? "never" : String.format("minutes %d-%d (budget spent at first page %.2f%%)", firstPage, lastPage, atPage))); // page result
        System.out.println("  ticket: " + (firstTicket < 0 ? "never" : String.format("minute %d = %.1f h (budget spent %.1f%%)", firstTicket, firstTicket / 60.0, atTicket))); // ticket result
        System.out.printf("  naive alert firing on %,d of %,d minutes; total budget spent %.2f%%%n", naive, e.length, 100 * spent / BUDGET); // the naive rule
    }                                                                           // end replay

    public static void main(String[] args) {                                    // three incidents
        long[] a = new long[300]; for (int t = 100; t < 110; t++) a[t] = 15_000; // A: 15% errors for 10 minutes
        long[] b = new long[720]; java.util.Arrays.fill(b, 1_000);              // B: 1% errors for 12 hours (burn rate 10)
        long[] c = new long[5_760]; java.util.Arrays.fill(c, 200);              // C: 0.2% errors for 4 days (burn rate 2)
        replay("A: 15% errors for 10 minutes", a);                              // a sharp outage
        replay("B: 1% errors for 12 hours", b);                                 // a serious leak
        replay("C: 0.2% errors for 4 days", c);                                 // a slow leak
    }                                                                           // end main
}                                                                               // end class
```

```text
A: 15% errors for 10 minutes
  page:   minutes 105-113 (budget spent at first page 2.08%)
  ticket: never
  naive alert firing on 14 of 300 minutes; total budget spent 3.47%
B: 1% errors for 12 hours
  page:   minutes 216-719 (budget spent at first page 5.02%)
  ticket: minute 432 = 7.2 h (budget spent 10.0%)
  naive alert firing on 720 of 720 minutes; total budget spent 16.67%
C: 0.2% errors for 4 days
  page:   never
  ticket: minute 2160 = 36.0 h (budget spent 10.0%)
  naive alert firing on 5,758 of 5,760 minutes; total budget spent 26.67%
```

What the numbers say:
- **A, a sharp outage:** the page fires 6 minutes in (at minute 105, when the 1-hour error rate passes 1.44%), having spent about 2% of the budget, and stops at minute 113: the 5-minute window clears 5 minutes after the errors stop, exactly as the Workbook describes. Without the short window, the 1-hour window would keep paging for most of an hour after recovery.
- **B, a leak at burn rate 10:** the 1-hour rule never fires (1% < 1.44%), but the 6-hour rule pages at minute 216 (3.6 hours in), with 5% of the budget gone, as designed, and keeps paging until the leak is fixed; the ticket rule would also have fired at 7.2 hours.
- **C, a slow leak at burn rate 2:** no page, which is right (nobody should be woken for it), and a ticket after 36 hours, with 10% spent. Meanwhile **the naive rule fired on 5,758 of the 5,760 minutes** (all but the first two, while its window filled): an alert that's always on teaches people to ignore alerts.

Alert hygiene: every page must be **urgent, actionable and user-visible**; link a runbook; page on symptoms (SLO burn) rather than causes (CPU at 90%), which go to dashboards or tickets.

## 8. Timeouts and deadlines
> **In one line:** every remote call needs a timeout, set from the dependency's real latency (a bit above its p99.9), and the whole request should carry a deadline that each hop subtracts from, so nobody keeps working on a request the user has already given up on.
>
> **Picture:** a relay race with a total time limit: each runner knows how much time is left, and nobody starts running after the race is over.

Without timeouts, a hung dependency holds threads and connections until the caller runs out and fails too (cascading failure). Guidelines:
- **Connect timeout short** (tens to hundreds of ms in one region); **request timeout** from measured latency: just above the dependency's p99.9 (if p99.9 is 180 ms, try 250 ms), not "30 seconds because that's the default".
- **Propagate a deadline** (gRPC does this natively: the remaining time travels with the call). Each service checks the remaining time before doing work, and passes on what's left minus its own share.

| Hop | Deadline left on arrival | Own work | Passes on |
|---|---|---|---|
| Gateway | 1,000 ms | 20 ms | 980 ms |
| Order service | 980 ms | 30 ms | 950 ms to inventory and payment |
| Payment service | 950 ms | calls the bank with min(950, 800) ms | – |
| If inventory was slow and only 40 ms remain | 40 ms | not enough for its 60 ms query | fail fast now, don't start |

- **Timeouts must shrink inward:** the outer caller's timeout must be longer than the inner call's timeout times its retries, or the outer one gives up while the inner one is still retrying (wasted work, and a confusing error).

## 9. Retries: amplification and retry budgets
> **In one line:** retries fix brief blips but multiply load during real outages, and nested retries multiply at every layer (3 attempts at 3 layers = 27× load at the bottom); retry at one layer, with backoff and jitter, under a budget.
>
> **Picture:** three managers who each tell their team "if it fails, try three times": the person at the bottom gets 27 calls for one request.

```java
public class RetryAmplification {                                               // load on the bottom service during a full outage
    public static void main(String[] args) {                                    // 1,000 requests per second enter the top
        int rps = 1_000, layers = 3, attempts = 3; double budget = 0.10;        // three layers; 3 attempts; retries capped at 10%
        System.out.printf("no retries:                     %,8d rps reach the bottom%n", rps); // baseline
        System.out.printf("every layer tries %d times:      %,8d rps (x%d)%n", attempts, (int) (rps * Math.pow(attempts, layers)), (int) Math.pow(attempts, layers)); // multiplies per layer
        System.out.printf("only the edge tries %d times:    %,8d rps%n", attempts, rps * attempts); // one layer retries
        System.out.printf("every layer, 10%% retry budget: %,8d rps%n", Math.round(rps * Math.pow(1 + budget, layers))); // each layer sends at most 1.1x its input
        int timeout = 2;                                                        // seconds per attempt at the bottom
        System.out.printf("worst wait with nested retries and %d s timeouts: %d s (the user left long ago)%n", timeout, timeout * (int) Math.pow(attempts, layers)); // latency multiplies too
    }                                                                           // end main
}                                                                               // end class
```

```text
no retries:                        1,000 rps reach the bottom
every layer tries 3 times:        27,000 rps (x27)
only the edge tries 3 times:       3,000 rps
every layer, 10% retry budget:    1,331 rps
worst wait with nested retries and 2 s timeouts: 54 s (the user left long ago)
```

Rules for retries:
- **Retry only what is safe** (idempotent reads, or writes with idempotency keys) and only **retryable errors** (timeouts, 503, 429 after `Retry-After`; not 400 or 403).
- **Retry at one layer**, usually the edge or the client nearest the user; inner services fail fast.
- **Exponential backoff with full jitter** (Day 7 showed a peak of 1,000 retries in one slot without jitter vs 107 with).
- **A retry budget:** retries may be at most ~10% of requests per client (gRPC and Envoy support this; Google's SRE book describes per-client retry ratios), so during an outage load grows by 10%, not 27×.
- **Don't retry into an open circuit breaker**, and stop when the deadline has passed.

## 10. Circuit breakers: stop calling what is broken
> **In one line:** count recent failures; when they pass a threshold, **open** the circuit and fail fast without calling the dependency; after a wait, **half-open** to let a few trial calls through; close again if they succeed, re-open if they fail.
>
> **Picture:** a fuse box: the fuse trips so a short circuit can't burn the house down, and you test it carefully before turning everything back on.

The program uses a small configuration so a 40-second run shows every state (Resilience4j's defaults are larger: a 100-call window, 50% threshold, 60 seconds open, 10 half-open calls). Here: the last 10 calls, open at ≥ 50% failures (once 10 calls are recorded), stay open 5 s, then allow 3 trial calls. One call per second; the dependency is broken from second 10 to second 23.

```java
import java.util.*;                                                             // ArrayDeque

public class CircuitBreaker {                                                   // closed -> open -> half-open -> closed
    enum State { CLOSED, OPEN, HALF_OPEN }                                      // the three states
    static State state = State.CLOSED;                                          // start closed
    static ArrayDeque<Boolean> window = new ArrayDeque<>();                     // outcomes of the last calls (true = failed)
    static int openedAt = -1, trials = 0, sent = 0;                             // when it opened, successful trials, calls really made

    static boolean dependencyFails(int t) { return t >= 10 && t < 24; }         // broken from second 10 to 23

    static char call(int t) {                                                   // one call at second t; returns a symbol for the timeline
        if (state == State.OPEN) {                                              // open: fail fast...
            if (t - openedAt < 5) return 'x';                                   // ...until 5 s have passed
            state = State.HALF_OPEN; trials = 0;                                // then let trial calls through
            System.out.println("t=" + t + " OPEN -> HALF_OPEN");                // log the transition
        }                                                                       // end open
        sent++; boolean failed = dependencyFails(t);                            // really call the dependency
        if (state == State.HALF_OPEN) {                                         // a trial call
            if (failed) { state = State.OPEN; openedAt = t; System.out.println("t=" + t + " trial failed: HALF_OPEN -> OPEN"); } // still broken
            else if (++trials == 3) { state = State.CLOSED; window.clear(); System.out.println("t=" + t + " 3 trials ok: HALF_OPEN -> CLOSED"); } // healthy again
            return failed ? 'F' : 's';                                          // trial result
        }                                                                       // end half-open
        window.addLast(failed); if (window.size() > 10) window.pollFirst();     // closed: record in the sliding window of 10
        long fails = window.stream().filter(b -> b).count();                    // failures in the window
        if (window.size() >= 10 && fails * 100 >= 50L * window.size()) {        // enough calls and failure rate >= 50%
            state = State.OPEN; openedAt = t; window.clear();                   // trip
            System.out.println("t=" + t + " " + fails + "/10 failed: CLOSED -> OPEN"); // log it
        }                                                                       // end trip check
        return failed ? 'F' : '.';                                              // normal call result
    }                                                                           // end call

    public static void main(String[] args) {                                    // one call per second for 40 s
        StringBuilder line = new StringBuilder();                               // the timeline
        for (int t = 0; t < 40; t++) line.append(call(t));                      // run
        System.out.println("timeline (. ok, F failed, x failed fast, s trial ok):"); // legend
        System.out.println(line);                                               // 40 symbols, one per second
        long outageCalls = line.substring(10, 24).chars().filter(ch -> ch == 'F').count(); // calls that hit the broken dependency
        System.out.println("calls sent to the broken dependency during the outage: " + outageCalls + " of 14 (without a breaker: 14)"); // the saving
    }                                                                           // end main
}                                                                               // end class
```

```text
t=14 5/10 failed: CLOSED -> OPEN
t=19 OPEN -> HALF_OPEN
t=19 trial failed: HALF_OPEN -> OPEN
t=24 OPEN -> HALF_OPEN
t=26 3 trials ok: HALF_OPEN -> CLOSED
timeline (. ok, F failed, x failed fast, s trial ok):
..........FFFFFxxxxFxxxxsss.............
calls sent to the broken dependency during the outage: 6 of 14 (without a breaker: 14)
```

**Dry run:**

| Second | State before | What happens | State after |
|---|---|---|---|
| 0–9 | CLOSED | 10 successes fill the window | CLOSED |
| 10–13 | CLOSED | failures 1–4 of the last 10 | CLOSED |
| 14 | CLOSED | 5th failure: 5/10 = 50% | **OPEN** |
| 15–18 | OPEN | failed fast, the dependency isn't called | OPEN |
| 19 | OPEN → HALF_OPEN | 5 s passed; trial call fails (still broken) | **OPEN** |
| 20–23 | OPEN | failed fast | OPEN |
| 24 | OPEN → HALF_OPEN | trial succeeds (fixed at 24) | HALF_OPEN |
| 25, 26 | HALF_OPEN | trials 2 and 3 succeed | **CLOSED** at 26 |

Why it helps: the failing dependency gets breathing room to recover instead of a flood of calls, callers get an instant answer (and can use a **fallback**: cached data, a default, a queued action) instead of waiting for timeouts, and threads aren't tied up. Tune it on real traffic: a window too small trips on noise; a threshold too high reacts late. Count **slow calls** as failures too (Resilience4j has a slow-call rate threshold), since a dependency that answers in 20 s is effectively down.

## 11. Bulkheads: one slow dependency must not take everything
> **In one line:** give each dependency (or class of work) its own limited pool of threads or connections, so when one hangs it uses up only its own pool and everything else keeps working.
>
> **Picture:** a ship divided into watertight compartments: one hole floods one compartment, not the whole ship.

The program models a checkout service with 20 worker threads for 2 seconds (ticks of 50 ms). Each tick brings one payment request (takes one tick) and one recommendations request; recommendations has just hung (each call holds a thread for 5 s). It compares one shared pool with separate pools of 10 + 10.

```java
import java.util.*;                                                             // lists

public class Bulkhead {                                                         // shared pool vs separate pools when one dependency hangs
    static int[] run(boolean separate) {                                        // returns {payments ok, payments rejected, recs started, recs rejected}
        List<Integer> payBusy = new ArrayList<>(), recBusy = new ArrayList<>(); // finish tick of each busy thread, per kind of work
        int payOk = 0, payRej = 0, recOk = 0, recRej = 0;                       // counters
        for (int t = 0; t < 40; t++) {                                          // 40 ticks of 50 ms = 2 s
            final int now = t;                                                  // for the lambdas
            payBusy.removeIf(f -> f <= now); recBusy.removeIf(f -> f <= now);   // threads whose work finished are free again
            boolean recRoom = separate ? recBusy.size() < 10 : payBusy.size() + recBusy.size() < 20; // a thread for recommendations?
            if (recRoom) { recBusy.add(t + 100); recOk++; } else recRej++;      // the hung call holds a thread for 100 ticks
            boolean payRoom = separate ? payBusy.size() < 10 : payBusy.size() + recBusy.size() < 20; // a thread for payment?
            if (payRoom) { payBusy.add(t + 1); payOk++; } else payRej++;        // payment needs one tick
        }                                                                       // end ticks
        return new int[]{payOk, payRej, recOk, recRej};                         // results
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        int[] s = run(false), b = run(true);                                    // shared, then bulkheads
        System.out.println("shared pool of 20:   payments ok " + s[0] + ", rejected " + s[1] + "; recommendation calls stuck " + s[2] + ", rejected " + s[3]); // one pool
        System.out.println("bulkheads 10 + 10:   payments ok " + b[0] + ", rejected " + b[1] + "; recommendation calls stuck " + b[2] + ", rejected " + b[3]); // separate pools
    }                                                                           // end main
}                                                                               // end class
```

```text
shared pool of 20:   payments ok 19, rejected 21; recommendation calls stuck 20, rejected 20
bulkheads 10 + 10:   payments ok 40, rejected 0; recommendation calls stuck 10, rejected 30
```

With one shared pool, the hung recommendations calls took every thread within a second, and **payments, the thing that makes money, started failing** because of a feature nobody needs to check out. With bulkheads, recommendations lost only its own 10 threads; the rest of its calls were refused instantly (show the page without recommendations), and every payment went through.

Bulkheads in practice: separate thread pools or semaphores per dependency (Resilience4j has both kinds), separate connection pools, separate queues and worker fleets per priority, separate clusters for critical and non-critical tenants ("cells"), and Kubernetes resource limits per container. Combine with timeouts and circuit breakers: the bulkhead caps the damage, the timeout frees threads, the breaker stops trying.

## 12. Hedged requests: beating the tail
> **In one line:** if a request hasn't answered by about the 95th-percentile time, send a copy to another replica and use whichever answers first; a few percent extra load cuts the worst latencies dramatically.
>
> **Picture:** in a supermarket, if your queue hasn't moved in a while, your friend joins another queue and whoever reaches a till first pays.

The program uses 10,000 reads where 2% hit a slow replica (200–1,000 ms) and the rest take 10–20 ms. It hedges at the measured p95 of the primary.

```java
import java.util.*;                                                             // arrays

public class Hedging {                                                          // hedged requests on a slow tail
    static long primary(int i) { return (i % 50 == 0) ? 200 + (i % 9) * 100 : 10 + (i * 7 % 11); } // 2% slow
    static long backup(int i) { return (i % 50 == 17) ? 200 + (i % 7) * 100 : 10 + (i * 13 % 11); } // the other replica: slow on different requests

    static long pct(long[] v, double p) {                                       // nearest-rank percentile
        long[] s = v.clone(); Arrays.sort(s);                                   // sorted copy
        return s[(int) Math.ceil(p / 100 * s.length) - 1];                      // the value at that rank
    }                                                                           // end pct

    public static void main(String[] args) {                                    // 10,000 reads
        int n = 10_000; long[] plain = new long[n], hedged = new long[n];       // latencies without and with hedging
        for (int i = 0; i < n; i++) plain[i] = primary(i);                      // only the primary
        long hedgeAt = pct(plain, 95); int extra = 0;                           // send the copy after the p95 time
        for (int i = 0; i < n; i++) {                                           // with hedging
            if (plain[i] <= hedgeAt) hedged[i] = plain[i];                      // answered in time: no copy sent
            else { extra++; hedged[i] = Math.min(plain[i], hedgeAt + backup(i)); } // copy sent at hedgeAt; first answer wins
        }                                                                       // end requests
        System.out.println("hedge after " + hedgeAt + " ms (the p95)");         // the trigger
        for (double p : new double[]{50, 95, 99, 99.9})                         // compare percentiles
            System.out.printf("p%-5s plain %5d ms   hedged %5d ms%n", (p == (int) p ? String.valueOf((int) p) : String.valueOf(p)), pct(plain, p), pct(hedged, p)); // one row
        System.out.printf("extra requests sent: %d (%.1f%% more load)%n", extra, 100.0 * extra / n); // the cost
    }                                                                           // end main
}                                                                               // end class
```

```text
hedge after 20 ms (the p95)
p50    plain    15 ms   hedged    15 ms
p95    plain    20 ms   hedged    20 ms
p99    plain   600 ms   hedged    35 ms
p99.9  plain  1000 ms   hedged    40 ms
extra requests sent: 200 (2.0% more load)
```

The same shape as the paper's BigTable result (1,800 ms → 74 ms at the 99.9th percentile for 2% more requests): the tail collapses because two replicas are rarely slow at the same moment. Cautions:
- **Only for idempotent reads** (or writes with idempotency keys).
- **Cancel the loser** once one answers, and give hedges lower priority, so they don't add load during an overload.
- **Don't hedge when the whole service is slow** (overload): copies make it worse. Cap hedges at a few percent of traffic.
- A cousin, **tied requests**: send to two servers at once, and the one that starts the work tells the other to drop it.

## 13. Graceful degradation, load shedding and health checks
> **In one line:** when parts fail or traffic exceeds capacity, serve a smaller but useful answer and drop the least important work first, instead of failing everything; and let the platform know which instances can take traffic.
>
> **Picture:** a restaurant on a packed night that offers a shorter menu and stops taking table reservations, rather than shutting the doors.

**Degradation examples:**

| If this fails or is slow | Serve instead |
|---|---|
| Recommendations | Popular items, or no carousel |
| Personalised feed ranking | Recent posts in time order |
| Reviews service | Product page without reviews |
| Search suggestions | Plain search box |
| Live inventory | Cached stock with "usually ships in 2 days" |
| Writing to the main database | Queue the write and confirm "processing" |

**Load shedding:** when saturated (queue length, CPU, concurrency limit reached), reject early and cheaply (`503` with `Retry-After`) rather than queuing work that will time out anyway. Shed by **priority**: keep checkout, login and payments; drop prefetching, analytics beacons and background sync first. Use **LIFO or short queues** under overload (requests that waited too long are probably abandoned) and check the deadline before doing work.

**Health checks:**
- **Liveness:** "is the process stuck?" Restart it if not alive. Keep it trivial: never check dependencies here, or a database blip restarts your whole fleet.
- **Readiness:** "can this instance take traffic right now?" (warmed up, connected, not overloaded). Failing readiness removes the instance from the load balancer without killing it.
- **Startup checks** give slow-starting apps time before liveness kicks in.

**Other protections:** feature flags and kill switches for risky features, gradual rollouts (1% → 10% → 50% → 100%) with automatic rollback on SLO burn, and **static stability**: keep working with the last known good configuration if the control plane is down.

## 14. Incidents, on-call and postmortems
> **In one line:** when things break, restore service first (roll back, fail over, shed load), communicate clearly with fixed roles, and afterwards write a blameless postmortem whose action items fix the system, not the person.
>
> **Picture:** a fire crew: one commander, clear jobs, put the fire out first, investigate the cause afterwards without blaming whoever lit the candle.

**During an incident:**
- **Roles:** incident commander (coordinates, decides), operations lead (hands on keyboard), communications lead (status page, stakeholders), scribe (timeline).
- **Mitigate before you diagnose:** roll back the last deploy, flip the feature flag, fail over to another region, add capacity, shed load. Root cause can wait; users can't.
- **Communicate on a schedule** ("next update in 30 minutes"), even if nothing changed.

**Useful numbers:** MTTD (time to detect), MTTA (to acknowledge), MTTR (to restore). Most of the downtime in a typical incident is detection and diagnosis, which is why good SLO alerts, dashboards per service and traces pay off.

**Postmortem template:** summary and impact (users affected, minutes, error budget spent); timeline with times in one zone; root cause and contributing factors (often several: a bug, a missing alert, a risky deploy process); what went well; what went badly; where we got lucky; **action items with owners and dates**, prioritised (prevent, detect faster, mitigate faster). Blameless means asking "how did the system let a reasonable person make this mistake?"

**Practising:** game days and chaos experiments (kill an instance, add latency to a dependency, fail a zone) in a controlled way, to prove that timeouts, breakers, bulkheads and failover work before a real incident tests them.

## 15. Common mistakes
> **In one line:** most reliability failures come from missing timeouts, retries that multiply, shared pools, alerts nobody trusts, and averages that hide the pain.
>
> **Picture:** a house with smoke alarms that beep all day, no fuses, and one water pipe feeding every room.

1. **Watching averages**: the mean was 60 ms while 2% of users waited a second.
2. **Averaging percentiles across servers** instead of merging histograms.
3. **No timeout, or library defaults** of 30–60 s on remote calls.
4. **Timeouts that don't shrink inward**, and no deadline propagation.
5. **Retries at every layer** (27× load), retries without jitter, retrying non-idempotent calls or 4xx errors.
6. **No circuit breakers or fallbacks**, so callers wait on a dead dependency.
7. **One shared thread or connection pool** for all dependencies.
8. **Alerting on causes** (CPU, memory) or on naive thresholds, causing alert fatigue; no runbooks.
9. **SLOs set at 100%**, or SLOs nobody acts on when the budget is gone.
10. **Liveness checks that test dependencies**, restarting the fleet during a database blip.
11. **Hedging during overload**, or without cancelling the loser.
12. **Logs without request or trace ids**, unstructured, or containing secrets.
13. **Postmortems that blame people** and produce no owned action items.

## 16. Every-corner checklist
> **In one line:** questions to answer before you call a system observable and reliable.
>
> **Picture:** a pilot's walk-around before take-off.

- [ ] RED metrics per service and USE metrics per resource, with latency as histograms and percentiles?
- [ ] Structured logs with request and trace ids; sensitive fields scrubbed; retention and sampling set?
- [ ] Distributed tracing with propagated context (`traceparent`) and tail-based sampling of errors and slow requests?
- [ ] SLIs measured near the user; SLOs per user journey (availability and latency); an error-budget policy agreed in advance?
- [ ] Burn-rate alerts (1 h/5 m and 6 h/30 m pages, 3 d ticket) with runbooks; cause-based alerts on dashboards only?
- [ ] A timeout on every remote call based on measured p99.9; deadlines propagated; timeouts shrinking inward?
- [ ] Retries at one layer, only for safe calls and retryable errors, with backoff, jitter and a retry budget?
- [ ] Circuit breakers with fallbacks on every hard dependency, counting slow calls too?
- [ ] Bulkheads: separate pools per dependency and per priority; cells for big tenants?
- [ ] Hedged requests for tail-sensitive idempotent reads, capped and cancellable?
- [ ] Degradation plan per feature; load shedding by priority; concurrency limits?
- [ ] Liveness vs readiness vs startup checks done right?
- [ ] Gradual rollouts with automatic rollback; feature flags and kill switches?
- [ ] Incident roles, status page, postmortem process; regular game days?

## 17. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Metrics, logs and traces: what's each for?**
Metrics: cheap numbers over time for dashboards and alerts (that something is wrong). Traces: one request's path across services (where). Logs: detailed events (why). Linked by trace and request ids.

**Q2. Why percentiles, not averages?**
Latency is skewed; the mean hides the slow tail users feel. In the example the mean was 60 ms but p99 was 1,050 ms. Alert on p99 or "fraction under 300 ms".

**Q3. What is tail latency at scale?**
With fan-out to N servers, the request waits for the slowest: 1 − (1 − p)^N. A 1% slow server makes 63% of 100-way fan-outs slow. Fixes: hedging, partial results, fewer shards per request.

**Q4. SLI vs SLO vs SLA?**
SLI is the measurement (good ÷ total), SLO the internal target (99.9% over 30 days), SLA the contract with penalties (looser, such as 99.5%).

**Q5. What's an error budget for?**
100% − SLO, such as 43.2 minutes per 30 days at 99.9%. It balances speed and reliability: ship freely while budget remains, focus on reliability when it's spent.

**Q6. How do you alert on an SLO?**
Multi-window burn rates: page at 14.4× over 1 hour (confirmed over 5 minutes) and 6× over 6 hours (confirmed over 30 minutes), ticket at 1× over 3 days. Detects outages within minutes and doesn't page for slow leaks.

**Q7. How do you set a timeout?**
From the dependency's measured latency (a bit above p99.9), shorter connect timeouts, and a request deadline propagated so inner calls know the time left; outer timeouts longer than inner timeout × retries.

**Q8. Why are retries dangerous?**
They multiply load during outages, at every layer (3 attempts × 3 layers = 27×). Retry at one layer, with backoff, jitter, a ~10% retry budget, and only for idempotent operations and retryable errors.

**Q9. Explain a circuit breaker.**
Closed: calls go through and failures are counted. Open (failure rate over threshold): fail fast with a fallback. After a wait, half-open: a few trial calls; success closes it, failure re-opens it.

**Q10. What is a bulkhead?**
Separate resource pools per dependency or priority, so one hung dependency exhausts only its own pool. In the example a shared pool rejected 21 of 40 payments; bulkheads rejected none.

**Q11. What are hedged requests?**
Send a duplicate to another replica if the first hasn't answered by about p95; take the first answer, cancel the other. About 2% extra load can collapse p99.9 (the paper: 1,800 → 74 ms).

**Q12. Liveness vs readiness?**
Liveness: is the process healthy enough not to be restarted (no dependency checks). Readiness: should it get traffic now (warm, connected, not overloaded).

## 18. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for bad days.

1. **Dashboards show average latency of 80 ms, but users complain the app is slow.** Look at p99 and p99.9 from histograms, per endpoint and region; find the tail's cause with traces of slow requests.
2. **A search page fans out to 200 shards and its p99 is terrible though each shard looks fine.** Tail amplification; hedge requests at p95, return partial results after a deadline, reduce fan-out with bigger shards or replicas.
3. **The on-call engineer gets 40 pages a week, mostly for CPU spikes.** Replace cause-based pages with SLO burn-rate alerts; move CPU to dashboards; delete alerts nobody acts on.
4. **A slow leak of 0.3% errors went unnoticed for a week.** Add the 3-day burn-rate ticket and a weekly SLO review.
5. **When the recommendations service hung, the checkout API went down.** Shared thread pool and no timeout; add timeouts, a circuit breaker with a fallback, and a bulkhead for that dependency.
6. **An outage got worse as clients and three internal layers all retried.** Retry amplification; retry only at the edge with jittered backoff and a retry budget; inner layers fail fast; honour `Retry-After`.
7. **A request takes 54 seconds to fail.** Nested retries with independent timeouts; propagate a deadline and shrink timeouts inward.
8. **A database blip caused Kubernetes to restart every pod.** Liveness probes checked the database; make liveness trivial and move dependency checks to readiness.
9. **Black Friday traffic is 8× normal and the site is falling over.** Shed low-priority traffic, degrade expensive features, enable queueing for orders, use concurrency limits, scale ahead with load tests.
10. **A bad config push broke all regions at once.** Gradual rollouts region by region with automatic rollback on SLO burn; static stability.
11. **Product wants 99.999% availability for a new feature.** Show the budget (26 seconds a month), the cost, and the dependencies' availabilities multiplied; agree a realistic SLO per user journey.
12. **You can't tell which service made a request slow.** Add distributed tracing with OpenTelemetry, propagate `traceparent`, sample all errors and slow requests.
13. **After an incident, the team wants to fire the engineer who ran the command.** Blameless postmortem: why did the system allow it (no guardrails, no review, no dry run)? Add safeguards as action items.
14. **A dependency answers, but in 20 seconds instead of 50 ms.** Treat slow calls as failures in the circuit breaker; set timeouts from p99.9; hedge if reads are idempotent.

## 19. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `Percentiles`, make 5% of requests slow. What happens to p95 and p99?
2. In `FanOut`, find the largest N where fewer than 10% of requests are slow at p = 1 in 1,000.
3. In `Tracing`, make `tax` take 400 ms. What's the critical path now?
4. In `ErrorBudget`, compute the availability of a chain of 3 services where each has 2 replicas at 99%.
5. In `BurnRate`, add a scenario of 3% errors for 30 minutes. Which rule pages, and when?
6. In `RetryAmplification`, use 5 layers with 2 attempts each. What's the multiplier?
7. In `CircuitBreaker`, make the outage last until second 30. How many trial calls fail?
8. In `Bulkhead`, give recommendations 5 threads and payments 15. What changes?
9. In `Hedging`, hedge at p90 instead of p95. How do the extra load and p99.9 change?
10. Practice set: `day-09-practice-problems.md`.

## 20. Quick revision
> **In one line:** the whole day in a few lines.
>
> **Picture:** the back of a postcard.

- Metrics (that), traces (where), logs (why); RED, USE, golden signals; structured logs with ids.
- Percentiles, not averages: mean 60 ms, p99 1,050 ms. Merge histograms, don't average percentiles.
- Fan-out: 1 − (1 − p)^N; 1% slow at 100 servers → 63%.
- Tracing: spans with parents; find the critical path; promo was 330 of 480 ms.
- SLI good ÷ total; SLO target; SLA contract; 99.9% = 43.2 min per 30 days; dependencies multiply.
- Burn-rate alerts: 14.4× over 1 h + 5 m, 6× over 6 h + 30 m, ticket 1× over 3 d.
- Timeouts from p99.9, deadlines propagated, shrinking inward.
- Retries: one layer, backoff + jitter, ~10% budget (27× → 1.33×).
- Circuit breaker: closed → open → half-open; 6 of 14 calls hit the broken dependency instead of 14.
- Bulkheads saved all 40 payments; hedging at p95 cut p99.9 from 1,000 to 40 ms for 2% more load.
- Degrade gracefully, shed by priority, liveness ≠ readiness, gradual rollouts, blameless postmortems.

---

**Next:** [Day 10: design a URL shortener](day-10-url-shortener.md): the first full classic design, from requirements and estimates to ids, storage, caching, redirects and analytics.
