# Mock loop Day 5: SDE-2, SaaS platform style

**Level:** SDE-2 (3 to 6 years). **Company style:** a B2B SaaS company running many services: harder graph problems, a concurrent LLD, a design round about asynchronous pipelines, a backend round on resilience, and behavioral questions about influence and mentoring. **Format:** six rounds of 60 minutes. Back to the [mock loops index](INDEX.md).

Cover the "You" lines, answer out loud, compare, and score with each rubric. Names are placeholders.

## Before the loop
> **In one line:** SDE-2 loops look for judgement: you choose between options and defend the choice.
>
> **Picture:** an experienced driver: not just following the road, but choosing the route and explaining why.

| Round | Focus today | Warm-up |
|---|---|---|
| DSA | Dijkstra and monotonic deque | [Shortest paths](../../java-dsa/day-27-shortest-paths.md), [monotonic stack and deque](../../java-dsa/day-38-monotonic-stack-deque.md) |
| LLD | a thread-safe rate limiter library | [Rate limiter LLD](../../low-level-design/day-11-rate-limiter.md), [concurrency in LLD](../../low-level-design/day-05-concurrency-in-lld.md) |
| System design | notifications | [Notification system](../../system-design/day-14-notification-system.md), [message queues](../../system-design/day-06-message-queues-event-driven.md) |
| Spring and backend | timeouts, retries, circuit breakers, async | [Microservices and messaging](../../backend/day-20-microservices-messaging.md) |
| SQL | query plans and LAG | [Indexes and B-trees](../../backend/day-03-indexes-and-btrees.md) |
| Behavioral | influence and mentoring | [STAR bank](../../interview-kit/03-star-behavioral-bank.md) |

## Round 1: DSA (60 minutes)
> **In one line:** Dijkstra with lazy deletion, then sliding-window maximum with a monotonic deque.
>
> **Picture:** water spreading through pipes of different lengths, and a queue where shorter people step out when a taller one arrives.

**Interviewer:** We have n services and directed latencies between them. A request starts at service k. How long until every service has been reached? Return -1 if some service is unreachable.

**You:** Single-source shortest paths with non-negative weights, so Dijkstra with a priority queue: O((V + E) log V). The answer is the largest shortest distance. I use the "lazy deletion" version: push duplicates and skip entries whose distance is stale, which is simpler than decrease-key in Java.

**Interviewer:** Why not BFS?

**You:** BFS gives the fewest hops, not the smallest total latency, when weights differ. BFS would be right only if every edge had the same weight; with weights 0 and 1, a 0-1 BFS with a deque works.

```java
import java.util.*; // lists, arrays, priority queue

public class NetworkDelay { // round 1a: Dijkstra
    static int delay(int[][] edges, int n, int k) { // edges: {from, to, ms}, services 1..n
        List<List<int[]>> adj = new ArrayList<>(); for (int i = 0; i <= n; i++) adj.add(new ArrayList<>()); // adjacency lists
        for (int[] e : edges) adj.get(e[0]).add(new int[]{e[1], e[2]}); // directed edges
        int[] dist = new int[n + 1]; Arrays.fill(dist, Integer.MAX_VALUE); dist[k] = 0; // best known times
        PriorityQueue<int[]> pq = new PriorityQueue<>(Comparator.comparingInt(a -> a[1])); pq.add(new int[]{k, 0}); // (node, time), smallest first
        while (!pq.isEmpty()) { // O((V + E) log V)
            int[] cur = pq.poll(); int u = cur[0], d = cur[1]; // closest unsettled node
            if (d > dist[u]) continue; // stale entry: skip (lazy deletion)
            for (int[] e : adj.get(u)) if (d + e[1] < dist[e[0]]) { dist[e[0]] = d + e[1]; pq.add(new int[]{e[0], dist[e[0]]}); } // relax
        }
        int worst = 0; for (int i = 1; i <= n; i++) { if (dist[i] == Integer.MAX_VALUE) return -1; worst = Math.max(worst, dist[i]); } // everyone reached?
        return worst; // time for the last service
    }
    public static void main(String[] args) { // tests
        System.out.println(delay(new int[][]{{2, 1, 1}, {2, 3, 1}, {3, 4, 1}}, 4, 2)); // 2
        System.out.println(delay(new int[][]{{1, 2, 5}, {1, 3, 1}, {3, 2, 1}}, 3, 1)); // the indirect path wins: 2
        System.out.println(delay(new int[][]{{1, 2, 1}}, 3, 1)); // service 3 unreachable: -1
    }
}
```

