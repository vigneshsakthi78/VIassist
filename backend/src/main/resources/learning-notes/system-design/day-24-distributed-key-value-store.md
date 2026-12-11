# System Design Day 24: Design a distributed key-value store (requirements, estimates, API, data model, high-level design, partitioning with consistent hashing and virtual nodes, replication and preference lists, quorums N/R/W measured, conflict handling with vector clocks vs last-write-wins, sloppy quorum and hinted handoff, anti-entropy with Merkle trees, gossip membership and failure detection, the storage engine (commit log, memtable, SSTables, compaction, Bloom filters), tunable consistency, failures)

**Goal:**
- Design a key-value store like Amazon's Dynamo or Apache Cassandra: `put(key, value)` and `get(key)` on **billions of keys**, spread over many machines, that keeps working when machines and networks fail.
- Understand the core ideas and their numbers: **consistent hashing** (how many keys move when a node joins), **quorums** (when a read can miss the latest write), **vector clocks** (how to notice two concurrent writes), **Merkle trees** (how replicas find their few differences) and **gossip** (how every node learns who is alive).
- Be able to choose between "always writable" (AP) and "always consistent" (CP) and explain what each costs.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 with fixed inputs or fixed random seeds, and the real outputs are pasted under it: the estimates, a consistent-hash ring with 1-256 virtual nodes on 200,000 keys (load spread and keys moved on a join, vs `mod N`), a quorum simulation with random replication delays (stale-read rates for six R/W choices), vector clocks on a shopping cart edited during a partition, a Merkle-tree comparison of two replicas of 1,000,000 keys, and push gossip on 100 to 100,000 nodes.
- Facts quoted from memory, not re-read online today: the Dynamo paper (DeCandia et al., SOSP 2007: consistent hashing with virtual nodes, preference lists, sloppy quorum and hinted handoff, vector clocks with application merge for the cart, Merkle trees, gossip); Cassandra's storage engine (commit log, memtable, SSTables, compaction) and its use of last-write-wins timestamps by default, as I know them.
- Builds on [Day 3](day-03-caching.md) (caching), [Day 4](day-04-databases-at-scale.md) (sharding, replication) and [Day 5](day-05-cap-pacelc-consistency.md) (CAP and PACELC).

---

## 1. The problem
> **In one line:** a giant dictionary spread over hundreds of machines, where any machine can die at any time and the dictionary must still answer.
>
> **Picture:** a huge library whose books are split among 100 branch libraries; every book is kept in 3 branches, so if one branch floods, the other two still lend it.

Why it's hard:
- **Where does a key live?** With 100 machines you need a rule that every client agrees on, and that moves few keys when machines join or leave.
- **Copies drift.** A write reaches some copies before others; a read may meet an old copy.
- **Two writers at once.** During a network split, two people may change the same key on different sides; somebody must notice and fix it.
- **Failures are normal.** With 1,000 disks, one dies every few days; machines must be replaced without stopping traffic.

## 2. Key definitions
> **In one line:** the words this day uses, in plain language.
>
> **Picture:** the sticker sheet before a craft lesson.

| Term | Meaning in plain words |
|---|---|
| Partition (shard) | A slice of the key space stored together. |
| Consistent hashing | Nodes and keys are hashed onto a circle; a key belongs to the next node clockwise. |
| Virtual node (vnode) | One physical node placed at many points on the circle, to even out load. |
| Replication factor N | How many nodes keep a copy of each key (often 3). |
| Preference list | The N distinct nodes clockwise from the key that hold its copies. |
| Coordinator | The node that handles a client's request and talks to the replicas. |
| W / R | How many replicas must confirm a write / answer a read before the client gets a reply. |
| Quorum | R + W > N: every read set overlaps every write set. |
| Stale read | A read that returns an older value than the latest acknowledged write. |
| Vector clock | A small map node → counter attached to a value, used to tell "older" from "concurrent". |
| Sibling | One of several concurrent versions kept until someone merges them. |
| Last-write-wins (LWW) | Keep the value with the biggest timestamp; simple, but can silently drop writes. |
| Sloppy quorum | When a replica is down, write to the next healthy node instead. |
| Hinted handoff | That stand-in node keeps a note ("this belongs to node C") and hands it back later. |
| Read repair | On a read, fix replicas that returned an old version. |
| Anti-entropy | A background job that compares replicas and copies missing data. |
| Merkle tree | A tree of hashes; equal roots mean equal data, so only differing branches are explored. |
| Gossip | Each node periodically swaps state with a random other node; news spreads like a rumour. |
| Memtable / SSTable | The in-memory sorted write buffer / the immutable sorted file it's flushed to. |
| Compaction | Merging SSTables to drop old versions and deleted keys. |
| Tombstone | A marker that says "deleted", kept for a while so replicas learn about the delete. |

## 3. Step 1: requirements
> **In one line:** agree on the size, the operations and what to do during failures.
>
> **Picture:** asking "how many books, how often borrowed, and what if a branch closes?" before building branches.

