# Mock loop Day 6: SDE-2, big-tech style

**Level:** SDE-2 (4 to 7 years), the hardest loop in this set. **Company style:** a large technology company with a structured loop: two medium-to-hard problems per coding round, a machine-coding style LLD, a large-scale design round, and a "bar raiser" style behavioral round that probes depth with "and then what?". **Format:** six rounds of 60 minutes. Back to the [mock loops index](INDEX.md).

Cover the "You" lines, answer out loud, compare, and score with each rubric. Names are placeholders.

## Before the loop
> **In one line:** every answer will be followed by "what if it is 100 times bigger?" or "what did you personally do?".
>
> **Picture:** a final exam where the examiner keeps asking "why?" until you reach first principles.

| Round | Focus today | Warm-up |
|---|---|---|
| DSA | two heaps, sweep with a heap | [Heaps](../../java-dsa/day-24-heaps-priority-queue.md), [intervals](../../java-dsa/day-39-intervals-sweep-line.md) |
| LLD | a job scheduler with priorities and retries | [Distributed job scheduler](../../system-design/day-19-distributed-job-scheduler.md), [concurrency in LLD](../../low-level-design/day-05-concurrency-in-lld.md) |
| System design | news feed | [News feed](../../system-design/day-13-news-feed.md) |
| Spring and backend | outbox, idempotent consumers, ordering, shutdown | [Microservices and messaging](../../backend/day-20-microservices-messaging.md) |
| SQL | recursive CTEs and gaps-and-islands | [SQL problem bank](../../backend/sql-problem-bank/INDEX.md) |
| Behavioral | cross-team conflict, failure, motivation | [STAR bank](../../interview-kit/03-star-behavioral-bank.md) |

## Round 1: DSA (60 minutes)
> **In one line:** a running median with two heaps, then meeting rooms with a heap of end times.
>
> **Picture:** two piles of cards, small on the left and big on the right, kept the same height.

**Interviewer:** Design a structure that receives latency samples one at a time and returns the median at any moment.

**You:** Two heaps: a max-heap for the lower half and a min-heap for the upper half, with sizes equal or the lower half one bigger. Add: push to the lower heap, move its top to the upper heap, and if the upper is now bigger, move its top back. The median is the lower top, or the average of both tops. Add is O(log n), median is O(1).

**Interviewer:** What if we only need the p99 over the last minute, at millions of samples per second?

**You:** Then exact heaps are too expensive; I would use fixed histogram buckets (like HdrHistogram) or a sketch such as t-digest, per time window, which gives approximate percentiles in constant memory and can be merged across servers.

```java
import java.util.Collections; // reverse order for the max-heap
import java.util.PriorityQueue; // both heaps

public class RunningMedian { // round 1a: two heaps
    final PriorityQueue<Integer> low = new PriorityQueue<>(Collections.reverseOrder()); // max-heap: smaller half
    final PriorityQueue<Integer> high = new PriorityQueue<>(); // min-heap: larger half
    void add(int x) { // O(log n)
        low.add(x); high.add(low.poll()); // pass the largest of the low half up
        if (high.size() > low.size()) low.add(high.poll()); // keep low the same size or one bigger
    }
    double median() { // O(1)
        return low.size() > high.size() ? low.peek() : (low.peek() + (long) high.peek()) / 2.0; // long avoids overflow
    }
    public static void main(String[] args) { // a stream of samples
        RunningMedian m = new RunningMedian(); // empty
        StringBuilder sb = new StringBuilder(); // collect the medians
        for (int x : new int[]{5, 15, 1, 3, 8, 7, 9, 10}) { m.add(x); sb.append(m.median()).append(' '); } // add, then read
        System.out.println(sb.toString().trim()); // 5.0 10.0 5.0 4.0 5.0 6.0 7.0 7.5
        RunningMedian big = new RunningMedian(); big.add(Integer.MAX_VALUE); big.add(Integer.MAX_VALUE); // overflow test
        System.out.println(big.median()); // 2.147483647E9, not a negative number
    }
}
```

Output:

```text
5.0 10.0 5.0 4.0 5.0 6.0 7.0 7.5
2.147483647E9
```

**Interviewer:** Second problem: given meeting intervals, how many rooms are needed?

**You:** Sort meetings by start; keep a min-heap of end times of meetings in progress. For each meeting, if the earliest end is at or before its start, that room frees up (pop). Push its end. The maximum heap size is the answer. O(n log n). A meeting ending at 10 and one starting at 10 can share a room, which I will confirm.

