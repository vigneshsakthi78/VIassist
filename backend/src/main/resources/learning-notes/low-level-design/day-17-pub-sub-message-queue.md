# Day 17: Design a Pub-Sub Message Queue

**Goal:** design an in-memory message queue in the style of Kafka: topics split into partitions (append-only logs with offsets), key-based partitioning for ordering, consumer groups that share partitions, rebalancing when consumers join or leave, and committed offsets that give at-least-once delivery. Proved with 14 tests (one with 4 producer threads) and 6 mutants.

**Run:** `java PubSubQueueLld.java` on JDK 21. **Practice set:** [Day 17 practice problems](day-17-practice-problems.md).

---

## 1. Words you need today
> **In one line:** messaging vocabulary that maps directly onto classes.
>
> **Picture:** a post office with numbered pigeonholes and teams of sorters.

| Word | Meaning |
|---|---|
| producer | code that sends (publishes) messages |
| consumer | code that reads messages and processes them |
| topic | a named stream of messages, e.g. `orders` |
| partition | one ordered, append-only log inside a topic; topics have several for parallelism |
| offset | a message's position in its partition: 0, 1, 2, … |
| key | an optional value (user id, order id) used to choose the partition; same key → same partition → kept in order |
| consumer group | a team of consumers sharing the work; each partition is read by exactly one member |
| pub-sub vs queue | different groups each get every message (pub-sub); members of one group split messages (queue) |
| rebalance | redistributing partitions when a member joins or leaves |
| commit | saving "processed up to offset N" for a group, so a restart continues from there |
| at-least-once | messages are never lost, but may be delivered again after a crash; consumers must be idempotent |
| at-most-once | messages are never repeated, but may be lost (commit before processing) |
| broker | the server that stores topics and coordinates groups |

## 2. Requirements
> **In one line:** durable-looking, ordered-per-key messaging with load-balanced consumer groups.
>
> **Picture:** order events flowing to billing and email teams at the same time.

**Questions to ask:** Ordering guarantees: global or per key? Delivery: at-least-once, at-most-once, exactly-once? Push or pull? How many consumers per topic? Retention? Persistence? Message size? Replay from an old offset?

**Functional (agreed):**

1. Create topics with N partitions.
2. Publish with an optional key: keyed messages go to `hash(key) mod N`; unkeyed messages round-robin.
3. Consumers join a group for a topic; each partition is assigned to exactly one member; rebalance on join and leave.
4. Consumers **pull** with `poll(max)` from the group's committed offset; polling does not commit.
5. `commit(message)` moves the group's offset forward (never backwards; never beyond the end).
6. Different groups have independent offsets.

**Non-functional:** thread-safe producers; per-key ordering survives concurrency; nothing lost; uncommitted messages are redelivered after a crash.

**Out of scope:** disk persistence, replication, retention, dead-letter queues, exactly-once (practice set).

## 3. Entities and responsibilities
> **In one line:** the broker owns logs, assignments and offsets; messages are immutable.
>
> **Picture:** the post office's ledger: pigeonholes, who sorts which, and how far each team got.

| Class | Responsibility |
|---|---|
| `Message` | topic, partition, offset, key, value (immutable record) |
| `TopicPartition` | identifies one log |
| `Topic` | name, list of partitions, round-robin cursor |
| `Broker` | `createTopic`, `publish`, `join`, `leave`, `rebalance`, `poll`, `commit`, per-group offsets |

## 4. Class diagram
> **In one line:** a broker holds topics (with partition logs), group assignments and committed offsets.
>
> **Picture:** one ledger with three columns.

```mermaid
classDiagram
    class Message {
        +topic
        +partition
        +offset
        +key
        +value
    }
    class TopicPartition {
        +topic
        +partition
    }
    class Topic {
        +name
        -List partitions
        -int roundRobin
    }
    class Broker {
        -Map topics
        -Map groupMembers
        -Map assignment
        -Map committed
        +createTopic(name, n)
        +publish(topic, key, value) Message
        +join(group, consumer, topic)
        +leave(group, consumer)
        +poll(group, consumer, max) List
        +commit(group, message)
    }
    Broker o-- Topic
    Topic o-- Message
    Broker ..> TopicPartition
```

