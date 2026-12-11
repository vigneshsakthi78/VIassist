# System Design Day 4: Databases at scale (replication: leader-follower, multi-leader, leaderless; sync, async and semi-sync; replication lag and read-your-writes; failover, split brain and fencing; read replicas; partitioning by range, hash and directory; choosing a shard key; hot shards; cross-shard queries and transactions; resharding; consistent hashing built in Java; Snowflake IDs)

**Goal:**
- Explain how databases copy data to other machines (replication) and what each style costs: lag, lost writes on failover, conflicts.
- Handle replication lag in the application: read-your-writes, monotonic reads.
- Split data across machines (partitioning or sharding) by range, hash or a lookup directory, and choose a shard key that spreads load and keeps queries on one shard.
- Build consistent hashing with virtual nodes and measure how little data moves when a server is added.
- Generate unique, time-sortable IDs without a central counter.

**How this was verified, honestly:**
- No database cluster is installed on this machine and nothing was downloaded. Replication, failover, partitioning, consistent hashing and ID generation are **simulated in plain Java** and run with JDK 21; every program's real output is pasted under it, and simulations use fixed seeds.
- Product facts were read from public documentation on 4 Dec 2026: the MySQL 8.4 Reference Manual, "Semisynchronous Replication" (replication is asynchronous by default; semi-sync makes the source wait until at least one replica, configurable and 1 by default, has received and logged the transaction; on timeout the source falls back to asynchronous), and Apache Cassandra's default `cassandra.yaml` (`num_tokens: 16` virtual nodes per server). Redis Cluster's 16,384 hash slots and Twitter's Snowflake ID layout are from their public specifications and announcement.

---

## 1. Simple explanation
> **In one line:** to survive failures and serve more reads you **copy** the data to several machines (replication); to store more data and take more writes than one machine can, you **split** it across machines (partitioning, also called sharding); most large systems do both.
>
> **Picture:** a library chain: every branch keeps copies of the popular books (replication), and the full archive is split by subject across several buildings (partitioning).

On Day 2, scaling the web tier was easy because the servers kept no data. The database is the opposite: it *is* the data. You can't just start ten copies and send each request anywhere, because a write to one copy must reach the others, and a question about one customer must reach the machine that has that customer.

- **Replication** keeps the same data on several machines. It gives you **availability** (if one dies, another has the data), **read capacity** (spread reads over copies) and **lower latency** (a copy near users). It doesn't help with write volume or total size, since every copy stores everything and applies every write.
- **Partitioning (sharding)** gives each machine a different slice of the data. It gives you **write capacity** and **storage** that grow with the number of machines. It costs you easy queries and transactions across slices.

## 2. Key definitions
> **In one line:** the vocabulary of replicated and partitioned databases.
>
> **Picture:** the legend on a map, read before you follow the roads.

| Term | Meaning in plain words |
|---|---|
| Leader (primary, source, master) | The copy that accepts writes. |
| Follower (replica, standby, secondary) | A copy that receives the leader's changes; can serve reads. |
| Synchronous replication | The leader waits for a follower to confirm before telling the client "committed". |
| Asynchronous replication | The leader confirms immediately and sends changes to followers afterwards. |
| Semi-synchronous | The leader waits for at least one follower to *receive* the change (not apply it). |
| Replication lag | How far behind the leader a follower is (seconds or transactions). |
| Failover | Promoting a follower to leader when the leader dies. |
| Split brain | Two machines both believe they are the leader and both accept writes. |
| Fencing | Making sure an old leader can no longer write (a token, revoking access, powering it off). |
| Partition / shard | One slice of the data, stored on its own machine (or set of machines). |
| Shard key (partition key) | The field that decides which shard a row goes to. |
| Hot shard (hot spot) | A shard that gets far more traffic than the others. |
| Rebalancing (resharding) | Moving data when shards are added or removed. |
| Consistent hashing | A way to assign keys to servers so that adding or removing a server moves only a small fraction of keys. |
| Scatter-gather | Sending a query to every shard and merging the answers. |
| Quorum | Requiring a minimum number of replicas (for example 2 of 3) to agree on a read or write. |

## 3. Replication styles
> **In one line:** single-leader is simple and the default; multi-leader allows writes in several places but must resolve conflicts; leaderless lets clients write to several replicas and uses quorums.
>
> **Picture:** one editor approving every change to a document (single leader), several regional editors who must reconcile their edits (multi-leader), or a committee where any three of five signatures make a change valid (leaderless).

| Style | How writes work | Gains | Costs | Examples |
|---|---|---|---|---|
| Single-leader | All writes go to one leader; followers copy its log | Simple; no write conflicts; strong consistency on the leader | Leader is the write bottleneck; failover needed when it dies | PostgreSQL, MySQL, most relational databases; MongoDB replica sets |
| Multi-leader | Each region (or device) has a leader; leaders exchange changes | Local writes in every region; survives a region cut-off | **Conflicts** when two leaders change the same data; complex | Multi-region setups, collaborative editors, offline-first apps |
| Leaderless | Clients (or a coordinator) write to several replicas; reads ask several and take the newest | No failover; tolerates slow or dead replicas | Quorum tuning, read repair, eventual consistency subtleties | Cassandra, DynamoDB-style stores, Riak |

**How followers copy the leader:** the leader writes every change to a log (PostgreSQL's write-ahead log, MySQL's binary log); followers stream the log and apply it in order. A new follower starts from a snapshot and then replays the log from the snapshot's position.

**Conflicts in multi-leader setups** are resolved by rules such as last-write-wins (by timestamp: simple, but silently drops one write), merging (union of sets, counters that add), application logic, or data types designed to merge (CRDTs, Day 5). The easiest conflict is the one you avoid: route all writes for one user to the same leader ("home region").

## 4. Synchronous, asynchronous and semi-synchronous replication
> **In one line:** synchronous replication never loses a confirmed write but makes every write wait for a follower; asynchronous is fast but can lose the last writes when the leader dies; semi-synchronous waits only for one follower to receive the change.
>
> **Picture:** posting a letter and waiting for the recipient to phone back (sync), dropping it in the box and walking away (async), or waiting only for the post office's receipt (semi-sync).

MySQL replicates **asynchronously by default**. Its semi-synchronous mode makes the source wait until at least one replica (configurable, 1 by default) has received and logged the transaction before committing it; if no replica answers within a timeout, the source **falls back to asynchronous** until a replica catches up. That fallback matters: during the fallback, the "no lost writes" guarantee is gone.

