# System Design Scenario Bank: 113 production and interview scenarios

**What this is:** situations a system designer meets in interviews and at work, grouped by area. Each one is written the same way, in plain words:
- **Situation:** what you see or what someone tells you.
- **Clues:** the evidence that points the way.
- **Investigate:** the steps, in order, that find the cause quickly.
- **Root cause:** what was really wrong.
- **Fix:** the change.
- **Prevent:** how to stop it happening again.

**How to use it:** read the situation, cover the rest, and say out loud how you would investigate before you look. Interviewers care most about the *order* of your steps: evidence first, one change at a time, then prevention. The two programs were run with JDK 21 and their output is shown. Numbers come from the day notes; anything else is marked *(assumption)*.

**A method that works for almost every scenario:**
1. **Find when it started** and what changed then (deploy, config, traffic, data, a dependency).
2. **Look at the four golden signals** for the affected path: latency percentiles, traffic, errors, saturation.
3. **Follow one slow or failed request** through a trace to the box where time or errors pile up.
4. **Stop the bleeding** (roll back, shed load, fail over), then find the cause.
5. **Fix the cause, not the symptom,** and add a test, an alert or a limit so it can't recur quietly.

Related notes: [Day 1](../day-01-interview-approach-and-estimation.md) to [Day 9](../day-09-observability-reliability.md) (concepts), [Day 10](../day-10-url-shortener.md) to [Day 19](../day-19-distributed-job-scheduler.md) (classic designs), [mocks 1–4](mock-01.md), and the [master sheet](system-design-master-sheet.md).

**Areas:** A. Interview traps · B. Load balancing and scaling · C. Caching · D. Databases, replication and sharding · E. Consistency and concurrency · F. Queues and events · G. Rate limits and APIs · H. Reliability and observability · I. Classic designs, Days 10–14 · J. Classic designs, Days 15–19 · K. Mock problems

---

## A. Interview traps
> **In one line:** most interview stumbles come from skipping requirements, skipping numbers, or never stating a trade-off.
>
> **Picture:** a driving test failed in the first minute for not checking the mirrors.

### A1. The interviewer says "Design Twitter" and nothing else
- **Situation:** a huge, vague prompt and 45 minutes.
- **Clues:** "Twitter" covers posting, feeds, search, DMs, ads and trends.
- **Investigate:** ask which features matter (post, follow, home feed?), how many users, how fresh, which devices.
- **Root cause:** the risk is designing everything shallowly.
- **Fix:** agree on 2–3 core features, write non-functional goals (feed p99 under 300 ms, a few seconds stale is fine), and say what is out of scope.
- **Prevent:** always spend the first 5 minutes on requirements, even when the prompt sounds familiar.

### A2. You drew boxes, and the interviewer asks "why a cache?"
- **Situation:** you added Redis by habit and can't justify it.
- **Clues:** no read/write numbers on the board.
- **Investigate:** compute reads/s, writes/s and the read:write ratio.
- **Root cause:** design before estimates.
- **Fix:** "Reads are 100× writes, so a cache with a 90% hit ratio cuts DB reads tenfold; we accept a few seconds of staleness."
- **Prevent:** end every estimate with "so this decides…".

### A3. Your estimate is off by 1,000×
- **Situation:** you said 50 TB a day; the interviewer frowns.
- **Clues:** units mixed (KB vs MB) or days vs seconds.
- **Investigate:** redo it slowly with units written next to every number.
- **Root cause:** a dropped ×1,000 step.
- **Fix:** say the correction out loud; interviewers reward catching your own mistake.
- **Prevent:** write units on every line; 1 day ≈ 10^5 s; 1M/day ≈ 12/s.

### A4. "What happens if this box dies?" and you have no answer
- **Situation:** a single database, a single load balancer, a single queue.
- **Clues:** each box appears once.
- **Investigate:** walk every box: what users see when it fails, how it recovers.
- **Root cause:** availability never discussed.
- **Fix:** replicas with failover, a pair of load balancers, a replicated queue; state what is lost (the async replication window).
- **Prevent:** add a failure pass to the wrap-up checklist.

### A5. You chose a database and the interviewer asks "why not the other one?"
- **Situation:** you said "Cassandra" or "Postgres" with no reason.
- **Clues:** no access patterns written down.
- **Investigate:** list the queries: by key? ranges? joins? transactions?
- **Root cause:** brand before requirements.
- **Fix:** "Payments need transactions and constraints, so a relational database; the message history is append-heavy and read by conversation, so a wide-column store partitioned by conversation."
- **Prevent:** choose stores by access pattern and consistency need, and use the trade-off sentence.

### A6. You ran out of time before the deep dive
- **Situation:** 30 minutes on requirements and boxes, nothing on the hard part.
- **Clues:** no clock checks.
- **Investigate:** compare with the plan: 5 + 5 + 5 + 10 + 15 + 5.
- **Root cause:** no time-boxing.
- **Fix:** jump to the hard part now: "The interesting problem here is fan-out; let me go deep on that."
- **Prevent:** glance at the clock at each step; ask "which part would you like me to dive into?"

### A7. The interviewer pushes back on your choice
- **Situation:** "Wouldn't fan-out on read be simpler?"
- **Clues:** they may be testing whether you can weigh options, not saying you are wrong.
- **Investigate:** compare both with numbers: reads/s vs inserts/s.
- **Root cause:** none yet; this is a discussion.
- **Fix:** give the trade-off honestly, then decide (often a hybrid).
- **Prevent:** prepare two options for every major decision.

### A8. You can't remember a number
- **Situation:** "How fast is an SSD read?" and you blank.
- **Clues:** you know the order of magnitude.
- **Investigate:** reason from what you know: memory ~100 ns, network in a datacenter ~0.5 ms, SSD in between.
- **Root cause:** none; exact numbers matter less than orders of magnitude.
- **Fix:** "About 100–200 microseconds; within 10× is fine for this decision."
- **Prevent:** reread the [master sheet](system-design-master-sheet.md) numbers before interviews.

---

## B. Load balancing and scaling
> **In one line:** scale out only works when servers are stateless and the balancer sends work by load, not by turn.
>
> **Picture:** supermarket tills: more tills help only if shoppers can go to any till, and to the shortest line.

### B1. One server is always busier than the others
- **Situation:** the same server runs hot after each deploy.
- **Clues:** round robin with mixed request costs, or a half-speed server.
- **Investigate:** compare per-server latency and in-flight requests; check instance types.
- **Root cause:** round robin ignores load; the Day 2 simulation showed queues growing without limit on a slow server.
- **Fix:** least outstanding requests or power of two choices.
- **Prevent:** load-aware balancing by default; alert on per-server skew.

