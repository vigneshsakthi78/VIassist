# System Design Day 6: Message queues and event-driven design (why queues, queue vs log, Kafka's model built in Java: topics, partitions, offsets, consumer groups; at-most-once, at-least-once and exactly-once; idempotent consumers; the outbox pattern; retries, backoff and dead-letter queues; consumer lag; event notification, event-carried state, event sourcing, CQRS; sagas)

**Goal:**
- Explain what a queue buys you (decoupling, buffering spikes, retries) and what it costs (delay, duplicates, ordering questions).
- Describe Kafka's model precisely: topics, partitions, offsets, keys, consumer groups, replication and acknowledgements.
- Say which delivery guarantee you get and why, and make consumers **idempotent** so duplicates are harmless.
- Publish events reliably with the **outbox pattern** instead of a fragile dual write.
- Handle failures: retries with backoff, poison messages, dead-letter queues, lag.
- Use event-driven patterns (pub/sub, event sourcing, CQRS, sagas) where they fit.

**How this was verified, honestly:**
- No broker (Kafka, RabbitMQ, SQS) is installed here and nothing was downloaded. Queues, logs, offsets, crashes and retries are **simulated in plain Java**, run with JDK 21, with each program's real output pasted under it; random simulations use fixed seeds, and the key numbers were recomputed in Python.
- Product facts were read from official documentation on 5 Dec 2026 (IST). **Apache Kafka 4.4 configuration reference:** producer `acks` defaults to `all` (wait for the full in-sync replica set); `enable.idempotence` defaults to `true` ("exactly one copy of each message is written in the stream"; it requires `acks=all`); consumer `enable.auto.commit` defaults to `true` with `auto.commit.interval.ms` 5,000 ms; `isolation.level` defaults to `read_uncommitted` (`read_committed` hides aborted transactional messages); topic `min.insync.replicas` defaults to 1, and the docs suggest replication factor 3 with `min.insync.replicas=2` and `acks=all`; `retention.ms` defaults to 604,800,000 ms (7 days). **Amazon SQS Developer Guide:** standard queues are at-least-once (a message can be delivered more than once); the default visibility timeout is 30 seconds (max 12 hours); messages are retained 4 days by default (1 minute to 14 days); messages up to 1 MiB; FIFO queues allow 300 API calls per second per action without high-throughput mode (3,000 messages per second with batches of 10), and order is strict within a message group ID.

---

## 1. Simple explanation
> **In one line:** instead of one service calling another and waiting, it drops a message in a queue and moves on; another service picks the message up when it's ready, so the two don't have to be up, fast or scaled at the same time.
>
> **Picture:** a restaurant's order spike: waiters pin tickets on the rail, and cooks take them as fast as they can; a rush makes the rail longer, not the waiters slower.

Without a queue, a slow or crashed downstream service makes the caller slow or fail too, and a traffic spike hits every service at once. With a queue in between:
- **Decoupling:** the producer doesn't know or care who consumes, or how many consumers there are.
- **Buffering:** spikes become a longer queue instead of errors; consumers work at their own steady rate.
- **Reliability:** if a consumer crashes, the message waits and is retried.
- **Fan-out:** one event ("order placed") can feed many consumers (email, analytics, warehouse).

The costs: work happens **later** (seconds, or minutes under load), the caller can't get a direct answer, messages can arrive **twice** or **out of order**, and there's one more system to run.

## 2. Key definitions
> **In one line:** the vocabulary of messaging systems.
>
> **Picture:** the legend on a map, read before you follow the roads.

| Term | Meaning in plain words |
|---|---|
| Producer / consumer | Who sends messages / who processes them. |
| Queue | Messages wait until a consumer takes one; each message goes to **one** consumer and is deleted once acknowledged (SQS, RabbitMQ). |
| Log (stream) | An append-only, ordered list of messages kept for a retention period; consumers read at their own position and can re-read (Kafka, Kinesis, Pulsar). |
| Topic | A named stream of messages of one kind (`orders`). |
| Partition | One ordered slice of a topic; the unit of parallelism and ordering. |
| Offset | A message's position in its partition (0, 1, 2, ...). |
| Key | Chosen by the producer; messages with the same key go to the same partition, so they stay in order. |
| Consumer group | Consumers that share the work of a topic: each partition is read by exactly one member. |
| Commit (offset) | A consumer recording "I've processed up to here", so a restart resumes from there. |
| Ack / visibility timeout | A queue consumer confirming a message is done; if it doesn't within the timeout, the message reappears. |
| At-most-once / at-least-once / exactly-once | A message is processed 0–1 times / 1+ times / effectively once. |
| Idempotent | Doing it twice has the same effect as doing it once. |
| Dead-letter queue (DLQ) | Where messages go after too many failed attempts. |
| Consumer lag | How far behind the newest message a consumer is. |

## 3. Why queues: absorbing a spike
> **In one line:** when requests arrive faster than a service can handle them, a direct call fails or times out, while a queue stores the excess and serves it slightly later.
>
> **Picture:** a lunch rush: a shop with no queue turns customers away; a shop with a queue serves everyone, some after a wait.

The program sends 1,000 requests per second, with a 10-second burst at 5,000 per second, to a service that handles 2,000 per second. Without a queue, anything above capacity is rejected; with a queue, it waits.

```java
public class BurstBuffer {                                                      // direct calls vs a queue during a spike
    public static void main(String[] args) {                                    // one-second steps
        int capacity = 2_000;                                                   // the service handles 2,000 per second
        long queue = 0, rejected = 0, maxQueue = 0; double maxWait = 0;         // queue depth, direct-call failures, worst case
        for (int t = 0; t < 50; t++) {                                          // 50 seconds
            int arrive = (t >= 5 && t < 15) ? 5_000 : 1_000;                    // a 10-second burst
            rejected += Math.max(0, arrive - capacity);                         // direct calls: the excess fails
            queue += arrive;                                                    // queue: everything is accepted
            queue -= Math.min(queue, capacity);                                 // the service drains up to its capacity
            maxQueue = Math.max(maxQueue, queue);                               // deepest backlog
            maxWait = Math.max(maxWait, queue / (double) capacity);             // a new message waits behind the backlog
            if (t % 5 == 4) System.out.printf("t=%2ds arriving %,5d/s  queue depth %,6d  wait for a new message %4.1f s%n", t + 1, arrive, queue, queue / (double) capacity); // a sample every 5 s
        }                                                                       // end time
        System.out.printf("direct calls: %,d requests rejected; queue: 0 rejected, deepest %,d, worst wait %.1f s%n", rejected, maxQueue, maxWait); // summary
    }                                                                           // end main
}                                                                               // end class
```