## 5. APIs
> **In one line:** a producer call, a consumer loop, and group membership.
>
> **Picture:** the counter for senders and the counter for sorters.

| Call | Meaning |
|---|---|
| `publish("orders", "asha", "asha:paid")` | append to `hash("asha") mod 3`; returns partition and offset |
| `join("billing", "bill-1", "orders")` | join a group; triggers a rebalance |
| `poll("billing", "bill-1", 100)` | up to 100 messages from my partitions, starting at the group's committed offsets |
| `commit("billing", message)` | processed up to and including this message |
| `leave("billing", "bill-1")` | leave or crash; triggers a rebalance |

**The consumer loop:** `while (true) { batch = poll(); process(batch); commit(last of each partition); }` — process **before** commit for at-least-once.

## 6. Flow of one message
> **In one line:** key → partition → log append → each group polls it → each group commits independently.
>
> **Picture:** one letter photocopied for each team.

```mermaid
sequenceDiagram
    participant P as producer
    participant B as broker
    participant G1 as billing group
    participant G2 as email group
    P->>B: publish(orders, asha, asha:paid)
    B->>B: partition = hash(asha) mod 3 = 2, offset = 1
    G1->>B: poll (bill-1 owns partitions 0 and 2)
    B-->>G1: asha:placed, asha:paid, ...
    G1->>B: commit(asha:paid) for billing
    G2->>B: poll (mail-1 owns all partitions)
    B-->>G2: same messages, its own offsets
```

**Key decisions:**

- **Partitions give parallelism and ordering at once:** ordering is guaranteed only inside a partition, so related messages share a key.
- **Pull, not push:** consumers control their pace (natural back-pressure) and can re-read.
- **Offsets per group, stored by the broker:** consumers stay stateless; a replacement continues where the last commit was.
- **Commit after processing:** at-least-once; consumers deduplicate (idempotency keys).
- **Round-robin assignment** is simple; range or sticky assignment reduces movement during rebalances (practice set).

## 7. The full program
> **In one line:** the broker, a demo with two groups and a crash, 14 tests and 6 mutants.
>
> **Picture:** a tiny Kafka on one page.