Functional:
- `put(key, value)`, `get(key)`, `delete(key)`; values up to ~1 MB (typically ~1 KB).
- Optional: a TTL per key, conditional put (compare-and-set) for some keys.

Non-functional:
- ~10 billion keys, ~1 million reads/s and 200,000 writes/s at peak.
- **Highly available for writes** (a shopping cart must accept "add item" even during failures).
- p99 latency under ~10 ms inside a region.
- Scale by adding nodes, with no single point of failure and no master.
- **Tunable consistency**: callers can choose R and W per request.

Out of scope (say so): range queries across keys, secondary indexes, multi-key transactions.

## 4. Step 2: estimates
> **In one line:** storage decides the minimum number of nodes, operations per second usually decide the real number.
>
> **Picture:** count shelves for the books, then count librarians for the borrowers.

```java
public class KvEstimates {                                                      // back-of-envelope numbers for a Dynamo-style key-value store
    public static void main(String[] a) {
        long keys = 10_000_000_000L, valueB = 1_000, keyB = 50, overheadB = 100, rf = 3;
        double rawTB = keys * (valueB + keyB + overheadB) / 1e12, storedTB = rawTB * rf;
        double perNodeTB = 4.0 * 0.7;                                           // 4 TB SSD per node, filled to 70% to leave room for compaction and moves
        long nodes = (long) Math.ceil(storedTB / perNodeTB);
        long readQps = 1_000_000, writeQps = 200_000, perNodeOps = 20_000;
        long replicaOps = readQps * 2 + writeQps * rf;                          // R = 2 replicas per read, every write to 3 replicas
        System.out.printf("data: %,d keys x %,d B = %.1f TB raw, x%d replicas = %.1f TB%n", keys, valueB + keyB + overheadB, rawTB, rf, storedTB);
        System.out.printf("nodes for storage: %.1f TB / %.1f TB usable each = %d%n", storedTB, perNodeTB, nodes);
        System.out.printf("replica operations: %,d reads x2 + %,d writes x3 = %,d/s -> %d nodes at %,d ops/s each%n", readQps, writeQps, replicaOps, (replicaOps + perNodeOps - 1) / perNodeOps, perNodeOps);
        System.out.printf("network out for reads: %,d x 2 x %,d B = %.1f GB/s%n", readQps, valueB, readQps * 2.0 * valueB / 1e9);
    }
}
```

Real output (JDK 21):

```text
data: 10,000,000,000 keys x 1,150 B = 11.5 TB raw, x3 replicas = 34.5 TB
nodes for storage: 34.5 TB / 2.8 TB usable each = 13
replica operations: 1,000,000 reads x2 + 200,000 writes x3 = 2,600,000/s -> 130 nodes at 20,000 ops/s each
network out for reads: 1,000,000 x 2 x 1,000 B = 2.0 GB/s
```

What the numbers say:
- Storage alone needs only ~13 nodes, but **2.6 million replica operations per second** need ~130 nodes at 20,000 each: this store is sized by operations, not by disk.
- Reads with R = 2 double the read traffic inside the cluster; asking for only one value and a digest (hash) from the second replica cuts that bandwidth, as Cassandra does (as I know it).
- Keep disks ≤ 70% full: compaction and moving data to a new node need free space.

## 5. Step 3: the API
> **In one line:** get, put and delete with a context that carries the version.
>
> **Picture:** the borrowing slip that says which edition you saw.

```text
GET    /v1/kv/{key}?r=2                 -> 200 {values:[v1, v2?], context:"<vector clock, opaque>"}   (two values = siblings)
PUT    /v1/kv/{key}?w=2  {value, context} -> 204   (context from the last GET: "this write replaces what I saw")
DELETE /v1/kv/{key}?w=2  {context}        -> 204   (writes a tombstone)
```

Inside the cluster nodes talk RPC: `replicaWrite(key, value, clock)`, `replicaRead(key)`, `hint(targetNode, key, value)`, `merkleRange(range)`, `gossip(state)`.

## 6. Step 4: the data model
> **In one line:** each node stores rows of key → (value, version, tombstone flag, TTL), sorted on disk.
>
> **Picture:** every branch library keeps a card for each book it holds, with the edition stamp.

| Where | Key | Contents |
|---|---|---|
| Per node: commit log | append-only | every write, for crash recovery |
| Per node: memtable | key (sorted) | latest writes in memory |
| Per node: SSTables | key (sorted, immutable files) | value, vector clock (or timestamp), tombstone, expiry; with a Bloom filter and an index per file |
| Per node: hints | target node + key | writes held for a node that was down |
| Cluster metadata (gossiped) | node id | tokens (ring positions), status, heartbeat counter, data centre / rack |

