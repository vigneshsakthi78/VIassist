# Backend Day 25: Kafka in depth with Spring (topics, partitions and keys, the murmur2 partitioner, ordering, consumer groups and assignors, eager vs cooperative rebalancing, offsets and commit timing, delivery guarantees, the idempotent producer, transactions and exactly-once, Spring Kafka listeners, error handlers with back-off and dead-letter topics, retry topics, sizing partitions, production corners)

**Goal:**
- Explain what really happens between `kafkaTemplate.send(...)` and your `@KafkaListener`: which partition a record lands in, which consumer reads it, and when its offset is committed.
- Predict, for any crash point, whether a message is **lost**, **processed twice**, or **processed once**, and know which settings change that.
- Configure retries and dead-letter topics so one bad record doesn't stall a partition for minutes, and answer the classic interview questions on ordering, rebalancing and exactly-once.

**How this was verified, honestly:**
- **Kafka and Spring Kafka are not installed on this machine, and nothing was downloaded.** Snippets importing `org.springframework` or `org.apache.kafka` start with `// not run`; they follow the Kafka and Spring for Apache Kafka documentation as I know it, not re-read online today. Facts used from memory are marked "as I know it" where they matter.
- What *was* run with JDK 21 on 5 Dec 2026: Kafka's murmur2 key hash written out in plain Java and checked against four expected values I remember from Kafka's own unit tests (all four matched, which is good evidence both the code and the values are right); what adding partitions does to key placement; the range, round-robin and a sticky assignor with a consumer joining; a crash at every commit timing; an idempotent vs non-idempotent broker under lost acks; and blocking retries with three back-off policies. Real outputs are pasted under each program.
- Builds on [Day 20](day-20-microservices-messaging.md) (why messaging, outbox, sagas) and [Day 19](day-19-caching-scheduling-async-events.md) (async events in one JVM).

---

## 1. Simple explanation
> **In one line:** Kafka is a set of append-only logs (partitions); producers append records, consumers read them in order and remember how far they got (offsets).
>
> **Picture:** a row of numbered notebooks. Writers always add a line at the end of one notebook; readers each keep a bookmark per notebook. Tearing out a page is not allowed; old pages are thrown away only by age or size.

- A **topic** is a name for a group of partitions (`orders` with 6 partitions = 6 notebooks).
- A record with a **key** always goes to the same partition, so records with the same key stay **in order**.
- A **consumer group** shares the partitions: each partition is read by exactly one consumer of the group at a time. Two groups read the same data independently.
- Reading does not delete anything. The **committed offset** is the group's bookmark: "next time, start here".

## 2. Key definitions
> **In one line:** the words used in every Kafka discussion.
>
> **Picture:** the labels on the notebook shelf.

| Term | Meaning |
|---|---|
| Broker | One Kafka server; a cluster has several. |
| Topic / partition | A named stream / one ordered, append-only log inside it. |
| Offset | A record's position in its partition (0, 1, 2, ...). |
| Key | Optional bytes that decide the partition (same key → same partition). |
| Leader / follower / ISR | Each partition has one leader replica that takes writes, followers that copy it; the in-sync replicas are the ones caught up. |
| `acks` | How many replicas must have the write before the producer gets success: `0`, `1`, `all`. |
| `min.insync.replicas` | With `acks=all`, the write fails if fewer replicas than this are in sync. |
| Consumer group | Consumers with the same `group.id` sharing partitions. |
| Assignor | The rule deciding which consumer gets which partition (range, round-robin, sticky, cooperative-sticky). |
| Rebalance | Re-dividing partitions when consumers join, leave or die. |
| Committed offset | The group's saved position per partition (stored in the `__consumer_offsets` topic). |
| Lag | Log-end offset − committed offset. |
| Idempotent producer | The broker drops duplicate retries using a producer id and per-partition sequence numbers. |
| Transaction | Atomic writes to several partitions plus consumer offsets; readers with `read_committed` see all or nothing. |
| DLT | Dead-letter topic: where records that keep failing are parked for later inspection. |
| Retention / compaction | Delete old segments by time/size, or keep only the latest record per key. |

## 3. A producer and a listener in Spring Boot (not run)
> **In one line:** Spring Boot auto-configures a `KafkaTemplate` and a listener container factory from `spring.kafka.*` properties.
>
> **Picture:** a post box (template) and a mail sorter who calls your method for each letter (listener container).

```properties
# not run: application.properties
spring.kafka.bootstrap-servers=localhost:9092
spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer
spring.kafka.producer.value-serializer=org.springframework.kafka.support.serializer.JsonSerializer
spring.kafka.producer.acks=all
spring.kafka.producer.properties.enable.idempotence=true
spring.kafka.consumer.group-id=billing
spring.kafka.consumer.auto-offset-reset=earliest
spring.kafka.consumer.enable-auto-commit=false
spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer
spring.kafka.consumer.value-deserializer=org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
spring.kafka.consumer.properties.spring.deserializer.value.delegate.class=org.springframework.kafka.support.serializer.JsonDeserializer
spring.kafka.consumer.properties.spring.json.trusted.packages=com.shop.events
spring.kafka.listener.ack-mode=record
```