```java
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // executors for the producer stress test
import java.util.function.*;                                   // Predicate

public class PubSubQueueLld {                                  // Day 17: an in-memory pub-sub queue in the style of Kafka
    record Message(String topic, int partition, long offset, String key, String value) {} // stored entry with its position
    record TopicPartition(String topic, int partition) { public String toString() { return topic + "-" + partition; } } // one append-only log, printed as orders-0

    static class Topic {                                       // a named set of partitions
        final String name; final List<List<Message>> partitions = new ArrayList<>(); int roundRobin; // logs and the null-key cursor
        Topic(String name, int n) { this.name = name; for (int i = 0; i < n; i++) partitions.add(new ArrayList<>()); } // n empty logs
    }

    static class Broker {                                      // stores topics, assigns partitions, tracks committed offsets
        final Map<String, Topic> topics = new HashMap<>();     // name -> topic
        final Map<String, List<String>> groupMembers = new HashMap<>(); // group -> consumers in join order
        final Map<String, Map<String, List<TopicPartition>>> assignment = new HashMap<>(); // group -> consumer -> partitions
        final Map<String, Map<TopicPartition, Long>> committed = new HashMap<>(); // group -> partition -> next offset to read
        final Map<String, String> groupTopic = new HashMap<>(); // each group subscribes to one topic here (keeps the code short)
        synchronized void createTopic(String name, int partitions) { topics.put(name, new Topic(name, partitions)); } // admin
        synchronized Message publish(String topic, String key, String value) { // producer API
            Topic t = topics.get(topic);                       // must exist
            int p = partitionFor(t, key);                      // same key -> same partition -> ordered
            List<Message> log = t.partitions.get(p);           // the log
            Message m = new Message(topic, p, log.size(), key, value); // offset = position in the log
            log.add(m); return m;                              // append only
        }
        int partitionFor(Topic t, String key) { return key == null ? Math.floorMod(t.roundRobin++, t.partitions.size()) : Math.floorMod(key.hashCode(), t.partitions.size()); } // hash or round robin
        synchronized void join(String group, String consumer, String topic) { groupTopic.put(group, topic); groupMembers.computeIfAbsent(group, g -> new ArrayList<>()).add(consumer); rebalance(group); } // consumer joins
        synchronized void leave(String group, String consumer) { groupMembers.get(group).remove(consumer); rebalance(group); } // consumer leaves or crashes
        void rebalance(String group) {                         // round-robin partitions over current members
            List<String> members = groupMembers.get(group); Map<String, List<TopicPartition>> a = new LinkedHashMap<>(); // fresh plan
            for (String c : members) a.put(c, new ArrayList<>()); // everyone starts empty
            int n = topics.get(groupTopic.get(group)).partitions.size(); // partitions to share
            for (int p = 0; p < n && !members.isEmpty(); p++) a.get(members.get(p % members.size())).add(new TopicPartition(groupTopic.get(group), p)); // each partition to exactly one member
            assignment.put(group, a);                          // replace atomically under the broker lock
        }
        synchronized List<TopicPartition> assigned(String group, String consumer) { return List.copyOf(assignment.getOrDefault(group, Map.of()).getOrDefault(consumer, List.of())); } // read-only view
        synchronized List<Message> poll(String group, String consumer, int max) { // read from the committed position; does NOT commit
            List<Message> out = new ArrayList<>();             // batch
            for (TopicPartition tp : assigned(group, consumer)) { // only my partitions
                List<Message> log = topics.get(tp.topic()).partitions.get(tp.partition()); // the log
                for (long o = position(group, tp); o < log.size() && out.size() < max; o++) out.add(log.get((int) o)); // from the committed offset
            }
            afterPoll(group, out);                             // hook for the auto-commit mutant
            return out;                                        // caller processes, then commits
        }
        void afterPoll(String group, List<Message> batch) { }  // nothing by default: at-least-once
        long position(String group, TopicPartition tp) { return committed.computeIfAbsent(group, g -> new HashMap<>()).getOrDefault(tp, 0L); } // next offset to read for this group
        synchronized void commit(String group, Message m) {    // "I have processed everything up to and including m"
            TopicPartition tp = new TopicPartition(m.topic(), m.partition()); long next = m.offset() + 1; // next to read
            if (next > topics.get(m.topic()).partitions.get(m.partition()).size()) throw new IllegalArgumentException("beyond end"); // sanity
            if (next > position(group, tp)) committed.get(group).put(tp, next); // never move backwards
        }
        int size(String topic, int p) { return topics.get(topic).partitions.get(p).size(); } // for tests
    }

    // ---------- kit and mutants ----------
    static class Kit { Broker broker() { Broker b = make(); b.createTopic("orders", 3); return b; } Broker make() { return new Broker(); } } // 3 partitions
    static class KeyIgnored extends Kit { @Override Broker make() { return new Broker() { @Override int partitionFor(Topic t, String key) { return Math.floorMod(t.roundRobin++, t.partitions.size()); } }; } } // bug: per-key order lost
    static class SharedOffsets extends Kit { @Override Broker make() { return new Broker() { @Override long position(String g, TopicPartition tp) { return super.position("all", tp); } @Override synchronized void commit(String g, Message m) { super.commit("all", m); } }; } } // bug: groups share progress
    static class NoRebalanceOnLeave extends Kit { @Override Broker make() { return new Broker() { @Override synchronized void leave(String g, String c) { groupMembers.get(g).remove(c); } }; } } // bug: orphaned partitions
    static class EveryoneGetsAll extends Kit { @Override Broker make() { return new Broker() { @Override void rebalance(String g) { Map<String, List<TopicPartition>> a = new LinkedHashMap<>(); int n = topics.get(groupTopic.get(g)).partitions.size(); for (String c : groupMembers.get(g)) { List<TopicPartition> all = new ArrayList<>(); for (int p = 0; p < n; p++) all.add(new TopicPartition(groupTopic.get(g), p)); a.put(c, all); } assignment.put(g, a); } }; } } // bug: duplicates inside a group
    static class AutoCommitOnPoll extends Kit { @Override Broker make() { return new Broker() { @Override void afterPoll(String g, List<Message> batch) { for (Message m : batch) commit(g, m); } }; } } // bug: at-most-once, a crash loses messages
    static class CommitBackwards extends Kit { @Override Broker make() { return new Broker() { @Override synchronized void commit(String g, Message m) { position(g, new TopicPartition(m.topic(), m.partition())); committed.get(g).put(new TopicPartition(m.topic(), m.partition()), m.offset() + 1); } }; } } // bug: late commit rewinds

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one per rule
        TESTS.put("same key goes to one partition, in order", k -> { Broker b = k.broker(); List<Message> ms = new ArrayList<>(); for (int i = 0; i < 6; i++) ms.add(b.publish("orders", "user-7", "e" + i)); return ms.stream().map(Message::partition).distinct().count() == 1 && ms.get(5).offset() == ms.get(0).offset() + 5; }); // ordering per key
        TESTS.put("offsets start at 0 in each partition", k -> { Broker b = k.broker(); for (int i = 0; i < 9; i++) b.publish("orders", null, "v" + i); return b.size("orders", 0) == 3 && b.topics.get("orders").partitions.get(2).get(2).offset() == 2; }); // round robin 3 each
        TESTS.put("every group receives every message", k -> { Broker b = k.broker(); b.join("billing", "b1", "orders"); b.join("email", "e1", "orders"); for (int i = 0; i < 5; i++) b.publish("orders", "k" + i, "v" + i); return b.poll("billing", "b1", 100).size() == 5 && b.poll("email", "e1", 100).size() == 5; }); // pub-sub
        TESTS.put("one group's commits do not move another group", k -> { Broker b = k.broker(); b.join("billing", "b1", "orders"); b.join("email", "e1", "orders"); for (int i = 0; i < 4; i++) b.publish("orders", null, "v" + i); for (Message m : b.poll("billing", "b1", 100)) b.commit("billing", m); return b.poll("billing", "b1", 100).isEmpty() && b.poll("email", "e1", 100).size() == 4; }); // offsets are per group
        TESTS.put("inside a group each partition has exactly one owner", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); b.join("g", "c2", "orders"); List<TopicPartition> all = new ArrayList<>(b.assigned("g", "c1")); all.addAll(b.assigned("g", "c2")); return all.size() == 3 && new HashSet<>(all).size() == 3; }); // queue semantics
        TESTS.put("a joining consumer takes over partitions", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); int before = b.assigned("g", "c1").size(); b.join("g", "c2", "orders"); return before == 3 && b.assigned("g", "c1").size() == 2 && b.assigned("g", "c2").size() == 1; }); // rebalance on join
        TESTS.put("a leaving consumer's partitions are reassigned", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); b.join("g", "c2", "orders"); b.leave("g", "c1"); return b.assigned("g", "c2").size() == 3; }); // rebalance on leave
        TESTS.put("uncommitted messages are delivered again after a crash", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); b.join("g", "c2", "orders"); for (int i = 0; i < 6; i++) b.publish("orders", null, "v" + i); int got = b.poll("g", "c1", 100).size(); b.leave("g", "c1"); return got == 4 && b.poll("g", "c2", 100).size() == 6; }); // at-least-once
        TESTS.put("committed messages are not delivered again", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); for (int i = 0; i < 6; i++) b.publish("orders", null, "v" + i); for (Message m : b.poll("g", "c1", 100)) b.commit("g", m); return b.poll("g", "c1", 100).isEmpty(); }); // progress saved
        TESTS.put("more consumers than partitions leaves some idle", k -> { Broker b = k.broker(); for (int i = 1; i <= 4; i++) b.join("g", "c" + i, "orders"); return b.assigned("g", "c4").isEmpty() && b.assigned("g", "c1").size() == 1; }); // parallelism capped by partitions
        TESTS.put("poll returns at most max messages", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); for (int i = 0; i < 10; i++) b.publish("orders", null, "v" + i); return b.poll("g", "c1", 4).size() == 4; }); // batch size
        TESTS.put("a late, older commit never rewinds progress", k -> { Broker b = k.broker(); b.join("g", "c1", "orders"); Message a = b.publish("orders", "x", "1"), c = b.publish("orders", "x", "2"); b.commit("g", c); b.commit("g", a); return b.poll("g", "c1", 10).isEmpty(); }); // monotonic
        TESTS.put("commit beyond the end is rejected", k -> { Broker b = k.broker(); Message fake = new Message("orders", 0, 5, null, "?"); return throwsIt(() -> b.commit("g", fake)); }); // sanity
        TESTS.put("4 producers x 500: nothing lost, per-key order kept", k -> { Broker b = k.broker(); ExecutorService ex = Executors.newFixedThreadPool(4); for (int t = 0; t < 4; t++) { int id = t; ex.submit(() -> { for (int i = 0; i < 500; i++) b.publish("orders", "p" + id, String.valueOf(i)); }); } ex.shutdown(); try { ex.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException e) { return false; } int total = 0; for (int p = 0; p < 3; p++) total += b.size("orders", p); Map<String, Integer> last = new HashMap<>(); for (List<Message> log : b.topics.get("orders").partitions) for (Message m : log) { int v = Integer.parseInt(m.value()); if (v != last.getOrDefault(m.key(), -1) + 1) return false; last.put(m.key(), v); } return total == 2000; }); // each producer's sequence is intact
    }
    static int failures(Kit kit, boolean print) {              // run all
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = good
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Broker b = new Kit().broker();                         // topic "orders" with 3 partitions
        b.join("billing", "bill-1", "orders"); b.join("billing", "bill-2", "orders"); b.join("email", "mail-1", "orders"); // two groups
        for (String[] e : new String[][] { { "asha", "placed" }, { "divya", "placed" }, { "asha", "paid" }, { "priya", "placed" }, { "asha", "shipped" } }) { Message m = b.publish("orders", e[0], e[0] + ":" + e[1]); System.out.println("  publish " + m.value() + " -> partition " + m.partition() + " offset " + m.offset()); } // keys pick partitions
        System.out.println("assignments: billing bill-1 " + b.assigned("billing", "bill-1") + ", bill-2 " + b.assigned("billing", "bill-2") + ", email mail-1 owns " + b.assigned("email", "mail-1").size()); // explicit order (Map.of iteration order changes between JVM runs)
        List<Message> mail = b.poll("email", "mail-1", 100);   // email sees everything
        System.out.println("email group polls " + mail.size() + " messages; asha's in order: " + mail.stream().filter(m -> m.key().equals("asha")).map(Message::value).toList()); // per-key order
        List<Message> b1 = b.poll("billing", "bill-1", 100);   // bill-1 processes its share
        System.out.println("bill-1 polls " + b1.size() + ", commits none, then crashes"); // no commit
        b.leave("billing", "bill-1");                          // rebalance
        System.out.println("after rebalance bill-2 owns " + b.assigned("billing", "bill-2").size() + " partitions and polls " + b.poll("billing", "bill-2", 100).size() + " messages (redelivery)"); // at-least-once
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("key ignored when partitioning", new KeyIgnored()); // 1
        mutants.put("groups share committed offsets", new SharedOffsets()); // 2
        mutants.put("no rebalance when a consumer leaves", new NoRebalanceOnLeave()); // 3
        mutants.put("every consumer gets every partition", new EveryoneGetsAll()); // 4
        mutants.put("auto-commit on poll", new AutoCommitOnPoll()); // 5
        mutants.put("late commit rewinds the offset", new CommitBackwards()); // 6
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
  publish asha:placed -> partition 2 offset 0
  publish divya:placed -> partition 1 offset 0
  publish asha:paid -> partition 2 offset 1
  publish priya:placed -> partition 0 offset 0
  publish asha:shipped -> partition 2 offset 2
assignments: billing bill-1 [orders-0, orders-2], bill-2 [orders-1], email mail-1 owns 3
email group polls 5 messages; asha's in order: [asha:placed, asha:paid, asha:shipped]
bill-1 polls 4, commits none, then crashes
after rebalance bill-2 owns 3 partitions and polls 5 messages (redelivery)
tests on the real design:
  pass  same key goes to one partition, in order
  pass  offsets start at 0 in each partition
  pass  every group receives every message
  pass  one group's commits do not move another group
  pass  inside a group each partition has exactly one owner
  pass  a joining consumer takes over partitions
  pass  a leaving consumer's partitions are reassigned
  pass  uncommitted messages are delivered again after a crash
  pass  committed messages are not delivered again
  pass  more consumers than partitions leaves some idle
  pass  poll returns at most max messages
  pass  a late, older commit never rewinds progress
  pass  commit beyond the end is rejected
  pass  4 producers x 500: nothing lost, per-key order kept
  14/14 passed
mutants (each must be killed by at least one test):
  key ignored when partitioning: killed by 2 test(s)
  groups share committed offsets: killed by 1 test(s)
  no rebalance when a consumer leaves: killed by 2 test(s)
  every consumer gets every partition: killed by 4 test(s)
  auto-commit on poll: killed by 1 test(s)
  late commit rewinds the offset: killed by 2 test(s)
```

