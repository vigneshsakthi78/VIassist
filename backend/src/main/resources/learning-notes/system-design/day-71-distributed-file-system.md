# System Design Day 71: A Distributed File System (GFS/HDFS-style: how 20 PB on 417 servers is run by one master that keeps every file and chunk in 46.2 GB of memory; 64 MiB chunks with 3 replicas, leases, version numbers and pipelined writes; replica placement: random placement loses 22.4 chunks when a rack fails, rack-aware placement loses none, but either loses data when 3 random servers die in about 0.55% of trials, while copysets lose data in about 0.0005–0.0015% of trials, at the price of re-replication that took 697 s instead of 4 s; record append is at least once: at 1% replica failures, every replica held about 2.0% duplicates and 1% padding that readers must skip; timed: a namespace lookup took 264–317 ns in a hash map against 1445–1800 ns in a sorted map, but listing a directory took 67–125 ms against 17.0–23.0 µs)

**Goal:**
- Design a file system for very large files spread over hundreds or thousands of servers. It has **one master** for the namespace and chunk locations, **chunkservers** that hold **64 MiB chunks** in 3 replicas, a write path with **leases** and **version numbers**, **record append** for many concurrent writers, and automatic **re-replication** when servers die.
- Know the trade-offs: one master against a sharded namespace, chunk size against metadata size and hot spots, replica placement against rack failures, simultaneous failures and recovery time, and relaxed consistency against simpler, faster appends.
- Ready for: "Design GFS / HDFS", "Why one master, and how is it not a bottleneck?", "Why 64 MB chunks?", "How are replicas placed?", "What happens when a chunkserver dies?", "What does at-least-once record append mean for readers?", "Why do small files hurt HDFS?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No cluster was involved: the sizes, rates and failure probabilities are assumptions fed to arithmetic and simulations. What I say about GFS, HDFS, Colossus, Ceph and copyset replication is as I know them.
- `DfsEstimates`, `PlacementSim` and `AppendSim` print the same output every run: the same md5 on 6 runs (`021d7cc9`, `41e7d772` and `905315d2`), and the pasted output is a 7th. Their randomness is seeded.
- `MasterBench` times an in-memory namespace; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Its counts and its check that both ways of listing a directory agree don't depend on timing and were the same in every run.
- **What I changed after a run:**
  - **PlacementSim's layout.** My first version printed one wide table whose rack column summed the chunks lost over all 20 rack failures (448 for random placement). I split it into one small table per question and report the loss per rack failure (22.4). The simulation and its numbers didn't change.
  - **AppendSim's last check.** The first version only checked that acknowledged records were on every replica. At p = 5% it showed 100,000 distinct records on each replica although the client had given up on one. I added a line that counts records a reader can see after the client was told the append failed (1 at p = 5%), because that is a real property of the design.
  - **MasterBench's directories.** The first layout gave the listed directory 1 file at 100,000 files and 20 at 2,000,000; I changed the path scheme so every directory holds 50 files at both sizes.
  - **Two compile errors** in `MasterBench` from my own edits (a comment that swallowed a brace, then a lost variable); fixed before any timed run.
- **What the runs showed:**
  - **Scale:** 20 PB × 3 replicas on servers of 144 TB usable is 417 servers. The master holds 298.0 million chunks (26.2 GB) and 100 million files (20.0 GB): 46.2 GB, which fits in one machine's memory. The same 20 PB as 1 MB files is 20 billion files and 4.0 TB of metadata, which doesn't.
  - **Failures:** about 0.3 disk failures a day and 0.3 server failures a week. Re-replicating a dead server's 144 TB at 50 MB/s per sender takes 1.9 h when 416 servers share the work, 8.0 h with 100, 3.3 days with 10, and 16.7 days with 2.
  - **Placement** (600 servers in 20 racks, 200,000 chunks): random placement lost 22.4 chunks per rack failure and rack-aware placement 0. With 3 random servers failing at once, both lost data in about 0.55% of trials (one chunk each time). Copysets with scatter width 2 lost data in 0.0005% of trials, but about 1,000 chunks at once, and needed 697 s to re-replicate a dead server instead of 4–5 s. Scatter width 10 sat between them: 0.0015%, about 200 chunks, 138 s.
  - **Record append:** at replica failure rates of 0.1%, 1% and 5%, every replica held about 0.2%, 2.0% and 9.9% duplicate records and 0.1%, 1.0% and 5.1% padding or garbage slots. Readers that skip garbage and drop duplicate ids read exactly the 100,000 records, plus, at 5%, one record whose append the client was told had failed.
  - **Timed:** a lookup in a hash map of 2,000,000 paths took 264–317 ns against 1445–1800 ns in a sorted map. Listing a 50-file directory took 67–125 ms by scanning the hash map and 17.0–23.0 µs as a sorted range. Creating files under one global lock ran at 4.24–5.58 M/s with one thread and 1.57–1.80 M/s with 8; a concurrent map ran at 3.57–4.67 and 6.89–8.46 M/s.
