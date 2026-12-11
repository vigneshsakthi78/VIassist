# System Design Day 59: A Change Data Capture Pipeline (reading a database's own log instead of asking the application to publish; the size of the stream and what an abandoned replication slot does to the source's disk; loading a table that is being written to, where copying first and streaming from the end left 12.9% of rows wrong while replaying from the start moved rows back in time 21,093 times and DBLog's watermarks got every row right with no waiting; 200,000 changes through 16 partitions and 20 consumer crashes, where round-robin routing left 2,730 rows wrong and versions without tombstones still left 129; and what an fsync per event costs on this box, timed)

**Goal:**
- Design the pipeline that turns every committed change in a database (insert, update, delete) into an ordered stream of events that caches, search indexes, warehouses and other services consume, without the application writing anything extra.
- Know the choices that matter: **where the changes come from** (the write-ahead log, through a replication slot or the binlog), **positions** (the LSN or binlog offset as both a resume point and a version), **the initial snapshot** of existing rows and how to merge it with live changes (**watermarks**), **ordering per key** (partition by primary key), **idempotent sinks** (versions and **tombstones**), **retention and back-pressure on the source**, **schema changes**, and **durability**.
- Ready for: "Design a CDC system like Debezium", "Keep Elasticsearch in sync with Postgres", "How do you stream a 2 TB table that is being written to?", "How do you guarantee the search index never shows an older version?", "Our Postgres disk filled up overnight and nobody wrote anything. Why?", "What happens to deletes?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Rates, sizes and capacities in the estimates are assumptions. What I say about Postgres, MySQL, Debezium, Kafka and Netflix's DBLog is as I know them; none of them was run today.
- `CdcEstimates`, `SnapshotMerge` and `SinkOrder` print the same output every run: the same md5 on 6 runs (`19a9a246`, `59fa25b5`, `376c48dc`), and the pasted output is a 7th. `SnapshotMerge` and `SinkOrder` are seeded simulations of a table, a log and consumers, not a real database.
- `LogAppend` measures real `fsync` calls on this box's ext4 virtual disk; its ranges come from 7 runs (6 before the build plus the one pasted). A virtual disk may acknowledge a flush before the data reaches physical media, so these are this box's numbers, not a disk's.
- This is the design behind the outbox relay of system design [Day 6](day-06-message-queues-event-driven.md), whose dual-write experiment isn't repeated here, and the "keep the index in sync" answer of backend [Day 36](../backend/day-36-full-text-search.md). It builds on [Day 24](day-24-distributed-key-value-store.md) (logs and replication), [Day 26](day-26-ad-click-aggregation.md) (at-least-once delivery and deduplication) and [Day 29](day-29-distributed-message-queue.md) (partitions and offsets).
- **Things I changed after a run:**
  - My first `SnapshotMerge` printed "about 4,400 changes are written during the copy" as fixed text; it now prints the measured average (4,398 a run).
  - My first `SinkOrder` labelled its workload "5% deletes"; a delete happens one time in 20 only when the key exists, so the program now prints the real count, 9,183 of 200,000 (4.6%).
  - My first `LogAppend` run, before the six timed ones, gave 179.4 µs per event with an fsync each time; each of the seven runs below took 83.0–114.0 µs per event. I don't know why the first was slower (a cold virtual disk, perhaps), and it isn't in the ranges.
- **What the runs showed:**
  - **The stream is large and the source pays for stopping:** 1.04 TB a day as JSON at an assumed 15,000 changes a second (0.45 TB as Avro without before images); if the connector stops, its replication slot keeps 27 GB of WAL an hour, and 500 GB of free disk is full in 18.5 hours.
  - **Loading a table while it is written to:** over 20 runs of a 10,000-row table copied in 100 chunks, copying and then streaming from the end left 25,887 rows wrong (12.9% a run); replaying every change from the start after the copy got the end right but moved rows back in time 21,093 times and held all 87,963 changes until the copy ended; a sink that keeps versions fixed both but needs versions; DBLog's watermarks gave 0 wrong rows, 0 steps back and no held changes, dropping 522 copied rows that changed during their own chunk.
  - **Order and deletes at the sink:** partitioning by key with a blind sink ended right but went back in time 2,600 times after crashes; round-robin left 2,730 rows wrong; versions without tombstones still left 129 rows wrong (deleted rows brought back by older updates); versions with tombstones were exact with 0 steps back, at the cost of 244 tombstones to clean up later.
  - **Durability costs batching:** an fsync after every 200-byte event managed 8,769–12,043 events a second; every 100 events, 380,124–451,339; never, 1,279,540–1,901,652.

---

## 1. The problem
> **In one line:** many systems need to know what changed in a database, in commit order, without losing or inventing a change.
>
> **Picture:** a court stenographer who writes down every word in order; others read the transcript instead of interrupting the judge.

An orders database is the source of truth. A cache must drop stale entries, a search index must add new products, a warehouse wants every change for analytics, and other teams want "order shipped" events. Asking the application to also publish an event (a dual write) can lose events when it crashes between the two writes (system design Day 6 measured this). The database already writes every committed change to its **write-ahead log** for its own recovery and replicas; CDC reads that log.

## 2. Key definitions
> **In one line:** the words a CDC pipeline uses.
>
> **Picture:** the stenographer's vocabulary.