```java
// not run: producer and consumer
@Service
class OrderEvents {
    private final KafkaTemplate<String, OrderPlaced> kafka;
    OrderEvents(KafkaTemplate<String, OrderPlaced> kafka) { this.kafka = kafka; }
    CompletableFuture<SendResult<String, OrderPlaced>> placed(OrderPlaced e) {
        return kafka.send("orders", e.orderId(), e);            // key = orderId: all events of one order stay in order
    }
}

@Component
class BillingListener {
    @KafkaListener(topics = "orders", groupId = "billing", concurrency = "3")
    void on(OrderPlaced e, @Header(KafkaHeaders.RECEIVED_PARTITION) int partition, @Header(KafkaHeaders.OFFSET) long offset) {
        billing.charge(e);                                       // must be idempotent: the same record can arrive twice
    }
}
```
- `concurrency = "3"` starts three consumers (threads) in the group; more than the number of partitions just leaves some idle.
- `ErrorHandlingDeserializer` turns a record that can't be deserialized into an error the error handler can send to the DLT, instead of failing on every poll forever.
- With `enable-auto-commit=false`, the Spring container commits offsets; `ack-mode=record` commits after each record, the default `BATCH` after each poll's records are processed (as I know the defaults).

## 4. How it works inside: keys, the partitioner and ordering
> **In one line:** partition = `toPositive(murmur2(keyBytes)) % numPartitions`; change the number of partitions and most keys move.
>
> **Picture:** a cloakroom that hangs your coat on hook number (hash of your name mod number of hooks): add hooks and most coats should hang somewhere else.

```java
import java.nio.charset.StandardCharsets;                               // key bytes

public class KeyPartitioner {                                           // how a Kafka producer picks a partition for a keyed record
    static int murmur2(byte[] data) {                                   // same steps as Kafka's Utils.murmur2
        int length = data.length, seed = 0x9747b28c, m = 0x5bd1e995, r = 24, h = seed ^ length, length4 = length / 4;
        for (int i = 0; i < length4; i++) {                             // mix 4 bytes at a time (little-endian)
            int i4 = i * 4;
            int k = (data[i4] & 0xff) + ((data[i4 + 1] & 0xff) << 8) + ((data[i4 + 2] & 0xff) << 16) + ((data[i4 + 3] & 0xff) << 24);
            k *= m; k ^= k >>> r; k *= m; h *= m; h ^= k;
        }
        switch (length % 4) {                                           // the last 1-3 bytes (falls through on purpose)
            case 3: h ^= (data[(length & ~3) + 2] & 0xff) << 16;
            case 2: h ^= (data[(length & ~3) + 1] & 0xff) << 8;
            case 1: h ^= data[length & ~3] & 0xff; h *= m;
        }
        h ^= h >>> 13; h *= m; h ^= h >>> 15;                           // final avalanche
        return h;
    }
    static int partition(String key, int partitions) { return (murmur2(key.getBytes(StandardCharsets.UTF_8)) & 0x7fffffff) % partitions; } // toPositive, then modulo

    public static void main(String[] args) {
        String[][] vectors = { {"21", "-973932308"}, {"foobar", "-790332482"}, {"abc", "479470107"}, {"a-little-bit-long-string", "-985981536"} };
        for (String[] v : vectors) System.out.println("murmur2(\"" + v[0] + "\") = " + murmur2(v[0].getBytes(StandardCharsets.UTF_8)) + (String.valueOf(murmur2(v[0].getBytes(StandardCharsets.UTF_8))).equals(v[1]) ? "  matches the expected value" : "  MISMATCH"));
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 8; i++) sb.append("order-").append(i).append("->p").append(partition("order-" + i, 6)).append(i < 8 ? ", " : "");
        System.out.println("6 partitions: " + sb);
        System.out.println("same key, same partition, every time: order-3 -> p" + partition("order-3", 6) + ", p" + partition("order-3", 6));
        int n = 100_000;
        for (int to : new int[]{ 7, 8, 12 }) {                          // what adding partitions does to existing keys
            int moved = 0; for (int i = 0; i < n; i++) { String k = "customer-" + i; if (partition(k, 6) != partition(k, to)) moved++; }
            System.out.printf("6 -> %d partitions: %.1f%% of %,d keys now map to a different partition%n", to, 100.0 * moved / n, n);
        }
        int[] load = new int[6]; for (int i = 0; i < n; i++) load[partition("customer-" + i, 6)]++;
        System.out.println("spread of 100,000 keys over 6 partitions: " + java.util.Arrays.toString(load));
    }
}
```

Real output (JDK 21):

```text
murmur2("21") = -973932308  matches the expected value
murmur2("foobar") = -790332482  matches the expected value
murmur2("abc") = 479470107  matches the expected value
murmur2("a-little-bit-long-string") = -985981536  matches the expected value
6 partitions: order-1->p4, order-2->p3, order-3->p3, order-4->p2, order-5->p2, order-6->p3, order-7->p1, order-8->p5
same key, same partition, every time: order-3 -> p3, p3
6 -> 7 partitions: 85.7% of 100,000 keys now map to a different partition
6 -> 8 partitions: 75.1% of 100,000 keys now map to a different partition
6 -> 12 partitions: 49.9% of 100,000 keys now map to a different partition
spread of 100,000 keys over 6 partitions: [16851, 16842, 16315, 16898, 16762, 16332]
```

