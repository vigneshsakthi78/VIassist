# Dev Essentials Day 16: Kafka Hands-On (producers with acks, idempotence and batching, partitions and keys, consumer groups, offsets and lag, rebalancing, exactly-once transactions, retries and dead-letter topics, Spring Kafka, KRaft, retention and compaction, Schema Registry)

**Goal:**
- Run Kafka for real and **see** what [Backend Day 25](../backend/day-25-kafka-in-depth.md) explained in theory: which partition a key goes to, what the log looks like on disk, what lag is, what a rebalance revokes, what a transaction writes.
- Configure a **producer** for safety (`acks=all`, idempotence) and throughput (`linger.ms`, `batch.size`, compression), and know the 4.x defaults (read from the real client, not from memory).
- Run **consumer groups** correctly: commits after processing, lag reading with `kafka-consumer-groups.sh`, resetting offsets, eager vs cooperative rebalancing.
- Get **exactly-once** right (idempotent producer + transactions + `read_committed` + offsets in the transaction) and know what it does **not** cover.
- Handle failures: retries with back-off, **poison messages**, **dead-letter topics**, and Spring Kafka's `DefaultErrorHandler`.
- Debug **consumer lag** in production, and explain **KRaft**, **retention**, **compaction** and **Schema Registry**.
- Ready for: "How does Kafka keep order?", "acks=all vs acks=1?", "What does idempotence do?", "At-least-once vs exactly-once?", "What is consumer lag and how do you fix it?", "What happens in a rebalance?", "How do you handle a poison message?", "Why is my lag never zero on a transactional topic?", "Compaction vs retention?", "What replaced ZooKeeper?".

**How this relates to the others:** [Backend Day 25](../backend/day-25-kafka-in-depth.md) covers the theory in depth (partitioner internals, assignors, commit timing, idempotent producer, transactions, error handling, sizing); today is the hands-on companion and doesn't repeat its proofs. [Day 15](day-15-mongodb.md) ended with the outbox and change-stream route from MongoDB into Kafka; [Day 14](day-14-spring-webflux-and-reactive-programming.md) covered backpressure, which Kafka consumers get for free by pulling.

**How this was verified, honestly:**
- **A real broker:** **Apache Kafka 4.4.0** (the official `kafka_2.13-4.4.0.tgz` from downloads.apache.org, the newest release listed on 9 Dec 2026), **one node in KRaft mode** (broker and controller in one JVM, no ZooKeeper), bound to `127.0.0.1` only, data under `/tmp`, stopped and deleted afterwards (`kafka.sh`).
- `kafkalab.py`: **confluent-kafka 2.16.2** (librdkafka 2.16.0) in a throwaway `/tmp` virtual environment plus the **real `kafka-*.sh` tools** (`kafka-topics`, `kafka-consumer-groups`, `kafka-get-offsets`, `kafka-dump-log`, `kafka-transactions`, `kafka-metadata-quorum`): 10 sections. Same output on 6 runs (md5 `cccf297c`); the pasted output is a 7th run. It prints no timings, ids or timestamps.
- `KafkaJavaLab.java`: the **real Java client kafka-clients 4.4.0** (the jar shipped in the Kafka tarball) against the same broker: producer and consumer **defaults read from `ProducerConfig`/`ConsumerConfig`**, keyed sends, manual commits with a rebalance listener, lag through the Admin API, exactly-once read-process-write, and the new KIP-848 group protocol. Same output on 6 runs (md5 `d55fa825`).
- `MiniKafka.java`: **Kafka's murmur2 partitioner and the Range and RoundRobin assignors, written by hand on the JDK only**.
- **Independent check** (`xcheck.py`, seed 2616): **6,000 questions** (3,000 "which partition for this key", with ASCII, Tamil, accented and Chinese keys and 1–100 partitions, and 3,000 group assignments) answered by **MiniKafka**, the **real kafka-clients 4.4.0 classes** (`Utils.murmur2`, `RangeAssignor`, `RoundRobinAssignor`) and a **plain-Python model**: **0 differ** in any pair. Then **1,000 random keys sent through the real broker** with librdkafka's `murmur2_random` partitioner: MiniKafka predicted the partition of **all 1,000**. A second seed (77) also gave 0. A test of the test spoils every 100th answer and the check counts exactly those.
- **Not run on the box, from memory:** Spring Kafka (`@KafkaListener`, `DefaultErrorHandler`, `@RetryableTopic`), Spring Boot properties, Schema Registry and Avro/Protobuf serializers, Kafka Streams, Kafka Connect and Debezium, multi-broker replication behaviour (ISR shrinking, unclean leader election), and managed services (MSK, Confluent Cloud). Those parts are labelled.
- **What I changed after a run, disclosed:**
  - My first lab printed a key → partition table built from **delivery callbacks**, assuming they arrive in send order. They arrive **per partition**, so the table was scrambled (it claimed V2 and V3 went to partition 0 while the consumer read them from partitions 2 and 1). I now index results by send position. Lesson: never assume callback order across partitions.
  - I planned to show `acks=all` **failing** with `NOT_ENOUGH_REPLICAS` on a topic with 1 replica and `min.insync.replicas=2`. On the real Kafka 4.4.0 broker **all three acks settings succeeded** (also with the console producer). I couldn't confirm the reason on the box (I suspect newer brokers cap the effective minimum at the replication factor, but that is a guess), so the lesson shows what really happened and does **not** present the error as observed. The multi-broker behaviour in Section 4 is from memory.
  - `linger.ms=0` vs `1000` didn't give different batch counts (librdkafka batches anyway while the app is faster than the network), so I replaced it with a deterministic `batch.size` comparison. Compressed sizes changed by a few bytes per run (each batch stores record timestamps), so they are printed as ratios. Then the 16 KB run gave **11 batches** in one run and **12** in another (with `linger.ms=1000`): a batch was sent early, most likely while the client was still fetching the topic's metadata or because the 1 s linger expired during the loop (I didn't prove which). I raised `linger.ms` to 10 s and fetch the topic's metadata before producing; after that, the 6 runs were identical.
  - The lag section first committed "whatever the consumer had read so far", which depended on fetch timing; it now commits exact offsets (4, 5, 3). A dropped line printed keyless-message spread, which is random by design.
  - The cleanup first deleted **every** topic on the broker, which broke the Java lab when both ran at once, and a killed run left topics that made the next run fail with "topic exists". The lab now deletes only its own topics and groups, and the 6 md5 runs were redone from a clean broker with nothing else running.
  - One Java lab run, made while a Python lab run was using the broker at the same time, read **0** records in Section 4 (the listener saw only 1 partition) and KIP-848 gave sizes [0, 1]. A small standalone test read all 8, so I reran the Java lab with nothing else on the broker: 8 records and 3 partitions on all 6 runs. I didn't pin down the exact cause (most likely the other run's groups and topics changing under it).
  - The practice set's planted-bug notes are in its own file.

---

## 1. Words you need today
> **In one line:** producers append **records** to **partitions** of a **topic**; each partition is an ordered **log** where every record has an **offset**; **consumer groups** split the partitions among their members and remember how far they got by **committing offsets**.
>
> **Picture:** a set of numbered conveyor belts (partitions) in a parcel hub; loaders (producers) put parcels on a belt chosen by the PIN code (key); each team of sorters (consumer group) gives every belt to one sorter, and a whiteboard (committed offsets) records the last parcel number each belt was cleared to.

- **Broker:** a Kafka server. **Cluster:** several brokers. **Controller:** the node(s) that manage metadata (which broker leads which partition). **KRaft:** Kafka's built-in Raft consensus for that metadata (replaced ZooKeeper; Kafka 4.0 removed ZooKeeper support entirely, from memory: released March 2025).
- **Topic:** a named stream (`dms.document-events`). **Partition:** one ordered, append-only log of a topic; topics have 1..N partitions. **Offset:** a record's position in its partition (0, 1, 2, ...), never reused.
- **Record:** key (optional bytes), value (bytes), headers, timestamp. **Tombstone:** a record with a key and a **null value** (means "delete this key" in compacted topics).
- **Replica / leader / follower:** each partition has `replication.factor` copies on different brokers; one is the **leader** (all reads and writes), the others **followers**. **ISR (in-sync replicas):** replicas caught up with the leader.
- **Producer:** the client that sends records. **acks:** how many replicas must have the record before the broker answers (`0`, `1`, `all`). **min.insync.replicas:** the minimum ISR size for an `acks=all` write to be accepted.
- **Idempotent producer:** the broker deduplicates retried batches using a **producer id (PID)**, an **epoch** and per-partition **sequence numbers**.
- **Batch:** records grouped per partition into one request. **linger.ms:** how long the producer waits to fill a batch. **batch.size:** the maximum batch size in bytes. **Compression:** per batch (`gzip`, `snappy`, `lz4`, `zstd`).
- **Consumer:** reads with `poll()`. **Consumer group:** consumers sharing a `group.id`; each partition goes to exactly one member. **Group coordinator:** the broker managing a group. **Rebalance:** redistributing partitions when members join, leave or crash. **Assignor:** the algorithm that decides who gets what (Range, RoundRobin, Sticky, CooperativeSticky; or server-side with the new protocol).
- **Committed offset:** the **next** offset the group will read, stored in the internal topic `__consumer_offsets`. **Lag:** log-end offset − committed offset.
- **At-most-once / at-least-once / exactly-once:** whether a record can be lost, duplicated, or neither.
- **Transaction:** a set of writes (and consumer offset commits) across partitions that become visible together or not at all. **transactional.id:** a stable id per producer instance, used to **fence** zombies. **Transaction marker:** a control record (commit/abort) written into each partition. **isolation.level=read_committed:** consumers skip aborted records.
- **DLT (dead-letter topic):** where records that can't be processed go, with error details in headers. **Poison message:** a record that will never be processed successfully (bad format, impossible values).
- **Retention:** deleting old data by time or size. **Compaction:** keeping only the latest record per key. **Segment:** one file of a partition's log; deletion and compaction work on whole closed segments.
- **Schema Registry:** a separate service storing Avro/Protobuf/JSON schemas with versions and compatibility rules; records carry a schema id instead of the full schema.

## 2. KRaft and the shape of a cluster (Section 1 of the output)
> **In one line:** the controller quorum (Raft) owns the metadata log `__cluster_metadata`; brokers follow it; one process can be both, as in this lab.
>
> **Picture:** a small committee keeps the official register of who runs which counter; counter staff (brokers) read the register.

- The lab: `LeaderId 1`, one voter (`CONTROLLER://127.0.0.1:19093`), no observers: a one-node "combined" setup, good for development only.
- Production (from memory): 3 or 5 dedicated **controller** nodes (a majority must be up: 2 of 3, 3 of 5) and separate **brokers**; `process.roles=controller` or `broker`. Topic creation, leader election and config changes are records in the metadata log, so failover is much faster than with ZooKeeper and clusters can hold millions of partitions (the KRaft motivation).
- Starting a node: `kafka-storage.sh format` writes the cluster id into the data directory (once), then `kafka-server-start.sh` (see `kafka.sh`). Forgetting `format` is the classic first error.
- `kafka-metadata-quorum.sh describe --status` (run in the lab) shows the leader, epoch, voters and their lag: the first command when "the cluster is weird".

## 3. Partitions, keys and ordering (Section 2 of the output)
> **In one line:** the key decides the partition (`murmur2(key) mod partitions` in the Java client), order is guaranteed only inside a partition, and changing the partition count or the client library can send the same key somewhere else.
>
> **Picture:** letters sorted by PIN code into belts: all letters for one PIN stay in posting order on one belt; there's no order between belts.

- **Dry run: where does key `V0` go with 3 partitions?** (the numbers are real: MiniKafka, the real `Utils.murmur2` and the broker agree)
  1. Bytes of `"V0"`: `0x56 0x30` (2 bytes, so no 4-byte block; the 2-byte tail is mixed in at the end).
  2. `murmur2` gives **162,588,824** (positive here; for `V1` it is −922,509,266).
  3. `toPositive(h) = h & 0x7fffffff`: clears the sign bit (not `Math.abs`, which stays negative for `Integer.MIN_VALUE`).
  4. 162,588,824 mod 3 = **2** → partition 2. The lab: V0 → 2, V1 → 0, V2 → 2, V3 → 1.