```text
t= 5s arriving 1,000/s  queue depth      0  wait for a new message  0.0 s
t=10s arriving 5,000/s  queue depth 15,000  wait for a new message  7.5 s
t=15s arriving 5,000/s  queue depth 30,000  wait for a new message 15.0 s
t=20s arriving 1,000/s  queue depth 25,000  wait for a new message 12.5 s
t=25s arriving 1,000/s  queue depth 20,000  wait for a new message 10.0 s
t=30s arriving 1,000/s  queue depth 15,000  wait for a new message  7.5 s
t=35s arriving 1,000/s  queue depth 10,000  wait for a new message  5.0 s
t=40s arriving 1,000/s  queue depth  5,000  wait for a new message  2.5 s
t=45s arriving 1,000/s  queue depth      0  wait for a new message  0.0 s
t=50s arriving 1,000/s  queue depth      0  wait for a new message  0.0 s
direct calls: 30,000 requests rejected; queue: 0 rejected, deepest 30,000, worst wait 15.0 s
```

The queue turns 30,000 failures into a backlog that peaks at 30,000 messages (a 15-second wait) and drains at 1,000 per second once the burst ends (capacity 2,000 minus arrivals 1,000), so it's empty 30 seconds after the burst, at t = 45 s. That's the deal: **no lost work, but delay**. This is only right for work that can wait (emails, thumbnails, analytics, order fulfilment), not for a user waiting on a page. And a queue only buys time: if arrivals stay above capacity, the backlog grows forever, so you still need to scale consumers (Day 2's autoscaling on queue depth).

## 4. Queue vs log
> **In one line:** a queue hands each message to one worker and forgets it once done; a log keeps every message in order for days so many independent readers can each read at their own pace, and re-read.
>
> **Picture:** a ticket rail where each ticket is taken and thrown away, versus a ledger where every entry stays and each reader keeps their own bookmark.

| | Queue (SQS, RabbitMQ) | Log (Kafka, Kinesis, Pulsar) |
|---|---|---|
| After processing | Message deleted | Message kept until retention ends (Kafka default 7 days) |
| Multiple consumers | Compete for messages (each goes to one) | Each **group** reads everything independently |
| Ordering | Best effort (standard SQS); strict per group in FIFO queues | Strict **within a partition** |
| Replay | No | Yes: move the offset back |
| Scaling consumers | Add workers freely | Up to one consumer per partition per group |
| Per-message retry / delay | Built in (visibility timeout, delay queues, DLQ) | You build it (retry topics, DLQ topics) |
| Typical use | Background jobs, task distribution | Event streams, many subscribers, analytics, change data capture |

Rule of thumb: **jobs → queue; events many teams react to → log.**

## 5. Kafka's model, built in Java
> **In one line:** a topic is split into partitions; a producer picks the partition by hashing the key; each partition is an ordered log with offsets; in a consumer group, each partition is read by exactly one member, so ordering per key is kept and parallelism equals the number of partitions.
>
> **Picture:** a post office with several sorting lanes: letters for the same street always go down the same lane in order; each worker takes whole lanes, and a fifth worker for four lanes has nothing to do.

Key facts:
- **Ordering is per partition**, so per key. There's no order across partitions.
- **Parallelism = partitions.** A group with more consumers than partitions leaves some idle.
- **Rebalancing:** when a consumer joins or leaves, partitions are reassigned; the new owner resumes from the last **committed** offset.
- **Durability:** each partition has replicas; with `acks=all` the leader waits for the in-sync replicas; with `min.insync.replicas=2` and replication factor 3, a write survives one broker failure (the Kafka docs' recommended setup).
- Adding partitions later changes `hash(key) mod partitions`, so a key's new messages may go to a different partition than its old ones: choose the partition count up front with room to grow.

The program sends 9 messages for 3 users (keys) to a topic with 3 partitions, then assigns partitions to a group of 2 consumers, then 3, then 4.

```java
import java.util.*;                                                             // lists and maps

public class KafkaModel {                                                       // partitions, keys, offsets and consumer groups
    public static void main(String[] args) {                                    // a tiny topic
        int partitions = 3;                                                     // topic "orders" with 3 partitions
        List<List<String>> log = new ArrayList<>();                             // each partition is an append-only list
        for (int p = 0; p < partitions; p++) log.add(new ArrayList<>());        // empty partitions
        String[][] sends = {{"asha", "cart"}, {"ben", "cart"}, {"asha", "pay"}, {"chen", "cart"}, {"ben", "pay"}, {"asha", "ship"}, {"chen", "pay"}, {"ben", "ship"}, {"chen", "ship"}}; // key, event
        for (String[] s : sends) {                                              // the producer
            int p = Math.floorMod(s[0].hashCode(), partitions);                 // same key -> same partition
            log.get(p).add(s[0] + ":" + s[1]);                                  // append; its index is the offset
        }                                                                       // end sends
        for (int p = 0; p < partitions; p++) {                                  // show each partition
            StringBuilder sb = new StringBuilder("partition " + p + ":");       // one line
            for (int o = 0; o < log.get(p).size(); o++) sb.append("  [").append(o).append("] ").append(log.get(p).get(o)); // offset and message
            System.out.println(sb);                                             // print
        }                                                                       // end partitions
        for (int consumers : new int[]{2, 3, 4}) {                              // group sizes
            StringBuilder sb = new StringBuilder(consumers + " consumers:");    // assignment line
            for (int c = 0; c < consumers; c++) {                               // round-robin assignment of partitions
                List<Integer> mine = new ArrayList<>();                         // this consumer's partitions
                for (int p = c; p < partitions; p += consumers) mine.add(p);    // every consumers-th partition
                sb.append("  c").append(c).append("=").append(mine.isEmpty() ? "idle" : mine.toString()); // show it
            }                                                                   // end consumers
            System.out.println(sb);                                             // print
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
partition 0:  [0] ben:cart  [1] chen:cart  [2] ben:pay  [3] chen:pay  [4] ben:ship  [5] chen:ship
partition 1:
partition 2:  [0] asha:cart  [1] asha:pay  [2] asha:ship
2 consumers:  c0=[0, 2]  c1=[1]
3 consumers:  c0=[0]  c1=[1]  c2=[2]
4 consumers:  c0=[0]  c1=[1]  c2=[2]  c3=idle
```

Each user's events (cart → pay → ship) sit in one partition in the order they were sent, so whichever consumer owns that partition processes them in order. Two users can share a partition (that's fine: order is kept for each). Notice partition 1 is **empty**: with only 3 keys, hashing put ben and chen together, so in the 3-consumer group c1 has nothing to do. With millions of keys the spread evens out, but a few very busy keys can still make one partition hot (Day 4's hot-shard problem). With 4 consumers and 3 partitions, one consumer is idle: to process faster you need **more partitions**, not just more consumers. (Real Kafka uses its own murmur2 hash and assignment strategies such as range, round-robin, sticky and cooperative-sticky; the principle is the same.)

## 6. Delivery guarantees: at-most-once, at-least-once, exactly-once
> **In one line:** a consumer that crashes between "process" and "record progress" either skips a message (if it recorded progress first: at-most-once) or repeats it (if it processed first: at-least-once); almost every real system chooses at-least-once and makes processing idempotent.
>
> **Picture:** ticking a to-do item before doing it (a crash means it never gets done) versus doing it and then ticking it (a crash means you might do it again).

The program runs a consumer over offsets 0–9 three ways and crashes it in the middle of handling message 7, then restarts it from the last committed offset:
- **commit before processing** (at-most-once),
- **commit after each message** (at-least-once),
- **commit after every 3 messages** (like Kafka's auto-commit, which commits every 5 seconds by default).

```java
import java.util.*;                                                             // arrays

public class DeliverySemantics {                                                // what a crash does under each commit strategy
    static String run(String strategy) {                                        // one strategy
        int[] times = new int[10];                                              // how many times each message was processed
        int committed = 0; boolean crashed = false;                             // next offset to read after a restart; crash happened?
        int pos = 0;                                                            // where the consumer is reading
        while (pos < 10) {                                                      // read messages in order
            int m = pos;                                                        // this message
            if (strategy.equals("before")) {                                    // at-most-once
                committed = m + 1;                                              // record progress first
                if (m == 7 && !crashed) { crashed = true; pos = committed; continue; } // crash before processing: restart after it
                times[m]++;                                                     // process
            } else {                                                            // at-least-once variants
                times[m]++;                                                     // process first
                if (m == 7 && !crashed) { crashed = true; pos = committed; continue; } // crash before committing: restart from the last commit
                boolean commitNow = strategy.equals("each") || (m + 1) % 3 == 0;  // when this strategy commits
                if (commitNow) committed = m + 1;                               // record progress
            }                                                                   // end strategy
            pos++;                                                              // next message
        }                                                                       // end reading
        int lost = 0, dup = 0;                                                  // outcome counts
        for (int t : times) { if (t == 0) lost++; if (t > 1) dup += t - 1; }    // missing and extra processing
        return String.format("%-28s processed %s  lost %d, duplicates %d", strategy.equals("before") ? "commit before (at-most-once)" : strategy.equals("each") ? "commit after each" : "commit after every 3", Arrays.toString(times), lost, dup); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        for (String s : new String[]{"before", "each", "every3"}) System.out.println(run(s)); // three strategies
    }                                                                           // end main
}                                                                               // end class
```

```text
commit before (at-most-once) processed [1, 1, 1, 1, 1, 1, 1, 0, 1, 1]  lost 1, duplicates 0
commit after each            processed [1, 1, 1, 1, 1, 1, 1, 2, 1, 1]  lost 0, duplicates 1
commit after every 3         processed [1, 1, 1, 1, 1, 1, 2, 2, 1, 1]  lost 0, duplicates 2
```

**Dry run of "commit after every 3"** (the crash is right after processing message 7):

| Message | Processed (count) | Commit after it? | Committed offset |
|---|---|---|---|
| 0, 1 | 1 each | no | 0 |
| 2 | 1 | yes (3 done) | 3 |
| 3, 4 | 1 each | no | 3 |
| 5 | 1 | yes | 6 |
| 6 | 1 | no | 6 |
| 7 | 1, then **crash** | — | 6 |
| restart at 6: 6 | **2** (second time) | no (7 done) | 6 |
| 7 | **2** (second time) | no (8 done) | 6 |
| 8 | 1 | yes (9 done) | 9 |
| 9 | 1 | no (10 isn't a multiple of 3) | 9 |

Two duplicates (messages 6 and 7): everything processed since the last commit runs again. Committing less often means more duplicates after a crash, but fewer commit calls. "Exactly-once" across a crash isn't something the broker can give you by itself; you get **effectively-once** by combining at-least-once delivery with idempotent processing (next section), or by committing the offset in the same transaction as the result.

## 7. Idempotent consumers
> **In one line:** give every message a unique id, record processed ids in the same transaction as the effect, and skip any id you've already seen; then duplicates cost nothing.
>
> **Picture:** a cashier who stamps each receipt "PAID", so the same receipt presented twice is refused.

Ways to make processing idempotent:
1. **Naturally idempotent operations:** "set status = shipped", "upsert row by key". Doing them twice is harmless. "Add 10 to the balance" is not.
2. **Dedup table:** `processed(message_id PRIMARY KEY)`. In one database transaction: insert the id (fails if already there) and apply the effect. The primary key makes the check-and-insert atomic, so two concurrent deliveries can't both pass.
3. **Idempotency keys on external calls:** pass the message id to the payment provider (Stripe and others accept an `Idempotency-Key` header), so a retried charge isn't charged twice.
4. **Versions / conditional writes:** apply an update only if `version = expected`.

```java
import java.util.*;                                                             // sets and lists

public class IdempotentConsumer {                                               // duplicates with and without a dedup table
    record Msg(String id, String account, int amount) {}                        // a payment message

    public static void main(String[] args) {                                    // the broker redelivers some messages
        List<Msg> delivered = List.of(new Msg("m1", "asha", 100), new Msg("m2", "ben", 50), new Msg("m2", "ben", 50), // m2 redelivered after a timeout
                                      new Msg("m3", "asha", 30), new Msg("m1", "asha", 100));                       // m1 redelivered after a rebalance
        Map<String, Integer> naive = new TreeMap<>(), safe = new TreeMap<>();   // balances charged
        Set<String> processed = new HashSet<>();                                // the dedup table (a primary key in real life)
        int skipped = 0;                                                        // duplicates ignored
        for (Msg m : delivered) {                                               // each delivery
            naive.merge(m.account(), m.amount(), Integer::sum);                 // naive: charge every time
            if (!processed.add(m.id())) { skipped++; continue; }                // already seen: skip (insert failed)
            safe.merge(m.account(), m.amount(), Integer::sum);                  // first time: charge, in the same transaction as the insert
        }                                                                       // end deliveries
        System.out.println("deliveries " + delivered.size() + ", unique messages " + processed.size()); // what arrived
        System.out.println("naive charges:      " + naive);                     // double charges
        System.out.println("idempotent charges: " + safe + " (" + skipped + " duplicates skipped)"); // correct
    }                                                                           // end main
}                                                                               // end class
```

```text
deliveries 5, unique messages 3
naive charges:      {asha=230, ben=100}
idempotent charges: {asha=130, ben=50} (2 duplicates skipped)
```

The naive consumer charged Asha 230 instead of 130 and Ben 100 instead of 50. How long to keep processed ids: at least as long as a duplicate can arrive (the broker's retention or the producer's retry window), then expire them.

## 8. Exactly-once in Kafka, precisely
> **In one line:** Kafka's idempotent producer removes duplicates caused by producer retries, and Kafka transactions make "read, process, write to Kafka and commit the offset" atomic; neither covers side effects outside Kafka.
>
> **Picture:** a post office that numbers every letter from each sender and throws away a repeated number, and can deliver a bundle of letters all-or-nothing.

- **Idempotent producer** (on by default since it requires `acks=all`, also the default): the producer has an id and numbers its messages per partition; if a send's acknowledgement is lost and it retries, the broker sees the repeated sequence number and doesn't append it again.
- **Transactions:** a producer can write to several partitions and commit consumer offsets in one atomic transaction; consumers with `isolation.level=read_committed` see only committed transactions (the default is `read_uncommitted`).
- **Kafka Streams** uses these for exactly-once stream processing (`processing.guarantee=exactly_once_v2`).
- **Not covered:** sending an email, calling a payment API, writing to another database. Those still need idempotency keys or a dedup table.

The program shows the producer side: a send whose acknowledgement is lost, then retried.

```java
import java.util.*;                                                             // lists and maps

public class IdempotentProducer {                                               // broker-side dedup of producer retries
    static List<String> log = new ArrayList<>();                                // the partition
    static Map<String, Integer> lastSeq = new HashMap<>();                      // producer id -> last sequence number appended

    static void append(String producer, int seq, String value, boolean idempotence) { // the broker receives a send
        if (idempotence && lastSeq.getOrDefault(producer, -1) >= seq) return;   // already have it: acknowledge without appending
        log.add(value); lastSeq.put(producer, seq);                             // append
    }                                                                           // end append

    static String run(boolean idempotence) {                                    // one scenario
        log.clear(); lastSeq.clear();                                           // fresh partition
        append("p1", 0, "order-41", idempotence);                               // sent and acknowledged
        append("p1", 1, "order-42", idempotence);                               // appended, but the ack is lost on the network
        append("p1", 1, "order-42", idempotence);                               // the producer retries the same send
        append("p1", 2, "order-43", idempotence);                               // the next message
        return (idempotence ? "idempotence on:  " : "idempotence off: ") + log; // the resulting log
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        System.out.println(run(false));                                         // duplicate in the log
        System.out.println(run(true));                                          // no duplicate
    }                                                                           // end main
}                                                                               // end class
```

```text
idempotence off: [order-41, order-42, order-42, order-43]
idempotence on:  [order-41, order-42, order-43]
```

## 9. The outbox pattern: publishing events reliably
> **In one line:** don't write to the database and the broker separately (one can succeed while the other fails); write the business row and an "outbox" event row in **one** database transaction, and let a relay publish outbox rows to the broker afterwards.
>
> **Picture:** instead of posting a letter and updating your ledger separately, you write the letter into the ledger itself; a clerk later posts every letter in the ledger that isn't marked "sent".

The **dual-write problem:** an order service must save the order and publish `OrderPlaced`.
- **DB, then publish:** if the process crashes (or the broker is down) after the commit, the order exists but no event is ever sent: the warehouse never ships.
- **Publish, then DB:** if the commit then fails, consumers act on an order that doesn't exist (a "phantom").
- No ordering of two separate writes is safe.

**The outbox:** in one transaction, `INSERT INTO orders ...` and `INSERT INTO outbox (event_id, type, payload, published=false)`. A **relay** (a poller, or change data capture reading the database log, such as Debezium) publishes unpublished rows, then marks them published. If it crashes after publishing but before marking, it publishes again: a **duplicate**, never a loss, and consumers dedup by `event_id`.

**Dry run of the relay** (outbox has e1, e2, e3; the relay crashes after publishing e2):

| Step | Outbox (published?) | Broker receives | Note |
|---|---|---|---|
| Read unpublished | e1 no, e2 no, e3 no | | |
| Publish e1, mark | e1 **yes** | e1 | |
| Publish e2 | e2 no | e1, e2 | crash before marking |
| Restart, read unpublished | e2 no, e3 no | | |
| Publish e2, mark | e2 yes | e1, e2, **e2** | duplicate; the consumer skips it by id |
| Publish e3, mark | e3 yes | e1, e2, e2, e3 | nothing lost |

The program places 10,000 orders with a 1% chance of a crash at each risky point and counts the damage for each approach.

```java
import java.util.*;                                                             // Random

public class Outbox {                                                           // dual writes vs the outbox pattern under crashes
    public static void main(String[] args) {                                    // 10,000 orders per approach
        int orders = 10_000; double crash = 0.01;                               // crash chance at each risky point
        String[] approaches = {"DB then publish", "publish then DB", "outbox + relay"}; // the three designs
        for (String a : approaches) {                                           // each design
            Random rnd = new Random(6);                                         // same randomness for each
            int lost = 0, phantom = 0, duplicate = 0;                           // bad outcomes
            for (int i = 0; i < orders; i++) {                                  // each order
                boolean crashA = rnd.nextDouble() < crash, crashB = rnd.nextDouble() < crash; // two independent risky moments
                switch (a) {                                                    // the design's behaviour
                    case "DB then publish" -> { if (crashA) lost++; }           // committed, crashed before publishing: event lost
                    case "publish then DB" -> { if (crashA) phantom++; }        // published, crashed before committing: phantom event
                    default -> { if (crashB) duplicate++; }                     // relay crashed between publish and mark: re-published
                }                                                               // end switch
            }                                                                   // end orders
            System.out.printf("%-16s: lost events %3d, phantom events %3d, duplicates %3d%n", a, lost, phantom, duplicate); // results
        }                                                                       // end approaches
    }                                                                           // end main
}                                                                               // end class
```

```text
DB then publish : lost events  94, phantom events   0, duplicates   0
publish then DB : lost events   0, phantom events  94, duplicates   0
outbox + relay  : lost events   0, phantom events   0, duplicates 115
```

Dual writes lose or invent about 1 in 100 events at this crash rate; real crash rates are lower, but at millions of orders a day even 0.01% means hundreds of orders that never ship or charges for orders that don't exist. The outbox turns every failure into a duplicate, which an idempotent consumer absorbs. Costs: a relay to run, the outbox table to clean up, and a small publishing delay (milliseconds with change data capture, up to the polling interval with a poller).

## 10. Ordering and partition keys
> **In one line:** you get order only within a partition, so choose the key so that everything that must stay in order shares it (an order id, an account id), and accept no order between different keys.
>
> **Picture:** each street's letters travel in one lane in order; there's no promise about which street's letters arrive first.

- **Pick the key from the ordering need:** all events of one order → key `order_id`; all changes to one account → `account_id`. Events about the same entity then stay in sequence.
- **Hot keys:** one huge key (a celebrity's account) makes one partition hot; split it only if its events don't need strict order, or process that key with extra care.
- **Retries can reorder:** if a consumer moves a failed message to a retry topic and continues, later messages for the same key are processed first. If order matters, either retry in place (blocking the partition) or park all later messages for that key too.
- **Consumers in parallel inside a partition** break order unless work is grouped by key inside the consumer.
- **SQS FIFO:** order is strict per message group ID, with the throughput limits listed at the top; standard SQS queues give no ordering promise.

## 11. Retries, backoff, poison messages and dead-letter queues
> **In one line:** retry transient failures a few times with growing, randomised delays; send messages that keep failing to a dead-letter queue so one bad message can't block or burn the system.
>
> **Picture:** if the shop door is stuck, try again in a minute, then five; if the parcel itself is addressed to nowhere, put it in the "undeliverable" bin instead of trying forever.

- **Transient failures** (timeouts, a briefly unavailable service): retry with **exponential backoff and jitter** (100 ms, 200 ms, 400 ms ... each randomised) so thousands of consumers don't retry in lockstep.
- **Poison messages** (bad data, a bug for this input): every attempt fails. Retrying forever wastes capacity, and on an ordered partition **blocks every message behind it**.
- **Dead-letter queue (DLQ):** after N attempts, move the message aside, alert, fix, and replay it later. SQS supports this with a redrive policy (`maxReceiveCount`); in Kafka you write to a DLQ topic yourself (Kafka Connect and frameworks like Spring Kafka have built-in support).

The program processes one ordered partition of 1,000 messages, where 3 messages are poison (always fail) and others fail transiently 20% of the time per attempt, with at most 5 attempts and full-jitter backoff (base 100 ms, cap 5 s). It compares that with "retry forever in place".

```java
import java.util.*;                                                             // Random, sets

public class RetryDlq {                                                         // bounded retries with a DLQ vs retrying forever
    public static void main(String[] args) {                                    // one ordered partition
        int n = 1_000, maxAttempts = 5; Set<Integer> poison = Set.of(120, 480, 777); // poison messages never succeed
        Random rnd = new Random(11);                                            // fixed seed
        int ok = 0, dlq = 0, retries = 0; long delayMs = 0;                     // outcomes and time spent backing off
        List<Integer> dead = new ArrayList<>();                                 // what went to the DLQ
        for (int m = 0; m < n; m++) {                                           // in order
            boolean done = false;                                               // succeeded?
            for (int attempt = 1; attempt <= maxAttempts && !done; attempt++) { // bounded attempts
                done = !poison.contains(m) && rnd.nextDouble() >= 0.20;         // 20% transient failure
                if (!done && attempt < maxAttempts) {                           // back off before the next try
                    retries++;                                                  // count it
                    long cap = Math.min(5_000, 100L << (attempt - 1));          // 100, 200, 400, 800 ms ... up to 5 s
                    delayMs += (long) (rnd.nextDouble() * cap);                 // full jitter: random between 0 and the cap
                }                                                               // end backoff
            }                                                                   // end attempts
            if (done) ok++; else { dlq++; dead.add(m); }                        // success, or park it
        }                                                                       // end messages
        Collections.sort(dead);                                                 // stable output
        System.out.printf("bounded retries + DLQ: %d processed, %d to the DLQ %s, %d retries, %.1f s spent in backoff%n", ok, dlq, dead, retries, delayMs / 1000.0); // results
        System.out.printf("retry forever in place: stuck at message 120 for good; %d messages behind it never processed%n", n - 121); // the head-of-line block
    }                                                                           // end main
}                                                                               // end class
```

```text
bounded retries + DLQ: 997 processed, 3 to the DLQ [120, 480, 777], 244 retries, 18.1 s spent in backoff
retry forever in place: stuck at message 120 for good; 879 messages behind it never processed
```

With bounded retries everything except the 3 poison messages gets through (a transient failure 5 times in a row has probability 0.2⁵ = 0.03%, so about 1 in 3,000 good messages would also land in the DLQ). Retrying forever in place stops the whole partition at the first poison message: every later message, for every key in that partition, waits until a human intervenes. Always alert on DLQ size, and keep a tool to replay DLQ messages after a fix.

## 12. Consumer lag, backpressure and catching up
> **In one line:** lag is how far behind the consumers are; after an outage the backlog drains only at (consume rate − produce rate), so a small spare capacity means a very long catch-up.
>
> **Picture:** a sink filling from a tap while it drains: a slightly bigger drain empties a full sink very slowly.

- **Lag in time** = backlog ÷ consume rate (Little's law from Day 1 in another form): it's what users feel ("emails arrive 20 minutes late").
- **Catch-up time** = backlog ÷ (consume − produce). Spare capacity, not total capacity, decides recovery.
- **Retention must exceed the worst lag**, or the oldest unread messages are deleted before anyone reads them (Kafka's default retention is 7 days).
- **Backpressure:** if producers can outrun consumers for long, slow the producers (rate limits, Day 7), shed low-priority work, or scale consumers (up to the partition count).

```java
public class ConsumerLag {                                                      // how long a backlog takes to clear
    public static void main(String[] args) {                                    // a 10-minute consumer outage
        double produce = 50_000, outageS = 600;                                 // messages per second, outage length
        double backlog = produce * outageS;                                     // messages piled up
        System.out.printf("backlog after a %.0f-minute outage: %,.0f messages%n", outageS / 60, backlog); // size
        for (int consumers : new int[]{6, 7, 12}) {                             // group sizes (needs at least that many partitions)
            double consume = consumers * 10_000.0;                              // 10,000 per consumer per second
            double catchUp = backlog / (consume - produce);                     // drains at the spare rate
            System.out.printf("%2d consumers (%,.0f/s, spare %,.0f/s): a message arriving at the restart waits %4.1f min; caught up after %5.1f min%n", consumers, consume, consume - produce, backlog / consume / 60, catchUp / 60); // results
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
backlog after a 10-minute outage: 30,000,000 messages
 6 consumers (60,000/s, spare 10,000/s): a message arriving at the restart waits  8.3 min; caught up after  50.0 min
 7 consumers (70,000/s, spare 20,000/s): a message arriving at the restart waits  7.1 min; caught up after  25.0 min
12 consumers (120,000/s, spare 70,000/s): a message arriving at the restart waits  4.2 min; caught up after   7.1 min
```

Six consumers have only 10,000 messages per second to spare, so a 10-minute outage takes 50 minutes to recover from. One more consumer doubles the spare capacity and halves recovery to 25 minutes; twelve bring it to about 7. That's why you size consumer groups with headroom, provision **more partitions than consumers** (so you can add consumers during recovery), and autoscale on lag.

## 13. Event-driven patterns
> **In one line:** events can merely announce a change (notification), carry the new data (state transfer), be the source of truth itself (event sourcing), or feed separate read models (CQRS).
>
> **Picture:** a doorbell (something happened), a parcel left at the door (here's the data), a diary that is the only record (everything is in the entries), and a noticeboard rebuilt from the diary for quick reading.

| Pattern | The event contains | Gains | Costs |
|---|---|---|---|
| Event notification | "Order 42 changed" | Loose coupling, small messages | Consumers call back for details (load on the source) |
| Event-carried state transfer | The full new state of the order | Consumers keep their own copy, no callbacks | Bigger messages; copies are eventually consistent |
| Event sourcing | Every change is stored as an event; state = replay | Full history, audit, rebuild any past state | Harder queries; event schemas live forever |
| CQRS | Writes go to one model; events build read-optimised views | Each side scales and is shaped for its job | Read views lag; more moving parts |

The program stores a bank account as events, rebuilds the balance by replaying them, shows the balance at an earlier point in time, and uses a snapshot so a replay doesn't start from zero.

```java
import java.util.*;                                                             // lists

public class EventSourcing {                                                    // state = fold over events
    record Event(int seq, String type, int amount) {}                           // one fact that happened

    static int replay(List<Event> events, int fromBalance, int fromSeq, int toSeq) { // apply events in (fromSeq, toSeq]
        int balance = fromBalance;                                              // starting state
        for (Event e : events) {                                                // in order
            if (e.seq() <= fromSeq || e.seq() > toSeq) continue;                // outside the window
            balance += e.type().equals("Deposited") ? e.amount() : -e.amount(); // apply the fact
        }                                                                       // end events
        return balance;                                                         // resulting state
    }                                                                           // end replay

    public static void main(String[] args) {                                    // an account's history
        List<Event> log = List.of(new Event(1, "Deposited", 500), new Event(2, "Withdrew", 120), new Event(3, "Deposited", 300), // facts, never updated
                                  new Event(4, "Withdrew", 50), new Event(5, "Withdrew", 200), new Event(6, "Deposited", 75)); // more facts
        System.out.println("current balance (replay all 6): " + replay(log, 0, 0, 6));          // full replay
        System.out.println("balance after event 3 (time travel): " + replay(log, 0, 0, 3));     // any past state
        int snapshot = replay(log, 0, 0, 4);                                    // a snapshot saved at event 4
        System.out.println("snapshot at 4 = " + snapshot + "; current = snapshot + events 5..6 = " + replay(log, snapshot, 4, 6)); // fast replay
    }                                                                           // end main
}                                                                               // end class
```

```text
current balance (replay all 6): 505
balance after event 3 (time travel): 680
snapshot at 4 = 630; current = snapshot + events 5..6 = 505
```

The current state is always derivable, any past state can be rebuilt (auditors love this), and a snapshot avoids replaying millions of events. A mistake is corrected with a **new** compensating event, never by editing history. Event sourcing suits ledgers, orders and workflows; it's overkill for a simple CRUD screen.

## 14. Sagas: transactions across services
> **In one line:** a saga is a sequence of local transactions, one per service; if a step fails, earlier steps are undone by compensating actions, since there's no distributed rollback.
>
> **Picture:** booking a trip: flight, then hotel, then car; if the car can't be booked, you cancel the hotel and the flight.

- **Orchestration:** a central coordinator (an order service or a workflow engine such as Temporal or AWS Step Functions) tells each service what to do and runs compensations on failure. Easy to follow and monitor.
- **Choreography:** each service listens for events and emits its own (`StockReserved` → payment service charges → `PaymentFailed` → stock service releases). No central brain, but the flow is spread across services and harder to see.
- **Compensations aren't rollbacks:** a refund is not "the charge never happened" (the customer may see both). Design for visible intermediate states (`PENDING`), make every step and compensation **idempotent** (they'll be retried), and order steps so the hardest to undo comes last.

```java
import java.util.*;                                                             // lists

public class Saga {                                                             // an orchestrated saga with compensation
    static List<String> run(boolean paymentFails) {                             // place one order
        List<String> log = new ArrayList<>();                                   // what happened
        Deque<String> undo = new ArrayDeque<>();                                // compensations, most recent first
        String[][] steps = {{"create order (PENDING)", "cancel order"}, {"reserve stock", "release stock"}, {"charge payment", "refund payment"}, {"schedule shipping", "cancel shipment"}}; // step, its compensation
        for (String[] s : steps) {                                              // run the steps in order
            boolean fails = paymentFails && s[0].equals("charge payment");      // the injected failure
            if (fails) {                                                        // a step failed
                log.add("FAILED: " + s[0]);                                     // record it
                while (!undo.isEmpty()) log.add("compensate: " + undo.pop());   // undo completed steps in reverse
                log.add("order marked FAILED");                                 // final state
                return log;                                                     // stop
            }                                                                   // end failure
            log.add("ok: " + s[0]); undo.push(s[1]);                            // done; remember how to undo it
        }                                                                       // end steps
        log.add("order marked CONFIRMED");                                      // all steps succeeded
        return log;                                                             // done
    }                                                                           // end run

    public static void main(String[] args) {                                    // both paths
        System.out.println("happy path:   " + String.join(" -> ", run(false))); // success
        System.out.println("card declined: " + String.join(" -> ", run(true))); // compensation
    }                                                                           // end main
}                                                                               // end class
```

```text
happy path:   ok: create order (PENDING) -> ok: reserve stock -> ok: charge payment -> ok: schedule shipping -> order marked CONFIRMED
card declined: ok: create order (PENDING) -> ok: reserve stock -> FAILED: charge payment -> compensate: release stock -> compensate: cancel order -> order marked FAILED
```

The failed payment triggers compensations in **reverse** order: release the stock, then cancel the order. Shipping was never scheduled, so it needs no undo. In a real system, each step is a message to a service, the orchestrator's progress is stored durably (so it resumes after a crash), and each step uses the saga id as an idempotency key.

## 15. Choosing a messaging tool
> **In one line:** use a managed queue for background jobs, a log for event streams with many consumers and replay, and a workflow engine for long multi-step processes.
>
> **Picture:** a ticket rail, a ledger and a project manager: different tools for different jobs.

| Need | Good fit | Why |
|---|---|---|
| Background jobs (emails, image resizing) | SQS, RabbitMQ, or a Redis-based job queue | Per-message ack, retries, DLQ, delays built in |
| Event stream many teams consume, replay, high throughput | Kafka (or Kinesis, Pulsar, Redpanda) | Durable ordered log, consumer groups, retention |
| Strict order per entity with a managed queue | SQS FIFO with message group IDs | Ordered per group, deduplication window |
| Fan-out of one event to many queues | SNS → SQS, or Kafka topics | Pub/sub |
| Long workflows with steps, timers and compensation | Temporal, Step Functions | Durable state, retries, visibility |
| Real-time push to browsers | WebSockets with a pub/sub backbone (Day 12) | Different problem: delivery to clients |

## 16. Common mistakes
> **In one line:** most messaging bugs come from assuming exactly-once delivery, writing to two systems separately, and forgetting that order exists only per partition.
>
> **Picture:** trusting that every letter arrives exactly once, in order, and that posting it and filing a copy can't get out of step.

1. **Assuming exactly-once delivery** and writing non-idempotent consumers ("add 10 to the balance").
2. **Dual writes** (save to the DB, then publish) instead of an outbox.
3. **Expecting global order** across partitions or keys.
4. **Choosing a key that doesn't match the ordering need** (random keys for events of one order).
5. **Retrying forever** on poison messages, blocking a partition.
6. **Retrying without backoff and jitter**, creating retry storms.
7. **More consumers than partitions**, expecting more speed.
8. **Too few partitions** to scale consumers later (and adding partitions changes key placement).
9. **Retention shorter than the worst-case lag**, so unread messages are deleted.
10. **Auto-commit with slow processing**, causing lost messages (committed before processed, if the commit runs on poll) or many duplicates after a crash.
11. **Using a queue where the user needs an immediate answer.**
12. **Events with no schema or versioning**, breaking consumers on change.

## 17. Every-corner checklist
> **In one line:** questions to answer before a messaging design is done.
>
> **Picture:** a pilot's walk-around before take-off.

- [ ] Queue or log? Who are the consumers, and do they need replay?
- [ ] What delivery guarantee, and are consumers idempotent (dedup table, idempotency keys, upserts)?
- [ ] How are events published reliably (outbox / change data capture)?
- [ ] What's the partition key, and does it give the ordering needed? Hot keys?
- [ ] How many partitions, with room for more consumers later?
- [ ] Replication factor 3, `min.insync.replicas=2`, `acks=all` for important topics?
- [ ] Retries: how many, what backoff with jitter, where do failures go (DLQ), who's alerted, how are DLQ messages replayed?
- [ ] Lag monitoring, autoscaling, and retention longer than the worst lag?
- [ ] Message size limits (SQS 1 MiB; store big payloads in object storage and send a reference)?
- [ ] Event schema and versioning (a schema registry; add fields, never repurpose them)?
- [ ] For multi-step business processes: saga with compensations, orchestration or choreography?
- [ ] What happens to users while work is pending (status pages, notifications)?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Why put a queue between two services?**
Decoupling (neither needs the other up or fast), buffering spikes into a backlog instead of errors, retries on failure, and fan-out to many consumers. The cost is delay and duplicates.

**Q2. Kafka vs RabbitMQ/SQS?**
Kafka is a replicated log: messages are kept for a retention period, ordered per partition, and each consumer group reads independently and can replay. SQS/RabbitMQ are queues: each message goes to one consumer and is deleted when acknowledged, with per-message retries and DLQs built in.

**Q3. How does Kafka keep order?**
Only within a partition. Messages with the same key go to the same partition, so events for one entity stay in order; there's no order across partitions.

**Q4. At-least-once vs at-most-once vs exactly-once?**
Commit progress after processing: a crash repeats work (at-least-once). Commit before: a crash skips work (at-most-once). Exactly-once means effectively once: at-least-once plus idempotent processing, or Kafka transactions for read-process-write inside Kafka.

**Q5. How do you make a consumer idempotent?**
A unique message id stored in a processed table in the same transaction as the effect (the primary key rejects repeats), naturally idempotent operations like upserts, or idempotency keys on external calls.

**Q6. What is the outbox pattern?**
Write the business change and an event row in one database transaction; a relay publishes unpublished events and marks them. Failures cause duplicates, never lost or phantom events.

**Q7. What do you do with a message that keeps failing?**
Bounded retries with exponential backoff and jitter, then a dead-letter queue with an alert and a replay tool, so it doesn't block the partition.

**Q8. How many partitions?**
Enough for the target consumer parallelism with headroom (throughput ÷ per-consumer rate, times 2 or so), because consumers in a group can't exceed partitions and adding partitions later moves keys.

**Q9. What is consumer lag and why does it matter?**
How far consumers are behind. Lag in time is what users feel; catch-up takes backlog ÷ (consume − produce), so keep spare capacity, and retention must exceed the worst lag.

**Q10. What's a saga?**
A sequence of local transactions across services with compensating actions on failure, coordinated by an orchestrator or by events (choreography). Steps and compensations must be idempotent.

**Q11. Event sourcing vs CQRS?**
Event sourcing stores every change as an event and derives state by replay. CQRS separates the write model from read models, often built from events. They're often used together but are independent ideas.

**Q12. How do you make Kafka durable?**
Replication factor 3, `min.insync.replicas=2`, producers with `acks=all` (the default) and idempotence (the default), so a write survives one broker failure.

## 19. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for messaging incidents.

1. **Customers are charged twice after a deploy restarted consumers.** Redelivery of uncommitted messages. Add a dedup table keyed by message id in the same transaction, and pass the id as the payment provider's idempotency key.
2. **Orders are saved but the warehouse sometimes never hears about them.** Dual write with lost publishes: switch to an outbox with a relay or change data capture.
3. **"Shipped" is processed before "paid" for some orders.** Different keys or partitions, or retries reordered them. Key every order event by `order_id`, and don't move one key's failed message aside while processing its later ones.
4. **One malformed message stopped all processing on a partition for hours.** Poison message retried in place. Bounded retries, DLQ, alert, and a replay tool.
5. **After a 10-minute consumer outage, notifications are an hour late.** Too little spare capacity. Add consumers (partitions permitting), autoscale on lag, and prioritise fresh messages if old ones lose value.
6. **The team added consumers but throughput didn't change.** More consumers than partitions; increase partitions (planning for key movement) or make each consumer faster (batching).
7. **A Black Friday flash sale sends 50× normal traffic to order processing.** Accept orders into a queue quickly (with a "pending" status), process at the safe rate, and show progress to users; protect downstream services with rate limits.
8. **A consumer takes 2 minutes per message on SQS and messages get processed twice.** The 30-second default visibility timeout expired mid-processing. Set it above the processing time, extend it with a heartbeat (`ChangeMessageVisibility`), and stay idempotent.
9. **A downstream team needs last month's events to backfill a new service.** With Kafka and enough retention, start a new consumer group from an old offset; otherwise rebuild from the database or an event archive in object storage.
10. **A booking needs a flight, a hotel and a car from three services.** A saga with compensations (cancel the hotel if the car fails), idempotent steps, and a durable orchestrator.
11. **Messages of up to 20 MB (video metadata with thumbnails) must go through SQS.** Over the 1 MiB limit: store the payload in object storage and send a reference (the claim-check pattern).
12. **A broker failure lost acknowledged messages.** `acks=1` or `min.insync.replicas=1`: move to replication factor 3, `min.insync.replicas=2`, `acks=all`.
13. **Changing an event's field broke three consumers.** Use a schema registry with compatibility rules; only add optional fields, never change meanings, and version topics for breaking changes.
14. **The product wants an audit trail of every change to account balances.** Event sourcing for the ledger (append-only events, snapshots), with read models for balances.

## 20. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `BurstBuffer`, raise capacity to 2,500 per second; when does the backlog clear?
2. In `KafkaModel`, use 6 partitions and 10 users; how even is the spread?
3. In `DeliverySemantics`, crash at message 2 instead of 7 for each strategy.
4. In `IdempotentConsumer`, expire processed ids after 3 deliveries and show a late duplicate slipping through.
5. In `Outbox`, add a consumer that dedups by event id and count the effects applied.
6. In `RetryDlq`, change transient failures to 50%; how many good messages land in the DLQ?
7. In `ConsumerLag`, find the consumer count that recovers a 30-minute outage within 30 minutes.
8. In `EventSourcing`, add a `Withdrew` that would overdraw the account and reject it with a `WithdrawalRejected` event.
9. In `Saga`, make shipping fail and check the compensation order.
10. Practice set: `day-06-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day in a few lines.
>
> **Picture:** the back of a postcard.

- Queues decouple, buffer spikes (30,000 rejections became a 15-second backlog), retry and fan out; the price is delay and duplicates.
- Queue = one consumer per message, deleted on ack; log = ordered, retained, replayable, one reader per partition per group.
- Kafka: order per partition; key → partition; parallelism = partitions; RF 3 + `min.insync.replicas=2` + `acks=all`.
- Commit after processing = at-least-once; before = at-most-once; exactly-once = at-least-once + idempotency (or Kafka transactions inside Kafka).
- Idempotent consumer: processed-id table in the same transaction; idempotency keys for external calls.
- Outbox: business row + event row in one transaction; relay publishes; duplicates, never losses.
- Bounded retries with backoff and jitter, then a DLQ; never retry poison forever on an ordered partition.
- Catch-up = backlog ÷ (consume − produce); keep spare capacity and retention > worst lag.
- Event notification vs state transfer vs event sourcing vs CQRS; sagas compensate in reverse order.