What the output shows:
- The hash is deterministic, so a key always lands in the same partition **as long as the partition count doesn't change**.
- Going from 6 to 8 partitions moves about 75% of keys (6 → 12 moves about half: a key stays only if its hash mod 12 is the same as mod 6). Ordering per key is only guaranteed inside one partition, so during the switch a key's old records sit in one partition and its new ones in another. **Choose the partition count up front** (with room to grow), or create a new topic and migrate.
- The spread is even for many distinct keys. A single hot key (one big customer) still lands in one partition: that's a **hot partition**, fixed by a better key (e.g. `customerId + orderId`) if per-customer ordering isn't required.
- Records with **no key** are spread by the sticky partitioning behaviour (fill a batch for one partition, then switch), which gives bigger batches than strict round-robin (as I know it, Kafka 2.4+ and refined in 3.3).

Ordering also needs the producer not to reorder on retry: with `enable.idempotence=true` (the default in Kafka 3.0+ clients, as I know it) up to 5 in-flight requests per connection keep their order.

## 5. Consumer groups, assignors and rebalancing
> **In one line:** a group splits partitions among its consumers with an assignor; a join, leave or crash triggers a rebalance, and the protocol decides how much stops.
>
> **Picture:** dealing a deck of cards to players; when a new player sits down, either everyone hands back all cards and the deck is dealt again (eager), or a few cards are passed to the newcomer (cooperative).

```java
import java.util.*;                                                     // TreeMap, lists

public class Assignors {                                                // which consumer in a group reads which partition
    static Map<String, List<String>> range(List<String> consumers, Map<String, Integer> topics) { // per topic: contiguous chunks
        Map<String, List<String>> a = new TreeMap<>(); for (String c : consumers) a.put(c, new ArrayList<>());
        List<String> cs = new ArrayList<>(consumers); Collections.sort(cs);
        for (var t : new TreeMap<>(topics).entrySet()) {
            int n = t.getValue(), per = n / cs.size(), extra = n % cs.size();
            for (int i = 0; i < cs.size(); i++) {
                int start = i * per + Math.min(i, extra), len = per + (i < extra ? 1 : 0); // the first `extra` consumers get one more
                for (int p = start; p < start + len; p++) a.get(cs.get(i)).add(t.getKey() + "-" + p);
            }
        }
        return a;
    }
    static List<String> allPartitions(Map<String, Integer> topics) { List<String> all = new ArrayList<>(); for (var t : new TreeMap<>(topics).entrySet()) for (int p = 0; p < t.getValue(); p++) all.add(t.getKey() + "-" + p); return all; }
    static Map<String, List<String>> roundRobin(List<String> consumers, Map<String, Integer> topics) { // deal all partitions like cards
        Map<String, List<String>> a = new TreeMap<>(); List<String> cs = new ArrayList<>(consumers); Collections.sort(cs); for (String c : cs) a.put(c, new ArrayList<>());
        List<String> all = allPartitions(topics); for (int i = 0; i < all.size(); i++) a.get(cs.get(i % cs.size())).add(all.get(i));
        return a;
    }
    static Map<String, List<String>> sticky(Map<String, List<String>> old, List<String> consumers, Map<String, Integer> topics) { // keep what you can, balance counts
        List<String> cs = new ArrayList<>(consumers); Collections.sort(cs); List<String> all = allPartitions(topics);
        int base = all.size() / cs.size(); int[] extraLeft = { all.size() % cs.size() };  // this many consumers may hold base + 1
        Map<String, List<String>> a = new TreeMap<>(); for (String c : cs) a.put(c, new ArrayList<>());
        Set<String> taken = new HashSet<>();
        for (String c : cs) for (String p : old.getOrDefault(c, List.of()))              // pass 1: owners keep partitions within their quota
            if (all.contains(p) && take(a.get(c), base, extraLeft)) { a.get(c).add(p); taken.add(p); }
        for (String p : all) if (!taken.contains(p)) {                                // pass 2: free partitions go first to anyone below base
            String to = null;
            for (String c : cs) if (a.get(c).size() < base) { to = c; break; }
            if (to == null) for (String c : cs) if (a.get(c).size() == base && extraLeft[0] > 0) { to = c; extraLeft[0]--; break; }
            a.get(to).add(p);
        }
        return a;
    }
    static boolean take(List<String> mine, int base, int[] extraLeft) {
        if (mine.size() < base) return true;
        if (mine.size() == base && extraLeft[0] > 0) { extraLeft[0]--; return true; }
        return false;
    }
    static int moved(Map<String, List<String>> before, Map<String, List<String>> after) { // partitions whose owner changed
        Map<String, String> owner = new HashMap<>(); before.forEach((c, ps) -> ps.forEach(p -> owner.put(p, c)));
        int m = 0; for (var e : after.entrySet()) for (String p : e.getValue()) if (!e.getKey().equals(owner.get(p))) m++; return m;
    }
    public static void main(String[] args) {
        Map<String, Integer> two = Map.of("orders", 3, "payments", 3);
        System.out.println("range, 2 topics x 3 partitions, 2 consumers:       " + range(List.of("c1", "c2"), two));
        System.out.println("roundRobin, same:                                 " + roundRobin(List.of("c1", "c2"), two));
        Map<String, Integer> one = Map.of("orders", 6);
        Map<String, List<String>> before = range(List.of("c1", "c2"), one);
        Map<String, List<String>> eager = range(List.of("c1", "c2", "c3"), one);
        Map<String, List<String>> coop = sticky(before, List.of("c1", "c2", "c3"), one);
        System.out.println("6 partitions, c3 joins. before:                   " + before);
        System.out.println("  eager range: all 6 partitions pause and are revoked, then " + eager + " -> owner changed for " + moved(before, eager));
        System.out.println("  cooperative sticky: only moved partitions pause:     " + coop + " -> owner changed for " + moved(before, coop));
    }
}
```

