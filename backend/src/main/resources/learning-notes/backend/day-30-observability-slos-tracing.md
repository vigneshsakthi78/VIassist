# Backend Day 30: Observability in depth (latency percentiles and why they can't be averaged, histograms and merging them, SLIs, SLOs and error budgets, burn-rate alerts with several windows, distributed tracing with the W3C traceparent header, spans and context propagation across threads, head vs tail sampling, correlating logs with trace ids, label cardinality, Micrometer and OpenTelemetry in Spring Boot)

**Goal:**
- Answer "is the service healthy for users?" with numbers that are correct: percentiles from histograms, not averages of percentiles.
- Turn a reliability target (an **SLO**) into alerts that page for real incidents and stay quiet otherwise (**burn rates**).
- Follow one request through several services with a **trace id**, keep that id in every log line, and choose what to keep with **sampling**.

**How this was verified, honestly:**
- **Micrometer, OpenTelemetry, Prometheus and Spring Boot are not used on this machine; nothing was installed or downloaded.** Their config is marked `# not run` / `// not run` and described as I know it from their docs (not re-read online today); names vary by version.
- What *was* run with JDK 21 (21.0.13.1) on 6 Dec 2026, with real outputs pasted: percentiles of 182,000 simulated latencies from 3 servers (exact, averaged and from merged histograms); one simulated month of traffic (43.2 million requests, one point per minute) with two incidents checked against six alert rules; **three real HTTP services** on localhost (`com.sun.net.httpserver` + `java.net.http.HttpClient`) passing a W3C `traceparent` header, with a `ThreadLocal` as the logging MDC; and four sampling strategies on 200,000 simulated traces. Seeds are fixed, so the numbers are the same every run.
- Builds on [Day 18](day-18-actuator-logging.md) (Actuator, logs, metrics basics), [Day 26](day-26-performance-pools-virtual-threads.md) (latency, pools) and [Day 29](day-29-resilience-patterns.md) (timeouts and breakers that these signals watch).

---

## 1. Simple explanation
> **In one line:** observability means you can answer new questions about your running system from what it already reports: metrics (how many, how fast), logs (what happened) and traces (where the time went).
>
> **Picture:** a school bus company: the dashboard shows how many buses are late (metrics), each driver keeps a diary (logs), and every child's ticket is stamped at each stop so you can see where one child's trip got stuck (traces).

- **Metrics** are cheap numbers over time: requests per second, error rate, latency histograms. Good for alerts and dashboards.
- **Logs** are events with details. Good for "what exactly happened to this order?".
- **Traces** show one request's path through services, with the time spent in each (**spans**). Good for "why was this request slow?".
- They join up through a shared **trace id**: a metric spike → example traces → those traces' log lines.
- On top of these sit **SLOs**: a promise like "99.9% of requests succeed in under 300 ms over 30 days", and alerts based on how fast you are using up the allowed failures.

## 2. Key definitions
> **In one line:** the words used in every observability discussion.
>
> **Picture:** labels on the bus company's control room wall.

| Term | Meaning |
|---|---|
| Percentile (p99) | The value 99% of measurements are at or below. p50 is the median. |
| Tail latency | The slow end (p99, p99.9): what your unluckiest users feel, and every user of a page with many calls. |
| Histogram | Counts of measurements per bucket (≤5 ms, ≤10 ms, ...). Counts can be **added** across servers and time. |
| Summary | Percentiles computed inside each process. They **cannot** be combined across processes. |
| Counter / gauge | A number that only goes up (requests total) / a number that goes up and down (queue size). |
| Cardinality | The number of distinct label combinations of a metric (each one is a separate time series). |
| SLI | Service level indicator: the measured ratio, e.g. good requests / all requests. |
| SLO | Service level objective: the target for the SLI over a window, e.g. 99.9% over 30 days. |
| SLA | A contract with penalties; usually looser than the SLO. |
| Error budget | What the SLO allows to fail: 0.1% of requests for 99.9%. |
| Burn rate | How fast the budget is being used: error rate / budget rate. 1 = exactly on budget for the window; 14.4 = a 30-day budget gone in about 2 days. |
| Trace / span | One request's whole journey / one timed step in it (a service call, a DB query), with a parent span. |
| traceparent | The W3C header `00-<32 hex trace id>-<16 hex parent span id>-<2 hex flags>`; flag 01 = sampled. |
| Context propagation | Passing the trace context along: in headers between services, and between threads inside one. |
| MDC | Mapped Diagnostic Context: a per-thread map that loggers add to every line (SLF4J/Logback). |
| Head / tail sampling | Decide at the start whether to keep a trace / decide after it ends, seeing errors and latency. |

## 3. Percentiles: never average them, merge histograms instead
> **In one line:** the average hides the slow requests, and the average of each server's p99 is not the p99 of anything; add histogram counts and read the percentile from the total.
>
> **Picture:** three classes' "slowest 1% runners" times can't be averaged into the school's slowest 1%: one small class of slow runners changes the answer depending on how many children each class has.

