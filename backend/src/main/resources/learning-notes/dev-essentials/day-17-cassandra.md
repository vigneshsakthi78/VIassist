# Dev Essentials Day 17: Cassandra (the ring and tokens, query-first data modelling, the write and read path, last-write-wins, tombstones, TTL, consistency levels, lightweight transactions, SAI indexes, and the Java driver)

**Goal:**
- Understand **how Cassandra spreads data**: a **ring of tokens**, the **Murmur3 partitioner** that turns a partition key into a token, and **replicas** chosen by walking the ring.
- Model data **the Cassandra way**: start from the **queries**, pick a **partition key** that spreads load and keeps partitions small, use **clustering columns** for order, and write **one table per query** (denormalise).
- Know the **write path** (commit log, memtable, SSTable, compaction) and the **read path** (bloom filters, merging SSTables), and why writes are cheap and reads cost more.
- Predict results under **last-write-wins**: timestamps, the **tie rules**, **tombstones**, TTL and `gc_grace_seconds`.
- Choose **consistency levels** (`ONE`, `QUORUM`, `LOCAL_QUORUM`, `ALL`) with the rule **R + W > RF**, and know what happens when a node is down.
- Use **lightweight transactions**, counters, batches (correctly), **SAI** indexes and paging, from **Java** with the official driver.
- Ready for: "Cassandra vs MySQL vs MongoDB?", "How does Cassandra decide which node stores a row?", "What is a partition key vs a clustering key?", "Why is my query rejected without ALLOW FILTERING?", "What is a tombstone and why are they dangerous?", "QUORUM vs LOCAL_QUORUM?", "What does R + W > RF mean?", "How do lightweight transactions work?", "Are batches faster?", "How do you design a table for this query?".

**How this relates to the others:** [Day 15](day-15-mongodb.md) showed a document database with a primary and secondaries; Cassandra has **no primary at all** (every replica takes writes). [Day 16](day-16-kafka-hands-on.md) partitioned a log by key hash; Cassandra partitions a table the same way (with a different hash). [Day 10](day-10-sql-tuning-with-explain.md) covered B+tree indexes; Cassandra stores data in **LSM trees** (log-structured merge: write to memory, flush sorted files, merge later). The [system design track](../system-design/INDEX.md) covers consistent hashing, quorums and CAP in theory; today you watch them on a real 3-node cluster. Day 18 (Elasticsearch) finishes the "other data tools" block.

**How this was verified, honestly:**
- **A real cluster:** **Apache Cassandra 5.0.9** (the official `apache-cassandra-5.0.9-bin.tar.gz` from dlcdn.apache.org, SHA-256 checked), **3 nodes on 127.0.0.1, 127.0.0.2 and 127.0.0.3** (loopback only), data under `/tmp`, everything stopped and deleted afterwards. Cassandra 5.0 runs on Java 11 or 17, so the nodes ran on a **Temurin 17.0.21 JRE** unpacked in `/tmp` (the box JDK 21 ran all my own Java). I gave each node **one token, evenly spaced** (`cluster.sh`), so replica placement is the same on every run.
- `cassandralab.py` (**cassandra-driver 3.30.1**, the Python driver, in a throwaway `/tmp` virtual environment) plus the **real `nodetool` and `sstabledump`** tools: 11 sections (ring, data model rules, tokens and replicas, flush and compaction, last-write-wins, tombstones in a real SSTable dump, TTL, **consistency levels with node 3 really marked down**, lightweight transactions, counters and batches, SAI and a materialized view, paging). Same output on 6 runs (md5 `75a8aa3a`). It sets every write timestamp by hand and prints no timings or host ids, so it repeats.
- `CassandraJavaLab.java`: the **real Java driver `org.apache.cassandra:java-driver-core` 4.19.4** (the latest on Maven Central on 9 Dec 2026, with its jars fetched by `curl` because the box has no Maven) against the same cluster: driver defaults **read from the real config**, prepared statements, 20 async writes, paging, an LWT, a batch warning, tokens from the driver's metadata. Same output on 6 runs (md5 `89ab90a5`).
- `MiniCassandra.java`: **Cassandra's token hash, replica walk and last-write-wins rules written by hand on the JDK only**.
- **Independent check** (`xcheck.py`, seed 2717): **4,000 keys** (3,000 text keys full of Tamil, accented, Chinese and emoji characters, 1,000 int keys) → token; **3,000 replica questions**; **1,500 random write histories** with clashing timestamps, **sent to the real server in a shuffled order**. Answered by MiniCassandra, the **real server**, the **real driver** and a **plain-Python model**: **0 differ** in every pair. A second seed (77) also gave 0. A test of the test spoils 85 answers and the check counts exactly **40 + 30 + 15**.
- **Not run on the box, from memory:** Spring Data Cassandra, multi-datacenter clusters (`LOCAL_QUORUM` across real DCs), real `nodetool repair` behaviour on a large cluster, DataStax Astra and Amazon Keyspaces, ScyllaDB, the internals of Paxos v2 and Accord, and per-node throughput numbers. Those parts are labelled.
- **What I changed after a run, disclosed:**
  - My first consistency demo crashed: with only node 1 allowed as coordinator, the Python driver turned the server's `Unavailable` into **`NoHostAvailable`** (its retry policy tries "the next host" once, and there was none). The lab now unwraps it and prints the server's real error. That run also left node 3 with gossip **disabled**; I re-enabled it by hand, and the lab now runs `enablegossip` at the start in case a run is killed in the middle.
  - My first materialized view used `SELECT *`, and the real server refused it: **"Cannot include static column 'vessel_name' in materialized view"**. I kept that as a printed lesson and created the view without the static column.
  - `MiniCassandra` first split each write with `split(" ")`, which **drops a trailing empty string** in Java, so "set `a` to the empty string" would have crashed. Fixed (`split(" ", -1)`) before the cross-check ran.
  - The cross-check first crashed calling `nodetool getendpoints` on a table that existed only in another keyspace (my harness bug); fixed, then the first full run gave 0 on everything.
  - The Java lab took four tries, each a real driver gotcha now explained in Section 15: the sync `ResultSet` has no `fetchNextPage()` (only the async one does); calling `getString()` on a **Duration** option **cached the wrong type** and broke every later request with a `ClassCastException`; an **applied** LWT returns only the `[applied]` column, so `getString("owner")` threw; and `wasApplied()` must be called **before** `one()`.
  - The practice set's notes are in its own file. One of its real checks (C3) first ran while the lab was also using the cluster and at the driver's default consistency `LOCAL_ONE`, and 2–3 of 1,000 answers differed: **that is exactly Cassandra's lesson** (a write at ONE and a read at ONE can miss each other). I switched it to QUORUM writes and reads and ran it alone: 0 differ. (Lab run 5 also overlapped with that check; its md5 still matched the other five.)

---

## 1. Words you need today
- **Node:** one Cassandra server process. **Cluster:** all the nodes. **Datacenter (DC):** a group of nodes (often one region); **rack:** a group inside a DC (often one availability zone).
- **Keyspace:** like a database schema; holds tables and says **how many copies** (replication) of each row to keep.
- **Partition key:** the column(s) whose value decides **which nodes** store the row. **Partition:** all rows with the same partition key, stored together, sorted.
- **Clustering columns:** the rest of the primary key; they decide the **order of rows inside a partition**.
- **Primary key:** `PRIMARY KEY ((partition key columns), clustering columns...)`. It must be **unique**: writing the same primary key again **overwrites** (an "upsert").
- **Token:** a 64-bit signed number computed from the partition key by the **partitioner** (default **Murmur3Partitioner**). Range: −2⁶³ … 2⁶³−1.
- **Ring:** all tokens in a circle. Each node owns one or more tokens; a key belongs to the **first node token ≥ the key's token** (wrapping round at the end).
- **vnodes (virtual nodes):** a node owning **many** tokens (`num_tokens: 16` by default in 5.0) so data spreads evenly and a new node takes load from everyone.
- **Replication factor (RF):** how many nodes keep a copy of each partition. **Replica:** one of those nodes.
- **Replication strategy:** `SimpleStrategy` (walk the ring, one DC, for tests) or **`NetworkTopologyStrategy`** (RF per DC, spreads across racks; use it in production).
- **Coordinator:** the node your client talks to for one request; it forwards to the replicas and waits for enough answers.
- **Consistency level (CL):** **how many replicas must answer** before the coordinator says OK: `ONE`, `TWO`, `QUORUM` (a majority), `LOCAL_QUORUM`, `EACH_QUORUM`, `ALL`, `LOCAL_ONE`, and `SERIAL`/`LOCAL_SERIAL` for LWTs.
- **Gossip:** nodes chatting every second to share who is up, their tokens and load.
- **Snitch:** tells Cassandra which DC and rack each node is in (`SimpleSnitch` here; `GossipingPropertyFileSnitch` in production).
- **Commit log:** an append-only file on disk; every write goes here first so a crash loses nothing.
- **Memtable:** the in-memory sorted table that collects writes. **Flush:** writing a memtable to disk as an **SSTable** (sorted string table), an **immutable** file.
- **Compaction:** merging SSTables into fewer, bigger ones, keeping only the newest version of each cell and dropping old tombstones.
- **LSM tree (log-structured merge tree):** this whole design: write to memory and a log, flush sorted files, merge them later.
- **Bloom filter:** a small bit array per SSTable that answers "is this key **maybe** here, or **definitely not**?" so reads skip files.
- **Cell:** one column value of one row, with its own **write timestamp** (microseconds) and optional TTL.
- **Last write wins (LWW):** when two versions of a cell meet, the one with the **higher timestamp** wins.
- **Tombstone:** a **marker that says "deleted"**, with a timestamp. Cassandra cannot erase data in place (SSTables are immutable), so a delete is a write.
- **TTL (time to live):** seconds after which a cell **expires** (and then acts as a tombstone).
- **`gc_grace_seconds`:** how long a tombstone must be kept before compaction may purge it (default **864000 s = 10 days**), so a replica that missed the delete can still learn it from repair.
- **Hinted handoff:** the coordinator keeps a **hint** (a stored write) for a replica that was down and replays it when it returns (for up to `max_hint_window`, 3 h by default).
- **Read repair:** when replicas disagree during a read, the coordinator writes the winner back to the stale ones.
- **Anti-entropy repair (`nodetool repair`):** comparing whole token ranges between replicas (with Merkle trees: hash trees) and fixing differences.
- **Lightweight transaction (LWT):** `INSERT ... IF NOT EXISTS` / `UPDATE ... IF col = x`; a compare-and-set run with the **Paxos** consensus protocol.
- **SAI (storage-attached index):** the index type new in 5.0 (`USING 'sai'`), stored next to each SSTable.
- **Materialized view (MV):** a table the server keeps in sync from a base table with a different primary key (experimental).
- **Paging:** reading a big result in pages (`fetch_size` / page size), resuming with a **paging state** (an opaque cursor).
- **CQL (Cassandra Query Language):** SQL-like syntax, but with **no joins, no foreign keys, no arbitrary WHERE**.

## 2. Why Cassandra, and when not
> **In one line:** Cassandra is for **huge, write-heavy data that must never go down**, read by **queries you know in advance**.
>
> **Picture:** a chain of 100 identical post offices. Every letter's PIN code (the partition key) says which 3 offices keep a copy. Any office can accept a letter, so one office burning down stops nothing. But you can only ask "give me the letters for PIN 600001"; "find every letter written in red ink" means visiting every office.

- **Good fit:** event and time-series data (vessel positions, IoT readings, audit logs, messages, activity feeds), very high write rates, multi-region active-active, no single point of failure, linear scaling (2× nodes ≈ 2× throughput).
- **Bad fit:** ad-hoc queries and reporting, joins, multi-row transactions, strong consistency everywhere, small data (one MySQL is simpler), frequent deletes of the same data (tombstones), "search" (use Elasticsearch, Day 18).
- **Compared:** MySQL = one primary, ACID, any query with indexes. MongoDB = documents, a primary per shard, rich queries. **Cassandra = masterless, every replica writes, tunable consistency, queries fixed by the table design.**
- **For DMS at work:** document metadata searched many ways stays in MySQL + Elasticsearch; an **audit trail of every document event per vessel** (append-only, huge, read by vessel and time) is the textbook Cassandra table.

## 3. The ring: tokens, replicas, coordinators (Sections 1 and 3 of the output)
- The partitioner hashes the **partition key bytes** with Cassandra's **MurmurHash3 (x64, 128-bit, seed 0)** and keeps the **first 64 bits** as a signed `long`. That is the token. The real cluster's `token(k)` and my hand-written Java agree on all 4,000 keys tried (Section 16).
- **A full-table scan comes back in token order**, not key order (Section 3: `V2, V3, V1, சென்னை, ...`). Never rely on "sorted by key" across partitions.
- **Who stores a key:** find the first node token ≥ the key's token (wrap round), that node is the first replica, then walk clockwise for RF−1 more **distinct** nodes (with vnodes, skip a second token of a node already picked; NetworkTopologyStrategy also spreads across racks).
- **Dry run on the lab's ring** (node tokens: node 1 = −2⁶³, node 2 = −3074457345618258603, node 3 = 3074457345618258602), key `V1`, RF 2:
  1. token(`V1`) = −1596062776708371513.
  2. Node 1's token (−2⁶³) and node 2's (−3074…) are both **smaller**; the first node token ≥ −1596… is **node 3's** (3074…). First replica: node 3.
  3. Walk clockwise: after node 3 the ring wraps to **node 1**. Replicas: {node 3, node 1}.
  4. The real `nodetool getendpoints dms2 keys V1` printed `['127.0.0.1', '127.0.0.3']` (sorted), and the driver's token map agreed.
  - Edge case: a token **bigger than every node token** (`DMS-1001`, 8945108267704687933) wraps to node 1, then node 2: real output `['127.0.0.1', '127.0.0.2']`.
- **The coordinator** can be any node. A **token-aware** driver sends each request straight to a replica (saves a hop); the default policies of both drivers do this.
- **Adding a node** takes over token ranges from others (with vnodes, a bit from many); `nodetool cleanup` then removes data the old owners no longer own (from memory: run it on each old node after adding nodes).
- **Gotcha, the Murmur3 quirk:** Cassandra's version reads the last 1–15 bytes ("the tail") as **signed** bytes, standard MurmurHash3 as unsigned. For ASCII keys there's no difference; for a Tamil or Chinese key whose tail has bytes ≥ 0x80, a "standard" Murmur3 library gives a **different token**. My Java and Python copy the signed version; 2,984 of the 3,000 test keys had non-ASCII bytes and all matched the server.