## 7. Step 5: the high-level design
> **In one line:** any node can coordinate; it hashes the key, finds the N replicas on the ring, sends to all, and replies after W (or R) answers.
>
> **Picture:** you can walk into any branch; the librarian looks up which 3 branches hold your book and phones them.

```text
client ──> load balancer or token-aware client ──> coordinator (any node)
                                                      │ hash(key) → ring → preference list [A, B, C]
                                                      ├──> A ┐
                                                      ├──> B ├─ wait for W acks (write) or R answers (read)
                                                      └──> C ┘  (late answers still update; old replicas get read repair)
background: gossip (membership) · hinted handoff (replay to recovered nodes) · Merkle anti-entropy · compaction
```

## 8. Deep dive: partitioning with consistent hashing
> **In one line:** put nodes and keys on the same circle; a new node takes keys only from its neighbours, and virtual nodes even out the load.
>
> **Picture:** seats around a round table; each guest serves the plates to their left until the next guest. A new guest sits between two others and takes only part of one neighbour's plates.

Real run: 10 nodes, 200,000 keys, MD5 positions; then an 11th node joins:

```java
import java.nio.charset.StandardCharsets;                                       // getBytes
import java.security.MessageDigest;                                             // MD5
import java.util.*;                                                             // TreeMap

public class ConsistentRing {                                                   // load spread with virtual nodes, and how many keys move when a node joins
    static long h(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        long v = 0; for (int i = 0; i < 8; i++) v = (v << 8) | (d[i] & 0xFF); return v; // first 8 bytes as a signed long: a point on the ring
    }
    static TreeMap<Long, String> ring(int nodes, int vnodes) throws Exception {
        TreeMap<Long, String> r = new TreeMap<>();
        for (int n = 0; n < nodes; n++) for (int v = 0; v < vnodes; v++) r.put(h("node" + n + "#" + v), "node" + n);
        return r;
    }
    static String owner(TreeMap<Long, String> r, long k) { var e = r.ceilingEntry(k); return (e != null ? e : r.firstEntry()).getValue(); } // clockwise, wrapping around
    public static void main(String[] a) throws Exception {
        int keys = 200_000; long[] kh = new long[keys]; for (int i = 0; i < keys; i++) kh[i] = h("key:" + i);
        for (int vn : new int[]{1, 10, 100, 256}) {
            TreeMap<Long, String> r = ring(10, vn); Map<String, Integer> load = new HashMap<>();
            for (long k : kh) load.merge(owner(r, k), 1, Integer::sum);
            int max = Collections.max(load.values()), min = Collections.min(load.values());
            System.out.printf("10 nodes, %3d vnodes each: busiest node %.2fx the average, quietest %.2fx%n", vn, max / (keys / 10.0), min / (keys / 10.0));
        }
        TreeMap<Long, String> before = ring(10, 100), after = ring(11, 100); int moved = 0, movedMod = 0;
        for (int i = 0; i < keys; i++) {
            if (!owner(before, kh[i]).equals(owner(after, kh[i]))) moved++;
            if (Math.floorMod(kh[i], 10) != Math.floorMod(kh[i], 11)) movedMod++;
        }
        System.out.printf("adding node 11: ring moves %.1f%% of keys (ideal 1/11 = 9.1%%); hash mod N moves %.1f%%%n", 100.0 * moved / keys, 100.0 * movedMod / keys);
    }
}
```

Real output (JDK 21):

```text
10 nodes,   1 vnodes each: busiest node 3.38x the average, quietest 0.01x
10 nodes,  10 vnodes each: busiest node 1.42x the average, quietest 0.53x
10 nodes, 100 vnodes each: busiest node 1.18x the average, quietest 0.85x
10 nodes, 256 vnodes each: busiest node 1.10x the average, quietest 0.94x
adding node 11: ring moves 9.1% of keys (ideal 1/11 = 9.1%); hash mod N moves 91.0%
```

What it shows:
- With **one point per node**, the busiest node holds 3.4× the average and one holds almost nothing: arcs between random points are very uneven.
- 100-256 vnodes per node bring the busiest node to 1.1-1.2× the average. Vnodes also let a new node take a little from **every** node (fast, parallel streaming) and let a bigger machine own more vnodes.
- A join moves **9.1%** of keys, exactly 1/11; `hash mod N` moves 91% (almost everything), which would empty every cache and reshuffle every disk.

Dry run with a ring of 3 points (positions 10 → A, 40 → B, 70 → C on a ring of 0-99): key at 25 → next point clockwise is 40 → **B**; key at 85 → wraps to 10 → **A**. Node D joins at 55: only keys in (40, 55] move from C to D.

## 9. Deep dive: replication and quorums
> **In one line:** keep N copies on the next N distinct nodes; if every read set overlaps every write set (R + W > N), a read always meets at least one copy of the latest acknowledged write.
>
> **Picture:** a rumour told to 2 of 3 friends; if you ask any 2 of the 3, at least one of them heard it.