```java
import java.util.*;

// Why you cannot average percentiles, and why histograms can be merged.
public class Percentiles {
    static double pct(double[] sorted, double q) { // nearest-rank percentile
        int rank = (int) Math.ceil(q * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }
    // bucket upper bounds in ms, like a Prometheus histogram's "le" labels
    static final double[] LE = {5, 10, 25, 50, 100, 250, 500, 1000, 2500, Double.POSITIVE_INFINITY};

    static long[] histogram(double[] xs) {
        long[] c = new long[LE.length];
        for (double x : xs) { int i = 0; while (x > LE[i]) i++; c[i]++; }
        return c;
    }
    // estimate a quantile from bucket counts with linear interpolation inside the bucket
    static double histQuantile(long[] c, double q) {
        long total = 0; for (long v : c) total += v;
        double target = q * total; long cum = 0;
        for (int i = 0; i < c.length; i++) {
            if (cum + c[i] >= target) {
                double lo = i == 0 ? 0 : LE[i - 1], hi = LE[i];
                if (Double.isInfinite(hi)) return lo; // cannot say more than "above lo"
                return lo + (hi - lo) * (target - cum) / c[i];
            }
            cum += c[i];
        }
        return Double.NaN;
    }

    public static void main(String[] args) {
        Random r = new Random(42);
        // 3 servers: two healthy and busy, one slow and quiet
        int[] n = {90_000, 90_000, 2_000};
        double[] median = {20, 20, 400};
        double[][] lat = new double[3][];
        for (int s = 0; s < 3; s++) {
            lat[s] = new double[n[s]];
            for (int i = 0; i < n[s]; i++) lat[s][i] = median[s] * Math.exp(0.5 * r.nextGaussian()); // log-normal
        }
        double sumP99 = 0;
        List<Double> all = new ArrayList<>();
        long[] merged = new long[LE.length];
        for (int s = 0; s < 3; s++) {
            double[] sorted = lat[s].clone(); Arrays.sort(sorted);
            double p99 = pct(sorted, 0.99);
            sumP99 += p99;
            System.out.printf("server %d: %,6d requests, p50 %6.1f ms, p99 %6.1f ms%n", s + 1, n[s], pct(sorted, 0.5), p99);
            for (double x : lat[s]) all.add(x);
            long[] h = histogram(lat[s]);
            for (int i = 0; i < h.length; i++) merged[i] += h[i]; // merging = adding counts
        }
        double[] a = all.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        System.out.printf("average of the three p99s    : %6.1f ms   <- not the p99 of anything%n", sumP99 / 3);
        System.out.printf("true p99 of all %,d requests: %6.1f ms%n", a.length, pct(a, 0.99));
        System.out.printf("p99 from merged histograms   : %6.1f ms   (bucket estimate)%n", histQuantile(merged, 0.99));
        System.out.printf("true p50 %.1f ms, histogram p50 %.1f ms; true p99.9 %.1f ms, histogram p99.9 %.1f ms%n",
            pct(a, 0.5), histQuantile(merged, 0.5), pct(a, 0.999), histQuantile(merged, 0.999));
        System.out.println("merged bucket counts (le=ms): ");
        StringBuilder sb = new StringBuilder();
        long cum = 0;
        for (int i = 0; i < LE.length; i++) { cum += merged[i]; sb.append(String.format("  le=%s cumulative=%,d%n", Double.isInfinite(LE[i]) ? "+Inf" : String.valueOf((int) LE[i]), cum)); }
        System.out.print(sb);
        // the average hides the tail
        double mean = Arrays.stream(a).average().orElse(0);
        System.out.printf("mean of all requests %.1f ms; requests slower than 100 ms: %.2f%%%n", mean,
            100.0 * Arrays.stream(a).filter(x -> x > 100).count() / a.length);
    }
}
```

Real output (JDK 21):

```text
server 1: 90,000 requests, p50   20.0 ms, p99   63.9 ms
server 2: 90,000 requests, p50   20.0 ms, p99   63.9 ms
server 3:  2,000 requests, p50  390.3 ms, p99 1265.9 ms
average of the three p99s    :  464.6 ms   <- not the p99 of anything
true p99 of all 182,000 requests:  200.8 ms
p99 from merged histograms   :  194.1 ms   (bucket estimate)
true p50 20.2 ms, histogram p50 20.8 ms; true p99.9 753.0 ms, histogram p99.9 882.4 ms
merged bucket counts (le=ms): 
  le=5 cumulative=493
  le=10 cumulative=14,846
  le=25 cumulative=121,091
  le=50 cumulative=174,014
  le=100 cumulative=179,867
  le=250 cumulative=180,366
  le=500 cumulative=181,405
  le=1000 cumulative=181,945
  le=2500 cumulative=182,000
  le=+Inf cumulative=182,000
mean of all requests 27.3 ms; requests slower than 100 ms: 1.17%
```

