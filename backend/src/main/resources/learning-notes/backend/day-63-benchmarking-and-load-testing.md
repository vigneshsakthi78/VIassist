# Backend Day 63: Benchmarking and Load Testing Without Fooling Yourself (percentiles from a log-linear histogram with a known error bound against fixed buckets that were 26% off; coordinated omission, where a closed-loop test reported a p99 of 1 ms for a server that froze for 2 seconds; Little's law; why latency explodes near full utilisation; how many runs it takes to see a 3% difference; and what the JIT, the clocks and per-call timing do to a microbenchmark, timed)

**Goal:**
- Report latency in a way that survives scrutiny: percentiles from a histogram whose error you know, never averages, never a p99 from a test that slowed down with the server.
- Run load tests that ask the right question: a fixed arrival rate (open loop) when users arrive whatever the server does, and the correction when a tool can only run a closed loop.
- Predict where latency goes as load rises (queueing), and check a test's numbers with Little's law.
- Decide whether version B is really slower than A, and how many runs that takes.
- Write a Java microbenchmark that measures the code, not the JIT, the clock or the timer; and know when to reach for JMH instead.
- Ready for: "Our load test says p99 is 5 ms but users see seconds. Why?", "What is coordinated omission?", "Why not average p99s?", "How do you load-test properly?", "What's wrong with timing a method with `System.nanoTime()` around one call?", "We ran the benchmark three times and B was faster twice. Ship it?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. No load-testing tool or JMH was installed or run; what I say about JMH, wrk2, Gatling, k6, JMeter and HdrHistogram is as I know them.
- `LatencyMath` is deterministic (seeded random numbers and simulated time, no threads, no clocks): it printed the same output on 6 runs (md5 `128b2f2a`); the pasted output is a 7th. Its server, queue and benchmark runs are simulations, written so that every number can be checked against a formula or a second method in the same output.
- `BenchPitfalls` uses the real JIT and real clocks; its ranges come from 7 runs (6 before the build plus the one pasted), each a fresh JVM. Parts 2 and 4 run twice in one JVM and print the second round.
- This builds on [Day 30](day-30-observability-slos-tracing.md) (percentiles, why they can't be averaged, merging histograms), [Day 26](day-26-performance-pools-virtual-threads.md) (pools and throughput), [Day 33](day-33-jvm-memory-garbage-collection.md) (the GC pauses that cause the stalls here) and [Day 59](day-59-backpressure-and-bounded-queues.md) (queues that fill when arrivals beat service).
- **Things I changed after a run:**
  - My first `LatencyMath` part C showed simulated p99s at 95% and 99% utilisation well below the M/M/1 formula (83 against 92 ms, 336 against 461 ms). That isn't a bug: near full load a queue's busy periods are so long that a million requests contain only a few of them. Instead of hiding the rows, I added four more seeds at 99%, which moved the mean from 82.5 to 178.7 ms and the p99 from 374 to 556 ms around the formula's 100 and 461.
  - My first `BenchPitfalls` was meant to show dead-code elimination with `Math.sqrt(i) * Math.log(i)` and constant folding with `Math.log(CONST)`. Neither happened: the unused loop cost 13.9 ns an iteration against 15.6 ns used, and `log(CONST)` still cost 5.5 ns. I replaced both with what the runs can show: a loop of integer arithmetic, which the JIT did remove, beside the `Math.log` loop, which it didn't. As I understand it, the JIT can only remove what it can prove has no effect, and that depends on the code and the JIT version, which is the real lesson: you can't tell by reading the code.
  - The first `LatencyMath` printed the maximum's row as "pmax" and the large p99s without thousands separators; both are fixed.
  - My first draft of section 3 said a comparison needs about 8·(σ/d)² runs per side (22 here). Checked against part D (30 runs gave only a 60.2% chance), it was off by a factor of 2: the usual two-sample formula is 16·(σ/d)², about 44. I also corrected how section 3 describes the 2-second request: the simulated request took 2,001 ms, and 2,002.94 ms is the middle of its histogram bucket.
- **What the runs showed:**
  - **Histograms:** over 1,000,000 latencies, a log-linear histogram with 128 sub-buckets per power of two was within −0.19% to +0.15% of the exact percentiles, using 1,335 buckets (21,360 bytes against 8,000,000 for the raw values), and its worst error on sampled values was 0.382% against the bound of 0.391%. Fixed buckets like Prometheus's defaults, interpolated, were off by +4.6% to +26.5%.
  - **Coordinated omission:** a server that froze for 2 s in a 60 s test at 100 requests/s: the closed-loop tester sent 5,801 requests and reported **p99 1.00 ms**; measured from when each request was due (open loop), p99 was **1,462.27 ms** and p99.9 1,953.79 ms. Correcting the closed-loop numbers with the expected interval gave p99 1,404.93 ms.
  - **Little's law** held exactly on the open-loop run: 100 requests/s × 0.03820 s = 3.8204 in the system, and the measured time-average was 3.8204.
  - **Utilisation:** in a simulated single server, p99 went from 9.20 ms at 50% load to 46.83 ms at 90% and 336.42 ms at 99% (the M/M/1 formula: 9.21, 46.05, 460.52).
  - **Comparing versions:** with B truly 3% slower and 5% noise per run, 3 runs per side showed B **faster** 23.0% of the time, and a 95% interval excluded zero only 8.0% of the time; 30 runs: 0.9% and 60.2%; 100 runs: 0% and 98.7%.
  - **Microbenchmarks:** the first call of a `String.format` took 14,457–24,090 µs and the median after 300,000 calls 0.43–0.63 µs; a thrown-away integer loop cost 0.000–0.325 ns an iteration (0.000 in 6 of 7 runs: the JIT removed it) against 0.366–0.644 ns used; a thrown-away `Math.log` loop cost 13.6–15.3 ns against 15.0–15.8 ns used (not removed). Reading `System.nanoTime()` cost 25.2–31.1 ns and its smallest step was 21–23 ns; timing an `Integer.toString` one call at a time gave a median of 36–51 ns against 10.5–17.0 ns per call timed in a batch.

---

## 1. Simple explanation
> **In one line:** a latency number is only as good as how it was measured: what was counted, from when, how it was summarised, and how many times.
>
> **Picture:** timing a shop's queue with a stopwatch. If you only start the watch when a customer reaches the counter, a till that jammed for ten minutes looks like one slow customer; if you start it when each customer joins the queue, you see everyone the jam held up.

| Question | Do | Don't |
|---|---|---|
| What's our tail latency? | p99 and p99.9 from a histogram with a known error | average, or average of per-server p99s |
| Can we take 2,000 requests/s? | an open-loop test at 2,000/s, latency from the intended start | a closed loop of N threads "as fast as possible" |
| Is version B slower? | many runs per side, an interval for the difference | one run each, or "best of 3" |
| How fast is this method? | JMH, or a harness with warm-up, results consumed, batches timed | `nanoTime()` around one cold call |

## 2. Key definitions
> **In one line:** the words load testers use.
>
> **Picture:** the labels on the stopwatch and the queue.

- **Latency** (response time): from when the request was **meant** to start to when the answer arrived. **Service time:** how long the server worked on it. The difference is time spent waiting.
- **Throughput:** completed requests per second. **Utilisation:** the fraction of time the server is busy.
- **Percentile (pXX):** the value that XX% of requests are at or below. **Nearest rank:** the ⌈q·n⌉-th smallest value.
- **Histogram:** counts per value range (bucket). **Log-linear histogram:** each power of two is split into 2^b equal buckets, so every bucket is at most 2^−b of its value wide: a relative error bound at every scale. HdrHistogram works this way, as I know it.
- **Closed-loop load:** a fixed number of clients, each sending its next request after the previous answer (plus think time). **Open-loop load:** requests arrive on a schedule (a rate), whatever the server is doing. Real users of a website are closer to open loop.
- **Coordinated omission:** a closed-loop tester stops sending while the server is stuck, so the requests that would have suffered are never sent and never measured; the measurement "coordinates" with the problem it should detect (Gil Tene's term, as I know it).
- **Little's law:** L = λ·W: the average number in the system equals the arrival rate times the average time in the system, for any stable system.
- **M/M/1 queue:** one server, random (Poisson) arrivals, random (exponential) service times; its time in the system is exponential with mean 1/(μ − λ), so p99 = ln(100)/(μ − λ).
- **Warm-up:** the period while classes load and the JIT compiles hot code; timings in it measure the JVM, not your code.
- **Dead-code elimination:** the JIT removing computation whose result is never used. **Constant folding:** computing at compile time what depends only on constants.

## 3. Measuring latency: histograms, coordinated omission, queues and comparisons
> **In one line:** summarise with a log-linear histogram, measure from the intended start, expect queues to explode near full load, and repeat runs until the interval is narrower than the difference you care about.
>
> **Picture:** four mistakes on one stopwatch: a coarse dial, a watch started late, a queue that grows when the shop is nearly full, and a race decided by a single lap.

`LatencyMath` part A draws 1,000,000 latencies (log-normal around 12 ms with a 1% tail spread up to 2 s) and summarises them three ways. Part B simulates a server that takes 1 ms per request and stalls for 2 s at 30 s, loaded at 100 requests/s for 60 s, by a closed-loop and an open-loop tester. Part C simulates one server with random arrivals and service at five loads. Part D repeats a benchmark comparison 2,000 times per sample size, with B truly 3% slower than A and 5% noise on each run.

```java
import java.util.*;

public class LatencyMath {                                                      // measuring latency without fooling yourself: histograms, coordinated omission, queueing, comparing versions (seeded, no timing)
    static long pct(long[] sorted, double q) {                                  // nearest rank: the smallest value with at least q% of the values at or below it
        int rank = (int) Math.ceil(q / 100 * sorted.length); return sorted[Math.max(rank, 1) - 1]; }

    static final class LogLinear {                                              // HdrHistogram's idea: 2^b linear sub-buckets per power of two, so every bucket is at most 2^-b of its value wide
        final int b; final TreeMap<Long, Long> counts = new TreeMap<>(); long total;
        LogLinear(int b) { this.b = b; }
        long key(long v) { int h = 63 - Long.numberOfLeadingZeros(Math.max(v, 1)); int s = Math.max(0, h - b); return ((long) s << 40) | (v >> s); }
        static long low(long key) { int s = (int) (key >>> 40); return (key & ((1L << 40) - 1)) << s; }
        static long width(long key) { return 1L << (int) (key >>> 40); }
        void record(long v) { counts.merge(key(v), 1L, Long::sum); total++; }
        void recordCorrected(long v, long expectedInterval) {                   // HdrHistogram's recordValueWithExpectedInterval: add the requests that should have been sent while this one blocked
            record(v); if (expectedInterval <= 0) return; for (long m = v - expectedInterval; m >= expectedInterval; m -= expectedInterval) record(m); }
        long percentile(double q) {                                             // the middle of the bucket that holds the nearest-rank value
            long rank = Math.max(1, (long) Math.ceil(q / 100 * total)), seen = 0;
            for (var e : counts.entrySet()) { seen += e.getValue(); if (seen >= rank) return low(e.getKey()) + width(e.getKey()) / 2; }
            throw new IllegalStateException();
        }
    }
    static double promQuantile(long[] bounds, long[] cum, double q) {           // Prometheus-style: fixed bucket bounds, linear interpolation inside the bucket
        double rank = q / 100 * cum[cum.length - 1]; long prevB = 0, prevC = 0;
        for (int i = 0; i < bounds.length; i++) { if (cum[i] >= rank) return prevB + (bounds[i] - prevB) * (rank - prevC) / (double) (cum[i] - prevC); prevB = bounds[i]; prevC = cum[i]; }
        return bounds[bounds.length - 1];
    }

    public static void main(String[] args) {
        partA(); partB(); partC(); partD();
    }
    static void partA() {
        System.out.println("A. 1,000,000 latencies (log-normal around 12 ms, 1% slow tail up to 2 s), in microseconds: exact, log-linear histogram, fixed buckets");
        Random r = new Random(63); int n = 1_000_000; long[] v = new long[n];
        for (int i = 0; i < n; i++) v[i] = r.nextDouble() < 0.01 ? 50_000 + (long) (r.nextDouble() * 1_950_000) : Math.max(100, (long) (12_000 * Math.exp(0.5 * r.nextGaussian())));
        long[] s = v.clone(); Arrays.sort(s);
        LogLinear h = new LogLinear(7); for (long x : v) h.record(x);
        long[] bounds = {5_000, 10_000, 25_000, 50_000, 100_000, 250_000, 500_000, 1_000_000, 2_500_000, 5_000_000, 10_000_000}; long[] cum = new long[bounds.length];
        for (long x : v) for (int i = 0; i < bounds.length; i++) if (x <= bounds[i]) cum[i]++;
        double worst = 0;
        System.out.printf("  %-8s %12s %14s %8s %14s %8s%n", "", "exact µs", "log-linear µs", "error", "fixed bkt µs", "error");
        for (double q : new double[]{50, 90, 99, 99.9, 99.99, 100}) {
            long e = pct(s, q), l = h.percentile(q); double p = promQuantile(bounds, cum, q); double el = 100.0 * (l - e) / e, ep = 100.0 * (p - e) / e; worst = Math.max(worst, Math.abs(el));
            System.out.printf("  %-8s %,12d %,14d %+7.2f%% %,14.0f %+7.1f%%%n", q == 100 ? "max" : "p" + (q == Math.floor(q) ? String.valueOf((int) q) : String.valueOf(q)), e, l, el, p, ep);
        }
        double wb = 0; for (int i = 0; i < n; i += 997) { long x = v[i]; long k = h.key(x); double mid = LogLinear.low(k) + LogLinear.width(k) / 2.0; wb = Math.max(wb, Math.abs(mid - x) / x); }
        System.out.printf("  log-linear: %,d buckets used for %,d values (%,d bytes as two longs each, against %,d bytes for the raw values); worst error over every 997th value %.3f%% (bound 2^-8 = 0.391%%)%n", h.counts.size(), n, h.counts.size() * 16L, n * 8L, 100 * wb);
    }
    static void partB() {
        System.out.println("B. coordinated omission: a server that takes 1 ms per request, stalls for 2 s at t = 30 s; load 100 requests/s for 60 s");
        long stallFrom = 30_000_000, stallTo = 32_000_000, svc = 1_000, interval = 10_000, end = 60_000_000;   // µs
        // closed loop: the tester sends the next request when the previous answer arrives (or on schedule if that is later)
        List<Long> closed = new ArrayList<>(); long t = 0, free = 0;
        while (t < end) { long start = Math.max(t, free); if (start >= stallFrom && start < stallTo) start = stallTo; long done = start + svc; free = done; closed.add(done - t); t = Math.max(t + interval, done); }
        // open loop: requests are due every 10 ms whatever happens; latency counts from when the request was due
        List<Long> open = new ArrayList<>(); free = 0; double area = 0;
        for (long due = 0; due < end; due += interval) { long start = Math.max(due, free); if (start >= stallFrom && start < stallTo) start = stallTo; long done = start + svc; free = done; open.add(done - due); area += done - due; }
        LogLinear hc = new LogLinear(7), ho = new LogLinear(7), hk = new LogLinear(7);
        for (long x : closed) { hc.record(x); hk.recordCorrected(x, interval); } for (long x : open) ho.record(x);
        System.out.printf("  %-40s %9s %9s %9s %9s %10s%n", "", "requests", "p50 ms", "p99 ms", "p99.9 ms", "max ms");
        Object[][] rows = {{"closed loop (what many tools report)", hc}, {"open loop (latency from the intended time)", ho}, {"closed loop, corrected (expected 10 ms)", hk}};
        for (Object[] row : rows) { LogLinear x = (LogLinear) row[1];
            System.out.printf("  %-40s %,9d %9.2f %,9.2f %,9.2f %,10.2f%n", row[0], x.total, x.percentile(50) / 1000.0, x.percentile(99) / 1000.0, x.percentile(99.9) / 1000.0, x.percentile(100) / 1000.0); }
        double lambda = open.size() / (end / 1e6), w = area / open.size() / 1e6;
        double busy = 0; free = 0; long maxQ = 0; TreeMap<Long, Integer> ev = new TreeMap<>(); for (long due = 0, i = 0; due < end; due += interval, i++) { ev.merge(due, 1, Integer::sum); ev.merge(due + open.get((int) i), -1, Integer::sum); }
        long cur = 0, prev = 0; double integral = 0; for (var e : ev.entrySet()) { integral += cur * (double) (e.getKey() - prev); cur += e.getValue(); prev = e.getKey(); maxQ = Math.max(maxQ, cur); }
        System.out.printf("  Little's law on the open loop: arrival rate %.1f/s x mean latency %.5f s = %.4f requests in the system; measured time-average %.4f (most at once: %d)%n", lambda, w, lambda * w, integral / end, maxQ);
    }
    static void partC() {
        System.out.println("C. one server, random (Poisson) arrivals, random (exponential) service of 1 ms on average, 1,000,000 requests per load (M/M/1)");
        System.out.printf("  %-12s %10s %12s %12s %16s%n", "utilisation", "mean ms", "p99 ms", "theory p99", "theory mean ms");
        for (double rho : new double[]{0.5, 0.8, 0.9, 0.95, 0.99}) {
            double[] m = mm1(rho, 6300 + (long) (rho * 100));
            System.out.printf("  %-12s %10.2f %12.2f %12.2f %16.2f%n", (int) Math.round(rho * 100) + "%", m[0], m[1], Math.log(100) / (1 - rho), 1 / (1 - rho));
        }
        StringJoiner j = new StringJoiner("; ");
        for (long seed = 1; seed <= 4; seed++) { double[] m = mm1(0.99, seed); j.add(String.format("mean %.1f, p99 %.0f", m[0], m[1])); }
        System.out.println("  99% again with seeds 1 to 4: " + j + " (theory: mean 100, p99 461)");
    }
    static double[] mm1(double rho, long seed) {                                // {mean, p99} of the time in the system, in ms
        Random r = new Random(seed); int n = 1_000_000; double t = 0, free = 0, sum = 0; double[] lat = new double[n];
        for (int i = 0; i < n; i++) { t += -Math.log(1 - r.nextDouble()) / rho; double start = Math.max(t, free), done = start - Math.log(1 - r.nextDouble()); free = done; lat[i] = done - t; sum += lat[i]; }
        Arrays.sort(lat); return new double[]{sum / n, lat[(int) Math.ceil(0.99 * n) - 1]};
    }
    static void partD() {
        System.out.println("D. is B really 3% slower than A? each benchmark run reports a mean with 5% run-to-run noise; 2,000 repeated experiments per sample size");
        System.out.printf("  %-14s %22s %30s%n", "runs per side", "B looked faster", "95% interval excluded 0");
        Random r = new Random(6363);
        for (int n : new int[]{3, 5, 10, 30, 100}) {
            int wrongSign = 0, decided = 0;
            for (int e = 0; e < 2000; e++) {
                double[] a = new double[n], b = new double[n];
                for (int i = 0; i < n; i++) { a[i] = 100 * (1 + 0.05 * r.nextGaussian()); b[i] = 103 * (1 + 0.05 * r.nextGaussian()); }
                double ma = mean(a), mb = mean(b), se = Math.sqrt(var(a) / n + var(b) / n);
                if (mb < ma) wrongSign++;
                if (Math.abs(mb - ma) > tCrit(n) * se) decided++;
            }
            System.out.printf("  %-14d %15d (%4.1f%%) %23d (%5.1f%%)%n", n, wrongSign, 100.0 * wrongSign / 2000, decided, 100.0 * decided / 2000);
        }
    }
    static double mean(double[] x) { double s = 0; for (double v : x) s += v; return s / x.length; }
    static double var(double[] x) { double m = mean(x), s = 0; for (double v : x) s += (v - m) * (v - m); return s / (x.length - 1); }
    static double tCrit(int n) {                                                // two-sided 95% Student t for 2n - 2 degrees of freedom (a simple pooled choice), from a table
        int df = 2 * n - 2; return df == 4 ? 2.776 : df == 8 ? 2.306 : df == 18 ? 2.101 : df == 58 ? 2.002 : 1.972; }
}
```

Real output (JDK 21):

```text
A. 1,000,000 latencies (log-normal around 12 ms, 1% slow tail up to 2 s), in microseconds: exact, log-linear histogram, fixed buckets
               exact µs  log-linear µs    error   fixed bkt µs    error
  p50            12,079         12,064   -0.12%         13,870   +14.8%
  p90            23,405         23,360   -0.19%         24,480    +4.6%
  p99            75,634         75,520   -0.15%         95,688   +26.5%
  p99.9       1,815,379      1,814,528   -0.05%      2,211,094   +21.8%
  p99.99      1,981,568      1,978,368   -0.16%      2,471,109   +24.7%
  max         1,999,976      2,002,944   +0.15%      2,500,000   +25.0%
  log-linear: 1,335 buckets used for 1,000,000 values (21,360 bytes as two longs each, against 8,000,000 bytes for the raw values); worst error over every 997th value 0.382% (bound 2^-8 = 0.391%)
B. coordinated omission: a server that takes 1 ms per request, stalls for 2 s at t = 30 s; load 100 requests/s for 60 s
                                            requests    p50 ms    p99 ms  p99.9 ms     max ms
  closed loop (what many tools report)         5,801      1.00      1.00      1.00   2,002.94
  open loop (latency from the intended time)     6,000      1.00  1,462.27  1,953.79   2,002.94
  closed loop, corrected (expected 10 ms)      6,000      1.00  1,404.93  1,953.79   2,002.94
  Little's law on the open loop: arrival rate 100.0/s x mean latency 0.03820 s = 3.8204 requests in the system; measured time-average 3.8204 (most at once: 201)
C. one server, random (Poisson) arrivals, random (exponential) service of 1 ms on average, 1,000,000 requests per load (M/M/1)
  utilisation     mean ms       p99 ms   theory p99   theory mean ms
  50%                2.00         9.20         9.21             2.00
  80%                4.99        23.00        23.03             5.00
  90%               10.22        46.83        46.05            10.00
  95%               18.89        83.08        92.10            20.00
  99%               96.46       336.42       460.52           100.00
  99% again with seeds 1 to 4: mean 82.5, p99 374; mean 178.7, p99 556; mean 111.9, p99 406; mean 112.3, p99 460 (theory: mean 100, p99 461)
D. is B really 3% slower than A? each benchmark run reports a mean with 5% run-to-run noise; 2,000 repeated experiments per sample size
  runs per side         B looked faster        95% interval excluded 0
  3                          460 (23.0%)                     159 (  8.0%)
  5                          349 (17.5%)                     272 ( 13.6%)
  10                         182 ( 9.1%)                     501 ( 25.1%)
  30                          17 ( 0.9%)                    1204 ( 60.2%)
  100                          0 ( 0.0%)                    1974 ( 98.7%)
```

**Part A, histograms:**
- The log-linear histogram (b = 7, reporting the middle of each bucket) was within −0.19% to +0.15% of the exact value at every percentile, with 1,335 buckets for a million values. Its error bound is the same at 1 ms and at 2 s, which is what you want when the tail is a thousand times the median.
- Fixed buckets with linear interpolation inside them were 4.6% to 26.5% off: p99 was reported as 95,688 µs against 75,634 µs, because the value sits somewhere in a 50 to 100 ms bucket and interpolation assumes the values inside it are spread evenly. More buckets near your SLO threshold help; the error is unknown otherwise.
- Histograms with the same bucket layout can be added (Day 30), which is how per-server or per-minute histograms become a fleet p99.

**Part B, coordinated omission:**
- The closed-loop tester waited for the stuck request, so during the stall it sent nothing: 5,801 requests instead of 6,000. One request took 2,001 ms (2,002.94 as the histogram reports it: the middle of its bucket) and the other 5,800 took 1 ms, so **p99 and even p99.9 were 1.00 ms**. The stall is visible only in the max.
- The open loop measured each request from when it was due: the 200 requests due during the stall waited from 2 s down to 0, so **p99 was 1,462.27 ms**. Those 200 users are real; the closed loop simply didn't send them.
- **The correction** (back-filling, for a request that took v, the requests that should have been sent every 10 ms during it, with latencies v − 10 ms, v − 20 ms, …) gave p99 1,404.93 ms from the closed-loop data. It is an estimate, and it needs the intended interval; a tool that runs at a fixed rate from the start (wrk2, or k6 and Gatling with arrival-rate scenarios, as I know them) avoids the problem.
- **Little's law** checks a test: 100/s × 0.03820 s = 3.8204, and the time-average count of requests in the system was 3.8204, with up to 201 at once during the stall. If a test's throughput, latency and concurrency don't satisfy L = λW, something is being counted wrongly.

**Part C, utilisation:**
- At 50% load the p99 was 9.20 ms, at 80% 23.00, at 90% 46.83, at 99% 336.42, for a 1 ms average service time. Latency is proportional to 1/(1 − ρ): the last 10% of capacity costs as much latency as everything before it.
- The simulation matched the M/M/1 formula closely up to 90%; at 95% and 99% one run of a million requests is too short to settle, and four more seeds at 99% gave means from 82.5 to 178.7 ms around the formula's 100. So: plan to run below 70 to 80% utilisation at peak, and when a load test runs near capacity, run it much longer than feels necessary.

**Part D, comparing versions:**
- With 3 runs per side, B (truly 3% slower) looked faster in 23.0% of experiments, and the interval excluded zero only 8.0% of the time. With 30 runs, 0.9% and 60.2%; with 100, 0% and 98.7%.
- The rule: to see a difference d with noise σ per run, you need roughly n ≈ 16·(σ/d)² runs per side for an 80% chance at the 5% level (the usual two-sample formula, 2 × (1.96 + 0.84)², as I know it); here 16 × (5/3)² ≈ 44, between the 30 runs (60.2%) and the 100 runs (98.7%) above. Reduce σ instead where you can: the same machine, pinned frequency, more iterations per run, interleaved A and B runs.
- `tCrit` uses a small table for 2n − 2 degrees of freedom with Welch's standard error; it's a simple, slightly optimistic choice, fine for showing the trend.

## 4. Microbenchmarks in Java: the JIT, the clocks and the timer (timed)
> **In one line:** warm up, consume every result, time batches not calls, and know what the clock can resolve; JMH does all of this for you.
>
> **Picture:** timing a sprinter with a stopwatch that takes a second to start, on a track that gets shorter after the first lap.

`BenchPitfalls` times: the first 5 calls of a `String.format` and the median of 1,001 calls after 300,000 more; loops of 50,000,000 iterations whose result is thrown away or used, for integer arithmetic and for `Math.log`; the two clocks' smallest step and the cost of a read; and an `Integer.toString` timed one call at a time against 1,000,000 calls timed together.

```java
import java.util.*;

public class BenchPitfalls {                                                    // what goes wrong when you time Java code with System.nanoTime (timed; numbers change every run)
    static volatile double sinkV;                                               // a write the JIT must keep
    static String work(int i) { return String.format("%08d-%s", i, Integer.toHexString(i * 31)); }   // something with real code paths to compile

    static long intUnused(int n) { long t = System.nanoTime(); for (int i = 1; i <= n; i++) { int x = i * 31 ^ (i >>> 3); } return System.nanoTime() - t; }
    static long[] intUsed(int n) { long t = System.nanoTime(); int s = 0; for (int i = 1; i <= n; i++) s += i * 31 ^ (i >>> 3); return new long[]{System.nanoTime() - t, s}; }
    static long logUnused(int n) { long t = System.nanoTime(); for (int i = 1; i <= n; i++) { double x = Math.log(i); } return System.nanoTime() - t; }
    static double[] logUsed(int n) { long t = System.nanoTime(); double s = 0; for (int i = 1; i <= n; i++) s += Math.log(i); return new double[]{System.nanoTime() - t, s}; }

    public static void main(String[] a) {
        System.out.println("1. the same call, cold and warm (µs per call of a String.format; JIT compilation happens in between)");
        StringJoiner first = new StringJoiner(" "); for (int i = 0; i < 5; i++) { long t = System.nanoTime(); sinkV = work(i).length(); first.add(String.format("%,.1f", (System.nanoTime() - t) / 1000.0)); }
        for (int i = 0; i < 300_000; i++) sinkV = work(i).length();
        long[] warm = new long[1001]; for (int i = 0; i < warm.length; i++) { long t = System.nanoTime(); sinkV = work(i).length(); warm[i] = System.nanoTime() - t; }
        Arrays.sort(warm);
        System.out.printf("  first 5 calls: %s µs; after 300,000 calls the median is %.2f µs%n", first, warm[500] / 1000.0);

        System.out.println("2. dead code: 50,000,000 iterations whose result is thrown away or used (ns per iteration; second of two rounds)");
        int n = 50_000_000; long iu = 0, lu = 0; long[] iv = null; double[] lv = null;
        for (int r = 0; r < 2; r++) { iu = intUnused(n); iv = intUsed(n); lu = logUnused(n); lv = logUsed(n); sinkV = iv[1] + lv[1]; }
        System.out.printf("  integer arithmetic: thrown away %.3f ns, used %.3f ns (sum %d)%n", iu / (double) n, iv[0] / (double) n, iv[1]);
        System.out.printf("  Math.log:           thrown away %.3f ns, used %.3f ns (sum %.6e)%n", lu / (double) n, lv[0] / n, lv[1]);

        System.out.println("3. the clocks: smallest step seen, and the cost of reading them (10,000,000 reads each)");
        long minMs = Long.MAX_VALUE, last = System.currentTimeMillis(); long t0 = System.nanoTime();
        while (System.nanoTime() - t0 < 200_000_000L) { long c = System.currentTimeMillis(); if (c != last) { minMs = Math.min(minMs, c - last); last = c; } }
        long minNs = Long.MAX_VALUE; long p = System.nanoTime(); for (int i = 0; i < 1_000_000; i++) { long c = System.nanoTime(); if (c != p) { minNs = Math.min(minNs, c - p); p = c; } }
        long s = 0; t0 = System.nanoTime(); for (int i = 0; i < 10_000_000; i++) s += System.nanoTime(); long costNano = System.nanoTime() - t0;
        t0 = System.nanoTime(); for (int i = 0; i < 10_000_000; i++) s += System.currentTimeMillis(); long costMs = System.nanoTime() - t0; sinkV = s;
        System.out.printf("  currentTimeMillis steps by %d ms at least and costs %.1f ns a read; nanoTime steps by %d ns at least and costs %.1f ns a read%n", minMs, costMs / 1e7, minNs, costNano / 1e7);

        System.out.println("4. timing each call of a tiny operation, against timing 1,000,000 of them together (Integer.toString of a small number)");
        for (int i = 0; i < 2_000_000; i++) sinkV = Integer.toString(i & 1023).length();
        long[] each = new long[100_001]; for (int i = 0; i < each.length; i++) { long t = System.nanoTime(); sinkV = Integer.toString(i & 1023).length(); each[i] = System.nanoTime() - t; }
        Arrays.sort(each); t0 = System.nanoTime(); for (int i = 0; i < 1_000_000; i++) sinkV = Integer.toString(i & 1023).length(); double batch = (System.nanoTime() - t0) / 1e6;
        System.out.printf("  timed one by one: median %d ns, p99 %d ns, max %,d ns; timed together: %.1f ns per call%n", each[50_000], each[99_000], each[100_000], batch);
    }
}
```

Real output (JDK 21):

```text
1. the same call, cold and warm (µs per call of a String.format; JIT compilation happens in between)
  first 5 calls: 19,265.3 59.6 45.1 43.4 41.4 µs; after 300,000 calls the median is 0.63 µs
2. dead code: 50,000,000 iterations whose result is thrown away or used (ns per iteration; second of two rounds)
  integer arithmetic: thrown away 0.000 ns, used 0.560 ns (sum 616889808)
  Math.log:           thrown away 15.209 ns, used 15.672 ns (sum 8.363767e+08)
3. the clocks: smallest step seen, and the cost of reading them (10,000,000 reads each)
  currentTimeMillis steps by 1 ms at least and costs 26.7 ns a read; nanoTime steps by 23 ns at least and costs 26.8 ns a read
4. timing each call of a tiny operation, against timing 1,000,000 of them together (Integer.toString of a small number)
  timed one by one: median 36 ns, p99 115 ns, max 10,574 ns; timed together: 10.5 ns per call
```

What 7 runs showed:
- **Cold against warm:** the first call took 14,457–24,090 µs (loading `Formatter` and its friends, running in the interpreter), and the second already dropped to tens of µs; after 300,000 calls the median was 0.43–0.63 µs. A benchmark without warm-up measures class loading and the interpreter.
- **Dead code:** the integer loop whose result was thrown away cost 0.000–0.325 ns an iteration (0.000 in 6 of 7 runs, so the JIT removed the whole loop; in the others something of it stayed), against 0.366–0.644 ns when the sum was used. The `Math.log` loop was **not** removed: 13.6–15.3 ns thrown away against 15.0–15.8 ns used. Both behaviours are legal; which one you get depends on what the JIT can prove. Always consume results (return them, or JMH's `Blackhole`).
- **The clocks:** `currentTimeMillis` moved in steps of at least 1 ms, so it can't time anything shorter than many milliseconds; `nanoTime` moved in steps of 21–23 ns and cost 25.2–31.1 ns to read, as much as the operation in the next point.
- **Per-call timing:** timing `Integer.toString` one call at a time gave a median of 36–51 ns, p99 86–125 ns and a max of 8,253–12,457 ns (a timer interrupt, a GC or a descheduling); timed as a batch it was 10.5–17.0 ns per call. Per-call timing adds the timer's cost and its step to every sample; batch timing hides the distribution. JMH times batches and still reports distributions across iterations and forks, as I know it.
- **What JMH adds, as I know it:** forks (fresh JVMs, so one benchmark's JIT profile doesn't affect the next), warm-up and measurement iterations, `Blackhole` against dead code, `@State` against constant folding, and modes for throughput, average time and sampled time.

## 5. Load testing in production practice
> **In one line:** decide the question, model arrivals honestly, measure from the client, keep histograms, and check the numbers against each other.
>
> **Picture:** a fire drill planned like a real fire.

- **Open loop for capacity questions:** "can we take 2,000 requests/s at p99 < 200 ms?" needs requests arriving at 2,000/s regardless of how the server copes. Ramp the rate up in steps and hold each step long enough to settle (part C).
- **Closed loop for "how many concurrent users with think time"** questions; then report coordinated-omission-corrected numbers, or at least the max and the request count, which give the stall away (5,801 instead of 6,000).
- **Measure at the client and the server:** the server's own latency metric starts when it reads the request, so it misses time spent in accept queues, load balancers and the client's pool.
- **Keep the whole histogram** per run, not a few percentiles; compare runs by their histograms.
- **Warm up the system under test too:** JIT, caches, connection pools; discard the first minutes.
- **The load generator can be the bottleneck:** watch its CPU, and its own GC; a stalled generator is another source of coordinated omission.
- **Check with Little's law**, and that throughput equals the offered rate; if not, the system is saturated and every later number is queueing.

## 6. Java built-ins used today, explained
> **In one line:** a few methods carry today's ideas.
>
> **Picture:** the stopwatch's parts.

- **`System.nanoTime()`:** a monotonic clock for elapsed time, not wall time; its resolution and cost depend on the OS and hardware (here 21–23 ns and 25.2–31.1 ns).
- **`System.currentTimeMillis()`:** wall-clock time in milliseconds; it can jump (NTP), so never use it for durations.
- **`Long.numberOfLeadingZeros`:** finds the highest set bit in one instruction on most CPUs, which makes the log-linear bucket index cheap.
- **`TreeMap.merge` and ordered iteration:** the histogram's counts, walked in value order to find a percentile.
- **`Random.nextGaussian`, `-Math.log(1 - u)`:** normal noise, and exponential samples from a uniform one (inverse transform).
- **`volatile` sink field:** a write the JIT must keep, used to stop it removing the measured work.

## 7. Common mistakes
> **In one line:** each of these produced a wrong number today, or would have.
>
> **Picture:** the stopwatch errors pinned on the gym wall.

- Reporting the mean, or averaging percentiles across servers or minutes.
- Fixed histogram buckets far from the values that matter (26.5% off at p99 here).
- A closed-loop load test reporting a p99 of 1 ms over a 2-second freeze.
- Running a load test near full utilisation for a short time and trusting its tail.
- Comparing versions on 3 runs each ("B was faster twice").
- Timing a cold method once; throwing results away; timing a 20 ns operation one call at a time; using `currentTimeMillis` for durations.
- Benchmarking with constant inputs the JIT can fold, or one input that always takes the same branch.
- Running the load generator on the same machine as the service, or letting it saturate.

## 8. Every-corner checklist
> **In one line:** before trusting a number.
>
> **Picture:** the checklist taped to the stopwatch.

- Is latency measured from the intended start time? Did the request count match the schedule?
- What's the histogram's error at the percentile you report?
- Is throughput equal to the offered rate? Does L = λW hold?
- How far below saturation is the test, and was it long enough to settle?
- How many runs per side, and does the interval for the difference exclude zero?
- Was there warm-up? Are results consumed? Are inputs varied? Is the timer's resolution far below the measured time?
- Are GC pauses, the max and the count of slow requests reported too?

## 9. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the coach answering questions after the race.

1. **Why not report the average latency?** It hides the tail users feel; and averaging p99s across servers gives a number that isn't the p99 of anything (Day 30).
2. **What is coordinated omission?** A closed-loop tester stops sending while the server is stuck, so the delayed requests are never measured. Here a 2 s freeze gave p99 1 ms closed-loop and 1,462 ms open-loop.
3. **How do you fix it?** Generate load at a fixed rate and measure from each request's intended start; or correct a closed loop with the expected interval (1,405 ms here).
4. **What is Little's law good for?** Checking that throughput, latency and concurrency agree, and sizing pools: 100/s × 0.0382 s = 3.82 in flight.
5. **Why does latency explode near full load?** Waiting time grows like 1/(1 − ρ): p99 9.2 ms at 50%, 46.8 ms at 90%, 336 ms at 99% for 1 ms of work.
6. **How many runs to compare two versions?** Enough that the interval for the difference is narrower than the difference: about 16·(σ/d)², so for 3% with 5% noise about 44 per side for an 80% chance (30 gave 60% here); 3 runs showed the wrong winner 23% of the time.
7. **What can go wrong in a Java microbenchmark?** No warm-up, dead code removed, constants folded, the timer's own cost and resolution, one JVM for everything. Use JMH.
8. **How do you store latencies cheaply but accurately?** A log-linear histogram: a fixed relative error (0.39% here) at any scale, a few thousand buckets, and mergeable.

## 10. Scenario-based questions
> **In one line:** what you'd do in a real system.
>
> **Picture:** real queues, real stopwatches.

- **The load test says p99 = 5 ms, users report seconds.** Check for coordinated omission (a closed loop, a request count below the schedule, a large max); rerun at a fixed rate measuring from the intended start; compare client-side and server-side latency.
- **A benchmark shows the new JSON library 40% faster.** Ask about warm-up, forks, whether results were consumed, whether inputs varied, and how many runs; rerun with JMH and real payloads.
- **p99 doubled after traffic grew 15%.** You're near saturation: utilisation went from, say, 80% to 92% (part C). Add capacity or cut service time; don't tune timeouts.
- **Two engineers' benchmark numbers for the same code differ by 10%.** Different machines, CPU frequency scaling, noisy neighbours, JIT differences; interleave runs on one machine and report intervals.
- **Grafana shows p99 from summaries averaged across 20 pods.** Switch to histograms with a shared bucket layout and aggregate counts.

## 11. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on percentiles, histograms, load models and comparisons; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-63-practice-problems.md](day-63-practice-problems.md).

Quick revision:
- Percentiles from histograms with a known relative error; never averages.
- Open loop for capacity; latency from the intended start; correct closed loops.
- L = λW checks every test.
- Latency ∝ 1/(1 − ρ): stay well below saturation, test long near it.
- Enough runs that the interval beats the difference.
- Warm up, consume results, time batches, use `nanoTime`; prefer JMH.