The simulation: a leader receives one write every 10 ms. A follower applies changes 35 ms after they happen (its lag). The leader dies at t = 1,000 ms and the follower is promoted.

```java
public class FailoverLoss {                                                     // how many confirmed writes a failover loses
    static String run(String mode, long lagMs) {                                // async, semi-sync or sync
        long crash = 1_000;                                                     // the leader dies here
        int confirmed = 0, lost = 0; long maxWriteLatency = 0;                  // results
        for (long t = 0; t < crash; t += 10) {                                  // one write every 10 ms
            long received = t + (mode.equals("async") ? lagMs : 2);             // async: the lagging follower gets it late; otherwise the leader waits for it (2 ms network)
            long applied = t + lagMs;                                           // the follower applies it lagMs after it happened
            long ackAt = switch (mode) {                                        // when the client hears "committed"
                case "async" -> t + 1;                                          // the leader's own commit only
                case "semi-sync" -> received + 1;                               // wait until the follower has received and logged it
                default -> applied + 1;                                         // sync: wait until the follower has applied it
            };                                                                  // end switch
            if (ackAt > crash) continue;                                        // never confirmed: the client saw an error and can retry
            confirmed++; maxWriteLatency = Math.max(maxWriteLatency, ackAt - t); // a confirmed write
            if (received > crash) lost++;                                       // confirmed, but the new leader never received it
        }                                                                       // end writes
        return String.format("%-9s confirmed %3d, lost on failover %d, write latency up to %2d ms", mode, confirmed, lost, maxWriteLatency); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare, with a 35 ms replication lag
        for (String m : new String[]{"async", "semi-sync", "sync"}) System.out.println(run(m, 35)); // three modes
    }                                                                           // end main
}                                                                               // end class
```

```text
async     confirmed 100, lost on failover 3, write latency up to  1 ms
semi-sync confirmed 100, lost on failover 0, write latency up to  3 ms
sync      confirmed  97, lost on failover 0, write latency up to 36 ms
```

**Dry run of the rule near the crash** (async, lag 35 ms, crash at 1,000 ms):

| Write at t | Received by follower at t + 35 | Confirmed at t + 1 | Before the crash? | Result |
|---|---|---|---|---|
| 950 | 985 | 951 | received and confirmed | safe |
| 960 | 995 | 961 | received and confirmed | safe |
| 970 | 1,005 | 971 | confirmed, **not received** | **lost** |
| 980 | 1,015 | 981 | confirmed, not received | **lost** |
| 990 | 1,025 | 991 | confirmed, not received | **lost** |

With semi-sync, the write at 990 is received at 992 and confirmed at 993, so it's safe. Any write confirmed before the crash was received first.

What the numbers show:
- **Async: the 3 writes confirmed in the last 35 ms are lost.** The clients were told "saved", but the promoted follower never received them. Lag = data lost on failover.
- **Semi-sync: nothing confirmed is lost**, and writes only wait for one network round trip (3 ms here). The follower still *applies* changes 35 ms late, so reads from it can be stale, but every confirmed write is in its log and is applied before it takes over.
- **Sync: nothing lost, but every write waits for the follower to apply it** (36 ms here), and if the follower is slow or down, writes stall. That's why fully synchronous replication to *every* follower is rare; a common middle ground is one synchronous (or semi-sync) follower plus async ones.
- The 3 writes that sync didn't confirm before the crash aren't "lost": the clients got errors and can retry. A confirmed write that disappears is the dangerous case.

## 5. Replication lag: what users see, and how to hide it
> **In one line:** a follower can be seconds behind, so a user who writes and then reads from a follower may not see their own change; route those reads to the leader, or wait until the follower has caught up.
>
> **Picture:** you post a letter to a friend and phone them a minute later: they haven't got it yet, and it isn't their fault.

Three problems lag causes, and the usual fixes:

| Problem | What the user sees | Fix |
|---|---|---|
| Read-your-writes | "I changed my name, refreshed, and the old name is back." | Read your own recently changed data from the leader (for example for 10 s after a write, or always for your own profile); or read from a follower only once it has replayed past your write's log position. |
| Monotonic reads | "The comment appeared, then disappeared on refresh." (two reads hit followers with different lag) | Pin each user to one follower (hash the user id), so time never goes backwards for them. |
| Consistent prefix | "I see the answer before the question." (causally related writes arrive out of order on different shards) | Keep related writes on the same shard, or track causal dependencies. |

The program replays one user's actions against a leader and a follower that applies changes 2 seconds late, with and without a read-your-writes rule (reads within 5 s of your own write go to the leader).

```java
import java.util.*;                                                             // TreeMap

public class ReadYourWrites {                                                   // a user, a leader and a lagging follower
    static TreeMap<Long, String> log = new TreeMap<>();                         // time -> profile name written at that time

    static String valueAt(long t) {                                             // what a copy that has applied changes up to time t shows
        Map.Entry<Long, String> e = log.floorEntry(t);                          // the latest write at or before t
        return e == null ? "(none)" : e.getValue();                             // the name
    }                                                                           // end valueAt

    public static void main(String[] args) {                                    // replay
        long lag = 2_000, window = 5_000;                                       // follower lag, leader-read window after a write
        log.put(0L, "Asha"); log.put(10_000L, "Asha K.");                       // the user renames herself at t = 10 s
        long lastWrite = 10_000;                                                // her last write
        long[] reads = {10_500, 11_500, 12_500, 16_000};                        // her reads afterwards
        System.out.println("  time | follower only | read-your-writes rule");  // header
        for (long t : reads) {                                                  // each read
            String follower = valueAt(t - lag);                                 // the follower is 2 s behind
            boolean useLeader = t - lastWrite < window;                         // within 5 s of her own write?
            String ryw = (useLeader ? valueAt(t) + " (leader)" : valueAt(t - lag) + " (follower)"); // the rule's answer
            System.out.printf("%5.1fs | %-13s | %s%n", t / 1000.0, follower, ryw); // one row
        }                                                                       // end reads
    }                                                                           // end main
}                                                                               // end class
```

```text
  time | follower only | read-your-writes rule
 10.5s | Asha          | Asha K. (leader)
 11.5s | Asha          | Asha K. (leader)
 12.5s | Asha K.       | Asha K. (leader)
 16.0s | Asha K.       | Asha K. (follower)
```