What it shows:
- Two busy healthy servers and one quiet slow one. **Averaging the three p99s gave 464.6 ms; the real p99 of all requests is 200.8 ms.** The average gives every server equal weight, whatever its traffic. In other cases it can be far too low: it has no meaning either way.
- **Merging histograms works:** adding the bucket counts and reading p99 gave 194.1 ms, close to the true 200.8 ms. The error comes from the bucket width (here the answer sits in the 100–250 ms bucket and is interpolated linearly), so **choose bucket edges near your SLO threshold** (e.g. 250 and 300 ms if the SLO is 300 ms).
- The p99.9 estimate (882 vs 753 ms) is worse because its bucket (500–1000 ms) is wide. A histogram can always answer "what fraction was ≤ 250 ms?" **exactly** when 250 is an edge: that is the SLI you usually want.
- **The mean (27.3 ms) looks fine while 1.17% of requests take over 100 ms.** Report percentiles, not the mean.
- Summaries (percentiles computed in each process) can't be combined; histograms can, which is why the Prometheus guidance, as I know it, prefers histograms for anything you aggregate across instances.
- Why tails matter: a page that makes 50 calls in parallel waits for the slowest; if each call is slow 1% of the time, 1 − 0.99^50 ≈ **39.5%** of pages hit at least one slow call.

## 4. SLOs, error budgets and burn-rate alerts
> **In one line:** alert on how fast you are spending the month's allowed failures, checked over a long and a short window together, instead of on raw error rates.
>
> **Picture:** a monthly pocket-money budget: one big spend in an hour or steady overspending for days should both make a parent look; buying one sweet should not.

```java
import java.util.*;

// SLO 99.9% good requests over 30 days. Compare alert rules on one simulated month (1 point per minute).
public class BurnRate {
    static final int MIN = 30 * 24 * 60;
    static final double SLO = 0.999, BUDGET = 1 - SLO;

    public static void main(String[] args) {
        Random r = new Random(7);
        long[] total = new long[MIN], bad = new long[MIN];
        for (int m = 0; m < MIN; m++) {
            total[m] = 1000;
            double p = 0.0003;                                        // normal background errors
            if (m % 1440 == 600 && r.nextInt(3) == 0) p = 0.05;       // short 1-minute spikes some days
            if (m >= 10 * 1440 && m < 10 * 1440 + 20) p = 0.20;       // incident A: 20% errors for 20 min
            if (m >= 20 * 1440 && m < 22 * 1440) p = 0.004;           // incident B: slow leak, 0.4% for 2 days
            long b = 0; for (int i = 0; i < 1000; i++) if (r.nextDouble() < p) b++;
            bad[m] = b;
        }
        long[] cT = new long[MIN + 1], cB = new long[MIN + 1];
        for (int m = 0; m < MIN; m++) { cT[m + 1] = cT[m] + total[m]; cB[m + 1] = cB[m] + bad[m]; }
        long allBad = cB[MIN], allT = cT[MIN];
        System.out.printf("month: %,d requests, %,d bad = %.4f%% ; budget %,d bad requests; budget used %.0f%%%n",
            allT, allBad, 100.0 * allBad / allT, (long) (BUDGET * allT), 100.0 * allBad / (BUDGET * allT));

        String[] names = {"error rate > 0.1% over 1 min", "error rate > 1% over 5 min",
            "burn 14.4x over 1h AND 5m", "burn 6x over 6h AND 30m", "page: either of the two above", "ticket: burn 1x over 3d AND 6h"};
        for (int rule = 0; rule < names.length; rule++) {
            int pages = 0; boolean firing = false; int firstA = -1, firstB = -1;
            for (int m = 0; m < MIN; m++) {
                boolean f = switch (rule) {
                    case 0 -> burn(cT, cB, m, 1) > 1;
                    case 1 -> burn(cT, cB, m, 5) > 10;
                    case 2 -> burn(cT, cB, m, 60) > 14.4 && burn(cT, cB, m, 5) > 14.4;
                    case 3 -> burn(cT, cB, m, 360) > 6 && burn(cT, cB, m, 30) > 6;
                    case 4 -> (burn(cT, cB, m, 60) > 14.4 && burn(cT, cB, m, 5) > 14.4) || (burn(cT, cB, m, 360) > 6 && burn(cT, cB, m, 30) > 6);
                    default -> burn(cT, cB, m, 3 * 1440) > 1 && burn(cT, cB, m, 360) > 1;
                };
                if (f && !firing) pages++;
                if (f && firstA < 0 && m >= 10 * 1440 && m < 10 * 1440 + 120) firstA = m - 10 * 1440;
                if (f && firstB < 0 && m >= 20 * 1440 && m < 22 * 1440 + 60) firstB = m - 20 * 1440;
                firing = f;
            }
            System.out.printf("%-38s alerts %4d | incident A found after %s | incident B found after %s%n", names[rule], pages,
                firstA < 0 ? "never" : firstA + 1 + " min", firstB < 0 ? "never" : firstB + 1 + " min");
        }
        System.out.printf("incident A used %.1f%% of the month's budget, incident B used %.1f%%%n",
            100.0 * (cB[10 * 1440 + 20] - cB[10 * 1440]) / (BUDGET * allT), 100.0 * (cB[22 * 1440] - cB[20 * 1440]) / (BUDGET * allT));
    }
    // burn rate over the last w minutes ending at minute m: (bad/total) / budget
    static double burn(long[] cT, long[] cB, int m, int w) {
        int from = Math.max(0, m + 1 - w);
        long t = cT[m + 1] - cT[from], b = cB[m + 1] - cB[from];
        return t == 0 ? 0 : (double) b / t / BUDGET;
    }
}
```