```java
import java.util.Arrays; // sorting
import java.util.PriorityQueue; // end times

public class MeetingRooms { // round 1b: minimum rooms
    static int rooms(int[][] m) { // O(n log n)
        int[][] a = m.clone(); Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); // by start, without touching the input
        PriorityQueue<Integer> ends = new PriorityQueue<>(); int best = 0; // rooms in use, by end time
        for (int[] cur : a) { // each meeting in start order
            while (!ends.isEmpty() && ends.peek() <= cur[0]) ends.poll(); // free rooms whose meeting ended
            ends.add(cur[1]); best = Math.max(best, ends.size()); // take a room
        }
        return best; // peak rooms in use
    }
    public static void main(String[] args) { // tests
        System.out.println(rooms(new int[][]{{0, 30}, {5, 10}, {15, 20}})); // 2
        System.out.println(rooms(new int[][]{{9, 10}, {10, 11}, {11, 12}})); // back to back: 1
        System.out.println(rooms(new int[][]{{1, 5}, {2, 6}, {3, 7}, {4, 8}})); // all overlap: 4
    }
}
```

Output:

```text
2
1
4
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Data structure insight | sorts on every query | two heaps with help | two heaps with the balance invariant stated |
| Scale follow-up | no idea | sampling | histograms or sketches, mergeable across servers |
| Second problem | O(n²) | works with hints | sort plus min-heap, boundary question asked |
| Robustness | overflow and input mutation ignored | one handled | both handled and tested |
| Communication | quiet | fine | drives the discussion, states invariants |

## Round 2: LLD (machine coding) (75 minutes)
> **In one line:** a job scheduler with due-time ordering, priorities, backoff retries, dead letters and a virtual clock.
>
> **Picture:** an airport departure board: flights leave in time order, delayed ones are re-slotted, cancelled ones listed separately.

**Interviewer:** Machine-coding round: build an in-process job scheduler. Jobs have a priority, can be scheduled for a later time, and failed jobs are retried with exponential backoff up to a limit. It must be testable without real waiting.

**You:** Core pieces: a `Job` (id, priority, run-at time, attempts, the task), a `PriorityQueue` ordered by run-at time and then priority, a `Clock` interface so tests control time, and a `tick()` method that runs every due job. A failed job is re-queued at now + base x 2^attempts; after the maximum attempts it goes to a dead-letter list. I will make submission thread-safe with a lock; execution in this version is on the caller's thread, and I will explain how to move it to a worker pool.

```java
import java.util.*; // queues and lists
import java.util.concurrent.locks.ReentrantLock; // thread-safe submissions