- **Write-ahead log (WAL):** the database's append-only record of changes, written before the change is considered committed. **LSN (log sequence number):** a position in it; it only grows. MySQL's equivalent is the **binlog** with file and offset or a **GTID**, as I know it.
- **Logical decoding:** turning WAL records into row changes (table, primary key, before and after values). Postgres does this through a **replication slot** with an output plugin such as `pgoutput`, as I know it.
- **Replication slot:** a server-side bookmark of how far a consumer has read; the server keeps every WAL file after it. An abandoned slot keeps WAL forever.
- **Change event:** `{op: c|u|d|r, before, after, source: {table, lsn, txId, ts}}`; `r` is a row read by the snapshot. This is Debezium's envelope, as I know it.
- **Snapshot (initial load):** copying the rows that exist before streaming starts. **Incremental snapshot:** copying in chunks while streaming continues.
- **Watermark:** a marker the pipeline writes into the source's log (as a row in a signal table) so that it can see, in log order, exactly where a chunk read happened.
- **Idempotent sink:** applying the same event twice has the same effect as once. **Version check:** apply only if the event's LSN is newer than the row's. **Tombstone:** a remembered delete (key and LSN), so an older update arriving later doesn't bring the row back; in Kafka also a message with a null value that log compaction uses to forget a key.
- **Log compaction:** a topic keeps at least the latest event per key, so a new consumer can rebuild the current state.

## 3. Step 1: requirements
> **In one line:** every committed change, once in effect, in order per row, within a second, without hurting the source.
>
> **Picture:** the stenographer's contract.

**Functional:**
- Capture inserts, updates and deletes from chosen tables, with before and after images where the sink needs them.
- Start from an initial snapshot of existing rows, and resnapshot one table on demand (a new sink, a bug fix) without stopping the stream.
- Deliver per-primary-key order; carry transaction ids so consumers can group a transaction's changes.
- Survive restarts of every component without losing changes, and with duplicates only in ways sinks can absorb.
- Handle schema changes (added, renamed, dropped columns).

**Non-functional:**
- Throughput: the source's peak write rate with headroom (section 4); latency from commit to sink under a second at the median.
- The source must never run out of disk because the pipeline is slow or down; the pipeline's load on the source must be small.
- Exactly-once **effect** at sinks (at-least-once delivery plus idempotent apply).

## 4. Step 2: estimates
> **In one line:** about a terabyte a day, 16 partitions, and a source disk that fills in under a day if the connector stops.
>
> **Picture:** the stenographer's paper budget.

```java
public class CdcEstimates {                                                     // back-of-envelope numbers for a CDC pipeline (all inputs are assumptions)
    public static void main(String[] args) {
        double avg = 15_000, peak = 40_000;                                     // row changes per second on the source database
        double jsonB = 800, avroB = 350, walB = 500;                           // bytes per change: JSON with before and after images, Avro with the after image only, WAL per change
        double perPartition = 5_000;                                            // events a second one sink consumer applies (one partition each)
        System.out.println("Throughput");
        System.out.printf("  peak %,.0f changes/s x %,.0f B (JSON, before + after) = %,.1f MB/s; Avro, after only: %,.1f MB/s%n", peak, jsonB, peak * jsonB / 1e6, peak * avroB / 1e6);
        System.out.printf("  a day at the average %,.0f/s: %,.0f million events, %,.2f TB as JSON, %,.2f TB as Avro%n", avg, avg * 86_400 / 1e6, avg * 86_400 * jsonB / 1e12, avg * 86_400 * avroB / 1e12);
        System.out.printf("  topic retention of 7 days, replication 3, Avro: %,.1f TB of broker disk%n", avg * 86_400 * 7 * avroB * 3 / 1e12);
        int parts = (int) Math.ceil(peak / perPartition);
        System.out.printf("  partitions: peak %,.0f / %,.0f per consumer = %d; doubled for headroom and catch-up: %d%n", peak, perPartition, parts, 2 * parts);
        System.out.println("If the connector stops (a replication slot keeps the WAL until it is read)");
        double walRate = avg * walB; double free = 500e9;
        System.out.printf("  WAL kept: %,.1f MB/s = %,.1f GB an hour; 500 GB of free disk is full after %,.1f hours%n", walRate / 1e6, walRate * 3600 / 1e9, free / walRate / 3600);
        double down = 3600, backlog = peak * down, capacity = 2 * parts * perPartition;
        System.out.printf("  one hour down at peak: a backlog of %,.0f million events; draining at %,.0f/s while %,.0f/s keep arriving takes %,.0f minutes%n",
                backlog / 1e6, capacity, peak, backlog / (capacity - peak) / 60);
        System.out.println("Initial snapshot");
        double table = 2e12, readRate = 150e6, secs = table / readRate;
        System.out.printf("  a 2 TB table read at 150 MB/s takes %,.1f hours; %,.0f million changes happen meanwhile at the average rate%n", secs / 3600, avg * secs / 1e6);
        System.out.printf("  in chunks of 10,000 rows of 1 KB: %,.0f chunks of %,.0f MB each, about %,.0f ms of reading per chunk%n", table / 1e7, 1e7 / 1e6, 1e7 / readRate * 1000);
        System.out.println("Latency budget, from commit to the sink");
        double[] parts2 = {50, 100, 20, 200}; String[] names = {"connector polls the WAL", "producer batching (linger)", "broker replication", "consumer batch and sink write"};
        double sum = 0; for (int i = 0; i < 4; i++) { System.out.printf("  %-30s %,5.0f ms%n", names[i], parts2[i]); sum += parts2[i]; }
        System.out.printf("  %-30s %,5.0f ms (a cache invalidated this way serves stale data for about this long)%n", "total", sum);
    }
}
```