Real output (JDK 21):

```text
range, 2 topics x 3 partitions, 2 consumers:       {c1=[orders-0, orders-1, payments-0, payments-1], c2=[orders-2, payments-2]}
roundRobin, same:                                 {c1=[orders-0, orders-2, payments-1], c2=[orders-1, payments-0, payments-2]}
6 partitions, c3 joins. before:                   {c1=[orders-0, orders-1, orders-2], c2=[orders-3, orders-4, orders-5]}
  eager range: all 6 partitions pause and are revoked, then {c1=[orders-0, orders-1], c2=[orders-2, orders-3], c3=[orders-4, orders-5]} -> owner changed for 3
  cooperative sticky: only moved partitions pause:     {c1=[orders-0, orders-1], c2=[orders-3, orders-4], c3=[orders-2, orders-5]} -> owner changed for 2
```

- **Range** works per topic, so with several topics the first consumer gets the extra partition of *every* topic: c1 has 4, c2 has 2.
- **Round-robin** deals all partitions across consumers: 3 and 3.
- **Eager** rebalancing (the classic protocol): every consumer revokes everything, the group pauses, then gets a new assignment. Here 3 partitions changed owner but all 6 stopped.
- **Cooperative sticky**: consumers keep what they can; only the partitions that move are revoked (in a follow-up round). Here 2 moved and the other 4 never stopped. Spring Kafka users set `partition.assignment.strategy=org.apache.kafka.clients.consumer.CooperativeStickyAssignor`; newer Kafka versions also have a broker-side protocol (KIP-848) as I know it.
- **What triggers a rebalance:** a consumer joining or leaving, missing heartbeats for `session.timeout.ms` (process died), or not calling `poll()` within `max.poll.interval.ms` (default 300,000 ms: your listener was too slow for one batch). **Static membership** (`group.instance.id`) lets a restarting pod come back without a rebalance if it returns within the session timeout.

## 6. Offsets and commit timing: lost vs duplicated
> **In one line:** commit before processing → a crash can lose a message (at-most-once); commit after → a crash repeats it (at-least-once); the commit interval decides how many repeat.
>
> **Picture:** moving your bookmark before reading a page risks skipping it if you fall asleep; moving it after reading risks reading the page again.

```java
import java.util.*;                                                     // lists, sets

public class OffsetCommits {                                            // when you commit decides whether a crash loses or repeats messages
    enum Mode { COMMIT_BEFORE, COMMIT_AFTER_EACH, COMMIT_EVERY_4 }
    static String simulate(Mode mode, int total, int crashAt, boolean crashBeforeProcessing) {
        List<Integer> processed = new ArrayList<>(); long committed = 0, pos = 0; boolean crashed = false; // committed = next offset to read after a restart
        while (pos < total) {
            if (mode == Mode.COMMIT_BEFORE) committed = pos + 1;            // commit first ...
            boolean crashNow = !crashed && pos == crashAt;
            if (crashNow && crashBeforeProcessing) { crashed = true; pos = committed; continue; }
            processed.add((int) pos);                                       // ... process (the side effect happens here)
            if (crashNow) { crashed = true; pos = committed; continue; }    // crash before any commit that would follow
            if (mode == Mode.COMMIT_AFTER_EACH) committed = pos + 1;
            if (mode == Mode.COMMIT_EVERY_4 && (pos + 1) % 4 == 0) committed = pos + 1; // like auto-commit on a timer
            pos++;
        }
        Set<Integer> seen = new HashSet<>(); int dup = 0; for (int p : processed) if (!seen.add(p)) dup++;
        return String.format("%-18s crash %s processing 6: processed=%s duplicates=%d lost=%d", mode, crashBeforeProcessing ? "before" : "after ", processed, dup, total - seen.size());
    }
    public static void main(String[] args) {
        for (boolean before : new boolean[]{ false, true }) for (Mode m : Mode.values()) System.out.println(simulate(m, 10, 6, before));
    }
}
```

Real output (JDK 21):