Output:

```text
2
2
-1
```

**Interviewer:** Follow-up: for a stream of per-second latency numbers, report the maximum of every window of k seconds.

**You:** A monotonic deque of indices whose values decrease from front to back. For each new value, pop smaller values from the back (they can never be the maximum again), push the index, pop the front if it fell out of the window, and the front is the window maximum. Each index enters and leaves once, so O(n).

```java
import java.util.ArrayDeque; // the monotonic deque
import java.util.Arrays; // printing

public class WindowMax { // round 1b: sliding window maximum
    static int[] maxes(int[] a, int k) { // O(n) time, O(k) space
        int[] out = new int[Math.max(0, a.length - k + 1)]; ArrayDeque<Integer> dq = new ArrayDeque<>(); // results and indices
        for (int i = 0; i < a.length; i++) { // each new second
            while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); // smaller values can never be a maximum again
            dq.addLast(i); // the new index
            if (dq.peekFirst() <= i - k) dq.pollFirst(); // front left the window
            if (i >= k - 1) out[i - k + 1] = a[dq.peekFirst()]; // the front is the maximum
        }
        return out; // one maximum per window
    }
    public static void main(String[] args) { // tests
        System.out.println(Arrays.toString(maxes(new int[]{1, 3, -1, -3, 5, 3, 6, 7}, 3))); // [3, 3, 5, 5, 6, 7]
        System.out.println(Arrays.toString(maxes(new int[]{9, 8, 7, 6}, 2))); // decreasing: [9, 8, 7]
        System.out.println(Arrays.toString(maxes(new int[]{4}, 2))); // window bigger than input: []
    }
}
```

Output:

```text
[3, 3, 5, 5, 6, 7]
[9, 8, 7]
[]
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Algorithm choice | BFS for weighted graphs | Dijkstra with help | Dijkstra, and explains when BFS or 0-1 BFS fits |
| Implementation | decrease-key confusion | works | lazy deletion with the stale check |
| Second problem | O(nk) | heap O(n log n) | monotonic deque O(n) with the invariant stated |
| Edge cases | none | unreachable | unreachable, k larger than input, decreasing input |
| Pace | one problem | two with hints | two clean solutions with time to spare |

## Round 2: LLD (60 minutes)
> **In one line:** an embeddable token-bucket limiter with per-key locking, a fake clock and a concurrent test.
>
> **Picture:** a row of ticket machines, one per queue, each with its own lock.

**Interviewer:** Write a rate limiter library our services can embed: per-key limits, safe under many threads, and testable.

**You:** Interface `RateLimiter { boolean tryAcquire(String key); }`. Implementation: token bucket per key in a `ConcurrentHashMap`, created with `computeIfAbsent`. Each bucket synchronises on itself, so different keys never contend. Time comes from an injected `LongSupplier` clock, so tests can move time by hand instead of sleeping. I will store tokens as a long in "micro-tokens" to avoid floating-point drift.

**Interviewer:** Why not one global lock?

**You:** It would be correct but every request in the service would queue on it. Per-key locks keep contention to requests for the same key, which is the contention we actually need.

```java
import java.util.Map; // map interface
import java.util.concurrent.*; // ConcurrentHashMap, executors, latches
import java.util.concurrent.atomic.AtomicInteger; // counting results
import java.util.concurrent.atomic.AtomicLong; // a fake clock
import java.util.function.LongSupplier; // injectable time source

