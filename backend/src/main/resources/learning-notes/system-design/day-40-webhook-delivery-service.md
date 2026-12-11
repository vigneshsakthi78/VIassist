# System Design Day 40: Design a Webhook Delivery Service, Like Stripe, GitHub or Shopify Webhooks (requirements, estimates for 800 million deliveries a day: 37,037 a second at peak and why 2% of hanging endpoints add 67% more requests in flight, the outbox-to-dispatcher pipeline, head-of-line blocking in a simulation where one shared queue made healthy endpoints wait 100 s at the median while per-endpoint queues kept them at 0.25 s, a circuit breaker that cut wasted worker time from 30,000 to 8,196 seconds, retry schedules against outages from 5 minutes to 3 days, the retry burst that jitter turns from 1,067 to 4-106 attempts a second, ordering: 25% of payments ended in the wrong state with "last arrival wins", and virtual threads for a dispatcher that mostly waits)

**Goal:**
- Design the service that tells other companies' servers "something happened" (a payment succeeded, a pull request opened, an order shipped) by calling their URLs, reliably, safely and quickly, for millions of endpoints, many of them slow, broken or hostile.
- Explain the hard parts: **at-least-once delivery** with retries that don't melt anyone, **isolation** so one dead endpoint can't delay everyone else, **ordering**, which you mostly can't promise, so receivers must cope, **security** (signatures, SSRF), and **operability** (logs, replay, auto-disable).
- Ready for: "Design a webhook system", "How do you retry failed deliveries?", "What if one customer's endpoint is slow?", "Do webhooks arrive in order?", "How do receivers verify webhooks?", "How do you stop webhooks being used to attack internal services?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, with no libraries, on an 8-core Linux box.
- `WebhookEstimates`, `HeadOfLine`, `Retries` and `Ordering` are deterministic (fixed seeds, no clocks), and each printed the same output on 3 runs (the same md5). They are **simulations with made-up but stated numbers**. Their outputs are exact for those assumptions; use them for directions and ratios, not as real-world rates.
- `Dispatch` measures real time on real threads, so its numbers change on every run. The ranges in §11 cover 8 runs.
- How Stripe, GitHub, Shopify and Svix actually run their webhooks is described **as I know it from their public docs, not run or checked here**. Signing reuses backend [Day 43](../backend/day-43-applied-cryptography.md), where it was run.
- One correction made while building it: the `Retries` header first claimed the exponential schedule spanned "about 3.2 days". The program now adds up the waits itself and prints 2.7 days, and the 3-day outage row shows what that gap costs.
- Builds on [Day 6](day-06-message-queues-event-driven.md) (queues), [Day 14](day-14-notification-system.md) (notifications), [Day 19](day-19-distributed-job-scheduler.md) (scheduling), [Day 29](day-29-distributed-message-queue.md) (a message queue) and [Day 9](day-09-observability-reliability.md) (circuit breakers).

## 1. The problem
> **In one line:** when something happens in our system, we must make an HTTP POST to every customer URL subscribed to it, and keep trying until it works, without letting the bad URLs hurt the good ones.
>
> **Picture:** a post office delivering letters to millions of houses. Some houses have no letterbox today, some take ten minutes to open the door, and a few addresses are fake ones pointing at the post office's own safe.

- **Producers** are our own services: payments, orders, repositories. They publish events ("payment_intent.succeeded").
- **Customers** register endpoints (URLs) and choose which event types they want.
- **We deliver** each event to each matching endpoint as an HTTP POST with a signed JSON body. A 2xx response means delivered; anything else means try again later.
- **The difficulty is the receivers.** They are other people's servers: they go down for hours, answer slowly, return errors, or never answer. A good design assumes most failures are theirs and makes sure they stay theirs.

## 2. Key definitions
> **In one line:** the words used in every webhook design discussion.
>
> **Picture:** the post office's rule book.

| Term | Meaning |
|---|---|
| Webhook | an HTTP callback: we POST an event to a URL the customer gave us |
| Endpoint | one registered URL, with its secret, event filter and state (enabled, disabled) |
| Event | something that happened, with an id, a type, a time and a payload |
| Delivery | one event for one endpoint; it may take several attempts |
| Attempt | one HTTP request; its result is a status code, a timeout or a connection error |
| At-least-once | every delivery is retried until it succeeds, so a receiver can see the same event twice |
| Idempotency (receiver side) | processing an event id twice has the same effect as once |
| Head-of-line blocking | work for healthy endpoints waiting behind work for a slow one in the same queue |
| Per-endpoint queue | each endpoint's deliveries wait in their own line, with a limit on how many are in flight |
| Circuit breaker | after repeated failures, stop calling an endpoint for a while, then probe |
| Backoff and jitter | waiting longer after each failure (backoff), with randomness so retries don't bunch (jitter) |
| Dead letter | a delivery that used up its attempts; kept for inspection and manual replay |
| Outbox | a table written in the same transaction as the business change, so events are never lost (backend [Day 31](../backend/day-31-event-sourcing-cqrs.md), HLD [Day 6](day-06-message-queues-event-driven.md)) |
| Fat vs thin event | the full object in the payload vs only "object X changed", so the receiver fetches it |
| SSRF | server-side request forgery: tricking our servers into calling internal addresses |
| Auto-disable | turning off an endpoint that has failed for days, and telling its owner |

## 3. Step 1: requirements
> **In one line:** at-least-once, signed, isolated, observable deliveries, with minutes or less of delay for healthy endpoints.
>
> **Picture:** the post office's promise card.

**Functional:**
- Customers create, update and delete endpoints: URL, event types, description. Each endpoint gets a signing secret, which can be rotated.
- Every event matching an endpoint is POSTed with headers for the event id, the timestamp and a signature.
- Failed deliveries retry with backoff for up to about 3 days. After that they become dead letters, and repeatedly failing endpoints are disabled with an email to the owner.
- Customers see a delivery log (request, response code, latency, attempts) and can **replay** one event or all events since a time.
- Customers can send a test event.

**Non-functional:**
- **No lost events:** each committed event is delivered or dead-lettered, never silently dropped.
- **Latency:** for healthy endpoints, p99 under a few seconds from the event to the first attempt.
- **Isolation:** one endpoint, or one customer, can't delay others.
- **Scale:** hundreds of millions of events a day, millions of endpoints, tens of thousands of requests a second (§4).
- **Security:** signed payloads, no calls into our private network, secrets encrypted at rest.