## 8. Dry run of the demo
> **In one line:** keys choose partitions, the email group sees everything, and billing redelivers after a crash.
>
> **Picture:** five letters, three pigeonholes, two teams.

`hash(key) mod 3` (Java `String.hashCode`, floor mod): asha → 2, divya → 1, priya → 0.

| Publish | Partition | Offset |
|---|---|---|
| asha:placed | 2 | 0 |
| divya:placed | 1 | 0 |
| asha:paid | 2 | 1 |
| priya:placed | 0 | 0 |
| asha:shipped | 2 | 2 |

| Step | What happens | Result |
|---|---|---|
| assignments | billing: p0 → bill-1, p1 → bill-2, p2 → bill-1; email: mail-1 owns all | bill-1 [0, 2], bill-2 [1] |
| email poll | reads p0, p1, p2 from offset 0 | 5 messages; asha's three in order |
| bill-1 poll | p0 (1) + p2 (3) | 4 messages, no commit |
| bill-1 crashes | rebalance: bill-2 owns 0, 1, 2 | billing offsets still 0 everywhere |
| bill-2 poll | everything from offset 0 | 5 messages: bill-1's 4 are delivered again |

## 9. Extensibility: likely follow-ups
> **In one line:** retention, dead letters, replay and delivery guarantees build on offsets.
>
> **Picture:** extra services added to the post office.