public class JobScheduler { // round 2: a testable job scheduler
    interface Task { void run() throws Exception; } // the work
    static final class Job { // one scheduled job
        final String id; final int priority; long runAt; int attempts = 0; final Task task; // fields
        Job(String id, int priority, long runAt, Task task) { this.id = id; this.priority = priority; this.runAt = runAt; this.task = task; } // constructor
    }
    long now = 0; final int maxAttempts = 3; final long baseBackoff = 10; // virtual clock and retry policy
    final PriorityQueue<Job> queue = new PriorityQueue<>(Comparator.<Job>comparingLong(j -> j.runAt).thenComparing(j -> -j.priority)); // due first, then higher priority
    final List<String> deadLetters = new ArrayList<>(), log = new ArrayList<>(); // failures and an audit log
    final ReentrantLock lock = new ReentrantLock(); // guards the queue
    void submit(Job j) { lock.lock(); try { queue.add(j); } finally { lock.unlock(); } } // safe from any thread
    void tick(long t) { // advance time and run every due job
        now = t; // move the clock
        while (true) { // drain due jobs
            Job j; lock.lock(); try { if (queue.isEmpty() || queue.peek().runAt > now) return; j = queue.poll(); } finally { lock.unlock(); } // take one due job
            try { j.task.run(); log.add("t=" + now + " ok " + j.id); } // success
            catch (Exception e) { // failure
                j.attempts++; // count it
                if (j.attempts >= maxAttempts) { deadLetters.add(j.id); log.add("t=" + now + " dead " + j.id); } // give up
                else { j.runAt = now + baseBackoff * (1L << j.attempts); log.add("t=" + now + " retry " + j.id + " at t=" + j.runAt); submit(j); } // backoff 20, 40, ...
            }
        }
    }
    public static void main(String[] args) { // a deterministic run
        JobScheduler s = new JobScheduler(); int[] flaky = {0}; // a job that fails twice
        s.submit(new Job("report", 1, 0, () -> {})); // low priority, due now
        s.submit(new Job("invoice", 9, 0, () -> {})); // high priority, due now: runs first
        s.submit(new Job("email", 5, 0, () -> { if (flaky[0]++ < 2) throw new Exception("smtp down"); })); // fails, fails, succeeds
        s.submit(new Job("sync", 5, 0, () -> { throw new Exception("always fails"); })); // goes to dead letters
        s.submit(new Job("cleanup", 5, 50, () -> {})); // scheduled for later
        for (long t : new long[]{0, 20, 50, 100}) s.tick(t); // move time by hand, no sleeping
        s.log.forEach(System.out::println); // what happened, in order
        System.out.println("dead letters: " + s.deadLetters); // [sync]
    }
}
```

Output:

```text
t=0 ok invoice
t=0 retry sync at t=20
t=0 retry email at t=20
t=0 ok report
t=20 retry email at t=60
t=20 retry sync at t=60
t=50 ok cleanup
t=100 dead sync
t=100 ok email
dead letters: [sync]
```

**Interviewer:** Now make it multi-threaded and survive restarts.

**You:** Threads: a single dispatcher thread waits on a `Condition` until the earliest run-at time (or a new submission signals it), then hands due jobs to a bounded worker pool, which is how `ScheduledThreadPoolExecutor` works inside. Restarts: jobs must be stored in a database with status and run-at; workers claim jobs with `UPDATE ... SET owner = me WHERE id = ? AND owner IS NULL` or `SELECT ... FOR UPDATE SKIP LOCKED`, and a lease timeout returns jobs from crashed workers to the queue. Tasks must then be idempotent, because a job can run twice when a lease expires.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Model | a list scanned every time | priority queue | queue ordered by due time and priority, clear job lifecycle |
| Retries | immediate retry loop | retry count | exponential backoff and a dead-letter list |
| Testability | Thread.sleep in tests | some injection | virtual clock and a deterministic log |
| Concurrency | none | synchronized submit | dispatcher plus pool design, condition-based waiting |
| Durability | not considered | database mentioned | claims with leases, SKIP LOCKED, idempotent tasks |

## Round 3: System design (60 minutes)
> **In one line:** a hybrid push-pull news feed with a celebrity threshold, read-time ranking and cursor pagination.
>
> **Picture:** a newspaper delivered to most houses each morning, while the famous columnist's page is picked up at the shop.

**Interviewer:** Design the home feed for a social app: 300 million daily users, users follow others, the feed shows recent posts from people you follow, ranked.

**You:** Requirements: posting, following, and reading the feed with low latency (p99 under 200 ms); the feed may be a few seconds stale; some accounts have tens of millions of followers. Reads hugely outnumber writes.

**You:** The key choice is fan-out on write (push each new post into every follower's precomputed feed) versus fan-out on read (gather posts from everyone I follow when I open the app). Numbers:

```python
dau, posts_per_user, avg_followers = 300_000_000, 0.5, 200
posts = dau * posts_per_user
print(f"posts/day {posts:,.0f}; fan-out writes/day {posts * avg_followers:,.0f}; per second {posts * avg_followers / 86_400:,.0f}")
celebrity_followers = 50_000_000
print(f"one celebrity post pushed to every follower: {celebrity_followers:,} writes")
feed_reads_per_user = 10
print(f"feed reads per second: {dau * feed_reads_per_user / 86_400:,.0f}")
feed_ids, id_bytes = 500, 16
print(f"precomputed feed cache: {dau * feed_ids * id_bytes / 1e12:.1f} TB of post ids")
```

Output:

```text
posts/day 150,000,000; fan-out writes/day 30,000,000,000; per second 347,222
one celebrity post pushed to every follower: 50,000,000 writes
feed reads per second: 34,722
precomputed feed cache: 2.4 TB of post ids
```

**Interviewer:** So which one?

**You:** A hybrid. For normal users, fan-out on write: when they post, a fan-out service appends the post id to each follower's feed list in a cache like Redis, trimmed to the latest few hundred. For celebrities above a follower threshold, no fan-out: at read time, the feed service merges the user's precomputed list with recent posts from the celebrities they follow. Reads then cost one cache read plus a handful of celebrity lookups.

**Interviewer:** How does ranking fit in?

**You:** The precomputed list gives candidates; a ranking service scores a few hundred candidates with features (recency, affinity with the author, engagement so far) and returns the top page. Scores are computed at read time, so the model can change without rebuilding feeds. If ranking is slow or down, we fall back to reverse-chronological order.

**Interviewer:** Pagination and deletes?

**You:** Cursor-based pagination using the last item's score and id, because offsets shift as new posts arrive. Deletes: we do not chase every follower's list; we filter deleted or hidden posts at read time when hydrating post ids into full posts, and clean lists lazily.

```text
Post API -> Posts DB (sharded by post id) -> event "post created" -> Fan-out workers
Fan-out workers -> for each follower (skip celebrities): Redis LPUSH feed:{user} post_id, LTRIM to 800
Feed API: read feed:{user} + recent posts of followed celebrities -> merge -> Ranking service (top N)
       -> hydrate posts (cache, then DB) -> filter deleted/blocked -> page with cursor