- **Preference list:** walk clockwise from the key and take the first N **distinct physical** nodes (skip vnodes of a node already chosen), preferably in different racks or zones.
- The coordinator sends to all N but replies after W acks; replicas that were slow still receive the write.

Real run: writes go to all 3 replicas with random delays of 1-30 ms; the client is answered after the W-th fastest; reads ask R random replicas and take the newest version:

```java
import java.util.*;                                                             // Random

public class QuorumSim {                                                        // N = 3 replicas: how often does a read miss the latest acknowledged write?
    public static void main(String[] a) {
        int n = 3; int[][] rw = {{1, 1}, {1, 2}, {2, 1}, {2, 2}, {1, 3}, {3, 1}};
        for (int[] q : rw) {
            int r = q[0], w = q[1]; Random rnd = new Random(42); int reads = 0, stale = 0;
            long[] arrive = new long[n];                                        // when replica i receives the latest write
            long now = 0, version = 0; long[] verAt = new long[n], prevVer = new long[n];
            for (int op = 0; op < 200_000; op++) {
                now += 1 + rnd.nextInt(5);                                      // ms between operations
                if (rnd.nextInt(4) == 0) {                                      // a write: the client waits for W acknowledgements
                    version++; long[] d = new long[n]; for (int i = 0; i < n; i++) d[i] = 1 + rnd.nextInt(30); // each replica's delay
                    long[] sorted = d.clone(); Arrays.sort(sorted); long ack = now + sorted[w - 1]; // acknowledged when the W-th fastest has it
                    for (int i = 0; i < n; i++) { prevVer[i] = currentVer(verAt, prevVer, arrive, i, ack); arrive[i] = now + d[i]; verAt[i] = version; }
                    now = ack;                                                  // the next operation starts after the acknowledgement
                } else {                                                        // a read asks R random replicas and takes the newest version
                    List<Integer> ids = new ArrayList<>(List.of(0, 1, 2)); Collections.shuffle(ids, rnd); long best = 0;
                    for (int k = 0; k < r; k++) best = Math.max(best, currentVer(verAt, prevVer, arrive, ids.get(k), now));
                    reads++; if (best < version) stale++;
                }
            }
            System.out.printf("R=%d W=%d (R+W %s N): %5.2f%% of reads were stale%n", r, w, r + w > n ? "> " : "<=", 100.0 * stale / reads);
        }
    }
    static long currentVer(long[] verAt, long[] prevVer, long[] arrive, int i, long t) { return t >= arrive[i] ? verAt[i] : prevVer[i]; }
}
```

Real output (JDK 21):

```text
R=1 W=1 (R+W <= N): 33.31% of reads were stale
R=1 W=2 (R+W <= N): 11.89% of reads were stale
R=2 W=1 (R+W <= N): 11.74% of reads were stale
R=2 W=2 (R+W >  N):  0.00% of reads were stale
R=1 W=3 (R+W >  N):  0.00% of reads were stale
R=3 W=1 (R+W >  N):  0.00% of reads were stale
```

What it shows:
- R + W ≤ N: reads miss the latest acknowledged write often (one in three for R = W = 1).
- R + W > N: **zero** stale reads in 200,000 operations, as the overlap rule promises.
- Typical choices: N = 3, R = W = 2 (balanced); W = 1 for "always writable" logs; R = 1 for fast reads where a little staleness is fine.
- What the rule does **not** cover (as I know it): sloppy quorums (writes went to stand-in nodes outside the preference list), concurrent writes, and partial failures where a write reached fewer than W nodes and returned an error but still landed on one replica. Quorums give "read your latest acknowledged write", not full linearizability.

## 10. Deep dive: conflicts: vector clocks vs last-write-wins
> **In one line:** a vector clock tells you whether one version came after another or whether they were written concurrently; last-write-wins just picks the larger timestamp and may throw away a real write.
>
> **Picture:** two people edit copies of the same shopping list in two rooms; when they meet, they can see neither list includes the other's change, so they combine them.

Real run of the Dynamo cart story:

```java
import java.util.*;                                                             // TreeMap, TreeSet

public class VectorClocks {                                                     // two clients edit the same cart on different replicas during a partition
    record V(Map<String, Integer> clock, Set<String> cart) {}
    static int cmp(Map<String, Integer> a, Map<String, Integer> b) {            // -1 a before b, 1 a after b, 0 equal, 2 concurrent
        boolean less = false, more = false; Set<String> ks = new TreeSet<>(a.keySet()); ks.addAll(b.keySet());
        for (String k : ks) { int x = a.getOrDefault(k, 0), y = b.getOrDefault(k, 0); if (x < y) less = true; if (x > y) more = true; }
        return less && more ? 2 : less ? -1 : more ? 1 : 0;
    }
    static V write(V base, String node, String add) {
        Map<String, Integer> c = new TreeMap<>(base.clock()); c.merge(node, 1, Integer::sum);
        Set<String> s = new TreeSet<>(base.cart()); s.add(add); return new V(c, s);
    }
    public static void main(String[] a) {
        V v0 = write(new V(new TreeMap<>(), new TreeSet<>()), "A", "milk");     // both replicas have this
        V va = write(v0, "A", "eggs");                                          // client 1 writes via replica A
        V vb = write(v0, "B", "bread");                                         // client 2 writes via replica B, concurrently
        System.out.println("v0=" + v0 + "\nva=" + va + "\nvb=" + vb);
        System.out.println("compare(v0, va) = " + cmp(v0.clock(), va.clock()) + " (v0 happened before va: va replaces it)");
        System.out.println("compare(va, vb) = " + cmp(va.clock(), vb.clock()) + " (concurrent: keep both as siblings)");
        Map<String, Integer> merged = new TreeMap<>(va.clock()); vb.clock().forEach((k, x) -> merged.merge(k, x, Math::max));
        Set<String> union = new TreeSet<>(va.cart()); union.addAll(vb.cart());
        merged.merge("A", 1, Integer::sum); V resolved = new V(merged, union);           // the next read via A merges the siblings and writes back
        System.out.println("app merge (union): " + resolved + ", after both: " + cmp(va.clock(), resolved.clock()) + "," + cmp(vb.clock(), resolved.clock()));
        System.out.println("last-write-wins: if B's wall clock is later it keeps only " + vb.cart() + ", and eggs is lost silently");
    }
}
```

Real output (JDK 21):

```text
v0=V[clock={A=1}, cart=[milk]]
va=V[clock={A=2}, cart=[eggs, milk]]
vb=V[clock={A=1, B=1}, cart=[bread, milk]]
compare(v0, va) = -1 (v0 happened before va: va replaces it)
compare(va, vb) = 2 (concurrent: keep both as siblings)
app merge (union): V[clock={A=3, B=1}, cart=[bread, eggs, milk]], after both: -1,-1
last-write-wins: if B's wall clock is later it keeps only [bread, milk], and eggs is lost silently
```

Dry run of the comparison:
1. v0 `{A:1}` vs va `{A:2}`: every counter of v0 is ≤ va's and one is smaller → v0 is older; keep only va.
2. va `{A:2}` vs vb `{A:1, B:1}`: va is bigger on A, vb is bigger on B → **concurrent**: keep both as siblings and return both on the next read.
3. The application merges (union of items) and writes back with the merged clock `{A:3, B:1}`, which is after both.