- It builds on [Day 15](day-15-file-storage.md) (file sync, the user-facing cousin), [Day 61](day-61-object-storage-service.md) (object storage, durability and erasure coding), [Day 69](day-69-distributed-batch-processing-engine.md) (the batch engine that reads from this file system), [Day 38](day-38-distributed-lock-leader-election.md) (electing a master), and LLD [Day 50](../low-level-design/day-50-lease-lock-with-fencing-tokens.md) (leases and fencing, the primary's lease here).

---

## 1. The problem
> **In one line:** store files of gigabytes to terabytes over hundreds of cheap servers where some disk fails every few days, and stream them fast to many readers and appenders.
>
> **Picture:** a huge library where books are split into numbered booklets, each booklet copied onto three shelves in different rooms, with one librarian's card catalogue saying where every booklet is.

Batch jobs (Day 69) read and write huge files: crawls, logs, intermediate results. One disk can't hold them, one server can't serve them fast enough, and among hundreds of servers something is always broken. A distributed file system splits each file into large **chunks**, keeps several **replicas** of each chunk on different servers, and keeps the **namespace** (directories, files, which chunks make each file) on a **master**. Clients ask the master where a chunk is, then read and write the data directly with the chunkservers, so the master stays out of the data path. The design bets on big files, streaming reads and appends, not random overwrites, and on software that tolerates duplicates and replaces failed hardware automatically.

## 2. Key definitions
> **In one line:** the vocabulary of a GFS-style file system.
>
> **Picture:** the labels in the library: catalogue, booklet, shelf, and the librarian's rules.

- **Master (HDFS: NameNode):** holds the namespace, the file-to-chunk mapping, and where each chunk's replicas are; decides placement, leases and re-replication.
- **Chunkserver (HDFS: DataNode):** stores chunks as local files and serves reads and writes; reports its chunks to the master.
- **Chunk (HDFS: block):** a fixed-size piece of a file, 64 MiB in GFS (as I know it, 128 MiB by default in HDFS), named by a globally unique **chunk handle**.
- **Replica:** one copy of a chunk; normally 3, on different servers and racks.
- **Lease:** the master gives one replica, the **primary**, the right to order writes to a chunk for a time (60 s in GFS, as I know it), renewed while writes go on.
- **Chunk version number:** increased by the master each time it grants a new lease, so a replica that missed writes while down is detected as **stale**.
- **Record append:** "append this record somewhere at the end and tell me the offset"; at least once, atomic per record.
- **Defined / consistent:** a region is **consistent** if every replica has the same bytes, and **defined** if it is consistent and holds exactly what one writer wrote.
- **Scatter width:** how many other servers hold copies of a given server's chunks; it sets how fast that server can be re-replicated.
- **Copyset:** a set of servers holding all replicas of some chunk; losing every server of any copyset loses data.

## 3. Step 1: requirements
> **In one line:** huge files, streaming reads, concurrent appends, automatic recovery; low latency and small files are not the target.
>
> **Picture:** the library's promises: any booklet can be fetched fast in bulk, many people can add pages to a book at once, and a burnt shelf is quietly recopied.

**Functional:**
- A hierarchical namespace: create, delete, rename, list, open, close; permissions.
- Read a range of a file; write at an offset; **record append** by many clients at once.
- Snapshot a file or directory cheaply.
- Report and repair: detect dead servers and corrupt chunks, re-replicate, rebalance.

**Non-functional (assumed):**
- 20 PB of files, 100 million files, mostly 100 MB to many GB; 50 GB/s of aggregate reads.
- Commodity servers: a disk failure every few days and a server failure every few weeks are normal (section 4).
- Throughput over latency: a read can take tens of milliseconds to start.
- No data loss from any single rack failure; a dead server's data back to 3 replicas within hours.

## 4. Step 2: estimates
> **In one line:** server count from raw bytes, master memory from chunks and files, and recovery time from how many servers share the copying.
>
> **Picture:** the librarian's sums: how many shelves, how big the catalogue, and how long to recopy a burnt shelf.

```java
public class DfsEstimates {                                                     // Day 71: sizing a GFS/HDFS-style distributed file system (every input is an assumption written here)
    public static void main(String[] a) {
        double data = 20e15, rf = 3, chunk = 64 * 1048576.0, disk = 16e12, disks = 12, fill = 0.75;
        System.out.println("Capacity");
        double raw = data * rf, perServer = disk * disks * fill; long servers = (long) Math.ceil(raw / perServer);
        System.out.printf("  %.0f PB of files x %.0f replicas = %.0f PB raw; a server holds %d x %.0f TB at %.0f%% full = %.0f TB, so %d servers%n", data / 1e15, rf, raw / 1e15, (int) disks, disk / 1e12, fill * 100, perServer / 1e12, servers);
        System.out.println("Master metadata (one master, all in memory)");
        double chunks = data / chunk, perChunk = 64 + rf * 8, files = 100e6, perFile = 200;
        System.out.printf("  %.1f million chunks of 64 MiB x %.0f B (handle, version, 3 locations) = %.1f GB%n", chunks / 1e6, perChunk, chunks * perChunk / 1e9);
        System.out.printf("  %.0f million files x %.0f B (path, attributes, chunk list) = %.1f GB; total %.1f GB%n", files / 1e6, perFile, files * perFile / 1e9, (chunks * perChunk + files * perFile) / 1e9);
        double small = 1e6, smallFiles = data / small;
        System.out.printf("  the same 20 PB as 1 MB files: %.0f billion files, %.1f TB of file metadata: no longer fits one master%n", smallFiles / 1e9, smallFiles * perFile / 1e12);
        System.out.println("Failures (assumed rates)");
        double afrDisk = 0.02, afrServer = 0.04, nd = servers * disks;
        System.out.printf("  %,.0f disks at %.0f%% a year: %.1f disk failures a day; %d servers at %.0f%% a year: %.1f server failures a week%n", nd, afrDisk * 100, nd * afrDisk / 365, servers, afrServer * 100, servers * afrServer / 52);
        System.out.println("Re-replicating one dead server's data (each server copies at 50 MB/s, throttled to protect clients)");
        double bw = 50e6, lost = perServer;
        for (int partners : new int[] { (int) servers - 1, 100, 10, 2 }) {
            double s = lost / (partners * bw);
            System.out.printf("  %3d servers hold the other replicas: %8.0f s (%s)%n", partners, s, s < 172800 ? String.format("%.1f h", s / 3600) : String.format("%.1f days", s / 86400));
        }
        System.out.println("Throughput");
        double reads = 50e9, nic = 25e9 / 8;
        System.out.printf("  %.0f GB/s of reads over %d servers = %.0f MB/s each, against %.0f MB/s of NIC and %.1f GB/s of disks%n", reads / 1e9, servers, reads / servers / 1e6, nic / 1e6, disks * 150e6 / 1e9);
    }
}
```

Real output (JDK 21):

```text
Capacity
  20 PB of files x 3 replicas = 60 PB raw; a server holds 12 x 16 TB at 75% full = 144 TB, so 417 servers
Master metadata (one master, all in memory)
  298.0 million chunks of 64 MiB x 88 B (handle, version, 3 locations) = 26.2 GB
  100 million files x 200 B (path, attributes, chunk list) = 20.0 GB; total 46.2 GB
  the same 20 PB as 1 MB files: 20 billion files, 4.0 TB of file metadata: no longer fits one master
Failures (assumed rates)
  5,004 disks at 2% a year: 0.3 disk failures a day; 417 servers at 4% a year: 0.3 server failures a week
Re-replicating one dead server's data (each server copies at 50 MB/s, throttled to protect clients)
  416 servers hold the other replicas:     6923 s (1.9 h)
  100 servers hold the other replicas:    28800 s (8.0 h)
   10 servers hold the other replicas:   288000 s (3.3 days)
    2 servers hold the other replicas:  1440000 s (16.7 days)
Throughput
  50 GB/s of reads over 417 servers = 120 MB/s each, against 3125 MB/s of NIC and 1.8 GB/s of disks
```

What the numbers say:
- **The master fits in memory** at this scale: 46.2 GB for 298 million chunks and 100 million files. That's why one master works. It answers every metadata request from memory, and it's out of the data path.
- **Chunk size sets the metadata:** 64 MiB chunks give 298 million entries. 1 MiB chunks would give 64 times as many, about 1.7 TB, which no single master holds. Big chunks also mean fewer master requests per gigabyte read.
- **Small files break it:** the same bytes as 1 MB files are 20 billion files and 4.0 TB of file metadata. That's the "small files problem" of HDFS: pack them into bigger container files (as I know it, HAR or SequenceFiles), or use a store with a sharded namespace.
- **Failures are routine:** a disk about every 3 days and a server about every 3 weeks at this size, and far more often in clusters of thousands. Recovery has to be automatic and parallel.
- **Recovery time is scatter width:** 144 TB copied by 416 senders at 50 MB/s each takes 1.9 h, by 10 senders 3.3 days. Section 8 shows why spreading a server's chunks widely is what makes it fast.
- **Reads spread well:** 50 GB/s over 417 servers is 120 MB/s each, far below a 25 Gb/s NIC (3,125 MB/s) and 12 disks (1.8 GB/s). Hot chunks are the real risk (section 13).

## 5. Step 3: the API
> **In one line:** a file API for clients, and a small RPC set between the client, the master and the chunkservers.
>
> **Picture:** the forms at the library desk, and the slips the librarian passes to the shelf keepers.

```text
client library (what applications call)
  create(path) / delete(path) / rename(src, dst) / list(dir) / snapshot(src, dst)
  open(path) → handle;  read(handle, offset, len) → bytes;  write(handle, offset, bytes)
  recordAppend(handle, record ≤ 16 MiB) → offset          // at least once; the offset of the copy that succeeded on every replica
                                                         // (a quarter of a chunk: GFS's limit, as I know it, so padding wastes at most 25%)

client → master
  lookup(path, chunkIndex) → { handle, version, replicas[3], primary, leaseExpiry }   // cached by the client
  allocate(path) → new chunk { handle, replicas }                                       // when the last chunk is full
client → chunkservers
  pushData(handle, dataId, bytes) → along a chain of replicas, pipelined
  write(handle, dataId, offset) / append(handle, dataId) → to the primary, which orders and forwards to secondaries
chunkserver → master
  heartbeat { chunks held + versions, free space, load } → { delete these, copy these }
```

## 6. Step 4: the data model
> **In one line:** namespace and chunk mapping on the master (logged and checkpointed); chunk locations rebuilt from chunkserver reports; data and checksums on the chunkservers.
>
> **Picture:** the catalogue (written in ink and journaled), a pencil list of shelves that the keepers keep correcting, and the booklets with their seals.

| Data | Key | Where | Notes |
|---|---|---|---|
| namespace | full path | master memory; operation log + checkpoints on disk, replicated | as I know it, GFS keeps a flat path → metadata table with prefix compression, and locks along the path |
| file → chunks | path, chunk index | same | a list of chunk handles; a 1 GB file has 16 |
| chunk metadata | chunk handle | same | version number, replica count wanted, lease holder and expiry |
| chunk locations | chunk handle | master memory only | not persisted: rebuilt from heartbeats at startup, since chunkservers are the truth about what is on their disks |
| chunk data | handle | chunkserver local file | up to 64 MiB, allocated lazily so a small last chunk takes little space |
| checksums | handle, 64 KiB block | chunkserver memory + log | as I know it, 32 bits per 64 KiB block, verified on every read |
| operation log | sequence number | master disk + remote replicas | a metadata change is acknowledged only after it is logged locally and remotely |

## 7. Step 5: the high-level design
> **In one line:** one master for metadata, many chunkservers for data, and clients that go to the master once and then talk to the chunkservers directly.
>
> **Picture:** the librarian points you to the shelves; you fetch the booklets yourself.

```text
                      ┌──────────────────────────────── master ───────────────────────────────┐
  client ──lookup───▶ │ namespace + file→chunks (memory)   chunk locations (from heartbeats)   │
  (caches answers)    │ leases, versions                   placement, re-replication, rebalance│
         ◀── handle,  │ operation log ──▶ local disk + remote log replicas; checkpoints         │
             replicas └───────────────▲──────────────────────────────────────▲────────────────┘
                                      │ heartbeats, chunk reports           │ shadow masters replay the log (read-only)
   data flow (pipelined chain)        │
  client ──▶ CS-a (rack 1) ──▶ CS-b (rack 7) ──▶ CS-c (rack 7)
  control: client ──write/append──▶ primary (holds the lease) ──order + forward──▶ secondaries ──ack──▶ primary ──▶ client
```

- **Reads:** the client turns (file, byte offset) into a chunk index, asks the master once for the handle and replica locations, caches them, and reads from the nearest replica. The master answers many chunks per request, so a large sequential read costs few master calls.
- **Writes:** the client pushes the data to all replicas along a chain, each server forwarding as it receives, so every link carries the data once and the client's own NIC isn't split three ways. Then it sends the write request to the **primary**. The primary picks the order (serial numbers), applies it, and forwards the order to the secondaries. It answers success only when every replica applied it.
- **The master's jobs in the background:** placement of new chunks, re-replication when a replica is lost, rebalancing disks, garbage collection of deleted files and orphaned chunks, and detecting stale replicas by version number.
- **Master durability:** every metadata change goes to the operation log before it's acknowledged, the log is replicated to other machines, and the master checkpoints its state so a restart replays only the log after the last checkpoint. As I know it, GFS used an external monitor to restart a failed master elsewhere, and HDFS later added active/standby NameNodes sharing the log through a quorum of JournalNodes.

## 8. Deep dive: where the replicas go
> **In one line:** spread replicas across racks to survive a rack failure, and choose how many server groups to use: few groups lose data rarely but in big batches and recover slowly; many groups recover fast but almost any 3 failures lose something.
>
> **Picture:** copying each booklet onto shelves in different rooms, and deciding whether every shelf shares booklets with every other shelf or only with two fixed partners.

```java
import java.util.*;

public class PlacementSim {                                                     // where to put 3 replicas of each chunk: what a rack failure, a few simultaneous server failures, and re-replication cost under each policy
    static final int RACKS = 20, PER_RACK = 30, N = RACKS * PER_RACK, CHUNKS = 200_000;
    static int rack(int s) { return s / PER_RACK; }
    static long key(int[] t) { int[] c = t.clone(); Arrays.sort(c); return ((long) c[0] * N + c[1]) * N + c[2]; }
    interface Policy { int[] place(Random r); }
    static Policy random() { return r -> { int a = r.nextInt(N), b, c; do b = r.nextInt(N); while (b == a); do c = r.nextInt(N); while (c == a || c == b); return new int[] { a, b, c }; }; }
    static Policy rackAware() {                                                 // HDFS's default, as I know it: one replica on the writer's server, two on one other rack
        return r -> { int a = r.nextInt(N), ra = rack(a), rb; do rb = r.nextInt(RACKS); while (rb == ra); int b = rb * PER_RACK + r.nextInt(PER_RACK), c; do c = rb * PER_RACK + r.nextInt(PER_RACK); while (c == b); return new int[] { a, b, c }; };
    }
    static Policy copysets(int perms, long seed) {                              // copyset replication, as I know it: a few fixed groups of 3 servers on 3 racks; each chunk goes to one whole group
        Random g = new Random(seed); List<int[]> sets = new ArrayList<>();
        for (int p = 0; p < perms; p++) {
            List<List<Integer>> byRack = new ArrayList<>(); for (int k = 0; k < RACKS; k++) { List<Integer> l = new ArrayList<>(); for (int i = 0; i < PER_RACK; i++) l.add(k * PER_RACK + i); Collections.shuffle(l, g); byRack.add(l); }
            List<Integer> order = new ArrayList<>(); for (int i = 0; i < PER_RACK; i++) for (int k = 0; k < RACKS; k++) order.add(byRack.get(k).get(i));   // interleave racks, so consecutive servers are on different racks
            Collections.rotate(order, g.nextInt(RACKS));
            for (int i = 0; i + 2 < order.size(); i += 3) sets.add(new int[] { order.get(i), order.get(i + 1), order.get(i + 2) });
        }
        return r -> sets.get(r.nextInt(sets.size())).clone();
    }
    public static void main(String[] args) {
        Map<String, Policy> pol = new LinkedHashMap<>();
        pol.put("random servers", random()); pol.put("rack-aware (1 + 2 on another rack)", rackAware()); pol.put("copysets, scatter width 2", copysets(1, 71)); pol.put("copysets, scatter width 10", copysets(5, 72));
        System.out.printf("%d servers in %d racks of %d; %,d chunks x 3 replicas of 64 MiB (about %,d per server)%n", N, RACKS, PER_RACK, CHUNKS, CHUNKS * 3 / N);
        StringBuilder[] t = new StringBuilder[4]; for (int i = 0; i < 4; i++) t[i] = new StringBuilder();
        for (var e : pol.entrySet()) {
            Random r = new Random(7171); int[][] rep = new int[CHUNKS][]; Map<Long, Integer> perTriple = new HashMap<>();
            for (int c = 0; c < CHUNKS; c++) { rep[c] = e.getValue().place(r); perTriple.merge(key(rep[c]), 1, Integer::sum); }
            long rackLost = 0; int racksLosing = 0;
            for (int k = 0; k < RACKS; k++) { int l = 0; for (int[] x : rep) if (rack(x[0]) == k && rack(x[1]) == k && rack(x[2]) == k) l++; rackLost += l; if (l > 0) racksLosing++; }
            t[0].append(String.format("  %-36s | %,9d distinct server triples in use%n", e.getKey(), perTriple.size()));
            t[1].append(String.format("  %-36s | %5.1f chunks lost per rack failure | %2d of %d racks would lose data%n", e.getKey(), rackLost / (double) RACKS, racksLosing, RACKS));
            StringBuilder row = new StringBuilder(String.format("  %-36s", e.getKey()));
            for (int kf : new int[] { 3, 6 }) {
                Random fr = new Random(99 + kf); int hits = 0; long lostChunks = 0;
                for (int tr = 0; tr < 200_000; tr++) {
                    int[] f = new int[kf]; Set<Integer> fs = new HashSet<>(); for (int i = 0; i < kf; i++) { int s; do s = fr.nextInt(N); while (!fs.add(s)); f[i] = s; }
                    long lc = 0; for (int x = 0; x < kf; x++) for (int y = x + 1; y < kf; y++) for (int z = y + 1; z < kf; z++) { Integer n = perTriple.get(key(new int[] { f[x], f[y], f[z] })); if (n != null) lc += n; }
                    if (lc > 0) { hits++; lostChunks += lc; }
                }
                row.append(String.format(" | %d fail: data lost in %7.4f%% of trials, %7s chunks each time", kf, 100.0 * hits / 200_000, hits == 0 ? "-" : String.format("%.1f", (double) lostChunks / hits)));
            }
            t[2].append(row).append('\n');
            int dead = 0, held = 0; Map<Integer, Integer> src = new TreeMap<>();   // server 0 dies: each of its chunks is copied from whichever surviving replica has sent fewer so far
            for (int[] x : rep) { boolean has = false; for (int s : x) if (s == dead) has = true; if (!has) continue; held++; int a = -1, b = -1; for (int s : x) if (s != dead) { if (a < 0) a = s; else b = s; }
                int pick = src.getOrDefault(a, 0) <= src.getOrDefault(b, 0) ? a : b; src.merge(pick, 1, Integer::sum); }
            int maxSrc = src.values().stream().max(Integer::compare).orElse(0);
            t[3].append(String.format("  %-36s | %,5d chunks to copy from %3d servers | the busiest sends %3d: %4.0f s at 50 MB/s%n", e.getKey(), held, src.size(), maxSrc, maxSrc * 64 * 1048576.0 / 50e6));
        }
        System.out.println("placement:"); System.out.print(t[0]);
        System.out.println("one whole rack fails (each of the 20 in turn):"); System.out.print(t[1]);
        System.out.println("several random servers fail at once (200,000 trials each):"); System.out.print(t[2]);
        System.out.println("server 0 dies; its chunks are re-replicated from the surviving copies:"); System.out.print(t[3]);
    }
}
```

Real output (JDK 21):

```text
600 servers in 20 racks of 30; 200,000 chunks x 3 replicas of 64 MiB (about 1,000 per server)
placement:
  random servers                       |   199,441 distinct server triples in use
  rack-aware (1 + 2 on another rack)   |   195,976 distinct server triples in use
  copysets, scatter width 2            |       200 distinct server triples in use
  copysets, scatter width 10           |       998 distinct server triples in use
one whole rack fails (each of the 20 in turn):
  random servers                       |  22.4 chunks lost per rack failure | 20 of 20 racks would lose data
  rack-aware (1 + 2 on another rack)   |   0.0 chunks lost per rack failure |  0 of 20 racks would lose data
  copysets, scatter width 2            |   0.0 chunks lost per rack failure |  0 of 20 racks would lose data
  copysets, scatter width 10           |   0.0 chunks lost per rack failure |  0 of 20 racks would lose data
several random servers fail at once (200,000 trials each):
  random servers                       | 3 fail: data lost in  0.5575% of trials,     1.0 chunks each time | 6 fail: data lost in 10.5725% of trials,     1.1 chunks each time
  rack-aware (1 + 2 on another rack)   | 3 fail: data lost in  0.5475% of trials,     1.0 chunks each time | 6 fail: data lost in 10.0200% of trials,     1.1 chunks each time
  copysets, scatter width 2            | 3 fail: data lost in  0.0005% of trials,   990.0 chunks each time | 6 fail: data lost in  0.0115% of trials,  1000.3 chunks each time
  copysets, scatter width 10           | 3 fail: data lost in  0.0015% of trials,   201.3 chunks each time | 6 fail: data lost in  0.0530% of trials,   200.5 chunks each time
server 0 dies; its chunks are re-replicated from the surviving copies:
  random servers                       | 1,002 chunks to copy from 558 servers | the busiest sends   3:    4 s at 50 MB/s
  rack-aware (1 + 2 on another rack)   | 1,022 chunks to copy from 521 servers | the busiest sends   4:    5 s at 50 MB/s
  copysets, scatter width 2            | 1,037 chunks to copy from   2 servers | the busiest sends 519:  697 s at 50 MB/s
  copysets, scatter width 10           |   979 chunks to copy from  10 servers | the busiest sends 103:  138 s at 50 MB/s
```

What it shows:
- **Random placement doesn't survive a rack failure:** with 20 racks, about 1 chunk in 440 lands all three replicas on one rack ((29/599) × (28/598), which predicts 22.7 per rack against the 22.4 measured). Every rack failure lost data. Rack-aware placement, one replica on the writer's server and two on one other rack (HDFS's default, as I know it), lost none, and it keeps two of the three copies inside a rack for cheaper writes.
- **Rack awareness doesn't help against independent failures:** with 3 random servers down, random placement lost data in 0.5575% of trials and rack-aware in 0.5475%. Both use nearly 200,000 different server triples, so almost any 3 servers hold some chunk together. The chance is about (triples in use) / C(600,3) = 199,441 / 35,820,200 = 0.557%, matching. With 6 servers down (20 triples among them), it's about 10%.
- **Copysets trade frequency for size:** with scatter width 2, the 600 servers form only 200 fixed groups, and each chunk goes to one whole group. Losing 3 random servers lost data in 0.0005% of trials (1 hit, against 200 / 35,820,200 = 0.00056% predicted; one hit is a small sample), but each loss took about 1,000 chunks, a whole group's worth. As I know it, the copysets paper (Cidon et al., 2013) argues that one big loss event is usually better than frequent small ones, because each event costs a restore from backup whatever its size.
- **The price is recovery time:** a dead server's chunks can only be copied from its 2 partners. The busiest sent 519 chunks, 697 s at 50 MB/s, against 4 s for random placement, where 558 servers each sent at most 3. Scatter width 10 (5 permutations, 998 groups) sat between them: loss in 0.0015% of trials with 3 failures and 0.053% with 6, about 200 chunks a time, and 138 s to recover.
- **What to choose:** rack-aware placement always. Then the scatter width sets frequency against recovery speed. More spread recovers faster, so less time is spent with only 2 copies, but almost any 3-server outage loses something. At the scale of section 4, a dead server with scatter width 10 would take days to re-replicate (section 4's 10-partner line), so real systems use widths of tens to hundreds.

## 9. Deep dive: record append, at least once
> **In one line:** when any replica fails, the client retries at a new offset, so replicas end up with duplicates and padding, and readers must skip both.
>
> **Picture:** many clerks adding pages to one book through a head clerk; if a copy fails, the page is written again further on, and some copies now hold it twice or hold a blank.

```java
import java.util.*;

public class AppendSim {                                                        // GFS-style record append: at least once, so replicas hold duplicates and padding that readers must skip
    static final int GARBAGE = -1;
    public static void main(String[] args) {
        int records = 100_000, maxTries = 6;
        System.out.printf("%,d records appended to one chunk's 3 replicas; each replica's write fails independently with probability p; the client retries a failed append up to %d times in all%n", records, maxTries);
        for (double p : new double[] { 0.001, 0.01, 0.05 }) {
            Random r = new Random(71); List<List<Integer>> rep = new ArrayList<>(); for (int i = 0; i < 3; i++) rep.add(new ArrayList<>());
            int attempts = 0, failedAttempts = 0, gaveUp = 0; Set<Integer> clientOk = new HashSet<>();
            for (int id = 1; id <= records; id++) {
                boolean ok = false;
                for (int t = 0; t < maxTries && !ok; t++) {
                    attempts++; boolean all = true;
                    for (List<Integer> x : rep) { boolean w = r.nextDouble() >= p; x.add(w ? id : GARBAGE); all &= w; }   // the primary picks the same offset on every replica: the next slot
                    if (all) ok = true; else failedAttempts++;
                }
                if (!ok) gaveUp++; else clientOk.add(id);
            }
            System.out.printf("p = %.3f: %,d attempts, %,d failed and retried, %d records the client gave up on (it got an error, never a silent loss)%n", p, attempts, failedAttempts, gaveUp);
            for (int i = 0; i < 3; i++) {
                List<Integer> x = rep.get(i); int garbage = 0, dups = 0; Set<Integer> seen = new HashSet<>();
                for (int v : x) { if (v == GARBAGE) garbage++; else if (!seen.add(v)) dups++; }
                System.out.printf("  replica %d: %,d slots: %,d records, of which %,d duplicates (%.2f%%); %,d padding or garbage slots; %,d distinct records after dropping both%n", i, x.size(), x.size() - garbage, dups, 100.0 * dups / (x.size() - garbage), garbage, seen.size());
            }
            int same = 0; for (int s = 0; s < rep.get(0).size(); s++) if (rep.get(0).get(s).equals(rep.get(1).get(s)) && rep.get(1).get(s).equals(rep.get(2).get(s))) same++;
            Set<Integer> acked = new HashSet<>(); for (int s = 0; s < rep.get(0).size(); s++) { int a = rep.get(0).get(s); if (a != GARBAGE && a == rep.get(1).get(s) && a == rep.get(2).get(s)) acked.add(a); }
            Set<Integer> anywhere = new HashSet<>(); for (List<Integer> x : rep) for (int v : x) if (v != GARBAGE) anywhere.add(v);
            anywhere.removeAll(clientOk);
            System.out.printf("  slots identical on all 3 replicas (records or garbage): %,d of %,d (%.2f%%); records on all 3 at one offset: %,d, the same set the client was told succeeded: %b%n", same, rep.get(0).size(), 100.0 * same / rep.get(0).size(), acked.size(), acked.equals(clientOk));
            System.out.printf("  records a reader can see although the client was told the append failed: %d%n", anywhere.size());
        }
    }
}
```

Real output (JDK 21):

```text
100,000 records appended to one chunk's 3 replicas; each replica's write fails independently with probability p; the client retries a failed append up to 6 times in all
p = 0.001: 100,318 attempts, 318 failed and retried, 0 records the client gave up on (it got an error, never a silent loss)
  replica 0: 100,318 slots: 100,219 records, of which 219 duplicates (0.22%); 99 padding or garbage slots; 100,000 distinct records after dropping both
  replica 1: 100,318 slots: 100,204 records, of which 204 duplicates (0.20%); 114 padding or garbage slots; 100,000 distinct records after dropping both
  replica 2: 100,318 slots: 100,213 records, of which 213 duplicates (0.21%); 105 padding or garbage slots; 100,000 distinct records after dropping both
  slots identical on all 3 replicas (records or garbage): 100,000 of 100,318 (99.68%); records on all 3 at one offset: 100,000, the same set the client was told succeeded: true
  records a reader can see although the client was told the append failed: 0
p = 0.010: 103,120 attempts, 3,120 failed and retried, 0 records the client gave up on (it got an error, never a silent loss)
  replica 0: 103,120 slots: 102,063 records, of which 2,063 duplicates (2.02%); 1,057 padding or garbage slots; 100,000 distinct records after dropping both
  replica 1: 103,120 slots: 102,060 records, of which 2,060 duplicates (2.02%); 1,060 padding or garbage slots; 100,000 distinct records after dropping both
  replica 2: 103,120 slots: 102,087 records, of which 2,087 duplicates (2.04%); 1,033 padding or garbage slots; 100,000 distinct records after dropping both
  slots identical on all 3 replicas (records or garbage): 100,000 of 103,120 (96.97%); records on all 3 at one offset: 100,000, the same set the client was told succeeded: true
  records a reader can see although the client was told the append failed: 0
p = 0.050: 116,957 attempts, 16,958 failed and retried, 1 records the client gave up on (it got an error, never a silent loss)
  replica 0: 116,957 slots: 111,053 records, of which 11,053 duplicates (9.95%); 5,904 padding or garbage slots; 100,000 distinct records after dropping both
  replica 1: 116,957 slots: 110,904 records, of which 10,904 duplicates (9.83%); 6,053 padding or garbage slots; 100,000 distinct records after dropping both
  replica 2: 116,957 slots: 111,074 records, of which 11,074 duplicates (9.97%); 5,883 padding or garbage slots; 100,000 distinct records after dropping both
  slots identical on all 3 replicas (records or garbage): 100,017 of 116,957 (85.52%); records on all 3 at one offset: 99,999, the same set the client was told succeeded: true
  records a reader can see although the client was told the append failed: 1
```

What it shows:
- **No silent loss:** every record the client was told succeeded is on all 3 replicas at one offset (the set matched exactly at every failure rate). The primary chooses the offset for all replicas, so a successful append is at the same place everywhere.
- **Duplicates grow with the failure rate:** an attempt fails if any of the 3 replicas fails (about 3p), and the retry writes the record again at a new offset. Replicas that had succeeded keep the first copy. At p = 1%, each replica held about 2.0% duplicates and about 1% padding or garbage slots. At p = 5%, 9.9% and 5.1%, and only 85.52% of slots were identical on all 3 replicas.
- **A failed append can still be read:** at p = 5%, one record failed 6 times and the client gave up, but some replicas had it, so a reader of those replicas saw a record its writer believes failed. The client must treat "error" as "maybe written", the same at-least-once rule as message queues (Day 29).
- **What readers do,** as I know GFS applications do: each record carries a checksum (to skip padding and garbage) and a unique id (to drop duplicates). With both, each replica here read exactly the 100,000 distinct records, plus the one at p = 5% whose writer was told it failed.
- **Why accept this:** it lets hundreds of producers append to one file with no locking between them and no distributed transaction. The primary only serializes offsets. Producer-consumer queues and many-way merges in MapReduce use exactly that.

## 10. Deep dive: the master's namespace, timed
> **In one line:** a hash map gives the fastest path lookup, a sorted map makes listing a directory a range scan, and creates need finer locking than one global lock once several threads mutate.
>
> **Picture:** a catalogue you can only search by exact title, against one shelved alphabetically, where a whole drawer is one pull.

```java
import java.util.*;
import java.util.concurrent.*;

public class MasterBench {                                                       // the master's namespace in memory: lookups, listing a directory, and creates under one lock or a concurrent map
    static String path(int i) { return "/user/u" + (i / 5000) + "/d" + (i / 50 % 100) + "/f" + i; }   // 100 directories of 50 files per user
    static double lookups(Map<String, long[]> m, String[] q) {
        long t0 = System.nanoTime(), hit = 0; for (String s : q) if (m.get(s) != null) hit++;
        if (hit != q.length) throw new AssertionError(); return (System.nanoTime() - t0) / (double) q.length;
    }
    static double creates(Map<String, long[]> m, int threads, int n, boolean lock) throws Exception {
        Object mu = new Object(); ExecutorService ex = Executors.newFixedThreadPool(threads); List<Future<?>> fs = new ArrayList<>();
        long t0 = System.nanoTime();
        for (int t = 0; t < threads; t++) { final int me = t; fs.add(ex.submit(() -> { for (int i = me; i < n; i += threads) { String p = path(i); long[] v = { i, 3 };
            if (lock) synchronized (mu) { m.put(p, v); } else m.put(p, v); } })); }
        for (Future<?> f : fs) f.get(); double s = (System.nanoTime() - t0) / 1e9; ex.shutdown();
        if (m.size() != n) throw new AssertionError(); return n / s / 1e6;
    }
    public static void main(String[] a) throws Exception {
        Random r = new Random(71); StringBuilder out = new StringBuilder();
        for (int round = 0; round < 2; round++) {
            out.setLength(0);
            for (int n : new int[] { 100_000, 2_000_000 }) {
                HashMap<String, long[]> h = new HashMap<>(); TreeMap<String, long[]> tr = new TreeMap<>();
                for (int i = 0; i < n; i++) { String p = path(i); h.put(p, new long[] { i, 3 }); tr.put(p, h.get(p)); }
                String[] q = new String[1_000_000]; for (int i = 0; i < q.length; i++) q[i] = path(r.nextInt(n));
                double hl = lookups(h, q), tl = lookups(tr, q);
                String dir = "/user/u7/d3/"; long t0 = System.nanoTime(); int c1 = 0;
                for (int k = 0; k < 20; k++) { c1 = 0; for (String s : h.keySet()) if (s.startsWith(dir)) c1++; }
                double hs = (System.nanoTime() - t0) / 20e3; t0 = System.nanoTime(); int c2 = 0;
                for (int k = 0; k < 20; k++) c2 = tr.subMap(dir, dir + Character.MAX_VALUE).size();
                double ts = (System.nanoTime() - t0) / 20e3;
                out.append(String.format("%,d files: lookup %5.0f ns (hash map) vs %5.0f ns (sorted map); list one directory of %d files: %8.1f us (scan the hash map) vs %4.1f us (sorted range), same answer: %b%n", n, hl, tl, c1, hs, ts, c1 == c2));
            }
            int n = 2_000_000;
            double l1 = creates(new HashMap<>(), 1, n, true), l8 = creates(new HashMap<>(), 8, n, true);
            double c1 = creates(new ConcurrentHashMap<>(), 1, n, false), c8 = creates(new ConcurrentHashMap<>(), 8, n, false);
            out.append(String.format("creating %,d files: one global lock %4.2f M/s with 1 thread, %4.2f M/s with 8; concurrent map %4.2f M/s with 1 thread, %4.2f M/s with 8%n", n, l1, l8, c1, c8));
        }
        System.out.print(out);
    }
}
```

Real output (JDK 21):

```text
100,000 files: lookup   102 ns (hash map) vs   434 ns (sorted map); list one directory of 50 files:   2892.3 us (scan the hash map) vs 15.0 us (sorted range), same answer: true
2,000,000 files: lookup   316 ns (hash map) vs  1466 ns (sorted map); list one directory of 50 files:  80557.9 us (scan the hash map) vs 19.5 us (sorted range), same answer: true
creating 2,000,000 files: one global lock 5.11 M/s with 1 thread, 1.79 M/s with 8; concurrent map 4.21 M/s with 1 thread, 8.18 M/s with 8
```

Over 7 runs (the counts and the agreement check were the same in every run):
- **Lookups:** with 100,000 paths, a hash map took 80–111 ns and a sorted map (`TreeMap`) 434–488 ns. With 2,000,000 paths, 264–317 ns against 1445–1800 ns. The hash map got slower at the bigger size too, most likely because its table and strings no longer fit in the CPU caches (I didn't measure cache misses); each lookup also hashes and compares a path of about 20 characters.
- **Listing a directory** of 50 files: scanning every key of the hash map took 2.9–7.2 ms at 100,000 paths and 67–125 ms at 2,000,000. A sorted map's range from `/user/u7/d3/` took 11.5–17.6 µs and 17.0–23.0 µs: hundreds of times faster at the small size and thousands at the large one, and it barely grows. That's why a namespace keyed by full path is kept sorted (a tree, or prefix-compressed sorted tables), or why HDFS keeps a real tree of directory inodes, each with its children, as I know it.
- **Creates under one global lock:** 4.24–5.58 M/s with 1 thread fell to 1.57–1.80 M/s with 8. Every thread fights for one lock, and the lock moves between cores. A `ConcurrentHashMap` went from 3.57–4.67 M/s to 6.89–8.46 M/s. HDFS's NameNode long used a single global read-write lock, as I know it, and its write throughput was a known limit. GFS, as I know it, took read locks on every parent directory and a write lock on the leaf, so creates in one directory can run in parallel.
- **The real limits are elsewhere:** in-memory operations of a few hundred nanoseconds mean millions of operations a second. A real master is limited by the operation log (every mutation waits for a replicated, flushed log write, so it batches them), by heartbeat and block-report processing, and by memory.

## 11. Deep dive: the write path, leases and versions
> **In one line:** a lease makes one replica the primary that orders all writes; version numbers let the master recognize and drop a replica that missed writes.
>
> **Picture:** the head clerk with a time-limited badge decides the page order; every new badge gets a new number, and a shelf showing an old number is out of date.

1. The client asks the master for the chunk's primary and secondaries. If no one holds a lease, the master increments the chunk's version number, tells the up-to-date replicas the new version, logs it, and grants a lease to one of them.
2. The client pushes the data to all replicas along the chain; each buffers it under a data id.
3. The client sends the write to the primary. The primary assigns a serial number, applies it locally, and forwards it to the secondaries in that order.
4. Secondaries apply it in serial order and acknowledge. The primary replies to the client: success only if every replica succeeded; otherwise an error, and the client retries steps 2–4.

- **Why a lease:** one replica decides the order, so all replicas apply concurrent writes in the same order without asking the master per write. The master never grants a second lease until the first has expired, even if it can't reach the primary. That avoids two primaries, the same rule as LLD Day 50's lease, as I know it.
- **Why version numbers:** a chunkserver that was down during a new lease keeps the old version. When it comes back and reports, the master sees the lower version, treats the replica as stale, never hands it to clients, and garbage-collects it. If a server reports a version *higher* than the master's, the master assumes it failed after granting and takes the higher one.
- **Data flow apart from control flow:** pushing along a chain, with each server forwarding as it receives, lets a 64 MiB push take about one transfer time plus small per-hop delays, instead of the client sending it 3 times.

## 12. Consistency: what a reader can see
> **In one line:** metadata changes are atomic and ordered; file data is consistent after successful serial writes, consistent but mixed after concurrent writes, and inconsistent where an operation failed.
>
> **Picture:** the catalogue is always right; a booklet's pages are right if one clerk wrote them, a blend if several wrote over each other, and different between copies where a copy failed.

- **Namespace:** creates, renames and deletes are atomic, done by the master under locks and ordered by the operation log.
- **Successful serial write:** the region is **defined**: every replica holds the same bytes, and they are the writer's bytes.
- **Successful concurrent writes:** the region is **consistent but undefined**. Every replica holds the same bytes because the primary ordered them, but a write that spans chunks is split, so the result may mix pieces of several writes.
- **Failed write:** **inconsistent**: replicas differ, as `AppendSim`'s 85.52% of identical slots at p = 5% showed.
- **Record append:** the record is **defined** at the returned offset, and there may be duplicates and padding around it (section 9).
- **Client caches:** a client may read a stale replica location from its cache until the entry times out or the file is reopened. As I know it, GFS accepted that because most files are append-only, so a stale replica returns a premature end of the chunk rather than wrong data.
- **What applications do:** append rather than overwrite, write to a temporary file then rename atomically, checksum and id each record, and checkpoint how far a file has been validly written.

## 13. Failures and changes
> **In one line:** detect dead servers and corrupt chunks quickly, re-replicate in priority order without flooding the network, and keep the master recoverable.
>
> **Picture:** a burnt shelf is recopied, worst-off booklets first; a smudged booklet is replaced from a clean copy; and the catalogue's journal can rebuild the librarian.

- **A chunkserver dies:** missing heartbeats (as I know it, HDFS marks a DataNode dead after about 10 minutes, to avoid storms from short reboots). Its chunks are re-replicated, chunks with 1 copy left before those with 2, and the work is spread over many sources and throttled per server (section 4's 50 MB/s).
- **A disk corrupts data:** each 64 KiB block's checksum is verified on read. A mismatch returns an error to the client, which reads another replica, and the master re-replicates from a good copy. Idle chunks are scanned in the background so rarely read data is checked too.
- **The master dies:** restart from the last checkpoint plus the operation log. Locations come back from chunkserver reports within a minute or so. Read-only **shadow masters**, replaying the log slightly behind, serve reads meanwhile. HDFS's later design is a hot standby fed by a quorum-replicated log, with fencing so the old active can't write, as I know it.
- **Hot spots:** a small file read by thousands of tasks at once (a job's binary) overloads its 3 servers. Raise its replication factor and stagger the readers.
- **Deletes:** rename the file to a hidden name and reclaim its chunks lazily (as I know it, GFS waited 3 days), so a mistaken delete can be undone. Orphaned chunks are found by comparing heartbeats against the master's mapping.
- **Snapshots:** copy-on-write: the master revokes the leases, logs the snapshot, duplicates the metadata, and increases reference counts. A chunk is copied only on the first write after it.
- **Growing beyond one master:** HDFS federation splits the namespace across several NameNodes by subtree, as I know it. Google's Colossus, as I know it, keeps metadata in a sharded database (Bigtable) instead of one master's memory. Ceph removes the central location table with a placement function (CRUSH). Erasure coding (Day 61) replaces 3x replication for cold data, at 1.4–1.5x storage.
- **Adding servers:** new servers are empty; the master rebalances gradually and favors them for new chunks, but not all of them at once, or every new write would land on the few newest servers.

## 14. Java built-ins used today, explained
> **In one line:** maps for namespaces and counts, sorted ranges, locks against concurrent maps, and seeded shuffles.
>
> **Picture:** the librarian's tools: an index, an alphabetical drawer, a single pen or many pens.

- **`HashMap<String, long[]>`:** O(1) expected lookup by exact path; no order, so a prefix query must scan every key.
- **`TreeMap.subMap(from, to)`:** a view of the keys in [from, to), found in O(log n); `dir + Character.MAX_VALUE` as the upper bound selects every key starting with `dir`. `.size()` on the view walks it, so it costs O(log n + k).
- **`ConcurrentHashMap`:** thread-safe without one lock: as I know it, updates lock or CAS only one bin, so threads writing different keys rarely wait.
- **`synchronized (mu) { ... }`:** one monitor for every create; correct, but it serializes the threads and moves the lock's cache line between cores.
- **`ExecutorService` / `Future.get()`:** a fixed pool of 8 threads; `get()` waits for each task and rethrows its exception.
- **`Collections.shuffle(list, random)` and `Collections.rotate`:** seeded permutations, used to build copysets reproducibly.
- **`Map.merge(key, 1, Integer::sum)`:** count chunks per server triple in one call.
- **`Arrays.sort` on a clone:** a canonical key for an unordered triple, so {5, 2, 9} and {9, 5, 2} count as the same copyset.

## 15. Common mistakes
> **In one line:** the errors that make a DFS lose data, stall, or melt its master.
>
> **Picture:** the library's incident log.

1. **Putting the master in the data path.** Clients must read and write chunk data with the chunkservers directly; the master serves only metadata.
2. **Small chunks or many small files.** The master's memory is per object. 1 MiB chunks or billions of 1 MB files don't fit (section 4).
3. **Ignoring racks.** Random placement lost data in every one of 20 rack failures (section 8).
4. **Treating "rack-aware" as "safe against everything".** It didn't change the chance of losing data to 3 independent failures (0.5475% against 0.5575%).
5. **Re-replicating from too few sources.** Scatter width 2 took 697 s here, and days at real sizes, while only 2 copies exist.
6. **Recovering at full speed.** Without throttling, re-replication saturates the network and starves clients; spread and throttle it, with the least-replicated chunks first.
7. **Reading record-append files as if exactly once.** Readers must skip padding by checksum and drop duplicates by id (section 9).
8. **Treating an append error as "not written".** A failed append can still be on some replicas and visible to readers.
9. **Two primaries.** Granting a new lease before the old one has expired allows two writers to order the same chunk differently.
10. **Trusting a returning replica.** Without version numbers, a server back after missing writes serves stale data.
11. **Persisting chunk locations on the master.** They go stale as disks die; rebuild them from chunkserver reports.
12. **One global namespace lock.** 8 threads were slower than 1 here (1.57–1.80 against 4.24–5.58 M/s).

## 16. Every-corner checklist
> **In one line:** what a complete answer covers.
>
> **Picture:** the librarian's opening checklist.

- [ ] Requirements: file sizes, counts, read and append patterns, throughput over latency.
- [ ] Estimates: servers from raw bytes; master memory from chunks + files; failure rates; re-replication time.
- [ ] API: file operations, record append, and client ↔ master ↔ chunkserver RPCs.
- [ ] Data model: namespace + chunk mapping logged on the master; locations from reports; checksums on chunkservers.
- [ ] Reads: one master lookup, cached; nearest replica.
- [ ] Writes: data pushed along a chain; primary with a lease orders; success only when all replicas apply.
- [ ] Version numbers for stale replicas; no new lease before the old one expires.
- [ ] Record append: at least once, padding, duplicates, reader-side checksum and ids.
- [ ] Placement across racks; scatter width chosen for recovery speed against loss frequency.
- [ ] Re-replication priority and throttling; rebalancing new servers gradually.
- [ ] Master durability: replicated log, checkpoints, shadow or standby masters.
- [ ] Namespace concurrency: per-path locks, not one global lock.
- [ ] Limits: small files, one master's memory, and the step to a sharded namespace.

## 17. Interview questions with answers
> **In one line:** short answers backed by today's runs.
>
> **Picture:** the librarian's interview card.

1. **Why one master?** Simple, global decisions: placement, leases and re-replication. It fits in memory at this scale (46.2 GB for 20 PB) and stays out of the data path.
2. **How is the master not a bottleneck?** Big chunks (few lookups per GB), client caching, many chunks per reply, and no data through it. Its operations take a few hundred ns in memory (264–317 ns here for a lookup).
3. **Why 64 MiB chunks?** Fewer metadata entries and master calls, and long sequential transfers. The costs are hot spots for small popular files and wasted padding for appends.
4. **How are replicas placed?** On at least 2 racks (rack-aware lost 0 chunks per rack failure, random 22.4), spread enough that re-replication has many sources.
5. **What is scatter width, and why care?** How many servers share a server's chunks. Width 2 recovered in 697 s, and lost data about 1,000 times less often than random placement (200 groups against 199,441 triples; the run saw 1 loss in 200,000 trials). Random placement recovered in 4 s.
6. **What happens when a chunkserver dies?** The master sees missing heartbeats, then re-replicates its chunks from the surviving copies, least-replicated first and throttled.
7. **How are stale replicas detected?** Chunk version numbers, increased on every lease grant; a replica reporting an older version is ignored and deleted.
8. **What does record append guarantee?** At least once, atomic per record, at an offset the primary picks. At 1% replica failures, each replica held about 2% duplicates and 1% padding.
9. **Why does HDFS struggle with small files?** Metadata is per file and block in the NameNode's memory: 20 billion 1 MB files need 4.0 TB.
10. **How do you make the master highly available?** A replicated operation log, checkpoints, and a standby that replays the log, with fencing for the old active.

## 18. Scenario-based questions
> **In one line:** symptoms, causes and fixes.
>
> **Picture:** calls to the library's help desk.

1. **The NameNode runs out of heap every few months.** Too many small files or blocks. Merge them into bigger files, raise the block size for new data, federate the namespace, or move small objects to an object store.
2. **After a rack's power failed, some files were unreadable.** Placement put all replicas in one rack. Enforce rack-aware placement and re-replicate the existing chunks to fix them.
3. **Re-replication after a disk failure takes days.** A low scatter width or a strict throttle. Spread the chunks more widely and prioritize the chunks left with 1 copy.
4. **A consumer counts some log lines twice.** Record-append duplicates. Give each record a unique id and dedupe on read.
5. **A job's start is slow because thousands of tasks read the same jar.** A hot chunk on 3 servers. Raise its replication factor, or distribute it by a cache or peer-to-peer.
6. **Creates are slow under load although the master's CPU is idle.** The global namespace lock, or every mutation waiting for its own log flush. Use finer locks and batch log writes (group commit).

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the librarian's homework and pocket card.

- **Practice:** [Day 71 practice problems](day-71-practice-problems.md): 3 estimates, 3 design questions, and 6 Java problems (mapping byte ranges to chunks, checking rack-aware placement, version numbers and stale replicas, record append with padding at the chunk boundary, re-replication priority, and leases that never overlap).
- **Quick revision:**
  - One master for metadata, in memory, logged; data goes client ↔ chunkservers directly.
  - 64 MiB chunks, 3 replicas over 2+ racks; scatter width sets recovery speed.
  - Lease → one primary orders writes; version numbers catch stale replicas.
  - Record append: at least once; readers skip padding by checksum, dedupe by id.
  - Small files and one master's memory are the limits: federation or sharded metadata.