Real output (JDK 21):

```text
month: 43,200,000 requests, 27,834 bad = 0.0644% ; budget 43,200 bad requests; budget used 64%
error rate > 0.1% over 1 min           alerts 1656 | incident A found after 1 min | incident B found after 1 min
error rate > 1% over 5 min             alerts    6 | incident A found after 1 min | incident B found after never
burn 14.4x over 1h AND 5m              alerts    1 | incident A found after 5 min | incident B found after never
burn 6x over 6h AND 30m                alerts    1 | incident A found after 11 min | incident B found after never
page: either of the two above          alerts    1 | incident A found after 5 min | incident B found after never
ticket: burn 1x over 3d AND 6h         alerts    2 | incident A found after 15 min | incident B found after 785 min
incident A used 9.1% of the month's budget, incident B used 26.4%
```

What it shows:
- The month had 43.2 million requests; a 99.9% SLO allows **43,200 bad ones**. Normal noise plus the two incidents used 64% of it.
- **"Error rate > 0.1% over 1 minute" alerted 1,656 times**: noise sends 1-minute error rates over the line again and again, so people learn to ignore it. That alert is worse than none.
- **"> 1% over 5 minutes"** alerted 6 times (5 for harmless 1-minute spikes) and **never saw incident B**, the slow leak at 0.4% for two days that used **26.4% of the budget**, more than the loud incident A (9.1%).
- **Burn rate 14.4 over 1 hour AND 5 minutes** paged once, for incident A, after 5 minutes. 14.4 means "2% of a 30-day budget in 1 hour". The short window makes the alert **stop** soon after the problem ends; the long one stops spikes from paging.
- **Burn rate 6 over 6 hours AND 30 minutes** (5% of the budget in 6 hours) caught A too, later (11 min).
- **Neither page rule caught B** (its burn rate is only 4). The **ticket** rule, burn 1 over 3 days AND 6 hours, found it after 785 minutes (about 13 hours): not urgent enough to wake someone, but a ticket for the day shift. (Its 2 alerts are A and B; and the 1-minute rule "finding" B after 1 minute is just its noise firing that minute.)
- These thresholds (14.4/1h, 6/6h, 1/3d) are the ones from Google's SRE Workbook, as I know it; tune them to your traffic. **A low-traffic service** needs care: with 10 requests an hour, one failure is a 10% error rate.
- **Error budget policy:** when the budget is spent, the team slows releases and spends time on reliability; when there is plenty left, it can take more risk. The budget turns "is it reliable enough?" into a number both product and engineering accept.

## 5. Distributed tracing: one id through every service and thread
> **In one line:** the first service creates a trace id; every call passes it on in the `traceparent` header with its own span id as the parent; every log line includes it.
>
> **Picture:** a parcel's tracking number, stamped at every depot; each depot writes "received from depot X".