Trade-offs:
- Vector clocks: no lost writes, but clients must merge siblings, and the union merge can bring back items that were deleted (Dynamo's cart famously could resurrect removed items, as I know it). Clocks grow with the number of coordinators; Dynamo truncated old entries.
- LWW (Cassandra's default, as I know it): simple, no siblings; but clock skew between servers decides who wins, and one of two concurrent writes is **silently lost**.
- CRDTs (sets, counters with built-in merge rules) give automatic merges without losing adds; see [Day 21](day-21-collaborative-editing-google-docs.md).

## 11. Deep dive: sloppy quorum and hinted handoff
> **In one line:** when a replica is down, write to the next healthy node with a note, and hand the data back when the replica returns.
>
> **Picture:** a neighbour keeps your parcel while you're away, with a sticky note "for flat 3B".

- Preference list for key k is [A, B, C]; C is down. The coordinator writes to A, B and **D** (the next node on the ring), with the hint "belongs to C". W = 2 is met by A and B (or A and D).
- When gossip says C is back, D replays the hinted writes to C and deletes them.
- Gains: writes stay available. Costs: during the outage, a read with R = 2 from [B, C] after C returns but before the hint is replayed can be stale; hints have a time limit (if C is down longer, anti-entropy must repair it).

## 12. Deep dive: anti-entropy with Merkle trees
> **In one line:** compare hashes from the top of a tree and walk down only where they differ, so two replicas find 5 differences among a million keys by exchanging about 100 hashes.
>
> **Picture:** two people checking a 1,000-page book for typos by comparing a checksum of each half, then each quarter, only where they disagree.

Real run: two replicas of 1,000,000 keys; replica 2 missed 5 updates; 4,096 leaf buckets:

```java
import java.util.*;                                                             // Random, TreeSet

public class MerkleSync {                                                       // anti-entropy: find the few differing keys by comparing hashes top-down
    static final int LEAVES = 1 << 12;                                          // 4,096 key ranges (buckets)
    static long[] tree(long[] keyHash, long[] val) {                            // a heap-shaped tree: node i has children 2i, 2i+1; leaves at LEAVES..2*LEAVES-1
        long[] t = new long[2 * LEAVES];
        for (int i = 0; i < keyHash.length; i++) { int b = (int) Math.floorMod(keyHash[i], LEAVES); t[LEAVES + b] += mix(keyHash[i] * 31 + val[i]); } // order-free sum per bucket
        for (int i = LEAVES - 1; i >= 1; i--) t[i] = mix(t[2 * i] * 1_000_003 + t[2 * i + 1]);
        return t;
    }
    static long mix(long x) { x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; return x ^ (x >>> 33); } // a strong 64-bit mixer
    public static void main(String[] a) {
        int n = 1_000_000; Random r = new Random(24); long[] kh = new long[n], v1 = new long[n], v2;
        for (int i = 0; i < n; i++) { kh[i] = mix(i); v1[i] = r.nextLong(); }
        v2 = v1.clone(); Set<Integer> changed = new TreeSet<>(); while (changed.size() < 5) { int i = r.nextInt(n); changed.add(i); v2[i]++; } // replica 2 missed 5 updates
        long[] t1 = tree(kh, v1), t2 = tree(kh, v2); int compared = 0; Deque<Integer> st = new ArrayDeque<>(List.of(1)); List<Integer> bad = new ArrayList<>();
        while (!st.isEmpty()) {                                                 // walk down only where hashes differ
            int i = st.pop(); compared++;
            if (t1[i] == t2[i]) continue;
            if (i >= LEAVES) bad.add(i - LEAVES); else { st.push(2 * i); st.push(2 * i + 1); }
        }
        int keysInBad = 0; for (int i = 0; i < n; i++) if (bad.contains((int) Math.floorMod(kh[i], LEAVES))) keysInBad++;
        System.out.printf("%,d keys, 5 differ: compared %d hashes, found %d differing buckets holding %d keys to send%n", n, compared, bad.size(), keysInBad);
        System.out.printf("without a tree: send or compare all %,d key hashes (%.1f MB at 16 B each)%n", n, n * 16 / 1e6);
    }
}
```

Real output (JDK 21):

```text
1,000,000 keys, 5 differ: compared 99 hashes, found 5 differing buckets holding 1214 keys to send
without a tree: send or compare all 1,000,000 key hashes (16.0 MB at 16 B each)
```

What it shows:
- The walk compared **99 hashes** (the root, the differing branches down all 12 levels, and the equal siblings next to them) and found the 5 buckets.
- Only those buckets' keys (~1,200, about 244 per bucket) need to be compared or sent, instead of all 1,000,000 key hashes (16 MB).
- More leaves = smaller buckets to send but a bigger tree to keep up to date. Each node keeps one tree per key range it owns, so ranges can be compared with each replica separately.
- The bucket hash here is an order-free sum of per-key hashes, so it can be updated on every write without rebuilding.

## 13. Deep dive: gossip membership and failure detection
> **In one line:** every second each node tells one random node what it knows (who is alive, their heartbeat counters, their ring positions); news reaches everyone in about log(N) rounds.
>
> **Picture:** a rumour in a school: each child who knows tells one random friend at every break; after a handful of breaks the whole school knows.

Real run of push gossip:

```java
import java.util.*;                                                             // Random, BitSet

public class GossipSpread {                                                     // push gossip: each informed node tells one random node per round
    public static void main(String[] a) {
        for (int n : new int[]{100, 1_000, 10_000, 100_000}) {
            Random r = new Random(7); int total = 0, trials = 20, worst = 0;
            for (int t = 0; t < trials; t++) {
                BitSet know = new BitSet(n); know.set(0); int count = 1, rounds = 0;
                while (count < n) {
                    rounds++; int[] senders = know.stream().toArray();          // everyone informed at the start of the round
                    for (int s : senders) { int to = r.nextInt(n); if (!know.get(to)) { know.set(to); count++; } }
                }
                total += rounds; worst = Math.max(worst, rounds);
            }
            System.out.printf("%,7d nodes: %.1f rounds on average (worst %d); log2(N) + ln(N) = %.1f%n", n, total / (double) trials, worst, Math.log(n) / Math.log(2) + Math.log(n));
        }
    }
}
```

Real output (JDK 21):

```text
    100 nodes: 12.0 rounds on average (worst 14); log2(N) + ln(N) = 11.2
  1,000 nodes: 17.6 rounds on average (worst 20); log2(N) + ln(N) = 16.9
 10,000 nodes: 23.9 rounds on average (worst 27); log2(N) + ln(N) = 22.5
100,000 nodes: 29.3 rounds on average (worst 31); log2(N) + ln(N) = 28.1
```

What it shows:
- Rounds grow with **log N**: 100 nodes ~12 rounds, 100,000 nodes ~29; at one round per second a 1,000-node cluster learns of a change in under 20 s.
- The measured rounds match the textbook estimate log₂ N + ln N for push gossip within 1-2 rounds.
- Failure detection: a node whose heartbeat counter hasn't increased for a while is **suspected**; Cassandra uses a phi-accrual detector that turns "how late is this heartbeat compared with usual" into a suspicion level (as I know it). Permanent removal is an operator decision, so a short network blip doesn't reshuffle data.
- Seed nodes: a few well-known addresses new nodes gossip with first, so the cluster doesn't split into islands.

## 14. Deep dive: the storage engine on each node
> **In one line:** append the write to a log, put it in a sorted memory table, flush full tables to immutable sorted files, and merge files in the background.
>
> **Picture:** writing each new card on a notepad (log), keeping a sorted pile on the desk (memtable), filing full piles as boxes (SSTables), and now and then merging boxes and throwing out old cards (compaction).

- **Write path:** commit log append (sequential, fast) → memtable (a sorted map) → ack. When the memtable is big (e.g. 64-256 MB), flush it as an SSTable.
- **Read path:** memtable → SSTables from newest to oldest; each SSTable's **Bloom filter** skips files that can't contain the key, and a sparse index finds the block. Many SSTables = slower reads; that's why compaction exists.
- **Compaction strategies (as I know them):** size-tiered (merge files of similar size: cheap writes, more space and slower reads) vs leveled (keep levels with non-overlapping ranges: faster reads, more write I/O).
- **Deletes are tombstones,** kept for a grace period (Cassandra's default `gc_grace_seconds` is 10 days, as I know it) so replicas that were down learn about the delete; if a replica is down longer than that, deleted data can come back ("zombie" rows), so repairs must run within that period.
- This is the LSM tree; [LLD Day 20](../low-level-design/day-20-kv-store-with-ttl.md) builds a single-node store with TTLs.

## 15. Deep dive: tunable consistency, multi-region and failures
> **In one line:** choose R and W per request, choose replica placement per data centre, and plan for each kind of failure.
>
> **Picture:** for a passport you insist on the original (strong); for a menu, a photocopy will do (eventual).

| Choice | Effect |
|---|---|
| R = W = QUORUM (2 of 3) | reads see the latest acknowledged write; survives one replica down |
| W = 1, R = 1 | fastest and most available; stale reads likely |
| W = ALL | durable on every replica; one replica down blocks writes |
| LOCAL_QUORUM per data centre | quorum inside the local region only, replicating to the other region asynchronously |
| Lightweight transactions (Paxos per key) | compare-and-set for a few keys (usernames), much slower |

Failures:
- **Node crash:** commit log replay on restart; hints and anti-entropy fill the gap.
- **Disk lost:** replace the node; it streams its ranges from the other replicas (vnodes make this parallel).
- **Network partition:** AP mode keeps both sides writable (siblings/LWW decide later); CP mode refuses requests that can't reach a quorum.
- **Hot key:** one key's replicas are overloaded whatever the hashing; cache it in front, or split it (e.g. `counter#0..#9` summed on read).
- **Clock skew (LWW):** run NTP and alert on skew; or use vector clocks or CRDTs for data where lost writes matter.

## 16. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `MessageDigest.getInstance("MD5").digest(bytes)` | runs the MD5 compression function over 64-byte blocks, returns 16 bytes | any well-mixed hash; MD5 is fine for placement, not for security | O(bytes) |
| `TreeMap.ceilingEntry(k)` | red-black tree walk to the smallest key ≥ k | binary search in a sorted array of ring points | O(log points) |
| `TreeMap.firstEntry()` | the leftmost node: the wrap-around for keys past the last point | `points[0]` | O(log points) |
| `Math.floorMod(x, m)` | remainder with the sign of m (0..m − 1 for m > 0) | `((x % m) + m) % m` | O(1) |
| `BitSet` | a `long[]` with one bit per index; `stream()` walks the set bits with `Long.numberOfTrailingZeros` | `boolean[]` using 64× less memory | O(n / 64) to scan |
| `Collections.shuffle(list, rnd)` | Fisher-Yates: swap each position with a random earlier one | `for i from n-1 down to 1: swap(i, rnd(i+1))` | O(n) |
| `Map.merge(k, v, f)` | put v if absent, else put f(old, v) | `m.put(k, m.containsKey(k) ? f(m.get(k), v) : v)` | O(1) average (O(log n) for TreeMap) |
| `ArrayDeque` as a stack (`push`/`pop`) | a circular array; push/pop at the head | an array with a top index | O(1) amortised |

## 17. Common mistakes
> **In one line:** the slips that lose marks or data.
>
> **Picture:** the potholes on the road to a good design.

1. **`hash(key) mod N` for placement.** Adding one node moves almost every key (91% measured).
2. **No virtual nodes.** Uneven arcs: one node with 3× the load.
3. **Replicas on vnodes of the same machine or rack.** One failure takes out two copies; choose distinct physical nodes and racks.
4. **Claiming R + W > N makes it linearizable.** It doesn't cover sloppy quorums, failed writes that partly landed, or concurrent writes.
5. **LWW without thinking about clocks.** Skewed clocks silently drop writes.
6. **Forgetting tombstones.** A plain delete lets an old replica bring the value back.
7. **Never running repair.** Hints expire; without Merkle anti-entropy replicas drift forever.
8. **A master node "for coordination".** Becomes a single point of failure; gossip and the ring need none.
9. **Filling disks to 95%.** Compaction and streaming need room; keep about 30% free.
10. **Ignoring hot keys.** Hashing spreads keys, not traffic.

## 18. Every-corner checklist
> **In one line:** questions to answer before you say "done".
>
> **Picture:** the pilot's checklist.

- How is a key placed, and how many keys move on a join or a leave?
- Which N nodes hold a key, in which racks/zones?
- What R and W by default, and can a caller change them?
- What happens to a write when a replica is down (sloppy quorum, hints, how long kept)?
- How are concurrent writes detected and resolved (vector clocks, LWW, CRDTs)?
- How do replicas repair (read repair, Merkle anti-entropy, how often)?
- How are deletes handled (tombstones, grace period, repair inside it)?
- How do nodes learn membership and detect failures (gossip, seeds, phi detector)?
- What does the storage engine do on write, read, flush and compaction?
- What about hot keys, large values, multi-region and clock skew?

## 19. Interview questions with answers
> **In one line:** short answers that show you understand the trade-offs.
>
> **Picture:** the whiteboard round.

1. **Why consistent hashing?** A join or leave moves only ~1/N of the keys; `mod N` moves almost all.
2. **Why virtual nodes?** Even load, faster rebuilds (data streams from many nodes), weights for bigger machines.
3. **What does R + W > N guarantee?** Every read quorum overlaps every write quorum, so a read sees at least one replica with the latest acknowledged write (under strict quorums).
4. **N = 3, how do you survive one node down for reads and writes?** R = W = 2.
5. **Vector clock vs timestamp?** A vector clock can say "concurrent"; a timestamp always picks one and may lose a write.
6. **What is hinted handoff?** A stand-in node stores writes for a down replica and replays them when it returns.
7. **What is read repair?** The coordinator notices an old version among the R answers and writes the newest back to that replica.
8. **How do replicas find differences cheaply?** Merkle trees per key range; compare top-down, transfer only differing leaves.
9. **How does a node learn the cluster state?** Gossip every second with a random peer; spreads in O(log N) rounds.
10. **Why are writes fast in an LSM engine?** Append to the commit log and insert into memory; no random disk writes.
11. **Why can deleted data come back?** A replica missed the tombstone and the tombstone was purged after the grace period; then repair copies the old value back.
12. **AP or CP for a shopping cart? For a bank balance?** Cart: AP with merges (always accept "add"). Balance: CP (quorum or consensus, refuse rather than diverge).

## 20. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **After adding 5 nodes, one old node is at 90% disk.** Too few vnodes (or uneven tokens): rebalance with more vnodes, then run cleanup on old nodes to delete ranges they no longer own.
2. **Users see an item they removed reappear in their cart.** Siblings merged with a union brought back the removed item; store removes as tombstone entries in the merge (an OR-set CRDT).
3. **A replica was down 2 weeks; after it rejoined, deleted rows came back.** Longer than the tombstone grace period. Rebuild that node from scratch instead of rejoining it; run repairs more often than the grace period.
4. **p99 read latency doubled.** Too many SSTables per read (compaction behind) or a hot partition; check SSTables per read, Bloom filter false-positive rate and the hottest keys.
5. **Writes with W = 2 fail during a rolling restart.** Two of three replicas restarted together; restart one per replica set at a time (rack-aware order).
6. **Two regions both accepted a change to the same profile.** LWW picked one by timestamp and the other was lost; for such fields use per-field merges or route writes for a user to their home region.
7. **The cluster thinks a healthy node is down every few minutes.** GC pauses delay its heartbeats; tune GC, raise the phi threshold, don't remove nodes automatically.
8. **A celebrity's key gets 200,000 reads/s.** Replicas of one key can't spread that; add a cache in front, or read with R = 1 from any replica.

## 21. Practice tasks
> **In one line:** the 12-problem set is [day-24-practice-problems.md](day-24-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A (questions with model answers), Part B (estimates and trade-offs) and Part C (Java: the preference list on a ring with vnodes, vector clock comparison and merge, quorum overlap, hinted handoff replay, a Merkle diff, an LSM read through memtable and SSTables with tombstones).

## 22. Quick revision
> **In one line:** a distributed key-value store on one card.
>
> **Picture:** the sticky note on the monitor.

- Ring + vnodes: a join moves ~1/N of the keys; 100+ vnodes even the load.
- N replicas on distinct nodes/racks; R + W > N → reads overlap writes; N = 3, R = W = 2.
- Vector clocks detect concurrency (siblings, app merge); LWW is simple and lossy.
- Sloppy quorum + hinted handoff keep writes available; Merkle anti-entropy and read repair heal replicas.
- Gossip spreads membership in O(log N) rounds; phi-accrual suspects, humans remove.
- LSM per node: commit log → memtable → SSTables (+ Bloom filters) → compaction; deletes are tombstones with a grace period.
