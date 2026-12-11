# Backend Day 26: Performance under load: thread pools, connection pools and virtual threads (Little's law, utilisation and queueing, Tomcat threads, HikariCP sizing and timeouts, connection leaks, the Universal Scalability Law, virtual threads and pinning on JDK 21, bounded queues and back-pressure, finding the bottleneck, Spring Boot settings)

**Goal:**
- Answer "how many threads?" and "how big should the connection pool be?" with numbers instead of guesses, using **Little's law** (in flight = arrival rate × time in system).
- Understand why latency **explodes near 100% busy**, why a **bigger pool can make the database slower**, and what a **bounded queue** does when work arrives faster than it can be finished.
- Know what **virtual threads** change (blocking becomes cheap) and what they don't (the database still has a limit), including **pinning** on JDK 21.

**How this was verified, honestly:**
- **Spring Boot, Tomcat and HikariCP are not installed on this machine, and nothing was downloaded.** Config and snippets that need them are marked `# not run` / `// not run`; defaults quoted are as I know them from the HikariCP README and Spring Boot docs, not re-read online today.
- What *was* run with JDK 21 (21.0.13, 8 cores) on 5 Dec 2026, with real outputs pasted: a queue simulation where the average number in flight was measured by an independent "gauge" and compared with λ × W; real virtual threads vs a 200-thread pool on 10,000 blocking tasks; real pinning with `synchronized` vs `ReentrantLock`; a real semaphore-based connection pool with timeouts and leaks; the Universal Scalability Law curve; and a real `ThreadPoolExecutor` under overload with three queue/rejection setups. Timings are from this machine and will differ a little on yours; the programs print the ideal values next to them.
- Builds on [Day 5](day-05-jdbc.md) (a first pool), [Day 6](day-06-how-the-web-works.md) (threads per request), [Day 19](day-19-caching-scheduling-async-events.md) (executors) and [Day 20](day-20-microservices-messaging.md) (timeouts, bulkheads).

---

## 1. Simple explanation
> **In one line:** a server is a shop with a few tills (threads) and a few card machines (database connections); speed depends on how many customers arrive, how long each takes, and the smallest of those resources.
>
> **Picture:** a bakery with 10 cashiers. If 10 customers a second arrive and each takes 0.5 s, about 5 are being served at any moment. If 25 a second arrive, a queue grows out of the door no matter how friendly the cashiers are.

- Every request **holds** something for a while: a thread, a DB connection, memory.
- If requests arrive **faster** than they finish, they wait in a queue, and waiting time grows **without limit**.
- The fix is never "infinite threads": find the **bottleneck** (often the database), size pools to it, and **reject or slow down** extra work instead of queueing forever.

## 2. Key definitions
> **In one line:** the words used in every performance discussion.
>
> **Picture:** the labels on the shop's dashboard.

| Term | Meaning |
|---|---|
| Throughput (λ or X) | Requests finished per second. |
| Latency (W) | Time from arrival to response, including waiting. |
| Concurrency / in flight (L) | Requests inside the system at one moment. |
| Little's law | L = λ × W, for any stable system, averaged over time. |
| Utilisation (ρ) | Fraction of time a resource is busy: λ × service time / number of servers. |
| Service time | Time of actual work, without waiting. |
| p99 latency | 99% of requests are faster than this. |
| Thread pool | A fixed set of worker threads plus a queue of tasks. |
| Connection pool | A set of open DB connections reused by requests (HikariCP in Spring Boot). |
| `connectionTimeout` | How long a request waits for a free connection before failing. |
| Connection leak | Borrowing a connection and never returning it. |
| Virtual thread | A cheap Java thread (JDK 21) that frees its carrier OS thread while blocked. |
| Carrier thread | The OS (platform) thread that runs a virtual thread when it isn't blocked. |
| Pinning | A virtual thread that can't let go of its carrier while blocked (JDK 21: inside `synchronized` or native code). |
| Back-pressure | Telling callers to slow down (reject, block, or make them do the work) when full. |
| USL | Universal Scalability Law: throughput rises, flattens, then falls as concurrency grows. |

## 3. Little's law and why latency explodes
> **In one line:** in flight = rate × time; and as utilisation nears 100%, waiting time grows faster and faster.
>
> **Picture:** a lift that holds 10 people and takes 1 minute per trip: if 9 people arrive each minute it copes with short waits; at 10 a minute the queue never clears.

Little's law needs no assumptions about the arrival pattern. Uses:
- 200 req/s × 0.25 s average = **50 requests in flight**, so at least 50 threads (or virtual threads) are busy.
- A pool where each request holds a connection 20 ms, at 500 req/s: 500 × 0.02 = **10 connections busy on average** (add headroom for bursts).