```java
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;

// Three real HTTP services on localhost: gateway -> orders -> payments.
// The W3C "traceparent" header carries the trace id across them; a ThreadLocal plays the role of the logging MDC.
public class TraceContext {
    record Ctx(String traceId, String spanId, boolean sampled) {
        String header() { return "00-" + traceId + "-" + spanId + "-" + (sampled ? "01" : "00"); }
        static Ctx parse(String h) {                       // version-traceid(32 hex)-parentid(16 hex)-flags
            if (h == null) return null;
            String[] p = h.split("-", -1);
            if (p.length != 4 || !p[0].equals("00") || !p[1].matches("[0-9a-f]{32}") || !p[2].matches("[0-9a-f]{16}")
                || !p[3].matches("[0-9a-f]{2}") || p[1].equals("0".repeat(32)) || p[2].equals("0".repeat(16))) return null;
            return new Ctx(p[1], p[2], (Integer.parseInt(p[3], 16) & 1) == 1);
        }
    }
    static final Random IDS = new Random(1);                 // seeded so the printed ids are the same every run
    static synchronized String hex(int bytes) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < bytes; i++) sb.append(String.format("%02x", IDS.nextInt(256))); return sb.toString(); }
    static final ThreadLocal<Ctx> MDC = new ThreadLocal<>();
    static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());
    static void log(String service, String msg) {
        Ctx c = MDC.get();
        LOG.add(String.format("%-8s trace=%s span=%s %s", service, c == null ? "-".repeat(8) : c.traceId().substring(0, 8), c == null ? "-".repeat(4) : c.spanId().substring(0, 4), msg));
    }
    static final HttpClient HTTP = HttpClient.newHttpClient();

    static HttpServer service(String name, int port, String next) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        s.createContext("/", ex -> {
            Ctx parent = Ctx.parse(ex.getRequestHeaders().getFirst("traceparent"));
            // continue the caller's trace, or start a new one; each service gets its own span id
            Ctx mine = parent == null ? new Ctx(hex(16), hex(8), true) : new Ctx(parent.traceId(), hex(8), parent.sampled());
            MDC.set(mine);
            try {
                log(name, parent == null ? "no valid traceparent -> new trace" : "child of span " + parent.spanId().substring(0, 4));
                String body = name;
                if (next != null) {
                    var req = HttpRequest.newBuilder(URI.create(next)).header("traceparent", mine.header()).build();
                    body += " > " + HTTP.send(req, HttpResponse.BodyHandlers.ofString()).body();
                }
                byte[] b = body.getBytes();
                ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close();
            } catch (InterruptedException e) { throw new RuntimeException(e); }
            finally { MDC.remove(); }                         // pool threads are reused: always clear
        });
        s.setExecutor(Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        s.start();
        return s;
    }

    public static void main(String[] args) throws Exception {
        var pay = service("payments", 18093, null);
        var ord = service("orders", 18092, "http://127.0.0.1:18093/");
        var gw = service("gateway", 18091, "http://127.0.0.1:18092/");
        try {
            String r1 = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/")).build(), HttpResponse.BodyHandlers.ofString()).body();
            System.out.println("1) request without a header: " + r1);
            LOG.forEach(System.out::println); LOG.clear();
            String incoming = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00";
            HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/")).header("traceparent", incoming).build(), HttpResponse.BodyHandlers.ofString());
            System.out.println("2) caller sends " + incoming + " (not sampled):");
            LOG.forEach(System.out::println); LOG.clear();
            HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/")).header("traceparent", "00-xyz-1-01").build(), HttpResponse.BodyHandlers.ofString());
            System.out.println("3) caller sends a broken header 00-xyz-1-01:");
            LOG.forEach(System.out::println); LOG.clear();
        } finally { gw.stop(0); ord.stop(0); pay.stop(0); }

        // 4) a ThreadLocal does not follow work handed to another thread
        ExecutorService pool = Executors.newFixedThreadPool(1);
        MDC.set(new Ctx("a1b2c3d4" + "0".repeat(24), "1111222233334444", true));
        pool.submit(() -> log("async", "plain submit: context lost")).get();
        Ctx captured = MDC.get();
        Runnable task = () -> log("async", "wrapped submit: context carried");
        pool.submit(() -> { MDC.set(captured); try { task.run(); } finally { MDC.remove(); } }).get();
        MDC.remove(); pool.shutdown();
        System.out.println("4) handing work to a thread pool:");
        LOG.forEach(System.out::println);
        System.out.println("parse checks: " + (Ctx.parse("00-" + "0".repeat(32) + "-00f067aa0ba902b7-01") == null ? "all-zero trace id rejected" : "accepted")
            + ", " + (Ctx.parse("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01").sampled() ? "flags 01 = sampled" : "?"));
    }
}
```

Real output (JDK 21):

```text
1) request without a header: gateway > orders > payments
gateway  trace=bb196868 span=f2e9 no valid traceparent -> new trace
orders   trace=bb196868 span=4b5e child of span f2e9
payments trace=bb196868 span=a80a child of span 4b5e
2) caller sends 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00 (not sampled):
gateway  trace=4bf92f35 span=b173 child of span 00f0
orders   trace=4bf92f35 span=beb4 child of span b173
payments trace=4bf92f35 span=93f4 child of span beb4
3) caller sends a broken header 00-xyz-1-01:
gateway  trace=02ae297c span=6ef3 no valid traceparent -> new trace
orders   trace=02ae297c span=971c child of span 6ef3
payments trace=02ae297c span=fbf6 child of span 971c
4) handing work to a thread pool:
async    trace=-------- span=---- plain submit: context lost
async    trace=a1b2c3d4 span=1111 wrapped submit: context carried
parse checks: all-zero trace id rejected, flags 01 = sampled
```