public class RateLimiterLib { // round 2: a thread-safe, testable limiter
    interface RateLimiter { boolean tryAcquire(String key); } // what callers see
    static final class TokenBucketLimiter implements RateLimiter { // the implementation
        private static final long SCALE = 1_000_000; // micro-tokens: integers, no floating-point drift
        private final long capacity, refillPerSecond; private final LongSupplier nanoClock; // settings and time
        private final Map<String, Bucket> buckets = new ConcurrentHashMap<>(); // one bucket per key
        private final class Bucket { long tokens = capacity * SCALE; long last = nanoClock.getAsLong(); } // full at start
        TokenBucketLimiter(long capacity, long refillPerSecond, LongSupplier nanoClock) { this.capacity = capacity; this.refillPerSecond = refillPerSecond; this.nanoClock = nanoClock; } // constructor
        public boolean tryAcquire(String key) { // thread-safe per key
            Bucket b = buckets.computeIfAbsent(key, k -> new Bucket()); // atomic creation
            synchronized (b) { // only callers of this key wait here
                long now = nanoClock.getAsLong(); // current time
                b.tokens = Math.min(capacity * SCALE, b.tokens + (now - b.last) * refillPerSecond * SCALE / 1_000_000_000L); // refill
                b.last = now; // remember when we refilled
                if (b.tokens >= SCALE) { b.tokens -= SCALE; return true; } // take one token
                return false; // empty
            }
        }
    }
    public static void main(String[] args) throws Exception { // deterministic tests
        AtomicLong clock = new AtomicLong(0); // fake time in nanoseconds
        RateLimiter rl = new TokenBucketLimiter(100, 10, clock::get); // 100 burst, 10 per second
        ExecutorService pool = Executors.newFixedThreadPool(8); AtomicInteger ok = new AtomicInteger(); // 8 threads
        CountDownLatch go = new CountDownLatch(1); // start everyone together
        for (int i = 0; i < 1000; i++) pool.submit(() -> { go.await(); if (rl.tryAcquire("tenant-1")) ok.incrementAndGet(); return null; }); // 1000 racing calls
        go.countDown(); pool.shutdown(); pool.awaitTermination(10, TimeUnit.SECONDS); // run and wait
        System.out.println("allowed under contention: " + ok.get()); // exactly 100, never 101
        System.out.println("other key unaffected: " + rl.tryAcquire("tenant-2")); // separate bucket
        clock.addAndGet(500_000_000L); // half a second later: 5 tokens refilled
        int more = 0; for (int i = 0; i < 10; i++) if (rl.tryAcquire("tenant-1")) more++; // try 10
        System.out.println("after 0.5 s: " + more + " allowed"); // 5
    }
}
```

Output:

```text
allowed under contention: 100
other key unaffected: true
after 0.5 s: 5 allowed
```

**Interviewer:** Buckets for keys that never come back stay in memory forever. Fix it.

**You:** Evict idle buckets: either a cache with expire-after-access, such as Caffeine, instead of the plain map, or a periodic sweep that removes buckets that are full and untouched for some minutes. A full idle bucket carries no information, so removing it is safe.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| API design | static methods, global state | an interface | small interface, injectable clock, no sleeping in tests |
| Thread safety | races | one global lock | per-key locking with computeIfAbsent, explains contention |
| Numerics | double drift | works | integer micro-tokens |
| Testing | none or sleeps | single-threaded test | concurrent test with a latch and exact expected counts |
| Memory | unbounded map ignored | mentions it | idle eviction with a reason it is safe |

## Round 3: System design (60 minutes)
> **In one line:** a notification pipeline with preferences, per-channel queues, retries, a dead-letter queue and de-duplication.
>
> **Picture:** a post office sorting room with separate belts for letters, parcels and telegrams.

**Interviewer:** Design the notification system for our SaaS: email, SMS and push; product teams trigger notifications; users have preferences; about 50 million notifications a day with spikes 10 times the average.

**You:** Requirements I will assume: at-least-once delivery with de-duplication, user preferences and quiet hours respected, per-channel providers with failover, and templates owned by product teams. Non-goals: marketing campaign tools.

**You:** Numbers first:

```python
per_day, spike = 50_000_000, 10
avg = per_day / 86_400
print(f"average {avg:.0f}/s, spike {avg * spike:.0f}/s")
sms_provider_limit = 500
print(f"SMS share 10% at spike needs {avg * spike * 0.10 / sms_provider_limit:.1f}x one provider's limit -> queue and smooth")
base, cap = 2, 600
print("retry delays (s):", [min(cap, base ** n) for n in range(1, 11)])
```

Output:

```text
average 579/s, spike 5787/s
SMS share 10% at spike needs 1.2x one provider's limit -> queue and smooth
retry delays (s): [2, 4, 8, 16, 32, 64, 128, 256, 512, 600]
```

**Interviewer:** Walk me through the flow.

**You:** A product service calls `POST /notifications` with a template id, a user id and data, plus an idempotency key. The notification API validates, stores a record, and publishes to a queue. A preference worker loads the user's preferences and quiet hours, decides channels, renders templates, and publishes one message per channel to channel queues: email, SMS, push. Channel workers call providers with per-provider rate limits; failures are retried with exponential backoff and jitter; after the last retry the message goes to a dead-letter queue with an alert. Delivery status (sent, delivered, bounced) comes back by provider webhooks and is stored for the "notification history" page.

**Interviewer:** Why separate queues per channel?

**You:** Isolation: if the SMS provider is slow, the SMS queue grows but email and push keep flowing. Each queue can scale its consumers independently and has its own rate limit.

**Interviewer:** How do you avoid sending the same SMS twice?

**You:** Queues give at-least-once delivery, so a worker can process a message twice after a crash. Each channel message has a deterministic id (notification id plus channel); before calling the provider, the worker does an atomic "set if absent" on that id in Redis or a unique insert in the database; if it already exists, it skips. Most providers also accept an idempotency key, which closes the last gap.

```text
Product service -> Notification API (idempotency key) -> DB + queue "requested"
"requested" -> Preference worker (preferences, quiet hours, templates) -> queues: email | sms | push
each channel queue -> Channel workers (dedupe by id, provider rate limit, retries with backoff and jitter) -> Providers
failures after N tries -> dead-letter queue -> alert + replay tool
Providers -> webhooks -> Status service -> history DB
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Scoping | no requirements | some | delivery guarantee, preferences, non-goals stated |
| Estimation | none | average only | average, spikes, provider limits, backoff schedule |
| Architecture | one service calls providers synchronously | a queue | pipeline with per-channel queues and isolation |
| Reliability | retries forever | retries | backoff with jitter, DLQ, replay, provider failover |
| Exactly-once effect | not considered | mentions duplicates | deterministic ids plus atomic de-duplication and provider keys |