- **The consumer saw exactly that:** partition 2 held `V0:0, V2:2, V0:4, V2:6, ...` (each key's events in order, two keys interleaved); partition 0 only V1, partition 1 only V3. **Order is per key, not global.**
- **The cross-client trap (real):** librdkafka (used by Python, Go, C#, Node clients) defaults to `consistent_random` = **CRC32**, which sent V0 to partition **1** and V1, V2, V3 to **2**. A Java service and a Python service publishing the same keys **without** `partitioner=murmur2_random` break per-key ordering and co-partitioning. Set it on every non-Java producer.
- **No key:** Java 3.3+ uses a sticky "uniform" partitioner (fill one batch, then switch, from memory); records spread, no order between them. If order matters, it needs a key.
- **Adding partitions** changes `mod N`: existing keys move to other partitions for new records; old records stay where they were, so per-key order breaks across the change. Choose the partition count up front (more than you need now: partitions are cheap-ish under KRaft, but each one costs file handles, memory and recovery time).
- **Hot partitions:** one huge customer as the key overloads one partition (and one consumer). Fix with a composite key (`customerId + docId`) when per-customer order isn't required, or salting.
- **How many partitions?** Enough that `target throughput / per-consumer throughput` consumers can work in parallel: a group can use at most **one consumer per partition**; extra consumers sit idle.

## 4. The producer: acks, idempotence, batching, compression (Sections 3–4 and the Java lab Section 1)
> **In one line:** since Kafka 3.0 the Java producer defaults to `acks=all` and `enable.idempotence=true` (read from the real 4.4.0 client below), so retries don't duplicate or reorder; tune `linger.ms`, `batch.size` and compression for throughput.
>
> **Picture:** a courier that waits a few milliseconds to fill the van (linger), vacuum-packs parcels (compression), and numbers every van so the depot can throw away a van it already received (idempotence).

**Real defaults of kafka-clients 4.4.0** (Java lab, read from `ProducerConfig`): `acks = -1` (= `all`), `enable.idempotence = true`, **`linger.ms = 5`** (it was 0 before Kafka 4.0, from memory: KIP-1030), `batch.size = 16384`, `retries = 2147483647`, `delivery.timeout.ms = 120000`, `request.timeout.ms = 30000`, `max.in.flight.requests.per.connection = 5`, `compression.type = none`, `buffer.memory = 33554432` (32 MB), `max.block.ms = 60000`.

**acks:**

| acks | Who must have it | Lost when | Speed |
|---|---|---|---|
| `0` | nobody answers (fire and forget) | any failure; the producer never knows (the lab's delivery report shows offset `None`) | fastest |
| `1` | the leader | the leader dies before followers copy it | fast |
| `all` | every replica in the ISR, and the ISR must have at least `min.insync.replicas` | only if all ISR replicas are lost | slower (waits for followers) |

- **The safe combination (from memory, the standard advice):** replication factor 3, `min.insync.replicas=2`, `acks=all`. One broker can be down and writes continue; two down and `acks=all` writes are **refused** (`NotEnoughReplicas`) instead of being accepted with one copy. On this single-broker lab, `min.insync.replicas=2` with one replica did **not** refuse the write (see the disclosure at the top); test this rule on a 3-broker cluster before relying on it.
- **The lab's idempotent batch** (from the real log file via `kafka-dump-log.sh`): 5 records in one batch, `baseSequence 0`, a `producerId`, `producerEpoch 0`, `isTransactional false`. If the response is lost and the producer retries, the broker sees the same PID + sequence and returns the original offset instead of appending again (practice C4 models the 5-batch window).
- **Ordering with retries:** with idempotence, up to 5 in-flight requests keep order (the broker rejects out-of-order sequences and the producer re-sends). Without idempotence and with `max.in.flight > 1`, a retried batch can land **after** a later one: reordering.
- **Batching (real log segments):** 2,000 small JSON records (about 87 bytes each) became **11 batches** with `batch.size` 16 KB and **1 batch** with 1 MB (`linger.ms` 10 s, so only the size limit or the final `flush()` closes a batch). Bigger batches = fewer requests and better compression, at the cost of latency up to `linger.ms`.
- **Compression (real, per batch):** about **15×** smaller with gzip, **8×** with lz4, **20×** with zstd on these repetitive JSON records (173,967 bytes uncompressed). The broker stores the batch compressed as sent (if the topic's `compression.type=producer`, the default), so disk and network both shrink; consumers decompress. **zstd** or **lz4** are the usual choices.
- **`delivery.timeout.ms` (120 s):** the upper bound for one `send()` including retries; after it, the callback gets an error. **Always handle the callback** (or the future): a `send()` without one hides failures.
- **`max.block.ms` (60 s):** how long `send()` itself may block when metadata is missing or the 32 MB buffer is full. A producer called from a request thread can stall your API for a minute if the cluster is down: set it lower.
- **The Java lab's partition 7 send** (a 3-partition topic) failed in the **callback**, not as an exception from `send()`: errors are asynchronous.

## 5. Consumers, groups, offsets and lag (Section 5 and the Java lab Sections 2 and 4)
> **In one line:** a group splits partitions among its members; each partition's progress is a committed offset (the **next** record to read); commit **after** processing for at-least-once; lag = end offset − committed offset.
>
> **Picture:** a team of sorters each owning some belts; the whiteboard says "belt 0: cleared up to parcel 4"; lag is how many parcels are still on each belt.

**Real consumer defaults (kafka-clients 4.4.0):** `enable.auto.commit = true`, `auto.commit.interval.ms = 5000`, `auto.offset.reset = latest`, `max.poll.records = 500`, `max.poll.interval.ms = 300000` (5 min), `session.timeout.ms = 45000`, `heartbeat.interval.ms = 3000`, `isolation.level = read_uncommitted`, `partition.assignment.strategy = [RangeAssignor, CooperativeStickyAssignor]`, `group.protocol = classic`, `fetch.min.bytes = 1`, `fetch.max.wait.ms = 500`.

**Dry run: the lab's lag table** (30 records with keys D0..D29 on 3 partitions: 11, 12 and 7 records; the group committed 4, 5 and 3):

| Partition | Committed (CURRENT-OFFSET) | LOG-END-OFFSET | LAG |
|---|---|---|---|
| docs-0 | 4 | 11 | 7 |
| docs-1 | 5 | 12 | 7 |
| docs-2 | 3 | 7 | 4 |

- Total lag **18**. A new consumer in the same group read exactly those **18** (0 overlap with the 12 already done). Then it **didn't commit** (a crash after processing), and the next consumer re-read all **18**: **at-least-once means duplicates after a crash**, so processing must be **idempotent** (upsert by id, a processed-ids table, or a version check).
- **Commit the NEXT offset:** after processing offset 41, commit 42 (the Java lab commits `offset + 1`). Committing 41 re-reads one record on restart.
- **Auto-commit's real behaviour:** offsets of records returned by the previous `poll()` are committed during a later `poll()` (or on close) every 5 s. If you hand records to another thread and return to `poll()`, auto-commit can commit records **not yet processed**: a crash then **loses** them. Use manual commits (`commitSync` after a batch, or Spring Kafka's ack modes) when you process asynchronously.
- **`auto.offset.reset`** applies **only** when the group has no committed offset (new group, or offsets expired after `offsets.retention.minutes`, 7 days by default, from memory) or the offset is out of range (deleted by retention). `latest` (the default) **skips** everything already in the topic; a brand-new service usually wants `earliest`.
- **`kafka-consumer-groups.sh` (run in the lab):**
  - `--describe --group G`: the table above, plus the consumer id and host per partition (who is stuck?).
  - `--reset-offsets --to-earliest | --to-latest | --to-datetime 2026-12-09T03:00:00.000 | --shift-by -2 | --to-offset N` with `--dry-run` first, then `--execute`. The group must be **empty** (stop the consumers). The lab moved partition 0 from 4 to **2** (`--shift-by -2`): lag 9.
  - `--list`, `--delete --group G`, `--delete-offsets`.
- **The new consumer protocol (KIP-848, `group.protocol=consumer`, GA in Kafka 4.0, from memory):** the broker computes assignments and rebalances incrementally without "stop the world" sync barriers; the Java lab ran two consumers with it on 4.4.0 (Section 6 of the Java output).

**Debugging consumer lag in production, step by step:**
1. Is lag **growing** or just **high**? Graph `records-lag-max` (consumer metric) or the exporter's lag per partition over time. A steady high lag that doesn't grow = the group keeps up but started behind.
2. **One partition or all?** One partition lagging = a hot key (skewed keys) or one slow/stuck consumer (thread dump it; a poison record retried forever?). All partitions = not enough processing capacity.
3. **Are consumers rebalancing in a loop?** Look for "Rebalance" / "member left" logs; `max.poll.interval.ms` exceeded (processing a 500-record poll takes longer than 5 minutes) kicks the member out, its partitions move, it rejoins, repeat. Fix: smaller `max.poll.records`, faster processing, or longer interval.
4. **Capacity:** consumers ≤ partitions (extra ones idle); per-record time × records/s ≤ 1 per consumer thread. Scale consumers up to the partition count, batch database writes, process in parallel per key (e.g. a keyed executor) while keeping per-key order.
5. **Downstream:** is the database or an API the real bottleneck (slow queries, connection pool waits)?
6. **Committed but not moving:** a transactional topic's lag never reaches 0 because the last commit marker occupies an offset (Section 7); `read_committed` consumers also wait for open transactions (the **last stable offset**).

## 6. Rebalancing: eager vs cooperative (Section 6 of the output)
> **In one line:** with eager assignors (Range, RoundRobin) **every** member gives up **all** its partitions at each rebalance; with cooperative-sticky, members keep what they can and give up only what moves.
>
> **Picture:** a seating change where everybody stands up and sits again (eager) vs only the people who must move get up (cooperative).

- **Real numbers:** a group with one consumer owning 4 partitions; a second consumer joins:
  - `range`: consumer 1 **revoked all 4** in one call, then got 2 back; consumer 2 got 2.
  - `cooperative-sticky`: consumer 1 **revoked only 2**; it kept processing the other 2 the whole time; consumer 2 got 2.
- Why it matters: during an eager rebalance the whole group stops consuming. With 50 consumers and frequent rolling deployments, that's minutes of zero throughput per deploy.
- The Java default `[RangeAssignor, CooperativeStickyAssignor]` (read from the real client) allows a rolling upgrade from Range to CooperativeSticky (first deploy both, then remove Range, from memory).
- **Static membership** (`group.instance.id`, from memory): a restarting pod with the same instance id gets its partitions back without a rebalance if it returns within `session.timeout.ms`. Great on Kubernetes StatefulSets.
- **The rebalance listener** (Java lab Section 4): `onPartitionsRevoked` is where you **commit** what you processed (or finish in-flight work) before losing the partition; `onPartitionsAssigned` is where you load per-partition state or seek.
- **What the assignors do inside** (MiniKafka, cross-checked against the real classes): **Range** works per topic, in topic name order: sort the subscribed members by id; each gets `partitions / members`, the first `partitions % members` one extra, as contiguous ranges, so with several topics the **same** first members get the extras every time (unbalanced: practice C2). **RoundRobin** lays all partitions of all topics in one sorted list and deals them out like cards to members sorted by id, skipping members not subscribed to that topic.

## 7. Exactly-once: idempotence, transactions, read_committed (Section 7 of the output and Java lab Section 5)
> **In one line:** a transactional producer writes to several partitions and commits the consumer's input offsets in the **same** transaction; `read_committed` consumers never see aborted writes; together this gives exactly-once **inside Kafka** (read from Kafka, write to Kafka).
>
> **Picture:** a bank transfer slip that debits, credits and stamps "processed" on the request in one go; if anything fails, the slip is torn up and nothing happened.

- **Real log of the lab topic `tx`:** commit 3 records, abort 2, commit 1:
  - `read_committed` saw `committed-0..2` at offsets **0, 1, 2** and `committed-3` at **7**.
  - `read_uncommitted` also saw `aborted-0`, `aborted-1` at **4, 5**.
  - The end offset is **9**: 6 records + **3 transaction markers** at offsets 3, 6 and 8. **Offsets are not contiguous** on transactional topics: never compute "number of records" as `end - start`.
- **Fencing (real):** a second producer with the same `transactional.id` called `initTransactions()`; the old one's next transaction failed with **`_FENCED`** ("fenced by a newer instance"). This is how a zombie (a paused instance that comes back after its replacement started) is stopped from writing.
- **Read-process-write:** the lab consumed 4 committed records, wrote them upper-cased to `tx_out`, and called `send_offsets_to_transaction(...)` before `commit_transaction()`. The group's committed offset became **8** while the log end is **9**: **lag 1 that never goes away** (the final commit marker). The Java lab did the same with `sendOffsetsToTransaction(offsets, consumer.groupMetadata())`: output `[DOC-0 .. DOC-4]`, committed offset **5**.
- **Rules:**
  - `transactional.id` must be **stable per logical producer** (e.g. `dms-relay-<pod ordinal>`), not random per start, or fencing can't work.
  - Consumers of the output must use `isolation.level=read_committed` (the default is `read_uncommitted`, read from the real client), or they see aborted data.
  - `transaction.timeout.ms` (60 s default, from memory): an open transaction blocks `read_committed` consumers at the **last stable offset** until it commits, aborts or times out.
- **What exactly-once does NOT cover:** side effects outside Kafka (a database write, an email, an HTTP call). For those: at-least-once delivery + an **idempotent consumer** (dedupe by key and version in the database, in the same database transaction as the effect), or the outbox pattern on the way in.

## 8. Retries, poison messages and dead-letter topics (Section 8 of the output)
> **In one line:** retry transient errors a few times with back-off; send records that can never succeed (or keep failing) to a **dead-letter topic** with the error in headers; commit and move on so one bad record doesn't block the partition.
>
> **Picture:** a sorting belt with a "problem parcels" shelf: try a stuck parcel a few times, then put it on the shelf with a note, and keep the belt moving.

- **The lab's run:** `P1` ok; `P2` (`not json`) → DLT after **1** attempt (a parse error will never succeed: don't retry it); `P3` (negative amount, a business rule) → DLT after **3** attempts; `P4` ok; lag 0 afterwards: the partition wasn't blocked.
- **DLT records keep the key and value and add headers:** `x-exception`, `x-original-topic`, `x-original-offset`, `x-attempts` (Spring Kafka's recoverer adds similar `kafka_dlt-*` headers, from memory).
- **Blocking vs non-blocking retries:**
  - **Blocking** (retry in place, `DefaultErrorHandler` with a back-off): keeps order, but the whole partition waits during back-off; long back-offs can exceed `max.poll.interval.ms` (practice C6 computes the head-of-line delay).
  - **Non-blocking** (`@RetryableTopic`: retry topics `orders-retry-0`, `-1`, ..., then `orders-dlt`, from memory): the main partition keeps flowing, but **per-key order is lost** for retried records.
- **Never retry forever** with no limit: one poison message stops the partition (lag on one partition grows, the rest are fine: a classic production signal).
- **Deserialization errors** happen **before** your listener runs; in Spring Kafka wrap the deserializer with `ErrorHandlingDeserializer`, or the consumer loops on the same bad record (from memory).
- **Replaying a DLT:** a small tool or job that reads the DLT, fixes or filters, and republishes to the main topic; keep the original key so order per key is restored as far as possible.

## 9. Retention, compaction and storage (Section 9 of the output)
> **In one line:** `cleanup.policy=delete` removes whole old **segments** by time (`retention.ms`, 7 days default) or size; `cleanup.policy=compact` keeps at least the **latest record per key** forever, and removes tombstones after `delete.retention.ms`.
>
> **Picture:** a newspaper archive that throws away whole months older than a week (retention) vs a register that keeps only each person's latest address (compaction).

- **Retention (real):** with `retention.ms=2000` and small segments, the earliest offset moved past the 5 old records within seconds. Deletion is **per closed segment** (the active segment is never deleted), so data may live longer than `retention.ms` until its segment rolls (`segment.ms` 7 days / `segment.bytes` 1 GB by default, from memory).
- **Compaction (real):** 7 updates of 3 vessels: `V1: AT_SEA, ANCHORED, BERTHED`, `V2: IN_PORT` then a **tombstone**, `V3: AT_SEA, IN_PORT`. After the cleaner ran: **`V1=BERTHED @4, V3=IN_PORT @6`**: the latest per key, **original offsets kept** (gaps), and V2 gone after its tombstone aged past `delete.retention.ms`.
- Uses of compaction: current state per entity (vessel status, user settings), Kafka Streams changelogs, `__consumer_offsets` itself. A new consumer can read the whole compacted topic to rebuild a cache.
- Compaction guarantees (from memory): a consumer that reads from the start sees at least the last value per key; the active segment and records younger than `min.compaction.lag.ms` aren't compacted; order per key is preserved.
- **Tiered storage** (KIP-405, production-ready in 3.9, from memory): old segments move to S3-like object storage; brokers keep only recent data locally.
- **Sizing disk:** `bytes/s × retention × replication factor` (practice A1).

## 10. Spring Kafka (from memory, not run on the box)
> **In one line:** Spring Boot builds the producer and consumer factories from `spring.kafka.*`; you send with `KafkaTemplate`, receive with `@KafkaListener`, and handle failures with `DefaultErrorHandler` and a dead-letter recoverer.
>
> **Picture:** the same engine (kafka-clients) with a dashboard and an automatic gearbox.

```yaml
spring:
  kafka:
    bootstrap-servers: kafka-1:9092,kafka-2:9092,kafka-3:9092
    producer:
      acks: all                       # already the client default; say it anyway
      properties:
        enable.idempotence: true
        linger.ms: 10
        compression.type: zstd
    consumer:
      group-id: dms-indexer
      auto-offset-reset: earliest
      enable-auto-commit: false       # Spring manages commits (AckMode.BATCH by default)
      max-poll-records: 200
      properties:
        partition.assignment.strategy: org.apache.kafka.clients.consumer.CooperativeStickyAssignor
        isolation.level: read_committed
    listener:
      ack-mode: record                # or batch / manual
      concurrency: 3                  # 3 consumer threads in this pod (<= partitions)
```

```java
@Service
class DocumentEventPublisher {
    private final KafkaTemplate<String, DocumentEvent> kafka;
    DocumentEventPublisher(KafkaTemplate<String, DocumentEvent> kafka) { this.kafka = kafka; }
    CompletableFuture<SendResult<String, DocumentEvent>> publish(DocumentEvent e) {
        return kafka.send("dms.document-events", e.docId(), e)          // key = docId: per-document order
                .whenComplete((r, ex) -> { if (ex != null) log.error("publish failed for {}", e.docId(), ex); });
    }
}

@Component
class DocumentIndexer {
    @KafkaListener(topics = "dms.document-events", groupId = "dms-indexer")
    void on(DocumentEvent e, @Header(KafkaHeaders.RECEIVED_PARTITION) int partition, @Header(KafkaHeaders.OFFSET) long offset) {
        if (e.amount() != null && e.amount().signum() < 0) throw new InvalidEventException("negative amount");   // not retryable
        searchIndex.upsert(e.docId(), e.version(), e);                    // idempotent: an older version is ignored
    }
}

@Configuration
class KafkaErrorConfig {
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<Object, Object> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,       // default target: <topic>-dlt, same partition (from memory: ".DLT" before Spring Kafka 3.x? check your version)
                (rec, ex) -> new TopicPartition(rec.topic() + ".DLT", rec.partition()));
        var handler = new DefaultErrorHandler(recoverer, new ExponentialBackOffWithMaxRetries(3) {{ setInitialInterval(1000); setMultiplier(2); }});
        handler.addNotRetryableExceptions(InvalidEventException.class, DeserializationException.class);
        return handler;
    }
}
```

- `@KafkaListener` runs on the listener container's consumer thread(s); `concurrency: 3` = 3 `KafkaConsumer`s in this instance. Total consumers across pods ≤ partitions.
- **Ack modes** (from memory): `BATCH` (default: commit after the records of one poll are processed), `RECORD`, `MANUAL` / `MANUAL_IMMEDIATE` (you call `Acknowledgment.acknowledge()`).
- **`DefaultErrorHandler`**: retries in place with the back-off (seeks back so the record is redelivered), then calls the recoverer (DLT); `addNotRetryableExceptions` skips retries for hopeless errors. I'm not certain of the exact default DLT suffix across Spring Kafka versions; check your version's docs (`-dlt` in recent versions, from memory) and name it explicitly as above.
- **`@RetryableTopic(attempts = "4", backoff = @Backoff(delay = 1000, multiplier = 2))`**: non-blocking retries through retry topics, then a DLT (`@DltHandler` method).
- **Transactions:** `spring.kafka.producer.transaction-id-prefix: dms-tx-` makes `KafkaTemplate` transactional; a `@KafkaListener` with a `KafkaTransactionManager` commits the consumed offsets in the same transaction (read-process-write exactly-once). Mixing with a database `@Transactional` is **not** atomic across both (best-effort ordering of commits).
- **Testing:** `@EmbeddedKafka` (spring-kafka-test) or Testcontainers `KafkaContainer` (a real broker in KRaft mode).

## 11. Schema Registry basics (from memory, not run on the box)
> **In one line:** producers register a schema once and send a small schema id with each record; consumers fetch the schema by id; compatibility rules stop a producer from publishing a change that breaks consumers.
>
> **Picture:** a form library: every form has a number; the letter only says "form 17, version 3" and the reader looks the layout up.

- Wire format (Confluent, from memory): 1 magic byte `0`, a 4-byte schema id, then the Avro/Protobuf/JSON payload.
- Subjects: by default `<topic>-value` and `<topic>-key`; each subject has versions.
- **Compatibility modes:** `BACKWARD` (default: new consumers can read old data: you may delete fields or add fields **with defaults**), `FORWARD` (old consumers can read new data), `FULL` (both), `NONE`, and the `_TRANSITIVE` variants (against all versions, not only the last).
- Upgrade order: with `BACKWARD`, upgrade **consumers first**, then producers.
- Safe changes: add an optional field with a default; unsafe: rename a field, change a type, remove a field without a default (Avro), reuse a Protobuf field number ([Day 12](day-12-grpc-and-protobuf.md)).
- Alternatives: Apicurio Registry, AWS Glue Schema Registry; or plain JSON with a version field and tolerant readers (simpler, no enforcement).

## 12. The lab: MiniKafka, the partitioner and two assignors in Java (JDK only)
> **In one line:** 30 lines of murmur2 and 25 lines of assignors reproduce the real client's decisions exactly.
>
> **Picture:** writing the post office's sorting rule on one sheet of paper and checking it against the real sorting machine.

- **murmur2 inside:** the hash reads the key 4 bytes at a time as a little-endian `int`, multiplies by the constant `0x5bd1e995`, xor-shifts by 24, mixes into `h`; the 1–3 leftover bytes are mixed at the end (`switch` with deliberate fall-through); a final avalanche `h ^= h >>> 13; h *= m; h ^= h >>> 15`. Java's `int` multiplication **overflows silently mod 2³²**, which is exactly what the algorithm wants (the Python model masks with `& 0xffffffff` to get the same effect). O(key length) time, O(1) space.
- `String.getBytes(StandardCharsets.UTF_8)`: the partition depends on the **bytes**, so a Tamil key (`சென்னை`, 18 bytes) hashes differently from the same text in another encoding. Always serialize keys the same way in every service.
- **Built-ins used:** `TreeMap` (a red-black tree: sorted keys for topics and members, O(log n) per put), `HashSet.contains` (O(1) average), `StringJoiner`, `ArrayList`.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
// MiniKafka: the Java client's key -> partition rule (murmur2) and the Range and RoundRobin group assignors, JDK only.
// stdin lines:  "P <n> <key>"                       -> the partition of a UTF-8 key among n partitions
//               "R|t1:3,t2:2|c1=t1,t2;c2=t1"        -> RangeAssignor result      ("RR|..." -> RoundRobinAssignor)
// stdout: one line per input.
public class MiniKafka {
    // Kafka's murmur2 (Utils.murmur2): 32-bit MurmurHash2 with seed 0x9747b28c, reading 4 bytes at a time, little-endian
    static int murmur2(byte[] data) {
        int length = data.length, seed = 0x9747b28c; final int m = 0x5bd1e995, r = 24;
        int h = seed ^ length, length4 = length / 4;
        for (int i = 0; i < length4; i++) {
            int i4 = i * 4;
            int k = (data[i4] & 0xff) + ((data[i4 + 1] & 0xff) << 8) + ((data[i4 + 2] & 0xff) << 16) + ((data[i4 + 3] & 0xff) << 24);
            k *= m; k ^= k >>> r; k *= m; h *= m; h ^= k;          // int overflow is intended: arithmetic mod 2^32
        }
        switch (length % 4) {                                     // the 1-3 leftover bytes (fall-through on purpose)
            case 3: h ^= (data[(length & ~3) + 2] & 0xff) << 16;
            case 2: h ^= (data[(length & ~3) + 1] & 0xff) << 8;
            case 1: h ^= data[length & ~3] & 0xff; h *= m;
        }
        h ^= h >>> 13; h *= m; h ^= h >>> 15;
        return h;
    }
    static int partition(String key, int n) { return (murmur2(key.getBytes(StandardCharsets.UTF_8)) & 0x7fffffff) % n; }   // toPositive, not Math.abs

    // parse "t1:3,t2:2" and "c1=t1,t2;c2=t1"
    static String assign(String line) {
        String[] p = line.split("\\|", -1); boolean range = p[0].equals("R");
        TreeMap<String, Integer> parts = new TreeMap<>();
        for (String t : p[1].split(",")) { String[] x = t.split(":"); parts.put(x[0], Integer.parseInt(x[1])); }
        TreeMap<String, Set<String>> subs = new TreeMap<>();      // members sorted by id (Kafka sorts member ids when there are no instance ids)
        for (String c : p[2].split(";")) { String[] x = c.split("="); subs.put(x[0], new HashSet<>(Arrays.asList(x[1].split(",")))); }
        TreeMap<String, List<String>> out = new TreeMap<>(); subs.keySet().forEach(c -> out.put(c, new ArrayList<>()));
        if (range) {
            for (var t : parts.entrySet()) {                      // per topic: split the partitions into contiguous ranges
                List<String> cs = new ArrayList<>(); for (var s : subs.entrySet()) if (s.getValue().contains(t.getKey())) cs.add(s.getKey());
                if (cs.isEmpty()) continue;
                int per = t.getValue() / cs.size(), extra = t.getValue() % cs.size(), next = 0;
                for (int i = 0; i < cs.size(); i++) { int len = per + (i < extra ? 1 : 0);   // the first "extra" consumers get one more
                    for (int k = 0; k < len; k++) out.get(cs.get(i)).add(t.getKey() + "-" + (next + k)); next += len; }
            }
        } else {                                                  // round robin over ALL partitions, skipping members not subscribed
            List<String> cs = new ArrayList<>(subs.keySet()); int ptr = 0;
            for (var t : parts.entrySet()) for (int k = 0; k < t.getValue(); k++) {
                boolean any = false; for (String c : cs) any |= subs.get(c).contains(t.getKey()); if (!any) continue;
                while (!subs.get(cs.get(ptr % cs.size())).contains(t.getKey())) ptr++;
                out.get(cs.get(ptr % cs.size())).add(t.getKey() + "-" + k); ptr++;
            }
        }
        StringJoiner j = new StringJoiner(" "); out.forEach((c, l) -> j.add(c + "=" + l)); return j.toString();
    }
    public static void main(String[] args) throws Exception {
        var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, StandardCharsets.UTF_8)); var out = new StringBuilder(); String l;
        while ((l = in.readLine()) != null) {
            if (l.startsWith("P ")) { String[] x = l.split(" ", 3); out.append(partition(x[2], Integer.parseInt(x[1]))); }
            else out.append(assign(l));
            out.append('\n'); }
        System.out.print(out);
    }
}
```

The real-class runner used by the cross-check:

```java
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.clients.consumer.internals.AbstractPartitionAssignor;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.utils.Utils;
import java.nio.charset.StandardCharsets;
import java.util.*;
// The same questions answered by the REAL kafka-clients 4.4.0 classes (Utils.murmur2, RangeAssignor, RoundRobinAssignor).
public class XRun {
    public static void main(String[] args) throws Exception {
        var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, StandardCharsets.UTF_8)); var out = new StringBuilder(); String l;
        while ((l = in.readLine()) != null) {
            if (l.startsWith("P ")) { String[] x = l.split(" ", 3); out.append(Utils.toPositive(Utils.murmur2(x[2].getBytes(StandardCharsets.UTF_8))) % Integer.parseInt(x[1])); }
            else {
                String[] p = l.split("\\|", -1); AbstractPartitionAssignor a = p[0].equals("R") ? new RangeAssignor() : new RoundRobinAssignor();
                Map<String, Integer> parts = new HashMap<>(); for (String t : p[1].split(",")) { String[] x = t.split(":"); parts.put(x[0], Integer.parseInt(x[1])); }
                Map<String, ConsumerPartitionAssignor.Subscription> subs = new HashMap<>();
                for (String c : p[2].split(";")) { String[] x = c.split("="); subs.put(x[0], new ConsumerPartitionAssignor.Subscription(Arrays.asList(x[1].split(",")))); }
                Map<String, List<TopicPartition>> res = a.assign(parts, subs); StringJoiner j = new StringJoiner(" ");
                for (String c : new TreeSet<>(res.keySet())) { List<String> tp = new ArrayList<>(); for (TopicPartition t : res.get(c)) tp.add(t.topic() + "-" + t.partition());
                    tp.sort(Comparator.comparing((String s) -> s.substring(0, s.lastIndexOf('-'))).thenComparingInt(s -> Integer.parseInt(s.substring(s.lastIndexOf('-') + 1))));
                    j.add(c + "=" + tp); }
                out.append(j);
            }
            out.append('\n'); }
        System.out.print(out);
    }
}
```

## 13. The real-broker lab (confluent-kafka + the CLI tools)

```python
# Dev Essentials Day 16 lab: a REAL Apache Kafka 4.4.0 broker (KRaft, one node, 127.0.0.1:19092), driven with
# confluent-kafka 2.16.2 (librdkafka 2.16.0) and the real kafka-*.sh command-line tools. Deterministic output: no timings, no ids.
import subprocess, time, re, json
from confluent_kafka import Producer, Consumer, KafkaException, KafkaError, TopicPartition
from confluent_kafka.admin import AdminClient, NewTopic, ConfigResource
BS = '127.0.0.1:19092'; K = '/tmp/d16k/kafka_2.13-4.4.0/bin'
adm = AdminClient({'bootstrap.servers': BS})
def h(t): print(f'\n== {t} ==')
def cli(*a): return subprocess.run([f'{K}/{a[0]}', '--bootstrap-server', BS, *a[1:]], capture_output=True, text=True).stdout
def topic(name, parts=1, **cfg):
    fs = adm.create_topics([NewTopic(name, parts, 1, config={k.replace('_', '.'): str(v) for k, v in cfg.items()})]); fs[name].result(); time.sleep(0.3); MINE.append(name)
