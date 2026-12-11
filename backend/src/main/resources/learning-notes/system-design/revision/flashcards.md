# System Design Flashcards (cumulative)

**How to use:** read the question, say your answer out loud (or write it), then open the answer. Mark the ones you missed and come back to them tomorrow (spaced repetition: you remember best what you almost forgot).

Answers are hidden inside ▶ **Answer** arrows (GitHub, VS Code preview and Obsidian fold them; a plain editor shows them directly below the question).

_Built from the interview sections, quick revisions and practice sets of every system design day note. Extended as new notes are added._

**Total cards: 301**

## System Design Day 1: Interview approach and estimation  
> **In one line:** recall the seven steps and the estimation formulas, each with the decision it drives.
>
> **Picture:** a pilot's checklist and a pocket calculator.

_Source: `day-01-interview-approach-and-estimation.md` and `day-01-practice-problems.md`_

**1. What are the seven steps of a system design interview, with rough minutes out of 45?**
<details><summary>Answer</summary>

Requirements (5) → estimation (5) → API (3–5) → data model (3–5) → high-level design (10) → deep dives (10–15) → wrap-up: bottlenecks, failures, next steps (3–5).

</details>

**2. Functional vs non-functional requirements?**
<details><summary>Answer</summary>

Functional = what users can do (verbs: post, follow, search). Non-functional = how well the system behaves (adjectives: fast, available, durable, consistent, scalable, cheap).

</details>

**3. How do you get average and peak QPS from DAU?**
<details><summary>Answer</summary>

DAU × actions per user per day ÷ 86,400 (≈ 100,000) = average; × a peak factor (2–3× normally, much more for events) = peak. Reads and writes separately.

</details>

**4. 1 million requests a day is about how many per second?**
<details><summary>Answer</summary>

About 12 per second (11.6). 1 billion a day ≈ 11,600 per second.

</details>

**5. Storage formula?**
<details><summary>Answer</summary>

Items per day × bytes per item × days kept × copies. Metadata (rows) and blobs (photos, video) separately: database vs object storage.

</details>

**6. Server count formula?**
<details><summary>Answer</summary>

ceil(peak QPS ÷ (assumed capacity per server × target utilisation, e.g. 0.7)), then + at least one spare (N+1). Say the capacity is an assumption or comes from a load test.

</details>

**7. How do you size a cache quickly?**
<details><summary>Answer</summary>

80/20 rule: about 20% of a day's reads × entry size (an upper bound), then divide by usable memory per cache node.

</details>

**8. Name four latency numbers and what each justifies.**
<details><summary>Answer</summary>

Memory ~100 ns (in-process caching); datacenter round trip ~0.5 ms (a Redis call is cheap vs a disk read); disk seek ~10 ms (avoid random disk reads; sequential writes); cross-ocean round trip ~150 ms (CDNs, regions).

</details>

**9. Bytes vs bits in bandwidth?**
<details><summary>Answer</summary>

Network links are in bits per second: multiply bytes by 8. 1 GB/s ≈ 8 Gbps.

</details>

**10. How accurate should an estimate be?**
<details><summary>Answer</summary>

Within about ×10; design decisions change at orders of magnitude. Round numbers, units on everything, no false precision.

</details>

**11. An estimate multiplies three guesses that are each ×4 uncertain. What's the range, and what do you do?**
<details><summary>Answer</summary>

Up to ×64. Ask first about the factor with the widest range (often DAU); use the geometric middle √(low × high).

</details>

**12. How do you say a trade-off well?**
<details><summary>Answer</summary>

"We chose X; we gain Y; we pay Z" (and how you limit Z).

</details>

**13. What do you put in the wrap-up?**
<details><summary>Answer</summary>

Bottlenecks (hot shard, celebrity user, single primary), failure modes and their handling, and next steps (monitoring, multi-region, cost).

</details>

**14. Why does surviving a zone outage with 3 zones cost about 50% extra servers but 2 zones about 100%?**
<details><summary>Answer</summary>

Losing one of Z zones leaves Z − 1, which must still hold the base fleet: per zone = ceil(base ÷ (Z − 1)), total = per zone × Z ≈ base × Z ÷ (Z − 1).

</details>

**15. Where do photos and videos go, and what does the database keep?**
<details><summary>Answer</summary>

Object storage (S3-like) served through a CDN; the database keeps metadata and the object key or URL.

</details>

## System Design Day 2: Scalability basics  
> **In one line:** recall how stateless servers, load balancers and autoscaling work together, and where each one breaks.
>
> **Picture:** a restaurant door host, many identical cooks and a manager who calls in extra staff.

_Source: `day-02-scalability-basics.md` and `day-02-practice-problems.md`_

**16. Vertical vs horizontal scaling: one advantage and one limit of each?**
<details><summary>Answer</summary>

Vertical (bigger machine): no code change, but there's a biggest machine and it's a single point of failure. Horizontal (more machines + LB): near-unlimited and fault-tolerant, but servers must be stateless and data must be shared or split.

</details>

**17. What does the Universal Scalability Law say?**
<details><summary>Answer</summary>

C(N) = N / (1 + α(N−1) + βN(N−1)). Contention α caps throughput at 1/α; coherency β makes it peak at √((1−α)/β) and then fall. Fix by removing sharing, not adding servers.

</details>

**18. Where can sessions live in a stateless design?**
<details><summary>Answer</summary>

A shared store (Redis), the database, or a signed client token (JWT/signed cookie). Sticky sessions are a stopgap.

</details>

**19. L4 vs L7 load balancer?**
<details><summary>Answer</summary>

L4 balances TCP connections by IP/port (fast, any protocol). L7 reads HTTP: path/host routing, TLS termination, retries, per-request balancing (needed for HTTP/2 and gRPC).

</details>

**20. Why did round robin collapse in the simulation with one half-speed server?**
<details><summary>Answer</summary>

It kept sending 25% of traffic to a server that could handle only ~14%, so that server's queue grew without limit. Least connections and two choices saw the queue and sent less.

</details>

**21. How does nginx's smooth weighted round robin pick?**
<details><summary>Answer</summary>

Each round add every weight to its server's score, pick the highest (first on ties), subtract the total weight from the winner. Shares match weights and picks are spread out.

</details>

**22. Why does the power of two choices work so well?**
<details><summary>Answer</summary>

Comparing two random servers avoids the clumps of pure random: with 1,000 servers and 100,000 requests the busiest got 136 with one choice and 102 with two. It needs no global view.

</details>

**23. What are the AWS ALB health-check defaults?**
<details><summary>Answer</summary>

Interval 30 s, timeout 5 s, 2 consecutive failures → unhealthy, 5 consecutive successes → healthy. If all targets are unhealthy, it fails open.

</details>

**24. Liveness vs readiness?**
<details><summary>Answer</summary>

Liveness: is the process alive (restart if not); no dependencies. Readiness: can it serve traffic now; must not fail every server when a shared dependency is slow.

</details>

**25. What is draining (deregistration delay)?**
<details><summary>Answer</summary>

When removing a server, the LB stops new requests but lets in-flight ones finish (AWS default 300 s); the app shuts down gracefully.

</details>

**26. With `hash mod N`, how many keys move from N to N+1 servers?**
<details><summary>Answer</summary>

About N/(N+1) (80% for 4→5), versus the ideal 1/(N+1). Consistent hashing gets close to the ideal.

</details>

**27. Why does autoscaling still need headroom?**
<details><summary>Answer</summary>

Scalers react after the metric rises and new servers need minutes to warm up, so the spike hits the existing fleet first. Use minimums, scheduled scaling and load shedding.

</details>

**28. What is the scale cube?**
<details><summary>Answer</summary>

X: clone behind an LB; Y: split by function (services); Z: split by data (shards).

</details>

**29. How do you make the load balancer not a single point of failure?**
<details><summary>Answer</summary>

An active-standby pair sharing a virtual IP, several active LBs behind DNS, or a managed cloud LB.

</details>

**30. Worst-case time to remove a dead server with interval I, timeout T and DOWN failures?**
<details><summary>Answer</summary>

About I + (DOWN − 1) × I + T: e.g. 30 + 30 + 5 = 65 s with ALB defaults. Passive checks and retries cover the gap.

</details>

## System Design Day 3: Caching  
> **In one line:** recall the caching strategies, eviction policies and failure modes, each with its fix.
>
> **Picture:** a well-run kitchen drawer: what goes in, what gets thrown out, and what happens when it's empty.

_Source: `day-03-caching.md` and `day-03-practice-problems.md`_

**31. Cache-aside read and write, in two lines?**
<details><summary>Answer</summary>