Social graph service (follows) feeds both the fan-out workers and the celebrity lookup
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Requirements and numbers | jumps to boxes | some numbers | read/write ratio, fan-out volume, cache size |
| Core trade-off | one approach only | push versus pull named | hybrid with a celebrity threshold, justified by numbers |
| Ranking | not discussed | sort by likes | candidates then ranking at read time, with a fallback |
| Details | offset pagination | cursor | cursor, lazy delete filtering, trimming |
| Depth under probing | falls apart | recovers | answers "100 times bigger" calmly with sharding and caching |

## Round 4: Spring and backend deep dive (60 minutes)
> **In one line:** the dual-write problem, the transactional outbox, idempotent consumers, ordering and graceful shutdown.
>
> **Picture:** writing a letter and its envelope address in the same notebook entry, so a courier can never take one without the other.

**Interviewer:** The order service saves an order and publishes an "order placed" event to Kafka. Sometimes the event is lost, sometimes it is sent for an order that was rolled back. Why, and how do you fix it?

**You:** It is the dual-write problem: the database commit and the Kafka send are two separate systems with no shared transaction, so either can succeed alone. The fix is the transactional outbox: in the same database transaction as the order, insert a row into an `outbox` table. A relay (a poller, or change data capture such as Debezium) reads new outbox rows and publishes them, marking them sent. Publishing can then happen more than once, so consumers must be idempotent.

**Interviewer:** Show me the idea, and the idempotent consumer.

```java
import java.util.*; // lists, sets, maps

public class OutboxDemo { // transactional outbox plus an idempotent consumer, simulated in memory
    record Event(String id, String type, String orderId) {} // the message
    static final List<String> ordersTable = new ArrayList<>(); // "orders" table
    static final List<Event> outboxTable = new ArrayList<>(); // "outbox" table, written in the same transaction
    static final List<Event> broker = new ArrayList<>(); // the message broker
    static void placeOrder(String orderId, boolean failBeforeCommit) { // one database transaction
        List<String> o = new ArrayList<>(ordersTable); List<Event> ob = new ArrayList<>(outboxTable); // work on copies (uncommitted)
        o.add(orderId); ob.add(new Event("evt-" + orderId, "OrderPlaced", orderId)); // both writes together
        if (failBeforeCommit) return; // rollback: neither write survives
        ordersTable.clear(); ordersTable.addAll(o); outboxTable.clear(); outboxTable.addAll(ob); // commit both atomically
    }
    static void relay(boolean crashAfterPublish) { // publishes outbox rows; may publish twice after a crash
        for (Event e : outboxTable) broker.add(e); // publish every unsent row
        if (!crashAfterPublish) outboxTable.clear(); // mark sent (skipped when the relay crashes)
    }
    static final Set<String> processed = new HashSet<>(); static final Map<String, Integer> shipments = new TreeMap<>(); // consumer state
    static void consume(Event e) { // idempotent: a processed-ids table checked in the same transaction as the effect
        if (!processed.add(e.id())) { System.out.println("skip duplicate " + e.id()); return; } // already done
        shipments.merge(e.orderId(), 1, Integer::sum); // the side effect, exactly once
    }
    public static void main(String[] args) { // a run with a rollback and a relay crash
        placeOrder("o1", false); placeOrder("o2", true); placeOrder("o3", false); // o2 rolls back
        relay(true); relay(false); // first relay crashes after publishing, the second publishes again
        System.out.println("orders " + ordersTable + ", broker got " + broker.size() + " messages"); // duplicates in the broker
        broker.forEach(OutboxDemo::consume); // consumer sees each message, some twice
        System.out.println("shipments " + shipments); // one shipment per real order, none for o2
    }
}
```