| Follow-up | Change |
|---|---|
| retention (time or size) | delete old messages; keep offsets monotonic with a log start offset (practice set) |
| dead-letter queue | after N failed attempts, publish to `orders.DLQ` and commit (practice set) |
| replay / seek | reset a group's offset to an earlier position or timestamp (practice set) |
| push delivery | a dispatcher thread per consumer calling a callback, with acknowledgement |
| persistence | append each partition to a file; offsets as file positions; fsync policy |
| replication | leader and followers per partition; acknowledge after N copies |
| exactly-once | idempotent producer ids + transactional writes of output and offsets |

## 10. Concurrency
> **In one line:** producers race to append, consumers race to rebalance; the broker serialises both.
>
> **Picture:** one clerk stamping offsets, so no two letters get the same number.

- `publish` is `synchronized`, so offsets are unique and contiguous; the stress test (4 producers × 500) checks the total and each producer's sequence inside its partition.
- Real brokers lock per partition (or use a single writer thread per partition) so different partitions append in parallel.
- Rebalance replaces the whole assignment map under the lock, so a consumer never sees half a plan.
- A consumer that was slow during a rebalance may commit for a partition it no longer owns; real systems use a generation number to reject such commits (practice set idea).
- Consumer-side: process one partition on one thread to keep per-key order; parallelise across partitions.