MINE = []
def produce(p, t, items):                                 # results in SEND order (delivery callbacks arrive per partition, not in send order)
    out = {}
    def mk(i):
        def cb(err, msg): out[i] = (err.name() if err else None, msg.partition() if not err else None, msg.offset() if not err else None)
        return cb
    for i, (k, v) in enumerate(items): p.produce(t, key=k, value=v, on_delivery=mk(i))
    p.flush(30); return [out[i] for i in range(len(items))]
def consume(t, group, n, timeout=20, **cfg):
    c = Consumer({'bootstrap.servers': BS, 'group.id': group, 'auto.offset.reset': 'earliest', 'enable.auto.commit': False, **cfg}); c.subscribe([t]); got = []; end = time.time() + timeout
    while len(got) < n and time.time() < end:
        m = c.poll(0.5)
        if m is not None and not m.error(): got.append(m)
    return c, got
def lag(group):                                            # the kafka-consumer-groups.sh table, without the random consumer ids/hosts
    rows = []
    for l in cli('kafka-consumer-groups.sh', '--describe', '--group', group).splitlines():
        p = l.split()
        if len(p) >= 6 and p[0] == group: rows.append(f'{p[1]}-{p[2]} current={p[3]} end={p[4]} lag={p[5]}')
    return rows