### B2. Users are logged out when a server is replaced
- **Situation:** every deploy logs some users out.
- **Clues:** sessions stored in server memory; sticky sessions.
- **Investigate:** find where session state lives.
- **Root cause:** stateful servers.
- **Fix:** sessions in Redis or a signed token; servers become interchangeable.
- **Prevent:** a "no local state" rule; kill a random server in staging.

### B3. Autoscaling adds servers, but errors continue for minutes
- **Situation:** traffic doubles at 9 AM; new servers arrive late.
- **Clues:** start-up and warm-up take minutes; the scaling metric lags.
- **Investigate:** time from alarm to healthy instance.
- **Root cause:** reactive scaling slower than the ramp.
- **Fix:** keep headroom, raise minimums, scheduled scaling before known peaks.
- **Prevent:** scale out fast, scale in slowly; load-test the ramp.

### B4. Adding one cache server makes the database collapse
- **Situation:** you went from 4 to 5 cache nodes and the DB spiked.
- **Clues:** keys placed with `hash mod N`.
- **Investigate:** cache hit ratio right after the change.
- **Root cause:** mod N moved N/(N+1) of keys (about 80%), so most reads missed.
- **Fix:** consistent hashing with virtual nodes (moves ~1/(N+1)).
- **Prevent:** never place keys with mod N on a cluster that resizes.

### B5. The service scales, but throughput stops growing
- **Situation:** 10 → 20 servers gives only 10% more throughput.
- **Clues:** all servers wait on one lock, one database row, or one leader.
- **Investigate:** find the shared resource with the highest saturation.
- **Root cause:** contention (the USL α term) or coherency costs.
- **Fix:** remove the shared point: shard it, batch it, or cache it.
- **Prevent:** load-test at 2× and 4× and plot throughput per server.

### B6. Requests fail during every deploy
- **Situation:** a spike of 502s for a minute at each release.
- **Clues:** servers are killed while requests are in flight; new ones get traffic before they are ready.
- **Investigate:** compare deploy timeline with errors; check readiness and draining.
- **Root cause:** no connection draining and no readiness gate.
- **Fix:** readiness probes, draining (ALB default 300 s), graceful shutdown.
- **Prevent:** a deploy smoke test that watches error rate.

### B7. A health check takes down the whole fleet
- **Situation:** the database blips; every server is marked unhealthy and removed.
- **Clues:** the health check calls the database.
- **Investigate:** read what the health endpoint checks.
- **Root cause:** a deep dependency check in liveness/health.
- **Fix:** liveness checks only the process; readiness may check dependencies; if all targets fail, balancers should fail open.
- **Prevent:** separate liveness and readiness; review health endpoints.

### B8. DNS failover takes 20 minutes
- **Situation:** a region fails, DNS is updated, users keep hitting the dead region.
- **Clues:** clients and resolvers cache answers beyond the TTL.
- **Investigate:** measure traffic to the old region after the switch.
- **Root cause:** DNS caching.
- **Fix:** anycast or a global load balancer in front; short TTLs help only partly.
- **Prevent:** rehearse regional failover.

### B9. One customer's batch job slows everyone
- **Situation:** a big tenant's export hogs workers.
- **Clues:** latency rises for all tenants at the same time as one tenant's spike.
- **Investigate:** requests and CPU per tenant.
- **Root cause:** no isolation.
- **Fix:** per-tenant limits and concurrency caps; a separate pool for bulk work (bulkheads).
- **Prevent:** quotas per tenant from day one.

---

## C. Caching
> **In one line:** caches fail by being stale, by being cold, by stampeding, or by one key being too hot.
>
> **Picture:** a fridge: great until the milk goes off, the fridge is empty after a power cut, or everyone opens it at once.

### C1. Users see an old price for hours after an update
- **Situation:** the database is right, the page is wrong.
- **Clues:** cache entries without TTLs; updates don't delete keys.
- **Investigate:** read the key's TTL and the write path.
- **Root cause:** no invalidation.
- **Fix:** delete the key on write (cache-aside) and put a TTL on everything.
- **Prevent:** TTLs required by the cache client wrapper.

### C2. The database falls over every hour on the hour
- **Situation:** periodic DB spikes and timeouts.
- **Clues:** many keys set with the same TTL at the same moment.
- **Investigate:** count cache misses per second over time.
- **Root cause:** synchronised expiry causing a stampede.
- **Fix:** TTL jitter, single flight per key, stale-while-revalidate.
- **Prevent:** jitter by default in the cache wrapper.

The program below shows why single flight matters when a hot key expires and 1,000 requests arrive in the same 50 ms rebuild window *(assumption)*:

```java
public class Stampede {                                                         // database calls when a hot key expires
    public static void main(String[] args) {                                    // one hot key
        int requestsDuringRebuild = 1_000;                                      // (assumption) arrivals while the value is rebuilt
        int withoutSingleFlight = requestsDuringRebuild;                        // every miss queries the database
        int withSingleFlight = 1;                                               // one rebuilds, the rest wait for it
        int withStaleWhileRevalidate = 1;                                       // one rebuilds, the rest get the old value now
        System.out.println("no protection:          " + withoutSingleFlight + " DB queries"); // the stampede
        System.out.println("single flight:          " + withSingleFlight + " DB query, " + (requestsDuringRebuild - 1) + " wait ~50 ms"); // coalesced
        System.out.println("stale-while-revalidate: " + withStaleWhileRevalidate + " DB query, nobody waits"); // served stale
    }                                                                           // end main
}                                                                               // end class
```

```text
no protection:          1000 DB queries
single flight:          1 DB query, 999 wait ~50 ms
stale-while-revalidate: 1 DB query, nobody waits
```

### C3. Stale value comes back right after an update
- **Situation:** an update is visible, then the old value reappears.
- **Clues:** a slow reader set the cache after the writer deleted it.
- **Investigate:** trace the read-miss and write timelines.
- **Root cause:** the stale-set race in cache-aside.
- **Fix:** leases or version checks on set; short TTLs as a backstop.
- **Prevent:** versioned keys for immutable data.

### C4. One cache node is at 100% CPU, the rest idle
- **Situation:** a viral item's key lives on one node.
- **Clues:** per-key request counts show one key dominating.
- **Investigate:** hot-key sampling on the node.
- **Root cause:** a hot key.
- **Fix:** a small in-process cache in front, or replicate the key under several names.
- **Prevent:** hot-key detection and automatic local caching.

### C5. A flood of requests for ids that don't exist hits the database
- **Situation:** a bot asks for random ids.
- **Clues:** high miss ratio, all for missing rows.
- **Investigate:** check whether misses are for existing keys.
- **Root cause:** cache penetration: missing items are never cached.
- **Fix:** negative caching with a short TTL, or a Bloom filter of existing ids; rate-limit the client.
- **Prevent:** validate ids at the edge.