The simulation below (random arrivals, random work, 10 workers, 50 ms average work) measures the number in flight with a separate gauge that samples the system at 20,000 random moments, and compares it with λ × W:

```java
import java.util.*;                                                     // Arrays, Random

public class LittlesLaw {                                               // simulate a server with c workers; check L = lambda x W and watch latency explode near 100% busy
    // Poisson arrivals at rate lambda/s, exponential work with mean s seconds, c workers, one FIFO queue
    static double[] simulate(double lambda, double s, int c, int n, long seed) {
        Random r = new Random(seed); double t = 0; double[] free = new double[c];   // when each worker is next free
        double[] arr = new double[n], done = new double[n], lat = new double[n];
        for (int i = 0; i < n; i++) {
            t += -Math.log(1 - r.nextDouble()) / lambda;                    // next arrival (exponential gaps)
            int w = 0; for (int k = 1; k < c; k++) if (free[k] < free[w]) w = k; // the worker that frees up first
            double start = Math.max(t, free[w]);
            free[w] = start + (-Math.log(1 - r.nextDouble()) * s);
            arr[i] = t; done[i] = free[w]; lat[i] = done[i] - t;
        }
        double W = Arrays.stream(lat).average().orElse(0), from = arr[n / 10], to = arr[n - 1];
        double lambdaSeen = (n - 1 - n / 10) / (to - from);              // measured arrival rate
        double[] sortedDone = done.clone(); Arrays.sort(sortedDone);
        long inSystem = 0; int samples = 20_000; Random probe = new Random(seed + 1);
        for (int k = 0; k < samples; k++) {                              // like a monitoring gauge: count requests in flight at random moments
            double x = from + probe.nextDouble() * (to - from);
            inSystem += countLE(arr, x) - countLE(sortedDone, x);
        }
        Arrays.sort(lat);
        return new double[]{lambdaSeen, W, inSystem / (double) samples, lat[(int) Math.ceil(0.99 * n) - 1]};
    }
    static int countLE(double[] sorted, double x) {                      // how many values are <= x (binary search)
        int lo = 0, hi = sorted.length;
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (sorted[mid] <= x) lo = mid + 1; else hi = mid; }
        return lo;
    }
    public static void main(String[] args) {
        double s = 0.050; int c = 10;                                    // 50 ms per request, 10 worker threads -> capacity 200 req/s
        System.out.println("10 workers, 50 ms average work: capacity = 10 / 0.05 = 200 req/s");
        System.out.println("load   busy  avg latency  p99 latency  gauge L  lambda x W");
        for (double lambda : new double[]{50, 100, 150, 180, 190, 196}) {
            double[] m = simulate(lambda, s, c, 400_000, 26);
            System.out.printf("%3.0f/s  %3.0f%%  %8.1f ms  %8.1f ms  %7.2f  %10.2f%n", lambda, 100 * lambda * s / c, m[1] * 1000, m[3] * 1000, m[2], m[0] * m[1]);
        }
    }
}
```

Real output (JDK 21):

```text
10 workers, 50 ms average work: capacity = 10 / 0.05 = 200 req/s
load   busy  avg latency  p99 latency  gauge L  lambda x W
 50/s   25%      50.0 ms     230.3 ms     2.50        2.50
100/s   50%      50.4 ms     230.7 ms     5.05        5.03
150/s   75%      56.2 ms     238.8 ms     8.45        8.42
180/s   90%      84.3 ms     306.8 ms    15.30       15.15
190/s   95%     133.5 ms     489.3 ms    25.79       25.35
196/s   98%     269.6 ms     930.2 ms    53.48       52.80
```

What it shows:
- The gauge and λ × W agree within about 2% at every load: Little's law holds.
- From 25% to 75% busy the average latency barely moves (50 → 56 ms). From 90% to 98% it triples (84 → 270 ms) and p99 approaches 1 second, with **the same code and the same hardware**.
- **Rule of thumb:** keep steady-state utilisation of the bottleneck around 70-80% so bursts don't push you onto the steep part of the curve.

## 4. Threads: Tomcat's pool and what blocking costs
> **In one line:** with classic threads, each request in flight occupies one OS thread, so the thread pool caps your concurrency.
>
> **Picture:** each cashier can serve only one customer and stands idle while the card machine is thinking.

- Spring MVC on Tomcat runs each request on a pool thread (default max 200 threads, as I know it). A request that waits 100 ms for the DB **holds its thread** for those 100 ms.
- By Little's law, 200 threads ÷ 0.1 s = **at most 2,000 req/s** even if the CPU is idle.
- Each platform thread costs a native stack (often 512 KB-1 MB reserved) and an OS scheduling entry, so thousands of them are expensive.