What it shows:
- **1)** No header arrived, so the gateway started a trace (`bb196868...`). Orders and payments **kept the same trace id**, each with its own span id, and logged the parent span: that's enough to draw the tree gateway → orders → payments.
- **2)** The caller's trace id (`4bf92f35...`) and its "not sampled" flag (`00`) were carried through all three. Everyone keeps the **caller's** decision, so a trace is kept everywhere or nowhere.
- **3)** A broken header (`00-xyz-1-01`) was rejected and a new trace started, as the W3C spec says to do, as I know it. An all-zero trace id is invalid too. Never trust or reflect a header you didn't validate.
- **4)** A `ThreadLocal` (which is how MDC works) **does not follow work given to another thread**: the plain `submit` logged no trace id. Capturing the context and setting it inside the task fixed it. With `@Async`, `CompletableFuture`, Reactor, Kafka listeners and virtual threads you need the same thing: a context-propagating executor or library support (Micrometer's context propagation, as I know it). Also **clear** the ThreadLocal in `finally`, or a reused pool thread logs the previous request's id.
- In real systems you don't write this yourself: the OpenTelemetry agent or Micrometer Tracing creates spans, sets headers on `RestClient`/`WebClient`/Kafka calls and fills the MDC. You still have to know it, because the gaps (thread pools, custom clients, message queues) are where traces break.
- Across a **message queue**, put the context in the message headers (Kafka record headers); the consumer's span links to the producer's.

## 6. Sampling: keep the traces that matter
> **In one line:** keeping every trace costs too much; decide once per trace (head) and pass the decision on, or decide at the end (tail) to keep every error and slow trace.
>
> **Picture:** a bus company can't film every trip; filming 10% of trips at random misses most crashes, but keeping the dashcam footage of every trip that ended badly misses none.

```java
import java.util.*;

// 200,000 requests, each a trace through 4 services. 0.5% fail, 1% are slow (> 1 s).
public class Sampling {
    public static void main(String[] args) {
        Random r = new Random(3);
        int n = 200_000, services = 4;
        boolean[] err = new boolean[n], slow = new boolean[n];
        int errors = 0, slows = 0;
        for (int i = 0; i < n; i++) { err[i] = r.nextDouble() < 0.005; slow[i] = r.nextDouble() < 0.01; if (err[i]) errors++; if (slow[i]) slows++; }
        System.out.printf("%,d traces, %,d with an error, %,d slow%n", n, errors, slows);

        // A) each service decides on its own with 10% -> a trace is complete only if all 4 kept it
        int complete = 0, partial = 0;
        for (int i = 0; i < n; i++) { int kept = 0; for (int s = 0; s < services; s++) if (r.nextDouble() < 0.10) kept++; if (kept == services) complete++; else if (kept > 0) partial++; }
        System.out.printf("A) independent 10%% per service : complete %,6d traces, partial (broken) %,6d%n", complete, partial);

        // B) head sampling: the first service decides 10%, the flag travels in traceparent
        int keptB = 0, errB = 0, slowB = 0;
        for (int i = 0; i < n; i++) if (r.nextDouble() < 0.10) { keptB++; if (err[i]) errB++; if (slow[i]) slowB++; }
        System.out.printf("B) head sampling 10%%            : kept %,6d traces, errors kept %4d of %d, slow kept %4d of %d%n", keptB, errB, errors, slowB, slows);

        // C) tail sampling: buffer the whole trace, decide at the end: keep all errors and slow ones + 1% of the rest
        int keptC = 0, errC = 0, slowC = 0;
        for (int i = 0; i < n; i++) if (err[i] || slow[i] || r.nextDouble() < 0.01) { keptC++; if (err[i]) errC++; if (slow[i]) slowC++; }
        System.out.printf("C) tail: errors+slow+1%% of rest : kept %,6d traces, errors kept %4d of %d, slow kept %4d of %d%n", keptC, errC, errors, slowC, slows);

        // D) deterministic head sampling from the trace id: every service computes the same answer, no flag needed
        int agree = 0;
        for (int i = 0; i < 10_000; i++) {
            long traceId = r.nextLong();
            boolean first = Long.remainderUnsigned(traceId, 100) < 10;
            boolean last = Long.remainderUnsigned(traceId, 100) < 10;  // computed again by another service
            if (first == last) agree++;
        }
        System.out.printf("D) keep if traceId %% 100 < 10   : services agree on %,d of 10,000 traces%n", agree);
    }
}
```

Real output (JDK 21):

```text
200,000 traces, 1,030 with an error, 2,003 slow
A) independent 10% per service : complete     24 traces, partial (broken) 68,737
B) head sampling 10%            : kept 19,975 traces, errors kept   99 of 1030, slow kept  208 of 2003
C) tail: errors+slow+1% of rest : kept  4,986 traces, errors kept 1030 of 1030, slow kept 2003 of 2003
D) keep if traceId % 100 < 10   : services agree on 10,000 of 10,000 traces
```

What it shows:
- **A)** Each of 4 services keeping 10% **on its own** left only **24 complete traces** out of 200,000 (0.1^4 = 0.01%) and 68,737 broken ones. That's why the decision must be made once and propagated (the `sampled` flag) or computed the same way everywhere.
- **B)** Head sampling at 10% kept ~20,000 traces but **only 99 of the 1,030 error traces** and 208 of 2,003 slow ones: the interesting traces are rare, so random sampling keeps few of them.
- **C)** Tail sampling (keep all errors and slow traces + 1% of the rest) kept **fewer traces (4,986) and every error and slow trace**. The price: spans must be **buffered** (in a collector) until the trace ends, which needs memory, and all spans of a trace must reach the same collector.
- **D)** Head sampling by the trace id (`id % 100 < 10`) gives the same answer in every service without a flag. The OpenTelemetry "trace id ratio" sampler works this way, as I know it.
- Metrics don't need sampling: count **every** request in counters and histograms, and keep sampled traces as examples (**exemplars** link a histogram bucket to a trace id, as I know Prometheus/OpenMetrics support).