### C6. After a cache cluster restart, the site is down for 20 minutes
- **Situation:** cold cache, DB overloaded.
- **Clues:** DB load = QPS × (1 − hit ratio); at 0% hit ratio it is 10–100× normal.
- **Investigate:** the hit ratio during recovery.
- **Root cause:** the DB was sized for a warm cache only.
- **Fix:** warm up gradually, shed non-critical traffic, admission control on the DB.
- **Prevent:** replicated cache, no full flushes, plan capacity for a cold start.

### C7. Users see another user's data
- **Situation:** a page shows someone else's name.
- **Clues:** the cache key lacks the user id; a CDN cached a personalised page.
- **Investigate:** inspect the key and `Cache-Control` headers.
- **Root cause:** a key missing a dimension, or a private response cached publicly.
- **Fix:** include every dimension in the key; `Cache-Control: private` or `no-store` for personal pages.
- **Prevent:** review cache keys; tests that request as two users.

### C8. A cache write-back loses orders after a crash
- **Situation:** orders acknowledged, then gone after a node died.
- **Clues:** writes go to the cache first and are flushed later.
- **Investigate:** check the write policy.
- **Root cause:** write-back can lose unflushed data.
- **Fix:** write-through or write to the database first for anything that must not be lost.
- **Prevent:** never write-back for money, orders or uniqueness.

### C9. A static file update doesn't reach users
- **Situation:** a new JS file is deployed, browsers keep the old one.
- **Clues:** same file name, long `max-age`.
- **Investigate:** check headers and file names.
- **Root cause:** the CDN and browsers cached the old file.
- **Fix:** versioned (hashed) file names; purge only as a last resort.
- **Prevent:** a build step that fingerprints assets.