h('1. KRaft: one process is broker and controller')
q = subprocess.run([f'{K}/kafka-metadata-quorum.sh', '--bootstrap-server', BS, 'describe', '--status'], capture_output=True, text=True).stdout
f = {k.strip(): v.strip() for k, v in (l.split(':', 1) for l in q.splitlines() if ':' in l)}
voters = json.loads(f['CurrentVoters']); print('LeaderId', f['LeaderId'], '| voters', [(v['id'], v['endpoints']) for v in voters], '| observers', f['CurrentObservers'])
print('no ZooKeeper anywhere: Kafka 4.x removed it; metadata lives in the __cluster_metadata topic (Raft log)')

h('2. Topics, partitions, keys and ordering')
topic('orders', 3)
d = cli('kafka-topics.sh', '--describe', '--topic', 'orders')
for l in d.splitlines(): print(re.sub(r'TopicId: \S+\s*', '', l).strip())
items = [(f'V{i % 4}'.encode(), f'event-{i}'.encode()) for i in range(12)]
java_like = Producer({'bootstrap.servers': BS, 'partitioner': 'murmur2_random'})
res = produce(java_like, 'orders', items)
print('partitioner murmur2 (the Java client\'s rule): key -> partition', {k.decode(): p for (k, _), (_, p, _) in zip(items, res)})
topic('orders_crc', 3)
res2 = produce(Producer({'bootstrap.servers': BS}), 'orders_crc', items)
print('librdkafka default (consistent_random = CRC32):  key -> partition', {k.decode(): p for (k, _), (_, p, _) in zip(items, res2)})
print('-> a Python/Go/C service and a Java service with default settings send the SAME key to DIFFERENT partitions')
c, got = consume('orders', 'g-order', 12); c.close()
per = {}
for m in got: per.setdefault(m.partition(), []).append(f'{m.key().decode()}:{m.value().decode()[6:]}@{m.offset()}')
for p_ in sorted(per): print(f'partition {p_}:', ' '.join(per[p_]))
print('-> order is kept per partition (per key), never across partitions')

h('3. acks, min.insync.replicas and the idempotent producer')
topic('strict', 1, min_insync_replicas=2)
for acks in ('0', '1', 'all'):
    r = produce(Producer({'bootstrap.servers': BS, 'acks': acks, 'enable.idempotence': False, 'message.timeout.ms': 5000, 'retries': 0}), 'strict', [(b'k', b'v')])
    print(f'acks={acks:<3} on a topic with replicas=1, min.insync.replicas=2 ->', r[0][0] or f'ok (offset {r[0][2]})')
print('end offset of "strict":', cli('kafka-get-offsets.sh', '--topic', 'strict').strip(), '(all three were written: see the note in Section 4 of the lesson)')
topic('idem', 1)
pi = Producer({'bootstrap.servers': BS, 'enable.idempotence': True}); r = produce(pi, 'idem', [(b'k', f'v{i}'.encode()) for i in range(5)])
print('idempotent producer: 5 sends ->', [o for _, _, o in r])
seg = subprocess.run([f'{K}/kafka-dump-log.sh', '--files', '/tmp/d16k/data/idem-0/00000000000000000000.log'], capture_output=True, text=True).stdout
for l in seg.splitlines():
    if l.startswith('baseOffset'):
        f = dict(re.findall(r'(\w+): (\S+)', l)); print(f"  batch: baseOffset {f['baseOffset']} lastOffset {f['lastOffset']} count {f['count']} baseSequence {f['baseSequence']} producerId>=0 {int(f['producerId']) >= 0} producerEpoch {f['producerEpoch']} isTransactional {f['isTransactional']}")

h('4. Batching, linger and compression (counted in the real log segments)')
for name, cfg in (('big', {'linger.ms': 10000, 'batch.size': 1000000}), ('16KB', {'linger.ms': 10000, 'batch.size': 16384}), ('gzip', {'linger.ms': 10000, 'batch.size': 16384, 'compression.type': 'gzip'}),
                  ('lz4', {'linger.ms': 10000, 'batch.size': 16384, 'compression.type': 'lz4'}), ('zstd', {'linger.ms': 10000, 'batch.size': 16384, 'compression.type': 'zstd'})):
    topic(f'b_{name}', 1)
    p = Producer({'bootstrap.servers': BS, 'enable.idempotence': False, 'acks': '1', **cfg})
    p.list_topics(f'b_{name}', timeout=10)                 # metadata first, so no record waits for it (that changed the batch count once)
    for i in range(2000): p.produce(f'b_{name}', value=json.dumps({'docId': f'D{i:06d}', 'type': 'BL', 'status': 'PENDING', 'vessel': 'MSC ANNA'}).encode())
    p.flush(30)
    seg = subprocess.run([f'{K}/kafka-dump-log.sh', '--files', f'/tmp/d16k/data/b_{name}-0/00000000000000000000.log'], capture_output=True, text=True).stdout
    batches = [l for l in seg.splitlines() if l.startswith('baseOffset')]; size = sum(int(re.search(r'size: (\d+)', l).group(1)) for l in batches)
    sizes.append((name, len(batches), size)) if 'sizes' in globals() else globals().__setitem__('sizes', [(name, len(batches), size)])