Real output (JDK 21):

```text
Throughput
  peak 40,000 changes/s x 800 B (JSON, before + after) = 32.0 MB/s; Avro, after only: 14.0 MB/s
  a day at the average 15,000/s: 1,296 million events, 1.04 TB as JSON, 0.45 TB as Avro
  topic retention of 7 days, replication 3, Avro: 9.5 TB of broker disk
  partitions: peak 40,000 / 5,000 per consumer = 8; doubled for headroom and catch-up: 16
If the connector stops (a replication slot keeps the WAL until it is read)
  WAL kept: 7.5 MB/s = 27.0 GB an hour; 500 GB of free disk is full after 18.5 hours
  one hour down at peak: a backlog of 144 million events; draining at 80,000/s while 40,000/s keep arriving takes 60 minutes
Initial snapshot
  a 2 TB table read at 150 MB/s takes 3.7 hours; 200 million changes happen meanwhile at the average rate
  in chunks of 10,000 rows of 1 KB: 200,000 chunks of 10 MB each, about 67 ms of reading per chunk
Latency budget, from commit to the sink
  connector polls the WAL           50 ms
  producer batching (linger)       100 ms
  broker replication                20 ms
  consumer batch and sink write    200 ms
  total                            370 ms (a cache invalidated this way serves stale data for about this long)
```

What the numbers say:
- **Before images double the size.** Sinks that only upsert (caches, search) need the after image and the key; auditing and some replication need both. Avro or Protobuf with a schema registry cuts the size by more than half compared with JSON.
- **Partitions are set by consumer speed,** not the broker: at an assumed 5,000 applies a second per consumer, the peak needs 8, and catching up after an outage needs about twice that, so 16. Partition count is hard to change later without breaking per-key order, so choose with headroom.
- **The replication slot is the dangerous part.** While the connector is down, the source keeps WAL: 27 GB an hour here, so 500 GB of free disk lasts 18.5 hours. Alert on slot lag in bytes, cap it (Postgres 13 added `max_slot_wal_keep_size`, as I know it, which drops the slot instead of filling the disk, forcing a resnapshot), and delete slots of retired connectors.
- **A full snapshot of a big table takes hours** (3.7 h for 2 TB at 150 MB/s), and 200 million changes happen meanwhile; it must run in chunks while streaming continues (section 9).
- **The latency budget** (an assumed 370 ms) is how long a cache invalidated through CDC can serve stale data; most of it is batching, which is a choice.

## 5. Step 3: the API
> **In one line:** a connector configuration, an event format, and a few control actions.
>
> **Picture:** the stenographer's order form and the transcript's layout.

```text
POST /connectors                          create: source database, tables, slot name, key columns, snapshot mode
POST /connectors/{id}/snapshot            signal: {table, chunkSize, where?}   (incremental resnapshot)
GET  /connectors/{id}/status              {state, lsnRead, lsnCommitted, slotLagBytes, lagMs, snapshot: {table, chunk, of}}
POST /connectors/{id}/pause | /resume
Topic per table: key = primary key; value = {op, before, after, source: {lsn, txId, ts, snapshot: true|false}}; delete = op d, then a null-value tombstone
```

## 6. Step 4: the data model
> **In one line:** the stream is keyed by primary key; the pipeline's own state is a few offsets.
>
> **Picture:** the transcript, plus a bookmark.