### C10. Redis memory is full and writes fail
- **Situation:** "OOM command not allowed".
- **Clues:** the eviction policy is `noeviction` (Redis's default).
- **Investigate:** `maxmemory-policy`, key counts, keys without TTLs.
- **Root cause:** unbounded keys plus no eviction.
- **Fix:** an LRU or LFU eviction policy for cache use, TTLs on keys.
- **Prevent:** memory alerts at 80%; separate instances for cache and for durable data.

---

## D. Databases, replication and sharding
> **In one line:** replicas lag, failovers need fencing, shard keys decide hot spots, and scatter-gather is as slow as the slowest shard.
>
> **Picture:** branch libraries that copy the main catalogue overnight: fine for browsing, risky for "is this book still here?"

### D1. A user updates their profile and still sees the old one
- **Situation:** "my change didn't save" complaints.
- **Clues:** reads go to replicas; replica lag of a few seconds.
- **Investigate:** compare leader and replica values; check lag.
- **Root cause:** read-your-writes broken by replication lag.
- **Fix:** read your own writes from the leader for a short window, or pin the user to the leader after a write.
- **Prevent:** a lag alert; route consistency-sensitive reads explicitly.

### D2. After a failover, two databases both accept writes
- **Situation:** conflicting data after the old leader came back.
- **Clues:** the old leader didn't know it had been replaced.
- **Investigate:** compare leader epochs in the logs.
- **Root cause:** split brain without fencing.
- **Fix:** epochs/fencing tokens; the old leader must step down; reconcile conflicting writes.
- **Prevent:** consensus-based leader election; fencing at storage.

### D3. Writes acknowledged before a crash are missing after failover
- **Situation:** the last few seconds of orders vanished.
- **Clues:** asynchronous replication.
- **Investigate:** compare the old leader's log with the new leader.
- **Root cause:** async replication loses the lag window on failover.
- **Fix:** semi-synchronous replication for critical data, or accept and reconcile.
- **Prevent:** state the RPO per dataset.

### D4. One shard is at 90% CPU, the others at 20%
- **Situation:** uneven shards after launch.
- **Clues:** shard key is a date or a sequential id; or one huge customer.
- **Investigate:** traffic per key range.
- **Root cause:** a hot range (sequential keys) or a hot key.
- **Fix:** hash the key, or split the hot key (sub-keys), or move the big tenant to its own shard.
- **Prevent:** choose high-cardinality, evenly used, immutable shard keys.

### D5. A dashboard query got slow as shards grew to 100
- **Situation:** p99 rose from 50 ms to 1 s.
- **Clues:** the query fans out to every shard.
- **Investigate:** count shards per query; per-shard p99.
- **Root cause:** scatter-gather is as slow as the slowest shard; 1 − 0.99^100 = 63% of queries hit a slow one.
- **Fix:** route by shard key, precompute the aggregate, or hedge slow shard calls.
- **Prevent:** design queries around the shard key.

### D6. Moving to 2× shards takes a week and causes errors
- **Situation:** a resharding project from 8 to 16.
- **Clues:** data placed by `mod N`.
- **Investigate:** fraction of keys that must move.
- **Root cause:** mod N moves almost everything.
- **Fix:** consistent hashing or a directory with many small virtual shards moved one at a time.
- **Prevent:** start with many logical shards on few machines.

### D7. A transfer between two users on different shards half-completes
- **Situation:** money left one account and never arrived.
- **Clues:** two separate shard writes, the second failed.
- **Investigate:** find the pair of ledger entries.
- **Root cause:** no cross-shard atomicity.
- **Fix:** a saga with compensation, or 2PC; for money, a single ledger transaction where possible.
- **Prevent:** keep entities that change together on one shard.

### D8. Ids collide after moving to many writers
- **Situation:** duplicate primary keys.
- **Clues:** each server generates ids from its own counter or timestamp.
- **Investigate:** id generation code.
- **Root cause:** no coordination of id spaces.
- **Fix:** Snowflake ids (41 bits time + 10 bits machine + 12 bits sequence) or counter ranges.
- **Prevent:** refuse to generate when the clock goes backwards.

### D9. Replicas fall hours behind during a backfill
- **Situation:** a big migration; reads become very stale.
- **Clues:** replica apply rate is lower than the leader's write rate.
- **Investigate:** lag over time vs backfill throughput.
- **Root cause:** the backfill writes faster than replicas apply.
- **Fix:** throttle the backfill on replica lag.
- **Prevent:** backfill tools that watch lag automatically.

### D10. The primary database is out of disk
- **Situation:** writes fail at 3 AM.
- **Clues:** log tables and soft-deleted rows grew for years.
- **Investigate:** biggest tables and growth rates.
- **Root cause:** no retention or archiving.
- **Fix:** archive old rows to object storage; free space; add disk.
- **Prevent:** storage estimates with growth, alerts at 70–80%.

---

## E. Consistency and concurrency
> **In one line:** races need conditional writes or locks in the store, clocks can't order events, and each feature picks its own consistency level.
>
> **Picture:** two people editing the same paper form: someone has to check it hasn't changed before writing.

### E1. Two users bought the last item
- **Situation:** stock went to −1.
- **Clues:** "read stock, then write stock − 1" in app code.
- **Investigate:** look for check-then-write.
- **Root cause:** a lost update race.
- **Fix:** `UPDATE … SET stock = stock − 1 WHERE stock >= 1` and check the row count.
- **Prevent:** conditional writes for every limited resource.

### E2. Concurrent edits overwrite each other silently
- **Situation:** "my changes disappeared."
- **Clues:** last-write-wins.
- **Investigate:** version history for the record.
- **Root cause:** no version check.
- **Fix:** optimistic locking with a version number; on conflict, merge or ask the user.
- **Prevent:** version fields on editable records.

### E3. Events from two regions appear in the wrong order
- **Situation:** a delete appears before the create.
- **Clues:** ordering by wall-clock timestamps from different machines.
- **Investigate:** compare timestamps and clock offsets.
- **Root cause:** clock skew.
- **Fix:** order by a sequence from one owner, or use version vectors to detect concurrency.
- **Prevent:** never use wall clocks for ordering across machines.

### E4. A quorum system still returns stale data
- **Situation:** N = 3, W = 1, R = 1; reads miss recent writes.
- **Clues:** R + W = 2 ≤ N.
- **Investigate:** the quorum settings.
- **Root cause:** read and write sets don't overlap.
- **Fix:** R + W > N (for example W = 2, R = 2).
- **Prevent:** document quorum choices per keyspace.

### E5. A 4-node cluster stops after one node dies
- **Situation:** "we added a node for safety and got less."
- **Clues:** majority of 4 is 3; a 2–2 split stops both sides.
- **Investigate:** cluster size and quorum.
- **Root cause:** even-sized consensus groups.
- **Fix:** 3 or 5 nodes (2f + 1 tolerates f failures).
- **Prevent:** odd cluster sizes only.

### E6. The like count jumps up and down between refreshes
- **Situation:** users see 1,203 then 1,198.
- **Clues:** reads hit different replicas.
- **Investigate:** which replica served each read.
- **Root cause:** no monotonic reads.
- **Fix:** pin a session to one replica; for counts this may simply be acceptable.
- **Prevent:** choose consistency per feature; eventual is fine for counts.

### E7. A distributed lock didn't stop two workers
- **Situation:** a job ran twice although it took a lock.
- **Clues:** a long GC pause; the lock expired while the worker was paused.
- **Investigate:** worker logs around the pause.
- **Root cause:** a lease expired, but the paused worker carried on.
- **Fix:** fencing tokens checked by the resource being changed.
- **Prevent:** never trust a lock alone for correctness.

### E8. Offline edits on two phones conflict
- **Situation:** a shared shopping list loses items.
- **Clues:** last-write-wins merge.
- **Investigate:** both devices' change logs.
- **Root cause:** concurrent edits merged by overwriting.
- **Fix:** CRDTs (for example an add-wins set) or per-item merges.
- **Prevent:** design data types for merging when offline editing is a requirement.

### E9. Strong consistency everywhere makes the app slow
- **Situation:** every request crosses regions.
- **Clues:** global consensus for all writes, including likes and views.
- **Investigate:** list which data really needs strong consistency.
- **Root cause:** one consistency level for everything.
- **Fix:** strong for money and uniqueness, causal for chat, eventual for counts and feeds.
- **Prevent:** a consistency column in the data model table.

---

## F. Queues and events
> **In one line:** queues deliver at least once, keep order only per partition, and need bounded retries, a dead-letter queue, and consumers that can take a duplicate.
>
> **Picture:** a post office: letters can be delivered twice or late, and only letters in the same bag stay in order.

### F1. Customers get two confirmation emails
- **Situation:** duplicates after a consumer restart.
- **Clues:** offsets committed after processing; the consumer crashed between sending and committing.
- **Investigate:** compare message ids of the two sends.
- **Root cause:** at-least-once delivery without an idempotent consumer.
- **Fix:** a processed-ids table updated in the same transaction as the effect, or an idempotency key at the email provider.
- **Prevent:** treat every consumer as "may see this twice".

### F2. Order events are processed out of order
- **Situation:** "shipped" processed before "paid".
- **Clues:** events keyed randomly, so they land on different partitions.
- **Investigate:** partition per event for one order.
- **Root cause:** order is kept only within a partition.
- **Fix:** key by order id.
- **Prevent:** choose the key by what must stay ordered.

### F3. One bad message blocks a whole partition
- **Situation:** consumer lag grows on one partition forever.
- **Clues:** the same offset fails again and again.
- **Investigate:** consumer error logs for that offset.
- **Root cause:** a poison message retried endlessly.
- **Fix:** bounded retries with back-off, then move it to a dead-letter topic and continue.
- **Prevent:** DLQ alerts and a replay tool.

### F4. The order is saved, but no event was published
- **Situation:** the warehouse never heard about some orders.
- **Clues:** the service writes the DB, then publishes; it crashed in between.
- **Investigate:** orders without matching events.
- **Root cause:** the dual-write problem.
- **Fix:** the outbox pattern: write the event row in the same transaction, relay it afterwards.
- **Prevent:** no direct "DB write then publish" in business code.

### F5. Consumer lag keeps growing during a sale
- **Situation:** the backlog grows from minutes to hours.
- **Clues:** produce rate exceeds consume rate; consumers already equal partitions.
- **Investigate:** rates per partition; consumer CPU and slow calls.
- **Root cause:** not enough parallelism, or a slow downstream call.
- **Fix:** more partitions and consumers, batch the downstream calls; catch-up time = backlog ÷ (consume − produce).
- **Prevent:** spare consumer capacity; retention longer than the worst lag.

### F6. Adding consumers didn't help
- **Situation:** 12 consumers, 6 partitions; 6 consumers idle.
- **Clues:** one reader per partition per group.
- **Investigate:** partition assignment.
- **Root cause:** parallelism is capped by partitions.
- **Fix:** more partitions (plan for key remapping) or more work per consumer thread.
- **Prevent:** size partitions for expected peak.

### F7. Messages were lost when a broker died
- **Situation:** a few acknowledged messages vanished.
- **Clues:** `acks=1`, replication factor 1 or 2.
- **Investigate:** producer and topic settings.
- **Root cause:** acknowledged before replicated.
- **Fix:** replication factor 3, `min.insync.replicas=2`, `acks=all`.
- **Prevent:** a topic creation template with safe defaults.

### F8. A saga left an order half-done
- **Situation:** stock reserved, payment failed, stock never released.
- **Clues:** no compensation step for the reservation.
- **Investigate:** the saga's state for the order.
- **Root cause:** missing compensation.
- **Fix:** compensate in reverse order (release stock); make each step idempotent.
- **Prevent:** model sagas as state machines with timeouts.

### F9. Replaying events produced wrong totals
- **Situation:** a rebuild from the log doubled some numbers.
- **Clues:** consumers add amounts without checking event ids.
- **Investigate:** compare event ids with applied ids.
- **Root cause:** non-idempotent projections.
- **Fix:** store the last applied offset with the projection, or dedupe by event id.
- **Prevent:** test replays regularly.

### F10. A spike of 30,000 requests a second used to be rejected
- **Situation:** the service dropped requests in bursts.
- **Clues:** synchronous processing at full capacity.
- **Investigate:** burst size vs steady capacity.
- **Root cause:** no buffer.
- **Fix:** accept into a queue and process at capacity: Day 6 turned 30,000 rejections into a 15-second backlog.
- **Prevent:** queue work that doesn't need an immediate answer.

---

## G. Rate limits and APIs
> **In one line:** limits must be atomic, keyed correctly and fail safely; APIs must be safe to retry, page stably, and check ownership on every object.
>
> **Picture:** a nightclub door: one bouncer with one clicker, a list of who's allowed, and a stamp so re-entry doesn't count twice.

### G1. The limit is 10 a second, but 16 got through
- **Situation:** a load test exceeds the limit.
- **Clues:** "GET count, then SET count + 1" from several servers.
- **Investigate:** the limiter code.
- **Root cause:** read-then-write race (Day 7's example let 16 through a limit of 10).
- **Fix:** atomic `INCR` or one Lua script per check.
- **Prevent:** limiters only through atomic operations.

### G2. Clients get 20 requests through at each second boundary
- **Situation:** bursts at :00 of each window.
- **Clues:** fixed-window counter.
- **Investigate:** request timestamps around boundaries.
- **Root cause:** fixed windows allow up to 2× at the edge.
- **Fix:** token bucket or sliding window counter.
- **Prevent:** default to token bucket.

### G3. The limiter's Redis went down and the API went down with it
- **Situation:** every request failed with 500.
- **Clues:** the gateway treats limiter errors as "reject".
- **Investigate:** gateway behaviour on limiter timeout.
- **Root cause:** failing closed for ordinary limits.
- **Fix:** short timeout, local fallback (limit ÷ gateways), fail closed only for security limits.
- **Prevent:** chaos-test the limiter dependency.

### G4. Clients hammer the API after getting 429s
- **Situation:** retries make load worse.
- **Clues:** no `Retry-After`, client retries immediately.
- **Investigate:** client retry policy.
- **Root cause:** no back-off.
- **Fix:** send `Retry-After` and rate-limit headers; SDKs back off with jitter.
- **Prevent:** publish client guidelines and ship SDKs that follow them.

### G5. A user can read another user's invoice by changing the id
- **Situation:** `/invoices/1002` shows someone else's data.
- **Clues:** the endpoint checks login, not ownership.
- **Investigate:** authorization code per object.
- **Root cause:** broken object-level authorization.
- **Fix:** check owner and tenant for every object; return 404 for objects that aren't yours.
- **Prevent:** a shared authorization helper and tests with two users.

### G6. Infinite scroll shows the same posts twice
- **Situation:** duplicates when new posts arrive.
- **Clues:** offset pagination.
- **Investigate:** page boundaries before and after an insert.
- **Root cause:** offsets shift when items are added (Day 8 showed 8 and 7 twice after two new posts).
- **Fix:** cursor (keyset) pagination.
- **Prevent:** cursors for all feeds and lists.

### G7. A mobile app breaks after a backend release
- **Situation:** old app versions crash.
- **Clues:** a field was renamed.
- **Investigate:** the API diff.
- **Root cause:** a breaking change without versioning.
- **Fix:** restore the field; add new fields alongside old ones.
- **Prevent:** additive changes only; version breaking ones; contract tests.

### G8. A logged-out user's token still works for an hour
- **Situation:** a stolen token can't be revoked.
- **Clues:** long-lived JWT access tokens.
- **Investigate:** token lifetime and revocation path.
- **Root cause:** JWTs are verified locally and can't be revoked easily.
- **Fix:** short access tokens with rotating refresh tokens; a deny list for emergencies.
- **Prevent:** token lifetimes in the security review.

### G9. The mobile app shows a list with 11 queries per screen
- **Situation:** slow screen loads.
- **Clues:** one call for the list, then one per item.
- **Investigate:** trace of a screen load.
- **Root cause:** N+1 calls.
- **Fix:** batch endpoint or GraphQL with a data loader (Day 8: 11 queries → 2).
- **Prevent:** watch call counts per screen.

---

## H. Reliability and observability
> **In one line:** look at percentiles, alert on burn rate, set timeouts from the tail, retry at one layer with a budget, and isolate failures with breakers and bulkheads.
>
> **Picture:** a ship with watertight compartments, a lookout, and a rule that only the captain orders "all hands".

### H1. The average latency is fine, but users complain
- **Situation:** mean 60 ms, angry users.
- **Clues:** p99 is 1,050 ms.
- **Investigate:** latency histogram.
- **Root cause:** averages hide the slow tail.
- **Fix:** track p50, p99, p99.9; find the slow path with traces.
- **Prevent:** dashboards and SLOs on percentiles.

### H2. A small dependency slowdown causes a full outage
- **Situation:** one service slows, the whole site is down.
- **Clues:** retries at three layers, three tries each.
- **Investigate:** request counts at each layer during the incident.
- **Root cause:** retry amplification: 3 × 3 × 3 = 27 calls for one user request.
- **Fix:** retry at one layer, with back-off and jitter, under a retry budget of about 10% (27× becomes 1.33×).
- **Prevent:** a retry policy in the shared client library.

The program shows the amplification and what a budget does (Day 9's numbers):

```java
public class RetryStorm {                                                       // calls reaching the failing service
    public static void main(String[] args) {                                    // one user request, three layers
        int layers = 3, triesPerLayer = 3;                                      // every layer retries
        System.out.println("retries at every layer: " + (int) Math.pow(triesPerLayer, layers) + " calls"); // 3 x 3 x 3
        System.out.println("retries at one layer:   " + triesPerLayer + " calls"); // only the edge retries
        double budget = 0.10;                                                   // each layer adds at most 10% retries
        System.out.printf("every layer, 10%% retry budget: %.3f calls%n", Math.pow(1 + budget, layers)); // 1.1 x 1.1 x 1.1
    }                                                                           // end main
}                                                                               // end class
```

```text
retries at every layer: 27 calls
retries at one layer:   3 calls
every layer, 10% retry budget: 1.331 calls
```

### H3. Every page at night is for something that fixes itself
- **Situation:** on-call burnout.
- **Clues:** alerts on CPU and single error spikes.
- **Investigate:** which alerts led to action last month.
- **Root cause:** cause-based, spiky alerts.
- **Fix:** burn-rate alerts on SLOs (14.4× over 1 h + 5 m, 6× over 6 h + 30 m), tickets for slow burns.
- **Prevent:** delete alerts nobody acts on.

### H4. Requests hang for 30 seconds before failing
- **Situation:** threads pile up, the service dies.
- **Clues:** default or no timeouts on outbound calls.
- **Investigate:** client timeout settings; thread dumps.
- **Root cause:** missing timeouts.
- **Fix:** timeouts from the dependency's p99.9, deadlines propagated and shrinking inwards.
- **Prevent:** no client without a timeout.

### H5. A broken recommendation service breaks checkout
- **Situation:** checkout fails when recommendations fail.
- **Clues:** shared thread pool; no fallback.
- **Investigate:** dependencies on the checkout path.
- **Root cause:** no isolation and no graceful degradation.
- **Fix:** circuit breaker, bulkhead pools, and a fallback (no recommendations).
- **Prevent:** mark each dependency critical or optional.

### H6. Slow requests: where did the time go?
- **Situation:** a 480 ms endpoint.
- **Clues:** many downstream calls.
- **Investigate:** a trace; find the critical path.
- **Root cause:** one call (Day 9: promo took 330 of 480 ms).
- **Fix:** cache or parallelise that call; set a deadline.
- **Prevent:** trace sampling on all services.

### H7. p99.9 is 1 second because of rare slow replicas
- **Situation:** a few requests are very slow.
- **Clues:** a small fraction of replicas pause.
- **Investigate:** per-replica tails.
- **Root cause:** tail latency at scale.
- **Fix:** hedged requests at about p95 (Day 9: p99.9 1,000 → 40 ms for 2% more load).
- **Prevent:** hedging for idempotent reads.

### H8. A bad deploy reached all users at once
- **Situation:** 100% of traffic got the bug.
- **Clues:** no canary.
- **Investigate:** deploy history.
- **Root cause:** all-at-once rollout.
- **Fix:** roll back now; canary to 1%, then 10%, then all, with automatic rollback on SLO breach.
- **Prevent:** progressive delivery and feature flags.

### H9. Overload makes every request fail instead of some
- **Situation:** at 120% load, success drops to near zero.
- **Clues:** queues grow, everything times out.
- **Investigate:** queue lengths and timeouts.
- **Root cause:** no load shedding.
- **Fix:** shed low-priority requests early, cap concurrency, reject fast.
- **Prevent:** priority classes and admission control.

### H10. The same incident happens again three months later
- **Situation:** déjà vu.
- **Clues:** the postmortem had no owned action items.
- **Investigate:** the last postmortem.
- **Root cause:** blame-focused or action-free reviews.
- **Fix:** blameless postmortems with owners and dates.
- **Prevent:** track action items to closure.

---

## I. Classic designs, Days 10–14
> **In one line:** the shortener, rate limiter, chat, feed and notification designs each break in a few famous ways; know the symptom, the cause and the standard fix.
>
> **Picture:** a mechanic who knows each car model's usual faults by the noise it makes.

### I1. Marketing says click counts dropped after a "small" redirect change
- **Situation:** clicks fell by 80% overnight.
- **Clues:** the redirect status changed from 302 to 301.
- **Investigate:** response headers; compare server hits with client-side counts.
- **Root cause:** browsers cache 301s, so repeat clicks never reach the server (3 of 15 counted in Day 10).
- **Fix:** go back to 302 (or 307).
- **Prevent:** a test that asserts the redirect status.

### I2. Two long URLs got the same short code
- **Situation:** a link sends users to the wrong site.
- **Clues:** codes are truncated hashes.
- **Investigate:** check for duplicate codes.
- **Root cause:** hash collisions (about n² ÷ 2N).
- **Fix:** insert with a uniqueness constraint and retry on conflict, or move to counter-based codes.
- **Prevent:** counter ranges + base62 + a reversible scramble.

### I3. Competitors scrape every link by counting up codes
- **Situation:** sequential codes reveal all links.
- **Clues:** codes like `2TX`, `2TY`, `2TZ`.
- **Investigate:** code generation.
- **Root cause:** plain base62 of a counter is guessable.
- **Fix:** scramble the counter with a reversible multiplication before encoding; rate-limit lookups.
- **Prevent:** treat short links as public, never as secret.

### I4. The shortener's database melts when a link goes viral
- **Situation:** one link gets 50,000 clicks in ten seconds.
- **Clues:** each click writes a counter row.
- **Investigate:** write rate per code.
- **Root cause:** synchronous analytics writes.
- **Fix:** emit events to Kafka and aggregate in batches; HyperLogLog for unique visitors.
- **Prevent:** keep the redirect path read-only.

### I5. One tenant's limit check is slow and its Redis shard is hot
- **Situation:** a big customer's traffic overloads one shard.
- **Clues:** all of its checks hit one key.
- **Investigate:** load per shard and per key.
- **Root cause:** a hot tenant key.
- **Fix:** split the key into sub-keys across shards (5.42× → 1.47× the average load in Day 11), or use leases.
- **Prevent:** detect tenants above a share of shard load automatically.

### I6. A new limit rule blocked a paying customer
- **Situation:** a rule went live and rejected real traffic.
- **Clues:** enforced immediately, never tested on live traffic.
- **Investigate:** rule history and rejections per rule.
- **Root cause:** no shadow mode.
- **Fix:** roll the rule back (versioned snapshots); run it in shadow mode first.
- **Prevent:** shadow, then gradual enforcement, with a kill switch.

### I7. Chat messages appear in a different order on two phones
- **Situation:** "your messages are jumbled".
- **Clues:** clients sort by their own timestamps.
- **Investigate:** compare client times with server sequence numbers.
- **Root cause:** clock skew.
- **Fix:** one owner per conversation assigns sequence numbers; clients sort by them.
- **Prevent:** never order by client time.

### I8. A message shows ✓ but the recipient never gets it
- **Situation:** lost messages after a server crash.
- **Clues:** the ✓ was sent before the message was stored.
- **Investigate:** the order of store and acknowledge.
- **Root cause:** acknowledging before durable storage.
- **Fix:** store first, then send ✓; recipients ack delivery for ✓✓.
- **Prevent:** a test that kills the server between receive and store.

### I9. Some messages are duplicated after a bad network
- **Situation:** the same text appears twice.
- **Clues:** the client retried after a timeout.
- **Investigate:** client message ids of the two copies.
- **Root cause:** retry without dedupe.
- **Fix:** dedupe by client message id before assigning a sequence number.
- **Prevent:** every client send carries a unique id.

### I10. A phone that was offline for a week shows gaps
- **Situation:** missing messages after reconnect.
- **Clues:** the device only receives live pushes.
- **Investigate:** device cursor vs the latest sequence.
- **Root cause:** no catch-up sync.
- **Fix:** per-device cursors, paging from the cursor, gap detection by sequence numbers.
- **Prevent:** sync tests with long offline periods.

### I11. A celebrity's post reaches the last followers 5 minutes late
- **Situation:** fans complain about delays.
- **Clues:** push fan-out to tens of millions on a shared queue.
- **Investigate:** fan-out queue depth during the post.
- **Root cause:** fan-out on write for huge accounts (Twitter saw up to 5 minutes).
- **Fix:** pull celebrity posts at read time (hybrid fan-out); push to active followers first.
- **Prevent:** a follower-count threshold that switches authors to pull.

### I12. Users see the same post twice while scrolling a ranked feed
- **Situation:** duplicates on page 2.
- **Clues:** the ranking is recomputed for each page.
- **Investigate:** compare page 1 and page 2 rankings.
- **Root cause:** re-ranking between pages.
- **Fix:** rank once into a snapshot for the session and page through it with a cursor.
- **Prevent:** cursor-based paging for every feed.

### I13. A deleted post still shows in feeds
- **Situation:** a takedown request; the post is still visible.
- **Clues:** feeds cache full posts.
- **Investigate:** what the feed cache stores.
- **Root cause:** copies of content in every feed.
- **Fix:** feeds hold ids only; hydrate at read time and filter tombstones and blocks.
- **Prevent:** never copy content into fan-out lists.

### I14. A login code arrives two minutes late during a campaign
- **Situation:** users can't log in at 10:00.
- **Clues:** codes and the campaign share a queue.
- **Investigate:** queue depth and age by notification type.
- **Root cause:** one FIFO for all priorities (Day 14: a code waited 95 s instead of 1 ms).
- **Fix:** separate queues and workers per priority; throttle campaigns.
- **Prevent:** P0 lanes with their own rate limits and alerts.

### I15. Users get a promotion at 3 AM
- **Situation:** complaints and unsubscribes.
- **Clues:** quiet hours evaluated in server time; the campaign sent to everyone at once.
- **Investigate:** user zones vs send times.
- **Root cause:** time zones ignored.
- **Fix:** quiet hours in each user's zone; send campaigns at local time per zone over a window (27,778/s → 5,556/s peak).
- **Prevent:** re-check preferences and quiet hours when held items are released.

---

## J. Classic designs, Days 15–19
> **In one line:** file sync, ride sharing, payments, autocomplete and job scheduling each have one correctness rule that, when broken, produces the famous incident.
>
> **Picture:** five safes, each with one combination you must never forget.

### J1. A user's edit vanished after two devices synced
- **Situation:** "my changes are gone".
- **Clues:** the second upload overwrote the first.
- **Investigate:** both commits' base revisions.
- **Root cause:** no compare-and-set on the base revision.
- **Fix:** commit only if the base revision is still current; otherwise save a conflicted copy.
- **Prevent:** conflict tests with two offline devices.

### J2. Editing one line re-uploads a 2 GB file
- **Situation:** slow sync and huge bandwidth bills.
- **Clues:** an insertion near the start; fixed-size blocks.
- **Investigate:** blocks changed per edit.
- **Root cause:** fixed boundaries shift after an insertion.
- **Fix:** content-defined chunking (one chunk changes instead of all).
- **Prevent:** measure upload bytes per edit.

### J3. A big upload fails at 95% and starts over
- **Situation:** users on mobile can't upload large files.
- **Clues:** a single request upload.
- **Investigate:** upload error rates by file size.
- **Root cause:** no resumable upload.
- **Fix:** upload sessions with parts; resume from the last confirmed part.
- **Prevent:** resumable uploads for anything above a few MB.

### J4. Storage costs are double the plan
- **Situation:** the disk bill is too high.
- **Clues:** 3 full copies of everything, including cold data.
- **Investigate:** storage by age and access.
- **Root cause:** replication for all data.
- **Fix:** erasure coding RS(6,3) at 1.5× for cold data (12 EB → 6 EB in Day 15).
- **Prevent:** storage tiers by age.

### J5. A driver was assigned two trips at once
- **Situation:** two riders wait for the same car.
- **Clues:** two dispatchers both saw the driver as free.
- **Investigate:** assignment logs for the driver.
- **Root cause:** check-then-write.
- **Fix:** one offer at a time with a 15 s timeout, and a compare-and-set from available to assigned.
- **Prevent:** a state machine with conditional transitions.

### J6. Riders are matched with drivers who are "close" but far away by road
- **Situation:** long pickups.
- **Clues:** matching by straight-line distance.
- **Investigate:** pickup ETA vs distance.
- **Root cause:** ignoring the road network.
- **Fix:** rank nearby candidates by road ETA.
- **Prevent:** track pickup time as a key metric.

### J7. The location service falls over at rush hour
- **Situation:** 375,000 updates a second overload the database.
- **Clues:** each update writes a database row.
- **Investigate:** write path for location updates.
- **Root cause:** live state in a database.
- **Fix:** live positions in memory per city and cell, newest wins, expire after 30 s; history to a log.
- **Prevent:** keep durable stores out of the hot update path.

### J8. A customer was charged twice
- **Situation:** two charges for one order.
- **Clues:** a timeout, then a retry with a new idempotency key.
- **Investigate:** PSP requests for the order.
- **Root cause:** the first charge succeeded; the retry wasn't recognised.
- **Fix:** refund the duplicate; retry with the same key or query the status.
- **Prevent:** the key is created once per payment intent, stored before the first call.

### J9. The ledger doesn't balance
- **Situation:** debits and credits differ by $1,240.
- **Clues:** some code updates balances directly.
- **Investigate:** transactions whose lines don't sum to zero.
- **Root cause:** writes outside double-entry.
- **Fix:** every change as balanced, append-only ledger lines; balances derived.
- **Prevent:** a database check that each transaction sums to zero; daily reconciliation.

### J10. Bank statement and our records disagree
- **Situation:** reconciliation shows breaks.
- **Clues:** missing, duplicate, timing and amount mismatches.
- **Investigate:** three-way match: ledger, PSP report, bank statement.
- **Root cause:** varies: late settlements (timing), lost webhooks (missing), retries (duplicates).
- **Fix:** classify each break and resolve it; replay missed webhooks.
- **Prevent:** daily automated reconciliation with alerts on unexplained breaks.

### J11. Autocomplete suggests an offensive phrase
- **Situation:** a screenshot goes viral.
- **Clues:** a trending query entered the live layer.
- **Investigate:** where the suggestion came from (snapshot or trending).
- **Root cause:** the blocklist was applied only at build time.
- **Fix:** apply the blocklist at serve time too; remove it now.
- **Prevent:** policy filters at build and serve time, with thresholds on distinct users.

### J12. Autocomplete latency spikes every time someone types
- **Situation:** p99 above 100 ms.
- **Clues:** one request per keystroke, a database query each.
- **Investigate:** request rate per user and the serving path.
- **Root cause:** no debounce, no in-memory index.
- **Fix:** debounce 100–200 ms, client prefix cache, in-memory trie with top-k per node.
- **Prevent:** a load test at peak (138,889/s in Day 18).

### J13. A breaking news query takes a day to appear in suggestions
- **Situation:** users can't find the hot topic.
- **Clues:** the index is rebuilt daily.
- **Investigate:** time from query spike to suggestion.
- **Root cause:** no fresh layer.
- **Fix:** a trending layer updated every minute, merged at serve time with a boost.
- **Prevent:** measure freshness lag.

### J14. A job ran twice after a worker froze
- **Situation:** two invoices sent.
- **Clues:** a GC pause longer than the lease; another worker took over.
- **Investigate:** lease and run logs.
- **Root cause:** an expired lease with no fencing.
- **Fix:** fencing tokens checked where effects happen; run key (job, scheduled time) as the idempotency key.
- **Prevent:** heartbeats that extend leases; idempotent jobs.

### J15. A daily job ran at the wrong hour after a DST change
- **Situation:** reports arrived an hour late.
- **Clues:** next run computed in UTC with a fixed offset.
- **Investigate:** stored `next_run_at` and the job's zone.
- **Root cause:** time zone rules ignored.
- **Fix:** compute the next time from the scheduled time in the job's own zone.
- **Prevent:** DST tests for skipped and repeated hours.

---

## K. Mock problems
> **In one line:** the crawler, video, ticket and monitoring mocks each add one or two new failure modes on top of the familiar ones.
>
> **Picture:** new rooms in a house you already know: the plumbing is the same, the windows are new.

### K1. A site owner complains the crawler hit them 50 times a second
- **Situation:** an angry email and an IP block.
- **Clues:** the site has many host names.
- **Investigate:** fetches per registered domain and per IP.
- **Root cause:** politeness applied per host name only.
- **Fix:** politeness per domain and per IP, adaptive delays, honour 429/503 and `Retry-After`.
- **Prevent:** a contact URL in the user agent and per-domain budgets ([Mock 1](mock-01.md)).

### K2. The crawler's storage fills with endless calendar pages
- **Situation:** millions of near-identical URLs from one site.
- **Clues:** URLs differing only by date parameters.
- **Investigate:** pages per host and duplicate content hashes.
- **Root cause:** a crawler trap.
- **Fix:** depth and URL-length limits, per-host page budgets, content-hash dedupe.
- **Prevent:** trap detection on fast-growing hosts.

### K3. robots.txt returns 503 and the crawler keeps fetching
- **Situation:** the site is struggling and we make it worse.
- **Clues:** errors treated as "no rules".
- **Investigate:** robots handling code.
- **Root cause:** misreading RFC 9309, which says to assume complete disallow when robots.txt is unreachable because of server errors.
- **Fix:** back off the whole host until robots.txt is readable.
- **Prevent:** tests for 4xx, 5xx and timeouts on robots.txt.

### K4. A viral video melts the origin
- **Situation:** origin egress spikes, playback fails.
- **Clues:** thousands of CDN misses at once for new segments.
- **Investigate:** CDN hit ratio and origin requests per object.
- **Root cause:** no request coalescing or shield tier.
- **Fix:** coalescing at edges and a mid-tier cache ([Mock 2](mock-02.md)).
- **Prevent:** pre-warm for scheduled premieres.

### K5. Viewers on slow networks see constant buffering
- **Situation:** rebuffering complaints from mobile users.
- **Clues:** the player always picks the top bitrate.
- **Investigate:** player quality events: bitrate, stalls, throughput.
- **Root cause:** no adaptive bitrate (Mock 2: 57.9 s of stalls vs 5.4 s).
- **Fix:** pick the rung from smoothed throughput with a margin and the buffer level; start low.
- **Prevent:** stall time as a top-level metric.

### K6. Two fans have tickets for the same seat
- **Situation:** a fight at the gate.
- **Clues:** holds written by "read, then write".
- **Investigate:** the seat's history.
- **Root cause:** a race on the seat row.
- **Fix:** conditional writes in the database with expiry in the condition ([Mock 3](mock-03.md)).
- **Prevent:** a nightly check: every sold seat has exactly one order.

### K7. A fan was charged but has no ticket
- **Situation:** payment captured, sale failed.
- **Clues:** the hold had expired before payment.
- **Investigate:** timeline of hold, payment, sale.
- **Root cause:** capture before confirming the sale.
- **Fix:** authorise → sell (conditional) → capture; void if the sale fails.
- **Prevent:** reconcile payments against orders daily.

### K8. The monitoring system ran out of memory after a deploy
- **Situation:** dashboards blank, alerts silent.
- **Clues:** a new metric label with user ids.
- **Investigate:** active series per metric.
- **Root cause:** cardinality explosion (400,000 → 400 billion series in [Mock 4](mock-04.md)).
- **Fix:** drop the label at ingestion; per-metric series limits.
- **Prevent:** review new labels; meta-monitoring with a dead man's switch.

---

## How to practise with this bank
> **In one line:** five scenarios a day, out loud, in the order evidence → cause → fix → prevent, and every miss goes into the weak spots.
>
> **Picture:** a fire drill: you don't wait for the real fire to learn the exits.

1. Pick five scenarios from different areas. Read only the situation and say your answer out loud in under two minutes each.
2. Compare with the model answer. Did you look at evidence before changing anything?
3. For each miss, add a line to the [weak spots](weak-spots.md) or a card to the [flashcards](flashcards.md).
4. Once a week, take three scenarios and turn each into a 10-minute mini-interview: requirements, the fix's trade-offs, and how you'd test it.
5. Follow the [10-day revision plan](system-design-revision-plan-10-days.md), which assigns scenario areas to each day.