**Out of scope today:** guaranteed ordering (we explain why in §10), exactly-once delivery (impossible over HTTP without the receiver's help), and transformations of the payload.

## 4. Step 2: estimates
> **In one line:** 800 million deliveries a day is about 9,000 a second on average and 37,000 at peak; requests in flight, not bandwidth, are what grow when endpoints hang.
>
> **Picture:** counting letters, vans and how long each van waits at a door.

```java
public class WebhookEstimates {                                                 // back-of-the-envelope numbers for a webhook platform (all inputs are stated assumptions)
    public static void main(String[] a) {
        double eventsPerDay = 500e6, endpointsPerEvent = 1.6, peakFactor = 4, payloadKB = 3, failFirst = 0.04, extraAttemptsPerFailure = 2.5;
        double okLatency = 0.3, timeout = 10, timingOutShare = 0.02, attemptRowBytes = 500, days = 30;
        double deliveriesPerDay = eventsPerDay * endpointsPerEvent, avg = deliveriesPerDay / 86_400, peak = avg * peakFactor;
        double attemptsPerDay = deliveriesPerDay * (1 + failFirst * extraAttemptsPerFailure);
        System.out.println("Assumptions: 500 million events a day, 1.6 subscribed endpoints per event, peak = 4 x average, 3 KB payloads,");
        System.out.println("4% of first attempts fail and those need 2.5 more attempts on average, 300 ms per good request, 10 s timeout, 30 days of history\n");
        System.out.printf("deliveries per day            %,.0f%n", deliveriesPerDay);
        System.out.printf("deliveries per second         %,.0f average, %,.0f peak%n", avg, peak);
        System.out.printf("HTTP attempts per day         %,.0f (%.0f%% more than deliveries, from retries)%n", attemptsPerDay, (attemptsPerDay / deliveriesPerDay - 1) * 100);
        System.out.printf("outbound bandwidth at peak    %,.0f MB/s (payloads only)%n", peak * (1 + failFirst * extraAttemptsPerFailure) * payloadKB / 1000);
        double inflightOk = peak * okLatency, inflightSlow = peak * timingOutShare * timeout;
        System.out.printf("requests in flight at peak    %,.0f if every endpoint answers in 300 ms (Little's law: rate x time)%n", inflightOk);
        System.out.printf("                              +%,.0f more if just 2%% of deliveries hang until the 10 s timeout (%.1fx the total)%n", inflightSlow, (inflightOk + inflightSlow) / inflightOk);
        double payloadStore = eventsPerDay * days * payloadKB * 1e3, attemptStore = attemptsPerDay * days * attemptRowBytes;
        System.out.printf("storage for 30 days           %,.1f TB of event payloads (stored once per event) + %,.1f TB of attempt rows%n", payloadStore / 1e12, attemptStore / 1e12);
        System.out.printf("signing cost                  %,.0f HMACs a second at peak, about %.2f of one core at ~2 GB/s (Day 43 speed)%n", peak * (1 + failFirst * extraAttemptsPerFailure), peak * 1.1 * payloadKB * 1e3 / 2e9);
    }
}
```

Real output (JDK 21):

```text
Assumptions: 500 million events a day, 1.6 subscribed endpoints per event, peak = 4 x average, 3 KB payloads,
4% of first attempts fail and those need 2.5 more attempts on average, 300 ms per good request, 10 s timeout, 30 days of history

deliveries per day            800,000,000
deliveries per second         9,259 average, 37,037 peak
HTTP attempts per day         880,000,000 (10% more than deliveries, from retries)
outbound bandwidth at peak    122 MB/s (payloads only)
requests in flight at peak    11,111 if every endpoint answers in 300 ms (Little's law: rate x time)
                              +7,407 more if just 2% of deliveries hang until the 10 s timeout (1.7x the total)
storage for 30 days           45.0 TB of event payloads (stored once per event) + 13.2 TB of attempt rows
signing cost                  40,741 HMACs a second at peak, about 0.06 of one core at ~2 GB/s (Day 43 speed)
```

**What to read from it:**
- **Rate:** 37,037 deliveries a second at peak, plus 10% more attempts from retries.
- **Bandwidth** (122 MB/s) is modest. **Storage** is mainly payloads, about 45 TB for 30 days, so keep payloads once per event, not once per delivery, and expire them.
- **Concurrency is the real cost.** By Little's law, in flight = rate × time. At 300 ms per request, that is 11,111 open requests. If only 2% of deliveries hang until a 10-second timeout, they add 7,407 more, 1.7 times the total. A few slow endpoints decide how many workers and sockets you need, so **timeouts must be short** (5–10 s) and slow endpoints must be **capped** (§8).
- **Signing is free:** 40,741 HMACs a second of 3 KB is about 6% of one core at the ~2 GB/s HMAC-SHA256 measured on Day 43.

## 5. Step 3: the API
> **In one line:** a small management API for endpoints and deliveries, plus the shape of the POST we send.
>
> **Picture:** the counter where you register your address, and the envelope we send.

```text
POST   /v1/webhook_endpoints                {"url": "https://shop.example/hooks", "events": ["payment.succeeded", "refund.created"]}
                                             -> 201 {"id": "we_123", "secret": "whsec_...", "status": "enabled"}
PATCH  /v1/webhook_endpoints/we_123          {"events": [...], "status": "disabled"}
POST   /v1/webhook_endpoints/we_123/rotate_secret   {"expire_old_in_hours": 24}   -> both secrets valid until then
GET    /v1/webhook_endpoints/we_123/deliveries?status=failed&since=...           -> attempts with codes and latencies
POST   /v1/deliveries/dl_456/retry                                             -> requeue one delivery now
POST   /v1/webhook_endpoints/we_123/replay   {"since": "2026-12-05T10:00:00Z"}  -> requeue everything since then (rate-limited)

What we send:
POST https://shop.example/hooks
Content-Type: application/json
Webhook-Id: evt_789                      (same on every attempt: the receiver's idempotency key)
Webhook-Timestamp: 1796551200            (signed, checked against a 5-minute window)
Webhook-Signature: v1,<base64 HMAC-SHA256 of id.timestamp.body>   (two values while a secret rotates)
{"id": "evt_789", "type": "payment.succeeded", "created": 1796551199, "data": {"object": {...}}, "seq": 3}
```

- The header names follow the "Standard Webhooks" convention as I know it; Stripe uses one `Stripe-Signature: t=...,v1=...` header instead (as I know it). Either way, the timestamp and the id are inside the signed bytes (Day 43 §5).
- **The receiver should reply 2xx quickly and do the work asynchronously.** We treat slow answers as failures (§8).
- `seq` (a per-object version) lets receivers ignore stale updates (§10).

## 6. Step 4: the data model
> **In one line:** endpoints in a relational database, events once in a log and a blob store, and deliveries and attempts as an append-heavy table partitioned by time.
>
> **Picture:** the address book, the copies of every letter, and the delivery diary.

| Data | Where | Key | Notes |
|---|---|---|---|
| Endpoints | relational DB + cache | `endpointId`; index on `accountId` | URL, event filter, status, secret versions (encrypted, envelope encryption from Day 43) |
| Subscriptions index | in-memory cache from the DB | `(accountId, eventType) → endpointIds` | read for every event; small |
| Events | log (Kafka-like) + object or KV store | `eventId`, partition by `accountId` | payload stored once, kept 30 days |
| Deliveries | wide-column or sharded SQL, partitioned by day | `(endpointId, deliveryId)` | state (pending, delivered, dead), attempt count, next attempt time |
| Attempts | same, time-partitioned, TTL 30 days | `(deliveryId, attemptNo)` | status code, latency, error, a response excerpt (truncated, e.g. 1 KB) |
| Retry schedule | delay queue or a "due" index | `(nextAttemptAt, deliveryId)` | what the scheduler scans |
| Endpoint health | in memory on dispatchers + shared store | `endpointId` | consecutive failures, breaker state, in-flight count |

## 7. Step 5: the high-level design
> **In one line:** producers write events to an outbox, a fan-out service turns each event into deliveries, a scheduler releases due deliveries into per-endpoint queues, and dispatchers send them with caps, timeouts and a breaker.
>
> **Picture:** a sorting office: letters come in, get copied for each subscriber, wait in each house's own tray, and couriers take from the trays, never more than a few to one house at a time.

```text
 Payments / Orders / Repos ──(same DB transaction)──► Outbox table ──relay──► Event log (partition = account)
                                                                                  │
                                                                                  ▼
                                                             Fan-out: event -> matching endpoints -> Delivery rows
                                                                                  │
                     Retry scheduler (due index / delay queue) ◄──────────────────┤ first attempt: due now
                                  │ releases due deliveries                       │
                                  ▼                                               ▼
                         Per-endpoint queues (cap in flight, breaker state, fair scheduling between endpoints)
                                  │
                                  ▼
          Dispatchers (virtual threads, 5-10 s timeout, egress proxy that blocks private IPs, HMAC signing)
                                  │                                   │
                       customer endpoints                    results -> attempts log, endpoint health,
                                                             reschedule with backoff+jitter, dead letters, auto-disable
```

1. **Outbox:** the business change and the event row commit together, and a relay publishes to the log (backend [Day 31](../backend/day-31-event-sourcing-cqrs.md)). No event is lost if the app crashes between the two steps.
2. **Fan-out** reads the log, looks up the subscribed endpoints and writes one delivery per endpoint, due now. The payload is not copied; deliveries point at the event.
3. **Per-endpoint queues** hold due deliveries. A dispatcher may take one only if that endpoint has fewer than its cap in flight (for example 4 to 50, raised for endpoints that are known to be fast) and its breaker is not open.
4. **Dispatchers** sign, send through an **egress proxy** (§12), wait at most a few seconds, and record the result.
5. **On failure** (non-2xx, timeout, connection error), the delivery's next attempt is scheduled with backoff and jitter (§9). Repeated failures open the endpoint's breaker. After the last attempt the delivery is dead-lettered. After days of failures the endpoint is disabled and its owner emailed.
6. **The UI and API** read the deliveries and attempts tables for logs, retries and replays.

## 8. Deep dive: head-of-line blocking and isolation
> **In one line:** with one shared queue, a few hanging endpoints soak up the workers and everyone waits; a queue per endpoint with a cap in flight keeps healthy endpoints fast, and a breaker stops wasting workers on dead ones.
>
> **Picture:** one queue at a single post-office counter where one customer is posting 500 parcels, versus a counter for each street.

```java
import java.util.*;

public class HeadOfLine {                                                       // one shared queue vs per-endpoint queues with a cap vs that plus a circuit breaker, when 5% of endpoints hang
    static final int ENDPOINTS = 200, SLOW = 10, WORKERS = 200, MAX_ATTEMPTS = 5;
    static final long RATE_PER_S = 400, ARRIVE_FOR_MS = 1_200_000, SLOW_FROM = 60_000, SLOW_TO = 660_000, RETRY_MS = 60_000, TIMEOUT = 10_000;
    record Ev(long t, int kind, int id) {}                                      // kind 0 = arrival or retry ready, 1 = attempt finished, 2 = endpoint wakes up
    static long[] created; static int[] ep, attempts; static boolean[] okResult;

    static String sim(String design) {
        Random r = new Random(40); int n = (int) (RATE_PER_S * ARRIVE_FOR_MS / 1000);
        created = new long[n]; ep = new int[n]; attempts = new int[n]; okResult = new boolean[n];
        PriorityQueue<Ev> pq = new PriorityQueue<>(Comparator.comparingLong(Ev::t).thenComparingInt(Ev::kind).thenComparingInt(Ev::id));
        for (int i = 0; i < n; i++) { created[i] = i * 1000L / RATE_PER_S; ep[i] = r.nextInt(ENDPOINTS); pq.add(new Ev(created[i], 0, i)); }
        Deque<Integer> shared = new ArrayDeque<>(); List<Deque<Integer>> per = new ArrayList<>(); for (int e = 0; e < ENDPOINTS; e++) per.add(new ArrayDeque<>());
        int[] inFlight = new int[ENDPOINTS], fails = new int[ENDPOINTS]; long[] pausedUntil = new long[ENDPOINTS];
        int cap = design.equals("shared") ? Integer.MAX_VALUE : 4; boolean breaker = design.equals("breaker");
        int free = WORKERS, rr = 0, backlog = 0, maxBacklog = 0; long slowBusyMs = 0;
        List<Long> healthyDelay = new ArrayList<>(), slowDelay = new ArrayList<>(); int dead = 0, deadHealthy = 0; long end = 0;
        while (!pq.isEmpty()) {
            Ev e = pq.poll(); long now = e.t(); end = now;
            if (e.kind() == 0) { (design.equals("shared") ? shared : per.get(ep[e.id()])).add(e.id()); backlog++; }
            else if (e.kind() == 1) {
                int id = e.id(), x = ep[id]; free++; inFlight[x]--;
                if (okResult[id]) { fails[x] = 0; (x < SLOW ? slowDelay : healthyDelay).add(now - created[id]); }
                else {
                    fails[x]++;
                    if (breaker && fails[x] >= 5 && pausedUntil[x] <= now) { pausedUntil[x] = now + 30_000; pq.add(new Ev(pausedUntil[x], 2, x)); }
                    if (attempts[id] >= MAX_ATTEMPTS) { dead++; if (x >= SLOW) deadHealthy++; }
                    else { pq.add(new Ev(now + RETRY_MS, 0, id)); }
                }
            }
            while (free > 0) {                                                  // hand out work
                int id = -1;
                if (design.equals("shared")) { if (!shared.isEmpty()) id = shared.poll(); }
                else for (int k = 0; k < ENDPOINTS && id < 0; k++) {
                    int x = (rr + k) % ENDPOINTS; boolean open = breaker && pausedUntil[x] > now; int limit = breaker && fails[x] >= 5 ? 1 : cap;   // half-open: one probe at a time
                    if (!per.get(x).isEmpty() && !open && inFlight[x] < limit) { id = per.get(x).poll(); rr = x + 1; }
                }
                if (id < 0) break;
                int x = ep[id]; free--; inFlight[x]++; backlog--; attempts[id]++;
                boolean slowNow = x < SLOW && now >= SLOW_FROM && now < SLOW_TO;
                long took = slowNow ? TIMEOUT : 100 + r.nextInt(301); okResult[id] = !slowNow;
                if (x < SLOW) slowBusyMs += took;
                pq.add(new Ev(now + took, 1, id));
            }
            maxBacklog = Math.max(maxBacklog, backlog);
        }
        Collections.sort(healthyDelay); Collections.sort(slowDelay);
        return String.format("%-8s  %9s %9s %9s   %,10d  %,7d  %,6d  %,9d  %,8d  %9s", design.equals("per-endpoint") ? "per-ep" : design, s(pct(healthyDelay, 50)), s(pct(healthyDelay, 99)), s(healthyDelay.get(healthyDelay.size() - 1)),
            maxBacklog, deadHealthy, dead - deadHealthy, slowBusyMs / 1000, slowDelay.size(), s(pct(slowDelay, 50)));
    }
    static long pct(List<Long> v, int p) { return v.get((int) Math.min(v.size() - 1, Math.ceil(p / 100.0 * v.size()) - 1)); }
    static String s(long ms) { return ms < 10_000 ? String.format("%.2f s", ms / 1000.0) : String.format("%,d s", ms / 1000); }

    public static void main(String[] a) {
        System.out.println("200 endpoints, 400 deliveries/s for 20 minutes (480,000), 200 workers, 100-400 ms per good request.");
        System.out.println("Endpoints 0-9 (5%) hang until a 10 s timeout from minute 1 to minute 11. Failed attempts retry after 60 s, at most 5 attempts.");
        System.out.println("per-endpoint = a queue per endpoint, at most 4 in flight each; breaker = also pause an endpoint 30 s after 5 failures in a row, then probe one at a time.\n");
        System.out.println("design    healthy endpoints: delay      max backlog  dead letters     worker-s   slow endpoints:");
        System.out.println("              p50       p99       max                healthy   slow   on slow    delivered  p50 delay");
        for (String d : List.of("shared", "per-endpoint", "breaker")) System.out.println(sim(d));
    }
}
```

Real output (JDK 21):

```text
200 endpoints, 400 deliveries/s for 20 minutes (480,000), 200 workers, 100-400 ms per good request.
Endpoints 0-9 (5%) hang until a 10 s timeout from minute 1 to minute 11. Failed attempts retry after 60 s, at most 5 attempts.
per-endpoint = a queue per endpoint, at most 4 in flight each; breaker = also pause an endpoint 30 s after 5 failures in a row, then probe one at a time.

design    healthy endpoints: delay      max backlog  dead letters     worker-s   slow endpoints:
              p50       p99       max                healthy   slow   on slow    delivered  p50 delay
shared        100 s     305 s     308 s      127,977        0       0     98,720    24,048      165 s
per-ep       0.25 s    0.40 s    0.58 s       11,819        0       0     30,000    24,048       78 s
breaker      0.25 s    0.40 s    0.58 s       12,260        0       0      8,196    24,048       89 s
```

**What the simulation shows:**
- **Shared queue:** healthy endpoints, 95% of them, waited a median of **100 s** and up to 308 s, because hanging requests held the workers. The backlog reached 127,977. Nothing was lost; it was just slow for everyone.
- **Per-endpoint queues with a cap of 4:** healthy endpoints stayed at 0.25 s median and 0.40 s p99, which is just their own latency, while the slow endpoints' work waited in their own queues. Slow endpoints could hold at most 10 × 4 = 40 of the 200 workers.
- **Adding a breaker** cut the worker-seconds spent on the hanging endpoints from 30,000 to 8,196, freeing capacity, and still delivered every slow-endpoint message after recovery (median 89 s vs 78 s: the 30-second pauses delay recovery slightly).
- **No dead letters** here, because messages waiting in a per-endpoint queue don't use up attempts. A design that keeps retrying blindly would burn its attempts during the outage.

**How to implement the per-endpoint queues (as I know common designs):**
- **Many small queues are expensive in brokers.** Kafka has one partition per many endpoints. So the usual trick is a "due" index in a database or Redis sorted set per shard, and a dispatcher that keeps an in-memory map of `endpoint → in-flight count`, skipping endpoints at their cap.
- **Shard endpoints across dispatcher nodes** (consistent hashing on `endpointId`), so one node owns an endpoint's cap and breaker.
- **Fairness between customers:** round-robin over endpoints with work, or weighted fair queuing, so one customer's 10 million backfill events don't starve others. Backfills and replays go to a separate lower-priority lane.

## 9. Deep dive: retries, backoff and jitter
> **In one line:** retry with exponential backoff for about 3 days, add jitter so retries don't arrive as one wave, and remember that jitter trades the size of the wave for a longer wait.
>
> **Picture:** if a shop is closed, you come back in 1 minute, then 2, then 4…, and you don't all come back at exactly the same minute.

```java
import java.util.*;

public class Retries {                                                          // retry policies against an endpoint outage, and the burst when it comes back
    interface Policy { long delayMs(int attempt, Random r); }                   // the wait before attempt number 'attempt' (2, 3, ...)
    static final long MIN = 60_000, HOUR = 60 * MIN;

    static String run(String name, Policy p, int maxAttempts, long outageMs, boolean showPeak) {
        Random r = new Random(7); int n = 10_000; long start = 10 * MIN, end = start + outageMs;   // 10,000 events in a 10-second burst at minute 10, when the outage starts
        long[] attemptAt = new long[n]; int delivered = 0, attempts = 0; List<Long> late = new ArrayList<>(); TreeMap<Long, Integer> perSecond = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            long t = start + r.nextInt(10_000);
            for (int k = 1; k <= maxAttempts; k++) {
                if (k > 1) t += p.delayMs(k, r);
                attempts++; if (t >= end) perSecond.merge(t / 1000, 1, Integer::sum);
                if (t >= end) { delivered++; late.add(t - end); break; }        // the first attempt after recovery succeeds
            }
        }
        Collections.sort(late);
        int peak = perSecond.values().stream().max(Integer::compare).orElse(0);
        String wait = late.isEmpty() ? "-" : fmt(late.get(late.size() / 2)) + " / " + fmt(late.get(late.size() - 1));
        return String.format("%-22s %-9s %6.1f%%  %,8d   %-19s %s", name, fmt(outageMs), 100.0 * delivered / n, attempts, wait, showPeak ? String.format("%,6d", peak) : "");
    }
    static String fmt(long ms) { return ms < MIN ? ms / 1000 + " s" : ms < HOUR ? ms / MIN + " min" : ms < 48 * HOUR ? String.format("%.1f h", ms / (double) HOUR) : String.format("%.1f d", ms / (24.0 * HOUR)); }

    public static void main(String[] a) {
        Policy fixed = (k, r) -> MIN;                                           // every minute
        Policy expo = (k, r) -> Math.min(12 * HOUR, MIN << Math.min(30, k - 2));   // 1, 2, 4, 8 ... minutes, at most 12 hours
        Policy jitter = (k, r) -> { long d = expo.delayMs(k, r); return d / 2 + (long) (r.nextDouble() * d / 2); };   // "equal jitter": half fixed, half random
        System.out.println("10,000 events arrive in a 10-second burst just as the endpoint goes down; the first attempt after it recovers succeeds.");
        long total = 0; for (int k = 2; k <= 15; k++) total += expo.delayMs(k, null);
        System.out.println("fixed: every minute, 10 attempts (9 min in all). exponential: 1, 2, 4 ... minutes up to 12 h, 15 attempts (" + fmt(total) + " from first to last attempt).");
        System.out.println("jitter: the same, with each wait a random 50-100% of it.\n");
        System.out.println("policy                 outage    delivered  attempts   wait after recovery  peak attempts in one second");
        System.out.println("                                                       (median / max)       after recovery");
        for (long out : new long[]{5 * MIN, HOUR, 6 * HOUR, 24 * HOUR, 72 * HOUR}) {
            System.out.println(run("fixed 1 min x10", fixed, 10, out, true));
            System.out.println(run("exponential x15", expo, 15, out, true));
            System.out.println(run("exponential+jitter x15", jitter, 15, out, true));
            System.out.println();
        }
    }
}
```

Real output (JDK 21):

```text
10,000 events arrive in a 10-second burst just as the endpoint goes down; the first attempt after it recovers succeeds.
fixed: every minute, 10 attempts (9 min in all). exponential: 1, 2, 4 ... minutes up to 12 h, 15 attempts (2.7 d from first to last attempt).
jitter: the same, with each wait a random 50-100% of it.

policy                 outage    delivered  attempts   wait after recovery  peak attempts in one second
                                                       (median / max)       after recovery
fixed 1 min x10        5 min      100.0%    60,000   5 s / 9 s            1,067
exponential x15        5 min      100.0%    40,000   2 min / 2 min        1,067
exponential+jitter x15 5 min      100.0%    43,291   1 min / 7 min          106

fixed 1 min x10        1.0 h        0.0%   100,000   -                        0
exponential x15        1.0 h      100.0%    70,000   3 min / 3 min        1,067
exponential+jitter x15 1.0 h      100.0%    79,991   35 min / 1.1 h          15

fixed 1 min x10        6.0 h        0.0%   100,000   -                        0
exponential x15        6.0 h      100.0%   100,000   2.5 h / 2.5 h        1,067
exponential+jitter x15 6.0 h      100.0%   103,240   1.1 h / 8.5 h            7

fixed 1 min x10        24.0 h       0.0%   100,000   -                        0
exponential x15        24.0 h     100.0%   120,000   5.1 h / 5.1 h        1,067
exponential+jitter x15 24.0 h     100.0%   128,297   5.4 h / 11.9 h           4

fixed 1 min x10        3.0 d        0.0%   100,000   -                        0
exponential x15        3.0 d        0.0%   150,000   -                        0
exponential+jitter x15 3.0 d        0.0%   150,000   -                        0
```

**What the simulation shows:**
- **Fixed one-minute retries** only cover a 9-minute window. Every outage of an hour or more lost all 10,000 events, after 100,000 wasted attempts.
- **Exponential backoff** covered outages of up to 24 hours. A 3-day outage was longer than the schedule (2.7 days from first to last attempt), so nothing got through. Choose the schedule from how long you promise to keep trying (Stripe's documentation says up to 3 days in live mode, as I know it), and tell receivers to replay from the API for anything longer.
- **The retry wave:** the 10,000 events arrived in one 10-second burst, so without jitter every retry arrived as the same burst again: 1,067 attempts in one second when the endpoint came back. That is the worst moment to hit a server that is just recovering. Jitter cut the peak to 106 (5-minute outage) and to 4–15 (long outages).
- **The price of jitter:** with random waits of 50–100%, some deliveries skipped past the recovery point and waited longer: for a 1-hour outage the median wait after recovery was 35 min with jitter vs 3 min without. Fixes are a cap on the longest wait, a **probe** that resumes all queued deliveries quickly once one attempt succeeds (as the breaker in §8 does), or "full speed after a success".
- **What counts as a failure:** timeouts, connection errors, 5xx and 429 (respect `Retry-After`) retry. Most 4xx, such as 400, 401, 404 and 410, mean the request will never work, so they are retried more slowly or not at all, depending on the product's choice. Redirects are not followed (§12).

## 10. Deep dive: ordering and duplicates
> **In one line:** with retries and parallel sends, events arrive out of order and sometimes twice; the cure is on the receiver's side: versions, idempotency, or fetching the latest state.
>
> **Picture:** postcards from a holiday arriving in the wrong order: you only know which is the latest by the date written on them.

```java
import java.util.*;

public class Ordering {                                                         // created -> paid -> refunded for 10,000 payments: what the receiver ends up believing
    record Ev(int obj, int seq, long sentAt) {}
    public static void main(String[] a) {
        String[] status = {"created", "paid", "refunded"};
        System.out.println("10,000 payments, each with 3 events 0-3 s apart. A delivery takes 50-2,000 ms; 10% of attempts fail and are retried 30 s later.\n");
        System.out.println("strategy                          wrong final state   any out-of-order arrival   API calls   p99 delay of the last event");
        for (String strat : List.of("parallel, last arrival wins", "parallel, ignore older seq", "one at a time per payment", "thin event, receiver fetches")) {
            Random r = new Random(11); int n = 10_000, wrong = 0, ooo = 0; long apiCalls = 0; List<Long> lastDelay = new ArrayList<>();
            for (int o = 0; o < n; o++) {
                long[] born = new long[3]; born[0] = r.nextInt(60_000); for (int s = 1; s < 3; s++) born[s] = born[s - 1] + r.nextInt(3_001);
                long[] arrive = new long[3]; long prevDone = 0;
                for (int s = 0; s < 3; s++) {
                    long t = strat.startsWith("one at a time") ? Math.max(born[s], prevDone) : born[s];   // serial: wait for the previous event's success
                    while (true) { long took = 50 + r.nextInt(1_951); if (r.nextDouble() < 0.10) t += took + 30_000; else { t += took; break; } }
                    arrive[s] = t; prevDone = t;
                }
                Integer[] order = {0, 1, 2}; Arrays.sort(order, Comparator.comparingLong(s -> arrive[s]));
                if (order[0] != 0 || order[1] != 1) ooo++;
                int belief;
                switch (strat) {
                    case "parallel, last arrival wins" -> belief = order[2];
                    case "parallel, ignore older seq" -> { int best = -1; for (int s : order) best = Math.max(best, s); belief = best; }
                    case "one at a time per payment" -> belief = order[2];
                    default -> { apiCalls += 3; long lastFetch = arrive[order[2]]; int st = 0; for (int s = 0; s < 3; s++) if (born[s] <= lastFetch) st = s; belief = st; }   // fetch returns the state at fetch time
                }
                if (belief != 2) wrong++;
                lastDelay.add(arrive[2] - born[2]);
            }
            Collections.sort(lastDelay);
            System.out.printf("%-33s %,8d (%4.1f%%)   %,8d (%4.1f%%)        %,8d    %5.1f s%n", strat, wrong, 100.0 * wrong / n, ooo, 100.0 * ooo / n, apiCalls, lastDelay.get((int) (0.99 * n)) / 1000.0);
        }
        System.out.println("\nfinal state means what the receiver believes after all deliveries; the true final state is \"" + status[2] + "\"");
    }
}
```

Real output (JDK 21):

```text
10,000 payments, each with 3 events 0-3 s apart. A delivery takes 50-2,000 ms; 10% of attempts fail and are retried 30 s later.

strategy                          wrong final state   any out-of-order arrival   API calls   p99 delay of the last event
parallel, last arrival wins          2,498 (25.0%)      3,442 (34.4%)               0     61.9 s
parallel, ignore older seq               0 ( 0.0%)      3,442 (34.4%)               0     61.9 s
one at a time per payment                0 ( 0.0%)          0 ( 0.0%)               0     89.7 s
thin event, receiver fetches             0 ( 0.0%)      3,442 (34.4%)          30,000     61.9 s

final state means what the receiver believes after all deliveries; the true final state is "refunded"
```

**What the simulation shows:**
- With parallel delivery and retries, **34% of payments saw an event arrive out of order**. A receiver that just stores "the status in the last event that arrived" ended up wrong for **25%** of them, for example thinking a refunded payment is only "paid".
- **Versions fix the state:** sending a per-object `seq` (or `updated_at`) and ignoring anything older gave 0 wrong final states with no extra cost. Receivers must store the version they applied.
- **One at a time per object** (don't send event 2 until event 1 succeeded) also gives 0 wrong, with no out-of-order arrivals. The cost is latency: the last event's p99 rose from 61.9 s to 89.7 s, because one failed attempt delays everything behind it. It also needs a per-object queue, which is heavy at scale. Some providers offer ordering per key or per partition only (as I know it).
- **Thin events** ("payment pi_1 changed, fetch it") always give the right final state, but cost an API call per event: 30,000 here. That is load on our API, rate limits for the customer, and a read-after-write race if our API reads from a lagging replica.
- **Duplicates:** at-least-once means an event can arrive twice (for example, the receiver processed it but its 200 was lost). Receivers de-duplicate on the event id (`Webhook-Id`) with a unique key or a processed-events table, the same idea as an idempotency key (backend [Day 20](../backend/day-20-microservices-messaging.md), HLD [Day 17](day-17-payment-system.md)).

## 11. Deep dive: the dispatcher waits; use virtual threads (timed)
> **In one line:** sending a webhook is almost all waiting, so the number of things in flight, not CPU, limits throughput; virtual threads make thousands of concurrent waits cheap, but you still cap per endpoint.
>
> **Picture:** a courier who spends 99% of the day waiting at doors: send more couriers, not faster ones.

```java
import java.util.*;
import java.util.concurrent.*;

public class Dispatch {                                                         // a dispatcher's workers mostly wait on the network: platform thread pools vs virtual threads (times vary by run)
    static final int N = 4_000; static final long WAIT_MS = 50;                // 4,000 deliveries, each "waits" 50 ms for the endpoint (Thread.sleep stands in for the HTTP call)
    static long run(ExecutorService ex, Semaphore cap) throws Exception {
        long t = System.nanoTime(); List<Future<?>> fs = new ArrayList<>(N);
        for (int i = 0; i < N; i++) fs.add(ex.submit(() -> {
            try { if (cap != null) cap.acquire(); try { Thread.sleep(WAIT_MS); } finally { if (cap != null) cap.release(); } } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        for (Future<?> f : fs) f.get();
        ex.shutdown(); return (System.nanoTime() - t) / 1_000_000;
    }
    public static void main(String[] a) throws Exception {
        run(Executors.newVirtualThreadPerTaskExecutor(), null);                // warm-up
        System.out.println("4,000 deliveries, each waiting 50 ms on the network (simulated with sleep); ideal with unlimited parallelism: about 50 ms\n");
        System.out.printf("%-42s %,7d ms  (ideal %,d)%n", "fixed pool, 50 platform threads", run(Executors.newFixedThreadPool(50), null), N / 50 * WAIT_MS);
        System.out.printf("%-42s %,7d ms  (ideal %,d)%n", "fixed pool, 400 platform threads", run(Executors.newFixedThreadPool(400), null), N / 400 * WAIT_MS);
        System.out.printf("%-42s %,7d ms  (ideal %,d)%n", "virtual thread per delivery, cap 500", run(Executors.newVirtualThreadPerTaskExecutor(), new Semaphore(500)), N / 500 * WAIT_MS);
        System.out.printf("%-42s %,7d ms  (ideal %,d)%n", "virtual thread per delivery, no cap", run(Executors.newVirtualThreadPerTaskExecutor(), null), WAIT_MS);
    }
}
```

Real output (JDK 21):

```text
4,000 deliveries, each waiting 50 ms on the network (simulated with sleep); ideal with unlimited parallelism: about 50 ms

fixed pool, 50 platform threads              4,017 ms  (ideal 4,000)
fixed pool, 400 platform threads               551 ms  (ideal 500)
virtual thread per delivery, cap 500           411 ms  (ideal 400)
virtual thread per delivery, no cap             55 ms  (ideal 50)
```

| Setup (4,000 deliveries × 50 ms wait) | Wall time over 8 runs | Ideal |
|---|---|---|
| 50 platform threads | 4,010–4,025 ms | 4,000 ms |
| 400 platform threads | 527–551 ms | 500 ms |
| virtual threads, semaphore cap 500 | 406–411 ms | 400 ms |
| virtual threads, no cap | 54–56 ms | 50 ms |

- **Concurrency decides throughput:** 50 threads can do only 50 × 20 = 1,000 deliveries a second at 50 ms each. That is Little's law again (§4).
- **Virtual threads** reached 4,000 concurrent waits in about 55 ms of wall time. A platform thread costs about 1 MB of stack and an OS thread, so 10,000 of them is costly. Virtual threads park on blocking I/O and cost little (as I know it; memory wasn't measured here). `Thread.sleep` stands in for the network, so real HTTP adds connection and TLS costs.
- **Caps still matter:** the cap of 500 behaved exactly like a pool of 500. In production the caps are per endpoint (§8), plus a global cap per dispatcher node to protect its memory and sockets.
- **HTTP client:** use one shared `java.net.http.HttpClient` with a connect timeout and a per-request timeout (backend Day 41). Reuse connections to busy endpoints, and limit connections per host.

## 12. Security: signatures, SSRF and secrets (as I know them; signing was run on Day 43)
> **In one line:** sign every request, never let a customer's URL reach our private network, and keep secrets encrypted and rotatable.
>
> **Picture:** sealed envelopes, and a post office that refuses to deliver to its own vault.

- **Signatures:** HMAC-SHA256 over `id.timestamp.body` with the endpoint's secret. During rotation, send two signatures (old and new). Receivers verify over the raw bytes with a 5-minute window and a replay store, all of which was run in backend Day 43 §5.
- **SSRF:** a customer can register `http://169.254.169.254/...` (cloud metadata), `http://localhost:8080/admin` or a DNS name that resolves to `10.x.x.x`. Defences:
  - Send all webhooks through an **egress proxy** in an isolated network.
  - Resolve DNS **once** and connect to that IP, blocking private, loopback, link-local and metadata ranges (IPv4 and IPv6). This also defeats DNS rebinding.
  - Don't follow redirects, allow only ports 80 and 443 (or only 443), and require HTTPS in production.
- **Mutual trust:** some providers publish their sending IP ranges so receivers can allow-list them; that is weaker than signatures but is often asked for.
- **Secrets:** store endpoint secrets encrypted (envelope encryption, Day 43 §7), show them once, allow rotation with overlap, and never log them or full payloads that contain personal data.
- **Payload hygiene:** size limits (e.g. 256 KB); thin events for sensitive objects; per-customer data residency (deliver from the region where the data lives).

## 13. Caching
> **In one line:** cache what every event reads (subscriptions, endpoint config, DNS) and nothing that must be fresh (delivery state).
>
> **Picture:** the sorting office keeps the address book on the desk, not in the basement.

- **Subscription index** `(account, eventType) → endpoints` in memory on fan-out nodes, refreshed on change events from the endpoints table. A stale entry for a few seconds is acceptable; make "disable endpoint" take effect quickly by also checking status at dispatch.
- **Endpoint config and secrets** cached on dispatchers, with a short TTL and invalidation on rotation. The old secret overlaps anyway.
- **DNS:** cache resolved IPs briefly, but re-check them against the private-range block list on every connect.
- **Payloads:** recent events in a hot cache so retries don't hit the blob store; older ones fetched on demand.

## 14. Failures
> **In one line:** every component can fail; design so that the result is a delay or a duplicate, never a lost event.
>
> **Picture:** if a van breaks down, the letters wait in the depot; they don't vanish.

| Failure | What happens | Design response |
|---|---|---|
| Producer crashes after the DB commit | event in the outbox, not yet published | the relay publishes it later (no loss) |
| Fan-out crashes mid-event | some deliveries written, others not | idempotent fan-out keyed by `(eventId, endpointId)`; replay from the log offset |
| Dispatcher crashes mid-request | receiver may have processed it, no result recorded | the delivery's lease expires and it is retried: a **duplicate**, which receivers handle by event id |
| Receiver returns 200 but its work fails | we consider it delivered | receivers should ack after storing durably; offer manual replay |
| An endpoint down for 5 days | retries exhausted, dead letters | auto-disable after N days of failures, email the owner, keep a replay window |
| A customer's endpoint is slow (10 s) | workers held | per-endpoint cap + breaker (§8), short timeouts |
| A whole region's dispatchers down | backlog grows | queues and delivery state are durable; other regions or a restart drain it; alert on age of oldest due delivery |
| Retry storm after a big outage | a burst against recovering receivers and our own fleet | jitter, per-endpoint caps, a global rate limit, priority for fresh events over backlog |
| Bug sends wrong payloads | customers process bad data | versioned event schemas, canary by account, a kill switch per event type |

**Metrics:** deliveries per second, success rate per endpoint and overall, p50 and p99 time from event to delivery, age of the oldest due delivery, in-flight count, breaker-open endpoints, dead letters per hour, auto-disables.

## 15. Java built-ins used today, explained
> **In one line:** the APIs in today's simulations.
>
> **Picture:** the sorting office's machines.

| Built-in | What it does here |
|---|---|
| `PriorityQueue<Ev>` with `Comparator.comparingLong(...).thenComparingInt(...)` | the event queue of a discrete-event simulation, with ties broken deterministically |
| `record Ev(long t, int kind, int id)` | a small immutable event |
| `ArrayDeque` | FIFO queues (shared and per endpoint) |
| `Random(seed)` | repeatable simulated latencies and failures |
| `TreeMap.merge(key, 1, Integer::sum)` | counting attempts per second |
| `Collections.sort` + index `ceil(p × n) − 1` | nearest-rank percentiles |
| `Executors.newFixedThreadPool(n)` | a pool of n platform threads |
| `Executors.newVirtualThreadPerTaskExecutor()` | one virtual thread per task (JDK 21) |
| `Semaphore(n)` with `acquire`/`release` in `try/finally` | caps concurrency for virtual threads |
| `Future.get()` | waits for every task to finish |
| `System.nanoTime()` | wall-clock timing for `Dispatch` |
| `HttpClient` (not run here; Day 41) | the real sender, with connect and request timeouts |

## 16. Common mistakes
> **In one line:** the ways webhook systems hurt their own users.
>
> **Picture:** a post office whose vans all wait at one closed shop.

1. **One shared queue or worker pool for all endpoints** (head-of-line blocking, §8).
2. **Long or no timeouts,** so a few hanging endpoints decide your fleet size (§4).
3. **Retrying immediately and forever,** or on a fixed short interval that misses every outage longer than minutes (§9).
4. **No jitter,** so a backlog returns as one wave the moment a receiver recovers.
5. **Promising order** that retries and parallelism can't keep, instead of giving receivers versions (§10).
6. **No event id, or a new id per attempt,** so receivers can't de-duplicate.
7. **Publishing events outside the business transaction** (lost or phantom events) instead of an outbox.
8. **Signing a parsed-and-reserialised body,** or leaving the timestamp out of the signature.
9. **Calling customer URLs from inside the private network** without SSRF defences.
10. **Following redirects** (an SSRF and a loop risk).
11. **Storing full payloads per delivery** instead of once per event.
12. **No delivery log or replay,** so every failure becomes a support ticket.
13. **Never disabling dead endpoints,** wasting attempts for months, or disabling silently.

## 17. Every-corner checklist
> **In one line:** tick these before calling the design done.
>
> **Picture:** the sorting office's opening checklist.

- [ ] Events come from an outbox in the same transaction as the change.
- [ ] Each delivery has a stable event id; attempts are logged with code, latency and error.
- [ ] Per-endpoint queues or caps, a breaker, and short connect and read timeouts.
- [ ] Exponential backoff with jitter, a stated retry window (about 3 days), dead letters and replay.
- [ ] 429 and `Retry-After` respected; 410 and repeated 4xx handled on purpose.
- [ ] Ordering: per-object `seq` or `updated_at` in every payload; docs tell receivers to ignore older ones.
- [ ] Signatures over `id.timestamp.raw body`, two during rotation, a receiver library or docs with examples.
- [ ] Egress proxy, private IP blocking after DNS resolution, no redirects, HTTPS only.
- [ ] Secrets encrypted, rotatable, never logged; payload size limits; personal data minimised.
- [ ] Fairness across customers; replays and backfills on a lower-priority lane.
- [ ] Metrics: event-to-delivery latency, oldest due delivery, success rate, breaker states, dead letters.
- [ ] Auto-disable with notice, and a test-event button.

## 18. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **What delivery guarantee do webhooks give?** At-least-once: we retry until a 2xx or the retry window ends. Duplicates are possible, so receivers de-duplicate by event id. Exactly-once isn't possible over HTTP without the receiver's help.
2. **How do you stop one slow customer from delaying everyone?** Per-endpoint queues with a cap in flight, short timeouts and a circuit breaker. In §8 healthy endpoints went from 100 s median to 0.25 s.
3. **What retry schedule?** Exponential backoff with jitter, from seconds or a minute up to hours, for about 3 days, then dead-letter and notify. Fixed retries lost everything in outages over 9 minutes in §9.
4. **Why jitter?** Without it, a burst returns as a burst: 1,067 attempts in one second in §9. Jitter spread it to 4–106, at the cost of later deliveries unless a successful probe speeds the rest up.
5. **Are webhooks ordered?** Not in general: retries and parallel sends reorder them (34% of objects in §10). Include a per-object version; receivers ignore older versions, or fetch the latest state.
6. **How does a receiver verify a webhook?** HMAC-SHA256 over id, timestamp and raw body with the shared secret; a time window; constant-time comparison; a replay store (Day 43).
7. **How do you prevent SSRF?** An egress proxy, resolving DNS and blocking private, loopback, link-local and metadata IPs, no redirects, HTTPS only.
8. **How many workers do you need?** Little's law: rate × time per request. At 37,037/s and 0.3 s that is about 11,000 in flight, and hanging endpoints add a lot more unless timeouts and caps limit them.
9. **Fat or thin events?** Fat is simpler for receivers and has no extra API calls. Thin always gives fresh state and leaks less data, but costs an API call per event (30,000 in §10).
10. **What happens if the dispatcher crashes after sending?** The delivery isn't marked done, its lease expires, and it is sent again: a duplicate. That is why the event id and receiver idempotency matter.
11. **How do you let customers recover from their own outage?** A delivery log, retry-one and replay-since-time APIs, rate-limited and on a low-priority lane.
12. **When do you disable an endpoint?** After continuous failures for days (for example, the whole retry window), with an email and a dashboard banner, never silently.

## 19. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the on-call phone ringing at 3 a.m.

1. **One big customer's endpoint starts timing out and all customers' webhooks are delayed by minutes.** Head-of-line blocking. Short term: lower that endpoint's cap and open its breaker. Long term: per-endpoint queues and caps (§8).
2. **After a 2-hour outage at a customer, their servers fall over again the moment they come back.** Retries arrived as a wave. Add jitter, cap per-endpoint concurrency, and ramp up after recovery (slow start).
3. **A customer says they received "payment.succeeded" after "refund.created" and marked a refunded order as paid.** There is no ordering guarantee. Point them to `seq` or `updated_at` and to fetching the object; consider per-object ordering for that event family.
4. **Security finds a webhook URL pointing at `169.254.169.254`.** SSRF. Route through an egress proxy, block private and metadata ranges after DNS resolution, and audit existing endpoints.
5. **Customers report duplicate orders from duplicate webhooks.** At-least-once is working as designed. Document the event id as the idempotency key; check that we reuse the same id on retries.
6. **Storage costs double in a quarter.** Payloads are stored per delivery and attempt rows keep full response bodies. Store payloads once per event, truncate responses, and set TTLs per partition.
7. **A region outage leaves 40 million deliveries due.** Drain with priority for fresh events, a global rate limit, and per-endpoint caps. Watch "oldest due delivery" and tell customers the expected delay.
8. **A customer rotates the secret and their verification fails for an hour.** The old secret was revoked at once. Overlap the two secrets (send both signatures) for a stated period.

## 20. Practice tasks
> **In one line:** do the practice set: estimates, designs and code.
>
> **Picture:** the post office's training day.

**Practice:** [Day 40 practice problems](day-40-practice-problems.md):
- 3 estimates: the dispatcher fleet size, the size of the retry wave, storage with TTLs.
- 3 design questions with model answers: an internal event bus for 2,000 microservices, GitHub-style webhooks with manual redelivery, and per-key ordering as a paid feature.
- 6 Java problems: a backoff schedule with jitter bounds, a per-endpoint dispatcher with caps, a circuit breaker state machine, a receiver that applies versions and de-duplicates, an SSRF URL checker, and an auto-disable rule.

## 21. Quick revision
> **In one line:** the card to read before the interview.
>
> **Picture:** a sticky note on the sorting-office wall.

- Outbox → log → fan-out → per-endpoint queues → dispatchers → endpoints; results feed logs, retries, breakers, dead letters.
- At-least-once with a stable event id; receivers de-duplicate.
- Isolation: per-endpoint cap + short timeout + breaker (shared queue: 100 s median for the healthy; isolated: 0.25 s).
- Retries: exponential + jitter for about 3 days; fixed retries miss long outages; no jitter = a wave.
- Ordering: not promised; send `seq`, receivers ignore older, or fetch the latest.
- Security: HMAC over id.timestamp.raw body, secret rotation with overlap, egress proxy against SSRF.
- Capacity is concurrency: Little's law; virtual threads for the waiting, caps for safety.