Read: cache → on a miss read the DB and set the key with a TTL. Write: update the DB, then delete the key (don't update it).

</details>

**32. Write-through vs write-around vs write-back?**
<details><summary>Answer</summary>

Write-through: cache and DB together (fresh, slower writes). Write-around: DB only, cache fills on the next read (no pollution, miss after write). Write-back: cache now, DB later in batches (fast, coalesces writes, loses unflushed data if the cache dies).

</details>

**33. What is the stale-set race in cache-aside, and how do leases fix it?**
<details><summary>Answer</summary>

A reader misses and reads the old value; a writer updates the DB and deletes the key; the reader then sets the old value. With leases, a miss gets a token, a delete invalidates it, and a set with an invalid token is ignored.

</details>

**34. How does an LRU cache achieve O(1) get and put?**
<details><summary>Answer</summary>

A hash map from key to node plus a doubly linked list in recency order: find via the map, move to front and evict from the tail in O(1). In Java: LinkedHashMap with accessOrder = true and removeEldestEntry.

</details>

**35. How does O(1) LFU work?**
<details><summary>Answer</summary>

Count → ordered set of keys, plus the minimum count. A use moves a key to count + 1; evict the oldest key in the minimum count's set; a new key resets the minimum to 1.

</details>

**36. When does LRU lose to LFU, and when does LFU lose to LRU?**
<details><summary>Answer</summary>

Scans flush LRU (one-off keys push hot ones out); shifting popularity hurts LFU (old keys keep high counts) unless counts decay. In the note's test, LFU fell to 1.1% after the shift.

</details>

**37. Redis's default eviction policy and how its LRU works?**
<details><summary>Answer</summary>

maxmemory-policy noeviction (writes fail when memory is full). Its LRU is approximate: it samples keys (maxmemory-samples 5) and evicts the oldest of the sample, with a candidate pool.

</details>

**38. How does the hit ratio change database load?**
<details><summary>Answer</summary>

DB load = traffic × (1 − hit ratio): 90% → 99% cuts it 10×. A cold cache sends 100% to the DB.

</details>

**39. Four ways to prevent a cache stampede?**
<details><summary>Answer</summary>

Single flight (one rebuild per key, others wait), stale-while-revalidate (serve old value, refresh in background), probabilistic early refresh (XFetch), and TTL jitter against mass expiry.

</details>

**40. What's the XFetch rule?**
<details><summary>Answer</summary>

Rebuild early if now − δ·β·ln(random) ≥ expiry (δ = rebuild time, β ≥ 1). With r requests per ms the refresh comes about δ·(ln(r·δ) + 0.58) before expiry on average.

</details>

**41. What is cache penetration, and the fixes?**
<details><summary>Answer</summary>

Requests for keys that exist nowhere always miss and hit the DB. Negative caching with a short TTL, a Bloom filter of existing keys, input validation, rate limiting.

</details>

**42. How do you handle a hot key?**
<details><summary>Answer</summary>

A short-TTL in-process (L1) cache in each server, replicating the key across nodes with suffixes, or read replicas.

</details>

**43. Best way to invalidate static files on a CDN?**
<details><summary>Answer</summary>

Content-hashed file names (app.7d2e1.js) with long, immutable TTLs; short TTLs on the HTML that references them. Purges for things that must change at the same URL.

</details>

**44. Which Cache-Control for a personal page?**
<details><summary>Answer</summary>

private, no-store (never in shared caches). Public caching of personal pages leaks data between users.

</details>

**45. Why is max wait a bad metric for comparing single flight with no protection?**
<details><summary>Answer</summary>

The first request to miss waits the full rebuild in both cases; compare total wait or rebuild count instead (Day 3 practice C4).

</details>

## System Design Day 4: Databases at scale  
> **In one line:** recall how databases are replicated and sharded, what each choice costs, and how to fix lag, hot shards and resizing.
>
> **Picture:** a library chain: copies of popular books in every branch, the archive split by subject across buildings.

_Source: `day-04-databases-at-scale.md` and `day-04-practice-problems.md`_

**46. Replication vs sharding: what does each scale?**
<details><summary>Answer</summary>

Replication (same data on many machines) gives availability and read capacity. Sharding (different data per machine) gives write capacity and storage. Big systems shard, then replicate each shard.

</details>

**47. Async vs semi-sync vs sync replication?**
<details><summary>Answer</summary>

Async: ack at once; a failover loses writes the follower hadn't received. Semi-sync: ack after one follower has received and logged it; no confirmed loss, ~1 round trip. Sync: ack after the follower applies it; slowest and stalls if the follower is down.

</details>

**48. How many confirmed writes can async replication lose on failover?**
<details><summary>Answer</summary>

About write rate × lag: 8,000 writes/s × 200 ms = 1,600; at 5 s of lag, 40,000.

</details>

**49. A user edits her profile and sees the old one on refresh. Why and fix?**
<details><summary>Answer</summary>

Her read went to a lagging replica. Read her own data from the leader for a window after her write (longer than the worst lag), or read from a replica only once it has replayed past her write.

</details>

**50. What are monotonic reads and how do you get them?**
<details><summary>Answer</summary>

Time never goes backwards for a user (a comment doesn't appear then vanish). Pin each user to one replica, e.g. by hashing the user id.

</details>

**51. What are fencing tokens?**
<details><summary>Answer</summary>

Each new leader gets a higher epoch number; storage remembers the highest seen and rejects writes with a lower one, so a paused old leader can't overwrite new data.

</details>

**52. Why don't read replicas scale writes?**
<details><summary>Answer</summary>

Every replica must apply every write. In the Day 4 practice, each replica's 10,000 queries/s minus 2,000 applied writes leaves 8,000 for reads; at 7,000 writes and a 70% target, nothing is left.

</details>

**53. Range vs hash partitioning?**
<details><summary>Answer</summary>

Range: ordered, cheap range scans, but sequential keys all hit the last shard. Hash: even spread, but range queries ask every shard.

</details>

**54. What makes a good shard key?**
<details><summary>Answer</summary>

High cardinality, even traffic (not just even data), present in the main queries so each hits one shard, and never changes.

</details>

**55. How do you handle one viral key that overloads its shard?**
<details><summary>Answer</summary>

Cache it if it's read-hot; split it into sub-keys (key#0..key#15) if it's write-hot and gather on read. In the simulation, 30% traffic to one post made its shard 3.1× average; 16 sub-keys brought it to 1.6×.

</details>

**56. Why does scatter-gather get slow as shards grow?**
<details><summary>Answer</summary>

The query waits for the slowest shard: with a 1% slow chance per shard, 1 − 0.99^N queries are slow: about 10% at 10 shards and 63% at 100 (even the median is slow).

</details>

**57. Local vs global secondary index?**
<details><summary>Answer</summary>

Local: each shard indexes its own rows (one-shard writes, reads ask every shard). Global: the index is sharded by the indexed value (one-shard reads, writes touch two shards, usually async).

</details>

**58. How much moves when going from 4 to 5 servers with mod N vs consistent hashing?**
<details><summary>Answer</summary>

mod N about 80% (a key stays only if h mod 4 = h mod 5). A ring with virtual nodes moves about 20% (1/5), only to the new server.

</details>

**59. Why virtual nodes?**
<details><summary>Answer</summary>

One point per server leaves random, very uneven gaps (773 vs 69,622 keys in the demo). 100 points per server bring every server near the average and spread a new server's takeover across all old servers.

</details>

**60. Snowflake ID layout and limits?**
<details><summary>Answer</summary>

41 bits of ms since a custom epoch (~69.7 years), 10 bits machine id (1,024), 12 bits sequence (4,096 per ms per machine). Wait for the next ms when the sequence runs out; refuse when the clock goes back.

</details>

## System Design Day 5: CAP, PACELC and consistency  
> **In one line:** recall what CAP and PACELC really say, the consistency ladder, quorums, and how replicas resolve conflicts.
>
> **Picture:** two shop branches sharing one stock ledger by phone.

_Source: `day-05-cap-pacelc-consistency.md` and `day-05-practice-problems.md`_

**61. State CAP correctly.**
<details><summary>Answer</summary>

During a network partition, a replica that can't reach the others must either refuse (consistent) or answer from its own data (available). Partitions happen, so it's C or A during a partition, per operation. C means linearizable.

</details>

**62. What does PACELC add?**
<details><summary>Answer</summary>

Else (no partition), choose Latency or Consistency on every request. Cassandra/Dynamo default PA/EL; Bigtable/HBase, VoltDB, single-leader SQL are PC/EC; MongoDB is described as PA/EC; PNUTS PC/EL.

</details>

**63. Name the consistency ladder, strongest first.**
<details><summary>Answer</summary>

Linearizable > sequential > causal > session guarantees (read-your-writes, monotonic reads) > eventual.

</details>

**64. What makes a history linearizable?**
<details><summary>Answer</summary>

Some order of all operations, each placed at one instant inside its interval, respects real time and makes every read return the latest write. Once anyone has seen the new value, no later read may see the old one.

</details>

**65. What does R + W > N guarantee, and what doesn't it?**
<details><summary>Answer</summary>

Read and write sets overlap, so a read reaches a replica with the latest acknowledged write (0 stale reads in the simulation). It doesn't give linearizability alone, prevent concurrent-write conflicts, or survive sloppy quorums.

</details>

**66. What does a write wait for with W acknowledgements?**
<details><summary>Answer</summary>

The W-th fastest replica: with replies at 2, 5, 9, 40, 120 ms, W=1 waits 2 ms, W=3 9 ms, W=5 120 ms (and fails if any is down).

</details>

**67. Why is last-write-wins risky?**
<details><summary>Answer</summary>

It silently drops concurrent writes, and with clock skew a write that really happened later can lose (a 50 ms fast clock dropped an update made 20 ms later).

</details>

**68. How do version vectors decide ordered vs concurrent?**
<details><summary>Answer</summary>

Compare entry by entry (missing = 0): all of A ≤ B → A before B; some bigger on each side → concurrent (keep both or merge). Merge = entry-wise max, then the merging replica increments its own entry.

</details>

**69. What is a G-Counter, and why does it converge?**
<details><summary>Answer</summary>

One count per replica; a replica bumps only its own; merge = entry-wise max; value = sum. Merge is commutative, associative and idempotent, so any gossip order (even repeats) gives the same total. PN-Counter = two G-Counters (P − N).

</details>

**70. Why 3 or 5 consensus nodes, never 4?**
<details><summary>Answer</summary>

2f + 1 nodes tolerate f failures. 4 nodes still tolerate 1 (majority 3) but have more machines to fail: 99.94% vs 99.97% at 99% per node.

</details>

**71. Causal consistency in one example?**
<details><summary>Answer</summary>

Everyone sees "Lost my dog" before "Found him!"; unrelated posts may appear in different orders. Writes carry their dependencies; replicas hold a write until its dependencies arrive.

</details>

**72. ACID C vs CAP C vs isolation?**
<details><summary>Answer</summary>

ACID C: invariants hold. CAP C: replicas behave like one up-to-date copy. Isolation: how concurrent transactions interfere. Strict serializability combines serializable transactions with real-time order.

</details>

**73. How do you make strong cross-region consistency affordable?**
<details><summary>Answer</summary>

Pay the majority round trip once per user action: batch writes into one transaction (20 sequential 72 ms writes = 1.44 s; one transaction ≈ 72 ms).

</details>

**74. Is DynamoDB strongly consistent?**
<details><summary>Answer</summary>

Reads are eventually consistent by default; ConsistentRead=true on a table or local secondary index gives the latest data (twice the read cost); GSI and stream reads are always eventual.

</details>

**75. Pick consistency per feature for e-commerce.**
<details><summary>Answer</summary>

Strong: payments, orders, stock reservation, unique usernames. Read-your-writes: own profile and cart. Causal: comments. Eventual: views, likes, reviews, recommendations.

</details>

## System Design Day 6: Message queues and event-driven design  
> **In one line:** recall how queues and logs work, the delivery guarantees, and the patterns that make events reliable.
>
> **Picture:** a restaurant ticket rail: waiters pin orders, cooks take them at their own pace.

_Source: `day-06-message-queues-event-driven.md` and `day-06-practice-problems.md`_

**76. What does a queue buy you, and what does it cost?**
<details><summary>Answer</summary>

Decoupling, buffering spikes into a backlog instead of errors (30,000 rejections became a 15 s backlog), retries and fan-out. Costs: delay, duplicates, ordering questions, one more system.

</details>

**77. Queue vs log?**
<details><summary>Answer</summary>

Queue (SQS, RabbitMQ): each message goes to one consumer and is deleted on ack; retries/DLQ built in. Log (Kafka): ordered per partition, retained (default 7 days), each consumer group reads everything and can replay.

</details>

**78. How does Kafka order messages?**
<details><summary>Answer</summary>

Only within a partition. Same key → same partition (hash of key mod partitions), so one entity's events stay in order; no order across partitions.

</details>

**79. Why doesn't adding consumers always help?**
<details><summary>Answer</summary>

In a group, each partition is read by one consumer; consumers beyond the partition count sit idle. Parallelism = partitions.

</details>

**80. Commit before vs after processing?**
<details><summary>Answer</summary>

Before = at-most-once (a crash skips the uncommitted batch). After = at-least-once (a crash replays everything since the last commit: committing every 3 gave 2 duplicates).

</details>

**81. What is "exactly-once" in practice?**
<details><summary>Answer</summary>

Effectively once: at-least-once delivery plus idempotent processing, or Kafka transactions for read-process-write inside Kafka. External side effects still need idempotency keys.

</details>

**82. How do you make a consumer idempotent?**
<details><summary>Answer</summary>

Insert the message id into a processed table (primary key) in the same transaction as the effect; skip if it exists. Or upserts / conditional writes; idempotency keys on external calls.

</details>

**83. What does Kafka's idempotent producer do?**
<details><summary>Answer</summary>

Producer id + per-partition sequence numbers; the broker drops a retried send it has already appended. On by default (needs acks=all, also the default).

</details>

**84. Durable Kafka settings?**
<details><summary>Answer</summary>

Replication factor 3, min.insync.replicas=2, acks=all: a write survives one broker failure.

</details>

**85. What problem does the outbox pattern solve?**
<details><summary>Answer</summary>

Dual writes: "DB then publish" loses events on a crash, "publish then DB" invents phantoms. Write the row and an outbox event in one transaction; a relay publishes then marks; crashes cause duplicates only.

</details>

**86. How should retries work?**
<details><summary>Answer</summary>

Bounded attempts with exponential backoff (base × 2^(r−1), capped) plus jitter, then a DLQ with alerts and replay. Never retry a poison message forever on an ordered partition (it blocks everything behind it).

</details>

**87. How long does a backlog take to clear?**
<details><summary>Answer</summary>

Backlog ÷ (consume − produce). 30M messages with 10,000/s spare = 50 min; 20,000/s spare = 25 min. Keep headroom and retention > worst lag.

</details>

**88. SQS facts worth knowing?**
<details><summary>Answer</summary>

Standard = at-least-once, best-effort order; FIFO = strict per message group, 300 API calls/s per action (3,000 msg/s batched) without high-throughput mode; visibility timeout default 30 s (max 12 h); retention 4 days default (max 14); 1 MiB messages.

</details>

**89. Event notification vs state transfer vs event sourcing vs CQRS?**
<details><summary>Answer</summary>

Notification: "X changed" (consumers call back). State transfer: the event carries the data. Event sourcing: events are the source of truth; state = replay (+ snapshots). CQRS: separate write model and read views.

</details>

**90. What is a saga?**
<details><summary>Answer</summary>

Local transactions per service with compensations on failure, run in reverse (payment fails → release stock → cancel order). Orchestrated or choreographed; every step idempotent.

</details>

## System Design Day 7: Rate limiting  
> **In one line:** recall the five algorithms, where to limit, and how distributed limiters fail.
>
> **Picture:** a nightclub bouncer with a clicker.

_Source: `day-07-rate-limiting.md` and `day-07-practice-problems.md`_

**91. Why rate limit?**
<details><summary>Answer</summary>

So one client, bug or attacker can't use up capacity everyone else needs; also to protect fragile dependencies, control cost and stop brute force.

</details>

**92. Where do you limit, and by what key?**
<details><summary>Answer</summary>

At several layers: edge (IP), gateway (API key or user), service (per endpoint), dependency (outbound). Key by IP before login, by user or API key after, plus a global cap per endpoint.

</details>

**93. Fixed window: how does it work, and what's its flaw?**
<details><summary>Answer</summary>

One counter per calendar window, reset at the boundary. Tiny and simple, but a client can send the limit at the end of one window and again at the start of the next: 2× the limit in a short span (10 in one second at a limit of 5 per second).

</details>

**94. Sliding window log?**
<details><summary>Answer</summary>

Store the time of every allowed request; drop entries older than the window; allow if fewer than the limit remain. Exact, but memory grows with the limit (10M clients × 1,000 entries × 50 B ≈ 500 GB).

</details>

**95. Sliding window counter?**
<details><summary>Answer</summary>

Two counts per client: estimate = previous × (share of previous window still inside) + current. Cloudflare's example: 42 × 0.75 + 18 = 49.5. Nearly exact (0.003% wrong decisions in their test), but fooled by bursts at the end of a window.

</details>

**96. Token bucket?**
<details><summary>Answer</summary>

Up to B tokens, refilled at R per second; each request spends a token (or its cost). Bursts up to B, averages R. Worst minute at 1,000/min with B = 100: 1,100. Used by AWS API Gateway and most cloud APIs.

</details>

**97. Leaky bucket as a meter vs as a queue?**
<details><summary>Answer</summary>

Meter: rejects requests that would overflow (same as a token bucket). Queue (nginx limit_req): delays requests so they leave at a fixed rate, rejecting only when the queue is full; `nodelay` serves accepted ones at once.

</details>

**98. Why must a shared counter be updated atomically?**
<details><summary>Answer</summary>

Read-then-write from two servers lets both see room and both allow: 16 of 16 allowed with GET then SET vs exactly 10 with atomic INCR. Use INCR or a Lua script in Redis.

</details>

**99. Why not just split the limit across servers?**
<details><summary>Answer</summary>

Traffic isn't even: with a 10 limit split over servers, the busy one rejects while others sit idle (local limits allowed only 6). Use a shared store, or local limits plus periodic sync.

</details>

**100. What should a rate-limited response look like?**
<details><summary>Answer</summary>

429 Too Many Requests with Retry-After, plus limit/remaining/reset headers. Don't cache 429s.

</details>

**101. Why jitter on retries?**
<details><summary>Answer</summary>

Without it rejected clients return at the same instant: peak 1,000 retries in one slot vs 107 with full jitter.

</details>

**102. Fail open or fail closed?**
<details><summary>Answer</summary>

If the limiter store is down: most APIs fail open with a local fallback limit (availability first); security limits (login, OTP, payments) fail closed.

</details>

**103. Why isn't a rate limit enough?**
<details><summary>Answer</summary>

In flight = rate × latency. At 2,000/s, 50 ms latency means 100 in flight; 3 s means 6,000. Cap concurrency directly and shed load quickly.

</details>

**104. Quotas, cost-based limits, load shedding?**
<details><summary>Answer</summary>

Quotas cap long periods (per day or month); cost-based limits charge expensive calls more tokens (search 5, read 1); load shedding drops the least important traffic first under overload.

</details>

**105. How do you protect a provider that allows 100 SMS per second?**
<details><summary>Answer</summary>

Queue every message, send through one shared token bucket at 90/s, keep OTPs in a priority queue with reserved capacity, and slow down on 429s.

</details>

## System Design Day 8: API design, gateways and auth  
> **In one line:** recall how to design safe, evolvable APIs and how auth works at scale.
>
> **Picture:** a restaurant menu and a waiter who checks your table number.

_Source: `day-08-api-design-gateway-auth.md` and `day-08-practice-problems.md`_

**106. Which HTTP methods are idempotent?**
<details><summary>Answer</summary>

GET, HEAD, OPTIONS (safe), PUT and DELETE (RFC 9110). POST isn't; PATCH isn't guaranteed.

</details>

**107. How do idempotency keys work?**
<details><summary>Answer</summary>

The client sends a unique key per operation; the server claims it atomically, stores the first response, replays it for retries, rejects the key with different parameters (422), returns 409 while the first is running, and expires keys (Stripe: after at least 24 h).

</details>

**108. Offset vs cursor pagination?**
<details><summary>Answer</summary>

Offset is simple but slow when deep (page 100,000 of 20 walks 2,000,000 rows) and shows duplicates when items arrive (8 and 7 twice). A cursor on a unique ordered key like (created_at, id) is stable and fast at any depth.

</details>

**109. Which API changes are safe?**
<details><summary>Answer</summary>

Additive ones: new optional fields, parameters with defaults, new endpoints. Unsafe: removing/renaming fields, changing types or meaning, making fields required; new enum values are risky.

</details>

**110. REST vs gRPC vs GraphQL?**
<details><summary>Answer</summary>

REST for public/browser APIs and caching; gRPC (protobuf over HTTP/2) for internal low-latency calls (32 bytes of JSON became 10); GraphQL for varied clients needing different shapes, with N+1 and cost limits to manage.

</details>

**111. Why is protobuf small?**
<details><summary>Answer</summary>

Field numbers instead of names, and varints (7 bits per byte): 150 is 96 01. Field numbers must never be reused.

</details>

**112. What is the N+1 problem?**
<details><summary>Answer</summary>

One query for a list, then one per item: 11 queries for 10 posts. Batch with a DataLoader or a join: 2 queries.

</details>

**113. What does an API gateway do?**
<details><summary>Answer</summary>

TLS, request ids, authentication, rate limiting, routing (longest prefix, whole path segments), timeouts, logs, metrics and traces. It should stay thin, with no business logic.

</details>

**114. Sessions vs JWTs?**
<details><summary>Answer</summary>

Sessions: a random id plus a server store, instant revocation, one lookup (10M ≈ 2 GB). JWTs: verified locally, hard to revoke, bigger headers. The usual answer is short access JWTs plus rotating refresh tokens.

</details>

**115. How do you validate a JWT?**
<details><summary>Answer</summary>

Pin the algorithm, verify the signature in constant time, then check exp (small leeway), iss and aud. Never trust the token's alg header; the payload is readable, so keep secrets out of it.

</details>

**116. HS256 vs RS256/ES256?**
<details><summary>Answer</summary>

HS256: every verifier holds the shared secret and could mint tokens. RS256/ES256: only the issuer has the private key; services verify with public keys from JWKS, rotated by kid.

</details>

**117. What does PKCE protect?**
<details><summary>Answer</summary>

A stolen authorization code: the app sends sha256(verifier) at login and must present the verifier to redeem the code. RFC 9700 says don't use the implicit flow, and never the password grant.

</details>

**118. How does refresh token rotation catch theft?**
<details><summary>Answer</summary>

Each refresh spends the token and issues a new one; a spent token reappearing means two holders, so the server revokes the whole family (with a few seconds of grace for racing tabs).

</details>

**119. What is BOLA/IDOR?**
<details><summary>Answer</summary>

Changing an object id to get someone else's data; it is OWASP's API1:2023. Check owner and tenant on every data access, ideally in the query, and return 404.

</details>

**120. How do services authenticate each other?**
<details><summary>Answer</summary>

Mutual TLS (often via a service mesh) or client-credentials tokens, plus an allow-list of which service may call which.

</details>

## System Design Day 9: Observability and reliability  
> **In one line:** recall how to see inside a system, define reliability with numbers, and contain failures.
>
> **Picture:** a car's dashboard and black box, plus seat belts and fuses.

_Source: `day-09-observability-reliability.md` and `day-09-practice-problems.md`_

**121. Metrics vs logs vs traces?**
<details><summary>Answer</summary>

Metrics: cheap numbers over time for dashboards and alerts (that). Traces: one request's spans across services (where). Logs: detailed structured events (why). Link them with trace and request ids.

</details>

**122. Why percentiles instead of the mean?**
<details><summary>Answer</summary>

Latency is skewed: the mean was 60 ms while p99 was 1,050 ms and 20 in 1,000 users waited about a second. Merge histograms; never average percentiles.

</details>

**123. What does fan-out do to tail latency?**
<details><summary>Answer</summary>

The request waits for the slowest server: 1 − (1 − p)^N. 1-in-100 slow at 100 servers → 63% slow; 1-in-10,000 at 2,000 servers → 18%.

</details>

**124. How do you find where a request's time went?**
<details><summary>Answer</summary>

A distributed trace: spans with parent ids, propagated via traceparent. Walk the critical path backwards (promo was 330 of 480 ms); parallel work that finished early doesn't matter.

</details>

**125. SLI vs SLO vs SLA?**
<details><summary>Answer</summary>

SLI = good ÷ total events measured near users; SLO = internal target (99.9% over 30 days); SLA = contract with penalties, looser than the SLO.

</details>

**126. What do common SLOs allow?**
<details><summary>Answer</summary>

Per 30 days: 99% 7.2 h, 99.9% 43.2 min, 99.95% 21.6 min, 99.99% 4.32 min, 99.999% 26 s. Dependencies multiply: ten at 99.9% in series give 99.0%.

</details>

**127. How should you alert on an SLO?**
<details><summary>Answer</summary>

Burn rates: page at 14.4× over 1 h confirmed by 5 m (2% of budget), 6× over 6 h confirmed by 30 m (5%), ticket at 1× over 3 d (10%). The naive 0.1%/5 m rule fired on 5,758 of 5,760 minutes in a slow leak.

</details>

**128. How do you set timeouts?**
<details><summary>Answer</summary>

From measured latency (just above p99.9), short connect timeouts, a propagated deadline, and outer timeouts longer than inner timeout × retries.

</details>

**129. Why are retries dangerous, and what's the fix?**
<details><summary>Answer</summary>

They multiply per layer: 3 attempts × 3 layers = 27× load, and 54 s worst waits. Retry at one layer with backoff, jitter and a ~10% retry budget (1.33×), only for idempotent calls and retryable errors.

</details>

**130. How does a circuit breaker work?**
<details><summary>Answer</summary>

Closed: count failures in a window; at the threshold → open: fail fast with a fallback; after a wait → half-open: a few trials; success closes, failure re-opens. In the demo only 6 of 14 outage calls hit the dependency.

</details>

**131. What is a bulkhead?**
<details><summary>Answer</summary>

Separate pools per dependency or priority. A hung recommendations service made a shared pool reject 21 of 40 payments; with 10 + 10 pools, none were rejected. Size = rps × timeout.

</details>

**132. What are hedged requests?**
<details><summary>Answer</summary>

After about p95, send a copy to another replica, take the first answer and cancel the other. 2% extra load cut p99.9 from 1,000 to 40 ms (the paper: 1,800 → 74 ms). Idempotent reads only; not during overload.

</details>

**133. Liveness vs readiness?**
<details><summary>Answer</summary>

Liveness: restart if stuck; never check dependencies. Readiness: remove from the load balancer when it can't serve (cold, disconnected, overloaded).

</details>

**134. Graceful degradation and load shedding?**
<details><summary>Answer</summary>

Serve a reduced answer when parts fail (popular items instead of recommendations); under overload reject low-priority work early with 503 + Retry-After, keeping checkout and login.

</details>

**135. What makes a good postmortem?**
<details><summary>Answer</summary>

Blameless; impact, timeline, root and contributing causes, what went well or badly, and owned, dated action items. During the incident, mitigate first (rollback, flag, failover).

</details>

## System Design Day 10: Design a URL shortener  
> **In one line:** recall the full shortener design and every choice inside it.
>
> **Picture:** a cloakroom ticket for a long coat.

_Source: `day-10-url-shortener.md` and `day-10-practice-problems.md`_

**136. What are the key requirements of a URL shortener?**
<details><summary>Answer</summary>

Shorten (optional alias and expiry), redirect, analytics, list/delete. Read-heavy (~100:1), redirects fast (p99 < 50 ms) and very available (99.99%), links durable, codes not guessable.

</details>

**137. What do the estimates look like at 100M links a month?**
<details><summary>Answer</summary>

~39 writes/s, ~3,900 redirects/s (×3 at peak), 6B links = 3 TB over 5 years, ~33 GB cache, 1 TB of click events a month.

</details>

**138. How long should codes be?**
<details><summary>Answer</summary>

7 base62 characters = 3.5 trillion codes (thousands of years at 100M/month); 6 characters = 56.8 billion (47 years).

</details>

**139. How does base62 work?**
<details><summary>Answer</summary>

Repeated division by 62 using 0-9, a-z, A-Z: 11,157 → 2TX (2×62² + 55×62 + 59).

</details>

**140. How do you hand out unique ids without a bottleneck?**
<details><summary>Answer</summary>

A range allocator: each server atomically takes a block (1,000 ids) from a consistent counter and serves from memory; crashes only leave gaps.

</details>

**141. Why not use a truncated hash of the URL?**
<details><summary>Answer</summary>

Collisions: about n²/2N, so ~142,000 at a billion links. You need insert-if-absent with salted retries, and identical URLs share a code.

</details>

**142. How do you stop codes from being guessable?**
<details><summary>Answer</summary>

Scramble the counter with a reversible permutation (multiply by A coprime with 62⁷, mod 62⁷), or use random codes with an existence check; long random codes for private links.

</details>

**143. 301 or 302?**
<details><summary>Answer</summary>

302/307 for analytics and editable links; 301/308 are cached by browsers (RFC 9110: heuristically cacheable). With 301 only 3 of 15 clicks were counted and edits never arrived.

</details>

**144. How is the redirect path made fast?**
<details><summary>Answer</summary>

In-process cache + Redis (cache-aside, TTL) + read replicas; negative caching for unknown codes; hot keys absorbed locally. 5% of links cached served 59% of redirects in the demo.

</details>

**145. How are clicks counted?**
<details><summary>Answer</summary>

Async events → Kafka → stream aggregation per code per window (batching cut writes to 21% here); HyperLogLog for unique visitors (12 KB, 0.81% error).

</details>

**146. How are custom aliases handled?**
<details><summary>Answer</summary>

Conditional insert (insert-if-absent) in the same table as generated codes; 409 if taken; reserved words; a format that can't clash.

</details>

**147. How do expiry and deletion work?**
<details><summary>Answer</summary>

Check expires_at on read (410 Gone), clean up in the background, never reuse codes.

</details>

**148. How do you prevent abuse?**
<details><summary>Answer</summary>

URL validation, safe-browsing checks at creation and periodically, creation rate limits, quick blocking with cache purge, preview pages, 404 rate limits against enumeration.

</details>

**149. What must survive failures?**
<details><summary>Answer</summary>

Redirects: they need only a read of an immutable record, so serve from caches and replicas in every region; buffer analytics; servers keep id blocks if the allocator is down.

</details>

**150. How do you go multi-region?**
<details><summary>Answer</summary>

Replicate immutable links asynchronously everywhere, give each region its own id ranges, route to the nearest healthy region, and fall back to the home region for brand-new links.

</details>

## System Design Day 11: Design a rate limiter service  
> **In one line:** recall the limiter service design and every trade-off inside it.
>
> **Picture:** a city's traffic-light control centre.

_Source: `day-11-rate-limiter-service.md` and `day-11-practice-problems.md`_

**151. What are the key requirements of a rate limiter service?**
<details><summary>Answer</summary>

Decide per request in about a millisecond, rules by any descriptor managed without deploys, several limits per request, millions of checks per second, accuracy within a few percent, and never take the APIs down (fail open with local fallbacks).

</details>

**152. What do the estimates look like at 1 million requests per second with 2 limits each?**
<details><summary>Answer</summary>

2 million counter updates per second, about 40 Redis primaries at 50% load (2 with leases of 20); 20 million keys × 128 B ≈ 2.6 GB. Operations, not memory, are the cost.

</details>

**153. What is "two-stage" rate limiting?**
<details><summary>Answer</summary>

A local token bucket in each gateway absorbs big bursts for free, then a global service (Redis-backed) does the precise per-tenant limits. Envoy describes exactly this setup.

</details>

**154. Library, sidecar or central service?**
<details><summary>Answer</summary>

A library has no extra hop but must exist in every language; a sidecar/gateway filter is language-independent; a central service puts the logic in one place but adds ~0.3 ms and a critical dependency.

</details>

**155. Which rule applies when several match?**
<details><summary>Answer</summary>

The most specific one (most pinned descriptor values), ties broken by priority: a per-key override beats a plan rule, which beats the default.

</details>

**156. Why check all of a request's limits in one Redis script?**
<details><summary>Answer</summary>

It halves (or better) the round trips and makes the decision atomic, so no tokens leak when one limit rejects. In Redis Cluster the keys need a shared hash tag so they're in one slot.

</details>

**157. How do you handle one huge tenant whose key overloads a shard?**
<details><summary>Answer</summary>

Split its limit into sub-keys on different shards (5.42× → 1.47× the average shard load in the note), lease tokens to cut its calls, and let local limiters absorb its excess.

</details>

**158. What is token leasing, and what does it cost?**
<details><summary>Answer</summary>

A gateway takes a batch of tokens and spends them locally, cutting central calls by the batch size; tokens stranded on quiet gateways mean busy ones get rejected (only 78 of 100 admitted with leases of 25).

</details>

**159. How do you make leasing fairer?**
<details><summary>Answer</summary>

Lease sizes proportional to each gateway's recent rate, short lease lifetimes (unused tokens expire or return), smaller leases as the budget runs low, and no leases for small tenants.

</details>

**160. How do you enforce one limit across several regions?**
<details><summary>Answer</summary>

Usually per region (cheap, documented). Otherwise demand-based shares rebalanced every second (short for one second after each shift), or a central count with seconds of lag for quotas.

</details>

**161. What should happen when Redis is down?**
<details><summary>Answer</summary>

After a 2–5 ms timeout, fall back to local limits (limit ÷ gateways); fail closed only for security limits such as logins; circuit breaker around Redis; alert on fallback mode.

</details>

**162. How do you launch a new limit safely?**
<details><summary>Answer</summary>

Shadow mode (evaluate and log would-be rejections without enforcing), review who would be hit, enforce for a small slice, then all; keep a kill switch and versioned, validated rule snapshots.

</details>

**163. What does a rate-limited client receive?**
<details><summary>Answer</summary>

429 with Retry-After, plus limit/remaining/reset headers; documented limits per plan; a usage dashboard.

</details>

**164. Why are per-tenant limits not enough?**
<details><summary>Answer</summary>

Many tenants within their limits can still overload the fleet together; add load shedders that reserve capacity for critical requests and drop low-priority traffic first, plus concurrency limits on expensive endpoints.

</details>

**165. How do quotas for billing differ from rate limits?**
<details><summary>Answer</summary>

Rate limits can be approximate and live in Redis; billable quotas need an exact, durable count (a deduplicated usage pipeline), with the hard stop enforced from a cached quota state that lags by seconds.

</details>

## System Design Day 12: Design a chat app  
> **In one line:** recall the chat design and every choice inside it.
>
> **Picture:** a pneumatic tube to every home.

_Source: `day-12-chat-app.md` and `day-12-practice-problems.md`_

**166. What are the key requirements of a chat app?**
<details><summary>Answer</summary>

One-to-one and group messages, media, receipts, presence, typing, multi-device, offline delivery; under a second end to end, ordered per conversation, nothing lost or shown twice; end-to-end encryption.

</details>

**167. What do the estimates look like at 500 million daily users sending 40 messages each?**
<details><summary>Answer</summary>

20 billion messages a day (231,481/s average, 694,444/s peak), ~2 million deliveries/s, 150 million connections on ~300 gateways at 500,000 each, 6 TB/day if history is kept, 5 million heartbeats/s.

</details>

**168. Why persistent connections instead of polling?**
<details><summary>Answer</summary>

The server must push at any moment; polling wastes millions of empty requests and adds delay. Use WebSocket/MQTT/TCP with heartbeats only when idle.

</details>

**169. What does the session registry do?**
<details><summary>Answer</summary>

Maps each user to their devices' gateways (with a TTL refreshed by heartbeats) so the chat service can forward messages; stale entries just mean the message waits for sync.

</details>

**170. Why store before forwarding?**
<details><summary>Answer</summary>

So an acknowledged message is never lost: live forwarding is only a fast path; anything missed arrives through sync from the store.

</details>

**171. How do you order messages in a conversation?**
<details><summary>Answer</summary>

A per-conversation sequence number from one owner (consistent hashing or an atomic counter), in arrival order. Timestamps from different servers can be skewed (a 40 ms skew put a reply before its question).

</details>

**172. What are Snowflake ids, and what are they good for?**
<details><summary>Answer</summary>

41 bits of milliseconds, 10 bits of machine id, 12 bits of sequence: unique, roughly time-sorted ids without coordination (4,096 per ms per machine, ~69.7 years). Good for ids, not for strict ordering.

</details>

**173. How do you show each message exactly once?**
<details><summary>Answer</summary>

At-least-once delivery with retries plus deduplication: the server dedupes by (sender device, client message id); devices drop seqs they already have.

</details>

**174. What do ✓, ✓✓ and blue ticks mean?**
<details><summary>Answer</summary>

✓ stored by the server; ✓✓ delivered to every recipient (in a group: every member); blue = read by every recipient. The server keeps per-member maximum positions.

</details>

**175. How does multi-device sync work?**
<details><summary>Answer</summary>

Each device keeps a cursor per conversation; on reconnect it syncs everything after its cursors in pages; live pushes out of order are held until gaps fill.

</details>

**176. Fan-out on write or read for groups?**
<details><summary>Answer</summary>

Small groups: either. Big channels: one log per channel read with cursors (100,000 copies of a 300-byte message is 30 MB); live frames only to online members; pushes only for mentions.

</details>

**177. How do you partition message storage?**
<details><summary>Answer</summary>

By (conversation, time bucket), clustered by seq, in a wide-column store; choose bucket size per conversation; coalesce identical reads to survive announcement storms (Discord).

</details>

**178. How do you implement presence cheaply?**
<details><summary>Answer</summary>

Heartbeats with a timeout, stored in memory with TTLs; send changes only to subscribers looking at that user (23 million events/s broadcast vs ~463,000 with subscriptions).

</details>

**179. How does end-to-end encryption change the design?**
<details><summary>Answer</summary>

Server routes ciphertext; keys via prekeys (Signal protocol: X3DH + Double Ratchet); sender keys for groups; each device is encrypted for; pushes carry no plaintext; no server search.

</details>

**180. What happens when a gateway crashes?**
<details><summary>Answer</summary>

Its devices reconnect elsewhere with jittered backoff and sync from cursors; registry entries expire; nothing is lost because messages were stored first.

</details>

## System Design Day 13: Design a news feed  
> **In one line:** recall the feed design and every choice inside it.
>
> **Picture:** a newspaper made for each reader.

_Source: `day-13-news-feed.md` and `day-13-practice-problems.md`_

**181. What are the key requirements of a news feed?**
<details><summary>Answer</summary>

Post, follow, latest-first and ranked home feeds with counts and recommendations; p99 under ~300 ms; a few seconds of staleness is fine; reads far outnumber writes.

</details>

**182. What do the estimates look like at 300 million daily users?**
<details><summary>Answer</summary>

34,722 feed reads/s (104,167 peak), 1,736 posts/s, 347,222 fan-out inserts/s at 200 followers, feed cache 300M × 800 × 20 B = 4.8 TB (14.4 TB with replicas).

</details>

**183. What is fan-out on write, and what does it cost?**
<details><summary>Answer</summary>

Inserting each new post id into every follower's cached feed: reads become one lookup, but writes multiply by follower count (20 million for one celebrity post).

</details>

**184. What is fan-out on read, and what does it cost?**
<details><summary>Answer</summary>

Building the feed at read time from every followee's timeline: no write amplification, but ~180 lookups per feed load (6 million/s in the note's model).

</details>

**185. What is the hybrid approach?**
<details><summary>Answer</summary>

Push for ordinary authors, pull for authors with huge followings, merge at read time; skip inactive users. Celebrities were a third of pushed inserts in the model.

</details>

**186. Why can a celebrity's post take minutes to arrive?**
<details><summary>Answer</summary>

31 million inserts at 240,000/s spare capacity is over 2 minutes, and later posts queue behind it (Twitter: up to 5 minutes; replies before originals). Fix: pull, separate queues, active followers first.

</details>

**187. What does Twitter's home timeline cache store?**
<details><summary>Answer</summary>

A Redis list per user, capped at 800 entries of (post id, author id, 4 bytes of flags), replicated 3 times; fan-out pipelined 4,000 destinations at a time.

</details>

**188. How does a feed read work?**
<details><summary>Answer</summary>

Cached ids + followed celebrities' recent posts + recommendations → k-way merge newest-first, dedupe, filter deleted/blocked/muted → rank → batched hydration → page with cursor.

</details>

**189. How does feed ranking work?**
<details><summary>Answer</summary>

Candidate sourcing → light ranker → heavy model predicting engagement probabilities → weighted sum (Twitter April 2023: reply 13.5, report −369, negative feedback −74) → diversity and freshness rules.

</details>

**190. Why do negative weights matter in ranking?**
<details><summary>Answer</summary>

Without them engagement-bait wins; in the note's example rage bait had the most replies and clicks but sank to −0.916 because of its 5% hide and 0.4% report predictions.

</details>

**191. How do you paginate a ranked feed?**
<details><summary>Answer</summary>

Store the session's ranked ids (a snapshot) and page through it; offset paging over a re-ranked list repeated a whole page and lost a post. Latest-first feeds use a `before=<id>` cursor.

</details>

**192. How do you delete a post from every feed quickly?**
<details><summary>Answer</summary>

Tombstone it in the post store and cache; feeds hold ids and hydrate through the cache, so it vanishes at once; ids are cleaned from lists lazily.

</details>

**193. How do you count likes on a viral post?**
<details><summary>Answer</summary>

The (post, user) like set is the truth (idempotent); the displayed count comes from sharded counters (20 shards at 2,500/s each for 50,000 likes/s) or batched increments, cached and rounded.

</details>

**194. What do you do for users who return after months?**
<details><summary>Answer</summary>

Their feed wasn't kept; rebuild it by pulling from followees on the first visit (with request coalescing), then push again while they're active.

</details>

**195. What is the fallback when ranking is slow?**
<details><summary>Answer</summary>

Time out within the latency budget and serve the latest-first feed from the cache; a slightly worse feed beats an error.

</details>

## System Design Day 14: Design a notification system  
> **In one line:** recall the notification platform and every choice inside it.
>
> **Picture:** a post office for telegrams, letters, texts and noticeboards.

_Source: `day-14-notification-system.md` and `day-14-practice-problems.md`_

**196. What are the key requirements of a notification system?**
<details><summary>Answer</summary>

Push, email, SMS and in-app; preferences per category and channel, quiet hours, caps, templates and languages; codes in under 2 seconds; never duplicated by our retries; campaigns isolated from transactional traffic; full delivery tracking; about a billion a day.

</details>

**197. What do the estimates look like at a billion notifications a day?**
<details><summary>Answer</summary>

11,574/s average, 57,870/s peak; a 100-million campaign in an hour adds 27,778/s; SMS at 2% costs $200,000/day vs $20,000 for all email; delivery log with status events about 81 TB for 90 days.

</details>

**198. What is the flow of one notification?**
<details><summary>Answer</summary>

API (idempotency key) → store and queue → router (suppression, opt-outs, quiet hours, caps, render) → per-channel, per-priority queues → channel workers → APNs/FCM/email/SMS providers → status events to the tracking store.

</details>

**199. In what order does the preference router check things?**
<details><summary>Answer</summary>

Security bypass → suppression list → opt-out → quiet hours in the user's own time zone → frequency cap; held notifications are re-checked (preferences and expiry) when released.

</details>

**200. Why store a time-zone name rather than an offset?**
<details><summary>Answer</summary>

Offsets change with daylight saving, on different dates in different countries; a zone name like America/New_York gives the right local time on any date.

</details>

**201. How do you stop duplicates?**
<details><summary>Answer</summary>

Idempotency keys at the API kept longer than any upstream retry; a short content window (user, template, entity) for different producers; workers record "sent" per delivery id before acking; `expires_at` drops very late replays.

</details>

**202. How does aggregation work for likes?**
<details><summary>Answer</summary>

The first like notifies at once and opens a window; later likes are collected and sent as one plural-safe summary when it closes; collapse ids make the phone replace rather than stack; low-priority categories go into digests.

</details>

**203. How do you keep login codes fast during a campaign?**
<details><summary>Answer</summary>

Separate queues and workers per priority and channel, so P0 waits about 1 ms instead of behind 100,000 campaign messages (95 seconds in the note); P0 is rate-limited; campaigns are throttled at the source.

</details>

**204. How do you classify provider replies?**
<details><summary>Answer</summary>

Success; permanent failure (bad number, 400, APNs 410 Unregistered → delete token, hard bounce → suppress) never retried; temporary failure (5xx, 429) retried with exponential back-off and jitter, then a delay queue and a dead-letter queue.

</details>

**205. What does a circuit breaker do for providers?**
<details><summary>Answer</summary>

After several consecutive failures it stops calling the provider and sends via a backup for a cool-off period; then one probe either closes it (provider healthy) or re-opens it at once.

</details>

**206. How do you send a 100-million-user campaign?**
<details><summary>Answer</summary>

Scheduled jobs per time zone at 10:00 local, each spread over a window, audience resolved per batch through the router, with a kill switch; peak drops from 27,778/s to 5,556/s in the note's example.

</details>

**207. What are the key APNs and FCM limits?**
<details><summary>Answer</summary>

Payloads 4,096 bytes (APNs VoIP 5,120); apns-collapse-id up to 64 bytes; APNs priority 10/5/1 and one stored notification per app while offline; FCM TTL up to 4 weeks (the default) and at most 4 collapse keys per device.

</details>

**208. What does Gmail require of bulk senders (5,000+ a day, since February 2024)?**
<details><summary>Answer</summary>

SPF, DKIM and DMARC; spam rate under 0.3% (aim for under 0.1%); one-click unsubscribe for marketing mail, honoured within 48 hours.

</details>

**209. How are SMS messages charged?**
<details><summary>Answer</summary>

Per part: 160 GSM-7 characters in one message or 153 per part when split; any Unicode character (one emoji) switches to 70, or 67 per part, often doubling the cost.

</details>

**210. How do tracking and multi-region work?**
<details><summary>Answer</summary>

Status events (accepted, held, sent, delivered, opened, failed) go to a stream and are written off the hot path with 90-day expiry; users have home regions, and dedupe and sent records are replicated so failover doesn't resend.

</details>

## System Design Day 15: Design file storage and sync  
> **In one line:** recall the file storage and sync design and every choice inside it.
>
> **Picture:** a filing cabinet with a twin in every room.

_Source: `day-15-file-storage.md` and `day-15-practice-problems.md`_

**211. What are the key requirements of file storage and sync?**
<details><summary>Answer</summary>

Upload and download any size (resumable), folders, sync across devices including offline edits, sharing by person or link, versions and restore; changes visible within seconds; never lose data; low cost per byte; hundreds of millions of users.

</details>

**212. What do the estimates look like at 500 million users with 10 GB each?**
<details><summary>Answer</summary>

5 EB logical, 4 EB after 20% dedupe; 12 EB of disk with 3 copies vs 6 EB with erasure coding; 400 TB/day uploaded (37 Gbit/s average, 111 peak); 5,787 file changes/s; 1 trillion 4 MB blocks with a 64 TB index; 750 TB of metadata.

</details>

**213. How does an upload work?**
<details><summary>Answer</summary>

Split into 4 MB blocks, SHA-256 each, ask which hashes the server lacks, upload only those (the server re-hashes), then commit the blocklist with the base revision; blocks are stored before the commit, and the commit makes the version visible.

</details>

**214. How does Dropbox compute a file's content hash?**
<details><summary>Answer</summary>

Split into 4 MB (4,194,304-byte) blocks, SHA-256 each block, concatenate the binary hashes, and SHA-256 the result.

</details>

**215. Why content-defined chunking?**
<details><summary>Answer</summary>

Fixed blocks shift after an insertion so every block looks new; cutting where a rolling hash hits a target keeps boundaries with the content, so only nearby chunks change (1 new instead of 9 in the note).

</details>

**216. How do resumable uploads work, and what are the real limits?**
<details><summary>Answer</summary>

An upload session tracks received parts; after a drop the client asks what arrived and sends only the rest. Dropbox: 150 MB per request, 350 GB per file, sessions last 48 hours. S3 multipart: up to 10,000 parts of 5 MiB to 5 GiB, objects up to 48.8 TiB.

</details>

**217. How do devices sync?**
<details><summary>Answer</summary>

Each namespace has a journal with increasing sequence numbers; a device keeps a cursor, asks for changes after it in pages (final state per path), downloads missing blocks, and long-polls to learn when to ask again; a cursor older than the trimmed journal gets a reset and full re-list.

</details>

**218. How are conflicts resolved?**
<details><summary>Answer</summary>

Commits carry a base revision and the server does compare-and-set; a stale edit becomes a conflicted copy, identical content is a no-op, and a delete based on an old revision is rejected.

</details>

**219. Why put a namespace's files, versions and journal on one shard?**
<details><summary>Answer</summary>

A commit (new version, journal entry, latest pointer) becomes one local transaction, and the journal has one clear order without global coordination.

</details>

**220. How do permissions work on a folder tree?**
<details><summary>Answer</summary>

Grants on folders are inherited; the effective level is the strongest grant on the item or any ancestor (direct or via a group), or a valid unexpired link; path matching must respect folder boundaries (/teamwork is not under /team).

</details>

**221. Why are shared folders separate namespaces?**
<details><summary>Answer</summary>

Each member mounts the namespace in their tree; membership with a role answers most permission checks in one lookup, and the namespace has its own journal for sync.

</details>

**222. Replication or erasure coding?**
<details><summary>Answer</summary>

Three copies: 3× space, survive 2 losses, cheap rebuilds; RS(6,3): 1.5× space, survive 3 losses, rebuild reads 6 pieces. Hot new data replicated, cold data erasure-coded; $360 million a year saved in the 4 EB example.

</details>

**223. How are deleted files and old versions cleaned up?**
<details><summary>Answer</summary>

Deletes and edits create revisions; old revisions expire after the retention period; a garbage collector frees blocks no longer referenced by any revision, after a grace period for in-progress uploads.

</details>

**224. What is the risk of cross-user deduplication?**
<details><summary>Answer</summary>

An instant upload reveals that someone else already stores that file; limit dedupe to one user or team, or always upload.

</details>

**225. What happens during failures?**
<details><summary>Answer</summary>

Clients keep working offline and retry; blocks are immutable so replicating them is safe; metadata shards fail over to replicas continuing the journal's sequence; if notifications fail, devices fall back to polling.

</details>

## System Design Day 16: Design a ride-sharing service  
> **In one line:** recall the ride-sharing design and every choice inside it.
>
> **Picture:** a taxi control room with a live pin board.

_Source: `day-16-ride-sharing.md` and `day-16-practice-problems.md`_

**226. What are the key requirements of a ride-sharing service?**
<details><summary>Answer</summary>

Request a ride, see nearby cars and an upfront price, match within seconds, live tracking, trip states, payment and ratings; never two trips per driver; partitioned city by city; 25 million trips a day.

</details>

**227. What do the estimates look like?**
<details><summary>Answer</summary>

1.5 million drivers reporting every 4 s = 375,000 updates/s at peak (37.5 MB/s); 289 requests/s average, 868 at peak; 8,681 ETAs/s; 300 MB of live state; 1.3 TB/day of location history.

</details>

**228. Where do live driver locations live, and why?**
<details><summary>Answer</summary>

In memory, sharded by city and cell, newest reading only; they're stale in seconds, so a database would waste 375,000 writes a second; every ping also goes to Kafka for history.

</details>

**229. How do you search a grid for the n nearest drivers?**
<details><summary>Answer</summary>

Search the rider's cell, then rings of cells; stop only when the n-th best distance is at most k × cell size (the nearest point of ring k + 1); then re-rank by road ETA.

</details>

**230. Why hexagons (H3)?**
<details><summary>Answer</summary>

All 6 neighbours are equidistant, rings approximate circles; 16 resolutions with 7 children per cell; 64-bit ids; res 9 cells are 0.105 km² with neighbours about 350 m apart; a k-ring has 1 + 3k(k + 1) cells; 12 pentagons per resolution.

</details>

**231. Greedy or batched matching?**
<details><summary>Answer</summary>

Greedy gives each request its nearest free driver; batching a second or two and minimising total ETA serves everyone better (11 vs 15 total minutes, worst wait 5 vs 8 in the note); solved with the Hungarian algorithm or min-cost flow.

</details>

**232. How do you handle out-of-order location updates?**
<details><summary>Answer</summary>

Compare the reading's timestamp with the stored one and ignore anything not newer; arrival order doesn't matter.

</details>

**233. How do you drop drivers whose app died?**
<details><summary>Answer</summary>

A staleness cut-off: drivers not heard from for 30 seconds are excluded; apps send heartbeats even when stationary.

</details>

**234. How do offers work?**
<details><summary>Answer</summary>

One driver at a time with a 15-second timeout; decline moves on at once, silence or a late reply at the timeout; drivers holding another offer or trip are skipped; widen the search when candidates run out.

</details>

**235. How do you stop one driver getting two trips?**
<details><summary>Answer</summary>

Hold the driver while an offer is pending, and assign with a compare-and-set: update the driver's trip only if it is still empty and the offer is still theirs.

</details>

**236. How does surge pricing work?**
<details><summary>Answer</summary>

Per area (H3 res 7 or 8) per minute, demand ÷ supply sets a target multiplier, smoothed toward it, smoothed across neighbours, capped, and locked into the rider's quote.

</details>

**237. Why ETA rather than straight-line distance?**
<details><summary>Answer</summary>

Roads, rivers and one-way streets: the driver 0.4 km away was 15 minutes away and the one 1.5 km away was 4 in the note; use shortest paths on a road graph with live weights.

</details>

**238. How do routing engines answer thousands of ETAs a second?**
<details><summary>Answer</summary>

Precomputed shortcuts (contraction hierarchies) or partitions, plus many-to-one searches from the rider instead of one query per driver (6 vs 40 cores in the practice set).

</details>

**239. How is the system partitioned?**
<details><summary>Answer</summary>

By city (or region in a big city): gateways, live state, matching and surge run together with a standby data centre; trips are in a replicated database.

</details>

**240. How do you make trips and payments safe to retry?**
<details><summary>Answer</summary>

An idempotency key on the ride request, conditional transitions for every trip action, and the trip id as the payment's idempotency key.

</details>

## System Design Day 17: Design a payment system  
> **In one line:** recall the payment design and every choice inside it.
>
> **Picture:** a careful cashier with a stamped slip book and a balanced ledger.

_Source: `day-17-payment-system.md` and `day-17-practice-problems.md`_

**241. What are the key requirements of a payment system?**
<details><summary>Answer</summary>

Charge exactly once, never lose or create money, refunds, payouts and many currencies, full audit, and correctness over availability; 50 million payments a day.

</details>

**242. What do the estimates look like?**
<details><summary>Answer</summary>

579 payments/s average and 5,787 at peak, 17,361 PSP calls/s with retries; 200 million ledger lines a day (40 GB, 102 TB over 7 years); a 0.01% error on $2 billion a day is $200,000 a day.

</details>

**243. How does an idempotency key stop double charges?**
<details><summary>Answer</summary>

The first request with a key is stored with its response; a retry with the same key and body gets the saved response, a retry while it's running gets 409, and the same key with a different body gets 422.

</details>

**244. How long does Stripe keep idempotency keys, and how long can they be?**
<details><summary>Answer</summary>

Keys can be up to 255 characters and may be pruned once they're at least 24 hours old; after that a reused key counts as new.

</details>

**245. What do you do when the PSP call times out?**
<details><summary>Answer</summary>

The outcome is unknown: mark the payment "processing", then retry with the same idempotency key or query the PSP by reference; never tell the user it failed.

</details>

**246. What is a double-entry ledger?**
<details><summary>Answer</summary>

Every transaction debits and credits accounts by equal amounts so its legs sum to zero; lines are append-only, corrections are new transactions, and balances are derived from lines.

</details>

**247. What is authorise and capture, and how long does a hold last?**
<details><summary>Answer</summary>

Authorisation reserves money and capture takes it. With Stripe, online holds usually last 7 days (Visa merchant-initiated 4 days 18 hours); in person, Visa 4 days 18 hours and Mastercard, Amex and Discover 2 days.

</details>

**248. What is daily reconciliation?**
<details><summary>Answer</summary>

Matching our ledger against the PSP's settlement file and the bank's deposits by reference; breaks are timing, missing, duplicate, wrong amount or unknown to us, and each becomes a case.

</details>

**249. How do you handle PSP webhooks?**
<details><summary>Answer</summary>

Verify the signature, deduplicate by event id, apply only forward state moves, return 200 quickly; Stripe retries for up to 3 days and doesn't guarantee order.

</details>

**250. What is the outbox pattern?**
<details><summary>Answer</summary>

Write the event to an outbox table in the same transaction as the state change; a relay publishes it to Kafka; consumers deduplicate by event id.

</details>

**251. How should money be stored?**
<details><summary>Answer</summary>

As 64-bit integers in the currency's minor unit with the currency code (USD 2 digits, JPY 0, BHD 3); never floating point (ten 0.10s sum to 0.9999999999999999).

</details>

**252. How do you split $100 three ways?**
<details><summary>Answer</summary>

Largest remainder: floor each share and give the leftover cents to the largest remainders, ties by position: 3334, 3333, 3333.

</details>

**253. How do refunds and chargebacks work in the ledger?**
<details><summary>Answer</summary>

Both are new reversing transactions; refunds are limited to captured minus earlier refunds, and chargebacks take money back from the seller's balance plus a fee.

</details>

**254. How do you keep card numbers safe?**
<details><summary>Answer</summary>

Hosted fields or the PSP's SDK send card numbers straight to the PSP, and we store only tokens, which keeps our servers out of most PCI DSS scope.

</details>

**255. When must you not fail over to another PSP?**
<details><summary>Answer</summary>

When the first attempt's outcome is unknown: it may have succeeded, so failing over could charge twice; fail over only new payments.

</details>

## System Design Day 18: Design search autocomplete  
> **In one line:** recall the autocomplete design and every choice inside it.
>
> **Picture:** a librarian with a pocket card for every prefix.

_Source: `day-18-search-autocomplete.md` and `day-18-practice-problems.md`_

**256. What are the key requirements of search autocomplete?**
<details><summary>Answer</summary>

Top 5 to 10 completions per keystroke within about 100 ms end to end, trends within minutes, policy filtering, language and region, optional personalisation and typo tolerance; degrade quietly.

</details>

**257. What do the estimates look like?**
<details><summary>Answer</summary>

1 billion searches a day × 6 requests = 69,444/s average and 138,889/s at peak; the index is at most about 14 GB (fits in memory); 50 GB of query logs a day.

</details>

**258. Which data structure answers a prefix fastest?**
<details><summary>Answer</summary>

A trie with the top-k completions cached at every node: walk one step per typed letter and read the node's list.

</details>

**259. How are the top-k lists built?**
<details><summary>Answer</summary>

Bottom-up: each node keeps the best k of its own query plus its children's lists; anything off a child's list is beaten by k queries in that child.

</details>

**260. What's the sorted-list alternative?**
<details><summary>Answer</summary>

Keep queries sorted; a prefix's completions form one range found by two binary searches; cheap for long prefixes, so cache answers for short ones.

</details>

**261. How do you rank by what's popular now?**
<details><summary>Answer</summary>

Decayed counts: each search's weight halves every half-life (a 3-hour half-life put "final score" ahead of "weather" despite 1,800 vs 2,400 raw searches); count distinct users.

</details>

**262. How do trends appear within minutes?**
<details><summary>Answer</summary>

A streaming job keeps a small trending layer per prefix and region, updated every minute and merged with the main index using a boost.

</details>

**263. How is a new index rolled out?**
<details><summary>Answer</summary>

Built offline as an immutable snapshot, checked, versioned, loaded beside the old one and switched atomically; rollback is switching back.

</details>

**264. Where are blocked suggestions filtered?**
<details><summary>Answer</summary>

At build time and again at serve time, after merging the layers, matching normalised text and close variations.

</details>

**265. How would you shard the index?**
<details><summary>Answer</summary>

Usually not at all (full copies plus replicas); otherwise by language and region, then prefix ranges cut by measured traffic, not equal letter ranges (37 vs 11 in the example).

</details>

**266. What does the client do to cut load?**
<details><summary>Answer</summary>

Debounce 100 to 200 ms, cache answers by prefix, drop stale replies, and let a CDN serve public answers (9 keystrokes became 2 requests and 1 cache hit).

</details>

**267. How do you tolerate typos?**
<details><summary>Answer</summary>

Allow one edit after 3 or more letters (Elasticsearch's default fuzzy minimum is 3), measured against the closest prefix of each candidate, with exact matches ranked first.

</details>

**268. What does Elasticsearch say about its completion suggester?**
<details><summary>Answer</summary>

It's optimised for speed with in-memory structures that are costly to build, returns 5 suggestions by default, and works best on a single-shard index.

</details>

**269. What inputs does Google list for its predictions?**
<details><summary>Answer</summary>

The query's language and location, trending interest, and your past searches; policy-breaking predictions and close variations are removed.

</details>

**270. How do you protect privacy in suggestions?**
<details><summary>Answer</summary>

Only suggest queries searched by many distinct users, keep personalised answers out of shared caches, and let users delete their history.

</details>

## System Design Day 19: Design a distributed job scheduler  
> **In one line:** recall the job scheduler design and every choice inside it.
>
> **Picture:** a station office that pulls each minute's cards and checks every porter comes back.

_Source: `day-19-distributed-job-scheduler.md` and `day-19-practice-problems.md`_

**271. What are the key requirements of a distributed job scheduler?**
<details><summary>Answer</summary>

Cron (with time zone), interval and one-off jobs, started within seconds; retries with back-off; policies for missed and overlapping runs; history; at-least-once runs made safe by idempotency; 700 million runs a day.

</details>

**272. What do the estimates look like?**
<details><summary>Answer</summary>

700 million runs a day = 8,102/s average; without jitter 2.9 million runs land in second 0 of an hour (48,611/s if spread over a minute); 50 GB of job definitions; 140 GB of run history a day.

</details>

**273. How do schedulers find due jobs?**
<details><summary>Answer</summary>

Each job stores `next_run_at`, indexed or in minute buckets; every tick each shard's owner reads due rows up to a batch, creates runs, enqueues them and sets the next time.

</details>

**274. What two knobs cause lateness?**
<details><summary>Answer</summary>

Batch size (capacity: batch 1 left jobs 18 s late) and tick length (granularity: a 10 s tick still left 9 s; a 1 s tick removed it).

</details>

**275. How is the next fire time computed?**
<details><summary>Answer</summary>

From the scheduled time, not from "now", in the job's own time zone, with a rule for local times skipped or repeated by daylight saving.

</details>

**276. What is a lease, and how does it relate to SQS?**
<details><summary>Answer</summary>

Time a worker may hold a run before others can take it; heartbeats extend it. SQS's visibility timeout is the same idea: 30 s by default, extendable up to 12 hours from first receipt.

</details>

**277. Why fencing tokens?**
<details><summary>Answer</summary>

A worker can stall past its lease without knowing; each new lease has a higher token, and writes with an old token are rejected where the effect happens.

</details>

**278. What are the missed-run policies?**
<details><summary>Answer</summary>

Catch up (rate-limited), run only the latest, or skip anything older than a deadline; Kubernetes starts only the most recent run after more than 100 missed schedules.

</details>

**279. What are the overlap policies, and their failure modes?**
<details><summary>Answer</summary>

Allow (runs pile up), Forbid (runs silently dropped), Replace (a job longer than its interval never finishes); Kubernetes' default is Allow.

</details>

**280. How do you handle the top-of-the-hour herd?**
<details><summary>Answer</summary>

Stable jitter from a hash of the job id within a window, odd minutes, workers scaled for the peak, and per-tenant quotas.

</details>

**281. What retry schedule is sensible?**
<details><summary>Answer</summary>

Exponential back-off with a cap and jitter (30, 60, 120, 240, 480, 600 s), a maximum number of attempts, then a dead-letter queue and an alert.

</details>

**282. Can a scheduler guarantee exactly-once?**
<details><summary>Answer</summary>

No: at-least-once delivery plus once-only effects, using the unique run key (job id, scheduled time) as the idempotency key downstream; Kubernetes also asks for idempotent Jobs.

</details>

**283. How do you keep schedulers highly available?**
<details><summary>Answer</summary>

One owner per shard via a lease in etcd or ZooKeeper; a new owner continues from `next_run_at`; unique run keys absorb overlap at handover.

</details>

**284. How does a scheduler avoid clock problems?**
<details><summary>Answer</summary>

Use the database's time or a synchronised clock with a margin, store each job's time zone, and alert on lateness; Kubernetes' missed-times warning suggests checking clock skew.

</details>

**285. How do dependencies work?**
<details><summary>Answer</summary>

A workflow is a DAG; a task's run is created when all parents' runs for the same logical date succeed; failures block children and alert.

</details>

## Mocks: web crawler, video streaming, ticket booking, monitoring  
> **In one line:** recall the new problem from each mock and the idea that solves it.
>
> **Picture:** four mystery boxes opened with the same kitchen tools.

_Source: `revision/mock-01.md` to `revision/mock-04.md`_

**286. Why does a crawler keep one queue per host?**
<details><summary>Answer</summary>

So each host is fetched politely (for example once a second) without a big site blocking the others; a heap of next-allowed times picks the host that is ready soonest. In Mock 1, 12 URLs from 3 hosts finished at 5 s instead of 9 s.

</details>

**287. How do robots.txt rules decide between Allow and Disallow (RFC 9309)?**
<details><summary>Answer</summary>

The most specific match (the rule with the most octets) wins; if an allow and a disallow rule are equivalent, allow should win; no matching rule means allowed.

</details>

**288. What must a crawler do when robots.txt returns a 5xx error?**
<details><summary>Answer</summary>

Treat it as complete disallow (RFC 9309) and back off; cache a fetched robots.txt for no more than 24 hours unless it is unreachable.

</details>

**289. How much memory does a Bloom filter need for 10 billion URLs at 1% false positives?**
<details><summary>Answer</summary>

About 9.6 bits per item, so roughly 12 GB with 7 hash functions, versus 80 GB for 8-byte hashes.

</details>

**290. How is a one-hour video transcoded in minutes?**
<details><summary>Answer</summary>

Split it at key frames into chunks and encode every chunk at every rung in parallel: 5,400 tasks over 200 workers took 162 s instead of 540 minutes, with low rungs first so it is watchable sooner.

</details>

**291. What segment length and key-frame interval does Apple's HLS authoring spec recommend?**
<details><summary>Answer</summary>

Target durations should be 6 seconds, and key frames (IDRs) should be present every two seconds; every video segment must start with an IDR frame.

</details>

**292. How does adaptive bitrate playback choose a rung?**
<details><summary>Answer</summary>

From measured throughput with a safety margin and the buffer level: pick the highest rung under about 80% of throughput and step down when the buffer is thin. In Mock 2 it stalled 5.4 s against 57.9 s for always-top-quality.

</details>

**293. What protects an origin when a video goes viral?**
<details><summary>Answer</summary>

CDN edges plus a mid-tier shield cache with request coalescing, so each segment is fetched from the origin once per tier, not once per edge miss.

</details>

**294. How do you make sure a seat is never sold twice?**
<details><summary>Answer</summary>

Conditional writes in the database: hold only if the seat is free or its hold has expired, and sell only if the hold is still yours and unexpired; check the affected row count.

</details>

**295. In what order should a ticket purchase touch payment?**
<details><summary>Answer</summary>

Hold the seats, authorise the card, sell (conditional write), then capture; if the sale fails, void the authorisation.

</details>

**296. How does a waiting room decide how fast to admit people?**
<details><summary>Answer</summary>

By checkout capacity using Little's law: 20,000 checkout slots ÷ 4 minutes each = about 83 people a second; positions beyond the remaining orders are told early that tickets will likely be gone.

</details>

**297. What is metric cardinality and why does it matter?**
<details><summary>Answer</summary>

The number of distinct series: the product of label values. 400,000 series became 400 billion when a user_id label with a million values was added, which no store can hold.

</details>

**298. How do you combine average latency from two servers?**
<details><summary>Answer</summary>

Weight by request count: keep sum and count and divide at query time. Averaging the averages gave 250 ms instead of the true 130 ms.

</details>

**299. What do Prometheus's `for` and `keep_firing_for` clauses do?**
<details><summary>Answer</summary>

`for` keeps a new alert pending until the condition has held for that long; `keep_firing_for` keeps it firing for a while after the condition was last met, to stop flapping. In Mock 4 they turned 4 pages into 1.

</details>

**300. How much space does Prometheus use per sample, and how does it store recent data?**
<details><summary>Answer</summary>

About 1–2 bytes per sample on average; recent samples sit in an in-memory head block protected by a write-ahead log, cut into two-hour blocks that are later compacted. Retention defaults to 15 days.

</details>

**301. How do you watch the monitoring system itself?**
<details><summary>Answer</summary>

Run it on separate infrastructure, add a small independent meta-monitor, and a dead man's switch alert that pages when it stops firing.

</details>
