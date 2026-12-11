# Day R06: Schema Design (1NF to BCNF, Denormalization, Partitioning, Replication)

> **Who this is for:** a Java developer who writes tables every sprint, but has never had to defend "why is this column here?", split a 300-million-row table, or explain why a user doesn't see the booking they just saved.
> **Goal for today:**
> - Normalize a real shipping sheet step by step: 1NF, 2NF, 3NF, BCNF, with the anomalies each step removes.
> - Know when to denormalize on purpose, and what it costs.
> - Use PostgreSQL declarative partitioning (range, list, hash) and read pruning in `EXPLAIN`.
> - Run streaming replication, measure replica lag, and fix read-your-writes.
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026 on **real PostgreSQL 17.12** (the Debian server package unpacked in /tmp, the same one as R5), with `psql` 17.12. Replication used a **real second server**: a streaming replica made with `pg_basebackup -R`, on port 55433. Anything marked **(from memory, not run on the box)** was not run.
>
> **Fixes after the first run (disclosed):**
> 1. My first replication script used `bc` to compute commit times, and `bc` isn't installed, so the times printed empty. I switched to `awk` and re-ran the whole script. The output below is from the second run. The data results were the same both times.
> 2. The practice P1 model needed two rewrites after comparing it with real `EXPLAIN` (details in the practice file). Two real facts came out of that, and both are now in section 3.5.

---

## 0. The big picture

**One line:** normalization removes duplicated facts so updates can't contradict each other. Denormalization puts some duplication back for speed. Partitioning splits one big table into smaller physical pieces. Replication copies the whole database to other servers.