```text
COMMIT_BEFORE      crash after  processing 6: processed=[0, 1, 2, 3, 4, 5, 6, 7, 8, 9] duplicates=0 lost=0
COMMIT_AFTER_EACH  crash after  processing 6: processed=[0, 1, 2, 3, 4, 5, 6, 6, 7, 8, 9] duplicates=1 lost=0
COMMIT_EVERY_4     crash after  processing 6: processed=[0, 1, 2, 3, 4, 5, 6, 4, 5, 6, 7, 8, 9] duplicates=3 lost=0
COMMIT_BEFORE      crash before processing 6: processed=[0, 1, 2, 3, 4, 5, 7, 8, 9] duplicates=0 lost=1
COMMIT_AFTER_EACH  crash before processing 6: processed=[0, 1, 2, 3, 4, 5, 6, 7, 8, 9] duplicates=0 lost=0
COMMIT_EVERY_4     crash before processing 6: processed=[0, 1, 2, 3, 4, 5, 4, 5, 6, 7, 8, 9] duplicates=2 lost=0
```

- `COMMIT_BEFORE` loses offset 6 when the crash comes between commit and processing: **at-most-once**.
- `COMMIT_AFTER_EACH` repeats at most the one record in progress: **at-least-once**, the usual choice, with idempotent processing.
- `COMMIT_EVERY_4` (like auto-commit every 5 s, or batch commits) repeats everything since the last commit: still at-least-once, more duplicates.
- So: duplicates are normal. Make processing idempotent (a processed-ids table, an upsert, a natural key, a conditional update) as on [Day 20](day-20-microservices-messaging.md).

## 7. The idempotent producer
> **In one line:** a lost ack makes the producer retry a write that already succeeded; with idempotence the broker recognises the sequence number and drops the copy.
>
> **Picture:** a shop that stamps every parcel with "sender 7, parcel 42"; if the same stamp arrives twice, the second one goes in the bin.

```java
import java.util.*;                                                     // lists, Random

public class IdempotentProducer {                                       // lost acks + retries: duplicates unless the broker de-duplicates by sequence number
    static final class Broker {
        final List<String> log = new ArrayList<>(); final boolean idempotent; int lastSeq = -1; // per (producerId, partition); one producer here
        Broker(boolean idem) { idempotent = idem; }
        String append(String value, int seq) {
            if (idempotent) {
                if (seq <= lastSeq) return "DUPLICATE (already written, ack again)"; // a retry of something already in the log
                if (seq != lastSeq + 1) return "OUT_OF_ORDER_SEQUENCE";               // a gap: an earlier batch is missing
                lastSeq = seq;
            }
            log.add(value); return "OK";
        }
    }
    static List<String> run(boolean idempotent, long seed) {
        Broker b = new Broker(idempotent); Random r = new Random(seed); int attempts = 0;
        for (int seq = 0; seq < 6; seq++) {
            String v = "m" + seq;
            while (true) {                                              // retry until an ack arrives
                attempts++;
                b.append(v, seq);                                       // the write reaches the broker ...
                if (r.nextInt(3) != 0) break;                           // ... but 1 in 3 acks is lost on the way back
            }
        }
        List<String> out = new ArrayList<>(b.log); out.add("(sends=" + attempts + ")"); return out;
    }
    public static void main(String[] args) {
        System.out.println("enable.idempotence=false: log = " + run(false, 25));
        System.out.println("enable.idempotence=true:  log = " + run(true, 25));
        Broker b = new Broker(true);
        System.out.println("seq 0 -> " + b.append("a", 0) + ", seq 0 again -> " + b.append("a", 0) + ", seq 2 (1 missing) -> " + b.append("c", 2));
    }
}
```

Real output (JDK 21):

```text
enable.idempotence=false: log = [m0, m1, m1, m2, m2, m3, m3, m4, m4, m4, m5, (sends=11)]
enable.idempotence=true:  log = [m0, m1, m2, m3, m4, m5, (sends=11)]
seq 0 -> OK, seq 0 again -> DUPLICATE (already written, ack again), seq 2 (1 missing) -> OUT_OF_ORDER_SEQUENCE
```

- Without idempotence, 5 of the 11 sends were duplicates of writes that had already succeeded.
- With it, the log is exactly `m0..m5`: the broker keeps, per producer id and partition, the last sequence numbers and acks duplicates without writing them. A gap gives `OUT_OF_ORDER_SEQUENCE`.
- This only covers **retries inside one producer session**. If your *application* calls `send` twice (e.g. it restarted and replays its own work), those are two different records; that's what transactions or consumer-side idempotency are for.

## 8. Transactions and exactly-once (read-process-write)
> **In one line:** a transaction makes "write output records + commit input offsets" atomic, and `read_committed` consumers never see aborted writes.
>
> **Picture:** a cashier who either hands over the goods *and* stamps the receipt, or does neither.

```java
// not run: exactly-once from topic to topic with Spring Kafka
// application.properties: spring.kafka.producer.transaction-id-prefix=billing-tx-
//                         spring.kafka.consumer.isolation-level=read_committed
@KafkaListener(topics = "orders", groupId = "billing")
void on(OrderPlaced e) {
    kafka.send("invoices", e.orderId(), invoiceFor(e));   // inside the container's Kafka transaction
}   // the container sends the consumed offset to the same transaction and commits both together
```
- With a `transaction-id-prefix`, the Spring container starts a Kafka transaction per poll (or record), sends the consumed offsets with `sendOffsetsToTransaction`, and commits; on an exception it aborts, and downstream `read_committed` consumers never see the half-done output.
- **Exactly-once stops at Kafka's boundary.** If the listener also writes to a database or calls a payment API, a retry can still repeat that side effect. Use the outbox pattern or idempotency keys for those.
- Cost: extra round trips per transaction and a little latency; `read_committed` consumers wait for open transactions to finish before reading past them.