The follower-only column shows the old name for 2 seconds after the change: a support ticket waiting to happen. The rule sends her reads to the leader for 5 seconds, and by 16 s the follower has caught up, so reads go back to it. The window must be longer than the worst lag you expect, and lag can spike to minutes during heavy writes or long-running queries on the follower, so monitor it and stop routing to followers that are too far behind.

## 6. Failover, split brain and fencing
> **In one line:** when the leader dies, a follower is promoted; the dangers are promoting too eagerly, losing unreplicated writes, and an old leader that comes back and keeps writing, which fencing tokens stop.
>
> **Picture:** a ship's captain is thought lost and the first mate takes command; if the captain swims back aboard, someone must take his keys before he gives contradictory orders.

Failover steps: **detect** the leader is dead (missed heartbeats for some seconds), **choose** a new leader (the most up-to-date follower, chosen by a consensus system like etcd/ZooKeeper or an orchestrator), **reconfigure** clients and other followers to use it, and **keep the old leader out**.

What goes wrong:
- **Lost writes** with async replication (section 4). If the old leader comes back with writes the new leader never got, they must be discarded (MySQL's manual says a failed semi-sync source should be discarded, not reused as is).
- **False positives:** a long GC pause or network blip looks like death; a too-short timeout causes needless failovers, each with a small outage.
- **Split brain:** the old leader didn't actually die (it was cut off), and both accept writes, creating two diverging histories.

**Fencing tokens** solve the old-leader problem: every time a new leader is elected, a coordinator hands out a higher number (an "epoch" or "term"). The storage (or every downstream service) remembers the highest token it has seen and rejects writes carrying a lower one.

```java
public class Fencing {                                                          // reject writes from a leader with an old epoch
    static long highestSeen = 0;                                                // the storage remembers the highest epoch
    static StringBuilder data = new StringBuilder();                            // what was actually written

    static String write(String who, long epoch, String value) {                 // storage-side check
        if (epoch < highestSeen) return who + " (epoch " + epoch + ") write '" + value + "': REJECTED, stale leader"; // fenced off
        highestSeen = epoch; data.append(value).append(' ');                    // accept and remember the epoch
        return who + " (epoch " + epoch + ") write '" + value + "': ok";        // accepted
    }                                                                           // end write

    public static void main(String[] args) {                                    // a paused old leader wakes up after failover
        System.out.println(write("node A", 7, "x=1"));                          // A is leader in epoch 7
        System.out.println("  ... node A freezes in a long GC pause; node B is elected with epoch 8 ..."); // failover
        System.out.println(write("node B", 8, "x=2"));                          // the new leader writes
        System.out.println(write("node A", 7, "x=3"));                          // A wakes up, still thinks it's leader
        System.out.println("stored: " + data.toString().trim());                // only valid writes
    }                                                                           // end main
}                                                                               // end class
```

```text
node A (epoch 7) write 'x=1': ok
  ... node A freezes in a long GC pause; node B is elected with epoch 8 ...
node B (epoch 8) write 'x=2': ok
node A (epoch 7) write 'x=3': REJECTED, stale leader
stored: x=1 x=2
```

Without the check, node A's `x=3` would silently overwrite B's `x=2`. Real systems use the same idea: Raft's terms, ZooKeeper's zxid/epoch, Kafka's controller epochs.

## 7. Read replicas in practice
> **In one line:** send reads that can tolerate a little staleness to replicas, send writes and read-after-write cases to the leader, and stop using a replica whose lag is too high.
>
> **Picture:** branch libraries answer most questions, but "did my book return get recorded?" goes to the main desk.

- **Routing:** the application (or a proxy) uses two connection pools: one to the leader for writes and fresh reads, one to replicas for everything else (reports, search pages, product listings).
- **Lag-aware routing:** monitor each replica's lag (PostgreSQL exposes it in `pg_stat_replication`; MySQL in `SHOW REPLICA STATUS`); take a replica out of the read pool if it's more than a few seconds behind.
- **Replicas don't scale writes:** every replica applies every write. If the leader can't keep up with writes, more replicas make it worse (each needs to be fed).
- **Long queries on replicas** can delay replay (or be cancelled to let replay continue, depending on the database's settings); put heavy analytics on a dedicated replica or a warehouse.
- **Cost:** each replica is a full copy of the data.

## 8. Partitioning (sharding): range, hash and directory
> **In one line:** range partitioning keeps keys in order (good for range scans, bad for sequential keys); hash partitioning spreads keys evenly (good balance, no range scans); a directory maps keys to shards explicitly (flexible, but one more thing to run).
>
> **Picture:** a filing cabinet by surname (A–F, G–M, ...), by a number drawn from a hat for each surname, or with a card index saying which drawer each customer is in.

| Strategy | How a key finds its shard | Gains | Costs |
|---|---|---|---|
| Range | Shard 1 holds keys A–F, shard 2 G–M, ... (or dates, or ids by range) | Range queries hit few shards; easy to split a range in two | **Sequential keys** (timestamps, auto-increment ids) all go to the last shard: a hot spot |
| Hash | `shard = hash(key) mod N` or consistent hashing | Even spread, even for sequential keys | Range queries must ask every shard; `mod N` moves almost everything when N changes |
| Directory (lookup) | A table says which shard each key (or tenant) is on | Move any key anywhere; isolate big tenants | The directory must be fast and highly available; one more hop |
| Geographic | By user region | Data near users; data-residency laws | Uneven sizes; users who move |

The program writes 10,000 orders with increasing ids (as a database sequence would produce) into 4 shards, first by range, then by hash, and counts where the **last hour's** inserts (the newest 1,000) land, since that's where today's write load goes.

```java
public class Partitioning {                                                     // range vs hash partitioning for increasing ids
    static int mix(long x) {                                                    // a simple 64-bit hash
        x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; // multiply and shift
        return (int) (x & 0x7fffffff);                                          // non-negative
    }                                                                           // end mix

    public static void main(String[] args) {                                    // 10,000 orders, 4 shards
        int shards = 4, total = 10_000;                                         // layout
        int[] rangeAll = new int[shards], rangeNew = new int[shards], hashAll = new int[shards], hashNew = new int[shards]; // counts
        for (long id = 1; id <= total; id++) {                                  // ids from a sequence
            int r = (int) Math.min(shards - 1, (id - 1) / 3_000);               // ranges 1-3000, 3001-6000, 6001-9000, 9001+ (the last range is open-ended)
            int h = mix(id) % shards;                                           // hash partitioning
            rangeAll[r]++; hashAll[h]++;                                        // all rows
            if (id > total - 1_000) { rangeNew[r]++; hashNew[h]++; }            // the newest 1,000: today's writes
        }                                                                       // end orders
        System.out.println("range: rows " + java.util.Arrays.toString(rangeAll) + ", newest 1,000 writes " + java.util.Arrays.toString(rangeNew)); // range result
        System.out.println("hash:  rows " + java.util.Arrays.toString(hashAll) + ", newest 1,000 writes " + java.util.Arrays.toString(hashNew)); // hash result
    }                                                                           // end main
}                                                                               // end class
```

```text
range: rows [3000, 3000, 3000, 1000], newest 1,000 writes [0, 0, 0, 1000]
hash:  rows [2476, 2501, 2552, 2471], newest 1,000 writes [262, 225, 275, 238]
```

With ranges, every new order goes to the last shard: one machine takes all the write load while three sit idle (and the last range grows without bound). Hashing spreads both the stored rows and today's writes evenly. If you need range partitioning for queries (time-series data, for example), avoid the hot spot with a compound key such as `(customer_id, created_at)`: partition by the customer, sort by time within it.

## 9. Choosing a shard key, and hot shards
> **In one line:** pick a key with many distinct values, an even spread of traffic, and one that your main queries filter on; even a perfect hash can't spread a single celebrity key, so split hot keys explicitly.
>
> **Picture:** sorting post by street name works until one street has a skyscraper with 5,000 residents; that street needs its own sorter.

A good shard key:
1. **High cardinality:** millions of values, not "country" (a few hundred values, and one country may be half your users).
2. **Even traffic, not just even data:** a key can spread rows evenly yet concentrate *reads* (one viral post).
3. **Matches the main access path:** if almost every query says `WHERE user_id = ?`, shard by `user_id` so each query hits one shard.
4. **Doesn't change:** moving a row when its key changes is a delete + insert across shards.

The program sends 100,000 requests to 8 shards by hash of the post id: 70% spread over 10,000 ordinary posts and 30% to one viral post. Then it runs again with the viral post split into 16 sub-keys (`viral#0` .. `viral#15`), each request picking one at random.

```java
import java.util.*;                                                             // Random, Arrays

public class HotShard {                                                         // a celebrity key overloads one shard
    static int mix(long x) {                                                    // 64-bit hash
        x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; // multiply and shift
        return (int) (x & 0x7fffffff);                                          // non-negative
    }                                                                           // end mix

    static String show(long[] load, int requests) {                             // loads plus busiest/average
        long max = Arrays.stream(load).max().getAsLong();                       // the busiest shard
        return Arrays.toString(load) + "  busiest/average = " + String.format("%.2f", max * load.length / (double) requests); // 1.00 = perfect
    }                                                                           // end show

    public static void main(String[] args) {                                    // 100,000 requests
        int shards = 8, requests = 100_000, subKeys = 16;                       // sizes
        Random rnd = new Random(4);                                             // fixed seed
        long[] plain = new long[shards], split = new long[shards];              // load per shard
        for (int i = 0; i < requests; i++) {                                    // each request
            boolean viral = rnd.nextDouble() < 0.30;                            // 30% go to the viral post
            long post = viral ? 0 : 1 + rnd.nextInt(10_000);                    // post 0 is viral
            plain[mix(post) % shards]++;                                        // plain hashing by post id
            long key = viral ? 1_000_000L + rnd.nextInt(subKeys) : post;        // the viral post gets 16 sub-keys
            split[mix(key) % shards]++;                                         // hashing with the hot key split
        }                                                                       // end requests
        System.out.println("plain: " + show(plain, requests));                  // before
        System.out.println("split: " + show(split, requests));                  // after
    }                                                                           // end main
}                                                                               // end class
```

```text
plain: [38459, 8729, 8640, 9201, 8821, 8740, 9347, 8063]  busiest/average = 3.08
split: [8460, 19929, 12332, 16700, 12596, 8740, 11255, 9988]  busiest/average = 1.59
```

With plain hashing, the viral post's shard carries its normal share **plus** all 30% of the viral traffic, about 3 times the average, and the fleet's capacity is set by that one shard: the other 7 are mostly idle while it falls over. Adding shards doesn't help, since the viral post still lives on exactly one. Splitting it into 16 sub-keys brings the busiest shard down from about 3.1 to about 1.6 times the average (not perfect: 16 sub-keys hashed onto 8 shards don't land exactly 2 per shard). The cost: a **read must gather all 16 sub-keys** (fine for a counter: add them up; for a list of comments, merge them), so only split the few keys that are actually hot, detected from traffic stats. For read-hot keys, a cache in front (Day 3) is often the simpler fix; key splitting matters most for **write-hot** keys like a like counter.

## 10. Cross-shard queries: scatter-gather and the tail
> **In one line:** a query that can't be routed to one shard must ask all of them and wait for the slowest, so its latency is set by the worst shard and gets worse as you add shards.
>
> **Picture:** a group dinner order is ready only when the slowest kitchen station finishes.

Queries that don't include the shard key ("find orders by product" when sharded by user) go to **every** shard in parallel and merge the results: scatter-gather. Each shard is usually fast, but the query waits for the **slowest** one. The program gives each shard a latency of 10 ms, except 1% of calls that take 200 ms (a GC pause, a busy disk), and measures the 99th percentile of the whole query as the number of shards grows.

```java
import java.util.*;                                                             // Random, Arrays

public class ScatterGather {                                                    // a fan-out query waits for the slowest shard
    public static void main(String[] args) {                                    // 20,000 queries per fan-out size
        Random rnd = new Random(10);                                            // fixed seed
        for (int shards : new int[]{1, 10, 50, 100}) {                          // fan-out sizes
            int queries = 20_000; long[] lat = new long[queries]; int slow = 0; // latencies of whole queries
            for (int q = 0; q < queries; q++) {                                 // each query
                long worst = 0;                                                 // the slowest shard so far
                for (int s = 0; s < shards; s++) worst = Math.max(worst, rnd.nextDouble() < 0.01 ? 200 : 10); // 1% of shard calls are slow
                lat[q] = worst; if (worst == 200) slow++;                       // the query's latency
            }                                                                   // end queries
            Arrays.sort(lat);                                                   // for the percentile
            System.out.printf("%3d shards: %5.1f%% of queries hit a slow shard, p50 = %3d ms, p99 = %3d ms%n", shards, 100.0 * slow / queries, lat[queries / 2], lat[(int) (queries * 0.99)]); // result
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
  1 shards:   1.0% of queries hit a slow shard, p50 =  10 ms, p99 = 200 ms
 10 shards:   9.7% of queries hit a slow shard, p50 =  10 ms, p99 = 200 ms
 50 shards:  39.5% of queries hit a slow shard, p50 =  10 ms, p99 = 200 ms
100 shards:  62.9% of queries hit a slow shard, p50 = 200 ms, p99 = 200 ms
```

The chance that a query avoids every slow shard is 0.99^N: about 90% for 10 shards and only 37% for 100. So with 10 shards the p99 is already the slow 200 ms (about 1 query in 10 is slow, even though only 1 shard call in 100 is), and with 100 shards even the **median** query is slow. This is the "tail at scale" effect (Dean and Barroso, 2013). Ways out:
- **Avoid the fan-out:** shard by the key your main queries use; keep a second copy of the data sharded by the other key (a global index or a denormalized table).
- **Hedged requests:** if a shard hasn't answered by its p95, send the same request to its replica and take whichever answers first.
- **Partial results:** for search, return what arrived within the deadline.
- **Don't do it online:** run fan-out analytics on a data warehouse.

## 11. Secondary indexes on a sharded database
> **In one line:** a local index lives on each shard (cheap writes, reads must ask every shard); a global index is itself sharded by the indexed value (one-shard reads, but writes touch two shards and the index is usually updated asynchronously).
>
> **Picture:** each branch library keeps its own catalogue, versus one central catalogue for the whole city.

| | Local (document-partitioned) index | Global (term-partitioned) index |
|---|---|---|
| Where it lives | Each shard indexes only its own rows | The index is sharded by the indexed value (e.g. color=red lives on one index shard) |
| Write | One shard | The row's shard **and** the index entry's shard (often async, so briefly stale) |
| Read by the indexed field | Scatter-gather to every shard | One index shard, then fetch rows from their shards |
| Examples | MongoDB and Elasticsearch shards each index their own data | DynamoDB global secondary indexes (eventually consistent) |

## 12. Transactions across shards
> **In one line:** a transaction inside one shard is a normal database transaction; across shards you need two-phase commit (correct but blocking and slow) or a saga (a chain of local steps with compensating actions), so design the shard key to keep each transaction on one shard.
>
> **Picture:** a group payment where each friend's bank must agree before anyone is charged, versus charging each friend in turn and refunding if one card fails.

- **Best: avoid them.** Shard so things changed together live together: all of a customer's orders with the customer; all of a chat's messages with the chat.
- **Two-phase commit (2PC):** a coordinator asks each shard to *prepare* (lock and promise), then tells all to *commit*. Correct, but slow (two round trips, locks held meanwhile), and if the coordinator dies after prepare, participants wait holding locks. Used inside some databases (Spanner, CockroachDB, which pair it with consensus so the coordinator can't simply vanish).
- **Saga:** do step 1 locally and commit, then step 2, ...; if a step fails, run **compensating** steps for the completed ones (refund, release). No global locks, but intermediate states are visible, so design for it. Covered with the outbox pattern on Day 6 and in the payment design on Day 17.

## 13. Resharding: adding shards without downtime
> **In one line:** with `hash mod N`, changing N moves almost every key, so real systems use many fixed small slots (or consistent hashing) and move whole slots, copying in the background and then switching over.
>
> **Picture:** instead of re-sorting the entire library when a building opens, you move a few whole shelves to the new building.

Ways to make resharding cheap:
- **Many fixed slots:** split the key space into far more slots than machines (Redis Cluster uses 16,384 hash slots, slot = CRC16(key) mod 16384) and assign slots to machines. Adding a machine moves *some slots*; a key's slot never changes.
- **Consistent hashing:** next section. Adding a machine moves only about 1/N of the keys.
- **Split a range:** with range partitioning, split one big range into two and move half (HBase and Bigtable split regions/tablets automatically).

The online move, step by step:
1. **Copy** the slot's existing rows to the new shard in the background (a snapshot).
2. **Catch up:** stream changes made during the copy (change data capture from the log), or write to both old and new (dual writes).
3. **Verify** counts and checksums.
4. **Switch** routing for that slot to the new shard (update the directory or slot map); briefly block or redirect writes to the slot during the switch.
5. **Clean up** the old copy after a safety period.

## 14. Consistent hashing, built in Java
> **In one line:** put servers and keys on the same ring of hash values; a key belongs to the first server clockwise from it; adding a server only takes keys from its neighbour, and giving each server many virtual points evens out the load.
>
> **Picture:** a round table of guests and plates: each plate goes to the next guest clockwise; a new guest sitting down only takes plates from the person on their left.

How it works:
1. Hash each server's name to a point on a ring of numbers (0 .. 2^64−1, wrapping around).
2. Hash each key to a point on the same ring.
3. The key belongs to the **first server point at or after it, going clockwise**, wrapping past the top back to 0.
4. Add a server: it takes over only the keys between its point and the previous point. Remove one: its keys go to the next server clockwise. Everything else stays put.
5. **Virtual nodes:** with one point per server, the gaps between points are random and very uneven. Give each server many points (100–200; Cassandra's default is 16 tokens per node), and each server's total share averages out. Stronger machines can get more points.

First, a tiny ring with positions 0–99 you can follow by hand: servers A at 20, B at 50, C at 85; then server D joins at 70.

```java
import java.util.*;                                                             // TreeMap

public class TinyRing {                                                         // consistent hashing on a 0-99 ring
    static TreeMap<Integer, String> ring = new TreeMap<>();                     // position -> server

    static String owner(int keyPos) {                                           // first server at or after the key, wrapping
        Map.Entry<Integer, String> e = ring.ceilingEntry(keyPos);               // clockwise search
        return (e != null ? e : ring.firstEntry()).getValue();                  // wrap to the smallest position
    }                                                                           // end owner

    static void show(String label, int[] keys) {                                // print each key's owner
        StringBuilder sb = new StringBuilder(label);                            // one line
        for (int k : keys) sb.append("  ").append(k).append("->").append(owner(k)); // key -> server
        System.out.println(sb);                                                 // print
    }                                                                           // end show

    public static void main(String[] args) {                                    // follow it by hand
        ring.put(20, "A"); ring.put(50, "B"); ring.put(85, "C");                // three servers
        int[] keys = {10, 30, 50, 60, 72, 90};                                  // key positions
        show("before D:", keys);                                                // ownership
        ring.put(70, "D");                                                      // D joins at 70
        show("after D: ", keys);                                                // only keys in (50, 70] move
    }                                                                           // end main
}                                                                               // end class
```

```text
before D:  10->A  30->B  50->B  60->C  72->C  90->A
after D:   10->A  30->B  50->B  60->D  72->C  90->A
```

**Dry run of the lookups** (servers at A=20, B=50, C=85, then D=70):

| Key | First server position at or after it | Owner before D | After D joins at 70 | Moved? |
|---|---|---|---|---|
| 10 | 20 | A | A | no |
| 30 | 50 | B | B | no |
| 50 | 50 (exactly on B counts as B's) | B | B | no |
| 60 | 85 before; 70 after | C | D | **yes** |
| 72 | 85 | C | C | no |
| 90 | none above 90, wrap to 20 | A | A | no |

Only key 60, the one between B (50) and D (70), moved, and it moved from C, D's clockwise neighbour. No other server was affected.

Now the full version: 100,000 keys, string names hashed to 64-bit positions, 4 servers then 5, with 1 point per server versus 100 virtual points, compared with `hash mod N`.

```java
import java.util.*;                                                             // TreeMap, Arrays

public class ConsistentHash {                                                   // balance and movement: mod N vs ring vs ring with virtual nodes
    static long hash(String s) {                                                // FNV-1a 64 plus a final mix
        long h = 0xcbf29ce484222325L;                                           // FNV offset basis
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } // FNV step per character
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33;                 // mix so nearby names spread out
        return h;                                                               // a position on the ring (signed long, ring order is long order)
    }                                                                           // end hash

    static TreeMap<Long, String> ring(int servers, int vnodes) {                // build a ring
        TreeMap<Long, String> r = new TreeMap<>();                              // position -> server
        for (int s = 0; s < servers; s++)                                       // each server
            for (int v = 0; v < vnodes; v++) r.put(hash("server" + s + "#" + v), "server" + s); // its virtual points
        return r;                                                               // the ring
    }                                                                           // end ring

    static String owner(TreeMap<Long, String> r, long pos) {                    // first point at or after pos, wrapping
        Map.Entry<Long, String> e = r.ceilingEntry(pos);                        // clockwise
        return (e != null ? e : r.firstEntry()).getValue();                     // wrap around
    }                                                                           // end owner

    public static void main(String[] args) {                                    // 100,000 keys
        int keys = 100_000;                                                     // number of keys
        for (int vnodes : new int[]{1, 100}) {                                  // one point vs 100 virtual points
            TreeMap<Long, String> r4 = ring(4, vnodes), r5 = ring(5, vnodes);   // before and after adding server4
            Map<String, Integer> load = new TreeMap<>(); int moved = 0;         // load with 4 servers; keys that moved
            for (int k = 0; k < keys; k++) {                                    // each key
                long p = hash("key" + k);                                       // its position
                String a = owner(r4, p), b = owner(r5, p);                      // owner before and after
                load.merge(a, 1, Integer::sum); if (!a.equals(b)) moved++;      // count
            }                                                                   // end keys
            int max = Collections.max(load.values()), min = Collections.min(load.values()); // spread
            System.out.printf("ring, %3d point(s) per server: 4-server load min %5d max %5d (max/avg %.2f); adding a 5th moves %4.1f%% of keys%n", vnodes, min, max, max * 4.0 / keys, 100.0 * moved / keys); // result
        }                                                                       // end variants
        int movedMod = 0;                                                       // the same test with mod N
        for (int k = 0; k < keys; k++) {                                        // each key
            long p = hash("key" + k);                                           // its hash
            if (Math.floorMod(p, 4) != Math.floorMod(p, 5)) movedMod++;         // owner changes from mod 4 to mod 5
        }                                                                       // end keys
        System.out.printf("hash mod N, 4 -> 5 servers: moves %4.1f%% of keys%n", 100.0 * movedMod / keys); // the comparison
    }                                                                           // end main
}                                                                               // end class
```

```text
ring,   1 point(s) per server: 4-server load min   773 max 69622 (max/avg 2.78); adding a 5th moves  8.9% of keys
ring, 100 point(s) per server: 4-server load min 21267 max 29507 (max/avg 1.18); adding a 5th moves 19.2% of keys
hash mod N, 4 -> 5 servers: moves 79.9% of keys
```

What to read from it:
- **mod N moves about 80% of the keys** going from 4 to 5 servers (a key stays only if `h mod 4 == h mod 5`, about 1 in 5). For a cache, that's a near-total miss storm; for a database, moving most of your data.
- **The ring with 100 virtual points moves 19.2%, about 1/5**, which is the ideal share for the new server, and keys only move *to* the new server.
- **One point per server is badly unbalanced**: random gaps gave one server 773 keys and another 69,622 (2.78 times the average), and the 5th server took only 8.9% because its one random gap happened to be small. **100 virtual points** bring every server close to the average, and the new server's keys come from all the old servers instead of just one neighbour.
- A lookup is a binary search in the sorted ring: O(log(servers × vnodes)), microseconds.

## 15. Unique IDs without a central counter: Snowflake
> **In one line:** a 64-bit ID made of a millisecond timestamp, a machine number and a per-millisecond counter: unique without coordination, roughly sorted by time, and fits in a `long`.
>
> **Picture:** a ticket stamped with the time, the counter window's number and that window's queue number: two windows can never print the same ticket.

With sharding, one database's auto-increment column can't give globally unique ids. Options:

| Option | Gains | Costs |
|---|---|---|
| UUID v4 (random 128-bit) | No coordination at all | 128 bits; random order hurts B-tree index inserts; not time-sortable |
| UUID v7 (time-ordered 128-bit, RFC 9562) | Time-sortable, no coordination | Still 128 bits |
| Central ticket server / DB sequence | Simple, compact | Single point of failure and a round trip per id (hand out blocks of 1,000 to fix both) |
| **Snowflake (64-bit)** | Compact, time-sortable, generated locally in nanoseconds | Needs unique machine ids; trusts the clock |

Twitter's Snowflake layout: 1 unused sign bit, **41 bits** of milliseconds since a custom epoch (about 69 years), **10 bits** machine id (1,024 machines), **12 bits** sequence (4,096 ids per millisecond per machine).

```java
public class Snowflake {                                                        // a Snowflake-style id generator with a fake clock
    static final long EPOCH = 1_288_834_974_657L;                               // Twitter's custom epoch (Nov 2010) in Unix ms
    final long machine; long lastMs = -1, seq = 0; long[] clock; int tick = 0;  // state; the fake clock replays fixed readings
    Snowflake(long machine, long[] clock) { this.machine = machine; this.clock = clock; } // machine id 0..1023

    long now() { return clock[Math.min(tick++, clock.length - 1)]; }            // the next clock reading

    long next() {                                                               // one id
        long ms = now();                                                        // read the clock
        if (ms < lastMs) throw new IllegalStateException("clock moved backwards by " + (lastMs - ms) + " ms: refusing"); // never reuse time
        if (ms == lastMs) {                                                     // same millisecond
            seq = (seq + 1) & 4095;                                             // 12-bit counter
            if (seq == 0) { while (ms <= lastMs) ms = now(); }                  // 4,096 used up: wait for the next millisecond
        } else seq = 0;                                                         // a new millisecond restarts the counter
        lastMs = ms;                                                            // remember
        return ((ms - EPOCH) << 22) | (machine << 12) | seq;                    // 41 | 10 | 12 bits
    }                                                                           // end next

    static String decode(long id) {                                             // split an id back into parts
        return String.format("id %d = ms+%d, machine %d, seq %d", id, (id >>> 22), (id >>> 12) & 1023, id & 4095); // fields
    }                                                                           // end decode

    public static void main(String[] args) {                                    // walk through the cases
        long t = 1_796_400_000_000L;                                            // a fixed clock value (late 2026)
        Snowflake a = new Snowflake(5, new long[]{t, t, t + 1});                // machine 5
        for (int i = 0; i < 3; i++) System.out.println(decode(a.next()));       // two in the same ms, one in the next
        Snowflake b = new Snowflake(6, new long[]{t});                          // machine 6, same instant
        System.out.println(decode(b.next()));                                   // differs by the machine bits
        long[] busy = new long[4100]; java.util.Arrays.fill(busy, t); busy[4099] = t + 1; // 4,099 reads in one ms, then the next ms
        Snowflake c = new Snowflake(7, busy); long last = 0;                    // machine 7 under a burst
        for (int i = 0; i < 4097; i++) last = c.next();                         // 4,097 ids
        System.out.println("4,097th id in a burst: " + decode(last));           // rolled into the next millisecond
        Snowflake d = new Snowflake(8, new long[]{t, t - 5});                   // the clock jumps back 5 ms (an NTP correction)
        d.next();                                                               // first id is fine
        try { d.next(); } catch (IllegalStateException e) { System.out.println("machine 8: " + e.getMessage()); } // refused
        System.out.println("41 bits of ms last " + String.format("%.1f", (1L << 41) / 1000.0 / 86400 / 365.25) + " years"); // range
    }                                                                           // end main
}                                                                               // end class
```

```text
id 2128882016056266752 = ms+507565025343, machine 5, seq 0
id 2128882016056266753 = ms+507565025343, machine 5, seq 1
id 2128882016060461056 = ms+507565025344, machine 5, seq 0
id 2128882016056270848 = ms+507565025343, machine 6, seq 0
4,097th id in a burst: id 2128882016060469248 = ms+507565025344, machine 7, seq 0
machine 8: clock moved backwards by 5 ms: refusing
41 bits of ms last 69.7 years
```

What to notice: ids from the same machine are strictly increasing; machines 5 and 6 at the same instant differ only in the machine bits, so they can't collide; the 4,097th id in one millisecond waits for the next millisecond (sequence back to 0); and when the clock jumps backwards the generator **refuses** rather than risk a duplicate (real versions wait out small jumps). Ids sort by time only roughly across machines, since their clocks differ by a few milliseconds.

## 16. Common mistakes
> **In one line:** most database-scaling mistakes come from sharding too early, picking a key that doesn't match the queries, and forgetting that replicas lag.
>
> **Picture:** buying a fleet of lorries before you've filled the first van.

1. **Sharding before it's needed.** One well-tuned database with read replicas and a cache handles a lot (tens of thousands of queries per second, terabytes). Sharding makes every query, migration and transaction harder; do it when writes or size truly outgrow one machine.
2. **A shard key that doesn't match the main query**, so everyday requests become scatter-gather.
3. **Sequential keys with range partitioning**: all writes hit the last shard.
4. **Low-cardinality keys** (country, status): a few huge shards you can't split.
5. **Reading your own write from a replica** and showing users old data.
6. **Assuming replicas add write capacity.** Every replica applies every write.
7. **Async replication without admitting the loss window**: failover silently drops confirmed writes.
8. **No fencing**: an old leader comes back and corrupts data.
9. **`hash mod N`** for anything that must grow: a resize moves almost everything.
10. **Cross-shard transactions everywhere** instead of a key that keeps related data together.
11. **One point per server on a hash ring**: very uneven load.

## 17. Every-corner checklist
> **In one line:** questions to ask before you call a data layer "designed".
>
> **Picture:** a pilot's walk-around before take-off.

- [ ] Do I need to scale reads, writes, storage, or all three? (Replicas for reads; sharding for writes and storage.)
- [ ] Replication mode: async, semi-sync or sync? What's the loss window on failover, and is it acceptable for this data?
- [ ] How is failover detected and decided, and what fences the old leader?
- [ ] Which reads must see the latest data (read-your-writes), and how are they routed?
- [ ] What's the replica lag alert threshold, and what happens to a lagging replica?
- [ ] Shard key: high cardinality, even traffic, used by the main queries, never changes?
- [ ] Which queries become scatter-gather, and how often? Is there a second index or copy for them?
- [ ] Hot keys: how are they detected, and split or cached?
- [ ] Do any transactions cross shards? Can the key keep them on one shard? If not, 2PC or saga?
- [ ] How do we add shards online (slots, consistent hashing with virtual nodes, range splits)?
- [ ] How are unique ids generated?
- [ ] Backups per shard, and restoring a consistent point across shards?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Replication vs sharding?**
Replication copies the same data to several machines for availability and read scaling. Sharding splits different data across machines for write and storage scaling. Large systems shard, then replicate each shard.

**Q2. Sync vs async replication?**
Sync: the leader waits for the follower, so no confirmed write is lost on failover, but writes are slower and stall if the follower is down. Async: fast, but a failover loses writes the follower hadn't received. Semi-sync waits only for receipt by one follower: a common middle ground.

**Q3. A user updates their profile and sees the old one. Why, and fix?**
They read from a lagging replica. Route their own reads to the leader for a short window after a write, or read from a replica only once it has caught up to the write's log position.

**Q4. What is split brain, and how do you prevent damage?**
Two nodes both act as leader. Use a consensus system to elect one leader per epoch, and fencing tokens so storage rejects writes from an old epoch.

**Q5. Range vs hash partitioning?**
Range keeps keys ordered, so range scans are cheap, but sequential keys create a hot shard. Hash spreads keys evenly, but range queries hit every shard.

**Q6. How do you choose a shard key?**
High cardinality, even traffic, present in the main queries so each hits one shard, and immutable. For example, `user_id` for a social app, `tenant_id` for a SaaS app (with very big tenants split further).

**Q7. Why consistent hashing?**
With `mod N`, adding a server remaps about (N)/(N+1) of the keys; with a ring, only about 1/(N+1), all to the new server. Virtual nodes fix the uneven spread.

**Q8. What's a hot shard and how do you fix it?**
One shard gets much more traffic, usually from a celebrity key or sequential keys. Cache read-hot keys, split write-hot keys into sub-keys, or change the key.

**Q9. How do you handle a query that doesn't include the shard key?**
Scatter-gather (latency set by the slowest shard), or maintain a global secondary index or a second copy keyed by that field, or send it to an analytics store.

**Q10. How do you do transactions across shards?**
Avoid them by choosing the key well. Otherwise 2PC (correct, blocking, slower) or a saga with compensating steps (no locks, intermediate states visible).

**Q11. How do you generate unique ids at scale?**
Snowflake-style: timestamp + machine id + sequence in 64 bits; or UUIDv7 if 128 bits is fine; or a sequence that hands out blocks of ids.

**Q12. How do you add a shard without downtime?**
Use many fixed slots or consistent hashing so only some data moves; copy in the background, stream changes, verify, switch routing per slot, then clean up.

## 19. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for database incidents.

1. **The primary database's CPU is at 90%, and 85% of queries are reads.** Add read replicas (and a cache) before thinking about sharding; route reads that tolerate staleness to replicas.
2. **The database's write rate keeps rising and the disk will be full in 6 months, even after archiving.** Now sharding is justified. Pick the key from the main access pattern, e.g. `user_id`, and use many slots so you can grow.
3. **After a failover, customers say orders they were told succeeded are gone.** Async replication lost them. For orders, use semi-sync (or sync to one standby), and reconcile from the old leader's binlog if it's recoverable.
4. **A network partition left the old primary running; both took writes for 2 minutes.** Split brain. Add fencing (epoch checks) and quorum-based leader election; now reconcile the two histories by hand or by business rules.
5. **Orders are range-partitioned by order id, and the newest shard is overloaded.** Sequential keys: switch to hash partitioning, or partition by `customer_id` with the order id sorted inside.
6. **A celebrity's post makes one shard fall over.** Hot key: cache the post, split its counters into sub-keys, and alert on per-key traffic.
7. **Sharded by `user_id`, the product team wants "all orders for product X" on a page.** Scatter-gather is too slow at 100 shards; keep a global index (or a table sharded by `product_id`) updated from the change stream.
8. **The memcached fleet grows from 10 to 11 nodes and the database melts.** `mod N` remapped almost all keys; switch the client to consistent hashing with virtual nodes (Ketama-style).
9. **A money transfer between two users on different shards.** Avoid 2PC if possible: debit with an outbox event, credit by an idempotent consumer, compensate on failure (a saga); or keep accounts that transact together on the same shard where possible.
10. **Reports on the replica keep falling behind and users see stale data.** Long analytic queries delay replay; give analytics their own replica or warehouse and take lagging replicas out of the user read pool.
11. **A SaaS app sharded by `tenant_id`; one enterprise tenant is 40% of the data.** Move the big tenant to dedicated shards via a directory, and shard it further internally by user or account.
12. **The team wants UUID v4 primary keys on MySQL and inserts got slow.** Random keys scatter writes across the B-tree; use time-ordered ids (UUIDv7 or Snowflake).
13. **Two app servers generated the same Snowflake id.** They had the same machine id; assign ids from a coordinator (or ZooKeeper sequential nodes) at startup, and check for clock rollbacks.
14. **A cross-region setup with users writing in both regions.** Multi-leader with conflict resolution, or route each user's writes to a home region; avoid last-write-wins for data that can't lose updates.

## 20. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `FailoverLoss`, change the lag to 100 ms and predict the async loss before running it (writes every 10 ms).
2. In `ReadYourWrites`, set the window to 1 s and find the read that shows stale data again.
3. Add a third node C in `Fencing` with epoch 9 and show that B is then rejected.
4. In `Partitioning`, partition by `(id mod 1000)` ranges instead of raw id ranges and look at today's writes.
5. In `HotShard`, try 4, 16 and 64 sub-keys; how close to 1.00 does busiest/average get?
6. In `ScatterGather`, add hedging: if the first try is slow, a second try (again 1% slow) is used; how does the p50 at 100 shards change?
7. In `ConsistentHash`, try 10, 50 and 200 virtual points and plot max/avg.
8. Remove a server from the ring instead of adding one; check that only its keys move.
9. In `Snowflake`, change the layout to 8 bits of machine id and 14 bits of sequence; what are the new limits?
10. Practice set: `day-04-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day in a few lines.
>
> **Picture:** the back of a postcard.

- Replication = same data, many machines: availability and reads. Sharding = different data per machine: writes and size.
- Async loses the lag window on failover; semi-sync waits for receipt by one follower; sync waits for apply and stalls.
- Lag breaks read-your-writes and monotonic reads: read your own writes from the leader; pin users to one replica.
- Failover needs detection, election, reconfiguration and **fencing** (epochs).
- Range = ordered, hot on sequential keys; hash = even, no range scans; directory = flexible, one more service.
- Shard key: high cardinality, even traffic, in the main queries, immutable. Split or cache hot keys.
- Scatter-gather latency = the slowest shard: 1 − 0.99^N of queries hit a 1% slow shard.
- `mod N` moves ~N/(N+1) of keys on a resize; consistent hashing ~1/(N+1); virtual nodes even it out.
- Cross-shard transactions: avoid; else 2PC or saga.
- Snowflake: 41 bits ms + 10 bits machine + 12 bits sequence; refuse when the clock goes back.