## 7. Logs, labels and cardinality
> **In one line:** log structured key-values with the trace id; give metrics only a few labels with small sets of values.
>
> **Picture:** a filing cabinet with a drawer per label value: a drawer per user means a million drawers.

- **Structured logs** (JSON or `key=value`) with `traceId`, `spanId`, service, level and a stable message; search by fields instead of text matching.
- **Don't log secrets or personal data** (passwords, tokens, card numbers, full emails); redact at the logger.
- **Log levels:** ERROR = needs a human; WARN = unusual but handled; INFO = business events; DEBUG off in production (or on for one request/tenant).
- **Metric labels must have bounded values:** method, route **template** (`/orders/{id}`, never `/orders/123`), status class, region. A label with user ids or raw URLs creates a time series per value and can take down the metrics system. Ids belong in logs and traces.
- **RED** for every service: **R**ate, **E**rrors, **D**uration. **USE** for resources: **U**tilisation, **S**aturation, **E**rrors.
- Alert on **symptoms** users feel (SLO burn), and use cause metrics (CPU, pool usage, GC) on dashboards for diagnosis.

## 8. Micrometer and OpenTelemetry in Spring Boot (as I know it, not run)
> **In one line:** Micrometer records metrics and (with Micrometer Tracing) spans; an OpenTelemetry or Prometheus backend stores them; Boot wires most of it.
>
> **Picture:** the bus company buys standard ticket machines instead of making its own.

```yaml
# not run: application.yml (Spring Boot 3.x names as I know them)
management:
  endpoints.web.exposure.include: health,prometheus
  metrics:
    distribution:
      percentiles-histogram:
        http.server.requests: true          # publish buckets so percentiles can be aggregated
      slo:
        http.server.requests: 100ms,300ms   # add bucket edges exactly at the SLO thresholds
  tracing:
    sampling.probability: 0.1                # head sampling 10%
  otlp:
    tracing.endpoint: http://otel-collector:4318/v1/traces
logging:
  pattern:
    level: "%5p [${spring.application.name:},%X{traceId:-},%X{spanId:-}]"
```

```java
// not run: custom metrics with Micrometer
Timer timer = Timer.builder("payment.charge").publishPercentileHistogram().tag("provider", provider).register(registry);
timer.record(() -> client.charge(req));
Counter.builder("orders.created").tag("channel", channel).register(registry).increment();   // channel: web/app/api, never a user id
```

```text
# not run: PromQL for the SLI and a burn rate (as I know the syntax)
sum(rate(http_server_requests_seconds_count{status=~"5.."}[1h])) / sum(rate(http_server_requests_seconds_count[1h])) / 0.001 > 14.4
histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket[5m])))
```

- `histogram_quantile` does the same linear interpolation inside a bucket as `histQuantile` in §3, as I know it; `sum by (le)` is the merge.
- Dependencies, as I know them: `spring-boot-starter-actuator`, `micrometer-registry-prometheus`, `micrometer-tracing-bridge-otel` and `opentelemetry-exporter-otlp`. The OpenTelemetry Java agent is the alternative that needs no code changes.

## 9. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Arrays.sort(double[])` | dual-pivot quicksort on primitives | any O(n log n) sort | O(n log n) |
| `Math.ceil(q * n)` for the nearest rank | rounds up to the rank whose value is the percentile | `(int)(q*n)` plus 1 if there is a remainder | O(1) |
| `Random.nextGaussian()` | a normal(0,1) number (polar method) | Box–Muller from two uniform numbers | O(1) |
| `Math.exp(0.5 * g)` | turns a normal number into a log-normal one: latencies with a long right tail | - | O(1) |
| prefix sums `cT[m+1] = cT[m] + total[m]` | any window's sum is `c[end] - c[start]` | summing the window each time | O(1) per window instead of O(w) |
| `ThreadLocal.get/set/remove` | a per-thread map keyed by the ThreadLocal object | `Map<Thread, Ctx>` (leaks without `remove`) | O(1) |
| `String.split("-", -1)` | keeps trailing empty fields, so `"00-a-b-"` has 4 parts | a manual scan for `-` | O(length) |
| `String.matches("[0-9a-f]{32}")` | compiles the regex every call, then matches the whole string | a loop checking each char | O(length) + compile |
| `Long.remainderUnsigned(x, 100)` | treats the long as unsigned, so the result is never negative | `Math.floorMod` on a non-negative value | O(1) |
| `Executors.newFixedThreadPool(n, factory)` | the factory makes daemon threads, so the JVM can exit while the server pool is idle | `new Thread(r)` plus `setDaemon(true)` | - |

## 10. Common mistakes
> **In one line:** the ways observability lies to you or costs too much.
>
> **Picture:** the control room's list of false alarms and blind spots.

1. **Averaging percentiles** across servers or across time.
2. **Using summaries** when you need to aggregate; **histogram buckets** that don't include the SLO threshold.
3. **Reporting the mean latency** only.
4. **Alerting on every cause** (CPU 80%, one error) instead of user symptoms, so pages are ignored.
5. **Fixed error-rate thresholds over short windows**: noisy, and blind to slow leaks.
6. **Sampling independently in each service**: broken traces.
7. **Losing the trace context across thread pools, async calls or message queues**; not clearing ThreadLocals.
8. **Unbounded labels** (user id, raw URL, exception message) in metrics.
9. **Logging secrets or personal data**; logging unstructured text that can't be queried.
10. **No trace id in error responses or logs**, so support can't find a user's failed request.