## 9. Error handling: retries, back-off and dead-letter topics
> **In one line:** a failing record is retried in place (blocking its partition) according to a back-off, then handed to a recoverer, usually a dead-letter topic; retry topics move it aside so the partition keeps flowing.
>
> **Picture:** a jammed letter at the sorting machine: either the machine stops and retries it while the queue waits (blocking), or the letter is put in a 'try again later' tray and the line keeps moving (retry topics).

```java
import java.util.*;                                                     // lists

public class RetryAndDlt {                                              // blocking retries (DefaultErrorHandler-style) vs retry topics, on one partition
    record Msg(String id, int failsBeforeOk) {}                         // failsBeforeOk = attempts that fail first; Integer.MAX_VALUE = poison
    static void blocking(List<Msg> msgs, long[] backoffsMs, String label) { // backoffsMs.length = number of retries
        long t = 0; StringBuilder sb = new StringBuilder(label + ":\n");
        for (Msg m : msgs) {
            int attempt = 0; String result;
            while (true) {
                attempt++; t += 10;                                     // each attempt takes 10 ms
                if (attempt > m.failsBeforeOk()) { result = "ok"; break; }
                if (attempt > backoffsMs.length) { result = "-> orders.DLT"; break; } // retries used up: recoverer publishes to the dead-letter topic
                t += backoffsMs[attempt - 1];                           // wait, then redeliver the same record (the partition is blocked meanwhile)
            }
            sb.append(String.format("  %-4s attempts=%d %-14s done at %,8d ms%n", m.id(), attempt, result, t));
        }
        System.out.print(sb);
    }
    static long[] fixed(long interval, int retries) { long[] b = new long[retries]; Arrays.fill(b, interval); return b; }
    static long[] exponential(long initial, double mult, long max, int retries) { long[] b = new long[retries]; double d = initial; for (int i = 0; i < retries; i++) { b[i] = Math.min(max, (long) d); d *= mult; } return b; }
    public static void main(String[] args) {
        List<Msg> msgs = List.of(new Msg("m1", 0), new Msg("m2", 2), new Msg("m3", Integer.MAX_VALUE), new Msg("m4", 0));
        blocking(msgs, fixed(0, 9), "default-like: 9 retries, no delay (10 attempts)");
        blocking(msgs, fixed(1_000, 3), "FixedBackOff(1 s, 3 retries)");
        long[] exp = exponential(1_000, 2.0, 60_000, 8);
        blocking(msgs, exp, "exponential 1 s x2 up to 60 s, 8 retries " + Arrays.toString(exp));
        long total = Arrays.stream(exp).sum();
        System.out.printf("a poison record blocks its partition for %,d ms with that policy (max.poll.interval.ms defaults to 300,000)%n", total);
        System.out.println("retry topics: m3 moves to a delayed retry topic (names depend on version and settings, e.g. orders-retry-0, orders-retry-1, then orders-dlt) while m4 is processed at once");
    }
}
```

Real output (JDK 21):

```text
default-like: 9 retries, no delay (10 attempts):
  m1   attempts=1 ok             done at       10 ms
  m2   attempts=3 ok             done at       40 ms
  m3   attempts=10 -> orders.DLT  done at      140 ms
  m4   attempts=1 ok             done at      150 ms
FixedBackOff(1 s, 3 retries):
  m1   attempts=1 ok             done at       10 ms
  m2   attempts=3 ok             done at    2,040 ms
  m3   attempts=4 -> orders.DLT  done at    5,080 ms
  m4   attempts=1 ok             done at    5,090 ms
exponential 1 s x2 up to 60 s, 8 retries [1000, 2000, 4000, 8000, 16000, 32000, 60000, 60000]:
  m1   attempts=1 ok             done at       10 ms
  m2   attempts=3 ok             done at    3,040 ms
  m3   attempts=9 -> orders.DLT  done at  186,130 ms
  m4   attempts=1 ok             done at  186,140 ms
a poison record blocks its partition for 183,000 ms with that policy (max.poll.interval.ms defaults to 300,000)
retry topics: m3 moves to a delayed retry topic (names depend on version and settings, e.g. orders-retry-0, orders-retry-1, then orders-dlt) while m4 is processed at once
```

