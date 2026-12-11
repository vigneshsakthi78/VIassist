# Cloud and DevOps Day 10: Serverless and Managed Services

**Goal:** know when to hand servers to AWS entirely: how Lambda runs your code (execution environments, cold and warm starts, concurrency, limits, Java start-up), how SQS queues and SNS topics decouple services (visibility timeouts, at-least-once delivery, dead-letter queues, fan-out with filters), how API Gateway fronts it all (throttling, timeouts, auth), and how to choose between serverless and containers for a Spring Boot team. Nothing here talks to AWS, so `aws` and `sam` commands are marked `# not run`; the behaviours are rebuilt as JDK 21 programs, and one sandbox session uses real `jq` and `awk` (already on this box) inside the learning folder. Prices are round, made-up examples to practise the method.

**Facts used today:** read on 2026-12-05 from official AWS documentation, no copies kept. Lambda: memory 128 MB to 10,240 MB; function timeout defaults to 3 seconds and can be set up to 1,800 seconds (30 minutes); `/tmp` storage 512 MB to 10,240 MB; 1,000 concurrent executions per Region by default (can be raised); each function can scale by 1,000 execution environments every 10 seconds; invocation payloads 6 MB each way for synchronous calls and 1 MB for asynchronous; SnapStart can cut Java start-up to sub-second. SQS: messages are kept 4 days by default (up to 14 days); maximum message size 1 MiB; visibility timeout defaults to 30 seconds (maximum 12 hours); long polling waits up to 20 seconds; standard queues deliver at least once with best-effort ordering; FIFO queues keep order with exactly-once processing and limited throughput; a dead-letter queue receives a message after `maxReceiveCount` receives. API Gateway (REST): integration timeout 50 ms to 29 seconds by default (Regional and private APIs can raise it in exchange for lower throttle quota); payload 10 MB; default account throttle 10,000 requests per second; throttling uses the token bucket algorithm.

## 1. Serverless in one page
> **In one line:** serverless means you give AWS code or configuration and it runs, scales (to zero, too) and patches the servers, billing only for use; you trade control and some latency for far less operations work.
>
> **Picture:** a taxi instead of owning a car: no parking, insurance or servicing, you pay per trip, but you can't customise the seats and sometimes you wait for one to arrive.

| Service | What it does | Typical use with a Spring Boot system |
|---|---|---|
| Lambda | Runs a function per event | image thumbnails, webhooks, scheduled jobs, queue consumers |
| API Gateway | Managed HTTP front door | public API for Lambdas, auth, throttling |
| SQS | Managed message queue | buffer orders for slow processing, retry safely |
| SNS | Pub/sub topics | one event to many subscribers (email, analytics, fraud) |
| EventBridge | Event bus with rules and a scheduler | route domain events, cron-like schedules |
| Step Functions | Managed workflows (state machines) | multi-step order fulfilment with retries |
| DynamoDB | Serverless key-value database | sessions, idempotency keys, high-scale lookups |
| Fargate | Containers without managing servers | your Spring Boot image without EC2 nodes |

"Serverless" is a spectrum: Fargate still runs your container all the time, Lambda only when events arrive. The common thread: no servers to patch or capacity to plan.

## 2. How Lambda runs code
> **In one line:** each request is handled by an execution environment; a new environment pays a cold start (download code, start the runtime, run your init code) and then stays warm for later requests, but one environment handles one request at a time, so a burst creates many environments and many cold starts.
>
> **Picture:** a food court with stalls that open on demand: the first customer waits while a stall is set up; later customers are served at once, but if ten arrive together, ten stalls open.

| Phase | What happens | You control |
|---|---|---|
| Init | Runtime starts, static fields and constructors run (create SDK clients here) | code outside the handler, SnapStart, memory size |
| Invoke | The handler runs for one event | handler code, timeout |
| Idle | The environment waits for the next event, then may be reclaimed | nothing; keep functions warm with traffic or provisioned concurrency |
| Shutdown | Environment removed | nothing to rely on |