Output:

```text
orders [o1, o3], broker got 4 messages
skip duplicate evt-o1
skip duplicate evt-o3
shipments {o1=1, o3=1}
```

**Interviewer:** Order events for the same order must be processed in order. How?

**You:** Use the order id as the Kafka message key, so all events of one order go to the same partition, and Kafka keeps order within a partition. Consumers process a partition sequentially. Retrying a failed message in place keeps order but blocks the partition; sending it to a retry topic unblocks it but breaks order for that key, so for strict ordering I would pause that key or block briefly.

**Interviewer:** Last: what happens to in-flight requests when Kubernetes stops your pod?

**You:** Kubernetes sends SIGTERM and removes the pod from the service endpoints at about the same time, so a few requests may still arrive. I set `server.shutdown=graceful` with a timeout so Spring stops accepting new work and finishes in-flight requests, add a short preStop sleep so endpoint removal propagates first, and make Kafka consumers commit offsets and leave the group cleanly. The termination grace period must be longer than all of this.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Dual writes | unaware | knows the risk | explains outbox or CDC precisely |
| Idempotency | assumes exactly once | de-duplicates in memory | processed-ids table in the same transaction as the effect |
| Ordering | assumes global order | partition key | partition key plus the retry-versus-order trade-off |
| Operations | kill -9 is fine | graceful shutdown | graceful shutdown, preStop, offsets, grace period |
| Depth | surface | one level | can go two levels down on each answer |

## Round 5: SQL (45 minutes)
> **In one line:** a recursive CTE for a management chain and the gaps-and-islands trick for consecutive months.
>
> **Picture:** tracing a family tree from the grandparent down, and spotting unbroken streaks on a calendar.

**Interviewer:** Show every employee with their full management chain up to the top, and their depth.

**You:** A recursive CTE: the anchor is the top boss (manager_id IS NULL); the recursive part joins employees whose manager is in the previous level and extends the path.

```sql
-- db: shop
WITH RECURSIVE chain(id, name, depth, path) AS ( -- one row per employee
  SELECT id, name, 0, name FROM employees WHERE manager_id IS NULL -- anchor: the top boss
  UNION ALL -- then repeatedly add the next level
  SELECT e.id, e.name, c.depth + 1, c.path || ' > ' || e.name -- extend the path
  FROM employees e JOIN chain c ON e.manager_id = c.id) -- children of the previous level
SELECT depth, name, path FROM chain ORDER BY path; -- tree order
```

Output:

```text
depth  name     path
-----  -------  -----------------------
0      Lakshmi  Lakshmi
1      Ben      Lakshmi > Ben
1      Imran    Lakshmi > Imran
2      Gopal    Lakshmi > Imran > Gopal
2      Nisha    Lakshmi > Imran > Nisha
1      Sara     Lakshmi > Sara
1      Vikram   Lakshmi > Vikram
2      Tara     Lakshmi > Vikram > Tara
```

**Interviewer:** What stops a recursive CTE from running forever if the data has a cycle?

**You:** Nothing by default. I would add a depth limit in the recursive WHERE (for example `c.depth < 20`), or carry the visited path and skip ids already in it. PostgreSQL also has a `CYCLE` clause.

**Interviewer:** Gaps and islands: for each customer, find runs of consecutive months in which they ordered.

**You:** Turn each order month into a month number, keep distinct months per customer, then subtract `ROW_NUMBER()`. Within a run of consecutive months, month number minus row number is constant, so it identifies the island.

**You:** In the sample data nobody orders in two consecutive months, so every island would have length 1 and the test would prove little. I add two orders for Asha in September and October first (the practice database is a fresh copy each run), so she should get one run of three months and one run of one.

```sql
-- db: shop
INSERT INTO orders (id, customer_id, order_date, status) VALUES (13, 1, '2025-09-12', 'paid'), (14, 1, '2025-10-20', 'shipped'); -- test data: Asha orders in Sep and Oct
WITH m AS ( -- distinct order months per customer as integers
  SELECT DISTINCT customer_id, CAST(strftime('%Y', order_date) AS INTEGER) * 12 + CAST(strftime('%m', order_date) AS INTEGER) AS mon -- month number
  FROM orders WHERE customer_id IS NOT NULL AND status <> 'cancelled'), -- real customer orders
g AS ( -- island key: month minus its position
  SELECT customer_id, mon, mon - ROW_NUMBER() OVER (PARTITION BY customer_id ORDER BY mon) AS grp FROM m) -- constant inside a run
SELECT c.name, COUNT(*) AS months_in_run, -- run length
       printf('%d-%02d', (MIN(mon) - 1) / 12, (MIN(mon) - 1) % 12 + 1) AS run_start -- first month of the run
FROM g JOIN customers c ON c.id = g.customer_id -- names
GROUP BY g.customer_id, grp -- one row per island
ORDER BY months_in_run DESC, c.name; -- longest runs first
```