```java
// not run: blocking retries, then a dead-letter topic
@Bean
DefaultErrorHandler errorHandler(KafkaTemplate<Object, Object> template) {
    var recoverer = new DeadLetterPublishingRecoverer(template);          // default target: <topic>.DLT, same partition (as I know it)
    var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1_000L, 3L)); // 1 s apart, 3 retries = 4 attempts
    handler.addNotRetryableExceptions(ValidationException.class, DeserializationException.class); // never going to succeed
    return handler;                                                       // Boot wires a single DefaultErrorHandler bean into the listener factory
}

// not run: non-blocking retry topics
@RetryableTopic(attempts = "4", backoff = @Backoff(delay = 1_000, multiplier = 2.0))
@KafkaListener(topics = "orders", groupId = "billing")
void on(OrderPlaced e) { billing.charge(e); }

@DltHandler
void dlt(OrderPlaced e, @Header(KafkaHeaders.EXCEPTION_MESSAGE) String why) { alerts.parked(e, why); }
```
- Without configuration, `DefaultErrorHandler` tries a record 10 times with no delay, then logs and skips it (the first block of output). That's often *too fast* for a down dependency and *silent* for a bad record.
- **Blocking retries keep order** (m4 waits for m3) but stall the partition: the exponential policy holds one poison record for 183 s. Keep the total under `max.poll.interval.ms`, or the consumer is kicked out of the group mid-retry (Spring's handler re-seeks and spreads the waiting across polls, but long back-offs still need care).
- **Retry topics don't block** but give up per-key ordering: m4 can be processed before m3's retry.
- Mark **non-retryable** exceptions (validation, deserialization) so they go straight to the DLT.
- A DLT needs an **owner and a replay tool**; otherwise it's a silent data-loss bin.

## 10. Sizing and production corners
> **In one line:** partitions cap consumer parallelism, replication and acks decide durability, and a few settings cause most incidents.
>
> **Picture:** the number of checkout lanes decides how many cashiers can work at once.

- **Partitions:** max useful consumers in a group = partitions. Size for peak throughput: if one consumer handles 500 msg/s and peak is 6,000 msg/s, you need ≥ 12 partitions (plus headroom, since adding later reshuffles keys).
- **Durability:** `replication.factor=3`, `min.insync.replicas=2`, producer `acks=all`: a write survives one broker loss; with two replicas down, producers get errors instead of silently losing data.
- **Retention:** consumers that are down longer than retention lose data (offsets point to deleted segments; `auto.offset.reset` decides: `earliest`/`latest`). Monitor lag against retention.
- **Compacted topics** keep the latest value per key (good for state, e.g. customer profiles); a record with a null value (tombstone) deletes the key after a while.
- **Large messages** (over about 1 MB default limits): store the payload in object storage and send a reference.
- **Poison pills from deserialization:** use `ErrorHandlingDeserializer` or one bad byte stops the partition forever.
- **Slow listeners:** lower `max.poll.records` or speed up processing so one poll's work finishes well within `max.poll.interval.ms`.
- **Schema changes:** add optional fields only, or use a schema registry with compatibility checks.

## 11. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, and their cost.
>
> **Picture:** opening the back of the clock.

| Call | Inside | Equivalent | Cost |
|---|---|---|---|
| `String.getBytes(UTF_8)` | encodes each char to 1-4 bytes into a new array (ASCII: 1 byte each) | loop over chars with the UTF-8 rules | O(length) |
| `b & 0xff` | Java bytes are signed (−128..127); masking gives 0..255 | `b < 0 ? b + 256 : b` | O(1) |
| `>>>` vs `>>` | unsigned shift fills with 0; signed shift copies the sign bit (murmur2 needs `>>>`) | `(x >> n) & ((1 << (32 - n)) - 1)` for n > 0 | O(1) |
| `int` overflow in `h *= m` | wraps modulo 2^32 silently, which the hash relies on | `(int) ((long) h * m)` | O(1) |
| `x & 0x7fffffff` | clears the sign bit: never negative (unlike `Math.abs(Integer.MIN_VALUE)`, which stays negative) | `x < 0 ? x + Integer.MAX_VALUE + 1 : x` | O(1) |
| `switch` fall-through | without `break`, case 3 runs cases 2 and 1 too | three `if`s with `>=` | O(1) |
| `TreeMap` iteration | in-order traversal: keys sorted, so outputs are stable | sort the keys, then loop | O(n) |
| `Collections.sort` | TimSort (merge-based, stable) | merge sort | O(n log n) |
| `Random(seed)` | 48-bit LCG; same seed, same sequence | `seed = seed * 0x5DEECE66DL + 0xB` | O(1) |
| `String.format("%,d")` | `Formatter` adds grouping separators for the default locale | manual grouping by 3 digits | O(digits) |

## 12. Common mistakes
> **In one line:** the bugs that show up in Kafka post-mortems.
>
> **Picture:** the warning stickers on the notebook shelf.

1. No key (or a random key) for events that must stay in order per entity.
2. Adding partitions to a keyed topic in production and expecting per-key order to hold during the change.
3. Non-idempotent consumers ("we commit after processing, so no duplicates" is false).
4. Auto-commit with asynchronous processing: offsets committed for work that then fails (silent loss).
5. Long blocking retries that exceed `max.poll.interval.ms`, causing endless rebalances.
6. No `ErrorHandlingDeserializer`: one malformed record blocks the partition forever.
7. `acks=1` or `min.insync.replicas=1` for money events.
8. More consumers than partitions "for throughput".
9. Believing exactly-once covers database writes and HTTP calls made inside the listener.
10. A DLT nobody reads.
11. Huge messages instead of references.
12. Assuming a single global order across partitions.

## 13. Every-corner checklist
> **In one line:** tick these before shipping a Kafka integration.
>
> **Picture:** the pre-flight card.

- [ ] Key chosen for the ordering you need; hot keys considered
- [ ] Partition count sized for peak with headroom
- [ ] `acks=all`, idempotence on, RF 3, `min.insync.replicas=2`
- [ ] Consumers idempotent; commit after processing
- [ ] Error handler with back-off, non-retryable exceptions, DLT with an owner
- [ ] `ErrorHandlingDeserializer`
- [ ] Retry time per record < `max.poll.interval.ms`
- [ ] Cooperative-sticky assignor or static membership for rolling deploys
- [ ] Lag alerts (and lag vs retention)
- [ ] Transactions only where Kafka-to-Kafka exactly-once is needed
- [ ] Schema evolution rules
- [ ] Message size limits

## 14. Interview questions with answers
> **In one line:** short answers to the questions interviewers actually ask.
>
> **Picture:** flash cards.

1. **How does Kafka guarantee ordering?** Only within a partition. Same key → same partition, and the idempotent producer keeps order across retries.
2. **How is the partition chosen?** With a key: `toPositive(murmur2(key)) % partitions`; without: sticky batching across partitions; or a custom partitioner / explicit partition.
3. **Why not just add partitions later?** Most keys map to a new partition (75% for 6 → 8), which breaks per-key ordering during the change and can unbalance state stores.
4. **What happens when a consumer dies?** After `session.timeout.ms` without heartbeats the group rebalances; its partitions go to others, which resume from the last committed offsets, so uncommitted work is redone.
5. **Eager vs cooperative rebalancing?** Eager revokes every partition from everyone; cooperative revokes only the partitions that move, so most consumers keep working.
6. **At-most-once vs at-least-once vs exactly-once?** Commit before processing / commit after processing / Kafka transactions (offsets + outputs atomically, read_committed downstream).
7. **What does `enable.idempotence` do?** The broker de-duplicates retried batches by producer id and sequence number per partition, so retries don't create duplicates or reorder.
8. **Does exactly-once mean my DB write happens once?** No; only Kafka reads and writes are inside the transaction. Use idempotent writes or an outbox.
9. **How do you handle a poison message?** Non-retryable exceptions go straight to a DLT; others get a bounded back-off then the DLT; deserialization errors via `ErrorHandlingDeserializer`.
10. **Blocking retries or retry topics?** Blocking keeps order but stalls the partition; retry topics keep flowing but lose per-key order. Choose by whether order matters.
11. **How many consumers should a group have?** At most the number of partitions; size partitions from peak throughput ÷ per-consumer throughput.
12. **What is consumer lag and when is it a problem?** Log-end minus committed offset; a problem when it grows steadily or approaches retention.

## 15. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the on-call notebook.

1. **Order status goes `SHIPPED` then `PAID` in the read model.** Events were sent without a key and landed in different partitions. Key by `orderId`; for existing data, add a version check in the consumer.
2. **Every deploy causes a 2-minute processing pause.** Eager rebalances as pods restart one by one. Cooperative-sticky assignor and static membership.
3. **The group keeps rebalancing and lag grows.** One poll's records take longer than `max.poll.interval.ms` (slow DB). Reduce `max.poll.records`, speed up processing, or move slow work out of the listener.
4. **Customers were charged twice after a broker failover.** Producer retries without idempotence, or a consumer that isn't idempotent. Turn on idempotence; add an idempotency key on the charge.
5. **One partition is far behind the others.** A hot key (one huge merchant) or one poison record retried forever. Check the key distribution; check the error handler logs and DLT.
6. **A malformed message stopped consumption entirely.** Deserialization failed before the listener. `ErrorHandlingDeserializer` + DLT.
7. **After a weekend outage, a consumer started from the newest messages and skipped data.** Its committed offsets were older than retention, and `auto.offset.reset=latest`. Longer retention for critical topics, lag alerts, and a deliberate reset policy.
8. **The DLT has 40,000 records and nobody knows why.** No owner or headers. Keep exception headers (Spring adds them), alert on DLT growth, build a replay job.

## 16. Practice tasks
> **In one line:** the 12-problem set is [day-25-practice-problems.md](day-25-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Partition for a key, keys moved by repartitioning, range and round-robin assignments, sticky moves on a join, commit-timing outcomes, idempotent sequence checks, back-off schedules and DLT timing, retry-topic ordering, partitions needed for a throughput, ISR and `acks` outcomes, compaction results, lag vs retention.

## 17. Quick revision
> **In one line:** Kafka on one card.
>
> **Picture:** the sticky note on the monitor.

- Partition = murmur2(key) mod N; same key, same partition, ordered. Adding partitions moves most keys.
- Group: one consumer per partition; assignors range / round-robin / (cooperative) sticky; cooperative avoids stop-the-world rebalances.
- Commit after processing = at-least-once → idempotent consumers.
- Idempotent producer: (producer id, sequence) dedup of retries. Transactions: outputs + offsets atomic, read_committed.
- Errors: back-off, non-retryable list, DLT with an owner; blocking keeps order, retry topics keep flowing.
- Durability: RF 3, min ISR 2, acks=all. Parallelism ≤ partitions. Watch lag vs retention.
