# System Design Master Sheet: the whole track on one page (Days 1–19)

**Goal:** revise every system design day in one sitting: the interview method, the numbers, the building blocks, the ten classic designs, the patterns they share, and the traps interviewers love. Each section points to the day note that explains and proves it. Use it the night before an interview, or as the daily page in the [10-day revision plan](system-design-revision-plan-10-days.md).

**How this page was checked:** the program was run with JDK 21 and its output is shown. Every number here is copied from a day note's quick revision, and those notes were checked against the official sources they name. Numbers marked *(assumption)* are practice inputs, not facts about any company.

## 1. How to use this page
> **In one line:** read one section, close the page, say its points out loud, then open the linked day only for what you couldn't explain.
>
> **Picture:** a map of a city you've already walked through: it reminds you where every street goes, without walking it again.

| Area | Sections here | Day notes | Test yourself |
|---|---|---|---|
| Method and estimation | 2, 3 | [1](../day-01-interview-approach-and-estimation.md) | [Quiz 1](quiz-01.md) Part A |
| Scaling, caching, databases, consistency | 4 | [2](../day-02-scalability-basics.md), [3](../day-03-caching.md), [4](../day-04-databases-at-scale.md), [5](../day-05-cap-pacelc-consistency.md) | [Quiz 1](quiz-01.md) |
| Queues, rate limits, APIs, reliability | 4 | [6](../day-06-message-queues-event-driven.md), [7](../day-07-rate-limiting.md), [8](../day-08-api-design-gateway-auth.md), [9](../day-09-observability-reliability.md) | [Quiz 2](quiz-02.md) |
| Classic designs, first five | 5, 6 | [10](../day-10-url-shortener.md), [11](../day-11-rate-limiter-service.md), [12](../day-12-chat-app.md), [13](../day-13-news-feed.md), [14](../day-14-notification-system.md) | [Quiz 3](quiz-03.md) |
| Classic designs, second five | 5, 6 | [15](../day-15-file-storage.md), [16](../day-16-ride-sharing.md), [17](../day-17-payment-system.md), [18](../day-18-search-autocomplete.md), [19](../day-19-distributed-job-scheduler.md) | [Quiz 4](quiz-04.md) |
| New problems under time pressure | 7 | all | [Mock 1](mock-01.md) crawler, [Mock 2](mock-02.md) video, [Mock 3](mock-03.md) tickets, [Mock 4](mock-04.md) monitoring |

Revision tools: the [scenario bank](system-design-scenarios.md), [flashcards](flashcards.md) and [weak spots](weak-spots.md).

## 2. The interview method
> **In one line:** requirements, estimates, API, data model, high-level design, deep dives, wrap-up, while talking, checking in and watching the clock.
>
> **Picture:** an architect's first meeting: ask what the family needs, measure the plot, sketch the rooms, then detail the kitchen they care about most.

| Step | Minutes | What you say or draw |
|---|---|---|
| Requirements | 5 | Functional = verbs users do. Non-functional = adjectives (fast, available, durable, consistent). Say what is out of scope. |
| Estimates | 5 | Reads/s and writes/s separately, peak, storage, bandwidth. End each number with what it decides. |
| API | 3–5 | Nouns and methods, idempotency keys on unsafe calls, cursor paging. |
| Data model | 3–5 | Main tables or key-value shapes, the access pattern each one serves, the partition key. |
| High-level design | 10 | Boxes for clients, edge, services, stores, queues. Walk one request through. |
| Deep dives | 10–15 | The two hardest parts, chosen with the interviewer. Numbers and trade-offs. |
| Wrap-up | 3–5 | Bottlenecks, failure modes, what you would build next. |

**The trade-off sentence:** "I chose X, which gives us Y, and we pay Z." Use it every time you pick something.

## 3. The numbers to know
> **In one line:** a day is about 100,000 seconds, a million a day is about 12 a second, memory is 100 ns, a datacenter round trip is half a millisecond, and crossing an ocean is 150 ms.
>
> **Picture:** the conversion table taped inside a cook's cupboard door.