print(f'big      linger 10 s, batch.size 1 MB: {sizes[0][1]} batch(es), {sizes[0][2]:,} bytes on disk')
for name, n, size in sizes[1:]: print(f'{name:<8} linger 10 s, batch.size 16 KB: {n} batches, ' + (f'{size:,} bytes on disk' if name == '16KB' else f'about {round(sizes[1][2] / size)}x smaller than uncompressed'))
print('(compressed sizes change by a few bytes per run because each batch stores its records\' timestamps)')

h('5. Consumer groups, offsets, commits and lag (kafka-consumer-groups.sh)')
topic('docs', 3); pm = Producer({'bootstrap.servers': BS, 'partitioner': 'murmur2_random'})
produce(pm, 'docs', [(f'D{i}'.encode(), f'v{i}'.encode()) for i in range(30)])
c, got = consume('docs', 'g-lag', 30)
print('records per partition (murmur2 of keys D0..D29):', {p_: sum(m.partition() == p_ for m in got) for p_ in range(3)})
c.commit(offsets=[TopicPartition('docs', 0, 4), TopicPartition('docs', 1, 5), TopicPartition('docs', 2, 3)], asynchronous=False); c.close()
got = [m for m in got if m.offset() < {0: 4, 1: 5, 2: 3}[m.partition()]]
print('after processing and committing 4 + 5 + 3 = 12 of 30 (kafka-consumer-groups.sh --describe):'); [print('  ', r) for r in lag('g-lag')]
print('total lag', sum(int(r.split('lag=')[1]) for r in lag('g-lag')))
c, got2 = consume('docs', 'g-lag', 18); print('a new consumer in the same group continues: got', len(got2), 'more; overlap with the first 12:', len({(m.partition(), m.offset()) for m in got2} & {(m.partition(), m.offset()) for m in got}))
c.close()                                             # NOT committed: a crash after processing
c, got3 = consume('docs', 'g-lag', 18); c.close(); print('crash before commit -> the next consumer re-reads', len(got3), 'records (at-least-once: duplicates, so make processing idempotent)')
print(cli('kafka-consumer-groups.sh', '--group', 'g-lag', '--topic', 'docs', '--reset-offsets', '--to-earliest', '--dry-run').count('docs'), 'partitions in the dry-run plan of --reset-offsets --to-earliest (needs the group to be empty)')
out = cli('kafka-consumer-groups.sh', '--group', 'g-lag', '--topic', 'docs:0', '--reset-offsets', '--shift-by', '-2', '--execute')
print('after --shift-by -2 on partition 0:', [r for r in lag('g-lag') if r.startswith('docs-0')], '| tool said:', ' '.join(out.split()[:12]))

h('6. Rebalancing: eager (range) vs cooperative-sticky')
for strat in ('range', 'cooperative-sticky'):
    t = f'rb_{strat[:4]}'; topic(t, 4); revoked = {1: [], 2: []}; assigned = {1: [], 2: []}
    def mk(i):
        cc = Consumer({'bootstrap.servers': BS, 'group.id': f'g-{t}', 'partition.assignment.strategy': strat, 'auto.offset.reset': 'earliest', 'session.timeout.ms': 10000, 'heartbeat.interval.ms': 500})
        cc.subscribe([t], on_assign=lambda c_, ps: assigned[i].append(sorted(p.partition for p in ps)), on_revoke=lambda c_, ps: revoked[i].append(sorted(p.partition for p in ps)))
        return cc
    c1 = mk(1); end = time.time() + 20
    while not assigned[1] and time.time() < end: c1.poll(0.2)
    c2 = mk(2); end = time.time() + 30
    while time.time() < end:
        c1.poll(0.2); c2.poll(0.2)
        own1 = set(sum(assigned[1], [])) - set(sum(revoked[1], [])) if strat != 'range' else set(assigned[1][-1]) if len(assigned[1]) > 1 else set()
        if strat == 'range' and len(assigned[1]) > 1 and assigned[2]: break
        if strat != 'range' and assigned[2] and sum(len(a) for a in assigned[2]) == 2: break
    print(f'{strat}: consumer 1 first got {assigned[1][0]}; when consumer 2 joined, consumer 1 gave up {[len(r) for r in revoked[1]]} partition(s) per revoke call'
          f' and consumer 2 ended with {sum(len(a) for a in assigned[2])} partitions')
    c1.close(); c2.close()

h('7. Transactions and read_committed')
topic('tx', 1)
tp = Producer({'bootstrap.servers': BS, 'transactional.id': 'dms-tx-1'}); tp.init_transactions()
tp.begin_transaction(); [tp.produce('tx', value=f'committed-{i}'.encode()) for i in range(3)]; tp.commit_transaction()
tp.begin_transaction(); [tp.produce('tx', value=f'aborted-{i}'.encode()) for i in range(2)]; tp.flush(); tp.abort_transaction()
tp.begin_transaction(); tp.produce('tx', value=b'committed-3'); tp.commit_transaction()
for iso in ('read_committed', 'read_uncommitted'):
    c, got = consume('tx', f'g-{iso}', 6, timeout=8, **{'isolation.level': iso}); c.close()
    print(f'{iso:<16}:', [(m.value().decode(), m.offset()) for m in got])
print('end offset', cli('kafka-get-offsets.sh', '--topic', 'tx').strip(), '-> 6 records + 3 transaction markers (commit, abort, commit) use offsets too: gaps are normal')
tp2 = Producer({'bootstrap.servers': BS, 'transactional.id': 'dms-tx-1'}); tp2.init_transactions()   # same id: a restarted instance
try:
    tp.begin_transaction(); tp.produce('tx', value=b'zombie'); tp.commit_transaction()
except KafkaException as e: print('the old producer with the same transactional.id is FENCED:', e.args[0].name())
print('kafka-transactions.sh list shows the id:', 'dms-tx-1' in subprocess.run([f'{K}/kafka-transactions.sh', '--bootstrap-server', BS, 'list'], capture_output=True, text=True).stdout)
# read-process-write: consume from tx, write upper-cased to tx_out, and commit the input offsets INSIDE the same transaction
topic('tx_out', 1)
c, got = consume('tx', 'g-rpw', 4, timeout=8, **{'isolation.level': 'read_committed'})
tp2.begin_transaction()
for m in got: tp2.produce('tx_out', value=m.value().upper())
tp2.send_offsets_to_transaction([TopicPartition('tx', 0, got[-1].offset() + 1)], c.consumer_group_metadata()); tp2.commit_transaction(); c.close()
print('read-process-write committed atomically; group g-rpw position:', lag('g-rpw'))

h('8. Retries, poison messages and a dead-letter topic')
topic('pay', 1); topic('pay.DLT', 1)
produce(pm, 'pay', [(b'P1', b'{"amt": 100}'), (b'P2', b'not json'), (b'P3', b'{"amt": -5}'), (b'P4', b'{"amt": 7}')])
c, got = consume('pay', 'g-pay', 4); dlt = Producer({'bootstrap.servers': BS}); log = []
for m in got:
    for attempt in range(1, 4):
        try:
            v = json.loads(m.value())
            if v['amt'] < 0: raise ValueError('negative amount')
            log.append(f'{m.key().decode()} ok on attempt {attempt}'); break
        except (ValueError, json.JSONDecodeError) as e:
            if isinstance(e, json.JSONDecodeError) or attempt == 3:   # a parse error will never succeed: no point retrying
                dlt.produce('pay.DLT', key=m.key(), value=m.value(), headers={'x-exception': type(e).__name__, 'x-original-topic': 'pay', 'x-original-offset': str(m.offset()), 'x-attempts': str(attempt)})
                log.append(f'{m.key().decode()} -> DLT after {attempt} attempt(s) ({type(e).__name__})'); break
    c.commit(message=m, asynchronous=False)
dlt.flush(); c.close(); [print(' ', l) for l in log]
c, dl = consume('pay.DLT', 'g-dlt', 2); c.close()
for m in dl: print('  DLT record', m.key().decode(), m.value().decode(), dict((k, v.decode()) for k, v in m.headers()))
print('  group g-pay lag after the run:', lag('g-pay'), '(the partition was not blocked by the poison message)')

h('9. Retention and compaction')
topic('ret', 1, retention_ms=2000, segment_ms=500, segment_bytes=1048576)
for i in range(5): produce(pm, 'ret', [(None, f'old-{i}'.encode())]); time.sleep(0.2)
time.sleep(1.0); produce(pm, 'ret', [(None, b'new')])
end = time.time() + 60
while time.time() < end:
    early = cli('kafka-get-offsets.sh', '--topic', 'ret', '--time', '-2').strip()
    if int(early.split(':')[2]) >= 5: break
    produce(pm, 'ret', []); time.sleep(1)
print('retention.ms=2000: the earliest offset moved past the 5 old records:', int(early.split(':')[2]) >= 5, '(old SEGMENTS deleted; a consumer behind that gets reset by auto.offset.reset)')
topic('vessel-state', 1, cleanup_policy='compact', segment_ms=300, min_cleanable_dirty_ratio=0.01, delete_retention_ms=1000, min_compaction_lag_ms=0)
ups = [(b'V1', b'AT_SEA'), (b'V2', b'IN_PORT'), (b'V1', b'ANCHORED'), (b'V3', b'AT_SEA'), (b'V1', b'BERTHED'), (b'V2', None), (b'V3', b'IN_PORT')]
for k, v in ups: produce(pm, 'vessel-state', [(k, v)])
end = time.time() + 90; seen = []
while time.time() < end:
    time.sleep(1.5); produce(pm, 'vessel-state', [(b'TICK', b'x')])                  # a new record rolls the segment so the old one can be cleaned
    c, got = consume('vessel-state', f'g-c{int(time.time())}', 100, timeout=3); c.close()
    seen = [(m.key().decode(), m.value().decode() if m.value() else None, m.offset()) for m in got if m.key() != b'TICK']
    if [x[:2] for x in seen] == [('V1', 'BERTHED'), ('V3', 'IN_PORT')]: break
print('7 updates of 3 vessels (V2 deleted with a tombstone), after the cleaner ran:', seen)
print('-> latest value per key, original offsets kept (gaps), the tombstone removed after delete.retention.ms')

h('10. Clean up')
fs = adm.delete_topics(MINE); [f.result() for f in fs.values()]; print('deleted the', len(fs), 'lab topics')
gs = [g.group_id for g in adm.list_consumer_groups().result().valid if g.group_id.startswith('g-')]
time.sleep(1); [f.result() for f in adm.delete_consumer_groups(gs).values()] if gs else None; print('deleted the lab consumer groups')
```

The broker script (`kafka.sh`):

```bash
#!/bin/bash
# start (or stop) one throwaway Apache Kafka 4.4.0 broker in KRaft mode (broker + controller in one process), 127.0.0.1 only, data under /tmp/d16k
K=/tmp/d16k/kafka_2.13-4.4.0; D=/tmp/d16k
if [ "$1" = stop ]; then pkill -u box -f "$D/kafka_2.13" ; while pgrep -u box -f "$D/kafka_2.13" >/dev/null; do sleep 1; done; exit 0; fi
cat > $D/server.properties <<P
process.roles=broker,controller
node.id=1
controller.quorum.bootstrap.servers=127.0.0.1:19093
listeners=PLAINTEXT://127.0.0.1:19092,CONTROLLER://127.0.0.1:19093
advertised.listeners=PLAINTEXT://127.0.0.1:19092,CONTROLLER://127.0.0.1:19093
inter.broker.listener.name=PLAINTEXT
controller.listener.names=CONTROLLER
listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT
log.dirs=$D/data
num.partitions=1
offsets.topic.replication.factor=1
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
share.coordinator.state.topic.replication.factor=1
share.coordinator.state.topic.min.isr=1
group.initial.rebalance.delay.ms=0
log.retention.check.interval.ms=5000
log.cleaner.backoff.ms=1000
P
rm -rf $D/data
$K/bin/kafka-storage.sh format --standalone -t "$($K/bin/kafka-storage.sh random-uuid)" -c $D/server.properties >/dev/null
KAFKA_HEAP_OPTS="-Xmx512m -Xms256m" nohup $K/bin/kafka-server-start.sh $D/server.properties > $D/broker.log 2>&1 &
for i in $(seq 60); do $K/bin/kafka-broker-api-versions.sh --bootstrap-server 127.0.0.1:19092 >/dev/null 2>&1 && { echo "broker up"; exit 0; }; sleep 1; done; echo "broker NOT up"; tail -20 $D/broker.log; exit 1
```

Real output (Kafka 4.4.0, confluent-kafka 2.16.2; librdkafka's own log lines go to stderr and are not shown):

```text
== 1. KRaft: one process is broker and controller ==
LeaderId 1 | voters [(1, ['CONTROLLER://127.0.0.1:19093'])] | observers []
no ZooKeeper anywhere: Kafka 4.x removed it; metadata lives in the __cluster_metadata topic (Raft log)

