# Cloud and DevOps Day 12: Observability in the Cloud

**Goal:** be able to answer "what is broken, where, and why" for a Spring Boot service in production: the three signals (logs, metrics, traces) and what each is good for, structured logs with trace IDs, Prometheus metric types and how `rate()` and `histogram_quantile()` really compute, cardinality, distributed tracing and context propagation, OpenTelemetry and its Collector, sampling, SLOs with error budgets and burn-rate alerts, and the AWS-native options. Nothing here talks to a cluster or a cloud, so `kubectl`, `curl` and `aws` commands are marked `# not run`; the calculations are rebuilt as JDK 21 programs, and one sandbox session analyses JSON log lines with real `jq`, `sort` and `awk`.

**Facts used today:** read on 2026-12-05 from official documentation (Prometheus, OpenTelemetry, W3C Trace Context, Spring Boot, Google SRE books), no copies kept. Prometheus collects time series by pulling over HTTP (pushing goes through a gateway); its client libraries offer four core metric types (counter, gauge, histogram, summary); a counter only increases or resets to zero on restart; a classic histogram exposes cumulative `_bucket{le="..."}` series plus `_sum` and `_count`; `histogram_quantile()` assumes observations are spread uniformly inside a bucket (linear interpolation); `rate()` extrapolates to the window edges; labels must not hold unbounded values such as user IDs. W3C Trace Context: the `traceparent` header carries a version, a 16-byte trace ID, an 8-byte parent ID and flags (including "sampled"). OpenTelemetry: signals include traces, metrics, logs and baggage; the Collector is a vendor-agnostic way to receive, process and export telemetry with receivers, processors and exporters; head sampling decides early, tail sampling decides after seeing most of a trace. Spring Boot exposes `/actuator/prometheus` for Prometheus scrapes and supports structured JSON logging (ECS, GELF, Logstash) via `logging.structured.format.console`. Google SRE: the four golden signals are latency, traffic, errors and saturation; the SRE workbook suggests paging at 2% of the error budget in 1 hour (burn rate 14.4) or 5% in 6 hours (burn rate 6), and a ticket at 10% in 3 days (burn rate 1), with a short window (for example 5 minutes for the 1-hour alert) to stop alerts quickly once fixed.