## Round 4: Spring and backend deep dive (60 minutes)
> **In one line:** timeouts, careful retries, circuit breakers, bulkheads and @Async pitfalls.
>
> **Picture:** a fuse box: when one circuit shorts, its fuse trips so the rest of the house keeps its lights.

**Interviewer:** Your service calls a pricing service over HTTP. It sometimes hangs for 30 seconds and your threads pile up. What do you do?

**You:** Four layers. Timeouts: connect timeout around 1 second and read timeout around 2 seconds, always, because the default can be infinite. Retries: only for idempotent calls, few attempts, exponential backoff with jitter, and only on retryable errors such as 503 or timeouts. A circuit breaker: after a failure rate threshold it opens and fails fast for a cool-down, then lets a few trial calls through (half-open). A bulkhead: a separate, bounded thread pool or semaphore for this dependency, so it cannot use all threads. And a fallback, such as the last known price, if the business allows.

```java
// not run: needs Spring Boot and Resilience4j
@Bean // an HTTP client with explicit timeouts
RestClient pricingClient(RestClient.Builder b) { // Spring 6.1+ RestClient
    var f = new SimpleClientHttpRequestFactory(); // basic JDK-based factory
    f.setConnectTimeout(Duration.ofSeconds(1)); f.setReadTimeout(Duration.ofSeconds(2)); // never wait forever
    return b.baseUrl("http://pricing").requestFactory(f).build(); // placeholder host
}
@CircuitBreaker(name = "pricing", fallbackMethod = "lastKnownPrice") // opens after the configured failure rate
@Retry(name = "pricing") // retries with backoff, configured for timeouts and 503 only
@Bulkhead(name = "pricing") // at most N concurrent calls to this dependency
public Price price(String sku) { return client.get().uri("/prices/{sku}", sku).retrieve().body(Price.class); } // the remote call
Price lastKnownPrice(String sku, Throwable t) { return cache.get(sku); } // fallback when the breaker is open
```

**Interviewer:** Explain the circuit breaker states with code, no library.

**You:** Here is a minimal breaker with a fake clock: it opens after 3 consecutive failures, fails fast for 10 seconds, then allows one trial call.