## 11. Common mistakes
> **In one line:** messaging bugs that interviewers look for.
>
> **Picture:** two teams processing the same letter twice, or nobody processing it.

- Promising global ordering; only per-partition ordering is real.
- Partitioning randomly, losing per-key order.
- One offset shared by all groups.
- Not reassigning partitions when a consumer dies (orphaned partitions).
- Giving one partition to two members of the same group (duplicate work).
- Committing before processing (at-most-once by accident).
- Letting a late commit move the offset backwards.
- More consumers than partitions and expecting more throughput.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the post office's opening checklist.

- [ ] Same key → same partition, in order; null key round-robins.
- [ ] Offsets start at 0 per partition, contiguous.
- [ ] Each group gets everything; groups' offsets independent.
- [ ] Exactly one owner per partition inside a group; idle extras.
- [ ] Rebalance on join and leave.
- [ ] Poll from committed offset; `max` respected; poll does not commit.
- [ ] Commit monotonic, bounded; redelivery after crash.
- [ ] Concurrent producers: nothing lost, order per key kept.

## 13. Interview questions with answers
> **In one line:** message-queue questions.
>
> **Picture:** the interviewer drawing partitions as boxes.

1. **Why partitions?** They let many consumers read in parallel while keeping order inside each partition.
2. **How do you keep events for one user in order?** Use the user id as the key; all its events go to one partition.
3. **What is a consumer group?** Consumers sharing a topic's partitions; each partition has one owner in the group.
4. **How is pub-sub different from a queue here?** Different groups each get all messages; members of one group split them.
5. **What is an offset and who stores it?** A position in a partition; the broker stores the committed offset per group and partition.
6. **At-least-once vs at-most-once?** Commit after processing (may repeat) vs before (may lose).
7. **How do you handle duplicates with at-least-once?** Idempotent consumers: dedupe by message id or use upserts.
8. **What triggers a rebalance?** A consumer joining, leaving, crashing (missed heartbeats), or partitions being added.
9. **What if there are more consumers than partitions?** The extras are idle; add partitions to scale.
10. **Pull or push?** Pull gives back-pressure and replay; push gives lower latency but needs flow control.
11. **How would you implement retention?** Delete old segments by age or size; consumers behind the log start skip ahead.
12. **What is a dead-letter queue?** A topic for messages that keep failing, so they do not block the partition.
13. **How does exactly-once work in Kafka?** Idempotent producers plus transactions that commit outputs and offsets together.
14. **Why does adding partitions break key ordering?** `hash(key) mod N` changes when N changes, so a key can move partitions.