== 2. Topics, partitions, keys and ordering ==
Topic: orders	PartitionCount: 3	ReplicationFactor: 1	Configs: min.insync.replicas=1
Topic: orders	Partition: 0	Leader: 1	Replicas: 1	Isr: 1	Elr: 	LastKnownElr:
Topic: orders	Partition: 1	Leader: 1	Replicas: 1	Isr: 1	Elr: 	LastKnownElr:
Topic: orders	Partition: 2	Leader: 1	Replicas: 1	Isr: 1	Elr: 	LastKnownElr:
partitioner murmur2 (the Java client's rule): key -> partition {'V0': 2, 'V1': 0, 'V2': 2, 'V3': 1}
librdkafka default (consistent_random = CRC32):  key -> partition {'V0': 1, 'V1': 2, 'V2': 2, 'V3': 2}
-> a Python/Go/C service and a Java service with default settings send the SAME key to DIFFERENT partitions
partition 0: V1:1@0 V1:5@1 V1:9@2
partition 1: V3:3@0 V3:7@1 V3:11@2
partition 2: V0:0@0 V2:2@1 V0:4@2 V2:6@3 V0:8@4 V2:10@5
-> order is kept per partition (per key), never across partitions

== 3. acks, min.insync.replicas and the idempotent producer ==
acks=0   on a topic with replicas=1, min.insync.replicas=2 -> ok (offset None)
acks=1   on a topic with replicas=1, min.insync.replicas=2 -> ok (offset 1)
acks=all on a topic with replicas=1, min.insync.replicas=2 -> ok (offset 2)
end offset of "strict": strict:0:3 (all three were written: see the note in Section 4 of the lesson)
idempotent producer: 5 sends -> [0, 1, 2, 3, 4]
  batch: baseOffset 0 lastOffset 4 count 5 baseSequence 0 producerId>=0 True producerEpoch 0 isTransactional false

== 4. Batching, linger and compression (counted in the real log segments) ==
big      linger 10 s, batch.size 1 MB: 1 batch(es), 173,997 bytes on disk
16KB     linger 10 s, batch.size 16 KB: 11 batches, 173,967 bytes on disk
gzip     linger 10 s, batch.size 16 KB: 11 batches, about 15x smaller than uncompressed
lz4      linger 10 s, batch.size 16 KB: 11 batches, about 8x smaller than uncompressed
zstd     linger 10 s, batch.size 16 KB: 11 batches, about 20x smaller than uncompressed
(compressed sizes change by a few bytes per run because each batch stores its records' timestamps)

== 5. Consumer groups, offsets, commits and lag (kafka-consumer-groups.sh) ==
records per partition (murmur2 of keys D0..D29): {0: 11, 1: 12, 2: 7}
after processing and committing 4 + 5 + 3 = 12 of 30 (kafka-consumer-groups.sh --describe):
   docs-0 current=4 end=11 lag=7
   docs-1 current=5 end=12 lag=7
   docs-2 current=3 end=7 lag=4
total lag 18
a new consumer in the same group continues: got 18 more; overlap with the first 12: 0
crash before commit -> the next consumer re-reads 18 records (at-least-once: duplicates, so make processing idempotent)
3 partitions in the dry-run plan of --reset-offsets --to-earliest (needs the group to be empty)
after --shift-by -2 on partition 0: ['docs-0 current=2 end=11 lag=9'] | tool said: GROUP TOPIC PARTITION NEW-OFFSET g-lag docs 0 2

== 6. Rebalancing: eager (range) vs cooperative-sticky ==
range: consumer 1 first got [0, 1, 2, 3]; when consumer 2 joined, consumer 1 gave up [4] partition(s) per revoke call and consumer 2 ended with 2 partitions
cooperative-sticky: consumer 1 first got [0, 1, 2, 3]; when consumer 2 joined, consumer 1 gave up [2] partition(s) per revoke call and consumer 2 ended with 2 partitions

== 7. Transactions and read_committed ==
read_committed  : [('committed-0', 0), ('committed-1', 1), ('committed-2', 2), ('committed-3', 7)]
read_uncommitted: [('committed-0', 0), ('committed-1', 1), ('committed-2', 2), ('aborted-0', 4), ('aborted-1', 5), ('committed-3', 7)]
end offset tx:0:9 -> 6 records + 3 transaction markers (commit, abort, commit) use offsets too: gaps are normal
the old producer with the same transactional.id is FENCED: _FENCED
kafka-transactions.sh list shows the id: True
read-process-write committed atomically; group g-rpw position: ['tx-0 current=8 end=9 lag=1']

== 8. Retries, poison messages and a dead-letter topic ==
  P1 ok on attempt 1
  P2 -> DLT after 1 attempt(s) (JSONDecodeError)
  P3 -> DLT after 3 attempt(s) (ValueError)
  P4 ok on attempt 1
  DLT record P2 not json {'x-exception': 'JSONDecodeError', 'x-original-topic': 'pay', 'x-original-offset': '1', 'x-attempts': '1'}
  DLT record P3 {"amt": -5} {'x-exception': 'ValueError', 'x-original-topic': 'pay', 'x-original-offset': '2', 'x-attempts': '3'}
  group g-pay lag after the run: ['pay-0 current=4 end=4 lag=0'] (the partition was not blocked by the poison message)

== 9. Retention and compaction ==
retention.ms=2000: the earliest offset moved past the 5 old records: True (old SEGMENTS deleted; a consumer behind that gets reset by auto.offset.reset)
7 updates of 3 vessels (V2 deleted with a tombstone), after the cleaner ran: [('V1', 'BERTHED', 4), ('V3', 'IN_PORT', 6)]
-> latest value per key, original offsets kept (gaps), the tombstone removed after delete.retention.ms

== 10. Clean up ==
deleted the 18 lab topics
deleted the lab consumer groups
```

## 14. The real Java client (kafka-clients 4.4.0)

```java
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.*;
import java.time.Duration;
import java.util.*;
// Dev Essentials Day 16: the REAL Java client kafka-clients 4.4.0 against the real broker on 127.0.0.1:19092.
// Run: java -cp '/tmp/d16k/kafka_2.13-4.4.0/libs/*' KafkaJavaLab.java   (Spring Kafka wraps exactly these classes)
public class KafkaJavaLab {
    static final String BS = "127.0.0.1:19092";
    static Map<String, Object> base() { Map<String, Object> m = new HashMap<>(); m.put("bootstrap.servers", BS); return m; }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Producer defaults in kafka-clients 4.4.0 (read from ProducerConfig, not from memory) ==");
        Map<String, Object> pm = base(); pm.put("key.serializer", StringSerializer.class); pm.put("value.serializer", StringSerializer.class);
        ProducerConfig pc = new ProducerConfig(pm);
        for (String k : List.of("acks", "enable.idempotence", "linger.ms", "batch.size", "retries", "delivery.timeout.ms", "request.timeout.ms", "max.in.flight.requests.per.connection", "compression.type", "buffer.memory", "max.block.ms"))
            System.out.println("  " + k + " = " + pc.values().get(k));
        System.out.println("\n== 2. Consumer defaults ==");
        Map<String, Object> cm = base(); cm.put("key.deserializer", StringDeserializer.class); cm.put("value.deserializer", StringDeserializer.class); cm.put("group.id", "x");
        ConsumerConfig cc = new ConsumerConfig(cm);
        for (String k : List.of("enable.auto.commit", "auto.commit.interval.ms", "auto.offset.reset", "max.poll.records", "max.poll.interval.ms", "session.timeout.ms", "heartbeat.interval.ms", "isolation.level", "partition.assignment.strategy", "group.protocol", "fetch.min.bytes", "fetch.max.wait.ms"))
            System.out.println("  " + k + " = " + cc.values().get(k));

        try (Admin admin = Admin.create(base())) {
            admin.createTopics(List.of(new NewTopic("j-orders", 3, (short) 1), new NewTopic("j-tx-in", 1, (short) 1), new NewTopic("j-tx-out", 1, (short) 1))).all().get();
            System.out.println("\n== 3. send() with keys: partition and offset from RecordMetadata ==");
            try (KafkaProducer<String, String> p = new KafkaProducer<>(pm)) {
                for (int i = 0; i < 8; i++) {
                    RecordMetadata md = p.send(new ProducerRecord<>("j-orders", "V" + (i % 4), "event-" + i)).get();   // .get() blocks: only for demos and tests
                    System.out.println("  key V" + (i % 4) + " -> partition " + md.partition() + ", offset " + md.offset());
                }
                List<Integer> errs = new ArrayList<>();
                p.send(new ProducerRecord<>("j-orders", 7, "k", "v"), (md, e) -> errs.add(e == null ? 0 : 1));                  // partition 7 doesn't exist
                p.flush();
                System.out.println("  explicit partition 7 of a 3-partition topic -> callback error count " + errs);
            } catch (Exception e) { System.out.println("  " + e.getClass().getSimpleName()); }

            System.out.println("\n== 4. A consumer with manual commits and a rebalance listener ==");
            Map<String, Object> c1 = new HashMap<>(cm); c1.put("group.id", "j-g1"); c1.put("enable.auto.commit", false); c1.put("auto.offset.reset", "earliest");
            try (KafkaConsumer<String, String> c = new KafkaConsumer<>(c1)) {
                List<String> events = new ArrayList<>();
                c.subscribe(List.of("j-orders"), new ConsumerRebalanceListener() {
                    public void onPartitionsRevoked(Collection<TopicPartition> ps) { if (!ps.isEmpty()) events.add("revoked " + ps.size()); }   // commit here before losing them
                    public void onPartitionsAssigned(Collection<TopicPartition> ps) { events.add("assigned " + ps.size()); }
                });
                int n = 0; long end = System.currentTimeMillis() + 20_000; Map<TopicPartition, Long> last = new TreeMap<>(Comparator.comparing(TopicPartition::toString));
                while (n < 8 && System.currentTimeMillis() < end) for (ConsumerRecord<String, String> r : c.poll(Duration.ofMillis(500))) { n++; last.put(new TopicPartition(r.topic(), r.partition()), r.offset()); }
                Map<TopicPartition, OffsetAndMetadata> commit = new HashMap<>(); last.forEach((tp, off) -> commit.put(tp, new OffsetAndMetadata(off + 1)));   // commit the NEXT offset
                c.commitSync(commit);
                System.out.println("  read " + n + " records; listener events " + events + "; committed " + new TreeMap<>(Comparator.comparing(TopicPartition::toString)) {{ commit.forEach((k, v) -> put(k, v.offset())); }});
            }
            ListConsumerGroupOffsetsResult lo = admin.listConsumerGroupOffsets("j-g1");
            Map<TopicPartition, OffsetAndMetadata> offs = lo.partitionsToOffsetAndMetadata().get();
            Map<TopicPartition, OffsetSpec> latest = new HashMap<>(); offs.keySet().forEach(tp -> latest.put(tp, OffsetSpec.latest()));
            var ends = admin.listOffsets(latest).all().get(); long lag = 0; for (var e : offs.entrySet()) lag += ends.get(e.getKey()).offset() - e.getValue().offset();
            System.out.println("  lag computed with the Admin API (what lag exporters do): " + lag);

            System.out.println("\n== 5. Exactly-once read-process-write with a transactional producer ==");
            Map<String, Object> tpm = new HashMap<>(pm); tpm.put("transactional.id", "j-tx-1");
            try (KafkaProducer<String, String> p = new KafkaProducer<>(pm)) { for (int i = 0; i < 5; i++) p.send(new ProducerRecord<>("j-tx-in", "D" + i, "doc-" + i)); }
            Map<String, Object> c2 = new HashMap<>(cm); c2.put("group.id", "j-eos"); c2.put("enable.auto.commit", false); c2.put("auto.offset.reset", "earliest"); c2.put("isolation.level", "read_committed");
            try (KafkaProducer<String, String> p = new KafkaProducer<>(tpm); KafkaConsumer<String, String> c = new KafkaConsumer<>(c2)) {
                p.initTransactions(); c.subscribe(List.of("j-tx-in")); int n = 0; long end = System.currentTimeMillis() + 20_000;
                while (n < 5 && System.currentTimeMillis() < end) {
                    ConsumerRecords<String, String> rs = c.poll(Duration.ofMillis(500)); if (rs.isEmpty()) continue;
                    p.beginTransaction();
                    Map<TopicPartition, OffsetAndMetadata> o = new HashMap<>();
                    for (ConsumerRecord<String, String> r : rs) { p.send(new ProducerRecord<>("j-tx-out", r.key(), r.value().toUpperCase())); o.put(new TopicPartition(r.topic(), r.partition()), new OffsetAndMetadata(r.offset() + 1)); n++; }
                    p.sendOffsetsToTransaction(o, c.groupMetadata());          // the input offsets commit only if the output commits
                    p.commitTransaction();
                }
                System.out.println("  processed " + n + " records in transactions");
            }
            Map<String, Object> c3 = new HashMap<>(cm); c3.put("group.id", "j-check"); c3.put("auto.offset.reset", "earliest"); c3.put("isolation.level", "read_committed");
            try (KafkaConsumer<String, String> c = new KafkaConsumer<>(c3)) {
                c.subscribe(List.of("j-tx-out")); List<String> vals = new ArrayList<>(); long end = System.currentTimeMillis() + 20_000;
                while (vals.size() < 5 && System.currentTimeMillis() < end) for (var r : c.poll(Duration.ofMillis(500))) vals.add(r.value());
                System.out.println("  j-tx-out (read_committed): " + vals);
            }
            System.out.println("  committed offset of j-eos on j-tx-in: " + admin.listConsumerGroupOffsets("j-eos").partitionsToOffsetAndMetadata().get().values().iterator().next().offset());

            System.out.println("\n== 6. The new consumer group protocol (KIP-848, group.protocol=consumer) ==");
            Map<String, Object> c4 = new HashMap<>(cm); c4.put("group.id", "j-848"); c4.put("group.protocol", "consumer"); c4.put("auto.offset.reset", "earliest");
            try (KafkaConsumer<String, String> a = new KafkaConsumer<>(c4); KafkaConsumer<String, String> b = new KafkaConsumer<>(c4)) {
                a.subscribe(List.of("j-orders")); b.subscribe(List.of("j-orders")); long end = System.currentTimeMillis() + 30_000;
                while (System.currentTimeMillis() < end && a.assignment().size() + b.assignment().size() < 3 || (a.assignment().isEmpty() || b.assignment().isEmpty()) && System.currentTimeMillis() < end) { a.poll(Duration.ofMillis(200)); b.poll(Duration.ofMillis(200)); }
                List<Integer> sizes = new ArrayList<>(List.of(a.assignment().size(), b.assignment().size())); Collections.sort(sizes);
                System.out.println("  two consumers, 3 partitions, server-side assignment: sizes " + sizes);
            }
            admin.deleteTopics(List.of("j-orders", "j-tx-in", "j-tx-out")).all().get();
            for (String g : List.of("j-g1", "j-eos", "j-check", "j-848")) try { admin.deleteConsumerGroups(List.of(g)).all().get(); } catch (Exception e) { }
            System.out.println("\ndeleted the lab topics and groups");
        }
    }
}
```

Real output (JDK 21; SLF4J/log4j warnings go to stderr and are not shown):

```text
== 1. Producer defaults in kafka-clients 4.4.0 (read from ProducerConfig, not from memory) ==
  acks = -1
  enable.idempotence = true
  linger.ms = 5
  batch.size = 16384
  retries = 2147483647
  delivery.timeout.ms = 120000
  request.timeout.ms = 30000
  max.in.flight.requests.per.connection = 5
  compression.type = none
  buffer.memory = 33554432
  max.block.ms = 60000

== 2. Consumer defaults ==
  enable.auto.commit = true
  auto.commit.interval.ms = 5000
  auto.offset.reset = latest
  max.poll.records = 500
  max.poll.interval.ms = 300000
  session.timeout.ms = 45000
  heartbeat.interval.ms = 3000
  isolation.level = read_uncommitted
  partition.assignment.strategy = [class org.apache.kafka.clients.consumer.RangeAssignor, class org.apache.kafka.clients.consumer.CooperativeStickyAssignor]
  group.protocol = classic
  fetch.min.bytes = 1
  fetch.max.wait.ms = 500

== 3. send() with keys: partition and offset from RecordMetadata ==
  key V0 -> partition 2, offset 0
  key V1 -> partition 0, offset 0
  key V2 -> partition 2, offset 1
  key V3 -> partition 1, offset 0
  key V0 -> partition 2, offset 2
  key V1 -> partition 0, offset 1
  key V2 -> partition 2, offset 3
  key V3 -> partition 1, offset 1
  explicit partition 7 of a 3-partition topic -> callback error count [1]

== 4. A consumer with manual commits and a rebalance listener ==
  read 8 records; listener events [assigned 3]; committed {j-orders-0=2, j-orders-1=2, j-orders-2=4}
  lag computed with the Admin API (what lag exporters do): 0

== 5. Exactly-once read-process-write with a transactional producer ==
  processed 5 records in transactions
  j-tx-out (read_committed): [DOC-0, DOC-1, DOC-2, DOC-3, DOC-4]
  committed offset of j-eos on j-tx-in: 5

== 6. The new consumer group protocol (KIP-848, group.protocol=consumer) ==
  two consumers, 3 partitions, server-side assignment: sizes [1, 2]

deleted the lab topics and groups
```

## 15. The cross-check: MiniKafka vs the real client vs Python vs the real broker

```python
# Independent check of MiniKafka.java (JDK only) against the REAL kafka-clients 4.4.0 classes (XRun.java), a plain-Python model,
# and the REAL broker: 1,000 keys sent by librdkafka with partitioner murmur2_random to a 7-partition topic, then read back.
# usage: python3 xcheck.py [damage] [seed]   ("damage" spoils every 100th MiniKafka answer: the check must count exactly those)
import random, subprocess, sys, time
seed = int(sys.argv[2]) if len(sys.argv) > 2 else 2616; R = random.Random(seed); damage = len(sys.argv) > 1 and sys.argv[1] == 'damage'
CP = '/tmp/d16cls'; LIB = '/tmp/d16k/kafka_2.13-4.4.0/libs/*'
ALPH = 'abcXYZ019-_:/ ' + 'சென்னை' + 'é東'
def key(): return ''.join(R.choice(ALPH) for _ in range(R.choice([1, 2, 3, 4, 5, 7, 8, 12, 33, 64])))
def asg():
    topics = {f't{i}': R.randint(1, 9) for i in range(R.randint(1, 4))}; ms = [f'c{i}' for i in R.sample(range(1, 12), R.randint(1, 6))]
    subs = {m: sorted(R.sample(sorted(topics), R.randint(1, len(topics)))) for m in ms}
    return R.choice(['R', 'RR']) + '|' + ','.join(f'{t}:{n}' for t, n in topics.items()) + '|' + ';'.join(f'{m}={",".join(s)}' for m, s in subs.items())
LINES = [f'P {R.choice([1, 2, 3, 6, 7, 12, 50, 64, 100])} {key()}' for _ in range(3000)] + [asg() for _ in range(3000)]

# ---- the plain-Python model ----
def murmur2(b):
    M = 0x5bd1e995; mask = 0xffffffff; h = (0x9747b28c ^ len(b)) & mask
    for i in range(0, len(b) - len(b) % 4, 4):
        k = int.from_bytes(b[i:i + 4], 'little'); k = (k * M) & mask; k ^= k >> 24; k = (k * M) & mask; h = (h * M) & mask; h ^= k
    t = b[len(b) - len(b) % 4:]
    if len(t) >= 3: h ^= t[2] << 16
    if len(t) >= 2: h ^= t[1] << 8
    if len(t) >= 1: h ^= t[0]; h = (h * M) & mask
    h ^= h >> 13; h = (h * M) & mask; h ^= h >> 15
    return h
def py(line):
    if line.startswith('P '):
        _, n, k = line.split(' ', 2); return str((murmur2(k.encode()) & 0x7fffffff) % int(n))
    kind, ts, ss = line.split('|'); parts = dict((t, int(n)) for t, n in (x.split(':') for x in ts.split(',')))
    subs = {m: set(s.split(',')) for m, s in (x.split('=') for x in ss.split(';'))}; ms = sorted(subs); out = {m: [] for m in ms}
    if kind == 'R':
        for t in sorted(parts):
            cs = [m for m in ms if t in subs[m]]
            if not cs: continue
            q, rem = divmod(parts[t], len(cs)); start = 0
            for i, m in enumerate(cs):
                n = q + (i < rem); out[m] += [f'{t}-{p}' for p in range(start, start + n)]; start += n
    else:
        it = 0
        for t in sorted(parts):
            for p in range(parts[t]):
                if not any(t in subs[m] for m in ms): continue
                while t not in subs[ms[it % len(ms)]]: it += 1
                out[ms[it % len(ms)]].append(f'{t}-{p}'); it += 1
    key_ = lambda s: (s.rsplit('-', 1)[0], int(s.rsplit('-', 1)[1]))
    return ' '.join(f"{m}=[{', '.join(sorted(out[m], key=key_))}]" for m in ms)

inp = '\n'.join(LINES) + '\n'
mini = subprocess.run(['java', '-cp', CP, 'MiniKafka'], input=inp, capture_output=True, text=True, check=True).stdout.split('\n')
real = subprocess.run(['java', '-cp', f'{CP}:{LIB}', 'XRun'], input=inp, capture_output=True, text=True, check=True).stdout.split('\n')
pym = [py(l) for l in LINES]
if damage: mini = [m + 'X' if i % 100 == 0 else m for i, m in enumerate(mini)]
def diff(a, b, name):
    bad = [i for i in range(len(LINES)) if a[i] != b[i]]; print(f'{name}: {len(bad)} differ')
    for i in bad[:3]: print('   ', LINES[i][:70], '|', a[i][:60], '|', b[i][:60])
print(f'seed {seed}: {len(LINES)} questions (3,000 key -> partition, 3,000 group assignments: {sum(l.startswith("R|") for l in LINES)} range, {sum(l.startswith("RR|") for l in LINES)} round robin)')
diff(mini, real, 'MiniKafka vs REAL kafka-clients 4.4.0'); diff(mini, pym, 'MiniKafka vs Python model'); diff(real, pym, 'REAL kafka-clients vs Python model')
if len(sys.argv) < 4:                                    # the broker part (skipped with a third argument)
    from confluent_kafka import Producer, Consumer
    from confluent_kafka.admin import AdminClient, NewTopic
    BS = '127.0.0.1:19092'; adm = AdminClient({'bootstrap.servers': BS}); t = f'xcheck{seed}'
    adm.create_topics([NewTopic(t, 7, 1)])[t].result(); time.sleep(0.5)
    keys = [key() for _ in range(1000)]; p = Producer({'bootstrap.servers': BS, 'partitioner': 'murmur2_random'})
    for i, k in enumerate(keys): p.produce(t, key=k.encode(), value=str(i).encode())
    p.flush(30)
    c = Consumer({'bootstrap.servers': BS, 'group.id': t, 'auto.offset.reset': 'earliest'}); c.subscribe([t]); seen = {}; end = time.time() + 30
    while len(seen) < 1000 and time.time() < end:
        m = c.poll(0.5)
        if m is not None and not m.error(): seen[int(m.value())] = m.partition()
    c.close(); adm.delete_topics([t])[t].result(); time.sleep(2); [f.result() for f in adm.delete_consumer_groups([t]).values()]   # leave nothing behind
    mk = subprocess.run(['java', '-cp', CP, 'MiniKafka'], input=''.join(f'P 7 {k}\n' for k in keys), capture_output=True, text=True, check=True).stdout.split('\n')
    if damage: mk = [m + 'X' if i % 100 == 0 else m for i, m in enumerate(mk)]
    print(f'REAL broker (librdkafka murmur2_random, 7 partitions): {len(seen)} records read back; MiniKafka partition differs on {sum(str(seen.get(i)) != mk[i] for i in range(1000))}')
```

Real output (seed 2616; then the test of the test; then seed 77):

```text
seed 2616: 6000 questions (3,000 key -> partition, 3,000 group assignments: 1558 range, 1442 round robin)
MiniKafka vs REAL kafka-clients 4.4.0: 0 differ
MiniKafka vs Python model: 0 differ
REAL kafka-clients vs Python model: 0 differ
REAL broker (librdkafka murmur2_random, 7 partitions): 1000 records read back; MiniKafka partition differs on 0

seed 2616: 6000 questions (3,000 key -> partition, 3,000 group assignments: 1558 range, 1442 round robin)
MiniKafka vs REAL kafka-clients 4.4.0: 60 differ
    P 64 _ | 53X | 53
    P 64 ன | 34X | 34
    P 2 X | 0X | 0
MiniKafka vs Python model: 60 differ
    P 64 _ | 53X | 53
    P 64 ன | 34X | 34
    P 2 X | 0X | 0
REAL kafka-clients vs Python model: 0 differ
REAL broker (librdkafka murmur2_random, 7 partitions): 1000 records read back; MiniKafka partition differs on 10

seed 77: 6000 questions (3,000 key -> partition, 3,000 group assignments: 1492 range, 1508 round robin)
MiniKafka vs REAL kafka-clients 4.4.0: 0 differ
MiniKafka vs Python model: 0 differ
REAL kafka-clients vs Python model: 0 differ
REAL broker (librdkafka murmur2_random, 7 partitions): 1000 records read back; MiniKafka partition differs on 0
```

## 16. Common mistakes
1. **Assuming global order** across partitions, or sending related events with **different keys** (or no key) and expecting order.
2. **Mixed client partitioners**: a librdkafka producer (CRC32 default) and a Java producer (murmur2) writing the same keys.
3. **Adding partitions** to a keyed topic without planning for the key-to-partition change.
4. **`acks=1` (or 0) for important data**, or `acks=all` with `min.insync.replicas=1` (one copy is enough to "succeed").
5. **Ignoring send callbacks/futures**, so failed sends vanish; or calling `.get()` on every send in a hot path (one round trip per record).
6. **Auto-commit with asynchronous processing**: offsets committed before the work is done, records lost on crash.
7. **Committing the processed offset instead of offset + 1** (one duplicate per restart) or committing before processing (loss).
8. **Non-idempotent consumers** with at-least-once delivery: duplicate payments, duplicate emails.
9. **`auto.offset.reset=latest`** on a new consumer group that should process existing data.
10. **Processing longer than `max.poll.interval.ms`**: endless rebalances, lag grows, records reprocessed.
11. **More consumers than partitions** expecting more throughput.
12. **Retrying a poison message forever** (one partition stuck) or retrying non-retryable errors.
13. **Expecting exactly-once to cover database writes or HTTP calls.**
14. **Random `transactional.id` per start** (no fencing) or forgetting `read_committed` downstream.
15. **Computing record counts from offsets** on transactional or compacted topics (gaps are normal).
16. **Breaking schema changes** without a registry or compatibility rule (renaming a field consumers read).

## 17. Every-corner checklist
- [ ] I can explain topic, partition, offset, key, segment, replica, leader, ISR, controller, KRaft.
- [ ] I can compute a key's partition (murmur2, toPositive, mod) and explain the librdkafka CRC32 difference.
- [ ] I know the 4.x producer defaults (acks=all, idempotence on, linger 5 ms, batch 16 KB, delivery timeout 120 s) and what each knob trades.
- [ ] I can explain acks 0/1/all with `min.insync.replicas` and RF 3.
- [ ] I can explain idempotence (PID, epoch, sequence, 5 in-flight) and why order holds with retries.
- [ ] I know the consumer defaults (auto-commit 5 s, reset latest, 500 records, 5 min poll interval, read_uncommitted).
- [ ] I can read and reset offsets with `kafka-consumer-groups.sh` and debug lag step by step.
- [ ] I can explain eager vs cooperative rebalancing, static membership and the rebalance listener.
- [ ] I can implement read-process-write exactly-once and say what it doesn't cover.
- [ ] I can design retries + DLT (blocking vs non-blocking) and handle deserialization errors.
- [ ] I can explain retention vs compaction, tombstones, segments, tiered storage.
- [ ] I can configure Spring Kafka (`KafkaTemplate`, `@KafkaListener`, ack modes, concurrency, `DefaultErrorHandler`, `@RetryableTopic`, transactions).
- [ ] I can explain Schema Registry, the wire format and compatibility modes.

## 18. Interview questions with answers
1. **How does Kafka guarantee order?** Only within a partition; records with the same key go to the same partition (murmur2 mod N in Java), so per-key order holds as long as the partition count and partitioner don't change and the producer is idempotent (or has 1 in-flight request).
2. **acks=all vs acks=1?** `1`: the leader only, lost if it dies before replication. `all`: all in-sync replicas; with RF 3 and `min.insync.replicas=2`, it survives one broker loss and refuses writes when only one copy would exist.
3. **What does the idempotent producer do?** The broker deduplicates retried batches by producer id + epoch + sequence per partition and rejects gaps, so retries neither duplicate nor reorder. On by default since Kafka 3.0.
4. **At-least-once vs exactly-once?** At-least-once: commit after processing; duplicates possible after a crash; make consumers idempotent. Exactly-once in Kafka: transactional producer + offsets in the transaction + `read_committed`; it covers Kafka-to-Kafka only.
5. **What is consumer lag and how do you fix it?** End offset minus committed offset per partition. Check whether it's one partition (hot key, stuck consumer, poison record) or all (capacity), look for rebalance loops (`max.poll.interval.ms`), scale consumers up to the partition count, speed up or batch the downstream work.
6. **What happens during a rebalance?** Members rejoin and the assignor redistributes partitions; with eager assignors everyone stops and gives up all partitions; with cooperative-sticky only moved partitions are revoked; the new KIP-848 protocol makes it incremental on the broker side.
7. **How do you handle a poison message?** Classify errors; don't retry non-retryable ones; retry transient ones a few times with back-off; then send to a DLT with error headers, commit and continue; alert and replay from the DLT after fixing.
8. **Why is lag never 0 on a transactional topic?** The commit marker after the last record takes an offset, and consumers commit the offset after the last **data** record they saw, so lag stays at 1 until the next record.
9. **Retention vs compaction?** Retention deletes old segments by time/size; compaction keeps the latest record per key and removes tombstoned keys after `delete.retention.ms`; you can combine both (`compact,delete`).
10. **What replaced ZooKeeper?** KRaft: a Raft quorum of controllers storing metadata in the `__cluster_metadata` log; ZooKeeper mode was removed in 4.0.
11. **How many partitions?** Enough for the required parallelism (consumers ≤ partitions) and throughput per partition, with headroom, because adding partitions later moves keys.
12. **What is `max.poll.interval.ms`?** The maximum time between `poll()` calls before the consumer is considered dead and its partitions reassigned (5 minutes by default).
13. **How do you send an event and update a database atomically?** You can't with one transaction; use the outbox pattern (write the event row in the DB transaction, relay it to Kafka) or change data capture (Debezium, MongoDB change streams), with idempotent consumers.
14. **What does Schema Registry give you?** Central schemas with ids, small messages, and compatibility enforcement (BACKWARD by default) so producers can't break consumers.
15. **What is a zombie producer and how is it fenced?** An old instance that resumes after its replacement started; the replacement's `initTransactions()` bumps the epoch for the same `transactional.id`, and the broker rejects the old epoch (`PRODUCER_FENCED`).

## 19. Scenario-based questions
1. **The document indexer's lag grows on partition 7 only.** Probably a poison record retried forever or one huge customer's key. Check the consumer's logs for the same offset failing; check key distribution; fix with not-retryable classification + DLT, or a better key.
2. **After a deploy, the same approvals were emailed twice.** Consumers restarted after processing but before committing (at-least-once). Make the email step idempotent (a sent-notifications table keyed by approvalId + version) and commit after a batch in `onPartitionsRevoked`.
3. **A Python service and a Java service both publish `vessel-events` and per-vessel order is broken.** The Python producer uses librdkafka's CRC32 partitioner; set `partitioner=murmur2_random` (and the same key serialization).
4. **Rebalances every few minutes, lag grows.** `max.poll.records=500` × 1 s per record > 5 minutes: members are kicked out. Lower `max.poll.records`, speed up processing (batch DB writes), or raise `max.poll.interval.ms`; switch to cooperative-sticky to soften each rebalance.
5. **Kubernetes rolling restarts cause a storm of rebalances.** Use static membership (`group.instance.id` from the pod name) with an adequate `session.timeout.ms`, cooperative-sticky, or the new consumer protocol.
6. **A new consumer group missed all historical documents.** `auto.offset.reset=latest` (the default). Reset with `kafka-consumer-groups.sh --reset-offsets --to-earliest --execute` while the group is stopped, and set `earliest` in config.
7. **"Exactly-once" is on, but a database still gets duplicates.** Kafka transactions don't cover the database. Use an idempotent upsert keyed by event id/version, or store consumed offsets in the same database transaction and seek to them on start.
8. **Disk on brokers fills up.** Check retention per topic (someone set `retention.ms=-1`), compacted topics with unbounded keys, replication factor × bytes/s; add tiered storage or shorten retention; alert on disk at 70%.
9. **Producer `send()` blocks API threads for 60 seconds during a Kafka outage.** `max.block.ms` default 60 s and a full buffer: lower it, fail fast with a fallback (outbox table), and never call Kafka synchronously from a latency-critical request path.
10. **You must change a field name in the event schema.** Add the new field (with a default), keep writing both for a while, upgrade consumers to read the new one, then remove the old one; enforce with Schema Registry BACKWARD compatibility.

## 20. Practice tasks
1. Run a broker locally with `kafka.sh` (or Testcontainers) and reproduce Sections 2, 5 and 7.
2. Write a Spring Boot consumer with `DefaultErrorHandler`, a not-retryable exception and a DLT; send a poison record and watch the DLT headers.
3. Build a lag dashboard query from `kafka-consumer-groups.sh --describe` output (or the Admin API as in the Java lab).
4. Implement the outbox relay from Day 15 B3 with a transactional producer and a stable `transactional.id`.
5. Do the [practice set](day-16-practice-problems.md).

## 21. Quick revision
- Partition = ordered log; key → partition by murmur2 (Java) or CRC32 (librdkafka default!); order only per partition; adding partitions moves keys.
- Producer 4.x defaults: acks=all, idempotence on, linger 5 ms, batch 16 KB, retries ∞ within delivery.timeout 120 s, 5 in flight; compress with zstd/lz4 (8–20× on JSON here).
- RF 3 + min.insync 2 + acks=all = no acknowledged write lost with one broker down (test it on a real multi-broker cluster).
- Consumer: commit offset + 1 after processing; auto-commit 5 s can lose async work; reset latest by default; lag = end − committed; one consumer per partition max.
- Rebalance: eager revokes all; cooperative-sticky revokes only moved partitions; static membership; KIP-848 protocol.
- Exactly-once = transactional producer + offsets in the transaction + read_committed; markers take offsets (gaps, lag 1); fencing by transactional.id; doesn't cover external side effects.
- Errors: classify, retry transient with back-off, DLT with headers, never block a partition forever; deserialization errors need ErrorHandlingDeserializer.
- Retention deletes old segments; compaction keeps the latest per key and drops tombstones later; offsets keep gaps.
- KRaft replaced ZooKeeper (removed in 4.0); Schema Registry: id in the message, BACKWARD by default, upgrade consumers first.
