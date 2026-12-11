# Backend Day 29: Resilience patterns (timeouts on every remote call, retries with capped backoff and jitter, retry amplification and retry budgets, idempotency for safe retries, circuit breakers with CLOSED / OPEN / HALF_OPEN, bulkheads with semaphores or separate pools, fallbacks and graceful degradation, Resilience4j in Spring Boot)

**Goal:**
- Keep a service answering when something it depends on is **slow** or **down**, instead of letting one bad dependency take everything with it.
- Know the five tools, what each one protects against, and the order they wrap a call in: **timeout**, **retry**, **circuit breaker**, **bulkhead**, **fallback**.
- Be able to explain the numbers: why no timeout means users wait for the slowest server, why retries multiply load, when a breaker opens and closes, and why a bulkhead keeps fast endpoints fast.

**How this was verified, honestly:**
- **Resilience4j and Spring Boot are not used on this machine; nothing was installed or downloaded.** Their config and annotations are marked `# not run` / `// not run` and are described as I know them from their docs (not re-read online today); names and defaults vary by version.
- What *was* run with JDK 21 (21.0.13) on 5 Dec 2026, with real outputs pasted: real HTTP calls with `java.net.http.HttpClient` to a local `com.sun.net.httpserver` server that answers in 2 s, with and without a request timeout; a count-based circuit breaker in front of a dependency that is down for 4 seconds (virtual time); a real thread pool serving a slow and a fast endpoint, with no bulkhead, a semaphore bulkhead and separate pools; and retry amplification with and without a retry budget. Timings from real threads vary by a few ms from run to run.
- Builds on [Day 19](day-19-caching-scheduling-async-events.md) (async), [Day 20](day-20-microservices-messaging.md) (service calls), [Day 26](day-26-performance-pools-virtual-threads.md) (pools) and [Day 27](day-27-redis-in-depth.md) (a cache as a fallback).

---

## 1. Simple explanation
> **In one line:** every remote call can be slow, fail, or hang; resilience patterns put a limit on how much one bad call can cost you.
>
> **Picture:** a restaurant kitchen that orders bread from a bakery: if the bakery is late, the kitchen stops waiting after a while (timeout), asks once more (retry), stops calling for an hour when the bakery is clearly closed (circuit breaker), never lets the bread problem take every cook (bulkhead), and serves rice instead (fallback).

- A dependency that is **down** fails fast; that is the easy case.
- A dependency that is **slow** is worse: each waiting call holds a thread, a connection and memory; when all threads wait, your service stops answering **even the requests that don't need that dependency**. That is a **cascading failure**.
- The tools: **timeouts** (stop waiting), **retries** (try again for short blips), **circuit breakers** (stop calling something that keeps failing), **bulkheads** (limit how many threads one dependency can hold), **fallbacks** (answer something useful instead of an error).

## 2. Key definitions
> **In one line:** the words used in every resilience discussion.
>
> **Picture:** labels on the kitchen's emergency board.