## 14. Scenario-based questions
> **In one line:** production situations with queues.
>
> **Picture:** an on-call dashboard showing consumer lag.

1. **"Order shipped was processed before order paid."** Events for one order used different keys or random partitioning.
2. **"After a deploy, emails were sent twice."** At-least-once redelivery; make the email consumer idempotent.
3. **"Some events were never processed after a crash."** Commit before processing.
4. **"Consumer lag keeps growing."** Add consumers up to the partition count, add partitions, or speed up processing.
5. **"One bad message blocks the partition."** Retry a few times, then dead-letter it.
6. **"We added a 7th consumer to 6 partitions and nothing improved."** More consumers than partitions.
7. **"A new analytics team needs last week's events."** New group with offsets reset to a timestamp; retention must cover it.
8. **"Rebalances happen every few minutes."** Consumers miss heartbeats because processing is slow; tune timeouts or process asynchronously.

## 15. Quick revision
> **In one line:** the message queue on one screen.
>
> **Picture:** pigeonholes with numbered letters and team bookmarks.

- Topic → partitions (append-only logs, offsets). Key → partition → order per key.
- Group: one owner per partition; rebalance on join/leave; extras idle.
- Poll from committed offset; process; commit (at-least-once); offsets per group, monotonic.
- Practice: [Day 17 practice problems](day-17-practice-problems.md).