- **Time:** 1 day = 86,400 s ≈ 10^5 s; 1 million a day ≈ 12/s; 30 days ≈ 2.6 million s.
- **Units:** each step ×1,000 (KB, MB, GB, TB, PB, EB); bits = bytes × 8.
- **Latency:** memory 100 ns · SSD random read 150 µs · datacenter round trip 0.5 ms · disk seek 10 ms · cross-ocean 150 ms.
- **Formulas:** QPS = DAU × actions ÷ 86,400; peak = 2–3 × average (more for events); storage = items/day × size × days × copies; servers = ceil(peak ÷ (capacity × 0.6–0.7)) + 1; in-flight = rate × time (Little's law).
- **Availability:** 99.9% = 43.2 minutes down per 30 days; 99.99% = 4.3 minutes; dependencies in series multiply.
- **Tail:** a request touching N servers is slow with probability 1 − (1 − p)^N; 1% slow servers at N = 100 gives 63%.
- **Codes and collisions:** 62^7 = 3.52 trillion; random codes collide about n² ÷ 2N times.

This program reproduces the core formulas so you can change one input and see what moves:

```java
public class Napkin {                                                           // the formulas from Day 1 and Day 9
    public static void main(String[] args) {                                    // each line is one rule
        double dau = 10e6, actions = 20;                                        // (assumption) users and actions per day
        double qps = dau * actions / 86_400;                                    // average requests per second
        System.out.printf("QPS: %,.0f average, %,.0f at 3x peak%n", qps, qps * 3); // peak factor
        double perServer = 2_000;                                               // (assumption) requests/s one server handles
        System.out.printf("servers: %d (at 60%% use, +1 spare)%n", (int) Math.ceil(qps * 3 / (perServer * 0.6)) + 1); // headroom
        System.out.printf("in flight at 200 ms each: %,.0f requests%n", qps * 3 * 0.2); // Little's law
        System.out.printf("99.9%% allows %.1f min down per 30 days%n", 30 * 24 * 60 * 0.001); // error budget
        System.out.printf("fan-out to 100 servers, 1%% slow each: %.0f%% of requests slow%n", 100 * (1 - Math.pow(0.99, 100))); // tail at scale
        System.out.printf("7 base62 chars: %.2e codes%n", Math.pow(62, 7));     // code space
    }                                                                           // end main
}                                                                               // end class
```

```text
QPS: 2,315 average, 6,944 at 3x peak
servers: 7 (at 60% use, +1 spare)
in flight at 200 ms each: 1,389 requests
99.9% allows 43.2 min down per 30 days
fan-out to 100 servers, 1% slow each: 63% of requests slow
7 base62 chars: 3.52e+12 codes
```

## 4. The building blocks (Days 2–9)
> **In one line:** stateless servers behind load balancers, caches in front of databases, replication for reads and availability, sharding for writes and size, queues for decoupling, limits for protection, and timeouts, retries and breakers for survival.
>
> **Picture:** a kitchen's stations: each one does one job well, and the head chef's skill is knowing which ones a dish needs.

| Block | Remember | Trap |
|---|---|---|
| Scaling ([Day 2](../day-02-scalability-basics.md)) | Scale out needs stateless servers; least connections or two choices handle uneven servers; consistent hashing moves ~1/(N+1) of keys | `hash mod N` moves almost all keys; sticky sessions as a design |
| Caching ([Day 3](../day-03-caching.md)) | Cache-aside with TTL and delete-on-write; 90% → 99% hit ratio = 10× less DB load; single flight and jitter stop stampedes | Write-back can lose data; cold caches; keys missing a dimension |
| Databases ([Day 4](../day-04-databases-at-scale.md)) | Replicate for reads and failover, shard for writes; shard key with high cardinality, even, immutable; fencing on failover | Read-your-writes broken by lag; cross-shard transactions |
| Consistency ([Day 5](../day-05-cap-pacelc-consistency.md)) | CAP = during a partition choose C or A; PACELC adds latency vs consistency always; R + W > N overlaps; 2f + 1 nodes for f failures | "Pick 2 of 3"; last-write-wins with skewed clocks |
| Queues ([Day 6](../day-06-message-queues-event-driven.md)) | Order per partition; at-least-once + idempotency; outbox for "DB write + event"; bounded retries then a DLQ | Retrying poison forever on an ordered partition |
| Rate limiting ([Day 7](../day-07-rate-limiting.md)) | Token bucket (burst + rate); atomic scripts; 429 + `Retry-After`; fail open with a local fallback, closed for security | Read-then-write let 16 through a limit of 10 |
| APIs ([Day 8](../day-08-api-design-gateway-auth.md)) | Idempotency keys; cursor paging; additive changes; gateway without business logic; check every object's owner | Offset paging repeats items; JWTs that can't be revoked |
| Reliability ([Day 9](../day-09-observability-reliability.md)) | Percentiles not averages; burn-rate alerts; timeouts from p99.9; one retry layer with a budget; breakers, bulkheads, hedging | Retries at every layer (27× load); averaging p99s |

## 5. The ten classic designs at a glance
> **In one line:** each design is one or two hard problems wrapped in ordinary plumbing; know the hard part, its number, and the trap.
>
> **Picture:** ten famous chess openings: you don't memorise every move, you remember the idea and the one blunder each invites.

| Day | Design | Key numbers (from the note) | The hard part and its answer | The trap |
|---|---|---|---|---|
| [10](../day-10-url-shortener.md) | URL shortener | ~39 writes/s, ~3,900 redirects/s; 7 base62 chars | Unique short codes: counter ranges + base62 + reversible scramble; cached redirects | 301 is cached by browsers (3 of 15 clicks counted) |
| [11](../day-11-rate-limiter-service.md) | Rate limiter service | 2 million updates/s → ~40 Redis primaries (2 with leases) | Two stages: local bucket + global service; hot tenants split into sub-keys (5.42× → 1.47×) | Limiter outage becoming an API outage |
| [12](../day-12-chat-app.md) | Chat app | 231,481 msgs/s; 150 million connections on ~300 gateways | Per-conversation sequence from one owner; store before ✓; client message ids; per-device cursors | Ordering by phone clocks |
| [13](../day-13-news-feed.md) | News feed | 347,222 fan-out inserts/s; feed cache 4.8 TB | Hybrid fan-out: push for most, pull for celebrities; capped id lists (800); ranked snapshot paging | Pushing celebrity posts (up to 5 min delay) |
| [14](../day-14-notification-system.md) | Notification system | 57,870/s peak; campaign 27,778/s → 5,556/s spread | Router order (security, suppression, opt-out, quiet hours, caps); priority lanes | One queue: a code waits 95 s behind a campaign |
| [15](../day-15-file-storage.md) | File storage and sync | 400 TB/day; 12 EB vs 6 EB with RS(6,3) | 4 MB SHA-256 blocks, upload missing only; journal + cursors; base-revision compare-and-set | Overwriting concurrent edits instead of conflicted copies |
| [16](../day-16-ride-sharing.md) | Ride sharing | 375,000 location updates/s; 868 requests/s | In-memory cells/H3 rings; ETA ranking; one offer at a time + compare-and-set assignment | Two trips for one driver; straight-line distance |
| [17](../day-17-payment-system.md) | Payment system | 579/s avg, 5,787/s peak; 0.01% wrong = $200,000/day | Idempotency keys, "processing" for unknown outcomes, double-entry ledger, daily reconciliation | Marking timeouts as failed; floats for money |
| [18](../day-18-search-autocomplete.md) | Search autocomplete | 138,889/s peak; index ≤ 14 GB | Trie with top-k per node, snapshots + trending layer, debounce and client cache | A database query per keystroke |
| [19](../day-19-distributed-job-scheduler.md) | Distributed job scheduler | 8,102 runs/s; 2.9 million due at second 0 without jitter | `next_run_at` in the job's zone; leases + fencing tokens; run key (job, scheduled time) | Everything at 00:00; overlap policy not chosen |

## 6. The patterns that keep coming back
> **In one line:** about ten moves solve most of the hard parts: idempotency keys, one owner per sequence, compare-and-set, the outbox, leases with fencing, push vs pull fan-out, splitting hot keys, async counters, priority lanes, and jitter.
>
> **Picture:** a carpenter's few favourite joints, used again and again in very different furniture.

| Pattern | What it solves | Seen in |
|---|---|---|
| Idempotency key + stored response | Retries and double taps doing things twice | Shortener create, notifications, payments, chat (client message id), scheduler (run key) |
| One owner assigns a sequence | A single agreed order | Chat (per conversation), file sync (per namespace journal), Kafka (per partition) |
| Compare-and-set / conditional write | Races: double booking, lost updates | Ride dispatch, file conflicts, ticket holds, trip states |
| Outbox | "Write the DB and publish an event" without losing either | Payments, notifications, any service emitting events |
| Lease + fencing token | A frozen worker waking up and doing damage | Scheduler workers, shard owners, leader failover |
| Push vs pull (and hybrid) | Fan-out cost vs read cost | News feed, notifications, presence |
| Split hot keys | One key overloading one shard | Rate limiter tenants, viral links, like counters |
| Async, batched counters | Write storms on counts | Shortener analytics, likes, view counts |
| Separate priority lanes | Bulk work delaying urgent work | Notifications, transcoding (low rungs first), schedulers |
| Jitter and back-off | Synchronised spikes and retry storms | Scheduler, retries, cache TTLs, campaigns |
| Snapshot + small live layer | Fast reads of data rebuilt slowly | Autocomplete, ranked feeds, rate-limit rules |

## 7. What the mocks add
> **In one line:** four problems the notes never covered, each solved with the same blocks: per-host politeness for a crawler, chunked transcoding and adaptive bitrate for video, conditional holds and a waiting room for tickets, and cardinality limits and `for` clauses for monitoring.
>
> **Picture:** a cook given a mystery box: new ingredients, the same techniques.

- **[Web crawler](mock-01.md):** per-host queues + a heap of ready times (9 s → 5 s in the example); robots.txt longest match, allow on ties, 5xx = disallow, cache ≤ 24 h (RFC 9309); Bloom filter of 12 GB for 10 billion URLs at 1%.
- **[Video streaming](mock-02.md):** upload straight to storage, chunk × rung parallel encoding (540 min → 162 s), 6-second segments (Apple HLS), CDN + request coalescing, adaptive bitrate (stalls 57.9 s → 5.4 s).
- **[Ticket booking](mock-03.md):** conditional writes for holds and sales, expiry in the condition, authorise → sell → capture, waiting room admitting by checkout capacity (83/s), honest sold-out messages.
- **[Metrics and monitoring](mock-04.md):** series = product of label values (400,000 → 400 billion with `user_id`), 1–2 bytes per sample, two-hour blocks with a WAL, rollups keep sum and count, `for` + `keep_firing_for` (4 pages → 1).

## 8. The traps that cost the most
> **In one line:** most failed answers jump to boxes without numbers, trust clocks, retry without idempotency, push everything to everyone, or put one queue in front of everything.
>
> **Picture:** the potholes on a road you drive every day: you know exactly where they are, so you steer round them.

1. **Designing before asking:** no requirements, no numbers, so no reason for any box.
2. **Averages instead of percentiles,** and averaging p99s across servers.
3. **Clocks for ordering:** phone timestamps in chat, last-write-wins across regions.
4. **Retries without idempotency:** double charges, duplicate messages, duplicate jobs.
5. **Check-then-write in app code:** double bookings, two trips per driver, limits exceeded.
6. **Fan-out on write for celebrities,** or fan-out on read for everyone.
7. **One shared queue or pool** for urgent and bulk work.
8. **No jitter:** everything at 00:00, synchronised retries, caches expiring together.
9. **Cache as the source of truth** for money, seats or uniqueness.
10. **Ignoring failure:** no timeouts, no fallback, monitoring that dies with the system.
11. **Unbounded things:** queues, retries, labels, URL frontiers, hold counts.
12. **Floats for money,** and balances updated in place without a ledger.

## 9. Every-corner checklist (before you say "done")
> **In one line:** run down this list in the wrap-up; each line is a question an interviewer may ask next.
>
> **Picture:** a pilot's walk round the plane before take-off.

- [ ] Requirements written, with what is out of scope?
- [ ] Reads/s, writes/s, peak, storage and bandwidth, each with what it decides?
- [ ] API with idempotency on unsafe calls and cursor paging?
- [ ] Data model, partition key and hot keys?
- [ ] Which data must be strongly consistent, and which may be stale?
- [ ] Caches: what, where, TTL, invalidation, stampede protection?
- [ ] Queues: delivery guarantee, ordering key, retries, DLQ, consumer idempotency?
- [ ] Concurrency: compare-and-set, leases, fencing?
- [ ] Failure of each box: what users see, how it recovers?
- [ ] Multi-region: where writes go, what happens on failover?
- [ ] Abuse and limits: rate limits, quotas, bots?
- [ ] Observability: SLIs, SLOs, burn-rate alerts, dashboards?
- [ ] Cost: the biggest line item, and how to cut it?
- [ ] Rollout: shadow mode, gradual enforcement, kill switch?

## 10. Interview questions with answers
> **In one line:** fifteen questions that come up in almost every round, each answered in two sentences.
>
> **Picture:** the flashcards in your pocket on the train to the interview.

1. **How do you start a design question?** Ask about users, features and scale, write functional and non-functional requirements, and say what is out of scope. Then estimate before drawing.
2. **When do you add a cache?** When reads repeat and can be a little stale. Use cache-aside with TTLs and delete on write, and protect the database from stampedes and cold starts.
3. **Replication or sharding?** Replication copies the same data for reads and availability. Sharding splits data when writes or size outgrow one machine. Big systems use both.
4. **How do you pick a shard key?** High cardinality, even traffic, present in the main queries, and never changing. Plan for hot keys separately.
5. **Explain CAP in one breath.** When the network splits, a system must either refuse some requests (consistency) or answer them with possibly stale data (availability). PACELC adds that even without a split you trade latency for consistency.
6. **What is exactly-once delivery?** In practice, at-least-once delivery plus idempotent processing, so duplicates have no effect.
7. **Why the outbox pattern?** Writing to the database and publishing an event are two systems. Writing the event row in the same transaction and relaying it later means nothing is lost; duplicates are handled by consumers.
8. **Token bucket vs fixed window?** A fixed window allows double bursts at the boundary. A token bucket allows a controlled burst and then a steady rate, with just two numbers per key.
9. **How do you make an API safe to retry?** Idempotency keys stored with the first response, a different-parameters check, and expiry.
10. **How do you order chat messages?** One owner per conversation assigns sequence numbers. Clients sort by them and use gaps to detect missing messages.
11. **Push or pull for a feed?** Push for most authors, pull for celebrities at read time, and skip inactive followers.
12. **How do you never double-charge?** Idempotency keys, "processing" for unknown outcomes resolved by status queries, a double-entry ledger, and daily reconciliation.
13. **How do you stop a scheduler running a job twice?** Leases with fencing tokens, plus a unique run key (job, scheduled time) as the idempotency key where effects happen.
14. **How do you keep tail latency down?** Timeouts from p99.9, hedged requests at about p95, fewer fan-out hops, bulkheads, and caching hot paths.
15. **What do you alert on?** User-facing symptoms against SLOs, with burn-rate alerts over two windows. Each page has an owner and a runbook.

## 11. Scenario questions
> **In one line:** for each "it broke" question, give the evidence, the cause, the fix and the prevention, in that order.
>
> **Picture:** a detective's notebook: clues first, then the suspect, then how to stop it happening again.

The [scenario bank](system-design-scenarios.md) has over 100 of these with model answers. Eight to rehearse first:

1. **Redirects slow down after a link goes viral:** one hot key on one cache shard → in-process cache or replicate the key.
2. **A celebrity's post reaches some followers minutes late:** push fan-out on a shared queue → pull celebrities at read time.
3. **Login codes arrive two minutes late during a campaign:** one shared queue → priority lanes.
4. **Two devices' edits to a file: one vanished:** last-write-wins → base revision compare-and-set and conflicted copies.
5. **A driver got two trips:** check-then-write → one offer at a time and compare-and-set assignment.
6. **A customer was charged twice:** retry with a new key after a timeout → same idempotency key or status query.
7. **Every job fires at 00:00 and the database falls over:** no jitter → stable hashed offsets.
8. **Monitoring went dark during the outage:** it ran on the same infrastructure → separate stack and a dead man's switch.

## 12. Practice tasks and quick revision
> **In one line:** five tasks that make you use the sheet, and a ten-line summary to reread before any interview.
>
> **Picture:** a musician's scales before a concert: a few minutes that keep the fingers honest.

**Practice tasks**
1. Change `Napkin` to 50 million DAU and 5 actions each. Predict the server count, then run it with `java Napkin.java`.
2. Pick any design from section 5 and draw it from memory in 10 minutes. Then compare it with the day note.
3. For each pattern in section 6, name one design not listed that uses it.
4. Take three traps from section 8 and find the matching scenarios in the [scenario bank](system-design-scenarios.md). Retell each in under a minute.
5. Do one mock a day for four days, then add every miss to the [weak spots](weak-spots.md) or [flashcards](flashcards.md).

**Quick revision**
- Requirements → estimates → API → data → design → deep dives → wrap-up.
- 1 day ≈ 10^5 s; 1M/day ≈ 12/s; memory 100 ns, DC round trip 0.5 ms, ocean 150 ms.
- Stateless servers, caches in front, replicas for reads, shards for writes, queues between stages.
- Consistency per feature: strong for money and uniqueness, eventual for counts and feeds, causal for chats.
- At-least-once + idempotency; outbox for events; DLQ after bounded retries.
- One owner per sequence; compare-and-set for races; leases + fencing for workers.
- Hybrid fan-out; split hot keys; async counters; priority lanes; jitter.
- Percentiles, SLOs and burn rates; timeouts, one retry layer, breakers, bulkheads.
- Payments: idempotency, "processing", double-entry, reconciliation, integer money.
- Close every answer with bottlenecks, failures and next steps.