```yaml
# not run: application.yml
server:
  tomcat:
    threads:
      max: 200            # worker threads (default 200, as I know it)
      min-spare: 10
    accept-count: 100     # waiting connections when all threads are busy
```

## 5. Virtual threads (JDK 21) and pinning
> **In one line:** a virtual thread gives its OS thread back while it waits, so 10,000 waiting requests need 10,000 cheap objects, not 10,000 OS threads; but on JDK 21 blocking inside `synchronized` keeps the OS thread stuck (pinning).
>
> **Picture:** cashiers who step aside while the card machine thinks, so another customer can be served; except when they're holding the shop key (`synchronized`), which they can't put down.

Real run on this machine:

```java
import java.util.*;                                                     // List, ArrayList
import java.util.concurrent.*;                                          // ExecutorService, Executors
import java.util.concurrent.locks.ReentrantLock;

public class VirtualThreadsReal {                                       // real timings on this machine (JDK 21): blocking tasks, platform pool vs virtual threads, and pinning
    static double timeIt(ExecutorService ex, int tasks, Runnable job) throws Exception {
        long t0 = System.nanoTime();
        try (ex) { List<Future<?>> fs = new ArrayList<>(); for (int i = 0; i < tasks; i++) fs.add(ex.submit(job)); for (Future<?> f : fs) f.get(); } // close() waits
        return (System.nanoTime() - t0) / 1e9;
    }
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); } }

    public static void main(String[] args) throws Exception {
        int cores = Runtime.getRuntime().availableProcessors();
        System.out.println("CPU cores seen by the JVM: " + cores);
        int tasks = 10_000; long ms = 100;                               // each task "waits for the database" 100 ms
        double pool = timeIt(Executors.newFixedThreadPool(200), tasks, () -> sleep(ms));
        double virt = timeIt(Executors.newVirtualThreadPerTaskExecutor(), tasks, () -> sleep(ms));
        System.out.printf("10,000 tasks x 100 ms wait: 200 platform threads %.1f s (ideal 10,000 x 0.1 / 200 = 5.0 s); virtual threads %.2f s%n", pool, virt);
        System.out.println("virtual threads at least 10x faster here: " + (virt * 10 < pool));

        int pinTasks = 16 * cores; long pinMs = 50;                     // each task holds ITS OWN lock while sleeping: no contention at all
        double pinned = timeIt(Executors.newVirtualThreadPerTaskExecutor(), pinTasks, () -> { Object lock = new Object(); synchronized (lock) { sleep(pinMs); } });
        double unpinned = timeIt(Executors.newVirtualThreadPerTaskExecutor(), pinTasks, () -> { ReentrantLock lock = new ReentrantLock(); lock.lock(); try { sleep(pinMs); } finally { lock.unlock(); } });
        System.out.printf("%d virtual tasks sleeping 50 ms inside a lock: synchronized %.2f s (expected about %d rounds x 50 ms = %.2f s), ReentrantLock %.2f s%n",
            pinTasks, pinned, pinTasks / cores, pinTasks / cores * 0.05, unpinned);
        System.out.println("synchronized pinned the carrier threads (at least 4x slower): " + (pinned > 4 * unpinned));
    }
}
```

Real output (JDK 21):

```text
CPU cores seen by the JVM: 8
10,000 tasks x 100 ms wait: 200 platform threads 5.0 s (ideal 10,000 x 0.1 / 200 = 5.0 s); virtual threads 0.15 s
virtual threads at least 10x faster here: true
128 virtual tasks sleeping 50 ms inside a lock: synchronized 0.80 s (expected about 16 rounds x 50 ms = 0.80 s), ReentrantLock 0.05 s
synchronized pinned the carrier threads (at least 4x slower): true
```

Dry run of the numbers:
- 200 platform threads: 10,000 tasks ÷ 200 = 50 rounds × 100 ms = **5.0 s**, exactly as measured.
- Virtual threads: all 10,000 sleep at the same time; the cost is creating them and scheduling wake-ups: **0.15 s**.
- Pinning: 128 tasks on 8 carriers. With `synchronized`, each sleeping task holds its carrier, so only 8 sleep at once: 16 rounds × 50 ms = **0.80 s**. With `ReentrantLock` the virtual thread unmounts while sleeping: **0.05 s**. The locks were never contended; holding a monitor alone is enough to pin.