## 11. Every-corner checklist
> **In one line:** questions to ask for each service.
>
> **Picture:** the inspector's clipboard.

- RED metrics per route template? Latency as a histogram with an edge at the SLO threshold?
- SLIs defined (what is "good"? which requests count? health checks excluded?) and SLOs agreed?
- Burn-rate alerts with a long and a short window; a ticket rule for slow leaks; a low-traffic plan?
- Trace context propagated through HTTP clients, thread pools, async code and message headers?
- Sampling decided once (or by trace id); errors and slow traces kept (tail sampling or a rule)?
- Trace id in every log line and in error responses?
- Labels bounded? Secrets and personal data redacted?
- Dashboards for causes (pools, GC, queues), alerts on symptoms?

## 12. Interview questions with answers
> **In one line:** short answers that show you've run services in production.
>
> **Picture:** the whiteboard round.

1. **Why not average p99s?** Percentiles aren't additive; the result ignores traffic weights and isn't the p99 of anything. Merge histograms and compute the percentile from the total.
2. **Histogram vs summary?** Histograms have bucket counts you can add across instances and time (approximate inside a bucket); summaries are accurate per process but can't be combined.
3. **SLI, SLO, SLA?** The measurement, the target, the contract.
4. **What's an error budget?** The allowed failures under the SLO (0.1% for 99.9%); it guides release speed versus reliability work.
5. **What is a burn rate and why two windows?** Error rate divided by the budget rate. The long window ensures enough budget is being spent to matter; the short one makes the alert recover quickly once the problem stops.
6. **How does tracing work across services?** A trace id and parent span id travel in a header (W3C `traceparent`); each service creates child spans and reports them to a collector.
7. **Why might traces break?** Context not propagated across threads, async boundaries, queues or uninstrumented clients; independent sampling.
8. **Head vs tail sampling?** Head: cheap, decided at the start, misses rare errors. Tail: decides after the trace ends, keeps errors and slow traces, needs buffering.
9. **What is cardinality and why does it matter?** The number of label combinations; each is a time series, so unbounded labels blow up memory and cost.
10. **What do you put in every log line?** Timestamp, level, service, trace id, span id, a stable message, and structured fields; no secrets.
11. **RED vs USE?** RED for request-driven services (rate, errors, duration); USE for resources (utilisation, saturation, errors).
12. **How do you find why one request was slow?** Find its trace (from the trace id in logs or an exemplar), look at the span tree for the longest span on the critical path, then that service's logs for the same trace id.

## 13. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **The dashboard shows p99 at 80 ms but users complain about slowness.** It averages per-pod p99s, or it shows the mean; switch to merged histograms, and check client-side latency.
2. **On-call gets 50 pages a night, mostly nothing.** Cause-based and short-window alerts; replace them with multiwindow burn-rate alerts on SLOs.
3. **A 0.4% error leak ran for two days unnoticed.** Page rules need high burn rates; add a low-burn, long-window ticket alert.
4. **Traces stop at the order service.** It hands work to an executor or Kafka without propagating context; use a context-propagating executor and record headers.
5. **The metrics bill tripled after a release.** Someone added a `userId` or a raw URL label; use route templates and move ids to logs or traces.
6. **Only 1 in 1,000 traces is complete.** Each service samples on its own; respect the incoming sampled flag or sample by trace id.
7. **None of the kept traces show the errors.** Head sampling keeps few rare errors; add tail sampling for errors and slow traces.
8. **Log lines show another user's trace id.** MDC not cleared on a reused thread; clear in `finally` (or use a filter that sets and clears it).

## 14. Practice tasks
> **In one line:** the 12-problem set is [day-30-practice-problems.md](day-30-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Nearest-rank percentiles, a percentile from cumulative histogram buckets, merging histograms, counter rates with resets, the error budget left, a multiwindow burn-rate alert decision, validating and continuing a `traceparent`, drawing a span tree, self time per service, a tail-sampling decision, grouping structured logs by trace id, and a cardinality limit for metric labels.

## 15. Quick revision
> **In one line:** observability on one card.
>
> **Picture:** the sticky note on the monitor.

- Metrics for alerts, logs for details, traces for where time went; join them with the trace id.
- Percentiles from merged histograms with an edge at the SLO threshold; never average percentiles or rely on the mean.
- SLO → error budget → burn-rate alerts: 14.4x over 1h & 5m and 6x over 6h & 30m page; 1x over 3d & 6h opens a ticket.
- `traceparent` = version-traceid-parentspan-flags; propagate across threads and queues; clear ThreadLocals.
- Sample once per trace (flag or trace id); keep errors and slow traces with tail sampling; never sample metrics.
- Bounded labels only; structured logs with no secrets.