```java
import java.util.function.Supplier; // the protected call

public class BreakerDemo { // circuit breaker state machine
    enum State { CLOSED, OPEN, HALF_OPEN } // the three states
    static long now = 0; // fake clock in seconds
    static class Breaker { // minimal breaker
        State state = State.CLOSED; int failures = 0; long openedAt; // current state
        String call(Supplier<String> remote) { // wrap a remote call
            if (state == State.OPEN) { if (now - openedAt < 10) return "fail fast (open)"; state = State.HALF_OPEN; } // cool-down, then one trial
            try { String r = remote.get(); state = State.CLOSED; failures = 0; return r; } // success closes the breaker
            catch (RuntimeException e) { // a failure
                failures++; // count it
                if (state == State.HALF_OPEN || failures >= 3) { state = State.OPEN; openedAt = now; } // trip
                return "error: " + e.getMessage(); // report it
            }
        }
    }
    public static void main(String[] args) { // a dependency that is down, then recovers
        Breaker b = new Breaker(); boolean[] down = {true}; // shared flag
        Supplier<String> pricing = () -> { if (down[0]) throw new RuntimeException("timeout"); return "price 499"; }; // the remote service
        for (int i = 1; i <= 4; i++) System.out.println("t=" + now + " call " + i + ": " + b.call(pricing) + " [" + b.state + "]"); // trips after 3
        now = 11; System.out.println("t=11 trial: " + b.call(pricing) + " [" + b.state + "]"); // half-open trial fails: open again
        now = 22; down[0] = false; System.out.println("t=22 trial: " + b.call(pricing) + " [" + b.state + "]"); // recovered: closed
    }
}
```

Output:

```text
t=0 call 1: error: timeout [CLOSED]
t=0 call 2: error: timeout [CLOSED]
t=0 call 3: error: timeout [OPEN]
t=0 call 4: fail fast (open) [OPEN]
t=11 trial: error: timeout [OPEN]
t=22 trial: price 499 [CLOSED]
```

**Interviewer:** You put `@Async` on a method to send emails. What can go wrong?

**You:** The default executor may be unbounded or too small depending on the Boot version and config; I define a `ThreadPoolTaskExecutor` with a bounded queue and a rejection policy. Exceptions in void async methods are lost unless I set an `AsyncUncaughtExceptionHandler`. Self-invocation skips the proxy, like `@Transactional`. And the security and MDC logging context is not copied to the new thread unless I add a task decorator. For durable work, a message queue is better than in-memory async, because a restart loses queued tasks.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Timeouts | never mentioned | read timeout | connect and read timeouts with values and reasons |
| Retries | retry everything | retries with backoff | idempotent-only, retryable errors only, jitter |
| Circuit breaker | buzzword | states named | state machine explained or coded, half-open trial |
| Bulkheads and fallbacks | none | one | both, with business-aware fallback |
| Async pitfalls | none | thread pool size | pool, lost exceptions, proxy, context propagation, durability |

## Round 5: SQL (45 minutes)
> **In one line:** query plans before and after a composite index, index column order, and month-over-month with LAG.
>
> **Picture:** a phone book sorted by surname then first name: finding all the Sharmas is one quick flip.

**Interviewer:** This query is slow on a big orders table: orders of one customer, newest first. Show me the plan, add an index and show the plan again.

**You:** In SQLite, `EXPLAIN QUERY PLAN` shows SCAN (read every row) or SEARCH (use an index). A composite index on (customer_id, order_date) serves both the filter and the ORDER BY, so the sort step disappears too.

```sql
-- db: shop
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE customer_id = 1 ORDER BY order_date DESC; -- before
CREATE INDEX idx_orders_cust_date ON orders(customer_id, order_date); -- filter column first, then the sort column
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE customer_id = 1 ORDER BY order_date DESC; -- after
```

Output:

```text
id  parent  notused  detail
--  ------  -------  ----------------------------
3   0       0        SCAN orders
12  0       0        USE TEMP B-TREE FOR ORDER BY

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------------------
3   0       0        SEARCH orders USING COVERING INDEX idx_orders_cust_date (customer_id=?)
```

**Interviewer:** Why is the column order in that index important?

**You:** A B-tree index is sorted by the first column, then the second inside it. With (customer_id, order_date), all rows of customer 1 sit together already sorted by date, so the database reads a contiguous range. With (order_date, customer_id) it would have to scan the whole index for customer 1. Rule of thumb: equality columns first, then range or sort columns.

**Interviewer:** Monthly revenue with the change from the previous month.

**You:** Group by month, then `LAG` to read the previous row's value.

```sql
-- db: shop
WITH monthly AS ( -- revenue per month from non-cancelled orders
  SELECT strftime('%Y-%m', o.order_date) AS month, SUM(oi.qty * oi.unit_price_cents) / 100.0 AS revenue -- month and total
  FROM orders o JOIN order_items oi ON oi.order_id = o.id -- orders with lines
  WHERE o.status <> 'cancelled' -- real sales only
  GROUP BY month) -- one row per month
SELECT month, revenue, -- this month
       revenue - LAG(revenue) OVER (ORDER BY month) AS change, -- difference from the previous month
       ROUND(100.0 * (revenue - LAG(revenue) OVER (ORDER BY month)) / LAG(revenue) OVER (ORDER BY month), 1) AS pct -- percentage change
FROM monthly ORDER BY month; -- in time order
```

