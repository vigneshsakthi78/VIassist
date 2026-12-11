# System Design Day 44: Design a Distributed Tracing System, Like Jaeger, Zipkin or Grafana Tempo (requirements; estimates for 2 million requests a second: 50 million spans a second, 25 GB/s on the wire and 1.5 PB a week if you kept everything; how long a tail sampler should wait, where a 1-second wait kept 27.7% of error traces and 5 seconds kept 99.3%; why spans must be routed by trace id, where per-span round-robin left 392 of 397 error traces as fragments; adding a collector with mod-N splitting 89.0% of in-flight traces against 12.1% with a ring; clock skew that put a child outside its parent in 98.7% of traces and blamed the wrong service in 65.9%, until each server span was centred in its client span; and what the in-process exporter must do when the collector hangs)

**Goal:**
- Design the system that records how every request moves through hundreds of services, keeps the useful traces, and lets an engineer open one trace or search for slow and failing ones.
- Explain the hard parts: **volume** (tracing everything costs more than the system being traced), **sampling** (keeping errors and slow requests without keeping everything), **getting all of a trace in one place**, **clocks** (every host's clock is a little wrong), and **never slowing the application down**.
- Ready for: "Design Jaeger / Zipkin / a distributed tracing system", "Head or tail sampling, and what does tail sampling cost?", "How do spans from 30 services end up in one trace?", "Why do child spans sometimes start before their parent?", "How do you find the slow service in a trace?", "What happens to the app if the tracing backend goes down?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, with no libraries, on an 8-core Linux box.
- `TracingEstimates`, `TailWindow`, `CollectorRouting` and `ClockSkew` are deterministic (fixed seeds or plain formulas) and each printed the same output on 3 runs (the same md5). Their inputs are **made-up but stated assumptions**; the outputs are exact for those assumptions and show directions and ratios, not facts about any real company.
- `ExporterBackpressure` measures real threads and sleeps, so its numbers change on every run; the ranges in §11 come from 7 runs (6 before the build plus the one pasted).
- How Jaeger, Zipkin, Tempo and the OpenTelemetry Collector and SDKs work, including their defaults, is described **as I know it, not checked here**.
- **Two corrections made while building it:**
  - My first `TailWindow` called a trace "slow" if its last span ended more than a second after its first. That counted every trace with a queue consumer running 5–60 s later: about 6,000 of the 6,377 "slow" traces. Slow now means the user's request took over 1 s (402 traces), and late consumers are counted separately.
  - My first `ExporterBackpressure` reported only latency percentiles. Blocking looked harmless there (p99 about 1.3 ms in every policy), because the stall hit only 8 requests, one per thread. The cost showed up in the request count instead: about a fifth fewer requests served. The lesson reports both (§11).
- Builds on [Day 9](day-09-observability-reliability.md) (metrics, logs, traces), [Backend Day 30](../backend/day-30-observability-slos-tracing.md) (`traceparent`, head vs tail sampling on 200,000 traces), [Day 28](day-28-metrics-monitoring.md) (a write-heavy telemetry pipeline), [Day 24](day-24-distributed-key-value-store.md) (hash rings) and [Day 6](day-06-message-queues-event-driven.md) (Kafka as a buffer).

---

## 1. The problem
> **In one line:** one click becomes calls between dozens of services; a trace records each call as a span, so you can see where the time went and where it failed.
>
> **Picture:** a parcel's tracking history. Every depot scans the parcel in and out with its own clock; the history is only useful if all the scans arrive in one place, in the right order, and someone keeps the history of the parcels that got lost.

- **A trace** is one request's whole journey; **a span** is one step (an HTTP call, a database query), with a start, an end, a parent, a service name and tags.
- **Every service** creates spans with a library (an SDK, today usually OpenTelemetry) and passes the trace id to the next service in a header (`traceparent`, Backend Day 30).
- **The tracing system** collects the spans, joins them by trace id, decides which traces to keep, stores them, and answers "show me trace X" and "show me slow checkout traces from the last hour with an error".
- **Why it's a system design question:** the traffic is as big as all your production traffic put together, nearly all of it is boring, and the system must never hurt the services it watches.

## 2. Key definitions
> **In one line:** the words of every tracing design.
>
> **Picture:** the depot's scanning manual.

| Term | Meaning |
|---|---|
| Span | one timed operation: trace id, span id, parent span id, service, name, start, end, status, tags |
| Trace | all spans with the same trace id: a tree from the root span |
| Root span | the first span, usually at the edge (gateway); it covers the user's wait |
| Client / server span | the caller's view of a call and the callee's view of the same call, on two hosts with two clocks |
| Context propagation | passing trace id and parent span id to the next service (`traceparent`) |
| Head sampling | deciding at the root, before anything happens, whether to keep the trace |
| Tail sampling | deciding after the spans have arrived, seeing errors and durations |
| Decision window | how long a tail sampler waits for a trace's spans before deciding |
| Collector | a server that receives spans from services, batches them and forwards or samples them |
| Exporter (in the app) | the SDK component that queues spans and sends them in batches |
| Clock skew | the difference between two hosts' clocks |
| Critical path | the chain of spans that decided when the request finished |
| Self time | the part of a span's time not covered by a child on the critical path |
| RED metrics | rate, errors, duration per service and operation, often computed from spans |

## 3. Step 1: requirements
> **In one line:** collect everything cheaply, keep the interesting traces, find any kept trace in seconds, and never slow the app.
>
> **Picture:** the wish list from the on-call engineers, and the bill from finance.

**Functional:**
- Services send spans (OpenTelemetry protocol, OTLP, over gRPC or HTTP).
- Keep all traces with errors and all slow traces, plus a small random share of the rest.
- Get a trace by id; search by service, operation, time range, duration, status and tags.
- Show the span tree on a timeline, with the critical path.
- Derive per-service metrics and a service dependency graph from spans.

**Non-functional:**
- Overhead in the app: under about 1% CPU and no added latency; if the backend is down, the app carries on (it loses spans, not requests).
- Ingest at the peak of all services together; a trace searchable within about a minute of finishing.
- Retention: 7 days for kept traces (longer for aggregates).
- Availability: losing some spans is acceptable; losing all error traces for an hour during an incident is not.

**Out of scope (say so):** logs and metrics storage (Day 28), continuous profiling, real-user monitoring in browsers.

## 4. Step 2: estimates
> **In one line:** tracing everything is a petabyte-scale data pipeline; sampling decides the bill, and tail sampling moves the cost from disks to collector memory and network.
>
> **Picture:** weighing every parcel scan in the country, then deciding which ones to file.

```java
// Back-of-the-envelope numbers for a tracing system. Every input is a stated assumption.
public class TracingEstimates {
    public static void main(String[] args) {
        double edgeRps = 2_000_000;          // requests per second at the peak, across all products
        double spansPerReq = 25;             // one request touches ~25 operations (services, DB calls, cache calls)
        double spanBytes = 500;              // one span on the wire before compression: ids, names, times, ~10 tags
        double compress = 5;                 // assumed compression ratio for stored spans
        double peakToAvg = 2;                // daily average is half the peak
        int retentionDays = 7;
        double spansPerSec = edgeRps * spansPerReq;
        System.out.printf("spans at the peak: %,.0f per second (%.1f GB/s on the wire)%n", spansPerSec, spansPerSec * spanBytes / 1e9);
        double perDayAll = spansPerSec / peakToAvg * 86_400;
        System.out.printf("keeping everything: %,.0f billion spans a day, %.2f PB a day compressed, %.1f PB for %d days%n",
                perDayAll / 1e9, perDayAll * spanBytes / compress / 1e15, perDayAll * spanBytes / compress / 1e15 * retentionDays, retentionDays);
        for (double keep : new double[]{0.01, 0.001}) {
            double day = perDayAll * keep * spanBytes / compress;
            System.out.printf("head sampling %.1f%%: %.1f TB a day, %.0f TB for %d days; traces kept per second %,.0f%n", keep * 100, day / 1e12, day * retentionDays / 1e12, retentionDays, edgeRps * keep);
        }
        System.out.println();
        System.out.println("tail sampling: every span must reach a collector and wait there for the decision");
        for (int window : new int[]{5, 10, 30}) {
            double held = spansPerSec * window * spanBytes;
            System.out.printf("  decision after %2d s: %,.0f million spans held at the peak, %.0f GB of collector memory (before overhead), %d collectors of 64 GB at half full%n",
                    window, spansPerSec * window / 1e6, held / 1e9, (int) Math.ceil(held / 32e9));
        }
        double perCollector = 200_000;          // spans a second one collector can parse, buffer and decide on (assumed)
        System.out.printf("  collectors needed for throughput at %,.0f spans/s each: %,.0f; with 30 s buffered that's %.1f GB per collector%n",
                perCollector, spansPerSec / perCollector, spansPerSec * 30 * spanBytes / (spansPerSec / perCollector) / 1e9);
        double keepTail = 0.01 + 0.01 + 0.005;   // 1% errors + 1% slow + 0.5% baseline (assumed, little overlap)
        System.out.printf("tail sampling keeping errors (1%%), slow (1%%) and 0.5%% of the rest: %.1f TB a day stored%n", perDayAll * keepTail * spanBytes / compress / 1e12);
        System.out.println();
        double indexEntriesPerTrace = 25 + 10;  // one per span's (service, operation) and ~10 searchable tags per trace
        double tracesPerDay = edgeRps / peakToAvg * 86_400 * 0.01;
        System.out.printf("index at 1%% sampling: %,.0f million traces a day, %,.0f million index entries a day%n", tracesPerDay / 1e6, tracesPerDay * indexEntriesPerTrace / 1e6);
        System.out.printf("one trace by id: %.0f spans, %.1f KB compressed: one key-value read%n", spansPerReq, spansPerReq * spanBytes / compress / 1e3);
        double ui = 50;                         // trace searches per second by engineers, peak
        System.out.printf("reads: about %.0f searches a second at the busiest; writes: %,.0f spans a second. Writes outnumber reads by %,.0f to 1%n", ui, spansPerSec * 0.01, spansPerSec * 0.01 / ui);
    }
}
```

Real output (JDK 21):

```text
spans at the peak: 50,000,000 per second (25.0 GB/s on the wire)
keeping everything: 2,160 billion spans a day, 0.22 PB a day compressed, 1.5 PB for 7 days
head sampling 1.0%: 2.2 TB a day, 15 TB for 7 days; traces kept per second 20,000
head sampling 0.1%: 0.2 TB a day, 2 TB for 7 days; traces kept per second 2,000

tail sampling: every span must reach a collector and wait there for the decision
  decision after  5 s: 250 million spans held at the peak, 125 GB of collector memory (before overhead), 4 collectors of 64 GB at half full
  decision after 10 s: 500 million spans held at the peak, 250 GB of collector memory (before overhead), 8 collectors of 64 GB at half full
  decision after 30 s: 1,500 million spans held at the peak, 750 GB of collector memory (before overhead), 24 collectors of 64 GB at half full
  collectors needed for throughput at 200,000 spans/s each: 250; with 30 s buffered that's 3.0 GB per collector
tail sampling keeping errors (1%), slow (1%) and 0.5% of the rest: 5.4 TB a day stored

index at 1% sampling: 864 million traces a day, 30,240 million index entries a day
one trace by id: 25 spans, 2.5 KB compressed: one key-value read
reads: about 50 searches a second at the busiest; writes: 500,000 spans a second. Writes outnumber reads by 10,000 to 1
```

- **Volume:** 2 million requests a second × 25 spans = 50 million spans a second, 25 GB/s before compression. Keeping it all for a week is 1.5 PB compressed, more than many companies' entire databases.
- **Head sampling at 1%** cuts storage to 15 TB a week. But it decides before the request runs, so it keeps only about 1% of error traces too (Backend Day 30 kept 99 of 1,030).
- **Tail sampling** keeps the errors and slow traces, and stores 5.4 TB a day with these assumptions. But every span must travel to a collector and wait there. 250 collectors are needed just to parse 50 million spans a second (at an assumed 200,000 each); at that size a 30-second window costs about 3 GB of memory per collector. So the network and CPU of moving every span set the bill, not the memory.
- **Writes against reads:** about 500,000 stored spans a second against a handful of searches a second. Design for writes; reads may take a second.

## 5. Step 3: the API
> **In one line:** a write path that accepts batches of spans, and a read path for one trace and for searches.
>
> **Picture:** the depot's inbox and the enquiry desk.

| Call | Who | Notes |
|---|---|---|
| `Export(ResourceSpans[])` (OTLP over gRPC or HTTP) | SDKs, agents → collectors | batches of spans grouped by service; idempotent enough: a retried batch only duplicates spans, which storage can deduplicate by span id |
| `GET /api/traces/{traceId}` | UI | the whole trace, all spans |
| `GET /api/search?service=checkout&op=POST /pay&minDuration=1s&status=error&start=..&end=..&limit=20` | UI | returns trace ids with a summary (root name, duration, span count) |
| `GET /api/services`, `/api/services/{s}/operations` | UI | the drop-downs; from an index |
| `GET /api/dependencies?start=..&end=..` | UI | service graph: who calls whom, how often, with which error rate |

- **Context propagation** is part of the API too: `traceparent: 00-<trace id>-<parent span id>-<flags>`, where the flags carry the head-sampling decision.

## 6. Step 4: the data model
> **In one line:** spans stored by trace id for "get one trace", and small index rows pointing at trace ids for search.
>
> **Picture:** the parcel files in a cabinet by tracking number, plus index cards by date, depot and problem.

**Span (as stored):** `trace_id (16 bytes), span_id (8), parent_span_id, service, name, kind (client/server/internal/producer/consumer), start_ns, duration_ns, status, attributes (key-value), events (time-stamped logs), links (to other traces, e.g. a batch job)`.

**Tables (a wide-column store, as I know Jaeger's Cassandra schema works in spirit):**

| Table | Key | Value | Used for |
|---|---|---|---|
| `traces` | partition `trace_id`, cluster `span_id` | the span | get one trace: one partition read |
| `service_operation_index` | `(service, operation, hour bucket)`, cluster `start time desc` | `trace_id` | search by service and operation |
| `duration_index` | `(service, operation, hour bucket)`, cluster `duration` | `trace_id` | "slower than 1 s" |
| `tag_index` | `(service, tag key=value, hour bucket)` | `trace_id` | search by a tag, e.g. `http.status_code=500` |
| `services`, `operations` | service | names | the drop-downs |

- **TTL** on every row (7 days) instead of delete jobs.
- **Hour buckets** in the index keys keep partitions from growing forever and let a search touch only the hours asked for.
- **Another design (Grafana Tempo, as I know it):** write traces in large blocks to object storage, find a trace by id with bloom filters and an id index per block, and search with columnar block formats. It's much cheaper per byte, and searches scan blocks instead of reading index rows.

## 7. Step 5: the high-level design
> **In one line:** SDK → local agent → load balancer that routes by trace id → tail-sampling collectors → Kafka → storage writers → trace store and indexes; a query service and UI read them.
>
> **Picture:** depots → regional sorting centres that send each parcel's scans to one desk → a conveyor belt → the archive.

```text
 service + SDK ──spans──► agent / collector tier 1 (per node or per cluster)
   (queue 2,048, batch, drop when full)      │  routes by hash(trace_id)  (§9)
                                             ▼
                              collector tier 2: tail sampling (§8)
                                keep errors, slow, x% of the rest
                                             │ kept spans
                                             ▼
                                     Kafka (spans topic)
                                  ┌──────────┴───────────┐
                                  ▼                      ▼
                           storage writers         span metrics / service graph
                       traces + indexes (TTL)       (count every span, before sampling)
                                  ▲
                         query service + UI  (clock-skew adjustment, critical path: §10)
```

- **Tier 1 is cheap and stateless:** it receives, batches and forwards by trace id. Tier 2 holds traces for the decision window, so it is stateful.
- **Metrics come from every span, before sampling.** Rates, errors and latency histograms per service stay exact even though 97% of traces are thrown away. Exemplars link a histogram bucket to a kept trace (Backend Day 30).
- **Kafka** absorbs storage slowdowns: collectors keep deciding while the writers catch up.
- **The UI** asks the query service, which reads one partition for a trace and fixes clock skew before drawing it (§10).

## 8. Deep dive: how long should the tail sampler wait?
> **In one line:** waiting less than the services' export interval means deciding before most spans arrive; waiting much longer only catches very late spans, and costs memory in proportion to the wait.
>
> **Picture:** a judge who must give a verdict on each case: decide before the witnesses arrive and you miss the evidence; wait a month and the courtroom is full.

```java
import java.util.*;

// A tail sampler decides W seconds after a trace's first span arrives. Spans that arrive later follow the cached decision.
// How long should W be? Simulated: 200,000 traces over 100 s; exporters batch every 0-5 s; 3% of traces have queue consumers that run 5-60 s later.
public class TailWindow {
    record Span(double arrive, boolean error, double start, double end) {}
    public static void main(String[] args) {
        Random r = new Random(4444);
        int n = 200_000; List<List<Span>> traces = new ArrayList<>(n); boolean[] isErr = new boolean[n], isSlow = new boolean[n], hasAsync = new boolean[n], errInAsync = new boolean[n];
        long spansTotal = 0;
        for (int i = 0; i < n; i++) {
            double start = r.nextDouble() * 100;
            double dur = Math.exp(r.nextGaussian() * 0.8 - 2.3);                 // ~0.1 s typical, a long tail
            int k = 5 + r.nextInt(26); List<Span> sp = new ArrayList<>(k);
            boolean async = r.nextDouble() < 0.03; hasAsync[i] = async;
            int errAt = r.nextDouble() < 0.01 ? r.nextInt(k) : -1; isErr[i] = errAt >= 0;
                        for (int s = 0; s < k; s++) {
                double st = s == 0 ? start : start + dur * r.nextDouble() * 0.5;
                double end = s == 0 ? start + dur : st + (start + dur - st) * r.nextDouble();   // span 0 is the root; it covers the request
                if (async && s >= k - 2) { st = start + dur + 5 + r.nextDouble() * 55; end = st + 0.05; }   // the last two spans: a queue consumer much later
                double arrive = end + r.nextDouble() * 5;                        // each service's exporter sends every 5 s
                sp.add(new Span(arrive, s == errAt, st, end));
                if (s == errAt && async && s >= k - 2) errInAsync[i] = true;
            }
            isSlow[i] = dur > 1.0;                                                   // the user waited over 1 s
            sp.sort(Comparator.comparingDouble(Span::arrive));
            traces.add(sp); spansTotal += k;
        }
        int errors = 0, slows = 0, asyncErr = 0, withAsync = 0; for (int i = 0; i < n; i++) { if (hasAsync[i]) withAsync++; if (isErr[i]) errors++; if (isSlow[i]) slows++; if (errInAsync[i]) asyncErr++; }
        System.out.printf("%,d traces, %,d spans; %d with an error (%d of them in a late queue consumer), %,d slow (the request took over 1 s), %,d with a late consumer%n", n, spansTotal, errors, asyncErr, slows, withAsync);
        System.out.println("rule: keep if a span seen so far has an error or lasted over 1 s; else keep 1% by trace id");
        System.out.println();
        System.out.printf("%-8s %-14s %-14s %-22s %-18s %s%n", "window", "errors kept", "slow kept", "spans after decision", "spans held (avg)", "kept traces");
        for (double w : new double[]{1, 2, 5, 10, 30, 60}) {
            int errKept = 0, slowKept = 0, kept = 0, keptStillGrowing = 0; long late = 0; double heldSeconds = 0;
            for (int i = 0; i < n; i++) {
                List<Span> sp = traces.get(i); double first = sp.get(0).arrive(), decide = first + w;
                boolean err = false, slowSeen = false, lateHere = false;
                for (Span s : sp) {
                    if (s.arrive() <= decide) { err |= s.error(); slowSeen |= s.end() - s.start() > 1.0; heldSeconds += decide - s.arrive(); }
                    else { late++; lateHere = true; }
                }
                boolean keep = err || slowSeen || Math.floorMod(i * 0x9E3779B1, 100) == 0;
                if (keep) { kept++; if (lateHere) keptStillGrowing++; }
                if (keep && isErr[i]) errKept++;
                if (keep && isSlow[i]) slowKept++;
            }
            System.out.printf("%5.0f s  %5.1f%% (%4d)  %5.1f%% (%3d)  %6.2f%% (%,9d)   %,10.0f        %,6d (%,d still getting spans)%n", w, 100.0 * errKept / errors, errKept, 100.0 * slowKept / slows, slowKept,
                    100.0 * late / spansTotal, late, heldSeconds / 100, kept, keptStillGrowing);
        }
        System.out.println("(spans held = the average number waiting in collectors at once: span-seconds of waiting / 100 s)");
    }
}
```

Real output (JDK 21):

```text
200,000 traces, 3,499,208 spans; 1970 with an error (10 of them in a late queue consumer), 402 slow (the request took over 1 s), 5,970 with a late consumer
rule: keep if a span seen so far has an error or lasted over 1 s; else keep 1% by trace id

window   errors kept    slow kept      spans after decision   spans held (avg)   kept traces
    1 s   27.7% ( 546)   27.9% (112)   74.43% (2,604,506)        5,463         2,634 (2,633 still getting spans)
    2 s   48.8% ( 961)   53.5% (215)   54.49% (1,906,701)       17,900         3,149 (3,120 still getting spans)
    5 s   99.3% (1957)   95.8% (385)    0.41% (   14,461)       96,387         4,313 (242 still getting spans)
   10 s   99.5% (1960)  100.0% (402)    0.32% (   11,351)      270,759         4,333 (105 still getting spans)
   30 s   99.5% (1960)  100.0% (402)    0.20% (    7,013)      968,764         4,333 (87 still getting spans)
   60 s   99.9% (1969)  100.0% (402)    0.01% (      505)    2,017,383         4,342 (7 still getting spans)
(spans held = the average number waiting in collectors at once: span-seconds of waiting / 100 s)
```

- **Shorter than the export interval loses most of the evidence.** Each service's exporter sends a batch every 0–5 s here, so after 1 s three quarters of the spans hadn't arrived. The sampler kept only 27.7% of error traces and 27.9% of slow ones.
- **About the export interval is the knee.** At 5 s, 99.3% of error traces and 95.8% of slow ones were kept, with 96,387 spans waiting on average.
- **Beyond that, little gain and linear cost.** 60 s kept 9 more error traces than 10 s (1,969 against 1,960), but held 2,017,383 spans at once, 21 times as many as at 5 s. 10 of the error traces had their error in a queue consumer that ran 5–60 s later; those are what a long wait is for.
- **Late spans of kept traces:** after the decision, keep the decision in a small cache (trace id → keep or drop), so late spans follow it. At 5 s, 242 kept traces were still receiving spans after the decision. Storage must accept spans added to a trace later.
- **For very late, asynchronous work** (queue consumers, batch jobs), give the consumer its own trace with a link to the producer's trace, instead of making every trace wait a minute.
- **As I know it,** the OpenTelemetry Collector's tail-sampling processor calls this `decision_wait` (30 s by default), and the SDK's batch span processor exports every 5 s by default, which is why I used 0–5 s here.

## 9. Deep dive: getting a whole trace to one collector
> **In one line:** a sampler can only judge what it sees, so every span of a trace must go to the same collector; route by trace id, and use a ring so that scaling out splits few traces.
>
> **Picture:** sorting post by postcode, so each postman gets every letter for their street; when a postman is added, you redraw as few boundaries as possible.

```java
import java.util.*;

// Tail sampling only works if one collector sees the whole trace. What per-span routing does, and what scaling out does.
public class CollectorRouting {
    static int mix(long x) { x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; return (int) x; }
    public static void main(String[] args) {
        Random r = new Random(4444); int n = 20_000, C = 8;
        long[] id = new long[n]; int[] spans = new int[n]; int[] errSpan = new int[n];
        for (int i = 0; i < n; i++) { id[i] = r.nextLong(); spans[i] = 3 + r.nextInt(18); errSpan[i] = r.nextDouble() < 0.02 ? r.nextInt(spans[i]) : -1; }
        int errTraces = 0; for (int e : errSpan) if (e >= 0) errTraces++;
        System.out.printf("%,d traces, %d collectors, %d traces with one error span; rule: a collector keeps a trace if it saw an error, else 1%% by trace id%n", n, C, errTraces);

        System.out.println();
        System.out.println("== 1. Routing each span: round-robin vs by trace id ==");
        int rr = 0; int errComplete = 0, errPartial = 0, errLost = 0, baseComplete = 0, basePartial = 0;
        for (int i = 0; i < n; i++) {
            int[] col = new int[spans[i]]; for (int s = 0; s < spans[i]; s++) col[s] = rr++ % C;
            Set<Integer> cols = new HashSet<>(); for (int c : col) cols.add(c);
            Set<Integer> keepAt = new HashSet<>();
            for (int c : cols) {
                boolean sawErr = errSpan[i] >= 0 && col[errSpan[i]] == c;
                if (sawErr || Math.floorMod(mix(id[i]), 100) == 0) keepAt.add(c);   // same 1% rule on every collector (by trace id)
            }
            boolean complete = keepAt.containsAll(cols);
            if (errSpan[i] >= 0) { if (complete) errComplete++; else if (keepAt.isEmpty()) errLost++; else errPartial++; }
            else if (!keepAt.isEmpty()) { if (complete) baseComplete++; else basePartial++; }
        }
        System.out.printf("round-robin per span: error traces stored complete %d, only a fragment %d, lost %d; baseline traces complete %d, fragments %d%n", errComplete, errPartial, errLost, baseComplete, basePartial);
        int[] load = new int[C]; long total = 0;
        for (int i = 0; i < n; i++) { load[Math.floorMod(mix(id[i]), C)] += spans[i]; total += spans[i]; }
        int mx = Arrays.stream(load).max().getAsInt(), mn = Arrays.stream(load).min().getAsInt();
        System.out.printf("by trace id: every trace complete on one collector; busiest collector %.3fx the average spans, quietest %.3fx%n", mx * C / (double) total, mn * C / (double) total);

        System.out.println();
        System.out.println("== 2. Adding a 9th collector while traces are in flight ==");
        TreeMap<Integer, Integer> ring8 = new TreeMap<>(), ring9 = new TreeMap<>();
        for (int c = 0; c < 9; c++) for (int v = 0; v < 128; v++) { int p = mix(c * 1_000_003L + v * 7919L + 17); if (c < 8) ring8.put(p, c); ring9.put(p, c); }
        int inFlight = 0, splitMod = 0, splitRing = 0; long spansMoved = 0;
        for (int i = 0; i < n; i++) {
            if (r.nextDouble() >= 0.25) continue;                               // 25% of traces had spans both before and after the change
            inFlight++;
            int h = mix(id[i]);
            if (Math.floorMod(h, 8) != Math.floorMod(h, 9)) splitMod++;
            Map.Entry<Integer, Integer> a = ring8.ceilingEntry(h); if (a == null) a = ring8.firstEntry();
            Map.Entry<Integer, Integer> b = ring9.ceilingEntry(h); if (b == null) b = ring9.firstEntry();
            if (!a.getValue().equals(b.getValue())) splitRing++;
        }
        System.out.printf("in-flight traces %,d: split across two collectors with id %% N: %,d (%.1f%%); with a ring of 128 points per collector: %,d (%.1f%%)%n",
                inFlight, splitMod, 100.0 * splitMod / inFlight, splitRing, 100.0 * splitRing / inFlight);
        int[] l9 = new int[9]; for (int i = 0; i < n; i++) { Map.Entry<Integer, Integer> b = ring9.ceilingEntry(mix(id[i])); if (b == null) b = ring9.firstEntry(); l9[b.getValue()] += spans[i]; }
        System.out.printf("ring with 9 collectors: busiest %.3fx the average, quietest %.3fx%n", Arrays.stream(l9).max().getAsInt() * 9.0 / total, Arrays.stream(l9).min().getAsInt() * 9.0 / total);
    }
}
```

Real output (JDK 21):

```text
20,000 traces, 8 collectors, 397 traces with one error span; rule: a collector keeps a trace if it saw an error, else 1% by trace id

== 1. Routing each span: round-robin vs by trace id ==
round-robin per span: error traces stored complete 5, only a fragment 392, lost 0; baseline traces complete 202, fragments 0
by trace id: every trace complete on one collector; busiest collector 1.047x the average spans, quietest 0.959x

== 2. Adding a 9th collector while traces are in flight ==
in-flight traces 5,006: split across two collectors with id % N: 4,454 (89.0%); with a ring of 128 points per collector: 607 (12.1%)
ring with 9 collectors: busiest 1.134x the average, quietest 0.889x
```

- **Round-robin per span breaks tail sampling.** The collector that saw the error span kept its fragment, while the others, seeing nothing wrong, dropped theirs: 392 of the 397 error traces were stored as fragments. The 5 complete ones were complete only because they were also in the 1% baseline, which every collector computes the same way from the trace id.
- **Routing by trace id:** every trace arrives whole, and the load is even enough (busiest collector 1.047x the average) because trace ids are random.
- **Scaling out mid-traffic:** a trace that's in flight when the routing changes is split between its old and new collector. With `id % N`, going from 8 to 9 collectors moved 89.0% of in-flight traces; with a ring of 128 points per collector, 12.1%, close to the ideal 1/9 = 11.1% (Day 24).
- **What the split costs:** each half is judged alone, like round-robin, for the length of one decision window. Change routing at quiet times, and let the old collector forward late spans of traces it already holds.
- **As I know it,** the OpenTelemetry Collector's load-balancing exporter does this: tier 1 hashes the trace id onto a ring of tier-2 collectors found through DNS or Kubernetes.

## 10. Deep dive: clock skew and the critical path
> **In one line:** each span is timed by its own host's clock; use the client and server spans of the same call to estimate the offset, assuming the network takes as long both ways, and only then work out what made the request slow.
>
> **Picture:** two depots whose clocks disagree: the parcel seems to arrive before it left. If the journey takes as long each way, the midpoints of the two scans tell you how far apart the clocks are.

```java
import java.util.*;

// Spans are timed by each host's own clock. Offsets of up to ±50 ms put children outside their parents and blame the wrong service.
public class ClockSkew {
    static class Span { int host; String svc; double s, e; Span parent; List<Span> kids = new ArrayList<>(); Span server; boolean isClient; double rs, re; }   // true times s,e; recorded rs,re
    static Random r = new Random(4444); static double[] off = new double[40]; static String[] SVC = {"gateway", "orders", "users", "pricing", "stock", "db", "cache", "search"};

    // a server span on host h for service svc, starting at true time t; it does some work and calls children
    static Span server(double t, int depth) {
        Span sv = new Span(); sv.host = r.nextInt(40); sv.svc = SVC[Math.min(7, depth == 0 ? 0 : 1 + r.nextInt(7))]; sv.s = t;
        double cur = t + 0.2 + r.nextDouble() * 2;                               // own work before calling out
        int calls = depth >= 3 ? 0 : r.nextInt(4);
        boolean parallel = r.nextBoolean(); double end = cur;
        for (int c = 0; c < calls; c++) {
            Span cl = new Span(); cl.isClient = true; cl.host = sv.host; cl.svc = sv.svc; cl.parent = sv; sv.kids.add(cl);
            cl.s = parallel ? cur : end;
            double d1 = 0.2 + r.nextDouble() * 1.8, d2 = 0.2 + r.nextDouble() * 1.8; // one-way network times, not equal
            Span child = server(cl.s + d1, depth + 1); child.parent = cl; cl.kids.add(child); cl.server = child;
            cl.e = child.e + d2; end = Math.max(end, cl.e);
        }
        sv.e = end + 0.1 + r.nextDouble() * 3 * (r.nextDouble() < 0.1 ? 10 : 1); // finish work; 10% of servers are slow here
        return sv;
    }
    static void record(Span x) { x.rs = x.s + off[x.host]; x.re = x.e + off[x.host]; for (Span k : x.kids) record(k); }
    static void all(Span x, List<Span> out) { out.add(x); for (Span k : x.kids) all(k, out); }
    // the usual correction: assume the network is equally slow both ways; centre each server span inside its client span
    static void adjust(Span x, double shift, boolean onlyIfViolated) {
        x.rs -= shift; x.re -= shift;
        for (Span k : x.kids) {
            if (x.isClient) {
                double delta = ((k.rs - shift - x.rs) - (x.re - (k.re - shift))) / 2;   // estimated child clock minus parent clock
                boolean violated = k.rs - shift < x.rs || k.re - shift > x.re;
                adjust(k, shift + (onlyIfViolated && !violated ? 0 : delta), onlyIfViolated);
            } else adjust(k, shift, onlyIfViolated);
        }
    }
    // critical path: walk back from a span's end through the child that finished last before the cursor; the rest is the span's own time
    static void critical(Span x, double endCursor, boolean rec, Map<String, Double> self) {
        double cursor = Math.min(endCursor, rec ? x.re : x.e); double start = rec ? x.rs : x.s;
        List<Span> ks = new ArrayList<>(x.kids); ks.sort(Comparator.comparingDouble(k -> -(rec ? k.re : k.e)));
        for (Span k : ks) {
            double ke = rec ? k.re : k.e, ks0 = rec ? k.rs : k.s;
            if (ke <= cursor && ke > start) { self.merge(x.svc, cursor - ke, Double::sum); critical(k, ke, rec, self); cursor = Math.max(start, ks0); }
        }
        self.merge(x.svc, Math.max(0, cursor - start), Double::sum);
    }
    static String blame(Span root, boolean rec) { Map<String, Double> self = new HashMap<>(); critical(root, Double.MAX_VALUE, rec, self); return Collections.max(self.entrySet(), Map.Entry.comparingByValue()).getKey(); }

    public static void main(String[] args) {
        for (int h = 0; h < 40; h++) off[h] = (r.nextDouble() * 2 - 1) * (h < 8 ? 50 : 5);   // 8 hosts drift up to ±50 ms, the rest ±5 ms
        int n = 5000; int violRaw = 0, violOnly = 0, violAll = 0, spansTotal = 0, multiHost = 0;
        double errRaw = 0, errOnly = 0, errAll = 0, maxAll = 0; int blameRaw = 0, blameOnly = 0, blameAll = 0, cnt = 0;
        for (int i = 0; i < n; i++) {
            Span root = server(0, 0); List<Span> sp = new ArrayList<>(); all(root, sp); if (sp.size() < 3) continue; multiHost++;
            String truth = blame(root, false);
            double[][] vs = new double[3][]; int[] viol = new int[3]; double[] err = new double[3]; String[] b = new String[3];
            for (int mode = 0; mode < 3; mode++) {
                record(root);
                double base = root.rs - root.s;                                       // compare with the root's clock
                if (mode == 1) adjust(root, 0, true); if (mode == 2) adjust(root, 0, false);
                boolean v = false; double e = 0, mx = 0;
                for (Span x : sp) {
                    if (x.parent != null && (x.rs < x.parent.rs - 1e-9 || x.re > x.parent.re + 1e-9)) v = true;
                    double d = Math.abs((x.rs - x.s) - base); e += d; mx = Math.max(mx, d);
                }
                viol[mode] = v ? 1 : 0; err[mode] = e / sp.size(); b[mode] = blame(root, true);
                if (mode == 2) maxAll = Math.max(maxAll, mx);
            }
            violRaw += viol[0]; violOnly += viol[1]; violAll += viol[2]; errRaw += err[0]; errOnly += err[1]; errAll += err[2]; cnt++;
            if (!b[0].equals(truth)) blameRaw++; if (!b[1].equals(truth)) blameOnly++; if (!b[2].equals(truth)) blameAll++;
            spansTotal += sp.size();
        }
        System.out.printf("%,d traces with at least one call (%,d spans), 40 hosts: 8 with clocks off by up to ±50 ms, 32 by up to ±5 ms; one-way network 0.2-2 ms%n", cnt, spansTotal);
        System.out.printf("%-38s %-28s %-24s %s%n", "", "traces with a child outside", "mean timing error", "slowest service blamed wrongly");
        System.out.printf("%-38s %,6d (%4.1f%%)              %6.2f ms                %,5d (%4.1f%%)%n", "raw timestamps", violRaw, 100.0 * violRaw / cnt, errRaw / cnt, blameRaw, 100.0 * blameRaw / cnt);
        System.out.printf("%-38s %,6d (%4.1f%%)              %6.2f ms                %,5d (%4.1f%%)%n", "adjust only where a child sticks out", violOnly, 100.0 * violOnly / cnt, errOnly / cnt, blameOnly, 100.0 * blameOnly / cnt);
        System.out.printf("%-38s %,6d (%4.1f%%)              %6.2f ms                %,5d (%4.1f%%)%n", "centre every server in its client", violAll, 100.0 * violAll / cnt, errAll / cnt, blameAll, 100.0 * blameAll / cnt);
        System.out.printf("after centring, the worst timestamp was %.2f ms from the truth (half the difference between the two network directions, added up along the path)%n", maxAll);
    }
}
```

Real output (JDK 21):

```text
3,738 traces with at least one call (75,050 spans), 40 hosts: 8 with clocks off by up to ±50 ms, 32 by up to ±5 ms; one-way network 0.2-2 ms
                                       traces with a child outside  mean timing error        slowest service blamed wrongly
raw timestamps                          3,690 (98.7%)               10.09 ms                2,465 (65.9%)
adjust only where a child sticks out        0 ( 0.0%)                0.36 ms                    0 ( 0.0%)
centre every server in its client           0 ( 0.0%)                0.31 ms                    0 ( 0.0%)
after centring, the worst timestamp was 2.25 ms from the truth (half the difference between the two network directions, added up along the path)
```

- **Small offsets break almost every trace.** Calls inside a data centre take 0.2–2 ms one way, while clocks here were off by up to ±5 ms (and ±50 ms on 8 hosts). In 98.7% of traces some child started before its parent or ended after it.
- **The wrong service gets blamed.** Working out the critical path from raw timestamps named the wrong service as the biggest contributor in 65.9% of traces. That's an engineer opening the wrong team's dashboard during an incident.
- **The correction:** for a call, the client saw it from `cs` to `ce` and the server from `ss` to `se`. Assume the network is as slow each way; then the server's clock is ahead by about `((ss − cs) − (ce − se)) / 2`, and the server's whole subtree is shifted back by that. The error is half the difference between the two directions: the worst timestamp was 2.25 ms off after centring, and the average 0.31 ms.
- **Only where a child sticks out, or always?** Both removed every violation and every wrong blame here. Always centring was slightly more accurate (0.31 against 0.36 ms on average), because hidden skew that doesn't push a child out still distorts the gaps. As I know it, Zipkin's UI adjusts only when it sees a violation.
- **The critical path:** start at the root's end and walk backwards; at each point take the child that finished last before it, follow it, and continue from its start. Time not covered by a child is the span's self time. Parallel calls that finished earlier aren't on the path: making them faster wouldn't help.
- **Better clocks help too:** keep NTP or PTP healthy and alert on drift. The correction above can only remove skew between a client and a server; it can't fix asynchronous spans that have no matching client span.

## 11. Deep dive: the exporter inside the application (timed)
> **In one line:** the tracer must never block the request; a bounded queue that drops spans when full keeps the app fast, while blocking turns a tracing outage into an application outage.
>
> **Picture:** a shop's receipt printer running out of paper: the cashier should keep serving customers and print the receipts later, or not at all, but never stop the till.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// The tracer inside every service hands spans to a background exporter. When the collector stalls for 300 ms,
// what happens to the requests? 8 request threads, 20 spans per request, one exporter thread. Real threads and sleeps.
public class ExporterBackpressure {
    static void run(String policy) throws Exception {
        BlockingQueue<long[]> q = policy.equals("unbounded") ? new LinkedBlockingQueue<>() : new ArrayBlockingQueue<>(2048);
        AtomicLong dropped = new AtomicLong(), exported = new AtomicLong(); AtomicInteger peak = new AtomicInteger();
        long t0 = System.nanoTime(); long runNs = 1_500_000_000L; volatile_stop[0] = false;
        Thread exporter = new Thread(() -> {
            List<long[]> batch = new ArrayList<>(512);
            try {
                while (!volatile_stop[0] || !q.isEmpty()) {
                    long[] first = q.poll(5, TimeUnit.MILLISECONDS); if (first == null) continue;
                    batch.add(first); q.drainTo(batch, 511);
                    long at = (System.nanoTime() - t0) / 1_000_000;
                    Thread.sleep(at >= 500 && at < 800 ? 300 : 2);                // a send takes 2 ms; from 500 to 800 ms the collector hangs
                    exported.addAndGet(batch.size()); batch.clear();
                }
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        exporter.start();
        List<Thread> ws = new ArrayList<>(); ConcurrentLinkedQueue<Long> lat = new ConcurrentLinkedQueue<>();
        for (int w = 0; w < 8; w++) {
            Thread t = new Thread(() -> {
                try {
                    while (System.nanoTime() - t0 < runNs) {
                        long s = System.nanoTime();
                        Thread.sleep(1);                                            // the request's real work
                        for (int k = 0; k < 20; k++) {
                            long[] span = {s, k};
                            switch (policy) {
                                case "block" -> q.put(span);                         // wait for room: the request waits too
                                case "drop" -> { if (!q.offer(span)) dropped.incrementAndGet(); }
                                default -> q.add(span);                              // never full: memory grows instead
                            }
                        }
                        int size = q.size(); peak.accumulateAndGet(size, Math::max);
                        lat.add(System.nanoTime() - s);
                    }
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            ws.add(t); t.start();
        }
        for (Thread t : ws) t.join(); volatile_stop[0] = true; exporter.join();
        double[] ms = lat.stream().mapToDouble(x -> x / 1e6).sorted().toArray();
        System.out.printf("%-9s requests %,6d | latency median %5.2f ms, p99 %6.2f ms, max %6.1f ms, over 10 ms %d | spans dropped %,7d, exported %,9d | peak queue %,7d%n",
                policy, ms.length, ms[ms.length / 2], ms[(int) Math.ceil(ms.length * 0.99) - 1], ms[ms.length - 1], Arrays.stream(ms).filter(x -> x > 10).count(), dropped.get(), exported.get(), peak.get());
    }
    static final boolean[] volatile_stop = {false};
    public static void main(String[] args) throws Exception {
        System.out.println("8 request threads for 1.5 s, 20 spans per request; queue of 2,048 spans (except unbounded); collector hangs from 500 to 800 ms");
        run("block"); run("drop"); run("unbounded");
    }
}
```

Real output (JDK 21):

```text
8 request threads for 1.5 s, 20 spans per request; queue of 2,048 spans (except unbounded); collector hangs from 500 to 800 ms
block     requests  8,884 | latency median  1.06 ms, p99   1.27 ms, max  287.9 ms, over 10 ms 8 | spans dropped       0, exported   177,680 | peak queue   2,040
drop      requests 11,095 | latency median  1.06 ms, p99   1.26 ms, max    2.8 ms, over 10 ms 0 | spans dropped  41,692, exported   180,208 | peak queue   2,048
unbounded requests 11,109 | latency median  1.06 ms, p99   1.26 ms, max    3.6 ms, over 10 ms 0 | spans dropped       0, exported   222,180 | peak queue  44,780
```

Over 7 runs:

| Policy | Requests served in 1.5 s | Max latency | Spans dropped | Peak queue |
|---|---|---|---|---|
| Block (`put`) | 8,769–8,925 | 287.6–288.3 ms | 0 | 2,040 |
| Drop (`offer`), queue 2,048 | 11,040–11,163 | 1.4–10.4 ms | 41,692–42,482 | 2,048 |
| Unbounded queue | 11,071–11,131 | 3.1–4.8 ms | 0 | 44,360–44,780 |

- **Block:** when the collector hung for 300 ms, the queue filled and every request thread waited inside the tracer, about 288 ms each. Only 8 requests saw it (one per thread), so the p99 didn't move, but 19–21% fewer requests were served. In a real server, requests keep arriving while the threads wait, so every request arriving during the hang waits too. A tracing outage became an application outage.
- **Drop:** requests carried on at normal speed (one run had a single 10.4 ms request; the other six stayed under 5 ms, like the unbounded queue); 41,692–42,482 spans were lost during the hang. That's the right default for telemetry. Count the drops as a metric, so you know the traces from that minute are incomplete.
- **Unbounded:** nothing dropped and nothing blocked here, but the queue grew to 44,360–44,780 spans in 300 ms. A hang of a few minutes, instead of 300 ms, would grow it to millions of spans and run the service out of memory: a slower way to crash.
- **As I know it,** the OpenTelemetry SDK's batch span processor uses a bounded queue of 2,048 spans and batches of 512, and drops new spans when the queue is full: the "drop" row. These are the sizes used here.
- **Also:** export from a background thread, with a timeout on every send; never retry forever; and put a local agent or collector on the node, so the app's exporter talks to localhost and the slow network hop is the agent's problem.

## 12. Storage and search
> **In one line:** get-by-id is one partition read; search goes through index rows bucketed by hour, or scans columnar blocks; everything expires by TTL.
>
> **Picture:** files by tracking number and index cards by day; or boxes of files by week, with a quick checklist on each box.

| Choice | Good at | Watch out |
|---|---|---|
| Wide-column (Cassandra, as Jaeger supports) | high write rates, TTL, get-by-id | each searchable field needs its own index table |
| Search engine (Elasticsearch / OpenSearch, as Jaeger supports) | flexible search on tags | heavier to run; index size |
| Object storage + blocks (Tempo, as I know it) | cheapest per byte; get-by-id with bloom filters | search scans blocks; fresh data in ingesters first |
| Columnar database (ClickHouse, as some teams use) | analytics over spans (group by, percentiles) | different query style; merges |

- **Search usually starts from metrics:** an alert on checkout latency → an exemplar trace id → the trace. Free-text search over all spans is rarely needed.
- **Tag indexes are expensive:** index a small allow-list of tags (status code, customer tier, region), not every attribute.
- **Big traces:** cap spans per trace (for example 10,000) to protect storage and the UI from runaway loops.

## 13. Metrics and the service graph from spans
> **In one line:** count every span before sampling, so the numbers stay exact while the stored traces are only examples.
>
> **Picture:** counting every parcel at every depot, while keeping files only for the interesting ones.

- **RED metrics** per service and operation: request rate, error rate, duration histogram. They're computed in tier 1 or tier 2 from all spans, and written to the metrics system (Day 28).
- **Service graph:** each client-server span pair is an edge `caller → callee` with a count, errors and latency. That needs both halves of a call in one place, which routing by trace id gives you.
- **Cardinality:** use the operation name (`GET /orders/{id}`), never the raw URL (`/orders/48213`), or the number of metric series explodes (Backend Day 30).

## 14. Failures
> **In one line:** tracing may lose data, but it must never take the application down, and it should keep error traces even when degraded.
>
> **Picture:** if the archive floods, the depots keep sorting parcels; they just stop sending scans.

| Failure | What happens | Design answer |
|---|---|---|
| Collector tier down | exporters' queues fill | apps drop spans (§11); agents buffer briefly; alert on drops |
| A tier-2 collector dies | traces held in its memory are lost; its ring slice moves | the ring moves about 1/N of traces (§9); accept the loss of one window |
| Kafka or storage slow | writers fall behind | Kafka buffers hours; searches show older data until they catch up |
| Traffic spike (incident) | span volume jumps exactly when traces matter | lower the baseline share first, keep errors; rate-limit per service |
| One service floods spans | a runaway loop sends millions of spans | per-service quotas in tier 1; cap spans per trace |
| Broken context propagation | traces split into many small traces | track the share of root spans per service; a sudden rise means a library lost the header |
| Clock drift | timelines look impossible | skew adjustment (§10); alert on NTP offset |

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the five programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `Random(seed)`, `nextGaussian()` | repeatable random numbers; a bell curve | trace shapes, log-normal durations (§8) |
| `Math.exp`, `Math.floorMod` | e^x; a modulo that's never negative | durations; routing and the 1% rule |
| `TreeMap.ceilingEntry` / `firstEntry` | the next point on the ring, wrapping around | consistent hashing (§9) |
| A 64-bit mixing function (shifts, multiplies) | spreads ids evenly | hashing trace ids |
| Recursion over a tree | visits every span | recording, adjusting, critical path (§10) |
| `ArrayBlockingQueue` / `LinkedBlockingQueue` | bounded / unbounded thread-safe queues | the exporter's queue (§11) |
| `put` / `offer` / `add` | wait for room / fail at once / throw if full (never full when unbounded) | the three policies |
| `poll(timeout)`, `drainTo(list, max)` | wait for a first element; take up to max more | batching in the exporter |
| `AtomicLong`, `AtomicInteger.accumulateAndGet` | counters and a running maximum across threads | drops, exports, peak queue |
| `System.nanoTime()` | an interval clock | request latency |

## 16. Common mistakes
> **In one line:** each of these makes the traces lie, cost a fortune, or hurt the app.
>
> **Picture:** the depot manager's list of past disasters.

1. Tracing everything and storing it all (§4: 1.5 PB a week).
2. Only head sampling, then finding no trace for the error you're debugging.
3. Tail sampling with a decision window shorter than the services' export interval (§8: 27.7% of errors kept at 1 s).
4. Load-balancing spans per span (per request or round-robin) into tail samplers (§9: 392 of 397 error traces fragmented).
5. `id % N` routing, then scaling the collectors (§9: 89.0% of in-flight traces split).
6. Trusting raw timestamps across hosts (§10: 65.9% wrong blame).
7. A tracer that blocks the request thread when its queue is full (§11).
8. An unbounded exporter queue (§11: 44,360–44,780 spans in 300 ms).
9. Computing metrics from sampled traces, so the error rates are wrong.
10. Raw URLs or user ids as span names or metric labels.
11. Making every trace wait for minutes-late queue consumers instead of linking traces.
12. Indexing every attribute.

## 17. Every-corner checklist
> **In one line:** walk through this before calling the design done.
>
> **Picture:** the pre-opening inspection of the sorting centre.

- [ ] Volume estimated: spans a second, bytes, retention, cost of each sampling plan.
- [ ] Sampling: head for the baseline, tail for errors and slow; the decision window above the export interval; a decision cache for late spans.
- [ ] Routing by trace id on a ring; scale-out procedure; late spans forwarded.
- [ ] Metrics and the service graph from all spans, before sampling.
- [ ] App side: bounded queue, drop and count, background export with timeouts, local agent.
- [ ] Storage: get-by-id in one read; hour-bucketed indexes or block search; TTL; spans-per-trace cap.
- [ ] Query: clock-skew adjustment; critical path.
- [ ] Context propagation through HTTP, gRPC, queues and thread pools; links for async work.
- [ ] Failure handling for each tier; per-service quotas; alerts on drops and fragmented traces.
- [ ] Privacy: no secrets or personal data in attributes; scrubbing in the collector.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **What's in a span?** Trace id, span id, parent id, service, name, kind, start, duration, status, attributes, events.
2. **How do spans from many services end up in one trace?** The trace id travels in a header (`traceparent`), and every span carries it; collectors and storage group by it.
3. **Head or tail sampling?** Head is cheap and decided up front, but blind to errors. Tail keeps errors and slow traces, but every span must reach a collector and wait for the decision window. Many systems do both: a head baseline plus tail rules.
4. **What decision window would you pick?** A bit above the services' export interval (5–10 s here), with a decision cache for late spans and links for very late async work (§8).
5. **How do you scale tail samplers?** Two tiers: stateless tier 1 routes by trace id on a ring to stateful tier 2 (§9).
6. **Why do child spans start before their parents?** Clock skew between hosts; fix it at query time by centring each server span within its client span (§10).
7. **How do you find the slow service?** Follow the critical path back from the root's end; sum the self time per service.
8. **What if the tracing backend goes down?** Apps drop spans from a bounded queue and keep serving; never block (§11).
9. **How do you store traces?** Spans partitioned by trace id for one-read lookups; small index tables by service, operation, duration and hour; TTL. Or blocks in object storage with bloom filters.
10. **How do you keep error rates correct if you sample?** Compute metrics from every span before sampling; traces are examples.

## 19. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **"During the outage, we have no traces of the failing requests."** Head sampling only, or the tail samplers were overloaded and dropping. Add error rules in tail sampling, and protect the error traces under load.
2. **"Error traces show up with half their spans missing."** Spans are load-balanced per span, or the routing changed mid-trace (§9). Route by trace id on a ring.
3. **"The timeline shows the database call starting before the request reached the service."** Clock skew (§10). Apply skew adjustment in the query service; check NTP on that host.
4. **"Checkout latency jumped when the tracing cluster had trouble."** The exporter blocks when full (§11). Switch to a bounded queue that drops, and alert on drops.
5. **"The order service ran out of memory at 3 a.m."** An unbounded span queue during a collector outage (§11).
6. **"Our tracing bill is bigger than the service it traces."** Lower the head baseline, tail-sample, cap spans per trace, index fewer tags, and move to object storage.
7. **"Traces for one service suddenly became tiny, one span each."** Context propagation broke (a library upgrade, a new thread pool): watch the share of root spans per service.

## 20. Practice tasks
> **In one line:** do the problems, then check yourself against the model answers.
>
> **Picture:** the drill yard.

**Practice:** [Day 44 practice problems](day-44-practice-problems.md): 3 estimates, 3 designs with model answers, and 6 Java problems.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the card in your pocket on interview day.

- 2 M requests/s × 25 spans = 50 M spans/s, 25 GB/s; keeping all of it = 1.5 PB a week.
- Head = cheap, blind; tail = keeps errors, costs moving every span plus memory for the window.
- Window just above the export interval (1 s: 27.7% errors; 5 s: 99.3%); decision cache; links for async.
- Route by trace id on a ring (round-robin: 392/397 error traces fragmented; mod-N scale-out 89.0% split, ring 12.1%).
- Skew: centre the server in the client, `((ss − cs) − (ce − se)) / 2`; then the critical path (raw: 65.9% wrong blame).
- App exporter: bounded queue, drop and count, never block, never unbounded.
- Metrics from every span; spans by trace id; hour-bucketed indexes; TTL.