Output:

```text
name     months_in_run  run_start
-------  -------------  ---------
Asha     3              2025-08
Asha     1              2025-12
Divya    1              2025-10
John     1              2025-09
Karthik  1              2025-09
Meena    1              2025-11
Priya    1              2025-11
Ravi     1              2025-08
Ravi     1              2025-10
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Recursive CTE | cannot write one | with help | anchor and recursive part explained, path built |
| Safety | not considered | depth limit | depth limit or visited path, knows CYCLE |
| Gaps and islands | loops in application code | self-join attempt | value minus ROW_NUMBER trick explained |
| Date handling | string comparison bugs | works | converts months to integers deliberately |
| Verification | none | reads output | checks one customer by hand against the raw rows |

## Round 6: Behavioral (bar raiser style) (60 minutes)
> **In one line:** cross-team conflict with a plan B, a real failure with lasting lessons, and positive motivation.
>
> **Picture:** an interview with a journalist who keeps asking "and then what happened?".

**Interviewer:** Tell me about a conflict with another team.

**You:** **Situation:** at [Company E] our team needed the identity team to add a field to their user API for a launch, and they had deprioritised it twice. **Task:** I was the engineer responsible for the integration. **Action:** instead of escalating straight away, I met their tech lead to understand their constraints: they were mid-migration and every API change needed two reviews. I offered to write the change and the tests myself in their repository following their guidelines, and proposed a read-only field to keep risk low. **Result:** they reviewed it in two days; we launched on time, and their lead later asked me to review a related change. I learned that "their priority" problems are often capacity problems you can help with.

**Interviewer:** And then what? What would you do if they had still said no?

**You:** I would write down the impact in numbers (the launch date, affected customers), agree with my manager on whether it was worth escalating, and present both teams' constraints together to the managers so they could make the trade-off, rather than framing it as a fight. Meanwhile I would look for a workaround with an expiry date.

**Interviewer:** Tell me about your biggest professional failure.

**You:** **Situation:** I led a migration of our job system to a new queue and estimated four weeks. **Task:** deliver without downtime. **Action:** I underestimated how many jobs relied on the old system's ordering; we found out in production when invoice emails went out before invoices existed. I rolled back within an hour, apologised to support, and then changed my approach: an inventory of every job with its implicit assumptions, a shadow mode that ran both systems and compared results for two weeks, and a per-job cutover. **Result:** the migration took eleven weeks instead of four, but the cutover had zero incidents. I now always look for hidden ordering and timing assumptions and plan a shadow phase for any migration.

**Interviewer:** Why are you leaving your current role, and why us?

**You:** I have grown a lot at [Company E] and I am proud of [one concrete thing]. I want to work on problems at a larger scale and with stronger engineering practices around design reviews, which is what I saw in your [public engineering blog or talk placeholder]. I am not running away from something; I am looking for the next step. (Never criticise the current employer.)

**Interviewer:** Questions for me?

**You:** "What separates engineers who get promoted from SDE-2 to senior here?", "What is a recent design decision the team disagreed about, and how was it settled?"

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Cross-team collaboration | escalates first or blames | resolved it | understood constraints, offered help, kept the relationship |
| Depth under "and then what?" | no plan B | escalate | quantified impact, joint escalation, time-boxed workaround |
| Failure story | a fake failure | real failure, little learning | real failure, owned, specific changes in practice |
| Motivation | negative about the employer | generic | positive, specific to this company |
| Seniority signals | individual tasks only | team scope | cross-team scope and lasting process changes |

A "bar raiser" style interviewer asks follow-ups until the story runs out; prepare two levels of detail for every story.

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

**Bar for SDE-2 at a large technology company:** 23 out of 30 or more, at least 4 in system design or LLD, and no round below 3; one clear "no hire" signal in behavioral usually ends the loop.

A single round averaging below 2 is usually a "no hire" whatever the total, because loops look for a red flag as much as for strengths. Write down the lowest signal of the day and practise it before the next mock.