## 4. Data modelling: start from the queries (Section 2 of the output)
> **In one line:** in MySQL you model the **entities** and write any query later; in Cassandra you list the **queries** first and build **one table per query**.

**The steps:**
1. Write down the queries the app runs, with their filters and sort order ("documents of a vessel, newest first", "all MISSING documents of a vessel in a month").
2. For each query: the **equality filters** become the **partition key**; the **range filter and the sort** become **clustering columns**, in that order.
3. Check the **partition size**: rows per partition × row size. Keep it well under **100 MB** (aim for ≤ 10 MB and ≤ 100,000 rows; rules of thumb, from memory). If it grows without limit, add a **time bucket** to the partition key: `((vessel_id, month), created_at, doc_id)`.
4. Check **spread**: a partition key with few values (`status`, `country`) puts all load on a few nodes (**hot partitions**).
5. **Duplicate** the data into each table (writes are cheap); keep the copies in sync with batches (logged, same data, Section 10) or from an event stream.

**The lab's table:** `PRIMARY KEY ((vessel_id), created_day, doc_id) WITH CLUSTERING ORDER BY (created_day DESC, doc_id ASC)`.
- `WHERE vessel_id = 'V1'` → one partition, **already sorted newest first**: `2026-12-05/4, 2026-12-05/5, 2026-12-03/3, ...` (no sort step at read time).
- `ORDER BY created_day ASC, doc_id DESC` → the exact reverse is allowed (read backwards). Any other order is **rejected**: "Order by currently only supports the ordering of columns following their declared order in the PRIMARY KEY".
- A range on the **first** clustering column works (`created_day >= '2026-12-03'`). Filtering on `doc_id` while skipping `created_day` is **rejected**: "PRIMARY KEY column "doc_id" cannot be restricted as preceding column "created_day" is not restricted". (Think of a phone book sorted by surname, then first name: you can't look up all "Ravi"s.)
- A filter on a normal column (`status = 'MISSING'`) or on a clustering column without the partition key is rejected with **"use ALLOW FILTERING"**. With `ALLOW FILTERING` it ran and returned `[3, 5, 7, 12]`, **by reading every partition on the cluster**: fine on 12 rows, a disaster on a billion.
- **Static column** (`vessel_name text STATIC`): stored **once per partition**, shared by all its rows (`['MV Kaveri']` in every V2 row). Good for "partition-level" facts.
- **`PER PARTITION LIMIT 1`** gave the latest document of each vessel (`V1:4, V2:7, V3:12`), because rows inside a partition are already sorted.
- **No joins:** to show the vessel's name with each document, store it in the same table (static column) or a second read.

**Built-in inside (CQL `date`):** a `date` is stored as an unsigned 32-bit count of days with 2³¹ at 1970-01-01; the driver hands Python `cassandra.util.Date` / Java `LocalDate`. `timestamp` is milliseconds since 1970 (a `long`); `timeuuid` is a version-1 UUID that sorts by time and is unique (use it for clustering when two events can share a millisecond).

## 5. The write path and the read path (Section 4 of the output)
> **In one line:** a write is an **append** (commit log) plus a **memory insert** (memtable), so it's fast; a read may have to **merge** the memtable and several SSTables.

**Write:** client → coordinator → each replica: append to the **commit log** → insert into the **memtable** → ack. No read before write, no disk seek. When the memtable is full (or on `nodetool flush`), it's written as a new **SSTable**: a sorted, immutable set of files (`*-Data.db` the rows, an index or trie, `*-Filter.db` the bloom filter, `*-Statistics.db`, `*-CompressionInfo.db`, `*-TOC.txt`).

**What the real cluster showed:**
- 5 writes, **0 SSTables** on node 1 (the data sat in the commit log + memtable). After `nodetool flush`: **1**. After 5 more writes (ids 3–7, overlapping 3 and 4) and a flush: **2**, with ids 3 and 4 in **both** files.
- A read merged them and the newer value won (`(3, 'second'), (4, 'second')`).
- `nodetool compact`: **1** SSTable again, holding only the winners.

**Read:** for each SSTable, ask its **bloom filter** (skip it if "definitely not"), then its partition index; read the row fragments from the memtable and every candidate SSTable; **merge cell by cell with last-write-wins**; drop shadowed data and tombstones; apply the clustering slice and limit. More SSTables per read = slower reads; **compaction** keeps that number down.

**Compaction strategies** (table option `compaction`; the 5.0 yaml's commented default is `SizeTieredCompactionStrategy` with `min_threshold: 4, max_threshold: 32`):
- **STCS (size-tiered):** merge ~4 similar-sized SSTables. Good for writes; a row can be spread across many files; needs up to **2× disk** during a big compaction. (Practice C5 models it.)
- **LCS (leveled):** small SSTables in levels with no overlap inside a level, so a read touches ~1 file per level. Better reads, more write I/O. Good for read-heavy tables with updates.
- **TWCS (time-window):** one bucket per time window (say 1 day), never mixes windows; whole windows drop when their TTL expires. **The** choice for TTL'd time series. Don't update or delete old data in it.
- **UCS (unified, new in 5.0):** one strategy with a tunable knob that behaves like STCS or LCS (from memory; I didn't benchmark it).

**Built-in inside (bloom filter):** k hash functions set k bits per key in an m-bit array; a lookup checks those k bits: any 0 → "definitely not"; all 1 → "maybe". False-positive rate ≈ (1 − e^(−kn/m))^k; Cassandra sizes it from `bloom_filter_fp_chance` (0.01 by default for most strategies, from memory). Simple Java equivalent: `BitSet bits; for (int i = 0; i < k; i++) bits.set(Math.floorMod(h1 + i * h2, m));`, O(k) time per add or check, m bits of space.

## 6. Last write wins: timestamps and the tie rules (Section 5 of the output)
> **In one line:** every cell carries a **timestamp**, and when versions meet (in a read, a repair or a compaction) **the highest timestamp wins**, whatever order the writes arrived in.

**The rules, all confirmed on the real server:**
1. **Higher timestamp wins**, even when the older write arrives **later**: written 200 then 100 → `'new'` at 200.
2. **Same timestamp, both live: the bigger value wins**, compared as **unsigned bytes**: `'banana'` beats `'apple'`.
3. That makes **ints surprising**: an int is 4 big-endian two's-complement bytes; −1 is `ff ff ff ff`, which is **bigger** than 1 (`00 00 00 01`) as unsigned bytes. Same timestamp → **−1 wins** (real output: `(None, -1, None, 30)`).
4. **Same timestamp, write vs delete: the tombstone wins** (row gone).
5. A **row delete at 60** hides every cell written at ≤ 60. A later `UPDATE ... SET b = 9` at 61 brings the row back with **only `b`**.
6. **`INSERT` writes a row marker** ("this row exists"); **`UPDATE` doesn't**. Delete every column after an `INSERT` → an **all-null row** still appears. After an `UPDATE` → the row is **gone**.

**Where timestamps come from:** by default the **coordinator's clock** (or the client's, with driver timestamp generators; the Java driver 4 uses client-side monotonic timestamps by default, from memory). **Clock skew** between machines therefore decides "last": if pod A's clock is 2 s fast, its older write beats pod B's newer one. Run NTP everywhere; for read-modify-write, use an LWT.

**`writetime(col)`** returns the winning cell's timestamp (microseconds); `USING TIMESTAMP` sets it by hand (great for replays and tests, dangerous in production code).

**Built-in inside:** `Arrays.compareUnsigned(byte[], byte[])` (JDK 9+) compares byte by byte as 0–255 (internally it uses `ArraysSupport.mismatch`, which compares 8 bytes at a time as longs, then the first differing byte with `Byte.compareUnsigned`), and a shorter array that is a prefix is smaller. Simple equivalent: `for (i < min(a.length, b.length)) if (a[i] != b[i]) return (a[i] & 0xff) - (b[i] & 0xff); return a.length - b.length;`. O(min(n, m)) time, O(1) space.

## 7. Tombstones: deletes are writes (Section 6 of the output, a real SSTable dump)
> **In one line:** a delete **adds** a marker; the data and the marker live on until compaction, after `gc_grace_seconds`, removes both.

The lab wrote four kinds and dumped node 1's SSTable with the real `sstabledump`:
- `INSERT ... VALUES ('a', 1, null)` → a row with a **cell tombstone** on `v` (`"cells": [{"name": "v", "deletion_info": ...}]`). **Inserting a null writes a tombstone.** Spring Data or a mapper that writes every field, nulls included, creates millions of them. Leave nulls out (or use the driver's "unset" for bound values).
- `DELETE ... WHERE pk = 'b' AND ck = 1` → a **row tombstone** (`"deletion_info": {"marked_deleted": ...}` on the row).
- `DELETE ... WHERE pk = 'c' AND ck >= 2 AND ck < 5` → a **range tombstone** (a start bound "inclusive 2" and an end bound "exclusive 5").
- `DELETE ... WHERE pk = 'd'` → a **partition tombstone** (on the partition header).
- CQL saw only `('a', 1, None)`; the other three partitions are invisible but **still on disk**.

**Why they hurt:** a read must scan over tombstones to find live rows. Cassandra warns after **1000** tombstones in one read (`tombstone_warn_threshold: 1000`) and **aborts the read** after **100000** (`tombstone_failure_threshold: 100000`), both from the real 5.0.9 `cassandra.yaml`. The classic victim: **a queue in Cassandra** (insert, read the oldest, delete it): the head of the partition fills with tombstones and every read gets slower. (Practice C4 models it.)

**Why `gc_grace_seconds` (default 864000 = 10 days, read from the real schema):** if a replica was down during the delete and the tombstone were purged before repair reached it, that replica would later **resurrect** the deleted data ("zombie data"). So: **run a full repair at least once every `gc_grace_seconds`**.

## 8. TTL (Section 7 of the output)
- `INSERT ... USING TTL 3` → `ttl(code)` returned a value between 1 and 3; after 4.5 s the row was gone.
- An expired cell **becomes a tombstone** and lives `gc_grace_seconds` more. Huge TTL'd tables need **TWCS** so whole expired SSTables can be dropped.
- Table default: `WITH default_time_to_live = 86400`. TTL is per **cell**: updating one column with a new TTL doesn't extend the others.
- Good for OTPs, sessions, caches, "keep 90 days of positions".

## 9. Consistency levels and failures (Section 8 of the output, a node really down)
> **In one line:** CL = how many replicas must answer; **R + W > RF** means every read overlaps every write in at least one replica, so you read your latest acknowledged write.

| CL | Replicas needed (RF 3) | Survives |
|---|---|---|
| `ONE` / `LOCAL_ONE` | 1 | 2 nodes down |
| `QUORUM` | ⌊sum of RF over all DCs / 2⌋ + 1 = 2 | 1 node down |
| `LOCAL_QUORUM` | ⌊RF in the coordinator's DC / 2⌋ + 1 = 2 | 1 local node down; never waits for the other DC |
| `EACH_QUORUM` | a quorum in **every** DC | (writes only) |
| `ALL` | 3 | nothing |

**On the real cluster** (node 3 made unreachable with `nodetool disablegossip`, and `nodetool status` on node 1 then showed `127.0.0.3: DN`):
- RF 3 writes at `ONE` and `QUORUM`: **OK**. At `ALL`: **Unavailable**, "Cannot achieve consistency level ALL", **required 3, alive 2**. Reads: the same.
- **Quorum is per key's replicas, not per cluster.** In the RF 2 keyspace, `DMS-1001` (replicas nodes 1 and 2) wrote fine at `QUORUM`, but `V1` (replicas nodes 1 and **3**) was **Unavailable, required 2, alive 1**. QUORUM of RF 2 is 2: **RF 2 can't survive one node at QUORUM**. Use RF 3.
- **Unavailable vs timeout:** `Unavailable` = the coordinator knew **before sending** that not enough replicas were alive (nothing written). `WriteTimeout` = it sent, but not enough acks came in time (the write **may** have happened on some replicas; it isn't rolled back).
- After `enablegossip` the node came back (`UN`) and a QUORUM read returned the value written while it was down (`[2]`). The missed write reaches node 3 through **hints**, **read repair** or **repair**.
- Common choices: `LOCAL_QUORUM` for both reads and writes (strong per DC, survives a node per DC); `LOCAL_ONE` for analytics or "eventually consistent is fine". With 2 DCs, `QUORUM` waits for the other region on every request: usually a mistake.
- **No rollback:** a write that fails at QUORUM may still be on one replica and **will spread** later. Make writes **idempotent** (same primary key, same value) and retry.

(Practice C2 computes these rules for any RF, CL and set of live replicas.)

## 10. Lightweight transactions, counters, batches (Section 9 of the output)
- **LWT** (compare-and-set): `INSERT ... IF NOT EXISTS` by pod-a → applied **True**; the same by pod-b → applied **False** and the server returned the **current row** (owner `pod-a`). `UPDATE ... IF owner = 'pod-b'` → False; `IF owner = 'pod-a'` → True. That is a **distributed lock or "create user if absent"** without a race.
- LWTs run **Paxos**: 4 round trips (prepare, read, propose, commit) instead of 1, so ~4× the latency. Use them for the rare race-sensitive step, not for every write. Don't mix LWT and normal writes on the same cells (normal writes skip Paxos and can break its guarantees, from memory). `SERIAL` / `LOCAL_SERIAL` is the CL of the Paxos phase.
- **Counters:** `UPDATE ... SET n = n + 1`, a special column type: +5 −2 → **3**. `INSERT` into a counter table is refused ("INSERT statements are not allowed on counter tables, use UPDATE instead"). Counter updates are **not idempotent** (a retried timeout can count twice); no TTL; a counter table can hold only counters besides the key.
- **Batches are not for speed.** A **logged** batch makes several writes **all eventually happen** (atomic, not isolated), using a batch log on other nodes. It costs more. A batch of 2 rows of 3 KB got the real warning: "Batch for [dms.events] is of size 6140, exceeding specified threshold of 5120 by 1020." (`batch_size_warn_threshold: 5KiB`, fail at 50 KiB). **Use logged batches to keep denormalised tables in sync**; for bulk loading, send many async single writes instead. An **unlogged** batch to one partition is fine (one mutation); across many partitions it just overloads one coordinator.

## 11. Indexes: ALLOW FILTERING, SAI, materialized views (Section 10 of the output)
- Before the index: `WHERE doc_type = 'CERT'` rejected. After **`CREATE INDEX ... USING 'sai'`**: it returned `[1, 3, 6, 8, 10]` without `ALLOW FILTERING`.
- **SAI** (5.0): an index stored with each SSTable on each node. A query **without** the partition key still asks **every node** (a scatter-gather), so it's for **moderate selectivity, low-QPS** queries; **with** the partition key it's cheap. The old secondary index (2i) and SASI are older options with more problems; SAI replaces them (from memory).
- **Materialized view:** created with the real warning "Materialized views are experimental and are not recommended for production use." (5.0 also needs `materialized_views_enabled: true` in the yaml; I enabled it for the lab.) It refused a static column. Most teams **maintain the second table themselves** instead.
- **`ALLOW FILTERING`** is OK only when the partition key is given (filtering inside one partition) or on tiny tables.

## 12. Paging (Section 11 of the output)
- 12 rows with `fetch_size` 5 → pages of **[5, 5, 2]**. The server returns a **paging state** (an opaque byte string) with each page; send it back to get the next page. Both drivers page **automatically** while you iterate.
- Use it for API pagination: return the paging state to the client (base64) as a "next page" token. It's tied to the query, and **no "jump to page 7"** is possible (keyset only, like Day 15's C3).

## 13. The lab: MiniCassandra (JDK only)
```java
import java.nio.charset.StandardCharsets;
import java.util.*;

// MiniCassandra: three things Cassandra does inside, written on the JDK only.
//  1. token(key): the Murmur3Partitioner hash (Cassandra's own MurmurHash3 x64 128-bit, first 64 bits)
//  2. replicas(token): walk the ring clockwise (SimpleStrategy / one-DC NetworkTopologyStrategy)
//  3. reconcile(writes): last-write-wins with timestamps, tombstones and the tie rules
public class MiniCassandra {
    // ---------- 1. the token ----------
    static long rotl(long v, int n) { return (v << n) | (v >>> (64 - n)); }
    static long fmix(long k) { k ^= k >>> 33; k *= 0xff51afd7ed558ccdL; k ^= k >>> 33; k *= 0xc4ceb9fe1a85ec53L; k ^= k >>> 33; return k; }
    static long block(byte[] b, int i) {                      // 8 bytes, little-endian, read as UNSIGNED bytes
        long v = 0;
        for (int j = 7; j >= 0; j--) v = (v << 8) | (b[i + j] & 0xff);
        return v;
    }
    static long[] murmur3(byte[] key) {                        // seed 0, like Murmur3Partitioner
        final long c1 = 0x87c37b91114253d5L, c2 = 0x4cf5ad432745937fL;
        int len = key.length, nblocks = len >> 4;
        long h1 = 0, h2 = 0;
        for (int i = 0; i < nblocks; i++) {
            long k1 = block(key, i * 16), k2 = block(key, i * 16 + 8);
            k1 *= c1; k1 = rotl(k1, 31); k1 *= c2; h1 ^= k1; h1 = rotl(h1, 27); h1 += h2; h1 = h1 * 5 + 0x52dce729;
            k2 *= c2; k2 = rotl(k2, 33); k2 *= c1; h2 ^= k2; h2 = rotl(h2, 31); h2 += h1; h2 = h2 * 5 + 0x38495ab5;
        }
        int t = nblocks * 16; long k1 = 0, k2 = 0;
        // THE QUIRK: Cassandra's tail uses SIGNED bytes ((long) b), standard MurmurHash3 uses unsigned ones
        for (int j = (len & 15) - 1; j >= 8; j--) k2 ^= ((long) key[t + j]) << ((j - 8) * 8);
        if ((len & 15) > 8) { k2 *= c2; k2 = rotl(k2, 33); k2 *= c1; h2 ^= k2; }
        for (int j = Math.min(len & 15, 8) - 1; j >= 0; j--) k1 ^= ((long) key[t + j]) << (j * 8);
        if ((len & 15) > 0) { k1 *= c1; k1 = rotl(k1, 31); k1 *= c2; h1 ^= k1; }
        h1 ^= len; h2 ^= len; h1 += h2; h2 += h1; h1 = fmix(h1); h2 = fmix(h2); h1 += h2; h2 += h1;
        return new long[]{h1, h2};
    }
    static long token(byte[] key) {
        long h = murmur3(key)[0];
        return h == Long.MIN_VALUE ? Long.MAX_VALUE : h;      // Long.MIN_VALUE is reserved as the ring's minimum
    }
    static long token(String text) { return token(text.getBytes(StandardCharsets.UTF_8)); }
    static long token(int v) { return token(new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v}); }

    // ---------- 2. the replicas ----------
    // ring: node tokens sorted ascending; a key belongs to the first node token >= key token (wrapping round), then the next rf-1 nodes clockwise
    static List<Integer> replicas(long[] ring, long tok, int rf) {
        int i = 0;
        while (i < ring.length && ring[i] < tok) i++;          // linear scan; the real code does a binary search
        List<Integer> out = new ArrayList<>();
        for (int s = 0; s < Math.min(rf, ring.length); s++) out.add((i + s) % ring.length);
        return out;
    }

    // ---------- 3. last write wins ----------
    // writes on one row (pk) with columns a text, b int. Each op: "I t a b" | "Ua t v" | "Ub t v" | "Da t" | "Db t" | "DR t"
    record Cell(long ts, byte[] val) {}                        // val == null means a tombstone
    static int cmpUnsigned(byte[] x, byte[] y) { return Arrays.compareUnsigned(x, y); }
    static Cell win(Cell c, Cell d) {                          // Cassandra's tie rules for two versions of one cell
        if (c == null) return d;
        if (c.ts != d.ts) return c.ts > d.ts ? c : d;          // 1. higher timestamp wins
        if ((c.val == null) != (d.val == null)) return c.val == null ? c : d;   // 2. same timestamp: the tombstone wins
        if (c.val == null) return c;
        return cmpUnsigned(c.val, d.val) >= 0 ? c : d;         // 3. both live: the bigger value (unsigned bytes) wins
    }
    static byte[] enc(String col, String v) {
        if (col.equals("a")) return v.getBytes(StandardCharsets.UTF_8);
        int x = Integer.parseInt(v); return new byte[]{(byte) (x >>> 24), (byte) (x >>> 16), (byte) (x >>> 8), (byte) x};
    }
    static String reconcile(List<String> ops) {
        Map<String, Cell> cells = new HashMap<>();
        long marker = Long.MIN_VALUE, rowDel = Long.MIN_VALUE;
        for (String op : ops) {
            String[] p = op.split(" ", -1);           // -1 keeps a trailing empty value ("Ua 5 " sets a to the empty string)
            long t = Long.parseLong(p[1]);
            switch (p[0]) {
                case "I" -> { marker = Math.max(marker, t);     // INSERT also writes a row marker ("this row exists")
                    cells.put("a", win(cells.get("a"), new Cell(t, enc("a", p[2]))));
                    cells.put("b", win(cells.get("b"), new Cell(t, enc("b", p[3])))); }
                case "Ua", "Ub" -> { String c = p[0].substring(1); cells.put(c, win(cells.get(c), new Cell(t, enc(c, p[2])))); }
                case "Da", "Db" -> { String c = p[0].substring(1); cells.put(c, win(cells.get(c), new Cell(t, null))); }
                case "DR" -> rowDel = Math.max(rowDel, t);     // a row tombstone hides everything written at ts <= t
                default -> throw new IllegalArgumentException(op);
            }
        }
        StringBuilder sb = new StringBuilder(); boolean any = marker > rowDel;
        for (String c : List.of("a", "b")) {
            Cell w = cells.get(c);
            if (w != null && w.val != null && w.ts > rowDel) {
                any = true;
                String v = c.equals("a") ? new String(w.val, StandardCharsets.UTF_8)
                        : String.valueOf(((w.val[0] & 0xff) << 24) | ((w.val[1] & 0xff) << 16) | ((w.val[2] & 0xff) << 8) | (w.val[3] & 0xff));
                sb.append(' ').append(c).append('=').append(v).append('@').append(w.ts);
            } else sb.append(' ').append(c).append("=null");
        }
        return any ? "row" + sb : "no row";
    }

    public static void main(String[] args) {
        System.out.println("token('DMS-1001') = " + token("DMS-1001"));
        System.out.println("token('சென்னை') = " + token("சென்னை") + "  (18 UTF-8 bytes; the 2 tail bytes are > 127, where the signed-byte quirk matters)");
        System.out.println("token(42) = " + token(42));
        long[] ring = {Long.MIN_VALUE, -3074457345618258603L, 3074457345618258602L};
        for (String k : List.of("DMS-1001", "DMS-1002", "vessel-7"))
            System.out.println(k + " -> replicas with RF 2: " + replicas(ring, token(k), 2).stream().map(i -> "node" + (i + 1)).toList());
        System.out.println(reconcile(List.of("I 10 hello 5", "Ua 12 world", "Db 12")));
        System.out.println(reconcile(List.of("Ua 20 apple", "Ua 20 banana")) + "   <- tie: the bigger value wins");
        System.out.println(reconcile(List.of("Ub 30 1", "Ub 30 -1")) + "   <- tie: -1 is 0xffffffff, bigger as unsigned bytes");
        System.out.println(reconcile(List.of("Ua 40 x", "Da 40")) + "   <- tie: the tombstone wins");
        System.out.println(reconcile(List.of("Ua 50 x", "DR 60", "Ub 61 9")) + "   <- UPDATE after a row delete: no row marker, only b lives");
        System.out.println(reconcile(List.of("I 70 x 1", "Da 71", "Db 71")) + "   <- INSERT's row marker keeps the row with all columns null");
    }
}
```

Real output (JDK 21):

```text
token('DMS-1001') = 8945108267704687933
token('சென்னை') = 3128158789539301145  (18 UTF-8 bytes; the 2 tail bytes are > 127, where the signed-byte quirk matters)
token(42) = -7160136740246525330
DMS-1001 -> replicas with RF 2: [node1, node2]
DMS-1002 -> replicas with RF 2: [node1, node2]
vessel-7 -> replicas with RF 2: [node1, node2]
row a=world@12 b=null
row a=banana@20 b=null   <- tie: the bigger value wins
row a=null b=-1@30   <- tie: -1 is 0xffffffff, bigger as unsigned bytes
no row   <- tie: the tombstone wins
row a=null b=9@61   <- UPDATE after a row delete: no row marker, only b lives
row a=null b=null   <- INSERT's row marker keeps the row with all columns null
```

**How it works, step by step:**
- **`murmur3`**: splits the key into 16-byte blocks, reads each half as a little-endian `long` (`block`, unsigned bytes), mixes with multiply/rotate constants, then folds in the **tail** with **signed** bytes (`(long) key[t + j]`, the quirk), mixes in the length, finishes with `fmix` (xor-shift-multiply). `token` takes the first 64 bits and maps `Long.MIN_VALUE` to `Long.MAX_VALUE` (the minimum is reserved for the ring's start). Time O(n) for n key bytes, space O(1).
- **Dry run of the tail rule** for `சென்னை` (6 Tamil code points × 3 bytes = **18 UTF-8 bytes** = one 16-byte block + a **2-byte tail `af 88`**):
  1. Cassandra: `(long) key[16]` = `(long) (byte) 0xaf` = `0xffffffffffffffaf` (sign-extended); `(long) key[17] << 8` = `0xffffffffffff8800`. XOR: **`k1 = 0x77af`** (the `ff`s cancel, and `0x88 ^ 0xff = 0x77`).
  2. Standard MurmurHash3 (unsigned bytes): `k1 = 0x88af`.
  3. Final tokens (computed with the Python model, both variants): **3128158789539301145** (Cassandra's; the real server's `token('சென்னை')` printed exactly this) vs **−5842027559648934071** (standard). The standard one would even point at a **different node** (node 2 instead of node 1). So never compute Cassandra tokens with a generic Murmur3 library.
- **`replicas`**: a linear scan to the first ring token ≥ the key token, then the next RF nodes with `% ring.length` to wrap. Time O(N) here; the real code uses a binary search over sorted tokens, O(log N). Practice C1 does it with vnodes and `TreeMap.ceilingKey`.
- **`reconcile`**: one pass over the writes keeps, per column, the winner by the three tie rules (`win`), the max INSERT timestamp (row marker) and the max row-delete timestamp. A cell is visible if it's live **and** newer than the row delete; the row exists if the marker or any cell is visible. Order of writes doesn't matter (each rule is a max), which is why the real server, fed the same writes in a **shuffled** order, agreed on all 1,500 histories. Time O(w), space O(columns).
- **Built-in inside:** Java `long` multiplication **wraps** mod 2⁶⁴ (exactly what Murmur3 needs); `>>>` is the **unsigned** right shift (`>>` would copy the sign bit); `& 0xff` turns a signed `byte` into 0–255; `String.getBytes(StandardCharsets.UTF_8)` gives the bytes the server hashes (Tamil letters are 3 bytes each).

## 14. The real-cluster lab (`cassandralab.py` + `cluster.sh`)
```bash
#!/bin/bash
# start / stop a throwaway 3-node Apache Cassandra 5.0.9 cluster for D17, all on loopback (127.0.0.1-3), data under /tmp/d17c/nN
# Cassandra 5.0 runs on Java 11 or 17, so it uses a Temurin 17 JRE unpacked in /tmp/d17c (the box JDK is 21)
# one token per node, evenly spaced, so replica placement is the same on every run
set -e
B=/tmp/d17c; C=$B/apache-cassandra-5.0.9; export JAVA_HOME=$B/jdk-17.0.21.1+2-jre
TOK=(-9223372036854775808 -3074457345618258603 3074457345618258602)
if [ "$1" = stop ]; then for n in 1 2 3; do [ -f $B/n$n/pid ] && kill $(cat $B/n$n/pid) 2>/dev/null || true; done; exit 0; fi
for n in 1 2 3; do
  D=$B/n$n; mkdir -p $D; rm -rf $D/conf; cp -r $C/conf $D/conf
  python3 - "$D" "$n" "${TOK[$((n-1))]}" <<'PY'
import sys,re
d,n,tok=sys.argv[1:]; p=d+'/conf/cassandra.yaml'; s=open(p).read()
s=re.sub(r'(?m)^num_tokens: 16','num_tokens: 1\ninitial_token: '+tok,s)
s=re.sub(r'(?m)^allocate_tokens_for_local_replication_factor: 3\n','',s)
s=re.sub(r'(?m)^listen_address: localhost','listen_address: 127.0.0.'+n,s)
s=re.sub(r'(?m)^rpc_address: localhost','rpc_address: 127.0.0.'+n,s)
s=s.replace('- seeds: "127.0.0.1:7000"','- seeds: "127.0.0.1:7000"')
for k,v in [('data_file_directories','\n    - '+d+'/data'),('commitlog_directory',' '+d+'/commitlog'),('saved_caches_directory',' '+d+'/saved_caches'),('hints_directory',' '+d+'/hints'),('cdc_raw_directory',' '+d+'/cdc_raw')]:
    s=re.sub(r'(?m)^# '+k+':.*$', k+':'+v, s, count=1)
s=re.sub(r'(?m)^#     - /var/lib/cassandra/data\n','',s)
s=s.replace('materialized_views_enabled: false','materialized_views_enabled: true')
open(p,'w').write(s)
e=open(d+'/conf/cassandra-env.sh').read().replace('JMX_PORT="7199"','JMX_PORT="7%d99"'%int(n)); open(d+'/conf/cassandra-env.sh','w').write(e)
PY
done
for n in 1 2 3; do
  D=$B/n$n
  CASSANDRA_CONF=$D/conf CASSANDRA_LOG_DIR=$D/logs MAX_HEAP_SIZE=1G HEAP_NEWSIZE=200M $C/bin/cassandra -R -p $D/pid > $D/start.out 2>&1
  for i in $(seq 1 120); do grep -q "Startup complete\|Starting listening for CQL clients" $D/logs/system.log 2>/dev/null && break; sleep 2; done
  echo "node $n up after $((i*2)) s"
done
```

```python
# Dev Essentials Day 17 lab: a REAL 3-node Apache Cassandra 5.0.9 cluster (127.0.0.1-3, one token per node), driven with the
# DataStax/Apache Python driver cassandra-driver 3.30.1 and the real nodetool and sstabledump tools.
# Everything printed is deterministic (fixed data, explicit timestamps, no timings, no host ids), so 6 runs give the same md5.
import subprocess, json, glob, time, os, re
from cassandra.cluster import Cluster, ExecutionProfile, EXEC_PROFILE_DEFAULT
from cassandra.policies import WhiteListRoundRobinPolicy
from cassandra.query import SimpleStatement
from cassandra import ConsistencyLevel as CL, Unavailable, InvalidRequest
from cassandra.cluster import NoHostAvailable
B = '/tmp/d17c'; C = B + '/apache-cassandra-5.0.9'; ENV = dict(os.environ, JAVA_HOME=B + '/jdk-17.0.21.1+2-jre')
def nt(n, *a):  # the real nodetool against node n (JMX port 7n99)
    return subprocess.run([C + '/bin/nodetool', '-p', f'7{n}99', *a], capture_output=True, text=True, env=ENV, check=True).stdout
def status():  # 'UN'/'DN' per address from the real nodetool status, as node 1 sees it
    return dict(sorted({l.split()[1]: l.split()[0] for l in nt(1, 'status').splitlines() if re.match(r'^[UD][NLJM] ', l)}.items()))
def wait_status(want):
    for _ in range(120):
        if status() == want: return
        time.sleep(1)
    raise SystemExit('cluster never reached ' + str(want))
def sec(t): print(f'\n=== {t} ===')
prof = ExecutionProfile(load_balancing_policy=WhiteListRoundRobinPolicy(['127.0.0.1']), consistency_level=CL.QUORUM)
cluster = Cluster(['127.0.0.1'], execution_profiles={EXEC_PROFILE_DEFAULT: prof}); s = cluster.connect()
q = lambda cql, *p: list(s.execute(cql, p or None))
nt(3, 'enablegossip')   # in case an earlier run was killed in Section 8
wait_status({'127.0.0.1': 'UN', '127.0.0.2': 'UN', '127.0.0.3': 'UN'})
for ks in ['dms', 'dms2', 'probe']: s.execute(f'DROP KEYSPACE IF EXISTS {ks}')

sec('1. The cluster: version, ring, keyspaces')
print('release_version:', q('SELECT release_version FROM system.local')[0].release_version)
ring = sorted([(r.tokens, r.rpc_address) for r in q('SELECT tokens, rpc_address FROM system.local')] +
              [(r.tokens, r.rpc_address) for r in q('SELECT tokens, rpc_address FROM system.peers')], key=lambda x: int(list(x[0])[0]))
for toks, addr in ring: print(f'  node {addr}: token {list(toks)[0]}')
print('nodetool status:', status())
s.execute("CREATE KEYSPACE dms WITH replication = {'class': 'NetworkTopologyStrategy', 'datacenter1': 3}")
s.execute("CREATE KEYSPACE dms2 WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 2}")
for r in q("SELECT keyspace_name, replication FROM system_schema.keyspaces WHERE keyspace_name IN ('dms', 'dms2')"): print(' ', r.keyspace_name, dict(sorted(r.replication.items())))

sec('2. The data model: partition key, clustering columns, static columns, query rules')
s.execute('''CREATE TABLE dms.docs_by_vessel (vessel_id text, created_day date, doc_id int, doc_type text, status text, vessel_name text STATIC,
             PRIMARY KEY ((vessel_id), created_day, doc_id)) WITH CLUSTERING ORDER BY (created_day DESC, doc_id ASC)''')
rows = [('V1', '2026-12-01', 1, 'CERT', 'OK'), ('V1', '2026-12-01', 2, 'LOG', 'OK'), ('V1', '2026-12-03', 3, 'CERT', 'MISSING'), ('V1', '2026-12-05', 4, 'LOG', 'OK'),
        ('V1', '2026-12-05', 5, 'SURVEY', 'MISSING'), ('V2', '2026-12-02', 6, 'CERT', 'OK'), ('V2', '2026-12-04', 7, 'LOG', 'MISSING'), ('V2', '2026-12-04', 8, 'CERT', 'OK'),
        ('V3', '2026-12-01', 9, 'LOG', 'OK'), ('V3', '2026-12-06', 10, 'CERT', 'OK'), ('V3', '2026-12-06', 11, 'SURVEY', 'OK'), ('V3', '2026-12-07', 12, 'LOG', 'MISSING')]
ins = s.prepare('INSERT INTO dms.docs_by_vessel (vessel_id, created_day, doc_id, doc_type, status) VALUES (?, ?, ?, ?, ?)')
for r in rows: s.execute(ins, r)
for v, n in [('V1', 'MV Chennai Star'), ('V2', 'MV Kaveri'), ('V3', 'MV Nilgiri')]: s.execute('UPDATE dms.docs_by_vessel SET vessel_name = %s WHERE vessel_id = %s', (n, v))
show = lambda rs: [f'{r.created_day}/{r.doc_id}' for r in rs]
print('one partition, newest first (clustering order DESC):', show(q("SELECT * FROM dms.docs_by_vessel WHERE vessel_id = 'V1'")))
print('ORDER BY reversed:', show(q("SELECT * FROM dms.docs_by_vessel WHERE vessel_id = 'V1' ORDER BY created_day ASC, doc_id DESC")))
print('range on the first clustering column:', show(q("SELECT * FROM dms.docs_by_vessel WHERE vessel_id = 'V1' AND created_day >= '2026-12-03'")))
print('static column, same in every row of V2:', sorted({r.vessel_name for r in q("SELECT vessel_name FROM dms.docs_by_vessel WHERE vessel_id = 'V2'")}))
print('PER PARTITION LIMIT 1 (latest doc per vessel):', sorted(f'{r.vessel_id}:{r.doc_id}' for r in q('SELECT * FROM dms.docs_by_vessel PER PARTITION LIMIT 1')))
for bad in ["SELECT * FROM dms.docs_by_vessel WHERE status = 'MISSING'", "SELECT * FROM dms.docs_by_vessel WHERE vessel_id = 'V1' AND doc_id = 3",
            "SELECT * FROM dms.docs_by_vessel WHERE vessel_id = 'V1' ORDER BY doc_id DESC", "SELECT * FROM dms.docs_by_vessel WHERE created_day = '2026-12-01'"]:
    try: q(bad); print('ran?!', bad)
    except InvalidRequest as e: print('REJECTED:', bad.split('WHERE ')[1], '->', str(e).split('message="')[1].rstrip('"'))
print('with ALLOW FILTERING:', sorted(r.doc_id for r in q("SELECT doc_id FROM dms.docs_by_vessel WHERE status = 'MISSING' ALLOW FILTERING")), '(reads EVERY partition on the cluster)')

sec('3. Tokens and replicas')
s.execute('CREATE TABLE dms2.keys (k text PRIMARY KEY)')
keys = ['DMS-1001', 'DMS-1002', 'vessel-7', 'V1', 'V2', 'V3', 'சென்னை', 'Kochi']
for k in keys: s.execute('INSERT INTO dms2.keys (k) VALUES (%s)', (k,))
scan = q('SELECT k, token(k) FROM dms2.keys')
print('a full-table scan comes back in TOKEN order, not key order:')
for r in scan: print(f'  {r.k:<10} token {r.system_token_k:>21}')
print('token order sorted?', [r.system_token_k for r in scan] == sorted(r.system_token_k for r in scan))
for k in ['DMS-1001', 'V1', 'V2', 'Kochi']:
    print(f'replicas of {k!r} (RF 2): nodetool getendpoints =', sorted(nt(1, 'getendpoints', 'dms2', 'keys', k).split()),
          '| driver token map =', sorted(h.address for h in cluster.metadata.get_replicas('dms2', k.encode())))
print('token range scan (token(k) > 0):', [r.k for r in q('SELECT k FROM dms2.keys WHERE token(k) > 0')])

sec('4. The write path: memtable, flush, SSTables, compaction')
s.execute('CREATE TABLE dms.events (id int PRIMARY KEY, body text)')
def ssts(): return len(glob.glob(B + '/n1/data/dms/events-*/*-Data.db'))
for i in range(5): s.execute('INSERT INTO dms.events (id, body) VALUES (%s, %s)', (i, 'first'))
print('SSTables on node 1 before any flush:', ssts(), '(the writes sit in the commit log + memtable)')
nt(1, 'flush', 'dms', 'events'); print('after nodetool flush:', ssts())
for i in range(3, 8): s.execute('INSERT INTO dms.events (id, body) VALUES (%s, %s)', (i, 'second'))
nt(1, 'flush', 'dms', 'events'); print('after more writes + flush:', ssts(), '(ids 3 and 4 now live in BOTH files)')
print('read merges them, newest wins:', [(r.id, r.body) for r in sorted(q('SELECT * FROM dms.events'), key=lambda r: r.id)])
nt(1, 'compact', 'dms', 'events'); print('after nodetool compact:', ssts())

sec('5. Last write wins: timestamps and the tie rules')
s.execute('CREATE TABLE dms.lww (pk int PRIMARY KEY, a text, b int)')
cases = [('higher timestamp wins, even if it arrives first', ["UPDATE dms.lww USING TIMESTAMP 200 SET a = 'new' WHERE pk = 1", "UPDATE dms.lww USING TIMESTAMP 100 SET a = 'old' WHERE pk = 1"]),
         ('same timestamp, both live: the bigger value wins', ["UPDATE dms.lww USING TIMESTAMP 20 SET a = 'banana' WHERE pk = 2", "UPDATE dms.lww USING TIMESTAMP 20 SET a = 'apple' WHERE pk = 2"]),
         ('same timestamp, ints: bytes compared unsigned, so -1 beats 1', ["UPDATE dms.lww USING TIMESTAMP 30 SET b = 1 WHERE pk = 3", "UPDATE dms.lww USING TIMESTAMP 30 SET b = -1 WHERE pk = 3"]),
         ('same timestamp, write vs delete: the tombstone wins', ["UPDATE dms.lww USING TIMESTAMP 40 SET a = 'x' WHERE pk = 4", "DELETE a FROM dms.lww USING TIMESTAMP 40 WHERE pk = 4"]),
         ('row delete at 60, UPDATE b at 61: row comes back with only b', ["INSERT INTO dms.lww (pk, a, b) VALUES (5, 'x', 1) USING TIMESTAMP 50", "DELETE FROM dms.lww USING TIMESTAMP 60 WHERE pk = 5", "UPDATE dms.lww USING TIMESTAMP 61 SET b = 9 WHERE pk = 5"]),
         ('INSERT then delete both columns: the row marker keeps an all-null row', ["INSERT INTO dms.lww (pk, a, b) VALUES (6, 'x', 1) USING TIMESTAMP 70", "DELETE a, b FROM dms.lww USING TIMESTAMP 71 WHERE pk = 6"]),
         ('UPDATE then delete both columns: no marker, the row is gone', ["UPDATE dms.lww USING TIMESTAMP 70 SET a = 'x', b = 1 WHERE pk = 7", "DELETE a, b FROM dms.lww USING TIMESTAMP 71 WHERE pk = 7"])]
for pk, (why, stmts) in enumerate(cases, 1):
    for st in stmts: s.execute(st)
    print(f'{why}:', [(r.a, r.b, r.writetime_a, r.writetime_b) for r in q('SELECT a, b, writetime(a), writetime(b) FROM dms.lww WHERE pk = %s', pk)])

sec('6. Tombstones you create without noticing (real sstabledump of node 1)')
s.execute('CREATE TABLE dms.tomb (pk text, ck int, v text, PRIMARY KEY (pk, ck))')
s.execute("INSERT INTO dms.tomb (pk, ck, v) VALUES ('a', 1, null) USING TIMESTAMP 10")
s.execute("DELETE FROM dms.tomb USING TIMESTAMP 11 WHERE pk = 'b' AND ck = 1")
s.execute("DELETE FROM dms.tomb USING TIMESTAMP 12 WHERE pk = 'c' AND ck >= 2 AND ck < 5")
s.execute("DELETE FROM dms.tomb USING TIMESTAMP 13 WHERE pk = 'd'")
nt(1, 'flush', 'dms', 'tomb')
dump = json.loads(subprocess.run([C + '/tools/bin/sstabledump', glob.glob(B + '/n1/data/dms/tomb-*/*-Data.db')[0]], capture_output=True, text=True, env=dict(ENV, CASSANDRA_CONF=B + '/n1/conf')).stdout)
def strip(o):  # drop the wall-clock fields (local_delete_time) and byte positions so the output repeats
    if isinstance(o, dict): return {k: strip(v) for k, v in o.items() if k not in ('local_delete_time', 'position')}
    if isinstance(o, list): return [strip(x) for x in o]
    return o
for p in sorted(strip(dump), key=lambda p: p['partition']['key']): print(' ', json.dumps(p, ensure_ascii=False))
print('rows visible to CQL:', [(r.pk, r.ck, r.v) for r in q('SELECT * FROM dms.tomb')])
print('gc_grace_seconds default:', q("SELECT gc_grace_seconds FROM system_schema.tables WHERE keyspace_name = 'dms' AND table_name = 'tomb'")[0].gc_grace_seconds)

sec('7. TTL')
s.execute('CREATE TABLE dms.otp (phone text PRIMARY KEY, code text)')
s.execute("INSERT INTO dms.otp (phone, code) VALUES ('98400', '4711') USING TTL 3")
t = q("SELECT code, ttl(code) FROM dms.otp WHERE phone = '98400'")[0]
print('just written: code', t.code, '| 1 <= ttl <= 3:', 1 <= t.ttl_code <= 3)
time.sleep(4.5); print('after 4.5 s:', q("SELECT * FROM dms.otp WHERE phone = '98400'"), '(expired, and the expired cell became a tombstone)')

sec('8. Consistency levels with a node down (real nodetool disablegossip on node 3)')
s.execute('CREATE TABLE dms.cl (k text PRIMARY KEY, v int)'); s.execute('CREATE TABLE dms2.cl (k text PRIMARY KEY, v int)')
def tryq(label, cql, p, cl):
    try: s.execute(SimpleStatement(cql, consistency_level=cl), p); print(f'  {label} at {CL.value_to_name[cl]}: OK')
    except NoHostAvailable as e:   # the driver retries an Unavailable on the next host; we allow only node 1, so it gives up with the server's error inside
        (u,) = e.errors.values(); assert isinstance(u, Unavailable), u
        print(f'  {label} at {CL.value_to_name[cl]}: Unavailable -> "{str(u).split('message=\"')[1].split('\"')[0]}", required {u.required_replicas}, alive {u.alive_replicas}')
tryq('RF 3 write, all up', 'INSERT INTO dms.cl (k, v) VALUES (%s, %s)', ('x', 1), CL.ALL)
nt(3, 'disablegossip'); wait_status({'127.0.0.1': 'UN', '127.0.0.2': 'UN', '127.0.0.3': 'DN'})
print('node 1 now sees:', status())
for cl in [CL.ONE, CL.QUORUM, CL.ALL]: tryq('RF 3 write', 'INSERT INTO dms.cl (k, v) VALUES (%s, %s)', ('x', 2), cl)
for cl in [CL.QUORUM, CL.ALL]: tryq('RF 3 read ', 'SELECT * FROM dms.cl WHERE k = %s', ('x',), cl)
for k in ['DMS-1001', 'V1']:
    reps = sorted(h.address for h in cluster.metadata.get_replicas('dms2', k.encode()))
    tryq(f'RF 2 write of {k!r} (replicas {reps})', 'INSERT INTO dms2.cl (k, v) VALUES (%s, %s)', (k, 1), CL.QUORUM)
nt(3, 'enablegossip'); wait_status({'127.0.0.1': 'UN', '127.0.0.2': 'UN', '127.0.0.3': 'UN'})
print('node 3 back:', status())
print('read after it came back, QUORUM:', [r.v for r in q('SELECT v FROM dms.cl WHERE k = %s', 'x')])

sec('9. Lightweight transactions, counters, batches')
s.execute('CREATE TABLE dms.locks (name text PRIMARY KEY, owner text, status text)')
r = q("INSERT INTO dms.locks (name, owner, status) VALUES ('nightly-sync', 'pod-a', 'RUNNING') IF NOT EXISTS")[0]; print('pod-a INSERT IF NOT EXISTS: applied', r[0])
r = q("INSERT INTO dms.locks (name, owner, status) VALUES ('nightly-sync', 'pod-b', 'RUNNING') IF NOT EXISTS")[0]; print('pod-b INSERT IF NOT EXISTS: applied', r[0], '| current owner', r.owner)
r = q("UPDATE dms.locks SET status = 'DONE' WHERE name = 'nightly-sync' IF owner = 'pod-b'")[0]; print("UPDATE ... IF owner = 'pod-b': applied", r[0], '| owner is', r.owner)
r = q("UPDATE dms.locks SET status = 'DONE' WHERE name = 'nightly-sync' IF owner = 'pod-a'")[0]; print("UPDATE ... IF owner = 'pod-a': applied", r[0])
s.execute('CREATE TABLE dms.views (doc_id int PRIMARY KEY, n counter)')
for _ in range(5): s.execute('UPDATE dms.views SET n = n + 1 WHERE doc_id = 1')
s.execute('UPDATE dms.views SET n = n - 2 WHERE doc_id = 1'); print('counter after +5 -2:', q('SELECT n FROM dms.views WHERE doc_id = 1')[0].n)
try: s.execute('INSERT INTO dms.views (doc_id, n) VALUES (2, 10)')
except InvalidRequest as e: print('INSERT into a counter table ->', str(e).split('message="')[1].rstrip('"'))
f = s.execute_async("BEGIN BATCH INSERT INTO dms.events (id, body) VALUES (100, '" + 'x' * 3000 + "'); INSERT INTO dms.events (id, body) VALUES (101, '" + 'y' * 3000 + "'); APPLY BATCH"); f.result()
print('warning on a 6 KB multi-partition logged batch:', f.warnings)

sec('10. Indexes: SAI, and materialized views')
try: q("SELECT doc_id FROM dms.docs_by_vessel WHERE doc_type = 'CERT'")
except InvalidRequest: print('before the index: doc_type query rejected')
s.execute("CREATE INDEX docs_type_sai ON dms.docs_by_vessel (doc_type) USING 'sai'")
for _ in range(60):
    if q("SELECT is_queryable FROM system_views.sai_column_indexes WHERE keyspace_name = 'dms' AND index_name = 'docs_type_sai'" ) and all(r.is_queryable for r in q("SELECT is_queryable FROM system_views.sai_column_indexes WHERE keyspace_name = 'dms' AND index_name = 'docs_type_sai'")): break
    time.sleep(1)
print("after CREATE INDEX ... USING 'sai':", sorted(r.doc_id for r in q("SELECT doc_id FROM dms.docs_by_vessel WHERE doc_type = 'CERT'")))
MV = 'CREATE MATERIALIZED VIEW dms.docs_by_status AS SELECT {} FROM dms.docs_by_vessel WHERE status IS NOT NULL AND vessel_id IS NOT NULL AND created_day IS NOT NULL AND doc_id IS NOT NULL PRIMARY KEY ((status), vessel_id, created_day, doc_id)'
try: s.execute(MV.format('*'))
except InvalidRequest as e: print('MV with SELECT * ->', str(e).split('message="')[1].rstrip('"'))
f = s.execute_async(MV.format('vessel_id, created_day, doc_id, status, doc_type')); f.result()
print('MV without the static column: created; server warnings:', f.warnings)
for _ in range(60):
    got = sorted(r.doc_id for r in q("SELECT doc_id FROM dms.docs_by_status WHERE status = 'MISSING'"))
    if len(got) == 4: break
    time.sleep(1)
print("the view answers 'all MISSING docs' from ONE partition:", got)

sec('11. Paging')
st = SimpleStatement('SELECT doc_id FROM dms.docs_by_vessel', fetch_size=5)
rs = s.execute(st); pages = [len(rs.current_rows)]
while rs.has_more_pages: rs = s.execute(st, paging_state=rs.paging_state); pages.append(len(rs.current_rows))
print('12 rows with fetch_size 5 -> pages of', pages)
cluster.shutdown()
```

Real output (one more run after the 6 identical ones, md5 `75a8aa3a`):

```text
=== 1. The cluster: version, ring, keyspaces ===
release_version: 5.0.9
  node 127.0.0.1: token -9223372036854775808
  node 127.0.0.2: token -3074457345618258603
  node 127.0.0.3: token 3074457345618258602
nodetool status: {'127.0.0.1': 'UN', '127.0.0.2': 'UN', '127.0.0.3': 'UN'}
  dms {'class': 'org.apache.cassandra.locator.NetworkTopologyStrategy', 'datacenter1': '3'}
  dms2 {'class': 'org.apache.cassandra.locator.SimpleStrategy', 'replication_factor': '2'}

=== 2. The data model: partition key, clustering columns, static columns, query rules ===
one partition, newest first (clustering order DESC): ['2026-12-05/4', '2026-12-05/5', '2026-12-03/3', '2026-12-01/1', '2026-12-01/2']
ORDER BY reversed: ['2026-12-01/2', '2026-12-01/1', '2026-12-03/3', '2026-12-05/5', '2026-12-05/4']
range on the first clustering column: ['2026-12-05/4', '2026-12-05/5', '2026-12-03/3']
static column, same in every row of V2: ['MV Kaveri']
PER PARTITION LIMIT 1 (latest doc per vessel): ['V1:4', 'V2:7', 'V3:12']
REJECTED: status = 'MISSING' -> Cannot execute this query as it might involve data filtering and thus may have unpredictable performance. If you want to execute this query despite the performance unpredictability, use ALLOW FILTERING
REJECTED: vessel_id = 'V1' AND doc_id = 3 -> PRIMARY KEY column "doc_id" cannot be restricted as preceding column "created_day" is not restricted
REJECTED: vessel_id = 'V1' ORDER BY doc_id DESC -> Order by currently only supports the ordering of columns following their declared order in the PRIMARY KEY
REJECTED: created_day = '2026-12-01' -> Cannot execute this query as it might involve data filtering and thus may have unpredictable performance. If you want to execute this query despite the performance unpredictability, use ALLOW FILTERING
with ALLOW FILTERING: [3, 5, 7, 12] (reads EVERY partition on the cluster)

=== 3. Tokens and replicas ===
a full-table scan comes back in TOKEN order, not key order:
  V2         token  -8534486520403070043
  V3         token  -5047567375747004667
  V1         token  -1596062776708371513
  சென்னை     token   3128158789539301145
  vessel-7   token   7809939579170562821
  Kochi      token   8316711278522209904
  DMS-1001   token   8945108267704687933
  DMS-1002   token   9026108523538535473
token order sorted? True
replicas of 'DMS-1001' (RF 2): nodetool getendpoints = ['127.0.0.1', '127.0.0.2'] | driver token map = ['127.0.0.1', '127.0.0.2']
replicas of 'V1' (RF 2): nodetool getendpoints = ['127.0.0.1', '127.0.0.3'] | driver token map = ['127.0.0.1', '127.0.0.3']
replicas of 'V2' (RF 2): nodetool getendpoints = ['127.0.0.2', '127.0.0.3'] | driver token map = ['127.0.0.2', '127.0.0.3']
replicas of 'Kochi' (RF 2): nodetool getendpoints = ['127.0.0.1', '127.0.0.2'] | driver token map = ['127.0.0.1', '127.0.0.2']
token range scan (token(k) > 0): ['சென்னை', 'vessel-7', 'Kochi', 'DMS-1001', 'DMS-1002']

=== 4. The write path: memtable, flush, SSTables, compaction ===
SSTables on node 1 before any flush: 0 (the writes sit in the commit log + memtable)
after nodetool flush: 1
after more writes + flush: 2 (ids 3 and 4 now live in BOTH files)
read merges them, newest wins: [(0, 'first'), (1, 'first'), (2, 'first'), (3, 'second'), (4, 'second'), (5, 'second'), (6, 'second'), (7, 'second')]
after nodetool compact: 1

=== 5. Last write wins: timestamps and the tie rules ===
higher timestamp wins, even if it arrives first: [('new', None, 200, None)]
same timestamp, both live: the bigger value wins: [('banana', None, 20, None)]
same timestamp, ints: bytes compared unsigned, so -1 beats 1: [(None, -1, None, 30)]
same timestamp, write vs delete: the tombstone wins: []
row delete at 60, UPDATE b at 61: row comes back with only b: [(None, 9, None, 61)]
INSERT then delete both columns: the row marker keeps an all-null row: [(None, None, None, None)]
UPDATE then delete both columns: no marker, the row is gone: []

=== 6. Tombstones you create without noticing (real sstabledump of node 1) ===
  {"table kind": "REGULAR", "partition": {"key": ["a"]}, "rows": [{"type": "row", "clustering": [1], "liveness_info": {"tstamp": "1970-01-01T00:00:00.000010Z"}, "cells": [{"name": "v", "deletion_info": {}}]}]}
  {"table kind": "REGULAR", "partition": {"key": ["b"]}, "rows": [{"type": "row", "clustering": [1], "deletion_info": {"marked_deleted": "1970-01-01T00:00:00.000011Z"}, "cells": []}]}
  {"table kind": "REGULAR", "partition": {"key": ["c"]}, "rows": [{"type": "range_tombstone_bound", "start": {"type": "inclusive", "clustering": [2], "deletion_info": {"marked_deleted": "1970-01-01T00:00:00.000012Z"}}}, {"type": "range_tombstone_bound", "end": {"type": "exclusive", "clustering": [5], "deletion_info": {"marked_deleted": "1970-01-01T00:00:00.000012Z"}}}]}
  {"table kind": "REGULAR", "partition": {"key": ["d"], "deletion_info": {"marked_deleted": "1970-01-01T00:00:00.000013Z"}}, "rows": []}
rows visible to CQL: [('a', 1, None)]
gc_grace_seconds default: 864000

=== 7. TTL ===
just written: code 4711 | 1 <= ttl <= 3: True
after 4.5 s: [] (expired, and the expired cell became a tombstone)

=== 8. Consistency levels with a node down (real nodetool disablegossip on node 3) ===
  RF 3 write, all up at ALL: OK
node 1 now sees: {'127.0.0.1': 'UN', '127.0.0.2': 'UN', '127.0.0.3': 'DN'}
  RF 3 write at ONE: OK
  RF 3 write at QUORUM: OK
  RF 3 write at ALL: Unavailable -> "Cannot achieve consistency level ALL", required 3, alive 2
  RF 3 read  at QUORUM: OK
  RF 3 read  at ALL: Unavailable -> "Cannot achieve consistency level ALL", required 3, alive 2
  RF 2 write of 'DMS-1001' (replicas ['127.0.0.1', '127.0.0.2']) at QUORUM: OK
  RF 2 write of 'V1' (replicas ['127.0.0.1', '127.0.0.3']) at QUORUM: Unavailable -> "Cannot achieve consistency level QUORUM", required 2, alive 1
node 3 back: {'127.0.0.1': 'UN', '127.0.0.2': 'UN', '127.0.0.3': 'UN'}
read after it came back, QUORUM: [2]

=== 9. Lightweight transactions, counters, batches ===
pod-a INSERT IF NOT EXISTS: applied True
pod-b INSERT IF NOT EXISTS: applied False | current owner pod-a
UPDATE ... IF owner = 'pod-b': applied False | owner is pod-a
UPDATE ... IF owner = 'pod-a': applied True
counter after +5 -2: 3
INSERT into a counter table -> INSERT statements are not allowed on counter tables, use UPDATE instead
warning on a 6 KB multi-partition logged batch: ['Batch for [dms.events] is of size 6140, exceeding specified threshold of 5120 by 1020.']

=== 10. Indexes: SAI, and materialized views ===
before the index: doc_type query rejected
after CREATE INDEX ... USING 'sai': [1, 3, 6, 8, 10]
MV with SELECT * -> Cannot include static column 'vessel_name' in materialized view 'docs_by_status'
MV without the static column: created; server warnings: ['Materialized views are experimental and are not recommended for production use.']
the view answers 'all MISSING docs' from ONE partition: [3, 5, 7, 12]

=== 11. Paging ===
12 rows with fetch_size 5 -> pages of [5, 5, 2]
```

## 15. The real Java driver (java-driver-core 4.19.4)
```java
import com.datastax.oss.driver.api.core.*;
import com.datastax.oss.driver.api.core.config.*;
import com.datastax.oss.driver.api.core.cql.*;
import com.datastax.oss.driver.api.core.metadata.*;
import com.datastax.oss.driver.api.core.metadata.token.*;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

// Dev Essentials Day 17: the REAL Java driver (org.apache.cassandra:java-driver-core 4.19.4) against the REAL 3-node Cassandra 5.0.9.
// run: java -cp '/tmp/d17c/jars/*' CassandraJavaLab.java     (prints nothing that changes between runs)
public class CassandraJavaLab {
    record Doc(String vesselId, LocalDate day, int docId, String type) {}

    static String read(DriverExecutionProfile p, DefaultDriverOption o) {
        // entrySet() gives the raw config values. (My first version called getString() on every option: the profile CACHES the first
        // typed read, so getString() on the Duration option request.timeout broke every request afterwards with a ClassCastException.)
        for (Map.Entry<String, Object> e : p.entrySet()) if (e.getKey().equals(o.getPath())) return String.valueOf(e.getValue());
        return "?";
    }

    public static void main(String[] args) throws Exception {
        try (CqlSession s = CqlSession.builder()
                .addContactPoint(new InetSocketAddress("127.0.0.1", 9042))
                .withLocalDatacenter("datacenter1")                     // REQUIRED with a contact point: the default policy only uses local-DC nodes
                .build()) {
            System.out.println("=== 1. Driver defaults (read from the real config) ===");
            DriverExecutionProfile p = s.getContext().getConfig().getDefaultProfile();
            for (DefaultDriverOption o : List.of(DefaultDriverOption.REQUEST_CONSISTENCY, DefaultDriverOption.REQUEST_SERIAL_CONSISTENCY,
                    DefaultDriverOption.REQUEST_PAGE_SIZE, DefaultDriverOption.REQUEST_TIMEOUT, DefaultDriverOption.REQUEST_DEFAULT_IDEMPOTENCE,
                    DefaultDriverOption.LOAD_BALANCING_POLICY_CLASS, DefaultDriverOption.RETRY_POLICY_CLASS, DefaultDriverOption.RECONNECTION_POLICY_CLASS,
                    DefaultDriverOption.CONNECTION_POOL_LOCAL_SIZE, DefaultDriverOption.CONNECTION_MAX_REQUESTS, DefaultDriverOption.PROTOCOL_VERSION))
                System.out.println("  " + o.getPath() + " = " + (!p.isDefined(o) ? "(not set: negotiated)" : read(p, o)));
            System.out.println("  nodes seen: " + s.getMetadata().getNodes().values().stream().map(n -> n.getEndPoint().resolve().toString() + " " + n.getState()).sorted().toList());
            System.out.println("  negotiated protocol: " + s.getContext().getProtocolVersion());

            System.out.println("=== 2. Schema and prepared statements ===");
            s.execute("DROP KEYSPACE IF EXISTS jlab");
            s.execute("CREATE KEYSPACE jlab WITH replication = {'class': 'NetworkTopologyStrategy', 'datacenter1': 3}");
            s.execute("CREATE TABLE jlab.docs (vessel_id text, day date, doc_id int, type text, PRIMARY KEY ((vessel_id), day, doc_id)) WITH CLUSTERING ORDER BY (day DESC, doc_id ASC)");
            PreparedStatement ins = s.prepare("INSERT INTO jlab.docs (vessel_id, day, doc_id, type) VALUES (?, ?, ?, ?)");
            System.out.println("  prepared: partition key index " + ins.getPartitionKeyIndices() + ", " + ins.getVariableDefinitions().size() + " variables, idempotent=" + ins.bind().isIdempotent());
            List<CompletionStage<AsyncResultSet>> fs = new ArrayList<>();
            for (int i = 1; i <= 20; i++)                                 // 20 async writes in flight at once
                fs.add(s.executeAsync(ins.bind("V" + (i % 3 + 1), LocalDate.of(2026, 12, 1 + i % 7), i, i % 2 == 0 ? "CERT" : "LOG")
                        .setConsistencyLevel(DefaultConsistencyLevel.QUORUM).setIdempotent(true)));
            for (var f : fs) f.toCompletableFuture().get(10, TimeUnit.SECONDS);
            System.out.println("  20 async QUORUM inserts done");
            PreparedStatement sel = s.prepare("SELECT * FROM jlab.docs WHERE vessel_id = ?");
            List<Doc> v1 = new ArrayList<>();
            for (Row r : s.execute(sel.bind("V1"))) v1.add(new Doc(r.getString("vessel_id"), r.getLocalDate("day"), r.getInt("doc_id"), r.getString("type")));
            System.out.println("  V1 (day DESC): " + v1.stream().map(d -> d.day() + "/" + d.docId()).toList());

            System.out.println("=== 3. Paging ===");
            SimpleStatement all = SimpleStatement.newInstance("SELECT doc_id FROM jlab.docs").setPageSize(6);
            AsyncResultSet page = s.executeAsync(all).toCompletableFuture().get(); int n = 0; List<Integer> pages = new ArrayList<>();
            while (true) {                                            // the async API shows the pages; the sync ResultSet fetches the next page silently while you iterate
                int k = 0; for (Row r : page.currentPage()) k++;
                pages.add(k); n += k;
                if (!page.hasMorePages()) break;
                page = page.fetchNextPage().toCompletableFuture().get();
            }
            int viaSync = 0; for (Row r : s.execute(all)) viaSync++;
            System.out.println("  plain for-each over the sync ResultSet: " + viaSync + " rows (pages fetched behind your back)");
            System.out.println("  " + n + " rows, page size 6 -> pages " + pages);
            ResultSet first = s.execute(all);
            ByteBuffer state = first.getExecutionInfo().getPagingState();
            ResultSet second = s.execute(all.setPagingState(state));
            System.out.println("  resume from a saved paging state: next page has " + second.getAvailableWithoutFetching() + " rows");

            System.out.println("=== 4. Lightweight transaction ===");
            s.execute("CREATE TABLE jlab.locks (name text PRIMARY KEY, owner text)");
            PreparedStatement lock = s.prepare("INSERT INTO jlab.locks (name, owner) VALUES (?, ?) IF NOT EXISTS");
            for (String pod : List.of("pod-a", "pod-b")) {
                ResultSet r = s.execute(lock.bind("nightly-sync", pod));
                boolean applied = r.wasApplied();                     // ask BEFORE one(): after the row is consumed it throws IllegalStateException
                Row row = r.one();                                    // applied: only the [applied] column; not applied: [applied] + the CURRENT values
                System.out.println("  " + pod + ": wasApplied=" + applied + ", columns " + row.getColumnDefinitions().size()
                        + (applied ? "" : ", current owner " + row.getString("owner")));
            }

            System.out.println("=== 5. Batch and warnings ===");
            BatchStatement b = BatchStatement.newInstance(DefaultBatchType.LOGGED)
                    .add(ins.bind("V9", LocalDate.of(2026, 12, 9), 100, "x".repeat(3000))).add(ins.bind("V8", LocalDate.of(2026, 12, 9), 101, "y".repeat(3000)));
            System.out.println("  warnings: " + s.execute(b).getExecutionInfo().getWarnings());

            System.out.println("=== 6. Tokens and replicas from the driver's metadata ===");
            TokenMap tm = s.getMetadata().getTokenMap().orElseThrow();
            System.out.println("  partitioner: " + tm.getPartitionerName());
            for (String k : List.of("DMS-1001", "V1", "V2", "சென்னை")) {
                Token t = tm.newToken(ByteBuffer.wrap(k.getBytes(StandardCharsets.UTF_8)));
                long server = s.execute(SimpleStatement.newInstance("SELECT token(?) FROM system.local", k)).one().getLong(0);
                Set<Node> reps = tm.getReplicas("jlab", ByteBuffer.wrap(k.getBytes(StandardCharsets.UTF_8)));
                System.out.println("  " + k + ": driver " + t + " | server token() " + server + " | replicas (RF 3) " + reps.size());
            }
            try { s.execute("SELECT * FROM jlab.docs WHERE type = 'CERT'"); }
            catch (com.datastax.oss.driver.api.core.servererrors.InvalidQueryException e) { System.out.println("=== 7. Errors ===\n  InvalidQueryException: " + e.getMessage().substring(0, 60) + "..."); }
            s.execute("DROP KEYSPACE jlab");
        }
    }
}
```

Real output (md5 `89ab90a5` on 6 runs):

```text
=== 1. Driver defaults (read from the real config) ===
  basic.request.consistency = LOCAL_ONE
  basic.request.serial-consistency = SERIAL
  basic.request.page-size = 5000
  basic.request.timeout = 2 seconds
  basic.request.default-idempotence = false
  basic.load-balancing-policy.class = DefaultLoadBalancingPolicy
  advanced.retry-policy.class = DefaultRetryPolicy
  advanced.reconnection-policy.class = ExponentialReconnectionPolicy
  advanced.connection.pool.local.size = 1
  advanced.connection.max-requests-per-connection = 1024
  advanced.protocol.version = (not set: negotiated)
  nodes seen: [/127.0.0.1:9042 UP, /127.0.0.2:9042 UP, /127.0.0.3:9042 UP]
  negotiated protocol: V5
=== 2. Schema and prepared statements ===
  prepared: partition key index [0], 4 variables, idempotent=null
  20 async QUORUM inserts done
  V1 (day DESC): [2026-12-07/6, 2026-12-06/12, 2026-12-05/18, 2026-12-04/3, 2026-12-03/9, 2026-12-02/15]
=== 3. Paging ===
  plain for-each over the sync ResultSet: 20 rows (pages fetched behind your back)
  20 rows, page size 6 -> pages [6, 6, 6, 2]
  resume from a saved paging state: next page has 6 rows
=== 4. Lightweight transaction ===
  pod-a: wasApplied=true, columns 1
  pod-b: wasApplied=false, columns 3, current owner pod-a
=== 5. Batch and warnings ===
  warnings: [Batch for [jlab.docs] is of size 6156, exceeding specified threshold of 5120 by 1036.]
=== 6. Tokens and replicas from the driver's metadata ===
  partitioner: org.apache.cassandra.dht.Murmur3Partitioner
  DMS-1001: driver Murmur3Token(8945108267704687933) | server token() 8945108267704687933 | replicas (RF 3) 3
  V1: driver Murmur3Token(-1596062776708371513) | server token() -1596062776708371513 | replicas (RF 3) 3
  V2: driver Murmur3Token(-8534486520403070043) | server token() -8534486520403070043 | replicas (RF 3) 3
  சென்னை: driver Murmur3Token(3128158789539301145) | server token() 3128158789539301145 | replicas (RF 3) 3
=== 7. Errors ===
  InvalidQueryException: Cannot execute this query as it might involve data filtering...
```

**What the output teaches:**
- **Defaults** (read from the real config): consistency **`LOCAL_ONE`** (not QUORUM! set `basic.request.consistency = LOCAL_QUORUM` in `application.conf` for most business data), page size **5000**, request timeout **2 seconds**, statements **not idempotent** by default (so the driver won't retry them on a timeout or speculatively; mark idempotent writes with `setIdempotent(true)`), one connection per node with up to **1024** requests in flight, protocol **V5** negotiated with 5.0.
- **`withLocalDatacenter("datacenter1")` is required** when you give contact points: the default load-balancing policy only sends to the local DC, and the driver refuses to guess.
- **One `CqlSession` per app** (thread-safe, holds the pools); **prepare once, bind many** (the server parses once; the driver learns the partition key index `[0]` for token-aware routing).
- **The four gotchas I hit, each now in the code:** (1) the sync `ResultSet` fetches pages silently while you iterate (20 rows in a for-each) and has no `fetchNextPage()`; the **async** `AsyncResultSet` shows the pages `[6, 6, 6, 2]`. (2) `DriverExecutionProfile.getString()` on a non-string option **cached** the wrong type and broke every later request; read options with the right typed getter. (3) An **applied** LWT row has **1 column** (`[applied]`); a refused one has **3** (`[applied]` + the current row). (4) Call **`wasApplied()` before `one()`**.
- The driver computes the **same token** as the server (`Murmur3Token(8945108267704687933)` for `DMS-1001`) and the replicas, which is how token-aware routing works.

**Spring Data Cassandra (from memory, not run on the box):**
```java
// application.yml
// spring.cassandra.contact-points: cass1:9042,cass2:9042
// spring.cassandra.local-datacenter: ap-south-1
// spring.cassandra.keyspace-name: dms
// spring.cassandra.request.consistency: local_quorum

@Table("docs_by_vessel")
record DocByVessel(
    @PrimaryKeyColumn(name = "vessel_id", type = PrimaryKeyType.PARTITIONED) String vesselId,
    @PrimaryKeyColumn(name = "created_day", ordinal = 0, type = PrimaryKeyType.CLUSTERED, ordering = Ordering.DESCENDING) LocalDate createdDay,
    @PrimaryKeyColumn(name = "doc_id", ordinal = 1, type = PrimaryKeyType.CLUSTERED) int docId,
    String docType, String status) {}

interface DocRepo extends CassandraRepository<DocByVessel, MapId> {
    List<DocByVessel> findByVesselId(String vesselId);                       // partition key: fine
    Slice<DocByVessel> findByVesselId(String vesselId, Pageable p);          // paging state under the hood
    // List<DocByVessel> findByStatus(String s);   <- would need ALLOW FILTERING or an index: don't
}
```
- `CassandraTemplate` / `CqlTemplate` for full control; `InsertOptions.builder().withInsertNulls(false)` to avoid null tombstones (check the exact option name in your version); `@Query` for custom CQL.

## 16. The cross-check: MiniCassandra vs the real cluster vs the real driver vs Python
```python
# Independent check of MiniCassandra.java (JDK only) against the REAL Cassandra 5.0.9 cluster, the real Python driver and a plain-Python model.
#  part 1: 3,000 text keys + 1,000 int keys -> token (real server token(), the driver's murmur3, the Python model, MiniCassandra)
#  part 2: 1,000 keys x RF 1, 2, 3 -> replicas (the driver's token map from the real ring, the Python model, MiniCassandra) + 30 keys by real nodetool getendpoints
#  part 3: 1,500 random write histories (2-6 writes/deletes with clashing timestamps), run on the real server in SHUFFLED order -> the row read back
# usage: python xcheck.py [damage] [seed]   ("damage" spoils every 100th MiniCassandra answer: the check must count exactly those)
import sys, random, subprocess, os, struct
from cassandra.cluster import Cluster, ExecutionProfile, EXEC_PROFILE_DEFAULT
from cassandra.policies import WhiteListRoundRobinPolicy
from cassandra import ConsistencyLevel as CL
from cassandra.metadata import Murmur3Token
seed = int(sys.argv[2]) if len(sys.argv) > 2 else 2717; R = random.Random(seed); damage = len(sys.argv) > 1 and sys.argv[1] == 'damage'
HERE = os.path.dirname(os.path.abspath(__file__)); B = '/tmp/d17c'

# ---- the plain-Python model (written separately from the Java; same rules) ----
M64 = (1 << 64) - 1
def s64(x): x &= M64; return x - (1 << 64) if x >> 63 else x
def rotl(x, r): x &= M64; return ((x << r) | (x >> (64 - r))) & M64
def fmix(k):
    k &= M64; k ^= k >> 33; k = (k * 0xff51afd7ed558ccd) & M64; k ^= k >> 33; k = (k * 0xc4ceb9fe1a85ec53) & M64; k ^= k >> 33; return k
def py_token(data):
    c1, c2 = 0x87c37b91114253d5, 0x4cf5ad432745937f; n = len(data); h1 = h2 = 0
    for i in range(n // 16):
        k1, k2 = struct.unpack_from('<QQ', data, i * 16)
        k1 = (k1 * c1) & M64; k1 = rotl(k1, 31); k1 = (k1 * c2) & M64; h1 ^= k1; h1 = rotl(h1, 27); h1 = (h1 + h2) & M64; h1 = (h1 * 5 + 0x52dce729) & M64
        k2 = (k2 * c2) & M64; k2 = rotl(k2, 33); k2 = (k2 * c1) & M64; h2 ^= k2; h2 = rotl(h2, 31); h2 = (h2 + h1) & M64; h2 = (h2 * 5 + 0x38495ab5) & M64
    tail = data[n // 16 * 16:]; sb = [b - 256 if b > 127 else b for b in tail]   # Cassandra's tail bytes are SIGNED
    k1 = k2 = 0
    for j in range(len(tail) - 1, 7, -1): k2 ^= (sb[j] << ((j - 8) * 8)) & M64
    if len(tail) > 8: k2 = (k2 * c2) & M64; k2 = rotl(k2, 33); k2 = (k2 * c1) & M64; h2 ^= k2
    for j in range(min(len(tail), 8) - 1, -1, -1): k1 ^= (sb[j] << (j * 8)) & M64
    if tail: k1 = (k1 * c1) & M64; k1 = rotl(k1, 31); k1 = (k1 * c2) & M64; h1 ^= k1
    h1 ^= n; h2 ^= n; h1 = (h1 + h2) & M64; h2 = (h2 + h1) & M64; h1 = fmix(h1); h2 = fmix(h2); h1 = (h1 + h2) & M64
    t = s64(h1); return 2**63 - 1 if t == -2**63 else t
RING = [-2**63, -3074457345618258603, 3074457345618258602]
def py_replicas(tok, rf):
    first = next((i for i, t in enumerate(RING) if t >= tok), 0)
    return ','.join(str((first + s) % 3) for s in range(rf))
def py_bytes(col, v): return v.encode() if col == 'a' else struct.pack('>i', int(v))
def py_reconcile(ops):
    best = {}; marker = rowdel = None
    for op in ops:
        p = op.split(' '); t = int(p[1])
        if p[0] == 'DR': rowdel = t if rowdel is None else max(rowdel, t); continue
        if p[0] == 'I': marker = t if marker is None else max(marker, t); writes = [('a', p[2]), ('b', p[3])]
        elif p[0][0] == 'U': writes = [(p[0][1], p[2])]
        else: writes = [(p[0][1], None)]
        for col, v in writes:
            cand = (t, 1 if v is None else 0, b'' if v is None else py_bytes(col, v), v)   # order: timestamp, then tombstone, then value bytes
            if col not in best or cand[:3] > best[col][:3]: best[col] = cand
    alive = marker is not None and (rowdel is None or marker > rowdel); out = []
    for col in 'ab':
        c = best.get(col)
        if c and c[1] == 0 and (rowdel is None or c[0] > rowdel): alive = True; out.append(f'{col}={c[3]}@{c[0]}')
        else: out.append(f'{col}=null')
    return 'row ' + ' '.join(out) if alive else 'no row'

# ---- the inputs ----
ALPH = ['abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_', 'அஆஇஈஉஊஎஏஐஒஓகஙசஞடணதநபமயரலவழளறன்ாிீுூெேை', 'éüñçàöÅØß', '中文船舶文件证书', '🚢⚓🌊']
keys = set()
while len(keys) < 3000:
    k = ''.join(R.choice(R.choice(ALPH)) for _ in range(R.randint(1, 40))); keys.add(k)
keys = sorted(keys); R.shuffle(keys)
ints = sorted({R.randint(-2**31, 2**31 - 1) for _ in range(1000)} | {0, -1, 1, 2**31 - 1, -2**31})[:1000]
VA = ['', 'a', 'ab', 'Z', 'சென்னை', 'é', 'zz']; VB = ['-5', '-1', '0', '1', '7', '300', '-2147483648', '2147483647']
def rand_op():
    t = R.randint(1, 6); kind = R.choices(['I', 'Ua', 'Ub', 'Da', 'Db', 'DR'], [3, 3, 3, 1, 1, 1])[0]
    if kind == 'I': return f'I {t} {R.choice(VA[1:])} {R.choice(VB)}'   # '' as a value inside 'I a b' would break the split, so the empty string only comes via Ua
    if kind == 'Ua': return f'Ua {t} {R.choice(VA[1:])}' if R.random() < .9 else f'Ua {t} '
    if kind == 'Ub': return f'Ub {t} {R.choice(VB)}'
    return f'{kind} {t}'
hist = [[rand_op() for _ in range(R.randint(2, 6))] for _ in range(1500)]

# ---- MiniCassandra ----
lines = [f'T {k.encode().hex()}' for k in keys] + [f'T {struct.pack(">i", v).hex()}' for v in ints]
lines += [f'R {rf} {py_token(k.encode())}' for k in keys[:1000] for rf in (1, 2, 3)] + ['L ' + ';'.join(h) for h in hist]
subprocess.run(['javac', '-d', '/tmp/d17cls', 'MiniCassandra.java', 'XRun.java'], cwd=HERE, check=True)
mk = subprocess.run(['java', '-cp', '/tmp/d17cls', 'XRun'], input='\n'.join(lines) + '\n', capture_output=True, text=True, check=True).stdout.split('\n')[:-1]
assert len(mk) == len(lines)
if damage: mk = [x + '!' if i % 100 == 0 else x for i, x in enumerate(mk)]
nt, ni, nr = len(keys), len(ints), 3000

# ---- the real server and the real driver ----
prof = ExecutionProfile(load_balancing_policy=WhiteListRoundRobinPolicy(['127.0.0.1']), consistency_level=CL.QUORUM)
cl = Cluster(['127.0.0.1'], execution_profiles={EXEC_PROFILE_DEFAULT: prof}); s = cl.connect()
s.execute('DROP KEYSPACE IF EXISTS xc'); s.execute("CREATE KEYSPACE xc WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 3}")
for rf in (1, 2, 3): s.execute(f'DROP KEYSPACE IF EXISTS xc{rf}'); s.execute(f"CREATE KEYSPACE xc{rf} WITH replication = {{'class': 'SimpleStrategy', 'replication_factor': {rf}}}")
s.execute('CREATE TABLE xc.tk (k text PRIMARY KEY)'); s.execute('CREATE TABLE xc2.tk (k text PRIMARY KEY)'); s.execute('CREATE TABLE xc.ik (k int PRIMARY KEY)'); s.execute('CREATE TABLE xc.lww (pk int PRIMARY KEY, a text, b int)')
pt, pi = s.prepare('INSERT INTO xc.tk (k) VALUES (?)'), s.prepare('INSERT INTO xc.ik (k) VALUES (?)')
for k in keys: s.execute(pt, (k,))
for v in ints: s.execute(pi, (v,))
real_t = {r.k: str(r.system_token_k) for r in s.execute('SELECT k, token(k) FROM xc.tk')}; real_i = {r.k: str(r.system_token_k) for r in s.execute('SELECT k, token(k) FROM xc.ik')}
real = [real_t[k] for k in keys] + [real_i[v] for v in ints]
drv = [str(Murmur3Token.hash_fn(k.encode())) for k in keys] + [str(Murmur3Token.hash_fn(struct.pack('>i', v))) for v in ints]
pyt = [str(py_token(k.encode())) for k in keys] + [str(py_token(struct.pack('>i', v))) for v in ints]
idx = {h.address: str(i) for i, h in enumerate(sorted(cl.metadata.all_hosts(), key=lambda h: h.address))}
drv_r = []
for k in keys[:1000]:
    for rf in (1, 2, 3):   # the driver lists replicas in ring order starting at the primary
        drv_r.append(','.join(idx[h.address] for h in cl.metadata.get_replicas(f'xc{rf}', k.encode())))
py_r = [py_replicas(py_token(k.encode()), rf) for k in keys[:1000] for rf in (1, 2, 3)]
ENV = dict(os.environ, JAVA_HOME=B + '/jdk-17.0.21.1+2-jre')
nt_sample = keys[:30]
nt_r = [sorted(subprocess.run([B + '/apache-cassandra-5.0.9/bin/nodetool', '-p', '7199', 'getendpoints', 'xc2', 'tk', k], capture_output=True, text=True, env=ENV, check=True).stdout.split()) for k in nt_sample]
def cql(pk, op):
    p = op.split(' ', 2); t = p[1]
    if p[0] == 'I': a, b = p[2].split(' '); return f"INSERT INTO xc.lww (pk, a, b) VALUES ({pk}, '{a}', {b}) USING TIMESTAMP {t}"
    if p[0] == 'Ua': return f"UPDATE xc.lww USING TIMESTAMP {t} SET a = '{p[2] if len(p) > 2 else ''}' WHERE pk = {pk}"
    if p[0] == 'Ub': return f"UPDATE xc.lww USING TIMESTAMP {t} SET b = {p[2]} WHERE pk = {pk}"
    if p[0] == 'DR': return f'DELETE FROM xc.lww USING TIMESTAMP {t} WHERE pk = {pk}'
    return f'DELETE {p[0][1]} FROM xc.lww USING TIMESTAMP {t} WHERE pk = {pk}'
for pk, h in enumerate(hist):
    for op in R.sample(h, len(h)): s.execute(cql(pk, op))   # the server gets the writes in a SHUFFLED order
got = {r.pk: r for r in s.execute('SELECT pk, a, b, writetime(a), writetime(b) FROM xc.lww')}
def fmt(r):
    if r is None: return 'no row'
    return 'row ' + ' '.join(f'{c}={v}@{w}' if v is not None else f'{c}=null' for c, v, w in [('a', r.a, r.writetime_a), ('b', r.b, r.writetime_b)])
real_l = [fmt(got.get(pk)) for pk in range(len(hist))]
py_l = [py_reconcile(h) for h in hist]

def cmp(name, a, b): print(f'{name}: {sum(x != y for x, y in zip(a, b))} differ (of {len(a)})')
print(f'seed {seed}: {nt} text keys ({sum(len(k.encode()) != len(k) for k in keys)} with non-ASCII bytes, {sum(len(k.encode()) % 16 > 8 for k in keys)} with a 9-15 byte tail), {ni} int keys, {len(hist)} histories ({sum(len(set(o.split()[1] for o in h)) < len(h) for h in hist)} with a timestamp clash)')
cmp('tokens  MiniCassandra vs REAL server token()', mk[:nt + ni], real); cmp('tokens  Python model vs REAL server', pyt, real); cmp('tokens  REAL driver murmur3 vs REAL server', drv, real)
cmp('replicas MiniCassandra vs REAL driver token map', mk[nt + ni:nt + ni + nr], drv_r); cmp('replicas Python model vs REAL driver token map', py_r, drv_r)
print(f'replicas REAL nodetool getendpoints vs Python model (30 keys, RF 2): {sum(sorted(["127.0.0." + str(int(i) + 1) for i in py_replicas(py_token(k.encode()), 2).split(",")]) != e for k, e in zip(nt_sample, nt_r))} differ')
cmp('LWW     MiniCassandra vs REAL server (shuffled order)', mk[nt + ni + nr:], real_l); cmp('LWW     Python model vs REAL server', py_l, real_l)
print('histories that end with no row:', real_l.count('no row'), '| an all-null row:', real_l.count('row a=null b=null'))
for ks in ['xc', 'xc1', 'xc2', 'xc3']: s.execute(f'DROP KEYSPACE {ks}')
cl.shutdown()
```

```java
import java.io.*;
import java.util.*;

// reads questions for MiniCassandra from stdin, one per line, and prints one answer per line (used by xcheck.py)
//   T <hex bytes>        -> the token
//   R <rf> <token>       -> replica node indexes on the 3-node ring, e.g. "1,2"
//   L <op>;<op>;...      -> the reconciled row
public class XRun {
    public static void main(String[] args) throws IOException {
        long[] ring = {Long.MIN_VALUE, -3074457345618258603L, 3074457345618258602L};
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        PrintWriter out = new PrintWriter(new BufferedWriter(new OutputStreamWriter(System.out)));
        for (String line; (line = in.readLine()) != null; ) {
            String[] p = line.split(" ", 2);
            switch (p[0]) {
                case "T" -> out.println(MiniCassandra.token(HexFormat.of().parseHex(p[1])));
                case "R" -> { String[] q = p[1].split(" ");
                    out.println(String.join(",", MiniCassandra.replicas(ring, Long.parseLong(q[1]), Integer.parseInt(q[0])).stream().map(String::valueOf).toList())); }
                case "L" -> out.println(MiniCassandra.reconcile(List.of(p[1].split(";"))));
                default -> throw new IllegalArgumentException(line);
            }
        }
        out.flush();
    }
}
```

Real output (the normal run, then "damage", then seed 77):

```text
seed 2717: 3000 text keys (2984 with non-ASCII bytes, 1325 with a 9-15 byte tail), 1000 int keys, 1500 histories (962 with a timestamp clash)
tokens  MiniCassandra vs REAL server token(): 0 differ (of 4000)
tokens  Python model vs REAL server: 0 differ (of 4000)
tokens  REAL driver murmur3 vs REAL server: 0 differ (of 4000)
replicas MiniCassandra vs REAL driver token map: 0 differ (of 3000)
replicas Python model vs REAL driver token map: 0 differ (of 3000)
replicas REAL nodetool getendpoints vs Python model (30 keys, RF 2): 0 differ
LWW     MiniCassandra vs REAL server (shuffled order): 0 differ (of 1500)
LWW     Python model vs REAL server: 0 differ (of 1500)
histories that end with no row: 244 | an all-null row: 14

seed 2717: 3000 text keys (2984 with non-ASCII bytes, 1325 with a 9-15 byte tail), 1000 int keys, 1500 histories (962 with a timestamp clash)
tokens  MiniCassandra vs REAL server token(): 40 differ (of 4000)
tokens  Python model vs REAL server: 0 differ (of 4000)
tokens  REAL driver murmur3 vs REAL server: 0 differ (of 4000)
replicas MiniCassandra vs REAL driver token map: 30 differ (of 3000)
replicas Python model vs REAL driver token map: 0 differ (of 3000)
replicas REAL nodetool getendpoints vs Python model (30 keys, RF 2): 0 differ
LWW     MiniCassandra vs REAL server (shuffled order): 15 differ (of 1500)
LWW     Python model vs REAL server: 0 differ (of 1500)
histories that end with no row: 244 | an all-null row: 14

seed 77: 3000 text keys (2982 with non-ASCII bytes, 1272 with a 9-15 byte tail), 1000 int keys, 1500 histories (956 with a timestamp clash)
tokens  MiniCassandra vs REAL server token(): 0 differ (of 4000)
tokens  Python model vs REAL server: 0 differ (of 4000)
tokens  REAL driver murmur3 vs REAL server: 0 differ (of 4000)
replicas MiniCassandra vs REAL driver token map: 0 differ (of 3000)
replicas Python model vs REAL driver token map: 0 differ (of 3000)
replicas REAL nodetool getendpoints vs Python model (30 keys, RF 2): 0 differ
LWW     MiniCassandra vs REAL server (shuffled order): 0 differ (of 1500)
LWW     Python model vs REAL server: 0 differ (of 1500)
histories that end with no row: 257 | an all-null row: 14
```

- The "damage" run spoils every 100th MiniCassandra answer (40 token, 30 replica and 15 history answers) and the check counts **exactly those**, while the real-vs-Python pairs stay 0, so the harness can see a difference when there is one.
- 962 of the 1,500 histories had **two writes with the same timestamp** (the tie rules), 244 ended with **no row** and 14 with an **all-null row** (the INSERT row-marker rule).

## 17. Operations you will meet at work (from memory, not run on the box except where marked)
- `nodetool status` (run above: `UN` = up/normal, `DN` = down), `nodetool ring`, `nodetool getendpoints ks table key` (run above), `nodetool flush` and `compact` (run above), `nodetool tablestats ks.table` (partition sizes, SSTable count, tombstones per read), `nodetool tablehistograms` (partition size and latency percentiles), `nodetool tpstats` (thread pools: pending or blocked `MutationStage` = overloaded writes), `nodetool compactionstats`, `nodetool repair -pr` (repair only this node's primary ranges, run on every node in turn, inside `gc_grace_seconds`; or use Cassandra Reaper), `nodetool cleanup` after adding nodes, `nodetool decommission` to remove a node, `nodetool drain` before a restart.
- **Monitoring:** read/write latency p99, pending compactions, SSTables per read, tombstones per read, dropped mutations, heap and GC pauses, disk free (STCS needs headroom).
- **Managed options:** DataStax Astra, Amazon Keyspaces (Cassandra-compatible API, different internals and limits), Azure Managed Instance for Cassandra. **ScyllaDB** is a C++ reimplementation with the same CQL.
- **Version notes (from memory):** 4.0 (2021) stability, virtual tables, audit logging; 4.1 (2022) guardrails; **5.0** (2024) SAI, UCS, trie memtables and SSTables, vector search (`VECTOR` type with SAI for ANN, useful for Day 7's RAG), Java 17. Accord (general ACID transactions) is planned after 5.0.

## 18. Common mistakes
1. **Designing tables like MySQL** (normalised, then "how do I join?"). Start from the queries.
2. **A partition key that grows forever** (`vessel_id` for 10 years of events) → huge partitions, slow reads, repair pain. Add a time bucket.
3. **A low-cardinality partition key** (`status`, `country`) → hot nodes.
4. **`ALLOW FILTERING` in production** queries without the partition key.
5. **Using Cassandra as a queue** (insert, read oldest, delete) → tombstone walls (C4).
6. **Writing nulls** for missing fields → millions of cell tombstones.
7. **Batches for bulk speed** → coordinator overload and warnings. Use async writes.
8. **RF 2 with QUORUM** → one node down = Unavailable for its keys (Section 9).
9. **Assuming the Java driver's default is QUORUM**: it's `LOCAL_ONE`.
10. **Read-modify-write without an LWT** (read balance, add, write) → lost updates under concurrency.
11. **Unsynchronised clocks** → "last write" isn't the latest; deletes that don't stick.
12. **Never running repair**, or running it less often than `gc_grace_seconds` → zombie data.
13. **Expecting rollback** after a failed write; making retries non-idempotent (counters, list appends).
14. **Big collections** (`list`/`map` columns with thousands of items) or **`list` appends** (not idempotent; read whole collection every time). Use clustering rows instead.
15. **Secondary indexes on high-cardinality or very-low-cardinality columns** queried without the partition key.

## 19. Every-corner checklist
- [ ] I can say what a token is and walk the ring to find replicas (with vnodes and RF).
- [ ] I know the Murmur3 signed-byte quirk and why a non-Cassandra Murmur3 gives other tokens for non-ASCII keys.
- [ ] I can design a table from a query: partition key, clustering columns, order, bucket, size check.
- [ ] I can explain every rejected query in Section 2 and when ALLOW FILTERING is acceptable.
- [ ] I can describe the write path (commit log, memtable, flush, SSTable) and the read path (bloom filter, merge).
- [ ] I know STCS vs LCS vs TWCS vs UCS and when to use each.
- [ ] I can predict LWW results, including same-timestamp ties (tombstone wins, bigger bytes win, −1 beats 1).
- [ ] I know INSERT vs UPDATE (row marker) and the 4 kinds of tombstones, and the 1000 / 100000 thresholds.
- [ ] I can explain `gc_grace_seconds`, repair and zombie data.
- [ ] I can compute the replicas needed for any CL and say what Unavailable vs timeout means.
- [ ] I know when to use LWT, counters, logged and unlogged batches.
- [ ] I know SAI, MVs and their warnings, and paging with paging state.
- [ ] I can set up the Java driver correctly (local DC, one session, prepared statements, idempotence, consistency).

## 20. Interview questions with answers
1. **How does Cassandra decide where a row goes?** The partitioner hashes the partition key (Murmur3) to a 64-bit token; the first node token ≥ it owns the row, and the next distinct nodes clockwise (per DC and rack with NetworkTopologyStrategy) hold the other RF−1 copies.
2. **Partition key vs clustering key?** The partition key picks the nodes and groups rows; clustering columns sort rows inside the partition and allow range queries and ORDER BY in that order.
3. **Why is Cassandra fast at writes?** Append to the commit log + insert into the memtable; no read before write, no in-place update; sorted files are written sequentially and merged later.
4. **What is a tombstone and why does it hurt?** A delete marker (deletes are writes). Reads must scan them; >1000 per read warns, >100000 aborts; they're purged only after gc_grace and compaction.
5. **What is gc_grace_seconds?** How long tombstones are kept (10 days default) so repair can deliver them to replicas that missed the delete; run repair within that window or deleted data comes back.
6. **What does R + W > RF mean?** If read replicas plus write replicas exceed RF, they overlap in at least one replica, so a read sees the latest acknowledged write. QUORUM + QUORUM with RF 3: 2 + 2 > 3.
7. **QUORUM vs LOCAL_QUORUM?** QUORUM is a majority of all replicas in all DCs (waits on remote DCs); LOCAL_QUORUM is a majority in the coordinator's DC only: lower latency, survives a DC outage.
8. **What happens when a replica is down during a write?** If enough replicas are up for the CL, the write succeeds; the coordinator stores a hint and replays it when the node returns (within max_hint_window, 3 h); read repair and repair cover the rest.
9. **Unavailable vs WriteTimeout?** Unavailable: known before sending, nothing written. Timeout: sent but not enough acks in time; it may be applied on some replicas, so retry only idempotent writes.
10. **How does last-write-wins handle a tie?** Same timestamp: a tombstone beats a live value; two live values: the bigger value as unsigned bytes wins.
11. **What are lightweight transactions?** Compare-and-set (`IF NOT EXISTS`, `IF col = x`) using Paxos; linearizable per partition, ~4 round trips. For locks, uniqueness, state transitions.
12. **Are batches faster?** No. Logged batches give atomicity across tables (for denormalised copies) at extra cost; multi-partition unlogged batches overload the coordinator. For speed, run async single writes.
13. **Why was my query rejected?** It filters on a non-key column, skips a clustering column, or orders differently from the clustering order. Design a table for it, add SAI for occasional use, or ALLOW FILTERING only inside a partition.
14. **STCS vs LCS vs TWCS?** STCS for write-heavy, LCS for read-heavy with updates (fewer SSTables per read, more I/O), TWCS for TTL'd time series (drop whole windows).
15. **INSERT vs UPDATE in Cassandra?** Both upsert. INSERT also writes a row marker, so the row survives with all columns null; UPDATE doesn't, so deleting all its columns removes the row. `IF NOT EXISTS` / `IF EXISTS` add LWT semantics.

## 21. Scenario-based questions
1. **"Show the last 50 events of a vessel" is getting slower every month.** The partition is `vessel_id` only and grows forever. Re-key to `((vessel_id, month), event_time DESC)`; read the current month, then the previous one if fewer than 50. Check `nodetool tablehistograms` for partition size.
2. **A job-queue table times out with TombstoneOverwhelmingException.** It's the queue anti-pattern. Move the queue to Kafka (Day 16), or bucket by time and read only new buckets, never deleting the head row by row.
3. **After a node was down for 2 days, deleted documents reappeared.** Hints expire after 3 h; repair wasn't run before tombstones passed gc_grace on the other nodes. Run repair regularly (Reaper), and repair a node that was down longer than max_hint_window before it serves traffic.
4. **Two pods both think they own the nightly sync.** Use `INSERT ... IF NOT EXISTS USING TTL 300` as a lease; renew with `UPDATE ... USING TTL 300 IF owner = 'me'`.
5. **Writes succeed but a read right after misses them.** Writes and reads at ONE / LOCAL_ONE (the Java driver default). Use LOCAL_QUORUM for both.
6. **An update made by one service loses to an older one.** Clock skew or `USING TIMESTAMP` from bad data. Check NTP; compare `writetime()`; use client-side monotonic timestamps or an LWT for that field.
7. **A table has 3 million tombstones from an ORM.** It writes null for every empty field. Configure it to skip nulls (or use unset bound values); then compact after gc_grace.
8. **Product wants "find documents by status across all vessels".** Build a second table `docs_by_status ((status, day), vessel_id, doc_id)` fed from the same write (logged batch), or SAI if the query is rare and returns few rows; for full-text and ad-hoc filters, index into Elasticsearch.
9. **One node shows much higher load.** A hot partition (big customer key) or uneven tokens. Check `nodetool tablehistograms`, top partitions (`nodetool toppartitions`), add a bucket to the key.
10. **Moving from 1 DC to 2 DCs.** Switch the keyspace to `NetworkTopologyStrategy {dc1: 3, dc2: 3}`, rebuild the new DC (`nodetool rebuild`), use LOCAL_QUORUM and a DC-aware client per region.

## 22. Practice tasks
1. Re-run Section 8 with RF 3 and **two** nodes disabled: which CLs still work?
2. Write a table design for "audit events per document, newest first, keep 1 year" with the partition size check (Part A of the practice set has the arithmetic).
3. Add a `timeuuid` clustering column to the lab table and show two events in the same millisecond both survive.
4. Change MiniCassandra's `replicas` to a binary search and re-run `xcheck.py`.
5. Do the [practice set](day-17-practice-problems.md).

## 23. Quick revision
- Token = Murmur3(partition key bytes), 64-bit; first node token ≥ it owns the key; replicas walk clockwise (distinct nodes, racks with NTS). Murmur3 tail uses signed bytes.
- Query-first design: equality filters → partition key, range/sort → clustering columns; one table per query; partitions ≤ ~10 MB / 100k rows; bucket by time.
- Rejected: non-key filters, skipped clustering columns, other orders; ALLOW FILTERING scans everything.
- Write = commit log + memtable; flush → immutable SSTable; read merges with bloom filters; compaction STCS / LCS / TWCS / UCS.
- LWW: higher timestamp; tie → tombstone wins, then bigger unsigned bytes (−1 beats 1). INSERT has a row marker, UPDATE doesn't.
- Tombstones: cell, row, range, partition; nulls create them; warn 1000, fail 100000; gc_grace 10 days; repair within it.
- CL: R + W > RF; QUORUM of RF 3 = 2; RF 2 can't lose a node at QUORUM; Unavailable vs timeout; no rollback, so idempotent writes.
- LWT = Paxos, ~4× cost; counters not idempotent; batches for atomic denormalisation, not speed; SAI scatter-gather; MVs experimental.
- Java driver: local DC required, one session, prepared statements, default LOCAL_ONE, page 5000, timeout 2 s, not idempotent by default.