**Analogy:** a shipping office's paper files.
- **Normalization:** each fact is written on exactly one card (a customer's address lives only on the customer card), so changing it once changes it everywhere.
- **Denormalization:** you also pin "total boxes booked" on the voyage card, so nobody has to count all bookings. Now you must remember to update it.
- **Partitioning:** one drawer per quarter, so finding May's shipments means opening one drawer, and throwing away 2024 means emptying one drawer.
- **Replication:** a photocopy of the whole cabinet in another room, refreshed continuously, a little behind the original.

**New terms**
- **Functional dependency (FD) X → Y:** "if two rows have the same X, they must have the same Y". Example: `customer_code → customer_name`.
- **Superkey:** a set of columns whose values identify one row (X → every column). **Candidate key:** a superkey with nothing extra (remove any column and it stops being a key). **Primary key:** the candidate key you pick.
- **Prime attribute:** a column that is part of some candidate key.
- **Anomaly:** a bug caused by duplication. **Update anomaly:** you change one copy and not the others. **Insert anomaly:** you can't record a fact without an unrelated one. **Delete anomaly:** deleting one fact removes another.
- **Partition key:** the column(s) that decide which partition a row goes to. **Partition pruning:** the planner skips partitions that can't contain matching rows.
- **WAL (write-ahead log):** PostgreSQL's journal of every change. Replication ships WAL to the replica. **LSN (log sequence number):** a position in the WAL, like `0/37553468`.
- **Primary / standby (replica):** the server taking writes, and a read-only copy replaying its WAL.

---

## 1. Normal forms with a real shipping sheet

### 1.1 The flat sheet (real output)
**One line:** a spreadsheet pasted into a table works on day one and corrupts itself by day thirty.

```sql
CREATE TABLE booking_flat (booking_no int, customer_code text, customer_name text, customer_city text,
  voyage_code text, vessel_name text, pol text, pod text, containers text);   -- containers = '20GP:2,40HC:1'
INSERT INTO booking_flat VALUES
 (1001,'C01','Maersk Agency','Chennai','V100','MSC Anna','INMAA','SGSIN','20GP:2,40HC:1'),
 (1002,'C01','Maersk Agency','Chennai','V101','Ever Gold','INMAA','AEJEA','40HC:3'),
 (1003,'C02','Tata Exports','Mumbai','V100','MSC Anna','INMAA','SGSIN','20GP:5'),
 (1004,'C01','Maersk Agency','Chennai','V102','MSC Anna','INNSA','CNSHA','20GP:1,40GP:1');
```
Three real problems:
```
-- "how many 40HC boxes?" needs string surgery (1NF violation)
SELECT sum(split_part(c,':',2)::int) AS total_40hc FROM booking_flat, unnest(string_to_array(containers, ',')) c WHERE c LIKE '40HC:%';
 total_40hc
------------
          4

-- update anomaly: rename the customer in only one row
UPDATE booking_flat SET customer_name='Maersk Agency Pvt Ltd' WHERE booking_no=1001;
 customer_code | names_for_one_code
---------------+--------------------
 C01           |                  2          <- one customer, two names
 C02           |                  1

-- delete anomaly: delete C02's only booking
DELETE FROM booking_flat WHERE booking_no=1003;
 rows_mentioning_c02
---------------------
                   0                         <- we also forgot that C02 exists and is in Mumbai
```

### 1.2 The four normal forms, child-simple
| Form | Rule (one line) | In our sheet | Fix |
|---|---|---|---|
| **1NF** | every cell holds one value; no repeating groups | `containers = '20GP:2,40HC:1'` | a `booking_container(booking_no, iso_type, qty)` table |
| **2NF** | 1NF + no non-key column depends on only **part** of a composite key | in `booking_container` with key (booking_no, iso_type), a column `customer_name` would depend on booking_no alone | keep booking facts in `booking` |
| **3NF** | 2NF + no non-key column depends on another **non-key** column (no transitive dependency) | booking_no → customer_code → customer_name/city; voyage_code → vessel | `customer`, `voyage`, `vessel` tables |
| **BCNF** | for every FD X → Y, X is a superkey | see 1.4 | split, but you may lose an FD |

**Analogy for 2NF and 3NF:** "every column must describe the key, the whole key, and nothing but the key".

### 1.3 The 3NF schema (real output)
```sql
CREATE TABLE customer (customer_code text PRIMARY KEY, name text NOT NULL, city text NOT NULL);
CREATE TABLE vessel   (vessel_id serial PRIMARY KEY, name text UNIQUE NOT NULL);
CREATE TABLE voyage   (voyage_code text PRIMARY KEY, vessel_id int NOT NULL REFERENCES vessel);
CREATE TABLE booking  (booking_no int PRIMARY KEY, customer_code text NOT NULL REFERENCES customer,
                       voyage_code text NOT NULL REFERENCES voyage, pol text NOT NULL, pod text NOT NULL);
CREATE TABLE booking_container (booking_no int REFERENCES booking ON DELETE CASCADE, iso_type text,
                       qty int CHECK (qty > 0), PRIMARY KEY (booking_no, iso_type));
```
The same three operations now:
```
 total_40hc                      <- plain SUM, no string parsing
------------
          4
UPDATE 1                         <- rename once, in one row
DELETE 1                         <- delete booking 1003
 customer_code |         name          |  city
---------------+-----------------------+---------
 C01           | Maersk Agency Pvt Ltd | Chennai
 C02           | Tata Exports          | Mumbai      <- C02 survives
```
And the sheet is rebuilt with joins whenever you need it:
```
 booking_no |         name          | voyage_code |  vessel   |     boxes
------------+-----------------------+-------------+-----------+---------------
       1001 | Maersk Agency Pvt Ltd | V100        | MSC Anna  | 20GPx2,40HCx1
       1002 | Maersk Agency Pvt Ltd | V101        | Ever Gold | 40HCx3
       1004 | Maersk Agency Pvt Ltd | V102        | MSC Anna  | 20GPx1,40GPx1
```

### 1.4 BCNF, and the FD you can lose (real output)
Business rules: each **agent works in exactly one port** (agent → port), and a vessel has **one agent per port** ((vessel, port) → agent). Table `port_call_agent(vessel, port, agent)` with PK (vessel, port).
- Candidate keys: (vessel, port) and (vessel, agent). Every column is prime, so it **is in 3NF**.
- But agent → port and agent is not a superkey → **not BCNF**. Real effect: nothing stops Ravi (a Chennai agent) being put on a Singapore call:
```
INSERT INTO port_call_agent VALUES ('Sea Lion','SGSIN','Ravi');
 agent | ports
-------+-------
 Ravi  |     2          <- the rule "one port per agent" is broken
```
BCNF split: `agent_port(agent PK, port)` + `vessel_agent(vessel, agent)`. Now agent → port is enforced:
```
INSERT INTO agent_port VALUES ('Ravi','SGSIN');
ERROR:  duplicate key value violates unique constraint "agent_port_pkey"
DETAIL:  Key (agent)=(Ravi) already exists.
```
...but (vessel, port) → agent is **lost**: it spans two tables, so no single constraint can enforce it:
```
INSERT INTO agent_port VALUES ('Kumar','INMAA'); INSERT INTO vessel_agent VALUES ('MSC Anna','Kumar');
  vessel  | port  | agents
----------+-------+--------
 MSC Anna | INMAA |      2          <- MSC Anna now has two agents in Chennai
```
**Lesson:** BCNF can't always preserve every dependency; 3NF always can. In practice most teams stop at 3NF and enforce the remaining rule with a constraint, a trigger, or the application. This trade-off is a classic interview question.

### 1.5 How to find keys and normal forms on paper (equivalent code)
**Attribute closure X⁺** = everything X determines. Keep applying FDs until nothing changes:
```java
int closure(int x) {                       // attribute sets as bit masks
  boolean changed = true;
  while (changed) { changed = false;
    for (int i = 0; i < L.length; i++)
      if ((x & L[i]) == L[i] && (x & R[i]) == 0) { x |= R[i]; changed = true; }
  }
  return x;                                // O(F^2) per call for F dependencies
}
```
- X is a superkey ⇔ X⁺ = all columns. Candidate keys: try sets from small to large and keep the minimal ones (2ⁿ sets, fine for n ≤ 20).
- **Tip:** a column that never appears on the right side of any FD is in **every** key.
- BCNF and 3NF can be checked on the FDs as given. 2NF must check the **closure** of every proper subset of each key (an implied partial dependency counts). Practice P2 implements all of this.

---

## 2. Denormalization on purpose

**One line:** store a derived or copied value so reads are cheap, and pay for it on every write and in consistency risk.

**Real output:** 500,000 bookings over 2,000 voyages. "Top 5 voyages by TEU" computed live vs read from a stored counter `voyage_d.booked_teu`:
```
Live aggregate:   Parallel Seq Scan on booking_d (actual rows=250000 loops=2) ... Execution Time: 40.443 ms
Stored counter:   Seq Scan on voyage_d (actual rows=2000 loops=1)            ... Execution Time: 0.198 ms
```
The cost, on the write side (a trigger keeps the counter in sync):
```
INSERT 10,000 bookings with the trigger:     Time: 1487.629 ms
INSERT 10,000 bookings without the trigger:  Time: 100.846 ms      (after DISABLE TRIGGER)
 stored_copy | true_sum
-------------+----------
       10499 |    20499            <- the copy is now wrong: someone bypassed the trigger
```
Also, every booking for one voyage updates the **same counter row**, so concurrent bookings queue on that row lock (a "hot row"). **(row-lock contention from memory, not measured on the box)**

**Materialized view** = a stored query result, stale until refreshed (real output):
```
 mv_before_refresh        mv_after_refresh
-------------------      ------------------
               250                      251
```
`REFRESH MATERIALIZED VIEW CONCURRENTLY` needs a unique index on the view and lets reads continue during the refresh. **(from memory, not run on the box)**

**When to denormalize (checklist):** read-heavy screens with a proven slow query; reporting tables (star schema) fed by ETL; caching a parent's name in an event or document (Kafka message, Elasticsearch doc) so consumers don't need to join; counters with a known reconcile job. **Always** keep one source of truth and a way to rebuild the copy.

---

## 3. Declarative partitioning (real output)

**One line:** a partitioned table is an empty parent plus child tables; each row goes to exactly one child by the partition key.

**Analogy:** one drawer per quarter. Asking for May opens one drawer; asking for "all SGSIN shipments" opens every drawer.

```sql
CREATE TABLE shipment (id bigint, shipped_on date NOT NULL, port text NOT NULL, weight_kg int,
                       PRIMARY KEY (id, shipped_on)) PARTITION BY RANGE (shipped_on);
CREATE TABLE shipment_2026_q1 PARTITION OF shipment FOR VALUES FROM ('2026-01-01') TO ('2026-04-01');
-- ... q2, q3, q4 (FROM is inclusive, TO is exclusive)
INSERT INTO shipment SELECT g, date '2026-01-01' + (g % 365), ... FROM generate_series(1, 400000) g;
CREATE INDEX ON shipment (port);           -- on the parent: created on every partition
```
```
    partition     | count
------------------+--------
 shipment_2026_q1 |  98639
 shipment_2026_q2 |  99736
 shipment_2026_q3 | 100832
 shipment_2026_q4 | 100793
```

### 3.1 Pruning in `EXPLAIN` (real output)
Key in the WHERE → one partition:
```
EXPLAIN (COSTS OFF) SELECT count(*) FROM shipment WHERE shipped_on >= '2026-05-01' AND shipped_on < '2026-06-01';
 Aggregate
   ->  Seq Scan on shipment_2026_q2 shipment
         Filter: ((shipped_on >= '2026-05-01'::date) AND (shipped_on < '2026-06-01'::date))
```
Key not in the WHERE → all four (each uses its own copy of the port index):
```
EXPLAIN (COSTS OFF) SELECT count(*) FROM shipment WHERE port = 'SGSIN';
 Aggregate
   ->  Append
         ->  Bitmap Heap Scan on shipment_2026_q1 shipment_1
               ->  Bitmap Index Scan on shipment_2026_q1_port_idx
         ->  ... the same for q2, q3, q4
```
A function on the key → no pruning (the planner can't map `extract(month ...)` to ranges):
```
EXPLAIN (COSTS OFF) SELECT count(*) FROM shipment WHERE extract(month FROM shipped_on) = 5;
 Finalize Aggregate -> Gather -> Partial Aggregate -> Parallel Append
   ->  Parallel Seq Scan on shipment_2026_q3 / q4 / q2 / q1   (all four)
```
**Runtime pruning** with a parameter (generic plan of a prepared statement; JDBC drivers reuse server-side prepared statements after a few executions, which is when generic plans appear: from memory, not run on the box):
```
EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF, SUMMARY OFF) EXECUTE q('2026-08-15');
 Finalize Aggregate (actual rows=1 loops=1)
   ->  Gather (actual rows=3 loops=1)
         ->  Partial Aggregate (actual rows=1 loops=3)
               ->  Parallel Append (actual rows=365 loops=3)
                     Subplans Removed: 3
                     ->  Parallel Seq Scan on shipment_2026_q3 shipment_1 (actual rows=365 loops=3)
                           Filter: (shipped_on = $1)
```
"Subplans Removed: 3" = pruned at execution time, once `$1` was known.

### 3.2 Rules and errors (real output)
```
INSERT INTO shipment VALUES (999999, '2027-02-01', 'INMAA', 10);
ERROR:  no partition of relation "shipment" found for row
DETAIL:  Partition key of the failing row contains (shipped_on) = (2027-02-01).
CREATE TABLE shipment_default PARTITION OF shipment DEFAULT;     -- catch-all
INSERT 0 1

CREATE UNIQUE INDEX ON shipment (id);
ERROR:  unique constraint on partitioned table must include all partitioning columns
DETAIL:  UNIQUE constraint on table "shipment" lacks column "shipped_on" which is part of the partition key.

UPDATE shipment SET shipped_on = '2026-11-20' WHERE id = 5 RETURNING tableoid::regclass, id, shipped_on;
     tableoid     | id | shipped_on
------------------+----+------------
 shipment_2026_q4 |  5 | 2026-11-20          <- the row moved from q1 to q4 (a delete + insert inside)
```
- That's why our PK is `(id, shipped_on)`. A globally unique `id` alone can't be enforced across partitions, so use a sequence/UUID and accept it, or keep a separate lookup table.
- JPA note: with a composite PK, map `@IdClass`/`@EmbeddedId` (R11), or keep `@Id` on `id` in the entity and let the DB PK include the date. **(from memory, not run on the box)**

### 3.3 Retention: drop a partition instead of DELETE (real output)
```
ALTER TABLE shipment DETACH PARTITION shipment_2026_q1;
Time: 1.538 ms
 rows_still_in_detached_table
------------------------------
                        98638          <- now a normal table you can archive, then DROP
 rows_left
-----------
    301363
```
A `DELETE` of 98,638 rows would write WAL for every row and leave dead tuples for VACUUM (R5). Detach + drop is a metadata change. `DETACH PARTITION ... CONCURRENTLY` avoids blocking queries on the parent. **(CONCURRENTLY from memory, not run on the box)**

### 3.4 List and hash partitioning (real output)
```
CREATE TABLE cargo_by_region (id int, region text) PARTITION BY LIST (region);
CREATE TABLE cargo_asia PARTITION OF cargo_by_region FOR VALUES IN ('IN','SG','CN');
CREATE TABLE cargo_mena PARTITION OF cargo_by_region FOR VALUES IN ('AE','SA');
INSERT INTO cargo_by_region VALUES (1,'US');
ERROR:  no partition of relation "cargo_by_region" found for row

CREATE TABLE event_log (id bigint, payload text) PARTITION BY HASH (id);   -- MODULUS 4, REMAINDER 0..3
  tableoid   | count
-------------+-------
 event_log_0 | 25126
 event_log_1 | 24978
 event_log_2 | 24971
 event_log_3 | 24925
EXPLAIN (COSTS OFF) SELECT * FROM event_log WHERE id = 42;
 Seq Scan on event_log_2 event_log          <- equality on a hash key prunes; a range (id < 100) can't
```
| Kind | Use it for | Pruning works for |
|---|---|---|
| RANGE | time series, retention by date | `=`, `<`, `>`, BETWEEN on the key |
| LIST | tenant/region/status with few values | `=`, `IN` |
| HASH | spreading write load evenly with no natural range | `=` only |

### 3.5 Two surprises from checking pruning against real `EXPLAIN` (practice P1)
1. **The pruning code doesn't treat `int` as discrete.** `k > 99` still scans the partition `[0,100)`, and `k > 5 AND k < 6` still scans `[0,100)`, though no integer fits. It compares constants with the bounds as if values like 99.5 could exist. `k >= 100` prunes `[0,100)` correctly. Write `>=` with the next value when it matters. (Real output in the practice file.)
2. **`IN` combined with a range isn't intersected value by value.** Real plan:
   ```
   EXPLAIN (COSTS OFF) SELECT * FROM t0 WHERE k > 49 AND k IN (1,396,139);
    Append
      ->  Seq Scan on t0_p0 t0_1     <- scanned, though 1 fails k > 49 (the IN list alone picks p0)
      ->  Seq Scan on t0_p1 t0_2
      ->  Seq Scan on t0_p3 t0_3
   ```
   But when no value can satisfy everything (e.g. `k IN (294,455,328,499) AND k <= 131`), the real plan is `Result / One-Time Filter: false`: nothing is scanned. The filter on each partition still gives correct rows; only the amount of work differs.

### 3.6 When to partition
Partition when a table is big (rule of thumb: tens of GB or hundreds of millions of rows), **and** most queries filter on one column (date, tenant), **or** you need cheap retention. Don't partition a 5 GB table "for speed": every query without the key now plans and scans N tables. Keep partitions to hundreds, not tens of thousands (planning time grows). Tools: `pg_partman` to create future partitions automatically. **(from memory, not run on the box)**

**Sharding** = partitions on **different servers** (Citus, Vitess for MySQL, or app-level routing by tenant). It's the same idea, plus cross-shard queries and distributed transactions become hard.

---

## 4. Streaming replication (real output)

**One line:** the replica connects to the primary, receives WAL as it's written, and replays it. It's an exact physical copy, read-only, slightly behind.

**Analogy:** a stenographer copying the original ledger line by line, a few milliseconds behind. You can read the copy, but you can't write in it.

**Setup that was run:**
```
pg_basebackup -h 127.0.0.1 -p 55432 -U postgres -D /tmp/rb/r06/replica -R -X stream -c fast
pg_ctl -D replica -o "-p 55433 ..." start
```
`-R` writes `standby.signal` and `primary_conninfo`. `-X stream` copies the WAL needed during the backup. Replica log, real:
```
LOG:  consistent recovery state reached at 0/32000120
LOG:  database system is ready to accept read-only connections
LOG:  started streaming WAL from primary at 0/33000000 on timeline 1
```

### 4.1 Real behaviour
```
primary in recovery? f
replica in recovery? t
-- write on the replica:
ERROR:  cannot execute INSERT in a read-only transaction
-- data written on the primary:
replica sees: free
 application_name |   state   | sync_state |    write_lag    |    flush_lag    |   replay_lag
------------------+-----------+------------+-----------------+-----------------+-----------------
 replica1         | streaming | async      | 00:00:00.000029 | 00:00:00.000059 | 00:00:00.001481
```
On one machine the lag is about 1.5 ms. Across regions, under load, or while the replica runs a long query, it can be seconds or minutes.

### 4.2 Replica lag breaks read-your-writes (real output)
To make the lag visible, I set `recovery_min_apply_delay = '2s'` on the replica (a real setting, used for "delayed replicas" that protect against accidental DELETEs):
```
UPDATE seat SET holder='vicky' WHERE id=1;           -- on the primary
read right after commit (replica): free               <- stale! the user doesn't see their own booking
read right after commit (primary): vicky
commit LSN on primary: 0/37553468
replica caught up after 15 polls of 100 ms; now replica says: vicky
 application_name |   replay_lag
------------------+-----------------
 replica1         | 00:00:02.000231
```
**Read-your-writes** = after I write, my own next read sees it. Fixes, from cheapest to strongest:
1. **Read from the primary for a while after a write** (e.g. 5 seconds for that user/session). Simple; a common Spring pattern with `AbstractRoutingDataSource` and a "recently wrote" flag.
2. **Wait for the LSN:** remember `pg_current_wal_lsn()` after the commit; before reading on a replica, wait until `pg_last_wal_replay_lsn() >= that LSN` (exactly what the script above did: 15 polls).
3. **Route by transaction type:** `@Transactional(readOnly = true)` → replica, everything else → primary. This doesn't fix "write, then read in the next request" by itself.
4. **Synchronous replication with `remote_apply`** (next section): every commit waits until the replica has applied it.

### 4.3 `synchronous_commit` levels (real output)
With `synchronous_standby_names = 'replica1'` (sync_state became `sync`) and the 2 s apply delay still on:
```
commit with remote_apply took 2.03 s; replica immediately says: ravi       <- waits for the replica to APPLY
commit with synchronous_commit=on (flush only) took 0.03 s; ...             <- waits for the replica to FLUSH WAL to disk
commit with synchronous_commit=local took 0.03 s; ...                       <- waits only for the local disk
```
(The "replica immediately says" text in the last two lines still showed `ravi`, because those changes hadn't been applied yet within the 2 s delay. After resetting the delay, the replica showed the final value `dev`.)

The table below is **from memory, not run on the box**, except the three levels timed above.

| `synchronous_commit` | Commit waits for | Lose data if primary dies? | Read-your-writes on replica? |
|---|---|---|---|
| `off` | nothing (WAL flushed a bit later) | last ~600 ms possible | no |
| `local` | local WAL flush | no (unless the disk dies) | no |
| `remote_write` | replica received it (in OS memory) | only if both crash | no |
| `on` (with a sync standby) | replica flushed it to disk | no | no |
| `remote_apply` | replica applied it | no | **yes** |

**Cost:** every commit pays the round trip (2.03 s here because of the artificial delay; normally one network RTT). If the only sync standby goes down, **commits hang**, so list two standbys (`ANY 1 (r1, r2)`). **(ANY syntax and the hang from memory, not run on the box)**

### 4.4 More replication terms (from memory, not run on the box)
- **Replication slot:** the primary keeps WAL until the replica has it. Safe, but a dead replica with a slot fills the primary's disk. Watch `pg_replication_slots`.
- **Hot standby conflicts:** a long query on the replica can be cancelled ("canceling statement due to conflict with recovery") when VACUUM on the primary removes rows the query needs. `hot_standby_feedback = on` avoids it but causes bloat on the primary.
- **Failover:** promote a replica (`pg_ctl promote` or `SELECT pg_promote()`). Tools: Patroni, repmgr, or managed RDS/Aurora. The old primary must be rebuilt or `pg_rewind`-ed.
- **Logical replication:** publishes row changes per table (`CREATE PUBLICATION/SUBSCRIPTION`). It works across major versions and is the base of CDC tools like Debezium → Kafka.
- **MySQL comparison:** binlog-based replication (row/statement), GTIDs, semi-sync replication ≈ PostgreSQL `remote_write`/`on`.

---

## 5. Gotchas (quick list)
1. A comma list in a column = 1NF violation; you'll end up parsing strings in SQL (section 1.1).
2. BCNF can lose a dependency; 3NF never does (section 1.4).
3. A denormalized copy is wrong the moment someone bypasses the code that maintains it (10,499 vs 20,499).
4. Partition pruning needs the **key itself** in the WHERE: no functions on it, and no casts that hide it.
5. Unique/PK constraints on a partitioned table must include the partition key.
6. No matching partition → the INSERT fails. Add a DEFAULT partition or create future partitions ahead of time.
7. `k > 99` still scans `[0,100)` for an int key (section 3.5).
8. Too many partitions slow down planning for every query.
9. A replica is behind: "save then reload" may show old data (section 4.2).
10. A synchronous standby that's down stops all commits.
11. Writes on a replica fail with "cannot execute INSERT in a read-only transaction". Check your routing DataSource.
12. Replication is not a backup: a `DROP TABLE` replicates in milliseconds. Keep PITR backups (base backup + WAL archive).

## 6. Interview questions and answers
1. **What is a functional dependency?** X → Y means rows equal on X are equal on Y. Keys, normal forms and decompositions are all defined with FDs.
2. **Explain 1NF, 2NF, 3NF, BCNF in one sentence each.** Atomic values; no partial dependency on a composite key; no transitive dependency through a non-key column; every determinant is a superkey.
3. **3NF vs BCNF?** 3NF allows X → a when a is prime. BCNF doesn't. BCNF removes more redundancy, but a lossless BCNF split may not preserve all FDs.
4. **How do you find candidate keys?** Attribute closure: start with columns never on a right-hand side, add more until the closure covers all columns, keep minimal sets.
5. **When would you denormalize?** Proven read hot spots, reporting, event payloads. Keep a source of truth and a rebuild/reconcile path.
6. **Range vs list vs hash partitioning?** Range for time and retention, list for a few categories, hash for even spread with equality lookups.
7. **What is partition pruning? Static vs runtime?** Skipping partitions that can't match. Static happens at plan time with constants. Runtime happens at execution with parameters (`Subplans Removed`).
8. **Why must a unique constraint include the partition key?** Each partition has its own index. Uniqueness can only be checked inside one partition, so the key must decide the partition.
9. **How does streaming replication work?** The replica's WAL receiver gets WAL from the primary's WAL sender and the startup process replays it. The replica is read-only.
10. **What is replica lag, and how do you measure it?** How far the replica's replay is behind. Use `pg_stat_replication.replay_lag` on the primary, or compare LSNs.
11. **How do you guarantee read-your-writes with replicas?** Read from the primary after a write, wait for the LSN, or use `synchronous_commit = remote_apply`.
12. **Partitioning vs sharding?** Partitions are on one server; shards are on many servers, with cross-shard queries and transactions becoming hard.

## 7. Scenario questions
1. **"The `shipment` table is 800 GB, and deleting old data takes all night."** Range-partition by `shipped_on` (monthly), migrate, then detach + drop old months. Check that the main queries filter on the date.
2. **"After partitioning, one report got slower."** It doesn't filter on the key (or wraps it in a function), so it scans every partition. Rewrite the predicate as a range on the raw column, or add the key.
3. **"Users save a booking and then don't see it in the list."** Reads go to a lagging replica. Route that user's reads to the primary for a few seconds after a write, or wait for the LSN.
4. **"Primary commits suddenly hang."** The only synchronous standby is down. Use `ANY 1 (r1, r2)` or fall back to async with alerting.
5. **"A customer has two different names in reports."** It's an update anomaly from a denormalized copy. Normalize, or add a reconcile job and one owner of the truth.
6. **"Each agent must serve one port, and each vessel one agent per port."** A 3NF table + an extra constraint/trigger for agent → port, or a BCNF split + a check for (vessel, port) → agent. Explain the trade-off.

## 8. Revision summary
- FD X → Y; key = X⁺ is everything; prime = in some key.
- 1NF atomic; 2NF no partial dependency; 3NF no transitive dependency; BCNF every determinant a superkey. Real anomalies: two names for C01, C02 forgotten after a delete.
- BCNF may lose an FD (MSC Anna got two Chennai agents); 3NF keeps them all.
- Denormalize for proven reads: 40 ms → 0.2 ms reads, but 100 ms → 1,488 ms inserts and a copy that can go wrong.
- Partitioning: key in WHERE → pruning; functions → none; unique must include the key; DEFAULT catches strays; detach + drop for retention; `k > 99` still scans `[0,100)`.
- Replication: a read-only WAL copy, ~1.5 ms behind locally. A lagging replica gives stale reads. `remote_apply` gives read-your-writes at the cost of commit latency.

Practice: [day-R06-practice.md](day-R06-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).