## 1. Monitoring, observability and the three signals
> **In one line:** monitoring tells you *that* something is wrong using known checks; observability lets you ask new questions about *why*, using three signals: metrics (cheap numbers over time, for alerts and trends), logs (detailed events), and traces (one request's path across services).
>
> **Picture:** a car's dashboard warning light (metric), the mechanic's diagnostic printout (log), and a dashcam replay of one journey (trace).

| Signal | Answers | Cost | Example |
|---|---|---|---|
| Metrics | How much, how fast, how often? Trends and alerts | low, fixed per series | `http_server_requests_seconds_count{status="500"}` |
| Logs | What exactly happened in this event? | grows with traffic | `{"level":"ERROR","msg":"payment declined","order":101}` |
| Traces | Where did this request spend its time, across services? | grows with traffic (sampled) | checkout 820 ms: payments 600 ms of it |
| Profiles | Which code uses the CPU or memory? | moderate | a flame graph of the JVM |

Which numbers to watch:

| Method | For | Signals |
|---|---|---|
| Four golden signals (Google SRE) | user-facing services | latency, traffic, errors, saturation |
| RED | request-driven services | rate, errors, duration |
| USE | resources (CPU, disks, pools) | utilisation, saturation, errors |

## 2. Logs that help at 3 a.m.
> **In one line:** write logs as structured JSON with a level, a message, useful fields and the trace ID, so you can filter and join them by machine; keep levels meaningful, never log secrets or personal data, and set retention because logs are usually the biggest observability bill.
>
> **Picture:** a ship's log written in a fixed form (time, position, event, who) instead of a diary: you can search a whole voyage in seconds.

| Practice | Why |
|---|---|
| JSON lines (`logging.structured.format.console=ecs` in Spring Boot) | machines can filter on fields |
| Trace and span IDs in every line | jump from a trace to its logs and back |
| Levels: ERROR = someone must act, WARN = odd but handled, INFO = business events, DEBUG off in prod | alerts and noise stay separate |
| Log events once, at the edge that handles them | no duplicate stack traces at every layer |
| No passwords, tokens, card numbers, full personal data | logs are copied widely and kept long |
| Retention per environment (for example 7 to 30 days hot, archive in S3) | cost control |
| Logs to stdout in containers; an agent ships them | the platform handles files and rotation |

This sandbox session analyses JSON log lines with real `jq`, `sort` and `awk`:

```bash
# sandbox: answer questions from structured logs
printf '%s\n' '{"level":"INFO","path":"/orders","status":200,"ms":42,"trace_id":"t1"}' '{"level":"INFO","path":"/orders","status":200,"ms":55,"trace_id":"t2"}' '{"level":"ERROR","path":"/payments","status":502,"ms":3010,"trace_id":"t3"}' '{"level":"INFO","path":"/payments","status":200,"ms":180,"trace_id":"t4"}' '{"level":"INFO","path":"/orders","status":200,"ms":61,"trace_id":"t5"}' '{"level":"ERROR","path":"/payments","status":502,"ms":2990,"trace_id":"t6"}' > app.log  # six requests
jq -r 'select(.level=="ERROR") | "\(.trace_id) \(.path) \(.status) \(.ms)ms"' app.log  # which requests failed, with trace IDs
jq -sc 'group_by(.path) | map({path: .[0].path, requests: length, errors: (map(select(.status >= 500)) | length)})' app.log  # RED-style counts per endpoint
jq -r '.ms' app.log | sort -n | awk '{a[NR]=$1} END {p=int((NR*50+99)/100); q=int((NR*95+99)/100); print "p50", a[p], "ms; p95", a[q], "ms; max", a[NR], "ms"}'  # nearest-rank percentiles
```

```text
t3 /payments 502 3010ms
t6 /payments 502 2990ms
[{"path":"/orders","requests":3,"errors":0},{"path":"/payments","requests":3,"errors":2}]
p50 61 ms; p95 3010 ms; max 3010 ms
```

From six lines you already know: `/payments` fails with 502 after about 3 s (a downstream timeout), and the trace IDs `t3` and `t6` lead straight to the full traces. Doing that across millions of lines is what Loki, OpenSearch or CloudWatch Logs Insights are for.

## 3. Metrics: counters, gauges, histograms
> **In one line:** a counter only goes up (requests, errors) and you look at its rate; a gauge goes up and down (queue depth, memory); a histogram counts observations into buckets so percentiles can be computed later; labels add dimensions, but every unique label combination is a new time series.
>
> **Picture:** a car's odometer (counter: only up, you care about speed), fuel gauge (gauge), and a speed camera's tally of cars per speed band (histogram).

| Type | Behaviour | Ask it | Micrometer in Spring Boot |
|---|---|---|---|
| Counter | Only increases; resets to 0 on restart | `rate(x[5m])`: per second | `Counter`, automatic `http_server_requests_seconds_count` |
| Gauge | Any value now | current value, `max_over_time` | `Gauge` (pool size, queue depth) |
| Histogram | Cumulative bucket counters + `_sum` + `_count` | `histogram_quantile(0.95, ...)` across instances | `Timer` with `publishPercentileHistogram` |
| Summary | Quantiles computed in the app | the app's own p95 | can't be aggregated across instances |

Prometheus pulls metrics: every 15 to 60 s it scrapes `/actuator/prometheus` on each pod (found by service discovery). Because a counter resets when the app restarts, rates must treat a drop as a reset rather than negative traffic:

```java
public class CounterRate {                                                      // rate() over a counter with a restart
    public static void main(String[] args) {                                    // scrapes every 15 s
        int[] t = {0, 15, 30, 45, 60, 75};                                      // scrape times in seconds
        int[] v = {100, 160, 220, 40, 100, 160};                                // counter values; the pod restarted before t=45
        double naive = (double) (v[v.length - 1] - v[0]) / (t[t.length - 1] - t[0]); // last minus first
        int increase = 0;                                                       // reset-aware total
        for (int i = 1; i < v.length; i++) increase += v[i] >= v[i - 1] ? v[i] - v[i - 1] : v[i]; // a drop means it restarted from 0
        System.out.printf("naive (last - first) / time: %.2f per s (wrong: the restart hid the work)%n", naive); // misleading
        System.out.printf("reset-aware: increase %d over %d s = %.2f per s%n", increase, t[t.length - 1] - t[0], (double) increase / (t[t.length - 1] - t[0])); // like rate()
    }                                                                           // end main
}                                                                               // end class
```

```text
naive (last - first) / time: 0.80 per s (wrong: the restart hid the work)
reset-aware: increase 280 over 75 s = 3.73 per s
```

Prometheus's real `rate()` also extrapolates to the edges of the window, so its numbers differ slightly from this sketch; the reset handling is the part that matters. Always `rate()` a counter before summing across pods: `sum by (uri) (rate(http_server_requests_seconds_count[5m]))`.

**Cardinality:** each distinct set of label values is its own series. `uri="/orders/{id}"` is one series; `uri="/orders/12345"` per order is millions. Never put user IDs, order IDs, emails or raw URLs in labels; put them in logs and traces instead.

| Labels on one metric | Series |
|---|---|
| 5 endpoints × 4 status classes × 30 pods | 600 |
| + `customer_id` with 100,000 customers | 60,000,000 (the monitoring system falls over) |

## 4. Percentiles from histograms
> **In one line:** averages hide the slow requests users notice, so we watch p95 and p99; Prometheus estimates them from bucket counts by finding the bucket the rank falls in and interpolating linearly inside it, so the answer is only as precise as the bucket boundaries.
>
> **Picture:** guessing a runner's finishing time from "between 3 and 4 hours" by assuming runners are spread evenly across that hour.

```java
public class HistQuantile {                                                     // histogram_quantile, step by step
    static double[] le = {0.05, 0.1, 0.25, 0.5, 1.0, Double.POSITIVE_INFINITY}; // bucket upper bounds (seconds)
    static long[] cum = {600, 850, 950, 985, 995, 1000};                        // cumulative counts over 5 minutes

    static double quantile(double q) {                                          // the estimate
        double rank = q * cum[cum.length - 1];                                  // which observation we want
        for (int i = 0; i < le.length; i++) {                                   // find its bucket
            if (cum[i] >= rank) {                                               // the rank falls here
                if (Double.isInfinite(le[i])) return le[i - 1];                 // +Inf bucket: highest finite bound
                double lower = i == 0 ? 0 : le[i - 1];                          // bucket start
                long below = i == 0 ? 0 : cum[i - 1];                           // observations before it
                return lower + (le[i] - lower) * (rank - below) / (cum[i] - below); // linear interpolation
            }                                                                   // end found
        }                                                                       // end buckets
        return Double.NaN;                                                      // unreachable with a +Inf bucket
    }                                                                           // end quantile

    public static void main(String[] args) {                                    // 1,000 requests, 85 s total time
        for (double q : new double[]{0.5, 0.95, 0.99, 0.999})                   // common percentiles
            System.out.printf("p%-5s %.3f s%n", String.valueOf(q * 100).replaceAll("\\.0$", ""), quantile(q)); // estimate
        System.out.printf("average %.3f s (sum / count: looks great, hides the slow tail)%n", 85.0 / 1000); // the trap
    }                                                                           // end main
}                                                                               // end class
```

```text
p50    0.042 s
p95    0.250 s
p99    0.750 s
p99.9  1.000 s
average 0.085 s (sum / count: looks great, hides the slow tail)
```

The p99.9 can only say "at least 1 s", because everything slower sits in the `+Inf` bucket. Choose bucket boundaries around your SLO (for a 300 ms target: 0.1, 0.2, 0.3, 0.5...), so the number you alert on is precise. The PromQL is `histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket[5m])))`: rate the buckets, sum them across pods by `le`, then estimate.

## 5. PromQL, alert rules and dashboards
> **In one line:** a few PromQL shapes cover most needs (rates, error ratios, percentiles, saturation), alert rules turn them into pages with a `for:` duration, and Grafana dashboards show the golden signals per service with links to logs and traces.
>
> **Picture:** a handful of standard recipes that feed the whole restaurant.

| Question | PromQL |
|---|---|
| Requests per second per endpoint | `sum by (uri) (rate(http_server_requests_seconds_count[5m]))` |
| Error ratio | `sum(rate(http_server_requests_seconds_count{status=~"5.."}[5m])) / sum(rate(http_server_requests_seconds_count[5m]))` |
| p95 latency | `histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket[5m])))` |
| JVM heap use | `sum by (pod) (jvm_memory_used_bytes{area="heap"}) / sum by (pod) (jvm_memory_max_bytes{area="heap"})` |
| Connection pool saturation | `hikaricp_connections_active / hikaricp_connections_max` |
| Pods restarting | `increase(kube_pod_container_status_restarts_total[15m]) > 0` |

```yaml
# prometheus rule file: page on symptoms users feel, not on every cause
groups:
  - name: orders
    rules:
      - alert: OrdersHighErrorRate
        expr: |
          sum(rate(http_server_requests_seconds_count{job="orders",status=~"5.."}[5m]))
            / sum(rate(http_server_requests_seconds_count{job="orders"}[5m])) > 0.02
        for: 5m
        labels: { severity: page }
        annotations:
          summary: "orders 5xx above 2% for 5 minutes"
          runbook: "https://wiki.example.com/runbooks/orders-errors"
```

```bash
# not run: these talk to a running app, cluster and Prometheus
curl -s localhost:8080/actuator/prometheus | grep http_server_requests  # what the app exposes
kubectl -n monitoring port-forward svc/prometheus 9090:9090  # open the Prometheus UI locally
curl -s 'localhost:9090/api/v1/query' --data-urlencode 'query=sum(rate(http_server_requests_seconds_count[5m]))'  # run PromQL from the shell
```

Dashboard habit: one dashboard per service with the golden signals at the top (traffic, error ratio, p50/p95/p99, saturation such as CPU, heap and pool use), then dependencies (database, queues), with every panel linking to logs and traces for the same time range.

## 6. Distributed tracing
> **In one line:** a trace is the tree of spans for one request; each span has a trace ID shared by the whole request, its own span ID, a parent, a start and an end; the context travels between services in the W3C `traceparent` header, so the tree can be rebuilt and you can see where the time went.
>
> **Picture:** a parcel's tracking history: one tracking number (trace ID), a scan at every depot (span), each scan saying where it came from (parent).

`traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01` is version `00`, a 16-byte trace ID, the caller's 8-byte span ID (the parent), and flags `01` (sampled). Every service reads it, creates child spans with the same trace ID, and sends a new `traceparent` with its own span ID downstream.

A checkout trace rebuilt from its spans, with each span's own ("self") time, which is its duration minus its children's:

```java
import java.util.*;                                                             // maps and lists

public class TraceTree {                                                        // rebuild a trace and find where time went
    record Span(String id, String parent, String service, String name, int start, int end) {} // one span (ms)

    static List<Span> spans = List.of(                                          // as collected from five services
        new Span("s1", null, "gateway", "POST /checkout", 0, 820),              // the request at the edge
        new Span("s2", "s1", "orders", "createOrder", 10, 810),                 // the orders service
        new Span("s3", "s2", "orders", "SELECT stock", 20, 60),                 // a database read
        new Span("s4", "s2", "payments", "charge", 70, 670),                    // call to payments
        new Span("s5", "s4", "bank-api", "POST /authorize", 90, 650),           // payments calls the bank
        new Span("s6", "s2", "orders", "INSERT order", 680, 720),               // a database write
        new Span("s7", "s2", "notifications", "publish OrderPlaced", 730, 800)); // an event to SNS

    static int selfTime(Span s) {                                               // duration minus children (no overlap here)
        int t = s.end() - s.start();                                            // own duration
        for (Span c : spans) if (s.id().equals(c.parent())) t -= c.end() - c.start(); // minus each child
        return t;                                                               // time spent in this span itself
    }                                                                           // end selfTime

    static void print(Span s, int depth) {                                      // indent by depth
        System.out.printf("%-40s %4d ms  self %4d ms%n", "  ".repeat(depth) + s.service() + ": " + s.name(), s.end() - s.start(), selfTime(s)); // one line
        for (Span c : spans) if (s.id().equals(c.parent())) print(c, depth + 1); // children in start order
    }                                                                           // end print

    public static void main(String[] args) {                                    // root first
        print(spans.get(0), 0);                                                 // the tree
        Span worst = Collections.max(spans, Comparator.comparingInt(TraceTree::selfTime)); // biggest own time
        System.out.printf("most self time: %s %s, %d ms of %d (%d%%)%n", worst.service(), worst.name(), selfTime(worst), 820, selfTime(worst) * 100 / 820); // the culprit
    }                                                                           // end main
}                                                                               // end class
```

```text
gateway: POST /checkout                   820 ms  self   20 ms
  orders: createOrder                     800 ms  self   50 ms
    orders: SELECT stock                   40 ms  self   40 ms
    payments: charge                      600 ms  self   40 ms
      bank-api: POST /authorize           560 ms  self  560 ms
    orders: INSERT order                   40 ms  self   40 ms
    notifications: publish OrderPlaced     70 ms  self   70 ms
most self time: bank-api POST /authorize, 560 ms of 820 (68%)
```

The orders service looks slow from the outside (800 ms), but its own work is 50 ms; most of the time is the external bank API. Without a trace, the orders team might have spent a week tuning SQL. Self time is what to optimise; total time is what users feel.

## 7. OpenTelemetry and the Collector
> **In one line:** OpenTelemetry (OTel) is the vendor-neutral standard for producing telemetry: an API and SDKs (or a zero-code Java agent) create spans, metrics and logs, OTLP carries them, and the Collector receives, processes (batching, sampling, removing secrets, adding Kubernetes labels) and exports them to any backend.
>
> **Picture:** a universal plug adapter and a sorting office: every device plugs in the same way, and the sorting office sends each parcel to whichever courier you choose.

| Piece | Role | For a Spring Boot service |
|---|---|---|
| API / SDK | Create spans and metrics in code | Micrometer Tracing with the OTel bridge, or the OTel SDK directly |
| Java agent | Instruments common libraries without code changes | `-javaagent:opentelemetry-javaagent.jar` covers Spring MVC, JDBC, HTTP clients, Kafka |
| OTLP | The wire protocol (gRPC 4317, HTTP 4318) | apps send to the local Collector |
| Collector | Receivers, processors, exporters, as an agent per node and/or a gateway | batch, tail-sample, scrub, export |
| Semantic conventions | Standard attribute names | `http.request.method`, `http.route`, `db.system` |
| Backends | Store and query | Prometheus/Mimir, Tempo/Jaeger, Loki, or a vendor or AWS service |

```yaml
# otel-collector config: receive OTLP, add k8s metadata, batch, send traces and metrics on
receivers:
  otlp:
    protocols:
      grpc: { endpoint: 0.0.0.0:4317 }
      http: { endpoint: 0.0.0.0:4318 }
processors:
  k8sattributes: {}
  attributes/scrub:
    actions:
      - key: http.request.header.authorization
        action: delete
  batch: {}
exporters:
  otlp/tempo:
    endpoint: tempo.monitoring:4317
    tls: { insecure: true }
  prometheusremotewrite:
    endpoint: http://mimir.monitoring/api/v1/push
service:
  pipelines:
    traces:  { receivers: [otlp], processors: [k8sattributes, attributes/scrub, batch], exporters: [otlp/tempo] }
    metrics: { receivers: [otlp], processors: [k8sattributes, batch], exporters: [prometheusremotewrite] }
```

```yaml
# application.yml (Spring Boot): metrics for Prometheus, traces via OTLP, IDs in logs
management:
  endpoints.web.exposure.include: health,info,prometheus
  metrics.distribution.percentiles-histogram.http.server.requests: true
  tracing.sampling.probability: 1.0
  otlp.tracing.endpoint: http://otel-collector:4318/v1/traces
logging:
  structured.format.console: ecs
```

Sending everything to a local Collector keeps apps simple: changing backends, sampling or scrubbing rules is a Collector config change, not a redeploy of every service.

## 8. Sampling: keeping the traces that matter
> **In one line:** storing every trace is expensive, so we sample; head sampling decides at the start (cheap, but blind to whether the request will fail), tail sampling decides after the trace completes (keeps errors and slow requests, but needs a Collector that buffers whole traces).
>
> **Picture:** a quality inspector who either checks every tenth item at the factory gate before knowing anything about it, or looks at finished items and keeps every broken one plus a few good ones.

```java
public class Sampling {                                                         // head vs tail sampling on 1,000 traces
    public static void main(String[] args) {                                    // deterministic traffic
        int errors = 0, slow = 0, headKept = 0, headErr = 0, headSlow = 0, tailKept = 0, tailErr = 0, tailSlow = 0; // counters
        for (int i = 1; i <= 1000; i++) {                                       // trace number i
            boolean err = i % 97 == 0, sl = !err && i % 50 == 7;                // 10 errors, 20 slow traces
            if (err) errors++; if (sl) slow++;                                  // totals
            if (i % 10 == 3) { headKept++; if (err) headErr++; if (sl) headSlow++; } // head: keep 10%, decided up front
            if (err || sl || i % 20 == 3) { tailKept++; if (err) tailErr++; if (sl) tailSlow++; } // tail: all errors and slow, 5% of the rest
        }                                                                       // end traces
        System.out.printf("traffic: 1000 traces, %d errors, %d slow%n", errors, slow); // what happened
        System.out.printf("head 10%%: kept %d traces, %d of %d errors, %d of %d slow%n", headKept, headErr, errors, headSlow, slow); // blind
        System.out.printf("tail     : kept %d traces, %d of %d errors, %d of %d slow%n", tailKept, tailErr, errors, tailSlow, slow); // targeted
    }                                                                           // end main
}                                                                               // end class
```

```text
traffic: 1000 traces, 10 errors, 20 slow
head 10%: kept 100 traces, 1 of 10 errors, 0 of 20 slow
tail     : kept 80 traces, 10 of 10 errors, 20 of 20 slow
```

Head sampling stored more traces (100 against 80) yet almost none of the interesting ones. Tail sampling (the Collector's `tail_sampling` processor with policies such as "status is error" or "latency over 1 s" plus a small probabilistic share) keeps what you'll actually debug. All spans of one trace must reach the same Collector instance for that decision, which is why tail sampling usually runs in a gateway tier behind a load balancer that routes by trace ID. Metrics are never sampled: they are computed from every request.

## 9. SLOs, error budgets and burn-rate alerts
> **In one line:** an SLO is a target for a user-facing SLI (for example 99.9% of checkout requests succeed over 30 days); the remaining 0.1% is the error budget; alert on how fast the budget is being spent (burn rate), with a long window to prove it's real and a short one to stop paging once it's fixed.
>
> **Picture:** a monthly spending allowance: you don't panic over one coffee, but if you're spending at fourteen times the normal pace, you'll be broke in two days, so someone gets a call.

| Term | Meaning | Example |
|---|---|---|
| SLI | What you measure, as good events ÷ valid events | successful checkout requests ÷ all checkout requests |
| SLO | The target over a window | 99.9% over 30 days |
| Error budget | 1 - SLO | 0.1%, about 43.2 minutes of total outage in 30 days |
| Burn rate | Observed error ratio ÷ budget ratio | 1.44% errors ÷ 0.1% = 14.4 |
| SLA | A contract with penalties, looser than the SLO | 99.5% with service credits |

```java
public class BurnRate {                                                         // multi-window burn-rate alerts
    static final double BUDGET = 0.001;                                         // 99.9% SLO -> 0.1% error budget

    static String check(String name, double threshold, double longRatio, double shortRatio, String action) { // both windows must burn
        double lb = longRatio / BUDGET, sb = shortRatio / BUDGET;               // burn rates
        boolean fire = lb > threshold && sb > threshold;                        // long proves it, short shows it's ongoing
        return String.format("%-28s burn %5.1f / %5.1f vs %4.1f -> %s", name, lb, sb, threshold, fire ? action : "quiet"); // verdict
    }                                                                           // end check

    public static void main(String[] args) {                                    // measured error ratios
        System.out.printf("budget: %.1f minutes of full outage per 30 days%n", 30 * 24 * 60 * BUDGET); // what 0.1% means
        System.out.printf("at burn 14.4 the budget is gone in %.0f hours%n", 30 * 24 / 14.4); // why it pages
        System.out.println(check("fast burn (1 h and 5 m)", 14.4, 0.020, 0.025, "PAGE"));   // a real outage
        System.out.println(check("fast burn, already fixed", 14.4, 0.016, 0.0005, "PAGE")); // the short window has recovered
        System.out.println(check("slow burn (6 h and 30 m)", 6, 0.007, 0.008, "PAGE"));     // a smouldering problem
        System.out.println(check("very slow (3 d and 6 h)", 1, 0.0012, 0.0015, "TICKET"));  // fix during working hours
    }                                                                           // end main
}                                                                               // end class
```

```text
budget: 43.2 minutes of full outage per 30 days
at burn 14.4 the budget is gone in 50 hours
fast burn (1 h and 5 m)      burn  20.0 /  25.0 vs 14.4 -> PAGE
fast burn, already fixed     burn  16.0 /   0.5 vs 14.4 -> quiet
slow burn (6 h and 30 m)     burn   7.0 /   8.0 vs  6.0 -> PAGE
very slow (3 d and 6 h)      burn   1.2 /   1.5 vs  1.0 -> TICKET
```

This replaces dozens of cause-based alerts ("CPU over 80%") with a few symptom-based ones tied to what users feel. CPU, memory and queue depth still belong on dashboards and in tickets, but a page should mean users are hurting now. When the budget is spent, the team slows feature releases and spends time on reliability, which is the point of having a budget.

## 10. Observability on AWS and the full picture
> **In one line:** AWS offers CloudWatch (metrics, logs, alarms, Logs Insights, Container Insights), X-Ray and the AWS Distro for OpenTelemetry for traces, and managed Prometheus and Grafana; whichever backend you pick, keep OpenTelemetry at the edge so you can change it later.
>
> **Picture:** the same plug on every device, whichever power company you sign up with.

| Need | Open-source stack | AWS-managed option |
|---|---|---|
| Metrics | Prometheus (+ Mimir or Thanos for long-term) | Amazon Managed Service for Prometheus, CloudWatch metrics |
| Dashboards | Grafana | Amazon Managed Grafana, CloudWatch dashboards |
| Logs | Loki, OpenSearch | CloudWatch Logs (+ Logs Insights), OpenSearch Service |
| Traces | Tempo, Jaeger | X-Ray, CloudWatch Application Signals |
| Collection | OTel Collector, Fluent Bit | AWS Distro for OpenTelemetry, CloudWatch agent |
| Alerts | Alertmanager | CloudWatch alarms, Managed Prometheus alert manager |

```bash
# not run: these talk to AWS
aws logs tail /eks/orders/app --since 15m --filter-pattern ERROR  # recent error lines
aws logs start-query --log-group-name /eks/orders/app --start-time 1764892800 --end-time 1764896400 --query-string 'fields @timestamp, path, status | filter status >= 500 | stats count() by path'  # Logs Insights query
aws cloudwatch describe-alarms --state-value ALARM           # which alarms are firing
```

The setup for the orders service on EKS, end to end: Spring Boot with Actuator, Micrometer's Prometheus registry and structured ECS logs with trace IDs; the OTel Java agent (or Micrometer Tracing) sending OTLP to a Collector DaemonSet; tail sampling in a Collector gateway; Prometheus scraping `/actuator/prometheus`; logs shipped by Fluent Bit; Grafana dashboards per service with links between metrics, logs and traces; SLO burn-rate alerts routed to on-call with runbook links; log retention and metric cardinality reviewed monthly as part of cost (Day 13).

## 11. Common mistakes
> **In one line:** observability fails through noise (too many alerts and logs), blind spots (averages, missing traces), and runaway cost (cardinality, verbose logs).
>
> **Picture:** a smoke alarm that beeps all day, so everyone ignores it on the day of the fire.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Alerting on every cause (CPU, memory, single errors) | alert fatigue, real pages ignored | page on SLO burn rates; causes go to dashboards and tickets |
| Watching averages | slow tail invisible | p95 and p99 from histograms |
| IDs or raw URLs in metric labels | cardinality explosion, huge bills, crashes | templated routes as labels; IDs in logs and traces |
| `rate()` after `sum()` | counter resets break the result | `sum(rate(...))`, rate first |
| Unstructured log lines | can't filter or aggregate | JSON with fields and trace IDs |
| Logging secrets or personal data | leaks, compliance trouble | scrub at source and in the Collector |
| DEBUG logs in production by default | big bills, slow apps | INFO by default, dynamic levels when needed |
| No trace propagation through queues | traces end at the first async hop | propagate context in message attributes |
| Head sampling only | errors and slow traces missing | tail sampling for errors and latency |
| Histogram buckets that ignore the SLO | imprecise percentiles at the threshold | buckets around the target |
| Dashboards without links to logs and traces | slow investigations | linked panels with the same time range |
| Alerts without runbooks or owners | confusion at 3 a.m. | runbook link and team in every alert |

## 12. Every-corner checklist
> **In one line:** twelve questions before a service is called observable.
>
> **Picture:** the pilot's pre-flight instrument check.

1. Does the service expose RED metrics and saturation (CPU, heap, pools, queues)?
2. Are latency histograms enabled, with buckets around the SLO?
3. Are labels bounded (no IDs, emails or raw URLs)?
4. Are logs structured JSON with trace and span IDs, at sensible levels, free of secrets?
5. Is trace context propagated over HTTP and messaging, through every service?
6. Do telemetry flows go through an OpenTelemetry Collector with batching and scrubbing?
7. Are errors and slow requests kept by tail sampling?
8. Is there an SLO with an error budget for each user-facing journey?
9. Do burn-rate alerts (fast and slow) page the owning team, with runbooks?
10. Does each service have a golden-signals dashboard linked to logs and traces?
11. Are retention periods and cardinality reviewed for cost?
12. Has the setup been tested in a game day (break something, can you find it fast)?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **Monitoring vs observability?** Monitoring checks known conditions and alerts; observability lets you explore unknown problems from rich telemetry (metrics, logs, traces).
2. **What are the four golden signals?** Latency, traffic, errors and saturation.
3. **Counter vs gauge vs histogram?** A counter only increases (use its rate); a gauge is a current value; a histogram counts observations in buckets for percentiles and can be aggregated across instances.
4. **Why are averages misleading for latency?** A few very slow requests barely move the mean but ruin users' experience; p95 and p99 show the tail.
5. **What is cardinality and why does it matter?** The number of unique label combinations; each is a time series, so unbounded labels (IDs) multiply storage and cost and can break the system.
6. **How does distributed tracing work?** Each request gets a trace ID; each operation is a span with a parent; context is propagated in headers (W3C `traceparent`), and the backend rebuilds the tree.
7. **What is OpenTelemetry?** A vendor-neutral standard (API, SDKs, agent, OTLP protocol, Collector) for producing and shipping traces, metrics and logs to any backend.
8. **Head vs tail sampling?** Head decides at the start (cheap, may drop errors); tail decides after the trace ends (keeps errors and slow traces, needs buffering in a Collector).
9. **What is an error budget?** 1 minus the SLO: how much unreliability is allowed in the window; spending it fast triggers alerts and slows releases.
10. **What is a burn-rate alert?** An alert on how many times faster than sustainable the budget is being spent, using a long and a short window, for example 14.4 over 1 hour and 5 minutes.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **Users say checkout is slow but the average latency looks fine.** Look at p95 and p99 from the histogram, split by endpoint and pod, then open slow traces to see which span dominates.
2. **The Prometheus server ran out of memory after a release.** A new label with unbounded values (user ID, full URL). Find the metric with the most series, remove or template the label, and add a cardinality limit in review.
3. **An alert fires 40 times a day and nobody looks any more.** Replace cause alerts with SLO burn-rate pages; turn the rest into dashboard panels or tickets; delete alerts nobody acts on.
4. **A trace stops at the orders service although payments was called through SQS.** Context isn't propagated through the queue. Inject trace context into message attributes on send and extract it on receive (OTel instrumentation for the SQS client does this).
5. **The log bill doubled.** Check top log groups and messages: DEBUG enabled, a noisy loop, health checks logged. Fix the source, sample repetitive logs, set retention, archive to S3.
6. **An incident review found a password in logs.** Rotate it, purge or restrict the logs, add scrubbing in the app and the Collector, and a test that fails on secrets in log output.
7. **The error rate graph dips to zero during deploys.** Counters reset on restart and the query uses raw values or `sum` before `rate`. Use `sum(rate(...))` and check recording rules.
8. **p99 shows exactly 1.0 s all the time.** The value sits in the `+Inf` bucket, so the estimate clamps to the largest finite bound. Add buckets above 1 s.
9. **Errors are visible in metrics but no matching traces exist.** Head sampling at 1% dropped them. Add tail sampling that keeps all error and slow traces.
10. **A slow memory leak causes restarts every two days.** Dashboard heap after GC and restart counts; alert as a ticket on rising trend; take a heap dump before the restart; fix the leak.
11. **Payments shows 99.95% success but the business says many checkouts fail.** The SLI measures the wrong thing (server responses only). Measure the user journey (client-side or end-to-end checkout success) and include timeouts.
12. **The team wants to switch tracing vendors.** If apps emit OTLP to a Collector, change the exporter in the Collector; if they use a vendor SDK, migrate to OTel first.
13. **Alerts fire for a whole hour after an incident is fixed.** The alert uses only a 1-hour window. Add the short window (5 minutes) so it stops once the error rate drops.
14. **A new service launches next week with no observability.** Add Actuator, Micrometer Prometheus registry, structured logs, the OTel agent, a golden-signals dashboard from a template, an SLO and burn-rate alerts before launch.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `CounterRate`, add a second restart at t = 60 (value 30). What's the reset-aware rate?
2. In `HistQuantile`, add a 2.0 s bucket with cumulative count 999. What does p99.9 become?
3. In `TraceTree`, make the bank call 100 ms. Which span now has the most self time?
4. In `Sampling`, raise head sampling to 50%. How many errors are kept?
5. In `BurnRate`, use a 99.5% SLO. Do the four alerts change?
6. Use the sandbox log file: which endpoint has the highest p95 if `/orders` gets one 900 ms request?
7. Then do the [Day 12 practice set](day-12-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Metrics for alerts and trends, logs for details, traces for paths across services.
- Golden signals: latency, traffic, errors, saturation; RED for requests, USE for resources.
- Logs: structured JSON with trace IDs, meaningful levels, no secrets, retention set.
- Counter (rate it, handles resets), gauge, histogram (buckets, `_sum`, `_count`), summary (not aggregatable).
- `histogram_quantile` interpolates linearly inside the bucket; the `+Inf` bucket clamps the answer.
- Cardinality: every label combination is a series; never IDs in labels.
- Traces: trace ID, span ID, parent; W3C `traceparent`; optimise self time.
- OpenTelemetry: SDK or agent, OTLP, Collector (receivers, processors, exporters).
- Sampling: head is blind, tail keeps errors and slow traces.
- SLO + error budget + burn-rate alerts (14.4 over 1 h and 5 m; 6 over 6 h; 1 over 3 d as a ticket).

---

**Next:** [Day 12 practice set](day-12-practice-problems.md), then [Day 13: Cloud cost, security and reliability](day-13-cost-security-reliability.md).