- **Topics:** one per table, keyed by primary key, compacted if consumers need to rebuild state, or with time retention for pure event consumers; a separate topic for schema-change events.
- **Connector offsets:** the last LSN whose events are durably in the topic, stored in Kafka (Kafka Connect's offsets topic, as I know it) or a small table; the slot is confirmed up to this LSN only, so the source keeps WAL until then.
- **Snapshot progress:** current table, last primary key copied, chunk number; stored with the offsets so a restart resumes mid-table.
- **Signal table** on the source: `(id, type, data)`; rows inserted there appear in the WAL as watermarks and as commands.
- **Schema registry:** each event references a schema version.
- **At each sink:** the row plus its version (the source LSN), and tombstones for deleted keys, kept for a horizon.

## 7. Step 5: the high-level design
> **In one line:** a connector reads the log through a slot, publishes keyed events, and confirms the slot only after the broker has them; sinks apply idempotently.
>
> **Picture:** the stenographer, a copying room, and readers who each keep their own bookmark.

```text
 Postgres ── WAL ── slot "cdc_orders" ──► Connector ──► Kafka topics (key = PK, 16 partitions)
     ▲                    ▲  confirm LSN after acks   │        │ │
     │ signal table       └──────────────────────────┘        │ └──► cache invalidator
     │ (watermarks)                                            ├────► search indexer (versions + tombstones)
 snapshot reader ── chunked SELECT by PK ──► same connector    └────► warehouse loader (batches, merge by key)
```

1. The connector reads decoded changes from the slot in LSN order, groups them by transaction, and produces each row change to its table's topic, keyed by primary key, so all changes of a row go to one partition in order.
2. After the broker acknowledges everything up to LSN x, the connector stores x as its offset and confirms x to the slot; the source may then recycle WAL before x. A crash replays from the stored offset: duplicates, never gaps.
3. Snapshots run inside the same connector, interleaved with the stream, using watermarks (section 9).
4. Each sink consumes its own consumer group at its own pace and applies events with a version check (section 10).

## 8. Deep dive: reading the log
> **In one line:** the log gives commit order, transaction boundaries and positions for free; the price is that the connector must keep up and the slot must be watched.
>
> **Picture:** the stenographer's notebook has page numbers; whoever reads it says which page they reached.

- **Commit order, not write order:** logical decoding emits a transaction's changes when it commits, so events come in commit order and a rolled-back transaction never appears, as I know Postgres's behaviour. Long transactions arrive as one large burst at their commit.
- **Positions are versions:** a later commit has a larger LSN, so the LSN of the change that produced a row's state is a version number a sink can compare (section 10).
- **Before images need configuration:** Postgres logs only the key for the old row unless the table has `REPLICA IDENTITY FULL`; MySQL needs `binlog_row_image=FULL`, as I know them.
- **The polling alternative:** `SELECT … WHERE updated_at > ?` misses deletes, misses rows updated twice within the clock's resolution or committed late with an earlier timestamp, and loads the source; it is fine for small tables and coarse needs.
- **Where else logs come from:** MongoDB change streams, DynamoDB Streams (24 hours of retention, as I know it), and the outbox table, which turns application events into CDC.

## 9. Deep dive: loading a table that is being written to
> **In one line:** a copy of a moving table is right only if every change that happened during the copy is applied after the copied row, never before; watermarks make that true chunk by chunk.
>
> **Picture:** photographing a busy shop shelf by shelf, while noting every sale on the till roll; for each shelf, ignore the photo for items sold while you were photographing it.

`SnapshotMerge` builds a seeded timeline: a table of 10,000 rows (hot keys get most writes, 1 in 10 writes to an existing row is a delete), copied in 100 chunks of 100 rows. Around each chunk read there are three short bursts of writes; for the watermark strategy, the timeline also has a LOW mark before the read and a HIGH mark after it, written into the log. Then 2,000 more writes. Every row's value is the LSN of its last write, so "right" means equal to the source, and "went back in time" means a sink write replaced a row's state with an older one. The four strategies:
1. **Copy, then stream from the end:** the stream starts at the log position of the last read.
2. **Copy, then replay from the start:** the stream starts at the position before the first read, and is applied after the copy, blindly.
3. **The same with versions:** each copied row gets the log position of its read as its version, and the sink skips changes that aren't newer.
4. **Watermarks (DBLog):** one pass over the log: live changes go straight to the sink; a chunk's copied rows wait in a buffer until its HIGH mark, then those whose keys changed between LOW and HIGH are dropped and the rest are written.

```java
import java.util.*;

public class SnapshotMerge {                                                    // loading a table that is being written to: four ways to combine the copy with the change stream
    static final int N = 10_000, CHUNK = 100, CHUNKS = N / CHUNK;
    record Ev(long lsn, int key, boolean del, int marker, int chunk) {}         // marker: 0 a write, 1 LOW watermark, 2 chunk READ, 3 HIGH watermark
    static long lsn; static Integer[] src; static List<Ev> log; static Map<Integer, Map<Integer, Long>> reads; static Map<Integer, Long> readAt;

    static void write(Random r) {                                               // a skewed workload: low keys are hot
        int k = (int) (N * Math.pow(r.nextDouble(), 3)); lsn++;
        boolean del = src[k] != null && r.nextInt(10) == 0; src[k] = del ? null : (int) lsn; log.add(new Ev(lsn, k, del, 0, -1));
    }
    static void timeline(long seed) {
        Random r = new Random(seed); lsn = 0; src = new Integer[N]; Arrays.fill(src, 0); log = new ArrayList<>(); reads = new HashMap<>(); readAt = new HashMap<>();
        for (int c = 0; c < CHUNKS; c++) {
            for (int i = r.nextInt(30); i > 0; i--) write(r);
            lsn++; log.add(new Ev(lsn, -1, false, 1, c));
            for (int i = r.nextInt(30); i > 0; i--) write(r);
            lsn++; log.add(new Ev(lsn, -1, false, 2, c)); Map<Integer, Long> m = new HashMap<>();   // the chunk as it is now; a missing key means "no row"
            for (int k = c * CHUNK; k < (c + 1) * CHUNK; k++) if (src[k] != null) m.put(k, (long) src[k]);
            reads.put(c, m); readAt.put(c, lsn);
            for (int i = r.nextInt(30); i > 0; i--) write(r);
            lsn++; log.add(new Ev(lsn, -1, false, 3, c));
        }
        for (int i = 0; i < 2_000; i++) write(r);
    }

    static class Sink {                                                         // value = the version (LSN of the write), null = no row; asOf = when the source had that state
        Long[] v = new Long[N]; long[] asOf = new long[N]; boolean[] known = new boolean[N]; long writes, regressions;
        void put(int k, Long val, long when) { writes++; if (known[k] && when < asOf[k]) regressions++; v[k] = val; asOf[k] = when; known[k] = true; }
        long wrong() { long w = 0; for (int k = 0; k < N; k++) { Long s = src[k] == null ? null : (long) src[k]; if (!Objects.equals(s, v[k])) w++; } return w; }
    }
    static void copyChunk(Sink s, int c) { long at = readAt.get(c); Map<Integer, Long> m = reads.get(c); for (int k = c * CHUNK; k < (c + 1) * CHUNK; k++) s.put(k, m.get(k), at); }

    public static void main(String[] args) {
        String[] names = {"copy, then stream from the end", "copy, then replay from the start", "  ... with versions in the sink", "watermarks (DBLog)"};
        long[][] tot = new long[4][5]; int seeds = 20;
        for (long seed = 1; seed <= seeds; seed++) {
            timeline(seed); long endOfCopy = readAt.get(CHUNKS - 1); long during = log.stream().filter(e -> e.marker == 0 && e.lsn <= log.stream().filter(x -> x.marker == 3 && x.chunk == CHUNKS - 1).findFirst().get().lsn).count();
            // 1: copy every chunk, then stream only what comes after the last read
            Sink a = new Sink(); for (int c = 0; c < CHUNKS; c++) copyChunk(a, c);
            for (Ev e : log) if (e.marker == 0 && e.lsn > endOfCopy) a.put(e.key, e.del ? null : e.lsn, e.lsn);
            // 2: copy every chunk, then replay every change since the start, blindly
            Sink b = new Sink(); for (int c = 0; c < CHUNKS; c++) copyChunk(b, c);
            for (Ev e : log) if (e.marker == 0) b.put(e.key, e.del ? null : e.lsn, e.lsn);
            // 3: the same, but the sink keeps each row's version (the read position for copied rows) and skips anything older
            Sink v = new Sink(); for (int c = 0; c < CHUNKS; c++) copyChunk(v, c); long skipped = 0;
            for (Ev e : log) if (e.marker == 0) { if (e.lsn <= v.asOf[e.key]) { skipped++; continue; } v.put(e.key, e.del ? null : e.lsn, e.lsn); }
            // 4: one pass over the log: live changes go straight through; a chunk's rows wait for its HIGH mark, minus keys changed between LOW and HIGH
            Sink d = new Sink(); Map<Integer, Long> buf = null; Set<Integer> touched = new HashSet<>(); long dropped = 0; int open = -1;
            for (Ev e : log) {
                if (e.marker == 1) { open = e.chunk; touched.clear(); buf = null; }
                else if (e.marker == 2) buf = new HashMap<>(reads.get(e.chunk));
                else if (e.marker == 3) { for (int k = open * CHUNK; k < (open + 1) * CHUNK; k++) { if (touched.contains(k)) { dropped++; continue; } d.put(k, buf.get(k), e.lsn); } open = -1; }
                else { d.put(e.key, e.del ? null : e.lsn, e.lsn); if (open >= 0) touched.add(e.key); }
            }
            Sink[] all = {a, b, v, d};
            for (int i = 0; i < 4; i++) { tot[i][0] += all[i].wrong(); tot[i][1] += all[i].regressions; tot[i][2] += all[i].writes; tot[i][3] += i == 3 ? 0 : during; }
            tot[2][4] += skipped; tot[3][4] += dropped;
        }
        System.out.printf("%d runs: a table of %,d rows copied in %d chunks of %d while %,d changes a run (on average) are written during the copy and 2,000 after%n", seeds, N, CHUNKS, CHUNK, Math.round(tot[3][3] == 0 ? tot[0][3] / (double) seeds : 0));
        System.out.printf("  %-34s %13s %12s %14s %22s%n", "strategy", "rows wrong", "went back", "sink writes", "changes held until");
        System.out.printf("  %-34s %13s %12s %14s %22s%n", "", "at the end", "in time", "", "the copy finished");
        for (int i = 0; i < 4; i++) System.out.printf("  %-34s %,13d %,12d %,14d %,22d%n", names[i], tot[i][0], tot[i][1], tot[i][2], tot[i][3]);
        System.out.printf("  versions in the sink skipped %,d old changes; watermarks dropped %,d copied rows that changed between LOW and HIGH%n", tot[2][4], tot[3][4]);
    }
}
```

Real output (JDK 21):

```text
20 runs: a table of 10,000 rows copied in 100 chunks of 100 while 4,398 changes a run (on average) are written during the copy and 2,000 after
  strategy                              rows wrong    went back    sink writes     changes held until
                                        at the end      in time                     the copy finished
  copy, then stream from the end            25,887            0        240,297                 87,963
  copy, then replay from the start               0       21,093        327,963                 87,963
    ... with versions in the sink                0            0        305,681                 87,963
  watermarks (DBLog)                             0            0        327,441                      0
  versions in the sink skipped 22,282 old changes; watermarks dropped 522 copied rows that changed between LOW and HIGH
```

What the 20 runs show:
- **Copying and then streaming from the end loses changes:** 25,887 wrong rows, 1,294 a run (12.9% of the table). A change to a row in chunk 3 made while chunk 50 was being copied is in neither the copy (taken earlier) nor the stream (which starts later). Deletes made that way leave ghost rows. The usual "fix", locking the table during the copy, holds every write for the whole copy: hours for a big table.
- **Replaying from the start is right at the end but wrong on the way:** 0 wrong rows, but 21,093 times a row was set back to an older value while the replay caught up, and every one of the 87,963 changes made during the copies waited until the copy ended. A cache or a search index serves those old values in the meantime; a downstream consumer that sends emails on status changes sends them again.
- **Versions in the sink fix both,** skipping 22,282 old changes, but only if the copy knows the log position of each read and the sink can store and compare versions (and tombstones, section 10). Many sinks (a cache, a third-party API) can't.
- **Watermarks need neither:** 0 wrong, 0 back in time, nothing held. The argument: a copied row whose key didn't change between LOW and HIGH has the same value at HIGH as at the read, so writing it at HIGH, in log order, is exactly right; a key that did change is dropped because its change event, which comes later or already came, carries a newer value. Only 522 copied rows were dropped (they were hot). The buffer holds one chunk. As I know it, this is the algorithm from Netflix's DBLog paper (2019) and the basis of Debezium's incremental snapshots.

## 10. Deep dive: order, duplicates and deletes at the sink
> **In one line:** route by primary key for order, and make the sink compare versions and remember deletes, because crashes redeliver and some paths reorder.
>
> **Picture:** a filing clerk who files a newer form over an older one, never the reverse, and keeps a "shredded" note for files that were destroyed.

`SinkOrder` generates 200,000 changes to 5,000 keys (9,183 deletes), routes them to 16 partitions either by key or round-robin, and lets 16 consumers take turns in random batches. Twenty times, a consumer crashes and restarts from its last committed offset (commits every 500 events), so some events are delivered again.

```java
import java.util.*;

public class SinkOrder {                                                        // delivering 200,000 changes through 16 partitions with consumer crashes: order, versions and tombstones
    record Ev(long lsn, int key, boolean del) {}
    public static void main(String[] args) {
        int K = 5_000, E = 200_000, P = 16, COMMIT = 500, CRASHES = 20; Random r = new Random(59);
        List<Ev> evs = new ArrayList<>(); Map<Integer, Long> truth = new HashMap<>();
        for (long l = 1; l <= E; l++) { int k = (int) (K * Math.pow(r.nextDouble(), 2)); boolean del = truth.containsKey(k) && r.nextInt(20) == 0; evs.add(new Ev(l, k, del)); if (del) truth.remove(k); else truth.put(k, l); }
        String[] names = {"by key, apply blindly", "round-robin, apply blindly", "round-robin, versions, delete = remove", "round-robin, versions + tombstones", "by key, versions + tombstones"};
        System.out.printf("%,d changes to %,d keys (%,d of them deletes), %d partitions, offsets committed every %d events, %d consumer crashes%n", E, K, evs.stream().filter(Ev::del).count(), P, COMMIT, CRASHES);
        System.out.printf("  %-40s %11s %12s %11s %11s%n", "routing and sink", "rows wrong", "went back", "redelivered", "tombstones");
        for (int s = 0; s < 5; s++) {
            boolean byKey = s == 0 || s == 4, versions = s >= 2, tomb = s >= 3;
            List<List<Ev>> part = new ArrayList<>(); for (int i = 0; i < P; i++) part.add(new ArrayList<>());
            for (int i = 0; i < E; i++) { Ev e = evs.get(i); part.get(byKey ? Math.floorMod(Integer.hashCode(e.key) * 0x9E3779B1, P) : i % P).add(e); }
            Random rr = new Random(5959); int[] pos = new int[P], committed = new int[P]; int crashes = 0; long redelivered = 0, back = 0;
            Map<Integer, Long> val = new HashMap<>(), ver = new HashMap<>(), seen = new HashMap<>();      // seen: the newest LSN applied per key, to count going back in time
            int remaining = E; int[] crashAt = new int[CRASHES]; for (int i = 0; i < CRASHES; i++) crashAt[i] = 5_000 + rr.nextInt(E - 10_000); Arrays.sort(crashAt); int done = 0;
            while (remaining > 0) {
                int p = rr.nextInt(P); if (pos[p] >= part.get(p).size()) continue;
                int batch = 1 + rr.nextInt(50);                                // a consumer takes a few events, then another one runs
                for (int b = 0; b < batch && pos[p] < part.get(p).size(); b++) {
                    Ev e = part.get(p).get(pos[p]++); done++;
                    boolean apply = true;
                    if (versions) { Long cur = ver.get(e.key); if (cur != null && e.lsn <= cur) apply = false; }
                    if (apply) {
                        Long newest = seen.get(e.key); if (newest != null && e.lsn < newest) back++; else seen.put(e.key, e.lsn);
                        if (e.del) { val.remove(e.key); if (tomb) ver.put(e.key, e.lsn); else ver.remove(e.key); }
                        else { val.put(e.key, e.lsn); if (versions) ver.put(e.key, e.lsn); }
                    }
                    if (pos[p] % COMMIT == 0) committed[p] = pos[p];
                    if (crashes < CRASHES && done >= crashAt[crashes]) { crashes++; redelivered += pos[p] - committed[p]; pos[p] = committed[p]; break; }   // restart from the last commit
                }
                remaining = 0; for (int i = 0; i < P; i++) remaining += part.get(i).size() - pos[i];
            }
            long wrong = 0; Set<Integer> keys = new HashSet<>(truth.keySet()); keys.addAll(val.keySet());
            for (int k : keys) if (!Objects.equals(truth.get(k), val.get(k))) wrong++;
            long tombs = tomb ? ver.keySet().stream().filter(k -> !val.containsKey(k)).count() : 0;
            System.out.printf("  %-40s %,11d %,12d %,11d %,11d%n", names[s], wrong, back, redelivered, tombs);
        }
    }
}
```

Real output (JDK 21):

```text
200,000 changes to 5,000 keys (9,183 of them deletes), 16 partitions, offsets committed every 500 events, 20 consumer crashes
  routing and sink                          rows wrong    went back redelivered  tombstones
  by key, apply blindly                              0        2,600       5,627           0
  round-robin, apply blindly                     2,730       99,085       5,387           0
  round-robin, versions, delete = remove           129        3,229       5,387           0
  round-robin, versions + tombstones                 0            0       5,387         244
  by key, versions + tombstones                      0            0       5,627         244
```

What it shows:
- **By key, blind:** correct at the end, because each key's events stay in one partition in order. But a restart re-applies up to 500 older events, so rows went back in time 2,600 times before catching up again. A sink that only stores the final value is fine; one that triggers actions on change is not.
- **Round-robin, blind:** 2,730 rows wrong at the end, and 99,085 steps back in time: two changes to one row on different partitions are applied in whatever order the consumers run.
- **Versions, but a delete just removes the row:** 129 rows wrong. A delete removes the version too, so an older update arriving afterwards (from another partition, or a redelivery) is applied to an empty slot and the deleted row comes back.
- **Versions plus tombstones:** exact, with 0 steps back, even with round-robin routing; the price is 244 tombstones at the end, one per deleted key, which must be kept longer than any event can be delayed and then removed (Kafka's compacted topics keep tombstones for `delete.retention.ms`, 24 hours by default, as I know it).
- **Use both:** key routing gives order cheaply; versions and tombstones make the sink immune to redelivery, resnapshots and any path that reorders (a retry queue, a second region).

## 11. Deep dive: what durability costs (timed)
> **In one line:** an fsync per event limits a log to thousands of events a second; flushing a batch at a time gets hundreds of thousands.
>
> **Picture:** sealing each page in an envelope, against sealing a bundle of pages at once.

The connector must not confirm the slot before its events are durable in the broker, and the broker makes them durable by replicating and, in some setups, by flushing to disk. `LogAppend` measures the local half of that on this box: 200-byte events appended to a file, with `FileChannel.force` after every event, every 10, 100 or 1,000 events, or never.

```java
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;

public class LogAppend {                                                        // timed: what making each change event durable costs, on this box's disk
    static double run(Path f, int events, int forceEvery) throws Exception {   // events a second; forceEvery 0 = never call force
        byte[] rec = new byte[200]; ByteBuffer b = ByteBuffer.wrap(rec);
        try (FileChannel ch = FileChannel.open(f, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            long t0 = System.nanoTime();
            for (int i = 1; i <= events; i++) { rec[0] = (byte) i; b.clear(); while (b.hasRemaining()) ch.write(b); if (forceEvery > 0 && i % forceEvery == 0) ch.force(false); }
            if (forceEvery > 0) ch.force(false);
            return events / ((System.nanoTime() - t0) / 1e9);
        }
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("s59-log"), f = dir.resolve("changes.log");
        try {
            run(f, 20_000, 0); run(f, 500, 1);                                  // warm-up, not printed
            System.out.println("Appending 200-byte change events to a file on this box's disk (ext4), each case once after a warm-up");
            Object[][] cases = {{"force (fsync) after every event", 2_000, 1}, {"force after every 10 events", 20_000, 10}, {"force after every 100 events", 100_000, 100},
                                {"force after every 1,000 events", 200_000, 1_000}, {"never force (the OS writes later)", 200_000, 0}};
            for (Object[] c : cases) { double eps = run(f, (Integer) c[1], (Integer) c[2]);
                System.out.printf("  %-36s %,9d events  %,12.0f events/s  %,9.1f µs per event%n", c[0], c[1], eps, 1e6 / eps); }
        } finally { Files.deleteIfExists(f); Files.delete(dir); }
    }
}
```

Real output (JDK 21):

```text
Appending 200-byte change events to a file on this box's disk (ext4), each case once after a warm-up
  force (fsync) after every event          2,000 events        10,056 events/s       99.4 µs per event
  force after every 10 events             20,000 events        82,909 events/s       12.1 µs per event
  force after every 100 events           100,000 events       380,124 events/s        2.6 µs per event
  force after every 1,000 events         200,000 events       928,406 events/s        1.1 µs per event
  never force (the OS writes later)      200,000 events     1,401,418 events/s        0.7 µs per event
```

What 7 runs showed:
- **A flush per event:** 8,769–12,043 events a second (83.0–114.0 µs per event). Every 10 events: 65,754–90,001; every 100: 380,124–451,339; every 1,000: 783,700–1,062,113; never: 1,279,540–1,901,652.
- **Batching is the whole game:** the connector and the broker batch (producer `linger.ms`, group commit), so each flush covers many events, at the price of a few milliseconds of latency, which is in the section 4 budget.
- **As I know it, Kafka by default doesn't fsync each message;** it relies on replication to other brokers (`acks=all` with `min.insync.replicas`) for durability, and the page cache for speed. Losing a whole replica set at once (a power cut in one zone) is the risk that trades for.

## 12. Schema changes
> **In one line:** the stream must carry schema versions, and changes must be compatible or announced.
>
> **Picture:** the transcript's column headings change halfway through a page.

- **Additive changes** (a new nullable column) are backward compatible: old consumers ignore the field.
- **Renames and type changes break consumers:** do them as add new column, backfill, switch readers, drop old column (expand and contract, backend [Day 28](../backend/day-28-database-migrations-zero-downtime.md)).
- **Decoding needs the schema at the time of the change:** a change logged before an `ALTER` must be decoded with the old schema. Postgres's logical decoding handles this inside the server; binlog readers must track DDL history themselves, as I know it.
- **A schema registry** with compatibility rules (backward, forward) rejects a producer schema that would break readers.

## 13. Failures
> **In one line:** every component restarts from a stored position; the dangerous failures are the slow ones.
>
> **Picture:** what the stenographer does when ill, slow, or handed a different courtroom.

| Failure | What happens | Design answer |
|---|---|---|
| Connector crashes | restarts from the stored LSN; events since then are produced again | idempotent sinks; offsets stored only after broker acks |
| Connector down for hours | slot keeps WAL; source disk fills (18.5 h here) | slot-lag alerts, `max_slot_wal_keep_size`, resnapshot plan |
| Source fails over to a replica | the slot may not exist on the new primary (Postgres before 17 doesn't fail over slots, as I know it) | recreate the slot and resnapshot, or use slot failover where available |
| Sink slow | consumer lag grows; the broker retains it | separate consumer groups; scale partitions' consumers; alert on lag |
| Poison event (a sink rejects it) | the partition stops | dead-letter topic after retries, with an alert, keeping order for that key in mind |
| Large transaction | one burst of millions of events at commit | broker and sink sized for bursts; avoid giant transactions at the source |
| Bug in a sink corrupts data | the sink is wrong | resnapshot that table incrementally (section 9) into the fixed sink |

## 14. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels in the copying room.

- `record Ev(...)`: immutable events and markers.
- `Random(seed)`, `Math.pow(r.nextDouble(), 3)`: a seeded, skewed choice of keys (low keys hot).
- `HashMap`, `HashSet`, `ArrayList`, `Objects.equals`: the source table, chunk buffers, the keys touched between watermarks, and comparing nullable values.
- `Math.floorMod`, `Integer.hashCode`: routing a key to a partition.
- `FileChannel.open`, `write(ByteBuffer)`, `force(false)`: appending to a file and flushing its data (not its metadata) to the device.
- `Files.createTempDirectory`, `Files.deleteIfExists`: the scratch file, removed in `finally`.
- `System.nanoTime()`: elapsed time.

## 15. Common mistakes
> **In one line:** the CDC bugs that reach production.
>
> **Picture:** the copying room's incident board.

- Copying a table and then starting the stream from "now".
- Replaying from the start into a sink that acts on every change.
- Routing by anything other than the primary key (or a stable entity key).
- Version checks without tombstones; tombstones never cleaned up.
- Confirming the slot before the broker has acknowledged.
- Forgetting a replication slot after a connector is retired.
- Polling `updated_at` and expecting deletes.
- No before image, then discovering an auditor needs it.
- Renaming a column in place.

## 16. Every-corner checklist
> **In one line:** questions to answer before calling the design done.
>
> **Picture:** the inspector's list for the copying room.

- [ ] Where do changes come from, and what happens to the source if the reader stops?
- [ ] How are existing rows loaded while writes continue?
- [ ] Is every row's order preserved end to end?
- [ ] What makes each sink idempotent? What happens to deletes?
- [ ] When is the slot confirmed, relative to the broker's acknowledgement?
- [ ] How are schema changes carried and checked?
- [ ] How is one table resnapshotted without stopping the others?
- [ ] What are lag and slot-size alerts, and their thresholds?
- [ ] What happens on a source failover?

## 17. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the stenographer explaining the job.

1. **Why CDC instead of publishing events from the application?** The log already has every committed change in order; reading it can't miss a change the way a dual write can (Day 6).
2. **How do you load existing data while writes continue?** Incremental snapshot with watermarks: per chunk, LOW mark, read, HIGH mark; drop copied rows changed between the marks; emit the rest at HIGH.
3. **How do you keep per-row order?** Key the topic by primary key; one partition per key; one consumer per partition.
4. **How do sinks avoid going back in time?** Store each row's source LSN; apply only newer events; keep tombstones for deletes for longer than any delay.
5. **What exactly-once guarantee do you give?** At-least-once delivery with idempotent sinks: exactly-once effect.
6. **What's the risk to the source?** WAL retention by the slot; alert and cap it.
7. **How do you handle schema changes?** Registry with compatibility rules; expand and contract for breaking changes.
8. **What latency should you expect?** Hundreds of milliseconds, mostly batching (an assumed 370 ms budget here).

## 18. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the copying room.

- **The search index sometimes shows a product's old price for a minute.** Find whether events reorder (routing, retries) or replays happen (restarts, a resnapshot); add a version check at the indexer.
- **Postgres ran out of disk on Sunday with no traffic change.** A replication slot whose connector was down or removed kept WAL; drop or fix it, cap slot WAL, and add an alert on slot lag.
- **A new team needs all orders since 2019 in their service.** Incremental snapshot into their topic while the stream continues, or read from a compacted topic from the beginning.
- **Deleted users reappear in the analytics copy.** Deletes are dropped or removed without tombstones; carry delete events and keep tombstones at the sink.
- **A big batch job updates 50 million rows in one transaction and the pipeline falls behind for hours.** Break the job into smaller transactions; size consumers for bursts.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has 3 estimates, 3 design questions with model answers and 6 Java problems on CDC; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-59-practice-problems.md](day-59-practice-problems.md).

Quick revision:
- Read the log through a slot; confirm only after the broker has it; watch slot lag.
- Snapshot in chunks with LOW and HIGH watermarks; drop rows changed in between.
- Key by primary key for order.
- Sinks compare LSN versions and keep tombstones.
- At-least-once delivery plus idempotent apply = exactly-once effect.
- Batch flushes; expand and contract schemas.