| Term | Meaning |
|---|---|
| Connect timeout | How long to wait to open a TCP connection. |
| Request (read) timeout | How long to wait for the answer after sending the request. |
| Deadline | A total time budget for the whole user request, passed down to each call (what's left of it). |
| Retry | Sending the same request again after a failure. |
| Backoff / jitter | Waiting longer between tries / adding randomness so clients don't retry in step. |
| Idempotent | Doing it twice has the same effect as once (GET, PUT, DELETE; POST with an idempotency key). |
| Retry amplification | Retries at several layers multiply: 3 tries at each of 4 layers = 81 calls. |
| Retry budget | Retries allowed only up to a percentage (e.g. 10%) of normal calls. |
| Circuit breaker | Counts recent failures; when there are too many, it stops calls for a while (OPEN), then lets a few test calls through (HALF_OPEN). |
| Bulkhead | A limit on concurrent calls to one dependency (a semaphore or its own pool). |
| Fallback | A substitute answer: cached data, a default, a reduced feature, or a clear "try later". |
| Load shedding | Refusing some requests early (HTTP 429/503) so the rest are served well. |
| Cascading failure | One slow dependency fills every thread, so the whole service (and its callers) fail. |

## 3. Timeouts: the first thing to add
> **In one line:** a call without a timeout waits as long as the slowest server decides; with 10 threads and 40 requests, that wait multiplies.
>
> **Picture:** a cook waiting at the bakery door without a watch: every other order waits too.

```java
import com.sun.net.httpserver.HttpServer;                               // a tiny HTTP server built into the JDK
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;                                                 // HttpClient, HttpRequest, HttpResponse, HttpTimeoutException
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public class Timeouts {
    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);   // port 0 = any free port
        server.createContext("/slow", ex -> { try { Thread.sleep(2_000); } catch (InterruptedException e) { } byte[] b = "ok".getBytes(); ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close(); });
        server.setExecutor(Executors.newFixedThreadPool(50)); server.start();
        URI slow = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow");
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

        long t0 = System.nanoTime();                                    // 1) no request timeout: we wait as long as the server takes
        HttpResponse<String> r = client.send(HttpRequest.newBuilder(slow).build(), HttpResponse.BodyHandlers.ofString());
        System.out.printf("no timeout:        status %d after %,d ms%n", r.statusCode(), (System.nanoTime() - t0) / 1_000_000);

        t0 = System.nanoTime();                                         // 2) a 300 ms request timeout: fail fast
        try { client.send(HttpRequest.newBuilder(slow).timeout(Duration.ofMillis(300)).build(), HttpResponse.BodyHandlers.ofString()); }
        catch (HttpTimeoutException e) { System.out.printf("300 ms timeout:    %s after %,d ms%n", e.getClass().getSimpleName(), (System.nanoTime() - t0) / 1_000_000); }

        // 3) 40 user requests arrive at once; our service has 10 threads, each calling the slow dependency
        for (Duration timeout : new Duration[]{null, Duration.ofMillis(300)}) {
            ExecutorService pool = Executors.newFixedThreadPool(10); List<Future<Long>> fs = new ArrayList<>(); long start = System.nanoTime();
            for (int i = 0; i < 40; i++) fs.add(pool.submit(() -> {
                HttpRequest.Builder b = HttpRequest.newBuilder(slow); if (timeout != null) b.timeout(timeout);
                try { client.send(b.build(), HttpResponse.BodyHandlers.ofString()); } catch (HttpTimeoutException e) { /* fallback answer */ }
                return (System.nanoTime() - start) / 1_000_000; }));
            long worst = 0; for (Future<Long> f : fs) worst = Math.max(worst, f.get()); pool.shutdown();
            System.out.printf("40 requests, 10 threads, %-14s the last user waited %,d ms%n", timeout == null ? "no timeout:" : "300 ms timeout:", worst);
        }
        server.stop(0); ((ExecutorService) server.getExecutor()).shutdownNow();
    }
}
```

Real output (JDK 21):

```text
no timeout:        status 200 after 2,085 ms
300 ms timeout:    HttpTimeoutException after 302 ms
40 requests, 10 threads, no timeout:    the last user waited 8,154 ms
40 requests, 10 threads, 300 ms timeout: the last user waited 1,204 ms
```

What it shows:
- Without a request timeout the call took as long as the server (~2 s). With `timeout(300 ms)`, `HttpTimeoutException` came after ~300 ms.
- **The queue effect:** 40 requests on 10 threads, each stuck ~2 s, means 4 rounds: the last user waited ~8 s. With a 300 ms timeout and a fallback the last user waited ~1.2 s. Timeouts protect **your threads**, not just one user.
- Choose the timeout from the dependency's real latency (e.g. a bit above its p99), and keep the **whole chain** inside the user's deadline: if the user's request has 2 s, three sequential calls can't each have 2 s.
- `HttpClient` has `connectTimeout` (builder) and a per-request `timeout`; JDBC has `setQueryTimeout` and the pool's connection timeout; Kafka, Redis and gRPC clients all have their own. Check every one: defaults are often "forever" or very long (as I know it, the JDK `HttpClient` has no request timeout by default).

## 4. Retries: only for short blips, only when safe, and never everywhere
> **In one line:** retry idempotent calls a few times with capped exponential backoff and jitter, at one layer, within a budget.
>
> **Picture:** knocking on the bakery door again after a minute is fine; every cook in the chain knocking three times is a crowd.

```java
import java.util.*;

public class RetryAmplification {
    // A calls B calls C calls D. Each layer tries up to `tries` times when the call below fails.
    // D is down (every call fails). How many calls reach D for ONE user request?
    static long callsToBottom(int depth, int tries) { return (long) Math.pow(tries, depth); }
    // retry budget: a client may send retries only while retries <= ratio x first tries (counted over the last window)
    static double withBudget(double failRate, double ratio, int tries, Random r, int requests) {
        long first = 0, retries = 0, sent = 0;
        for (int i = 0; i < requests; i++) {
            first++; sent++; boolean ok = r.nextDouble() >= failRate;
            for (int a = 2; a <= tries && !ok; a++) {
                if (retries + 1 > ratio * first) break;                // budget spent: give up instead of retrying
                retries++; sent++; ok = r.nextDouble() >= failRate;
            }
        }
        return (double) sent / requests;
    }
    static double noBudget(double failRate, int tries, Random r, int requests) {
        long sent = 0;
        for (int i = 0; i < requests; i++) { boolean ok = false; for (int a = 1; a <= tries && !ok; a++) { sent++; ok = r.nextDouble() >= failRate; } }
        return (double) sent / requests;
    }
    public static void main(String[] args) {
        System.out.println("calls reaching the failing bottom service for one user request:");
        for (int depth = 1; depth <= 4; depth++) System.out.printf("  %d layer(s) of retrying callers, 3 tries each: %,d calls%n", depth, callsToBottom(depth, 3));
        System.out.println("load on one dependency per request (3 tries per call), 100,000 requests:");
        for (double fr : new double[]{0.01, 0.10, 0.50, 1.00}) {
            System.out.printf("  failure rate %3.0f%%: no budget %.2fx, 10%% retry budget %.2fx%n", fr * 100, noBudget(fr, 3, new Random(1), 100_000), withBudget(fr, 0.10, 3, new Random(1), 100_000));
        }
    }
}
```

Real output (JDK 21):

```text
calls reaching the failing bottom service for one user request:
  1 layer(s) of retrying callers, 3 tries each: 3 calls
  2 layer(s) of retrying callers, 3 tries each: 9 calls
  3 layer(s) of retrying callers, 3 tries each: 27 calls
  4 layer(s) of retrying callers, 3 tries each: 81 calls
load on one dependency per request (3 tries per call), 100,000 requests:
  failure rate   1%: no budget 1.01x, 10% retry budget 1.01x
  failure rate  10%: no budget 1.11x, 10% retry budget 1.10x
  failure rate  50%: no budget 1.75x, 10% retry budget 1.10x
  failure rate 100%: no budget 3.00x, 10% retry budget 1.10x
```

What it shows:
- **Amplification:** if each of 4 layers retries 3 times, one user request becomes **81 calls** to the failing service, just when it is weakest. Retry at **one** layer (usually the one closest to the user or to the dependency, not both).
- **Budgets:** without a budget a dependency failing 50% of the time gets 1.75x the load, and 3x when it fails completely. A **10% retry budget** keeps it at 1.10x whatever happens: retries help with blips but can't turn an outage into an attack.
- **Backoff and jitter:** spread retries out (100 ms, 200 ms, 400 ms ... with full jitter); [LLD Day 26](../low-level-design/day-26-job-scheduler.md) §8 simulates a storm without jitter.
- **What to retry:** timeouts, connection errors, 502/503/504 and 429 (respect `Retry-After`). **Not** 400/401/403/404/409/422: they will fail again.
- **Only idempotent operations**, or make them idempotent: a POST /payments with an `Idempotency-Key` header that the server stores with the result, so a retry returns the first result instead of charging twice.

## 5. Circuit breaker: stop calling what is clearly broken
> **In one line:** CLOSED counts failures; too many in the window → OPEN (fail fast, use the fallback); after a wait → HALF_OPEN lets a few test calls through; all good → CLOSED, any failure → OPEN again.
>
> **Picture:** the kitchen manager pins a note "bakery closed, don't call" and checks again every hour with one call.

```java
import java.util.*;                                                     // ArrayDeque

public class CircuitBreaker {
    enum State { CLOSED, OPEN, HALF_OPEN }
    // a count-based breaker: the last `window` calls; opens at >= rateLimit % failures once at least `minCalls` were seen
    static final class Breaker {
        final int window, minCalls, ratePct, halfOpenCalls; final long openMs; State state = State.CLOSED; long openedAt; int trial, trialOk;
        final ArrayDeque<Boolean> last = new ArrayDeque<>(); final List<String> events = new ArrayList<>();
        Breaker(int window, int minCalls, int ratePct, long openMs, int halfOpenCalls) { this.window = window; this.minCalls = minCalls; this.ratePct = ratePct; this.openMs = openMs; this.halfOpenCalls = halfOpenCalls; }
        boolean allow(long now) {
            if (state == State.OPEN && now - openedAt >= openMs) { move(State.HALF_OPEN, now); trial = 0; trialOk = 0; }
            if (state == State.OPEN) return false;                     // fail fast: don't even call
            if (state == State.HALF_OPEN && trial >= halfOpenCalls) return false;
            if (state == State.HALF_OPEN) trial++;
            return true;
        }
        void record(boolean ok, long now) {
            if (state == State.HALF_OPEN) {
                if (!ok) { move(State.OPEN, now); openedAt = now; }                                  // any trial failure: open again
                else if (++trialOk == halfOpenCalls) { move(State.CLOSED, now); last.clear(); }       // all trial calls worked: close, forget the old window
                return;
            }
            last.addLast(ok); if (last.size() > window) last.removeFirst();
            long fails = last.stream().filter(b -> !b).count();
            if (last.size() >= minCalls && fails * 100 >= (long) ratePct * last.size()) { move(State.OPEN, now); openedAt = now; }
        }
        void move(State s, long now) { events.add(now + " ms: " + state + " -> " + s); state = s; }
    }
    public static void main(String[] args) {
        // a dependency that fails every call between 2,000 and 6,000 ms; we call it every 50 ms for 10 s
        for (boolean useBreaker : new boolean[]{false, true}) {
            Breaker b = new Breaker(10, 5, 50, 1_000, 3); int sent = 0, failedSent = 0, fastFail = 0, ok = 0;
            for (long t = 0; t < 10_000; t += 50) {
                boolean depUp = t < 2_000 || t >= 6_000;
                if (useBreaker && !b.allow(t)) { fastFail++; continue; }
                sent++; if (depUp) ok++; else failedSent++;
                if (useBreaker) b.record(depUp, t);
            }
            System.out.printf("%-16s calls sent %3d (failed %3d), answered from the fallback at once %3d, successes %3d%n", useBreaker ? "with breaker:" : "without breaker:", sent, failedSent, fastFail, ok);
            if (useBreaker) b.events.forEach(e -> System.out.println("    " + e));
        }
    }
}
```

Real output (JDK 21):

```text
without breaker: calls sent 200 (failed  80), answered from the fallback at once   0, successes 120
with breaker:    calls sent 124 (failed   8), answered from the fallback at once  76, successes 116
    2200 ms: CLOSED -> OPEN
    3200 ms: OPEN -> HALF_OPEN
    3200 ms: HALF_OPEN -> OPEN
    4200 ms: OPEN -> HALF_OPEN
    4200 ms: HALF_OPEN -> OPEN
    5200 ms: OPEN -> HALF_OPEN
    5200 ms: HALF_OPEN -> OPEN
    6200 ms: OPEN -> HALF_OPEN
    6300 ms: HALF_OPEN -> CLOSED
```

What it shows (dependency down from 2,000 to 6,000 ms, one call every 50 ms; window 10 calls, opens at ≥ 50% failures after at least 5 calls, waits 1 s, then 3 test calls):
- **Without** a breaker, all 80 calls during the outage went to the broken service (each would also cost a timeout in real life).
- **With** the breaker it opened at 2,200 ms after 5 failures; then only **8 failed calls** reached the dependency (one probe per second while it was still down) and 76 were answered from the fallback **at once**.
- It closed at 6,300 ms after three good test calls. Success count dropped from 120 to 116: the price is a little lag after recovery, which is why the open wait is short (seconds) and the half-open state exists.
- Real breakers (Resilience4j, as I know it) also count **slow calls** as failures (a slow-call threshold), use count- or time-based windows, and expose the state as a metric: alert when a breaker opens.

## 6. Bulkheads: one slow dependency must not take every thread
> **In one line:** cap the threads (or concurrent calls) each dependency may hold, so other endpoints keep working.
>
> **Picture:** a ship's hull split into compartments: one leak floods one compartment, not the ship.

```java
import java.util.*;
import java.util.concurrent.*;                                          // ExecutorService, Semaphore, Future

public class Bulkhead {
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
    // 40 /report calls (a slow dependency: 500 ms) and 40 /price calls (10 ms) arrive at once, interleaved
    static void run(String name, ExecutorService reportPool, ExecutorService pricePool, Semaphore reportPermits) throws Exception {
        List<Future<Long>> prices = new ArrayList<>(); List<Future<Boolean>> reports = new ArrayList<>(); long start = System.nanoTime();
        for (int i = 0; i < 40; i++) {
            reports.add(reportPool.submit(() -> {
                if (reportPermits != null && !reportPermits.tryAcquire()) return false;   // bulkhead full: answer "try later" at once
                try { sleep(500); return true; } finally { if (reportPermits != null) reportPermits.release(); } }));
            prices.add(pricePool.submit(() -> { sleep(10); return (System.nanoTime() - start) / 1_000_000; }));
        }
        long[] ms = new long[40]; for (int i = 0; i < 40; i++) ms[i] = prices.get(i).get(); Arrays.sort(ms);
        int done = 0; for (Future<Boolean> f : reports) if (f.get()) done++;
        System.out.printf("  %-40s /price median %,5d ms, slowest %,5d ms; /report served %2d, refused at once %2d%n", name, ms[19], ms[39], done, 40 - done);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("one service, 8 worker threads in total:");
        ExecutorService shared = Executors.newFixedThreadPool(8);
        run("shared pool (no bulkhead):", shared, shared, null);
        run("shared pool + semaphore(4) on /report:", shared, shared, new Semaphore(4));
        shared.shutdown();
        ExecutorService rp = Executors.newFixedThreadPool(4), pp = Executors.newFixedThreadPool(4);
        run("separate pools, 4 + 4 threads:", rp, pp, null);
        rp.shutdown(); pp.shutdown();
    }
}
```

Real output (JDK 21):

```text
one service, 8 worker threads in total:
  shared pool (no bulkhead):               /price median 1,045 ms, slowest 2,536 ms; /report served 40, refused at once  0
  shared pool + semaphore(4) on /report:   /price median    51 ms, slowest   102 ms; /report served  4, refused at once 36
  separate pools, 4 + 4 threads:           /price median    51 ms, slowest   102 ms; /report served 40, refused at once  0
```

What it shows (8 threads, 40 slow `/report` calls of 500 ms and 40 fast `/price` calls of 10 ms arriving together):
- **Shared pool:** `/price` waited behind the reports: median ~1 s, slowest ~2.5 s, for a 10 ms job.
- **Semaphore bulkhead (4) on `/report`:** at most 4 reports run; the other 36 get "try later" at once, and `/price` stays at ~50-100 ms.
- **Separate pools (4 + 4):** `/price` is just as fast, and every report is still served, but they queue (40 × 500 ms / 4 threads = about 5 s for the last one). Choose: refuse quickly (semaphore) or queue with a limit (pool with a bounded queue).
- With virtual threads ([Day 26](day-26-performance-pools-virtual-threads.md)) threads are cheap, so the bulkhead becomes a **semaphore around the dependency** (its connection pool is the real limit).

## 7. Fallbacks and graceful degradation
> **In one line:** decide in advance what the user sees when a dependency is out.
>
> **Picture:** the menu note "no fresh bread today, rice instead".

| Dependency down | Fallback |
|---|---|
| Recommendations | show the top sellers (a precomputed list) |
| Prices service | the last price from the cache with a "may be out of date" flag, or refuse checkout (never sell at a wrong price) |
| Reviews | hide the section |
| Payment provider | queue the order as "payment pending" and retry in the background, or offer another provider |
| Search | a simpler database search with fewer filters |

- A fallback must be **cheaper and more reliable** than the call it replaces (a fallback that calls another remote service can fail too).
- Some failures must **not** be hidden: a failed payment must not show "paid".
- Return clear errors for what can't be degraded: `503` with `Retry-After`, not a hung connection.

## 8. Resilience4j in Spring Boot (as I know it, not run)
> **In one line:** annotations or decorators wrap a method with the same five tools; configure them per dependency.
>
> **Picture:** the same emergency board, printed and laminated.

```yaml
# not run: application.yml for resilience4j-spring-boot3 (names as I know them)
resilience4j:
  circuitbreaker:
    instances:
      prices:
        sliding-window-type: COUNT_BASED
        sliding-window-size: 20
        minimum-number-of-calls: 10
        failure-rate-threshold: 50          # percent
        slow-call-duration-threshold: 500ms
        slow-call-rate-threshold: 50
        wait-duration-in-open-state: 5s
        permitted-number-of-calls-in-half-open-state: 3
  retry:
    instances:
      prices:
        max-attempts: 3                     # including the first call
        wait-duration: 100ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2
        retry-exceptions: [java.io.IOException, java.util.concurrent.TimeoutException]
  bulkhead:
    instances:
      prices:
        max-concurrent-calls: 20
        max-wait-duration: 0                # refuse at once when full
  timelimiter:
    instances:
      prices:
        timeout-duration: 800ms
```

```java
// not run: a Spring bean method wrapped by the annotations
@CircuitBreaker(name = "prices", fallbackMethod = "cachedPrice")
@Retry(name = "prices")
@Bulkhead(name = "prices")
public Price price(String sku) { return pricesClient.get(sku); }       // the HTTP client has its own timeout too

Price cachedPrice(String sku, Throwable t) { return cache.lastKnown(sku).markStale(); } // same arguments + the exception
```

- **Order:** as far as I know the default aspect order is Retry → CircuitBreaker → RateLimiter → TimeLimiter → Bulkhead → your method (Retry outermost). So each retry passes through the breaker, and an OPEN breaker stops the retries quickly too.
- The breaker should count only failures that mean "the dependency is unhealthy" (timeouts, 5xx), not "the user sent bad data" (4xx): configure `ignore-exceptions` / `record-exceptions`.
- Expose them in Actuator ([Day 18](day-18-actuator-logging.md)) and alert on state changes.

## 9. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `HttpServer.create(addr, 0)` + `createContext` | a small HTTP/1.1 server in the JDK (`jdk.httpserver` module); a handler per path; `setExecutor` picks the threads | a `ServerSocket` accept loop that parses requests | per request: a thread from the executor |
| `HttpClient.newBuilder().connectTimeout(d)` | the limit for opening the TCP connection | `Socket.connect(addr, ms)` | - |
| `HttpRequest.newBuilder(uri).timeout(d)` | a timer started when the request is sent; when it fires, `send` throws `HttpTimeoutException` | `Socket.setSoTimeout(ms)` on reads | one timer per request |
| `client.send(req, BodyHandlers.ofString())` | blocking send; reads the whole body into a `String` | `sendAsync(...).join()` | O(body) |
| `ExecutorService.submit` + `Future.get()` | puts the task in the pool's queue; `get` blocks until it finishes | a queue plus worker threads plus a latch per task | O(1) to submit |
| `Semaphore.tryAcquire()` / `release()` | a CAS on a permit count; `tryAcquire` returns false at once if none are left | an `AtomicInteger` with a compare-and-set loop | O(1) |
| `ArrayDeque` as a sliding window | a circular array; `addLast` / `removeFirst` move indexes | a ring buffer of the last N results | O(1) per call |
| `Math.pow(3, depth)` | a floating-point power; fine for small exact integers like 3^4 | a loop multiplying by 3 | O(1) |

## 10. Common mistakes
> **In one line:** the ways resilience patterns are missing or misused.
>
> **Picture:** the kitchen's accident log.

1. **No timeout on a remote call** (the default is often infinite or very long).
2. **Timeouts longer than the caller's own timeout**, so the caller gives up while you keep working.
3. **Retrying non-idempotent calls** (double charges) or 4xx errors.
4. **Retries at every layer** (81x amplification); no backoff; no jitter.
5. **A breaker that counts 4xx as failures** and opens because users typed wrong data.
6. **A fallback that calls another fragile service**, or hides a failure that must be visible (payments).
7. **One thread pool for everything** in a blocking service, so one slow dependency stops all endpoints.
8. **A breaker per instance with too few calls** to ever reach the minimum, so it never opens.
9. **Not monitoring** breaker state, retry counts and timeouts, so problems are found by users.
10. **Testing only the happy path.** Inject latency and failures (a fault proxy, chaos tests) to see the patterns work.

## 11. Every-corner checklist
> **In one line:** questions to ask for each dependency.
>
> **Picture:** the inspector's clipboard.

- Connect and request timeouts set? Inside the user's deadline?
- Which errors are retried, how many times, with what backoff and jitter? Is the operation idempotent (or keyed)?
- Is anyone else in the chain retrying the same call?
- Breaker thresholds, window, open wait, half-open calls; which exceptions count?
- Bulkhead size vs the dependency's connection pool and your threads.
- What does the user see when it's down (fallback)? Is that fallback safe and cheap?
- Metrics and alerts for timeouts, retries, breaker state, bulkhead rejections.
- Has it been tested with an injected slow or failing dependency?

## 12. Interview questions with answers
> **In one line:** short answers that show you've done this in production.
>
> **Picture:** the whiteboard round.

1. **Why is a slow dependency worse than a dead one?** A dead one fails fast; a slow one holds threads and connections until everything waits: a cascading failure.
2. **How do you choose a timeout?** From measured latency (a bit above p99) and the caller's deadline; shorter than the caller's timeout.
3. **When is a retry safe?** For transient errors (timeouts, 503, connection resets) on idempotent operations; with backoff, jitter and a limit.
4. **What is retry amplification?** Retries at several layers multiply load (3 tries × 4 layers = 81); retry at one layer and use a retry budget.
5. **Explain the breaker's states.** CLOSED counts failures; OPEN fails fast for a wait time; HALF_OPEN allows a few test calls: success closes, failure opens.
6. **Bulkhead vs rate limiter?** A bulkhead limits **concurrent** calls (protects your resources); a rate limiter limits calls **per second** (protects the other side or enforces quotas).
7. **Where do you put the fallback?** Close to the feature: decide per use case what an acceptable degraded answer is.
8. **How do you make a POST retry-safe?** An idempotency key stored with the result on the server; the retry returns the stored result.
9. **What does Resilience4j do?** Decorators for retry, circuit breaker, bulkhead, rate limiter and time limiter, configurable per instance, with metrics; Spring annotations apply them.
10. **What order do you wrap them in?** Retry outside the breaker (so an open breaker stops retries), timeouts inside, bulkhead closest to the call; that is Resilience4j's default order, as I know it.
11. **How do you test resilience?** Fault injection: a proxy that adds latency or errors (e.g. Toxiproxy, as I know it), WireMock delays, chaos experiments in staging.
12. **What is load shedding?** Refusing requests early (429/503) when overloaded so the accepted ones finish in time.

## 13. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **The recommendations service got slow and the whole shop went down.** No timeout and a shared pool; add a timeout, a bulkhead and a fallback (top sellers).
2. **The payments provider had a 2-minute blip and some customers were charged twice.** Retries without idempotency keys; send a key and let the provider deduplicate.
3. **After a database failover, traffic to it was 5x normal for 10 minutes.** Retry storms from every layer; retry at one layer with jitter and a budget.
4. **The breaker opened at 3 a.m. because of one bot sending bad requests.** 400s counted as failures; record only timeouts and 5xx.
5. **The breaker never opens even when the dependency is clearly failing.** 20 instances, each with a minimum of 100 calls in a window, each seeing 10; lower the minimum or use a time-based window.
6. **Users see "price unavailable" for 30 s after the price service recovered.** A long open wait; shorten it, and allow more half-open test calls.
7. **A timeout of 5 s on a call inside an API with a 3 s gateway timeout.** The gateway gave up first while the work continued; pass deadlines down and use shorter timeouts.
8. **Everything is configured but nobody knew the breaker was open for a day.** Add metrics and alerts on breaker state changes and fallback counts.

## 14. Practice tasks
> **In one line:** the 12-problem set is [day-29-practice-problems.md](day-29-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Deadline budgets for a call chain, retry decisions by error type, backoff with jitter bounds, retry amplification, retry budgets, a count-based circuit breaker, a time-based breaker with slow calls, a semaphore bulkhead, a thread-pool bulkhead with a bounded queue, a fallback chain, an idempotency-key store, and load shedding by queue time.

## 15. Quick revision
> **In one line:** resilience on one card.
>
> **Picture:** the sticky note on the monitor.

- Every remote call gets a timeout, shorter than the caller's; pass deadlines down.
- Retry only transient errors on idempotent calls, with capped backoff and jitter, at one layer, within a budget.
- Circuit breaker: CLOSED → OPEN on a failure rate (incl. slow calls) → HALF_OPEN test calls → CLOSED or OPEN.
- Bulkheads cap concurrent calls per dependency so others keep working.
- Plan fallbacks per feature; never fake success; monitor and test with injected faults.