What to remember:
- Virtual threads help when work **waits** (DB, HTTP, files). They don't make CPU-heavy work faster.
- On JDK 21, avoid long blocking calls inside `synchronized`; use `ReentrantLock`. `-Djdk.tracePinnedThreads=full` printed pinning stack traces on JDK 21 (as I know it). JDK 24 (JEP 491) removed this pinning for `synchronized`, as I know it.
- Don't **pool** virtual threads; create one per task. To cap concurrency, use a `Semaphore` (or the connection pool itself).
- The database doesn't get more cores: with virtual threads, the **connection pool becomes the real limit**, so its size and timeout matter even more.

```yaml
# not run: Spring Boot 3.2+ (as I know it): Tomcat and @Async use virtual threads
spring:
  threads:
    virtual:
      enabled: true
```

## 6. Connection pools: HikariCP sizing, timeouts and leaks
> **In one line:** the pool caps how many queries run at once; requests beyond that wait up to `connectionTimeout`, then fail; a leaked connection shrinks the pool for good.
>
> **Picture:** 10 card machines shared by all cashiers. A cashier who walks off with one (a leak) leaves 9 for everyone, forever.

A tiny pool built from a fair `Semaphore` (the same idea as HikariCP's bag of connections), run for real:

```java
import java.util.*;                                                     // ArrayDeque, List
import java.util.concurrent.*;                                          // Semaphore, Executors, TimeUnit
import java.util.concurrent.atomic.AtomicInteger;

public class PoolWaits {                                                // a tiny connection pool (the idea behind HikariCP), run for real with virtual threads
    static class Pool {
        final Semaphore permits; final ArrayDeque<String> idle = new ArrayDeque<>(); final long timeoutMs;
        Pool(int size, long timeoutMs) { permits = new Semaphore(size, true); for (int i = 0; i < size; i++) idle.add("conn-" + i); this.timeoutMs = timeoutMs; }
        String borrow() throws InterruptedException, TimeoutException {
            if (!permits.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) throw new TimeoutException("no connection within " + timeoutMs + " ms"); // like connectionTimeout
            synchronized (idle) { return idle.poll(); }
        }
        void giveBack(String c) { synchronized (idle) { idle.add(c); } permits.release(); }
    }
    static String run(int poolSize, long timeoutMs, int requests, long holdMs, int leaks) throws Exception {
        Pool pool = new Pool(poolSize, timeoutMs); AtomicInteger ok = new AtomicInteger(), timedOut = new AtomicInteger();
        for (int i = 0; i < leaks; i++) pool.borrow();                   // code paths that forgot to close(): these never come back
        long t0 = System.nanoTime();
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) ex.submit(() -> {
                try { String c = pool.borrow(); try { Thread.sleep(holdMs); } finally { pool.giveBack(c); } ok.incrementAndGet(); }
                catch (TimeoutException e) { timedOut.incrementAndGet(); } catch (InterruptedException e) { }
                return null;
            });
        }
        double secs = (System.nanoTime() - t0) / 1e9;
        return String.format("served %d, timed out %d, took %.1f s", ok.get(), timedOut.get(), secs);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("400 requests at once, each holds a connection 20 ms:");
        System.out.println("  pool 10, timeout 30 s : " + run(10, 30_000, 400, 20, 0) + "   (ideal 400 / 10 x 20 ms = 0.8 s)");
        System.out.println("  pool 40, timeout 30 s : " + run(40, 30_000, 400, 20, 0) + "   (ideal 0.2 s)");
        System.out.println("  pool 10, timeout 0.3 s: " + run(10, 300, 400, 20, 0) + "   (about 10 x 300 / 20 = 150 fit in the timeout)");
        System.out.println("  pool 10, 8 leaked     : " + run(10, 300, 400, 20, 8) + "   (only 2 connections left: about 2 x 300 / 20 = 30)");
    }
}
```

Real output (JDK 21):

```text
400 requests at once, each holds a connection 20 ms:
  pool 10, timeout 30 s : served 400, timed out 0, took 0.8 s   (ideal 400 / 10 x 20 ms = 0.8 s)
  pool 40, timeout 30 s : served 400, timed out 0, took 0.2 s   (ideal 0.2 s)
  pool 10, timeout 0.3 s: served 150, timed out 250, took 0.3 s   (about 10 x 300 / 20 = 150 fit in the timeout)
  pool 10, 8 leaked     : served 30, timed out 370, took 0.3 s   (only 2 connections left: about 2 x 300 / 20 = 30)
```

Dry run:
- Pool 10, 20 ms per query: the pool finishes 10 queries every 20 ms = 500/s, so 400 requests take 0.8 s. The 400th request waited ~780 ms for a connection, which is where "slow DB" complaints often really come from.
- Timeout 0.3 s: in 300 ms the pool serves 10 × 300 / 20 = 150; the other 250 get "no connection within 300 ms" (HikariCP throws `SQLTransientConnectionException` after `connectionTimeout`, 30 s by default, as I know it).
- 8 leaked: only 2 connections circulate → ~30 served. Leaks look exactly like "the database is slow" from outside.

HikariCP defaults and settings (as I know them):

| Setting | Default | Meaning and advice |
|---|---|---|
| `maximumPoolSize` | 10 | Max connections. Size from the DB's capacity (section 7), not from thread count. |
| `minimumIdle` | same as max | Keep the pool full (a fixed-size pool is recommended). |
| `connectionTimeout` | 30,000 ms | Wait for a connection, then fail. Many services use 1-5 s so callers fail fast. |
| `maxLifetime` | 1,800,000 ms (30 min) | Retire connections before the DB or a firewall kills them; keep it a bit shorter than the DB's own limit. |
| `idleTimeout` | 600,000 ms | Only applies when `minimumIdle` < max. |
| `leakDetectionThreshold` | 0 (off) | Log a stack trace when a connection is held longer than this (e.g. 20 s). |

```yaml
# not run: application.yml
spring:
  datasource:
    hikari:
      maximum-pool-size: 20
      connection-timeout: 2000      # fail fast instead of 30 s
      max-lifetime: 1500000         # 25 min
      leak-detection-threshold: 20000
```

How big? Start from Little's law: peak queries/s × average hold time = average connections busy; add headroom (×1.5-2) for bursts; then check the database can actually run that many queries at once (next section). HikariCP's wiki suggests starting near `cores × 2 + effective spindles` on the DB server (as I know it), which is much smaller than most people expect. With several app instances, **all pools add up** at the database: 30 pods × 20 = 600 connections.

## 7. Why a bigger pool can be slower: the Universal Scalability Law
> **In one line:** more concurrent queries help until the database's shared parts (locks, CPU caches, disks) are saturated; past that point each extra query slows everyone down.
>
> **Picture:** adding cooks to a small kitchen: the second and third help, the tenth just bumps into the others.

USL: X(N) = X(1) · N / (1 + α(N − 1) + βN(N − 1)). α = time spent waiting on shared things; β = cost of keeping copies in sync. With assumed values:

```java
public class UslModel {                                                 // Universal Scalability Law: why "more connections" stops helping, then hurts
    static double x(int n, double x1, double alpha, double beta) {     // throughput with n concurrent queries
        return x1 * n / (1 + alpha * (n - 1) + beta * n * (n - 1));     // alpha = waiting on shared things (locks), beta = keeping copies in sync (coherency)
    }
    public static void main(String[] args) {
        double x1 = 100, alpha = 0.05, beta = 0.002;                    // assumed: 100 queries/s with one connection
        System.out.println("assumed: 1 connection = 100 queries/s, contention alpha = 0.05, coherency beta = 0.002");
        System.out.println("connections  queries/s  avg query time (Little: N / X)");
        for (int n : new int[]{1, 2, 4, 8, 16, 20, 22, 32, 64, 128, 200}) System.out.printf("%11d  %9.0f  %8.1f ms%n", n, x(n, x1, alpha, beta), 1000.0 * n / x(n, x1, alpha, beta));
        int best = 1; for (int n = 2; n <= 500; n++) if (x(n, x1, alpha, beta) > x(best, x1, alpha, beta)) best = n;
        System.out.printf("peak at N = %d (formula sqrt((1 - alpha) / beta) = %.1f)%n", best, Math.sqrt((1 - alpha) / beta));
    }
}
```

Real output (JDK 21):

```text
assumed: 1 connection = 100 queries/s, contention alpha = 0.05, coherency beta = 0.002
connections  queries/s  avg query time (Little: N / X)
          1        100      10.0 ms
          2        190      10.5 ms
          4        341      11.7 ms
          8        547      14.6 ms
         16        717      22.3 ms
         20        738      27.1 ms
         22        740      29.7 ms
         32        706      45.3 ms
         64        524     122.1 ms
        128        321     398.6 ms
        200        221     905.5 ms
peak at N = 22 (formula sqrt((1 - alpha) / beta) = 21.8)
```

- Throughput peaks at N ≈ √((1 − α)/β) ≈ 22 and **falls** after that; by Little's law the query time grows from 10 ms to 900 ms at 200 connections.
- In practice you **measure** X at a few concurrency levels with a load test, fit α and β, and size the pool near (a bit below) the peak.

## 8. Bounded queues and back-pressure
> **In one line:** a pool with an unbounded queue never says no, so overload turns into memory growth and huge latency; a bounded queue plus a rejection policy turns overload into a clear signal.
>
> **Picture:** a queue rope at the bank: when the rope is full, the guard says "come back later" (reject) or makes the person who brought a crowd do the work (caller runs).

`ThreadPoolExecutor`'s rule (it surprises people): fill **core** threads first → then **queue** → only when the queue is full, add threads up to **max** → then **reject**.

```java
import java.util.concurrent.*;                                          // ThreadPoolExecutor, queues, rejection policies
import java.util.concurrent.atomic.AtomicInteger;

public class Backpressure {                                             // what a bounded pool does when work arrives faster than it can finish
    static String run(String name, RejectedExecutionHandler policy, BlockingQueue<Runnable> q, int max) throws Exception {
        ThreadPoolExecutor ex = new ThreadPoolExecutor(2, max, 30, TimeUnit.SECONDS, q, policy);
        AtomicInteger done = new AtomicInteger(), rejected = new AtomicInteger(), onCaller = new AtomicInteger(); int peakQueue = 0;
        Thread caller = Thread.currentThread();
        for (int i = 0; i < 100; i++) {                                 // 100 tasks submitted as fast as possible
            try { ex.execute(() -> { if (Thread.currentThread() == caller) onCaller.incrementAndGet(); try { Thread.sleep(50); } catch (InterruptedException e) { } done.incrementAndGet(); }); }
            catch (RejectedExecutionException e) { rejected.incrementAndGet(); }
            peakQueue = Math.max(peakQueue, ex.getQueue().size());
        }
        int largest = ex.getLargestPoolSize();
        ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES);
        return String.format("%-36s done %3d, rejected %2d, run by the caller %2d, peak queue %3d, threads used %d", name, done.get(), rejected.get(), onCaller.get(), peakQueue, largest);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("core 2 threads, each task 50 ms, 100 tasks arrive at once:");
        System.out.println(run("unbounded queue (max 8 never used)", new ThreadPoolExecutor.AbortPolicy(), new LinkedBlockingQueue<>(), 8));
        System.out.println(run("queue 10, max 2, AbortPolicy", new ThreadPoolExecutor.AbortPolicy(), new ArrayBlockingQueue<>(10), 2));
        System.out.println(run("queue 10, max 8, AbortPolicy", new ThreadPoolExecutor.AbortPolicy(), new ArrayBlockingQueue<>(10), 8));
        System.out.println(run("queue 10, max 2, CallerRunsPolicy", new ThreadPoolExecutor.CallerRunsPolicy(), new ArrayBlockingQueue<>(10), 2));
    }
}
```

Real output (JDK 21):

```text
core 2 threads, each task 50 ms, 100 tasks arrive at once:
unbounded queue (max 8 never used)   done 100, rejected  0, run by the caller  0, peak queue  98, threads used 2
queue 10, max 2, AbortPolicy         done  12, rejected 88, run by the caller  0, peak queue  10, threads used 2
queue 10, max 8, AbortPolicy         done  18, rejected 82, run by the caller  0, peak queue  10, threads used 8
queue 10, max 2, CallerRunsPolicy    done 100, rejected  0, run by the caller 30, peak queue  10, threads used 2
```

Dry run:
- **Unbounded queue:** 2 threads busy, 98 tasks queued; `max = 8` is never used because the queue is never full. `Executors.newFixedThreadPool` uses this kind of queue.
- **Queue 10, max 2, Abort:** 2 running + 10 queued = 12 accepted; 88 rejected at once with `RejectedExecutionException`.
- **Queue 10, max 8, Abort:** the queue fills, then 6 extra threads start: 8 running + 10 queued = 18 accepted.
- **CallerRuns:** when full, the submitting thread runs the task itself; while it's busy it can't submit more, which slows the producer down. Nothing is lost; 30 tasks ran on the caller.

In a web service, the "caller" is the request thread: reject fast with **503 + Retry-After** (or 429) instead of letting requests wait 30 s and time out anyway.

## 9. Finding the bottleneck
> **In one line:** measure each resource's utilisation and wait time; the one that is near 100% busy, or has a growing wait, is the bottleneck.
>
> **Picture:** walking along the assembly line to see where boxes pile up.

| Symptom | Likely bottleneck | Check |
|---|---|---|
| CPU 95%, latency high | CPU (app) | profiler / flame graph; GC time |
| CPU 20%, all Tomcat threads busy | threads waiting on I/O | thread dump: threads in socket read or `getConnection` |
| Hikari `pending` > 0, `active` = max | connection pool or slow queries | `hikaricp_connections_pending`, slow query log (as I know the Micrometer names) |
| DB CPU 100% | the database | top queries, missing indexes (Day 3) |
| Latency grows over hours | a leak (connections, memory) | leak detection, heap usage after GC |
| Long GC pauses | heap too small or too many allocations | GC logs |

Steps that always work:
1. Write down the target (e.g. 500 req/s at p99 < 300 ms).
2. Load test with realistic data, increasing load in steps.
3. At each step record throughput, p50/p99, CPU, threads busy, pool active/pending, DB CPU.
4. The first resource to saturate is the bottleneck; fix that one, then repeat.

## 10. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, and their cost.
>
> **Picture:** opening the back of the clock.

| Call | Inside | Equivalent | Cost |
|---|---|---|---|
| `Executors.newVirtualThreadPerTaskExecutor()` | each `submit` starts a new virtual thread (a heap object with its own stack chunks), scheduled on a `ForkJoinPool` of carrier threads (one per core by default) | `Thread.ofVirtual().start(task)` per task | O(1) per task, a few hundred bytes to KBs |
| `Thread.sleep` in a virtual thread | unmounts the virtual thread (its stack is copied to the heap) and schedules a wake-up; the carrier runs others | `park` + a timer | O(1) |
| `synchronized` (JDK 21) | locks the object's monitor; a virtual thread blocking while holding it stays mounted (pinned) | `ReentrantLock` doesn't pin | O(1) uncontended |
| `ExecutorService.close()` (JDK 19+) | `shutdown()` then waits for all tasks to finish | `shutdown(); awaitTermination(...)` | waits for the slowest task |
| `Executors.newFixedThreadPool(n)` | `ThreadPoolExecutor(n, n, 0, ..., new LinkedBlockingQueue<>())`: unbounded queue | same constructor | O(1) per submit |
| `ThreadPoolExecutor.execute` | if threads < core: new thread; else `queue.offer`; if that fails and threads < max: new thread; else the rejection handler | the rule in section 8 | O(1) |
| `ArrayBlockingQueue` | a fixed array with one lock and two conditions; `offer` returns false when full | ring buffer + lock | O(1) |
| `LinkedBlockingQueue()` | linked nodes, capacity `Integer.MAX_VALUE` by default | linked list + two locks | O(1), memory grows |
| `Semaphore(n, true).tryAcquire(t, unit)` | a counter of permits (AQS); `fair = true` serves waiters in arrival order; returns false after the timeout | `synchronized` counter + `wait(timeout)` | O(1) |
| `-Math.log(1 - r.nextDouble()) / λ` | inverse transform: turns a uniform number into an exponential gap with mean 1/λ (random arrivals) | n/a | O(1) |
| `Arrays.sort(double[])` | dual-pivot quicksort for primitives | quicksort | O(n log n) |

## 11. Common mistakes
> **In one line:** the traps that make a service fall over at the first sale.
>
> **Picture:** potholes on the road, painted bright yellow.

1. Running the bottleneck at 95%+ utilisation "because it still works" (latency is on the steep part of the curve).
2. Setting the DB pool to 200 "to match Tomcat's 200 threads".
3. Forgetting that pools add up across pods at the database.
4. Leaving `connectionTimeout` at 30 s, so users wait 30 s for an error.
5. Not closing connections (no try-with-resources / not using Spring's templates); no leak detection.
6. Unbounded queues (`newFixedThreadPool`) in front of slow work.
7. Expecting `max` threads to start before the queue is full.
8. Pooling virtual threads, or using them for CPU-bound work and expecting a speed-up.
9. Long blocking calls inside `synchronized` with virtual threads on JDK 21.
10. Switching to virtual threads and removing all limits: the DB is then hit by 10,000 concurrent queries.
11. Measuring only averages; p99 is what users feel.
12. Load testing with an empty database or a single user.

## 12. Every-corner checklist
> **In one line:** tick these before saying "it will handle the load".
>
> **Picture:** the pilot's pre-flight card.

- [ ] Target throughput and p99 written down
- [ ] Little's law: in-flight requests and busy connections computed
- [ ] Bottleneck identified by measurement, kept under ~75% busy at peak
- [ ] Pool size from DB capacity; total across pods checked against the DB's `max_connections`
- [ ] `connectionTimeout` short; leak detection on in non-prod
- [ ] `maxLifetime` below the DB / firewall idle limits
- [ ] Bounded queues with a rejection policy; 503/429 with Retry-After
- [ ] Virtual threads: no long blocking in `synchronized` on JDK 21; a semaphore where a limit is needed
- [ ] Timeouts on every remote call (Day 20)
- [ ] Dashboards: throughput, p50/p99, threads busy, pool active/pending, DB CPU, GC
- [ ] Load test in steps with realistic data

## 13. Interview questions with answers
> **In one line:** short, confident answers to the usual questions.
>
> **Picture:** flash cards.

1. **What is Little's law and how do you use it?** L = λW. At 300 req/s and 200 ms, 60 requests are in flight: size threads and pools from that.
2. **Why does latency jump near full utilisation?** Waiting time grows like ρ / (1 − ρ): at 90% it's 9× the work time on average in a single-server queue, at 99% 99×.
3. **How do you size a HikariCP pool?** From peak queries/s × hold time, plus headroom, checked against what the DB can run in parallel (USL peak), and multiplied by the number of instances. Usually tens, not hundreds.
4. **What does `connectionTimeout` do?** How long a thread waits for a free connection before an exception. Keep it short so overload fails fast.
5. **How do you find a connection leak?** Pool active stuck at max with low DB activity; HikariCP's `leakDetectionThreshold` logs the stack trace of the borrower.
6. **What are virtual threads good for?** Many concurrent blocking tasks (thread-per-request I/O). Not CPU-heavy work.
7. **What is pinning?** On JDK 21, a virtual thread blocked inside `synchronized` (or native code) keeps its carrier OS thread, so with few carriers everything stalls. Use `ReentrantLock` for blocking sections.
8. **Do virtual threads remove the need for pools?** For threads yes; for scarce resources no: keep the connection pool (and semaphores) as the limit.
9. **How does `ThreadPoolExecutor` decide to add threads?** Core first, then queue, then extra threads only when the queue is full, then reject.
10. **What is back-pressure?** Signalling producers to slow down when full: reject, block, or caller-runs, instead of buffering without limit.
11. **Why can more DB connections lower throughput?** Contention and coherency costs on the DB (locks, CPU caches, context switches): the USL curve peaks and then falls.
12. **How do you approach a performance problem?** Define the target, load test in steps, measure every resource, fix the first one that saturates, repeat.

## 14. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **During a sale, p99 went from 200 ms to 8 s while CPU stayed at 30%.** Hikari pending was in the hundreds: the pool (10) was the bottleneck. Short term: raise it moderately (within DB capacity) and fix the slow query holding connections; add a short `connectionTimeout` and 503s.
2. **After scaling from 10 to 40 pods, the database refused connections.** 40 × 20 = 800 > `max_connections`. Lower per-pod pools or put a proxy pooler (e.g. PgBouncer, as I know it) in front.
3. **Every few hours the service stops answering until restart.** Pool active stuck at max, DB idle: a leak in an error path that doesn't close the connection. Turn on leak detection, use try-with-resources.
4. **After enabling virtual threads, throughput dropped.** A library does blocking I/O inside `synchronized` (pinning on JDK 21). Find it with pinning traces; upgrade the library or JDK, or switch to `ReentrantLock`.
5. **After enabling virtual threads, the DB fell over.** Concurrency was capped by Tomcat's 200 threads before; now it's capped by nothing. Keep the pool size and add a semaphore around expensive calls.
6. **A batch job's executor ate 6 GB of heap.** `newFixedThreadPool` with an unbounded queue and a fast producer. Use a bounded queue with `CallerRunsPolicy`.
7. **Connections fail with "connection reset" every ~30 minutes.** A firewall or the DB drops idle connections before Hikari retires them. Set `maxLifetime` shorter than that limit.
8. **The team wants to set `maximumPoolSize = 500` "to be safe".** Show the USL measurement: throughput peaks far lower and latency rises after it; size near the peak.

## 15. Practice tasks
> **In one line:** the 12-problem set is [day-26-practice-problems.md](day-26-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Little's law, single-server queue formulas, pool size from traffic, percentiles, Amdahl's law, the `ThreadPoolExecutor` admission rule, connection waits with timeouts, pinned vs unpinned makespan, latency budgets for parallel and sequential calls, the USL peak, leak detection, and fan-out tail latency.

## 16. Quick revision
> **In one line:** performance on one card.
>
> **Picture:** the sticky note on the monitor.

- L = λW. Keep the bottleneck ≲ 75% busy; latency explodes near 100%.
- Platform threads: concurrency ≤ pool size; virtual threads: blocking is cheap, CPU isn't.
- JDK 21 pinning: no long blocking inside `synchronized`; use `ReentrantLock`.
- Hikari: size from DB capacity (tens), sum across pods, short `connectionTimeout`, `maxLifetime` < DB limit, leak detection.
- USL: throughput peaks then falls; measure and size near the peak.
- `ThreadPoolExecutor`: core → queue → max → reject. Bounded queues; 503/429 with Retry-After.
- Find the bottleneck by measuring every resource under stepped load.