Output:

```text
month    revenue  change    pct
-------  -------  --------  ------
2025-08  59386.0  NULL      NULL
2025-09  59000.0  -386.0    -0.6
2025-10  2694.0   -56306.0  -95.4
2025-11  68450.0  65756.0   2440.8
2025-12  3098.0   -65352.0  -95.5
```

**Interviewer:** An index on `status` would help `WHERE status = 'paid'`, right?

**You:** Probably not much: with three values, each value matches a third of the table and the optimiser may prefer a full scan. Low-cardinality columns help as the second column of a composite index, or as a partial index such as `WHERE status = 'pending'` when the value is rare.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Reading plans | never used EXPLAIN | knows SCAN versus SEARCH | reads the plan before and after, notices the removed sort |
| Index design | one index per column | composite index | column order reasoning: equality, then range or sort |
| Selectivity | indexes everything | mentions it | low-cardinality and partial-index reasoning |
| Analytics SQL | cannot do LAG | LAG with help | CTE plus LAG plus percentage, NULL for the first month |
| Communication | silent | okay | explains B-tree order in plain words |

## Round 6: Behavioral (45 minutes)
> **In one line:** driving a decision with data, mentoring, and deliberate speed-versus-quality trade-offs.
>
> **Picture:** a guide leading a group up a hill: showing the map, listening to the slowest walker, and walking the first stretch.

**Interviewer:** Tell me about a technical decision you drove that others initially resisted.

**You:** **Situation:** at [Company D], five services each had their own retry and timeout code, and incidents kept coming from missing timeouts. **Task:** I wanted a shared resilience library, but teams worried about losing control and about a big migration. **Action:** I wrote a two-page design doc with incident data (7 of the last 12 incidents involved missing timeouts), proposed sensible defaults that each team could override, and offered to migrate the first service myself. I ran a 30-minute review with the tech leads and changed the plan based on their feedback (per-dependency config instead of global). **Result:** four services adopted it within a quarter; timeout-related incidents went from about two a month to zero in the next quarter.

**Interviewer:** How have you helped someone grow?

**You:** **Situation:** a new graduate on my team was afraid to touch production code. **Task:** I was asked to mentor them. **Action:** we agreed on a weekly 30-minute session, I gave them small, real tickets with clear tests, reviewed their PRs within hours with explanations rather than just fixes, and paired on their first on-call shift. **Result:** in three months they shipped a feature end to end and now run our team's onboarding session.

**Interviewer:** When did you choose speed over quality, or the reverse?

**You:** For a customer demo I shipped a feature behind a feature flag with only happy-path tests, and wrote a ticket listing the gaps and a date to close them. We closed them the following sprint. For anything touching billing I do the reverse: no shortcuts, because the cost of a bug there is much higher than a week's delay.

**Interviewer:** Questions for me?

**You:** "How are technical decisions made across teams here: design docs, an architecture group, or something else?" and "What does growth from SDE-2 to senior look like on this team?"

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Influence | pushed it through or gave up | convinced people | data, a doc, listened and adapted, did the first migration |
| Mentoring | none | answered questions | structured plan and a measurable result for the mentee |
| Judgement | always fast or always perfect | a trade-off made | explicit, risk-based trade-offs with follow-through |
| Scope | own tickets only | team-level | cross-team impact |
| Questions | none | generic | about decision-making and growth |

## Scorecard and hiring decision
> **In one line:** add the six round averages; the bar depends on the level of this loop.
>
> **Picture:** a judge's score sheet with a pass line drawn on it.

| Round | Average signal score (1 to 5) | Your score |
|---|---|---|
| 1. DSA | | ____ |
| 2. LLD | | ____ |
| 3. System design | | ____ |
| 4. Spring and backend | | ____ |
| 5. SQL | | ____ |
| 6. Behavioral | | ____ |
| **Total (out of 30)** | | ____ |

**Bar for SDE-2:** 22 out of 30 or more with no round below 3 in system design or behavioral; SDE-2 loops need evidence of judgement and influence, not only correct code.

A single round averaging below 2 is usually a "no hire" whatever the total, because loops look for a red flag as much as for strengths. Write down the lowest signal of the day and practise it before the next mock.