A model of environment reuse (Java cold start 900 ms, handler 100 ms; idle environments assumed reclaimed after 10 minutes, which AWS doesn't promise):

```java
import java.util.*;                                                             // lists

public class ColdWarm {                                                         // environment reuse and cold starts
    public static void main(String[] args) {                                    // request arrival times in ms
        int coldInit = 900, work = 100, idleLimit = 600_000;                    // model assumptions
        int[] arrivals = {0, 50, 120, 130, 400, 2000, 700_000};                 // a burst, a later request, one much later
        List<int[]> envs = new ArrayList<>();                                   // each env: {busyUntil}
        int colds = 0;                                                          // count of cold starts
        for (int t : arrivals) {                                                // each request in time order
            int pick = -1;                                                      // a warm, free environment?
            for (int i = 0; i < envs.size(); i++) {                             // look through environments
                int free = envs.get(i)[0];                                      // when it became free
                if (free <= t && t - free <= idleLimit) { pick = i; break; }    // free and not reclaimed
            }                                                                   // end search
            boolean cold = pick < 0;                                            // none: start a new one
            if (cold) { envs.add(new int[]{0}); pick = envs.size() - 1; colds++; } // new environment
            int latency = (cold ? coldInit : 0) + work;                         // what the caller waits
            envs.get(pick)[0] = t + latency;                                    // busy until done
            System.out.printf("t=%6d ms  env %d  %-4s  %4d ms%n", t, pick + 1, cold ? "cold" : "warm", latency); // one line
        }                                                                       // end requests
        System.out.println("cold starts: " + colds + " of " + arrivals.length); // summary
    }                                                                           // end main
}                                                                               // end class
```

```text
t=     0 ms  env 1  cold  1000 ms
t=    50 ms  env 2  cold  1000 ms
t=   120 ms  env 3  cold  1000 ms
t=   130 ms  env 4  cold  1000 ms
t=   400 ms  env 5  cold  1000 ms
t=  2000 ms  env 1  warm   100 ms
t=700000 ms  env 6  cold  1000 ms
cold starts: 6 of 7
```

The burst of five requests opened five environments, each paying the cold start; the request at 2 s reused one; the one 11 minutes later found nothing warm. For Java this matters most: cut it with SnapStart (Lambda snapshots the initialised environment), lighter frameworks or Spring Cloud Function with few beans, more memory (which also gives more CPU), and provisioned concurrency for latency-critical paths.

## 3. Concurrency, limits and cost
> **In one line:** concurrency is requests per second × seconds per request; the Region's default limit (1,000) is shared by all functions, so one busy function can throttle others, and cost is requests plus memory × duration, which beats always-on servers at low or spiky traffic and loses at steady high traffic.
>
> **Picture:** a car wash: cars per minute × minutes per wash = bays in use; the site has a fixed number of bays shared by every service lane.

| Setting or limit | Value | Why it matters |
|---|---|---|
| Memory | 128 MB to 10,240 MB | CPU scales with memory; Java often runs best at 1 to 2 GB |
| Timeout | default 3 s, up to 1,800 s | set it just above the real worst case |
| `/tmp` | 512 MB to 10,240 MB | scratch space, not shared, not durable |
| Concurrency | 1,000 per Region by default | reserved concurrency guards critical functions |
| Scaling rate | 1,000 environments per 10 s per function | sudden huge bursts still ramp |
| Payload | 6 MB sync each way, 1 MB async | large files go through S3, not the event |

```java
public class Concurrency {                                                      // Little's law for Lambda
    public static void main(String[] args) {                                    // three traffic levels
        int limit = 1000;                                                       // Region default
        int[][] loads = {{100, 200}, {2000, 200}, {6000, 250}};                 // {requests per second, ms per request}
        for (int[] l : loads) {                                                 // each level
            int conc = l[0] * l[1] / 1000;                                      // concurrent executions needed
            String verdict = conc <= limit ? "fits" : "throttled: about " + (conc - limit) * 1000 / l[1] + " requests per second rejected"; // over the limit?
            System.out.printf("%5d rps x %d ms = %4d concurrent -> %s%n", l[0], l[1], conc, verdict); // result
        }                                                                       // end levels
    }                                                                           // end main
}                                                                               // end class
```

```text
  100 rps x 200 ms =   20 concurrent -> fits
 2000 rps x 200 ms =  400 concurrent -> fits
 6000 rps x 250 ms = 1500 concurrent -> throttled: about 2000 requests per second rejected
```

Cost has two parts: a price per request and a price per GB-second (memory × duration). With example prices of 0.20 per million requests and 0.0000166667 per GB-second, compared with a pair of small always-on containers at 35 a month:

```java
public class LambdaCost {                                                       // pay-per-use vs always-on
    public static void main(String[] args) {                                    // 1 GB function, 120 ms per request
        double perRequest = 0.20 / 1_000_000 + 1.0 * 0.120 * 0.0000166667;      // request fee + GB-seconds
        double containers = 35.0;                                               // example monthly cost, always on
        for (long n : new long[]{1_000_000, 10_000_000, 100_000_000}) {         // requests per month
            System.out.printf("%,12d requests: Lambda %7.2f vs containers %.2f%n", n, n * perRequest, containers); // compare
        }                                                                       // end loop
        System.out.printf("break-even near %.1f million requests per month%n", containers / perRequest / 1_000_000); // the crossover
    }                                                                           // end main
}                                                                               // end class
```

```text
   1,000,000 requests: Lambda    2.20 vs containers 35.00
  10,000,000 requests: Lambda   22.00 vs containers 35.00
 100,000,000 requests: Lambda  220.00 vs containers 35.00
break-even near 15.9 million requests per month
```

The crossover moves with duration and memory: halve the duration and Lambda stays cheaper for twice the traffic. Remember the hidden costs on both sides: API Gateway per request, NAT and logs, and on the container side, idle capacity and the people who run it.

This sandbox session reads an SQS-style Lambda event with real `jq` and bills three invocations with `awk` (rounding each duration up to a whole millisecond in this model):

```bash
# sandbox: read a Lambda SQS event and bill invocations
printf '{"Records":[{"messageId":"m1","body":"{\\"orderId\\":101,\\"amount\\":250}"},{"messageId":"m2","body":"{\\"orderId\\":102,\\"amount\\":1500}"}]}\n' > event.json  # a batch of two messages
jq -r '.Records[] | .messageId + " " + .body' event.json    # each record's id and raw body (a string)
jq -r '.Records[].body | fromjson | "order \(.orderId) amount \(.amount)"' event.json  # the body is JSON inside a string
printf 'r1 1024 118.2\nr2 1024 95.0\nr3 1024 1310.7\n' > inv.log  # request id, memory MB, duration ms
awk '{ms=int($3); if (ms<$3) ms++; gbs+=$2/1024*ms/1000; print $1, ms, "ms billed"} END {printf "total %.4f GB-seconds\n", gbs}' inv.log  # GB-seconds per invocation
```

```text
m1 {"orderId":101,"amount":250}
m2 {"orderId":102,"amount":1500}
order 101 amount 250
order 102 amount 1500
r1 119 ms billed
r2 95 ms billed
r3 1311 ms billed
total 1.5250 GB-seconds
```

Two lessons: an SQS batch arrives as one event with many records, and each record's `body` is a string you parse yourself; and the 1.3 s cold invocation costs more than ten warm ones.

## 4. SQS: queues that absorb load and retry safely
> **In one line:** a producer sends messages to a queue; a consumer receives one, which hides it for the visibility timeout, and deletes it when done; if the consumer crashes or is too slow the message reappears, so delivery is at least once and consumers must be idempotent, with a dead-letter queue catching messages that keep failing.
>
> **Picture:** a restaurant ticket rail: a cook takes a ticket, and if the dish isn't served within the time limit the ticket goes back on the rail for another cook; a ticket that fails three times goes to the manager's tray.

| Setting | Default and limit | Advice |
|---|---|---|
| Visibility timeout | 30 s, up to 12 hours | longer than the worst processing time (Lambda: at least the function timeout, AWS suggests a multiple) |
| Retention | 4 days, up to 14 days | long enough to survive a weekend outage |
| Message size | up to 1 MiB | bigger payloads in S3, send the key |
| Long polling | wait up to 20 s | fewer empty receives, lower cost |
| Dead-letter queue | after `maxReceiveCount` receives | alarm on DLQ depth, redrive after fixing |

| | Standard queue | FIFO queue |
|---|---|---|
| Delivery | At least once (duplicates possible) | Exactly-once processing within the deduplication window |
| Order | Best effort | Strict within a message group |
| Throughput | Nearly unlimited | Limited (higher with batching or high-throughput mode) |
| Use for | Most background work | Per-customer ordered events, ledgers |

A simulation with two consumers, a 30 s visibility timeout and `maxReceiveCount` 3. Message A is normal, B always crashes the consumer, C takes 40 s, longer than the timeout:

```java
import java.util.*;                                                             // maps and lists

public class QueueSim {                                                         // visibility timeout and DLQ
    public static void main(String[] args) {                                    // A ok in 5 s, B crashes after 2 s, C ok in 40 s
        String[] ids = {"A", "B", "C"}; int vt = 30, maxReceive = 3;            // queue settings
        Map<String, Integer> visibleAt = new HashMap<>(), receives = new HashMap<>(), done = new HashMap<>(); // per-message state
        for (String id : ids) { visibleAt.put(id, 0); receives.put(id, 0); done.put(id, 0); } // all visible at 0
        Set<String> gone = new HashSet<>();                                     // deleted or moved to the DLQ
        int[] busyUntil = {0, 0}; String[] holding = {null, null};              // two consumers
        for (int t = 0; t <= 100; t++) {                                        // one-second steps
            for (int c = 0; c < 2; c++) {                                       // finish work due now
                if (holding[c] != null && busyUntil[c] == t) {                  // a consumer finishes
                    String m = holding[c]; holding[c] = null;                   // its message
                    if (m.equals("B")) { System.out.printf("t=%3d consumer %d crashed on B (no delete)%n", t, c + 1); continue; } // poison
                    done.merge(m, 1, Integer::sum); gone.add(m);                // processed and deleted
                    System.out.printf("t=%3d consumer %d processed %s (time #%d)%n", t, c + 1, m, done.get(m)); // log
                }                                                               // end finish
            }                                                                   // end consumers
            for (int c = 0; c < 2; c++) {                                       // idle consumers poll
                if (holding[c] != null) continue;                               // still busy
                for (String m : ids) {                                          // oldest first
                    if (gone.contains(m) || visibleAt.get(m) > t) continue;     // not available
                    if (receives.get(m) == maxReceive) { gone.add(m); System.out.printf("t=%3d %s moved to the dead-letter queue after %d receives%n", t, m, maxReceive); continue; } // give up
                    receives.merge(m, 1, Integer::sum); visibleAt.put(m, t + vt); // receive: hide it
                    holding[c] = m; busyUntil[c] = t + (m.equals("A") ? 5 : m.equals("B") ? 2 : 40); // start work
                    System.out.printf("t=%3d consumer %d received %s (receive #%d, hidden until %d)%n", t, c + 1, m, receives.get(m), t + vt); // log
                    break;                                                      // one message per consumer
                }                                                               // end messages
            }                                                                   // end polling
        }                                                                       // end time
    }                                                                           // end main
}                                                                               // end class
```

```text
t=  0 consumer 1 received A (receive #1, hidden until 30)
t=  0 consumer 2 received B (receive #1, hidden until 30)
t=  2 consumer 2 crashed on B (no delete)
t=  2 consumer 2 received C (receive #1, hidden until 32)
t=  5 consumer 1 processed A (time #1)
t= 30 consumer 1 received B (receive #2, hidden until 60)
t= 32 consumer 1 crashed on B (no delete)
t= 32 consumer 1 received C (receive #2, hidden until 62)
t= 42 consumer 2 processed C (time #1)
t= 60 consumer 2 received B (receive #3, hidden until 90)
t= 62 consumer 2 crashed on B (no delete)
t= 72 consumer 1 processed C (time #2)
t= 90 B moved to the dead-letter queue after 3 receives
```

C was processed twice: the first consumer was still working when the timeout expired, so the second received it too. Fix it two ways at once: a visibility timeout well above the worst processing time (or extend it while working with `ChangeMessageVisibility`), and an idempotent handler (section 7). B ended in the dead-letter queue instead of crashing consumers forever; an alarm on the DLQ tells someone to look.

## 5. SNS and fan-out
> **In one line:** an SNS topic pushes each published message to every subscriber (SQS queues, Lambdas, HTTP endpoints, email), and subscription filter policies let each subscriber receive only the messages whose attributes match.
>
> **Picture:** a newsroom's wire service: one story goes out once, every newspaper subscribed to that section prints it, the sports desk ignores politics.

The classic pattern is SNS to several SQS queues: the publisher doesn't know who listens, and each consumer gets its own queue with its own retries and dead-letter queue. A filter policy matches when every listed attribute matches one of its allowed values (numeric ranges too):

```java
import java.util.*;                                                             // maps and lists
import java.util.function.Predicate;                                            // filters

public class FanOut {                                                           // SNS topic with filtered subscriptions
    record Sub(String name, Predicate<Map<String, Object>> filter) {}           // a subscriber and its filter policy

    public static void main(String[] args) {                                    // the order-events topic
        List<Sub> subs = List.of(                                               // three subscribed queues
            new Sub("email-queue", m -> m.get("eventType").equals("OrderPlaced")), // only new orders
            new Sub("analytics-queue", m -> true),                              // no filter: everything
            new Sub("fraud-queue", m -> m.get("eventType").equals("OrderPlaced") && (int) m.get("amount") >= 1000)); // big new orders only
        List<Map<String, Object>> msgs = List.of(                               // published messages (attributes)
            Map.of("eventType", "OrderPlaced", "amount", 250),                  // a small order
            Map.of("eventType", "OrderPlaced", "amount", 1500),                 // a big order
            Map.of("eventType", "OrderCancelled", "amount", 250));              // a cancellation
        for (Map<String, Object> m : msgs) {                                    // publish each once
            List<String> to = new ArrayList<>();                                // who receives it
            for (Sub s : subs) if (s.filter().test(m)) to.add(s.name());        // filter per subscription
            System.out.printf("%-14s %4d -> %s%n", m.get("eventType"), m.get("amount"), to); // delivery list
        }                                                                       // end messages
    }                                                                           // end main
}                                                                               // end class
```

```text
OrderPlaced     250 -> [email-queue, analytics-queue]
OrderPlaced    1500 -> [email-queue, analytics-queue, fraud-queue]
OrderCancelled  250 -> [analytics-queue]
```

Adding a fourth consumer later (say, a loyalty-points service) is a new subscription; the orders service doesn't change. EventBridge does the same with richer content-based rules, many AWS and SaaS event sources, archives and replay, and a scheduler; SNS is simpler and faster for plain fan-out.

## 6. API Gateway: the managed front door
> **In one line:** API Gateway receives HTTP requests, authenticates them (IAM, JWT or Cognito, Lambda authorizers, API keys for usage plans), throttles them with a token bucket, and forwards them to Lambda or any HTTP backend within an integration timeout of 29 seconds by default.
>
> **Picture:** a theatre box office: checks tickets, lets people in at a steady pace with a small queue allowance, and gives up on any show that doesn't start within the time limit.

| Choice | REST API | HTTP API |
|---|---|---|
| Features | Usage plans and API keys, request validation, WAF, caching, private endpoints | Simpler: JWT authorizers, CORS, Lambda and HTTP integrations |
| Cost and latency | Higher | Lower |
| Pick it when | You need the extra features | Most new Lambda or HTTP backends |

Limits to design around: 29 s integration timeout by default (long work goes async: accept, queue, return 202 and a status URL), 10 MB payload (large uploads use presigned S3 URLs), and throttling. A token bucket holds up to *burst* tokens and refills at *rate* per second; each request takes one or gets `429 Too Many Requests`:

```java
public class TokenBucket {                                                      // API Gateway-style throttling
    static long milli = 20_000, lastMs = 0;                                     // tokens in thousandths; bucket starts full
    static final long RATE = 10, BURST = 20;                                    // 10 per second, bucket of 20

    static boolean take(long tMs) {                                             // a request at time tMs
        milli = Math.min(BURST * 1000, milli + (tMs - lastMs) * RATE); lastMs = tMs; // refill: RATE thousandths per ms
        if (milli >= 1000) { milli -= 1000; return true; }                      // one whole token: allowed
        return false;                                                           // 429
    }                                                                           // end take

    static void wave(String label, long tMs, int n) {                           // n requests at the same moment
        int ok = 0; for (int i = 0; i < n; i++) if (take(tMs)) ok++;            // try each
        System.out.printf("%-26s %2d requests: %2d ok, %2d throttled%n", label, n, ok, n - ok); // result
    }                                                                           // end wave

    public static void main(String[] args) {                                    // traffic waves
        wave("t=0.0 s burst", 0, 30);                                           // full bucket absorbs 20
        int ok = 0, total = 0;                                                  // the next second
        for (int i = 1; i <= 10; i++) for (int j = 0; j < 3; j++) { total++; if (take(i * 100L)) ok++; } // 3 requests every 100 ms
        System.out.printf("%-26s %2d requests: %2d ok, %2d throttled%n", "t=0.1..1.0 s, 30 per s", total, ok, total - ok); // steady overload
        wave("t=3.0 s after a quiet gap", 3000, 25);                            // bucket refilled to 20
    }                                                                           // end main
}                                                                               // end class
```

```text
t=0.0 s burst              30 requests: 20 ok, 10 throttled
t=0.1..1.0 s, 30 per s     30 requests: 10 ok, 20 throttled
t=3.0 s after a quiet gap  25 requests: 20 ok,  5 throttled
```

The bucket lets short bursts through and holds the long-run rate to 10 per second. (Counting tokens in whole thousandths keeps the arithmetic exact; with `double` seconds, 0.7 - 0.6 is slightly under 0.1 and one request would be wrongly refused.) Clients must treat 429 as "retry later" with back-off and jitter. The backend still needs its own limits: API Gateway's 10,000 requests per second default can easily exceed Lambda's 1,000 concurrency.

## 7. Patterns: async work, idempotency and retries
> **In one line:** keep synchronous APIs short and push slow work through queues; because queues, retries and clients can all deliver twice, every handler that changes state must be idempotent, usually by storing a key per request and returning the stored result for repeats.
>
> **Picture:** a cloakroom: the ticket number makes sure that asking twice gives you the same coat, not two coats.

| Pattern | How | When |
|---|---|---|
| Queue-based load levelling | API puts work on SQS, consumers drain at their pace | spikes bigger than the backend can take |
| Async request-reply | Return 202 with a job id, client polls or gets a callback | work longer than the 29 s timeout |
| Fan-out | SNS or EventBridge to many queues | several independent reactions to one event |
| Saga (Step Functions) | Steps with compensations on failure | order: reserve stock, charge card, ship |
| Outbox | Write the event in the same DB transaction, publish after | no lost or phantom events from a Spring service |

An idempotency store keyed by the client's `Idempotency-Key`, with a 24-hour time-to-live (DynamoDB TTL is a common home for it):

```java
import java.util.*;                                                             // maps

public class Idempotency {                                                      // same key -> same result, charged once
    record Saved(String response, long savedAtH) {}                             // stored outcome and when (hours)
    static Map<String, Saved> store = new HashMap<>();                          // the idempotency table
    static int charged = 0;                                                     // money actually taken

    static String pay(String key, int amount, long nowH) {                      // handle a payment request
        Saved s = store.get(key);                                               // seen this key?
        if (s != null && nowH - s.savedAtH() < 24) return s.response() + " (replayed)"; // within TTL: same answer
        charged += amount;                                                      // the side effect, once
        String resp = "paid " + amount + " for " + key;                         // the result
        store.put(key, new Saved(resp, nowH));                                  // remember it
        return resp;                                                            // first answer
    }                                                                           // end pay

    public static void main(String[] args) {                                    // requests over time
        System.out.println(pay("k1", 500, 0));                                  // first try
        System.out.println(pay("k1", 500, 0));                                  // client retry after a timeout
        System.out.println(pay("k2", 300, 1));                                  // another order
        System.out.println(pay("k1", 500, 25));                                 // the same key a day later
        System.out.println("total charged: " + charged);                        // what the customer paid
    }                                                                           // end main
}                                                                               // end class
```

```text
paid 500 for k1
paid 500 for k1 (replayed)
paid 300 for k2
paid 500 for k1
total charged: 1300
```

The retry was replayed, not charged. The last line shows the TTL trade-off: after it expires, a very late duplicate is treated as new, so pick a TTL longer than any retry window (SQS retention, client retry policy). In a real system the check and the write must be atomic (a conditional put such as "insert only if the key doesn't exist"), or two concurrent duplicates can both pass the check.

Retries everywhere: Lambda retries failed asynchronous invocations, SQS redelivers after the visibility timeout, SDKs retry throttled calls, and clients retry timeouts. Make them safe with idempotency, bounded with maximum attempts and dead-letter queues, and polite with exponential back-off and jitter.

## 8. Other managed building blocks
> **In one line:** before building a component yourself, check whether a managed service already does it: workflows, schedules, key-value storage, caches, search, streams.
>
> **Picture:** a builder's merchant: you buy ready-made doors and windows instead of making them in the garden.

| Need | Managed service | Notes |
|---|---|---|
| Multi-step workflow with retries and waits | Step Functions | visual state machine, Standard (long) or Express (high volume) |
| Cron jobs | EventBridge Scheduler | triggers Lambda, ECS tasks, SQS |
| Key-value data at any scale | DynamoDB | design around access patterns; on-demand or provisioned capacity |
| Cache | ElastiCache (Redis-compatible, Memcached) | sessions, hot reads (Backend track) |
| Streams | Kinesis Data Streams, MSK (Kafka) | ordered, replayable event streams |
| Search | OpenSearch Service | full-text search, log analytics |
| Containers without nodes | ECS or EKS on Fargate | your Spring Boot image, per-task billing |
| Files to users fast | S3 + CloudFront | static sites, downloads |

## 9. When to use serverless, and when not
> **In one line:** pick serverless for event-driven, spiky or low-traffic work and glue between services; pick containers for steady high traffic, long-running or latency-critical services, and large existing Spring Boot apps; most real systems mix both.
>
> **Picture:** taxis for occasional trips, a company car for the daily commute.

| Situation | Better fit | Why |
|---|---|---|
| Webhook handler, a few thousand calls a day | Lambda | near-zero cost when idle, nothing to run |
| Image or file processing on upload | Lambda from S3 events | scales with uploads, parallel by nature |
| Nightly report | Lambda or a Fargate task from EventBridge Scheduler | pay only for the run |
| Main orders API, steady 500 rps, p99 under 100 ms | Spring Boot on ECS or EKS | no cold starts, cheaper at steady load, connection pools |
| Work over 30 minutes | Fargate task, Step Functions, Batch | over Lambda's maximum timeout |
| Spiky queue consumer | Lambda with SQS event source, or KEDA on Kubernetes | scales with queue depth |
| Heavy relational DB access from many functions | Containers, or RDS Proxy in front | thousands of Lambdas can exhaust DB connections |
| Team with deep Spring expertise and an existing platform | Containers first | operational knowledge matters |

Questions to ask: How steady is the traffic? How much does a cold start hurt? How long does each unit of work take? How many database connections will scale-out create? What does the team already run well? And what does each option cost at today's and next year's volume?

## 10. Spring Boot and serverless together
> **In one line:** a Spring team usually keeps the core service on containers and adds serverless around it: Spring Cloud AWS to send and receive SQS and SNS messages, Lambda functions (plain Java or Spring Cloud Function with SnapStart) for events, and API Gateway or an ALB in front.
>
> **Picture:** a main restaurant kitchen with food trucks parked outside for the festival crowds.

A small Lambda handler in plain Java (create clients in the constructor so warm invocations reuse them):

```java
// not run here: needs the aws-lambda-java-core and aws-lambda-java-events libraries
public class OrderEventsHandler implements RequestHandler<SQSEvent, SQSBatchResponse> { // SQS batch consumer
    private final ObjectMapper json = new ObjectMapper();                       // built once per environment (init phase)
    public SQSBatchResponse handleRequest(SQSEvent event, Context ctx) {        // one batch of records
        List<SQSBatchResponse.BatchItemFailure> failures = new ArrayList<>();   // only failed records are retried
        for (SQSEvent.SQSMessage m : event.getRecords()) {                      // each message
            try { process(json.readTree(m.getBody())); }                        // idempotent business logic
            catch (Exception e) { failures.add(new SQSBatchResponse.BatchItemFailure(m.getMessageId())); } // report it
        }                                                                       // end records
        return new SQSBatchResponse(failures);                                  // partial batch response
    }                                                                           // end handler
}                                                                               // end class
```

```yaml
# template.yaml (AWS SAM): the function, its queue, and a dead-letter queue
Resources:
  OrderEventsFunction:
    Type: AWS::Serverless::Function
    Properties:
      Runtime: java21
      Handler: com.example.OrderEventsHandler::handleRequest
      MemorySize: 1024
      Timeout: 30
      SnapStart:
        ApplyOn: PublishedVersions
      AutoPublishAlias: live
      Events:
        Orders:
          Type: SQS
          Properties:
            Queue: !GetAtt OrderQueue.Arn
            BatchSize: 10
            FunctionResponseTypes: [ReportBatchItemFailures]
  OrderQueue:
    Type: AWS::SQS::Queue
    Properties:
      VisibilityTimeout: 180
      RedrivePolicy:
        deadLetterTargetArn: !GetAtt OrderDLQ.Arn
        maxReceiveCount: 3
  OrderDLQ:
    Type: AWS::SQS::Queue
```

The queue's visibility timeout (180 s) is six times the function timeout (30 s), so a message isn't redelivered while a slow batch is still running; partial batch responses retry only the failed records instead of the whole batch.

```bash
# not run: these talk to AWS
sam build && sam deploy --guided                            # build and deploy the template
aws lambda invoke --function-name OrderEventsFunction:live --payload fileb://event.json out.json  # call the function directly
aws sqs send-message --queue-url https://sqs.ap-south-1.amazonaws.com/111122223333/OrderQueue --message-body '{"orderId":101}'  # put a test message
aws sqs get-queue-attributes --queue-url https://sqs.ap-south-1.amazonaws.com/111122223333/OrderDLQ --attribute-names ApproximateNumberOfMessages  # anything in the DLQ?
aws logs tail /aws/lambda/OrderEventsFunction --follow      # watch the function's logs
```

On the Spring Boot side, Spring Cloud AWS gives `SqsTemplate` for sending and `@SqsListener` for consuming, using the same default credentials chain as Day 9; locally, tools such as LocalStack or Testcontainers' LocalStack module emulate SQS and SNS for tests.

## 11. Common mistakes
> **In one line:** serverless trouble comes from assuming exactly-once delivery, timeouts that don't line up, cold starts nobody measured, and limits discovered in production.
>
> **Picture:** a relay race where the baton handover zones were never measured.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Non-idempotent queue consumers | duplicate charges or emails | idempotency keys with conditional writes |
| Visibility timeout shorter than processing | messages processed twice in parallel | timeout well above the worst case (several times the Lambda timeout) |
| No dead-letter queue | a poison message retries until it expires | DLQ with `maxReceiveCount`, alarm on depth |
| Whole-batch failure for one bad record | good records reprocessed | partial batch responses (`ReportBatchItemFailures`) |
| Creating SDK clients inside the handler | slow warm invocations | build clients in the init phase |
| Big Spring context in Lambda without SnapStart | multi-second cold starts | SnapStart, fewer beans, or containers |
| Synchronous APIs doing long work | 29 s gateway timeouts | 202 with a job id, queue the work |
| Large payloads in events | payload limit errors | put data in S3, pass the key |
| Hundreds of Lambdas opening DB connections | database connection exhaustion | RDS Proxy, reserved concurrency, or containers |
| One function using all Region concurrency | other functions throttled | reserved concurrency for critical and noisy functions |
| Ignoring 429 responses | failed requests and retry storms | back-off with jitter, raise limits deliberately |
| Serverless for steady heavy traffic by default | higher cost and latency | compare with containers at real volume |

## 12. Every-corner checklist
> **In one line:** twelve questions before a serverless piece goes live.
>
> **Picture:** the pre-flight checklist taped to the cockpit.

1. Is every state-changing handler idempotent, with an atomic idempotency check?
2. Does each queue have a dead-letter queue, a `maxReceiveCount` and an alarm?
3. Is the visibility timeout comfortably longer than the function timeout?
4. Are function timeouts just above the measured worst case, and memory tuned?
5. Are cold starts measured, and SnapStart or provisioned concurrency used where they matter?
6. Is reserved concurrency set for critical functions and for ones that could flood a database?
7. Do synchronous APIs finish well within 29 s, with long work made asynchronous?
8. Are payloads kept small, with files in S3?
9. Is API Gateway throttling configured, and do clients back off on 429?
10. Does each function have its own least-privilege role?
11. Are logs structured, with retention set, and traces enabled?
12. Has cost been compared with containers at expected volume?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What is a cold start and how do you reduce it?** The time to create an execution environment and run init code. Reduce it with SnapStart (Java), smaller packages and fewer beans, more memory, and provisioned concurrency for critical paths.
2. **How is Lambda concurrency calculated?** Requests per second × average duration in seconds; the Region default limit is 1,000 shared by all functions.
3. **Main Lambda limits?** Memory 128 MB to 10,240 MB, timeout up to 1,800 s (default 3 s), payload 6 MB synchronous and 1 MB asynchronous, `/tmp` up to 10,240 MB.
4. **What does the SQS visibility timeout do?** After a receive, the message is hidden for that time (default 30 s); if it isn't deleted by then, it becomes visible again for another consumer.
5. **Standard vs FIFO queues?** Standard: at-least-once, best-effort order, very high throughput. FIFO: strict order per message group and exactly-once processing, with limited throughput.
6. **What is a dead-letter queue?** A queue that receives messages after they've been received `maxReceiveCount` times without being deleted, so poison messages stop blocking work.
7. **SNS vs SQS?** SNS pushes each message to all subscribers (fan-out); SQS holds messages until one consumer pulls and deletes each. Often combined: SNS to several SQS queues.
8. **How does API Gateway throttle?** With a token bucket: a rate and a burst; requests without a token get 429.
9. **How do you make a consumer idempotent?** Store a unique key per message or request with its result, checked and written atomically (conditional put); repeats return the stored result.
10. **When would you not use Lambda?** Steady high traffic where containers are cheaper, latency-critical paths that can't tolerate cold starts, work over 30 minutes, or heavy connection-based database access.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **Customers were charged twice during a slow period.** The payment consumer took longer than the visibility timeout, so a second consumer processed the same message. Raise the timeout well above processing time, add an idempotency key with a conditional write, and refund the duplicates.
2. **A Java Lambda behind API Gateway has 4-second p99 latency.** Cold starts. Enable SnapStart, initialise clients in the constructor, trim the Spring context, tune memory, and use provisioned concurrency for the hot path if needed.
3. **During a sale, unrelated functions started failing with throttling errors.** One function consumed the Region's concurrency. Set reserved concurrency for critical functions, cap the noisy one, and request a limit increase ahead of known events.
4. **The database hit its connection limit when traffic spiked.** Lambda scaled to hundreds of environments, each with a connection. Put RDS Proxy in front, cap reserved concurrency, or move that workload to containers with a pool.
5. **A report endpoint returns 504 after 29 seconds.** The integration timeout. Make it asynchronous: return 202 with a job id, generate the report from a queue, store it in S3, and give a presigned URL when done.
6. **One malformed message blocks a batch and keeps reappearing.** Use partial batch responses so only it is retried, add a DLQ with `maxReceiveCount` 3 to 5, and alarm on DLQ depth.
7. **The DLQ has 2,000 messages after a bug fix was deployed.** Check a sample to confirm the fix covers them, then redrive them to the source queue at a controlled rate; make sure handlers are idempotent first.
8. **A new consumer needs the same order events.** Publish to an SNS topic (or EventBridge) and subscribe a new queue with a filter; don't make the producer call another service.
9. **A file upload API fails for files over 10 MB.** API Gateway's payload limit. Return a presigned S3 PUT URL and process the file from an S3 event.
10. **Lambda costs grew past the cost of containers.** Traffic became steady and high. Compare at real volume, tune memory and duration, and consider moving the hot path to Fargate or EKS while keeping spiky parts on Lambda.
11. **Messages arrive out of order and break per-customer balances.** Standard queues don't promise order. Use a FIFO queue with the customer id as message group id, or make updates order-independent with versions.
12. **A scheduled Lambda sometimes runs twice.** Schedulers and retries can deliver more than once. Make the job idempotent (a run id with a conditional write) or use a lock with expiry.
13. **A client hammers the API and gets many 429s, then retries all at once.** Add exponential back-off with jitter in the client, a usage plan with per-key limits, and caching where possible.
14. **The team debates rewriting the Spring Boot orders API as Lambdas.** Measure traffic shape, latency needs, DB connections and team skills; typically keep the steady API on containers and use Lambda for event handlers, schedules and glue.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `ColdWarm`, set the cold start to 200 ms (SnapStart-like). How does the burst's worst latency change?
2. In `Concurrency`, what duration keeps 6,000 rps under 1,000 concurrent executions?
3. In `LambdaCost`, use 512 MB and 60 ms. Where is the break-even now?
4. In `QueueSim`, set the visibility timeout to 60 s. Is C still processed twice?
5. In `TokenBucket`, raise the burst to 40. What happens to the first wave?
6. In `Idempotency`, make the TTL 48 hours. Is the last request charged?
7. Then do the [Day 10 practice set](day-10-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Serverless: no servers to run, scale to zero, pay per use; trade control and some latency.
- Lambda: one request per environment at a time; cold start on new environments; init code runs once.
- Lambda limits: 128 MB to 10,240 MB, timeout 3 s default up to 1,800 s, 6 MB sync payload, 1,000 concurrency per Region by default.
- Concurrency = rps × duration; reserved concurrency protects and caps functions.
- SQS: visibility timeout 30 s default, retention 4 days (up to 14), 1 MiB messages, long polling up to 20 s.
- At-least-once delivery means idempotent consumers; DLQ after `maxReceiveCount`.
- SNS fans out to many subscribers with filter policies; EventBridge routes with rules and schedules.
- API Gateway: token bucket throttling, 29 s integration timeout by default, 10 MB payload, 429 means back off.
- Long work goes async (202 + job id); files go through S3.
- Choose by traffic shape, latency, duration, connections, team skills and cost; mix serverless and containers.

---

**Next:** [Day 10 practice set](day-10-practice-problems.md), then [Day 11: Infrastructure as code with Terraform](day-11-infrastructure-as-code.md).
