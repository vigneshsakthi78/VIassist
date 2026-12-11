# System Design Day 29: Design a distributed message queue (requirements, estimates for 200,000 messages/s, topics, partitions and ordering, the append-only log with segments and a sparse index measured on 1 million messages, retention and compaction, replication with in-sync replicas and acks measured in 6,000 simulated leader crashes, unclean leader election, consumer groups and offsets, delivery semantics measured through 20 crashes, rebalancing measured for range vs sticky assignment, the controller and metadata, failures)

**Goal:**
- Design a Kafka-like distributed message queue: producers append messages to **topics** split into **partitions**; brokers store each partition as an **append-only log**, replicate it, and let many **consumer groups** read it at their own pace.
- Understand the key ideas: ordering only inside a partition, sequential disk writes and sparse indexes, **acks and in-sync replicas** (what is lost when a leader dies), **offsets and commits** (at-most-once, at-least-once, exactly-once effects), and **rebalancing**.
- Size it and handle the follow-ups: ordering, hot partitions, delayed messages, dead-letter queues, multi-region.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 (21.0.13.1) on 6 Dec 2026 with fixed seeds, and the real outputs are pasted under it: the estimates; a partition log of 1,000,000 messages split into 64 MB segments with a sparse index (lookups, retention and compaction counted); a **simulation** of a leader and two followers with replication delays and a leader crash, 1,000 trials for each of 6 cases; and a consumer through 20 crashes with three commit orders, plus range vs sticky partition assignment.
- **No Kafka, RabbitMQ, Pulsar or ZooKeeper is used on this machine; nothing was installed.** Their designs (Kafka's ISR, high watermark, `acks`, `min.insync.replicas`, `unclean.leader.election.enable`, KRaft, cooperative rebalancing) are described from memory, as I know them, not re-read online today. The replication program is a **model** of those rules in milliseconds, not Kafka itself, and its numbers depend on the delays I chose.
- Builds on [Day 6](day-06-message-queues-event-driven.md) (queues and event-driven basics), [Day 24](day-24-distributed-key-value-store.md) (replication and quorums) and [Backend Day 25](../backend/day-25-kafka-in-depth.md) (Kafka from the user's side).

---

## 1. The problem
> **In one line:** let many services hand messages to each other through a durable, ordered, replicated log that can be read many times.
>
> **Picture:** a school's notice board in many copies: teachers pin notices in order; every class reads at its own speed and remembers which notice it got to; old notices are taken down after a week; each board has two photocopies in other rooms in case one burns.

- Producers shouldn't wait for consumers; consumers shouldn't lose messages if they're down for an hour.
- Several independent consumers (billing, search, analytics) read the **same** messages.
- Messages for the same key (an order, a user) must stay **in order**.

## 2. Key definitions
> **In one line:** the words of message-queue design.
>
> **Picture:** labels on the notice boards.

| Term | Meaning |
|---|---|
| Topic | a named stream of messages (`orders`) |
| Partition | one ordered log of a topic; a topic has many, spread over brokers |
| Offset | a message's position in its partition (0, 1, 2, ...) |
| Broker | a server that stores partitions and serves reads and writes |
| Segment | one file of a partition's log (e.g. up to 1 GB); old segments are deleted whole |
| Leader / follower | the replica that takes writes / replicas that copy it |
| ISR (in-sync replicas) | replicas that are caught up within a time limit |
| LEO / high watermark | a replica's log end / the offset all in-sync replicas have; consumers read only below it |
| `acks` | when the producer is told "done": `0` never waits, `1` leader wrote it, `all` every in-sync replica has it |
| `min.insync.replicas` | with `acks=all`, refuse writes if fewer replicas are in sync |
| Unclean leader election | letting an out-of-sync replica become leader (available, but loses data) |
| Consumer group | consumers sharing the work; each partition is read by one member |
| Committed offset | where a group will resume after a restart |
| Rebalance | moving partitions between group members when one joins or leaves |
| Compaction | keeping only the latest message per key |

## 3. Step 1: requirements
> **In one line:** durable, ordered per key, many readers, high throughput.
>
> **Picture:** the notice-board rules.

Functional:
- Produce messages (key, value, headers) to a topic; consume from a topic as part of a group; commit offsets; replay from an offset or a time.
- Ordering per partition (so per key); several consumer groups independently.
- Retention by time or size; compaction for "latest value per key" topics.

Non-functional:
- 200,000 messages/s, peaks 2–3x; 7-day retention; no acknowledged message lost when one broker dies.
- Produce latency of a few milliseconds; end-to-end in tens of milliseconds.
- Scale by adding brokers and partitions.

Out of scope (say so): per-message routing rules and priorities (RabbitMQ-style exchanges), exactly-once across external systems, cross-region replication details (mentioned in §13).

## 4. Step 2: estimates
> **In one line:** bandwidth and disk drive the size; partitions bound the parallelism.
>
> **Picture:** the back of the school office's notebook.

```java
public class QueueEstimates {                                                   // back-of-envelope numbers for a distributed message queue
    public static void main(String[] a) {
        long msgs = 200_000, bytes = 1_000; int rf = 3, days = 7;
        double in = msgs * bytes / 1e6;                                         // MB/s
        System.out.printf("ingest: %,d messages/s x %,d B = %.0f MB/s in; with replication factor %d the cluster writes %.0f MB/s%n", msgs, bytes, in, rf, in * rf);
        int consumerGroups = 4;
        System.out.printf("reads: %d consumer groups each read everything = %.0f MB/s out (+ %.0f MB/s follower fetches)%n", consumerGroups, in * consumerGroups, in * (rf - 1));
        double stored = in * 1e6 * 86_400 * days / 1e12;
        System.out.printf("retention %d days: %.0f TB of data, x%d replicas = %.0f TB on disk%n", days, stored, rf, stored * rf);
        double perBroker = 12 * 4.0 * 0.7;                                      // 12 disks x 4 TB, keep 30% free
        System.out.printf("brokers with 12 x 4 TB disks, 70%% full: %.1f TB each -> %.0f brokers for storage%n", perBroker, Math.ceil(stored * rf / perBroker));
        double partMBs = 10;                                                    // assumed safe throughput per partition
        System.out.printf("partitions: at ~%.0f MB/s per partition the topic needs >= %.0f partitions; consumers in one group can't exceed that number%n", partMBs, Math.ceil(in / partMBs));
        long batch = 64 * 1024;
        System.out.printf("batching: 64 KB producer batches = %,d messages each; %,.0f requests/s instead of %,d%n", batch / bytes, (double) msgs * bytes / batch, msgs);
    }
}
```

Real output (JDK 21):

```text
ingest: 200,000 messages/s x 1,000 B = 200 MB/s in; with replication factor 3 the cluster writes 600 MB/s
reads: 4 consumer groups each read everything = 800 MB/s out (+ 400 MB/s follower fetches)
retention 7 days: 121 TB of data, x3 replicas = 363 TB on disk
brokers with 12 x 4 TB disks, 70% full: 33.6 TB each -> 11 brokers for storage
partitions: at ~10 MB/s per partition the topic needs >= 20 partitions; consumers in one group can't exceed that number
batching: 64 KB producer batches = 65 messages each; 3,052 requests/s instead of 200,000
```

- **200 MB/s in** becomes 600 MB/s of disk writes with 3 replicas, and **800 MB/s out** for 4 consumer groups plus 400 MB/s of follower fetches: network is a first-class limit.
- **363 TB** on disk for 7 days: about **11 brokers** for storage alone (more for throughput and headroom).
- **Partitions:** at an assumed ~10 MB/s each, at least 20; and a group can't have more active consumers than partitions, so choose more (e.g. 60) for growth. Adding partitions later changes which partition a key maps to.
- **Batching** turns 200,000 requests/s into about 3,000: the biggest single throughput lever.

## 5. Step 3: the API
> **In one line:** produce, fetch, commit; plus admin calls.
>
> **Picture:** the board's three slots: pin, read, mark where you are.

```text
Produce(topic, partition?, key, value, headers, acks)      -> (partition, offset)   partition = hash(key) % partitions if not given
Fetch(topic, partition, offset, maxBytes)                   -> messages from offset (only below the high watermark)
CommitOffsets(group, {partition: offset})                   -> ok
JoinGroup / Heartbeat / LeaveGroup(group, member)           -> assignment of partitions
OffsetsForTimes(topic, partition, timestamp)                -> first offset at or after that time (for replay)
CreateTopic(name, partitions, replicationFactor, configs)   (admin)
```

- Consumers **pull** (fetch) at their own speed; the broker doesn't track per-message delivery, only the group's committed offsets.

## 6. Step 4: the data model
> **In one line:** each partition is a directory of segment files, each with a sparse index; offsets and metadata live in special topics.
>
> **Picture:** each notice board is a set of folders, one per week, with a contents page every few sheets.

| Structure | Where | Contents |
|---|---|---|
| Segment file | broker disk, `topic-partition/00000000000000447404.log` (named by base offset) | message batches appended in order |
| Offset index | next to each segment | sparse (offset → byte position), one entry per ~4 KB |
| Time index | next to each segment | (timestamp → offset), for replay by time |
| Committed offsets | an internal compacted topic | (group, topic, partition) → offset |
| Cluster metadata | a controller quorum (KRaft) or ZooKeeper, as I know Kafka | brokers, topics, partition leaders, ISR |

## 7. Step 5: the high-level design
> **In one line:** producers batch to partition leaders; followers fetch from leaders; consumers fetch from leaders and commit offsets; a controller tracks leaders and ISR.
>
> **Picture:** teachers pin notices on the main board of each subject; assistants copy them to other rooms; classes read and note their place; the head teacher decides which board is the main one.

```text
producers ──(batches, by hash(key) % P)──► partition leaders on brokers ──► segment files + indexes
                                               ▲   │
                         followers fetch ──────┘   └──► consumers in groups fetch from offset, commit offsets
controller quorum: brokers, topics, leaders, ISR; elects new leaders when a broker dies
```

- **Why it's fast:** appends are **sequential writes**; reads of recent data come from the OS page cache; data is sent from file to socket without copying through the application (`sendfile`, as I know Kafka does); everything is **batched** and compressed per batch.
- **Ordering:** only within a partition; same key → same partition → in order.

## 8. Deep dive: the log, segments and the index
> **In one line:** append to the newest segment, find any offset with two binary searches and a short scan, and delete or compact whole segments.
>
> **Picture:** the newest folder gets each new sheet; to find sheet 98,231 you pick the right folder by its first sheet number, then the contents page, then flip a few sheets.

```java
import java.util.*;

// A partition log as segments with a sparse offset index; lookups, size-based retention and key compaction, all counted.
public class LogIndex {
    static final class Segment { long base; List<Integer> sizes = new ArrayList<>(); long bytes; List<long[]> index = new ArrayList<>(); }  // index: {offset, byte position}
    public static void main(String[] a) {
        Random r = new Random(29); int n = 1_000_000; long segBytes = 64L << 20, indexEvery = 4_096;
        List<Segment> segs = new ArrayList<>(); Segment cur = null; long sinceIndex = indexEvery; int[] keys = new int[n];
        for (long off = 0; off < n; off++) {
            int size = 100 + r.nextInt(1_901);                                 // 100..2,000 bytes
            if (cur == null || cur.bytes + size > segBytes) { cur = new Segment(); cur.base = off; segs.add(cur); sinceIndex = indexEvery; }
            if (sinceIndex >= indexEvery) { cur.index.add(new long[]{off, cur.bytes}); sinceIndex = 0; }   // one index entry per ~4 KB of log
            cur.sizes.add(size); cur.bytes += size; sinceIndex += size;
            keys[(int) off] = r.nextInt(10_000);
        }
        long total = segs.stream().mapToLong(s -> s.bytes).sum(); long entries = segs.stream().mapToLong(s -> s.index.size()).sum();
        System.out.printf("log: %,d messages, %,d bytes in %d segments of up to 64 MB; sparse index: %,d entries (%,d KB at 8+4 bytes each)%n", n, total, segs.size(), entries, entries * 12 / 1024);
        long steps = 0, scanned = 0, naive = 0; int lookups = 10_000;
        for (int i = 0; i < lookups; i++) {
            long target = r.nextInt(n);
            int lo = 0, hi = segs.size() - 1;                                   // 1. which segment: last base <= target
            while (lo < hi) { int mid = (lo + hi + 1) >>> 1; steps++; if (segs.get(mid).base <= target) lo = mid; else hi = mid - 1; }
            Segment s = segs.get(lo); List<long[]> idx = s.index;
            int l2 = 0, h2 = idx.size() - 1;                                    // 2. which index entry: last offset <= target
            while (l2 < h2) { int mid = (l2 + h2 + 1) >>> 1; steps++; if (idx.get(mid)[0] <= target) l2 = mid; else h2 = mid - 1; }
            scanned += target - idx.get(l2)[0] + 1;                             // 3. read forward from that byte position
            naive += target + 1;                                                // without an index: read from the start
        }
        System.out.printf("%,d random lookups by offset: %.1f binary-search steps + %.1f messages read on average (naive scan: %,.0f messages)%n", lookups, (double) steps / lookups, (double) scanned / lookups, (double) naive / lookups);

        long keep = 512L << 20; long size = total; int dropped = 0;
        while (size - segs.get(dropped).bytes >= keep) { size -= segs.get(dropped).bytes; dropped++; }
        long logStart = segs.get(dropped).base;
        System.out.printf("retention 512 MB: delete the oldest %d whole segments while at least 512 MB would remain; the log now starts at offset %,d (%,d bytes kept)%n", dropped, logStart, size);
        long lagging = 100_000;
        System.out.printf("a consumer whose committed offset is %,d asks for it: offset out of range -> reset to earliest (%,d) and %,d messages are gone for it%n", lagging, logStart, logStart - lagging);

        Map<Integer, Long> latest = new HashMap<>(); for (int off = 0; off < n; off++) latest.put(keys[off], (long) off);
        long keptBytes = 0; int idx = 0;
        for (Segment s : segs) for (int sz : s.sizes) { if (latest.get(keys[idx]) == idx) keptBytes += sz; idx++; }
        System.out.printf("compaction (10,000 keys): %,d messages -> %,d (the latest per key), %,d bytes -> %,d; offsets keep their numbers, with gaps%n", n, latest.size(), total, keptBytes);
    }
}
```

Real output (JDK 21):

```text
log: 1,000,000 messages, 1,049,900,831 bytes in 16 segments of up to 64 MB; sparse index: 220,300 entries (2,581 KB at 8+4 bytes each)
10,000 random lookups by offset: 17.8 binary-search steps + 2.9 messages read on average (naive scan: 497,372 messages)
retention 512 MB: delete the oldest 7 whole segments while at least 512 MB would remain; the log now starts at offset 447,404 (580,142,051 bytes kept)
a consumer whose committed offset is 100,000 asks for it: offset out of range -> reset to earliest (447,404) and 347,404 messages are gone for it
compaction (10,000 keys): 1,000,000 messages -> 10,000 (the latest per key), 1,049,900,831 bytes -> 10,500,437; offsets keep their numbers, with gaps
```

What it shows:
- 1,000,000 messages (about 1 GB) became **16 segments**; the sparse index has **220,300 entries (about 2.6 MB)**: small enough to keep in memory.
- A lookup by offset took about **18 binary-search steps plus about 3 messages read**, instead of reading half a million messages from the start.
- **Retention** deletes whole old segments: deleting a file is cheap, so retention costs almost nothing. With a 512 MB limit, 7 segments went and the log now starts at offset **447,404**.
- A consumer that fell behind past that point gets "offset out of range" and (with `auto.offset.reset=earliest`) jumps forward: **347,404 messages it never saw**. Alert on consumer lag before retention removes data.
- **Compaction** kept the **latest message per key**: 1,000,000 messages → **10,000**, about 1 GB → 10.5 MB. Offsets keep their numbers, with gaps. Used for "current state" topics (user profiles, committed offsets themselves); a message with a null value (a **tombstone**) deletes a key.

## 9. Deep dive: replication, acks and in-sync replicas
> **In one line:** the producer is only safe with `acks=all`, at least 2 in-sync replicas, and no unclean elections; each relaxation trades data for latency or availability.
>
> **Picture:** a notice counts as "pinned" when the main board and the up-to-date copies have it; a copy that's a week behind isn't allowed to become the main board, unless you'd rather have a wrong board than none.

```java
import java.util.*;

// Leader + 2 followers, one message per ms. Followers copy with a delay; the high watermark is the slowest in-sync replica.
// The leader crashes at a random time; we count acknowledged messages the new leader doesn't have.
public class Replication {
    record Result(long acked, long lost, boolean unavailable, long p50, long p99, long rejected) {}
    static Result trial(Random r, boolean acksAll, int minIsr, boolean slowF2, boolean f1DiesToo, boolean unclean, boolean f1DownFromStart) {
        int T = 2_000, lagMax = 100; long crash = 500 + r.nextInt(1_000);
        long[][] arrive = new long[2][T + 1];                                   // arrive[f][k] = when follower f has message k (in order)
        for (int f = 0; f < 2; f++) { long prev = 0; for (int k = 1; k <= T; k++) { long d = (f == 1 && slowF2) ? 300 + r.nextInt(50) : r.nextInt(11); prev = Math.max(prev, k + d); arrive[f][k] = (f == 0 && f1DownFromStart) ? Long.MAX_VALUE : prev; } }
        int[] leo = new int[2]; List<Long> latency = new ArrayList<>(); long acked = 0, rejected = 0; boolean[] isr = {true, true};
        long[] ackTime = new long[T + 1]; Arrays.fill(ackTime, Long.MAX_VALUE);
        int hwAcked = 0;
        for (long t = 1; t <= crash; t++) {
            int sent = (int) Math.min(t, T);
            for (int f = 0; f < 2; f++) { while (leo[f] < sent && arrive[f][leo[f] + 1] <= t) leo[f]++; isr[f] = leo[f] >= sent - lagMax; }
            int inIsr = 1 + (isr[0] ? 1 : 0) + (isr[1] ? 1 : 0);
            int hw = sent; for (int f = 0; f < 2; f++) if (isr[f]) hw = Math.min(hw, leo[f]);
            if (!acksAll) { ackTime[sent] = t; }
            else {
                if (inIsr < minIsr) { for (int k = hwAcked + 1; k <= sent; k++) if (ackTime[k] == Long.MAX_VALUE) { ackTime[k] = -1; rejected++; } hwAcked = sent; }   // too few in-sync copies: every waiting write fails
                else { for (int k = hwAcked + 1; k <= hw; k++) if (ackTime[k] == Long.MAX_VALUE) ackTime[k] = t; hwAcked = Math.max(hwAcked, hw); }
            }
        }
        for (int k = 1; k <= Math.min(crash, T); k++) if (ackTime[k] > 0 && ackTime[k] <= crash) { acked++; latency.add(ackTime[k] - k); }
        int newLeo = -1;                                                        // pick the new leader
        for (int f = 0; f < 2; f++) { if (f == 0 && (f1DiesToo || f1DownFromStart)) continue; if (isr[f] || unclean) newLeo = Math.max(newLeo, leo[f]); }
        if (newLeo < 0) return new Result(acked, 0, true, pct(latency, 50), pct(latency, 99), rejected);
        long lost = 0; for (int k = newLeo + 1; k <= Math.min(crash, T); k++) if (ackTime[k] > 0 && ackTime[k] <= crash) lost++;
        return new Result(acked, lost, false, pct(latency, 50), pct(latency, 99), rejected);
    }
    static long pct(List<Long> l, int p) { if (l.isEmpty()) return 0; Collections.sort(l); return l.get(Math.min(l.size() - 1, (int) Math.ceil(p / 100.0 * l.size()) - 1)); }

    public static void main(String[] a) {
        Object[][] cases = {
            {"1. acks=1, healthy followers", false, 1, false, false, false, false},
            {"2. acks=all, healthy followers", true, 2, false, false, false, false},
            {"3. acks=all, leader + F1 die together, F2 slow, clean", true, 2, true, true, false, false},
            {"4. acks=all, leader + F1 die together, F2 slow, UNCLEAN", true, 2, true, true, true, false},
            {"5. F1 down all along, F2 slow, acks=all minISR=2", true, 2, true, false, false, true},
            {"6. F1 down all along, F2 slow, acks=all minISR=1, UNCLEAN", true, 1, true, false, true, true},
        };
        System.out.println("1,000 trials each; one message per ms; crash at a random time between 500 and 1,500 ms");
        System.out.printf("%-58s %10s %12s %12s %11s %12s%n", "case", "acked", "acked+lost", "unavailable", "ack ms p50/p99", "rejected");
        for (Object[] c : cases) {
            Random r = new Random(2929); long acked = 0, lost = 0, unav = 0, rej = 0; List<Long> p50 = new ArrayList<>(), p99 = new ArrayList<>();
            for (int i = 0; i < 1_000; i++) {
                Result x = trial(r, (Boolean) c[1], (Integer) c[2], (Boolean) c[3], (Boolean) c[4], (Boolean) c[5], (Boolean) c[6]);
                acked += x.acked(); lost += x.lost(); if (x.unavailable()) unav++; rej += x.rejected(); p50.add(x.p50()); p99.add(x.p99());
            }
            System.out.printf("%-58s %,10d %,12d %12s %6d/%-4d %,12d%n", c[0], acked, lost, unav + "/1000", median(p50), median(p99), rej);
        }
    }
    static long median(List<Long> l) { Collections.sort(l); return l.get(l.size() / 2); }
}
```

Real output (JDK 21):

```text
1,000 trials each; one message per ms; crash at a random time between 500 and 1,500 ms
case                                                            acked   acked+lost  unavailable ack ms p50/p99     rejected
1. acks=1, healthy followers                                  999,811        6,203       0/1000      0/0               0
2. acks=all, healthy followers                                991,642            0       0/1000      8/10              0
3. acks=all, leader + F1 die together, F2 slow, clean         992,639            0    1000/1000      8/91              0
4. acks=all, leader + F1 die together, F2 slow, UNCLEAN       992,639      334,236       0/1000      8/91              0
5. F1 down all along, F2 slow, acks=all minISR=2                    0            0    1000/1000      0/0         999,811
6. F1 down all along, F2 slow, acks=all minISR=1, UNCLEAN     999,811      341,408       0/1000      0/91              0
```

What it shows (a model with followers 0–10 ms behind, or a slow one 300+ ms behind, and an in-sync limit of 100 ms):
1. **`acks=1`:** the leader acknowledges at once (0 ms), but when it crashes, the messages followers hadn't copied yet are gone: **6,203 acknowledged messages lost** over 1,000 crashes.
2. **`acks=all`:** acknowledged after both followers have it (p50 8 ms, p99 10 ms here): **0 lost**.
3. **Leader and F1 die together while F2 is far behind (out of sync):** with clean elections the partition is **unavailable** (no in-sync replica left) but nothing acknowledged is lost.
4. **The same with unclean election:** F2 becomes leader and **334,236 acknowledged messages are lost**. Available, but wrong.
5. **F1 down all along, F2 slow, `min.insync.replicas=2`:** the in-sync set is just the leader, so writes are **refused** (999,811 rejected): the producer knows, and nothing is falsely acknowledged.
6. **The same with `min.insync.replicas=1` and unclean election:** everything is acknowledged by the leader alone and **341,408 acknowledged messages are lost** after the crash.
- The safe default for important data, as I know it: replication factor 3, `acks=all`, `min.insync.replicas=2`, unclean election off. You survive one broker down and refuse writes rather than lie when two are down.
- The **high watermark** also protects consumers: they only read what all in-sync replicas have, so they never see a message that a new leader won't have.
- Spread replicas across **racks/zones** so "leader and F1 die together" is rarer.

## 10. Deep dive: consumer groups, offsets and delivery semantics
> **In one line:** commit after processing and make processing idempotent; or store results and offsets together for exactly-once effects.
>
> **Picture:** a class marks "read up to notice 40" in its notebook: marking before reading can skip notices after a fire drill; marking after can make them read some twice.

```java
import java.util.*;

// 1. Delivery semantics: when the consumer commits, measured through 20 crashes.
// 2. Rebalancing: which partitions change owner when a member joins or leaves.
public class ConsumerGroups {
    static int[] consume(String mode, int n, int batch, long seed) {           // returns how many times each offset was processed
        Random r = new Random(seed); int[] times = new int[n]; long committed = 0;
        TreeSet<Integer> crashAt = new TreeSet<>(); while (crashAt.size() < 20) crashAt.add(r.nextInt(n));   // crash just before processing these offsets
        Set<Integer> done = new HashSet<>(); long storedOffset = 0;              // for "atomic": results and offset saved in one transaction
        long pos = 0;
        while (pos < n) {
            long end = Math.min(n, pos + batch);
            if (mode.equals("commit-before")) committed = end;                  // at-most-once: commit, then process
            boolean crashed = false; List<Integer> pending = new ArrayList<>();
            for (long o = pos; o < end; o++) {
                if (crashAt.remove((int) o)) { crashed = true; break; }
                if (mode.equals("atomic")) pending.add((int) o); else times[(int) o]++;
            }
            if (mode.equals("atomic") && !crashed) { for (int o : pending) times[o]++; storedOffset = end; }   // the batch's results and the offset commit together
            if (crashed) { pos = mode.equals("atomic") ? storedOffset : committed; continue; }                 // restart from the last commit
            if (mode.equals("commit-after")) committed = end;                   // at-least-once: process, then commit
            pos = end;
        }
        return times;
    }
    static Map<Integer, String> range(List<String> members, int parts) {
        Map<Integer, String> m = new TreeMap<>(); int per = parts / members.size(), extra = parts % members.size(), p = 0;
        for (int i = 0; i < members.size(); i++) for (int k = 0; k < per + (i < extra ? 1 : 0); k++) m.put(p++, members.get(i));
        return m;
    }
    static Map<Integer, String> sticky(Map<Integer, String> old, List<String> members, int parts) {
        Map<Integer, String> m = new TreeMap<>(); Map<String, List<Integer>> owns = new TreeMap<>();
        for (String s : members) owns.put(s, new ArrayList<>());
        List<Integer> free = new ArrayList<>();
        for (int p = 0; p < parts; p++) { String o = old.get(p); if (o != null && owns.containsKey(o)) owns.get(o).add(p); else free.add(p); }
        int per = parts / members.size(), extra = parts % members.size();
        List<String> order = new ArrayList<>(owns.keySet());
        for (String s : order) { int cap = per + (order.indexOf(s) < extra ? 1 : 0); List<Integer> l = owns.get(s); while (l.size() > cap) free.add(l.remove(l.size() - 1)); }
        Collections.sort(free);
        for (String s : order) { int cap = per + (order.indexOf(s) < extra ? 1 : 0); List<Integer> l = owns.get(s); while (l.size() < cap) l.add(free.remove(0)); }
        owns.forEach((s, l) -> l.forEach(p -> m.put(p, s)));
        return m;
    }
    static int moved(Map<Integer, String> a, Map<Integer, String> b) { int c = 0; for (var e : b.entrySet()) if (!e.getValue().equals(a.get(e.getKey()))) c++; return c; }
    static String show(Map<Integer, String> m) { Map<String, List<Integer>> g = new TreeMap<>(); m.forEach((p, s) -> g.computeIfAbsent(s, k -> new ArrayList<>()).add(p)); return g.toString(); }

    public static void main(String[] a) {
        int n = 10_000;
        System.out.printf("one partition, %,d messages, batches of 100, 20 crashes at the same offsets in every mode:%n", n);
        for (String mode : new String[]{"commit-before", "commit-after", "atomic"}) {
            int[] t = consume(mode, n, 100, 29); int lost = 0, dup = 0;
            for (int x : t) { if (x == 0) lost++; if (x > 1) dup += x - 1; }
            System.out.printf("  %-14s: %,5d messages never processed, %,5d extra (duplicate) processings%n", mode, lost, dup);
        }
        int parts = 12;
        List<String> three = List.of("c1", "c2", "c3"), four = List.of("c1", "c2", "c3", "c4");
        Map<Integer, String> r3 = range(three, parts), r4 = range(four, parts), s4 = sticky(r3, four, parts), back = sticky(s4, three, parts);
        System.out.printf("%d partitions, 3 consumers: %s%n", parts, show(r3));
        System.out.printf("c4 joins, range assignment : %s -> %d partitions change owner (eager: all 12 stop while it happens)%n", show(r4), moved(r3, r4));
        System.out.printf("c4 joins, sticky assignment: %s -> %d partitions change owner (cooperative: only those stop)%n", show(s4), moved(r3, s4));
        System.out.printf("c4 leaves again, sticky    : %s -> %d partitions change owner%n", show(back), moved(s4, back));
    }
}
```

Real output (JDK 21):

```text
one partition, 10,000 messages, batches of 100, 20 crashes at the same offsets in every mode:
  commit-before :   935 messages never processed,     0 extra (duplicate) processings
  commit-after  :     0 messages never processed, 1,065 extra (duplicate) processings
  atomic        :     0 messages never processed,     0 extra (duplicate) processings
12 partitions, 3 consumers: {c1=[0, 1, 2, 3], c2=[4, 5, 6, 7], c3=[8, 9, 10, 11]}
c4 joins, range assignment : {c1=[0, 1, 2], c2=[3, 4, 5], c3=[6, 7, 8], c4=[9, 10, 11]} -> 6 partitions change owner (eager: all 12 stop while it happens)
c4 joins, sticky assignment: {c1=[0, 1, 2], c2=[4, 5, 6], c3=[8, 9, 10], c4=[3, 7, 11]} -> 3 partitions change owner (cooperative: only those stop)
c4 leaves again, sticky    : {c1=[0, 1, 2, 3], c2=[4, 5, 6, 7], c3=[8, 9, 10, 11]} -> 3 partitions change owner
```

What it shows:
- **Commit before processing (at-most-once):** after 20 crashes, **935 messages were never processed**.
- **Commit after processing (at-least-once):** **0 lost but 1,065 duplicate processings**: everything since the last commit is redone.
- **Results and offsets saved together (atomic):** **0 lost, 0 duplicates**: an exactly-once *effect*. This works when the results go to a database you control (store the offset in the same transaction), or Kafka-to-Kafka with transactions, as I know Kafka supports. Otherwise, make the consumer **idempotent** (dedupe by a message id, [Backend Day 20](../backend/day-20-microservices-messaging.md)).
- **Rebalancing:** when a 4th consumer joined 12 partitions, **range** assignment moved **6** partitions and the classic **eager** protocol stops all 12 during the move; **sticky** assignment moved **3** (one from each), and the **cooperative** protocol only pauses those, as I know Kafka's. When c4 left, sticky moved just its 3 back.
- **Lag** (log end − committed offset) per partition is the key health metric; add consumers (up to the partition count) when it grows.

## 11. Deep dive: the controller and metadata
> **In one line:** one controller (elected from a small quorum) owns the cluster's metadata and picks partition leaders.
>
> **Picture:** the head teacher's office keeps the list of which board is the main one for each subject.

- The controller tracks brokers (by heartbeats/sessions), topics, partition leaders and ISR. When a broker dies, it picks new leaders from the ISR and tells everyone.
- Kafka used ZooKeeper for this and now uses **KRaft**, a Raft quorum of controller nodes storing metadata as a log, as I know it.
- Clients cache metadata (which broker leads which partition) and refresh it on "not leader" errors.
- **Leader balance:** spread leaders evenly so no broker takes all the writes; move partitions with a reassignment tool when adding brokers (data copying takes time and bandwidth).

## 12. Deep dive: features interviewers add
> **In one line:** ordering, retries, delays and dead letters are built on top of the log.
>
> **Picture:** extra trays next to the notice board.

- **Hot partitions:** one key with huge traffic overloads one partition; add a suffix to spread it (`key#0..7`) and accept losing strict order for that key, or give it its own topic.
- **Retries and dead-letter queues:** a message that keeps failing is moved to a retry topic (with a delay) and then a **DLQ** after N attempts, so it doesn't block the partition.
- **Delayed messages:** topics per delay (1 min, 10 min) consumed when due, or a timer service; a log doesn't natively deliver "at time T".
- **Priority:** separate topics per priority with more consumers on the high one.
- **Idempotent producer:** a producer id and sequence numbers per partition let the broker drop duplicates from producer retries, as I know Kafka does.
- **Queue vs log:** RabbitMQ-style queues delete messages after acknowledgment and route flexibly; logs keep them for replay and many readers.

## 13. Deep dive: multi-region
> **In one line:** keep each region's cluster local and copy topics between regions asynchronously.
>
> **Picture:** each school building has its own boards; a messenger copies important notices between buildings every few minutes.

- Synchronous replication across regions makes every write wait for the slowest link; most systems replicate **asynchronously** (MirrorMaker 2, Confluent Replicator, as I know them), accepting some loss on a region failure.
- Offsets differ between clusters; failover needs offset translation or replay by time.
- Active-active producers in two regions need topic naming (`us.orders`, `eu.orders`) to avoid loops.

## 14. Failures
> **In one line:** replicate, keep acks honest, and watch lag.
>
> **Picture:** the fire-drill plan for the boards.

| Failure | What happens |
|---|---|
| A broker dies | the controller elects new leaders from the ISR; producers and consumers refresh metadata and retry |
| A follower is slow | it drops out of the ISR; with `min.insync.replicas=2` and RF 3 writes continue |
| Two of three replicas die | `acks=all` writes are refused (clean) or data is lost (unclean); choose per topic |
| A consumer crashes | the group rebalances; its partitions resume from the committed offsets (duplicates possible) |
| A consumer falls behind past retention | data is gone for it; alert on lag in time, not just messages |
| A poison message | retry topic, then a dead-letter topic |
| Disk full | the broker stops accepting writes for its partitions; monitor and set retention by size too |
| Controller dies | another quorum member takes over; metadata changes pause briefly |

## 15. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the notice-board machine.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `(lo + hi + 1) >>> 1` | the midpoint with an unsigned shift (no overflow), rounded up so "last ≤ target" loops end | `(lo + hi + 1) / 2` | O(1) |
| binary search for "last base ≤ target" | halves the range each step | `Collections.binarySearch` plus fixing the insertion point | O(log n) |
| `TreeSet<Integer>` for crash points | a red-black tree; `remove(x)` returns whether it was there | a `HashSet` (no order needed here) | O(log n) |
| `Math.max(prev, k + d)` for arrivals | keeps arrival times in order, because a follower copies the log in order | - | O(1) |
| `Arrays.fill(ackTime, Long.MAX_VALUE)` | marks "not acknowledged yet" | a loop | O(n) |
| `Collections.sort` + index for percentiles | sorts the latencies, then picks the value at ⌈p × n⌉ | a histogram | O(n log n) |
| `TreeMap` for assignments | sorted by partition number for printing and comparing | `HashMap` + sort | O(log n) |

## 16. Common mistakes
> **In one line:** the ways queue designs lose or duplicate data.
>
> **Picture:** the notice board's list of lost notices.

1. Promising global ordering; it's only per partition.
2. `acks=1` (or 0) for data you can't lose.
3. Replication factor 3 but `min.insync.replicas=1`: effectively one copy when it matters.
4. Unclean leader election on for important topics.
5. Committing offsets before processing (silent loss) or auto-commit on a timer with slow processing.
6. Non-idempotent consumers with at-least-once delivery.
7. Too few partitions to scale consumers, or adding partitions and breaking key → partition order.
8. No lag alerting until retention deletes unread data.
9. One poison message blocking a partition forever (no retry/DLQ).
10. Replicas in the same rack or zone.

## 17. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the notice boards.

- Throughput in and out, message size, retention, replication factor, number of partitions?
- Keys and ordering needs; hot keys?
- `acks`, `min.insync.replicas`, unclean election per topic; replicas across zones?
- Commit strategy, idempotent consumers or atomic offset storage?
- Rebalancing protocol, consumer count vs partitions, lag alerts?
- Retries, DLQ, delayed delivery, compaction topics?
- Controller/metadata HA; multi-region replication?

## 18. Interview questions with answers
> **In one line:** short answers for the message-queue round.
>
> **Picture:** the whiteboard round.

1. **How does it guarantee ordering?** Only within a partition; same key → same partition; one consumer per partition in a group.
2. **Why is it fast?** Sequential appends, page cache reads, zero-copy sends, batching and compression.
3. **How do you find a message by offset?** Pick the segment by base offset, binary-search its sparse index, scan a few KB.
4. **What do `acks=1` and `acks=all` mean?** Acknowledged after the leader wrote it / after all in-sync replicas have it; only `all` survives a leader crash.
5. **What is the ISR and the high watermark?** Replicas caught up within a time limit / the offset they all have; consumers read below it.
6. **What is unclean leader election?** Electing an out-of-sync replica: available but loses acknowledged data.
7. **At-least-once vs at-most-once vs exactly-once?** Commit after / before processing; exactly-once effects need idempotency or atomic storage of results and offsets.
8. **How do consumer groups scale?** Partitions are divided among members; more members than partitions sit idle.
9. **What happens on a rebalance?** Partitions move; eager protocols pause all, cooperative/sticky move only some.
10. **How is old data removed?** Whole segments by time or size; compaction keeps the latest per key.
11. **How do you handle a poison message?** Retry topic with backoff, then DLQ, with alerts.
12. **Queue (RabbitMQ) or log (Kafka)?** Queue for task distribution with flexible routing and per-message acks; log for high throughput, replay and many readers.

## 19. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the notice board's incident log.

1. **After a broker crash, some confirmed orders were missing.** Producers used `acks=1`; use `acks=all` with `min.insync.replicas=2`.
2. **Two brokers failed and the topic accepted writes that later vanished.** Unclean election was on; turn it off for that topic.
3. **Each deploy causes duplicate emails.** At-least-once delivery with a restart; dedupe by message id in the email consumer.
4. **A consumer group lost a day of events.** It was behind longer than retention; alert on lag in time; increase retention or consumers.
5. **Adding consumers didn't increase throughput.** There were fewer partitions than consumers; add partitions (and plan key ordering).
6. **One partition is always behind.** A hot key; split the key or give it its own topic.
7. **Processing stalls on one message.** A poison message retried forever; move it to a DLQ after N attempts.
8. **Every deploy pauses all consumers for seconds.** Eager rebalancing; use cooperative-sticky assignment and static membership.

## 20. Practice tasks
> **In one line:** the 12-problem set is [day-29-practice-problems.md](day-29-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A (estimates), Part B (designs with model answers) and Part C (Java: key-to-partition mapping and what adding partitions does, offset lookup with segments and a sparse index, high watermark and ISR over time, consumer lag and catch-up time, range vs round-robin vs sticky assignment, retry topics and a dead-letter queue).

## 21. Quick revision
> **In one line:** the message queue on one card.
>
> **Picture:** the sticky note on the head teacher's door.

- Topics → partitions → append-only logs of segments with sparse indexes; order per partition; key → partition.
- RF 3, `acks=all`, `min.insync.replicas=2`, no unclean election; consumers read below the high watermark.
- Consumer groups: one member per partition; commit after processing; idempotent or atomic for exactly-once effects.
- Retention deletes whole segments; compaction keeps the latest per key; alert on lag.
- Sticky/cooperative rebalancing; retry topics and DLQs; controller quorum for metadata.
