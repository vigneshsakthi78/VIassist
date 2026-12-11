# Day R5: PostgreSQL for a MySQL Developer

**Track:** Fullstack roadmap, backend gaps (Month 2: SQL). Practice: [day-R05-practice.md](day-R05-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), Stack + M4 "PostgreSQL" = Partly):**
- `EXPLAIN (ANALYZE, BUFFERS)`.
- Sequential, index, bitmap and index-only scans.
- Partial and expression indexes.
- Planner statistics (`pg_stats`, `CREATE STATISTICS`).
- `pg_stat_statements`.
- MVCC (`xmin`, `xmax`, `ctid`), bloat, VACUUM and HOT updates.
- PostgreSQL's isolation levels compared with MySQL InnoDB.
- The everyday syntax differences that bite a MySQL developer.

**How this was checked:** a **real PostgreSQL 17.12** server (the Debian package, unpacked into `/tmp/rb/r05` without root and started with `pg_ctl` on a private port; removed afterwards). Every *Real output* block is pasted from `psql` or from a Java program using **pgjdbc 42.7.8** from Maven Central on JDK 21.0.13. `TIMING OFF` was used in most EXPLAINs so that only row counts show. Execution times are from one run and change from run to run. Transaction ids (`xmin = 751`) depend on what ran before, so yours will differ. MySQL behaviour is **from memory, not run on the box**, because no MySQL server was available.

**One-line summary of the day:** PostgreSQL keeps every row version in the table (MVCC), so updates leave dead rows that VACUUM must clean. It has no clustered primary key: every table is a heap and every index points into it. Its planner chooses between seq, index, bitmap and index-only scans using statistics. Its REPEATABLE READ is true snapshot isolation that **fails** a transaction (SQLState 40001) instead of silently losing an update.

---

## Contents
1. Mental model: heap + indexes (vs InnoDB's clustered index)
2. Setup used on the box (real)
3. Reading `EXPLAIN (ANALYZE, BUFFERS)` (real)
4. The four scan types (real)
5. Statistics: how the planner guesses rows (real `pg_stats`, `CREATE STATISTICS`)
6. Partial and expression indexes (real)
7. JSONB and GIN (real)
8. `pg_stat_statements`: find your slowest queries (real)
9. MVCC: `xmin`, `xmax`, `ctid` (real, with `pageinspect`)
10. Bloat, VACUUM, VACUUM FULL, autovacuum (real)
11. HOT updates and fillfactor (real)
12. Isolation levels, run with two real connections (real JDBC)
13. MySQL → PostgreSQL syntax cheat sheet (real where marked)
14. Built-in explained: how `count(*)` and the visibility map work
15. Common mistakes and gotchas
16. Interview Q&A
17. Scenario questions
18. Revision summary

---

## 1. Mental model: heap + indexes (vs InnoDB's clustered index)

**One line:** in InnoDB the table *is* the primary key B-tree. In PostgreSQL the table is an unordered pile of 8 KB pages (the **heap**), and every index, the primary key included, stores pointers (`ctid` = page, slot) into it.

**Analogy:**
- **InnoDB** is a phone book. The entries are physically sorted by primary key, and a secondary index says "look up this name, then go find id 4242 in the phone book" (two lookups).
- **PostgreSQL** is a warehouse where boxes go wherever there is space. Every index, the PK index included, is a card catalogue saying "box at shelf 41, slot 7" (one lookup straight to the spot).

| | MySQL InnoDB | PostgreSQL |
|---|---|---|
| Table storage | clustered B-tree on PK | heap (unordered pages) |
| Secondary index points to | the PK value | `ctid` (physical location) |
| Old row versions | undo log (separate) | **inside the table** (dead tuples) |
| Cleanup of old versions | purge thread (automatic) | **VACUUM** / autovacuum |
| Default isolation | REPEATABLE READ | READ COMMITTED |
| DDL in a transaction | implicit commit | **transactional** (can roll back) |

**New terms:**
- **Tuple:** one row version.
- **Page / block:** an 8 KB unit of storage.
- **`ctid`:** the tuple's physical address, as (page, line pointer).
- **Dead tuple:** an old version that no running transaction can see any more.

---

## 2. Setup used on the box (real)

```sql
CREATE TABLE booking (
  id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,   -- MySQL: BIGINT AUTO_INCREMENT
  vessel     text NOT NULL,                                      -- 'V0'..'V499'
  status     text NOT NULL,                                      -- 90% DONE, 9% PENDING, 1% FAILED
  email      text NOT NULL,                                      -- 'User42@Mail.com'
  amount     numeric(10,2) NOT NULL,
  created_at timestamptz NOT NULL
);
INSERT INTO booking (...) SELECT ... FROM generate_series(1, 1000000) g;   -- 1 million rows
ANALYZE booking;
```
**Real output:**
```text
 heap  | pk_index | pages | est_rows 
-------+----------+-------+----------
 81 MB | 21 MB    | 10310 |  1000000
```
`generate_series` is PostgreSQL's row generator, and MySQL has nothing built in like it. `ANALYZE` collects statistics (section 5).

---

## 3. Reading `EXPLAIN (ANALYZE, BUFFERS)` (real)

**One line:** EXPLAIN shows the planner's guess. ANALYZE actually runs the query and adds the real numbers. BUFFERS adds how many 8 KB pages were read from cache (`hit`) or from disk/OS (`read`).

**Real output (seq scan before any index on `vessel`):**
```text
 Finalize Aggregate  (cost=16520.62..16520.63 rows=1 width=8) (actual rows=1 loops=1)
   Buffers: shared hit=10310
   ->  Gather  (cost=16520.41..16520.62 rows=2 width=8) (actual rows=3 loops=1)
         Workers Planned: 2
         Workers Launched: 2
         ->  Partial Aggregate  (...) (actual rows=1 loops=3)
               ->  Parallel Seq Scan on booking  (cost=0.00..15518.33 rows=829 width=0) (actual rows=667 loops=3)
                     Filter: (vessel = 'V7'::text)
                     Rows Removed by Filter: 332667
                     Buffers: shared hit=10310
 Execution Time: 27.546 ms
```

**How to read it, field by field:**

| Field | Meaning |
|---|---|
| `cost=16520.41..16520.62` | the planner's estimate in abstract units: startup cost .. total cost. 1.0 = one sequential page read (`seq_page_cost = 1`, real), random page = 4 (`random_page_cost = 4`, real) |
| `rows=829` | **estimated** rows per loop |
| `actual rows=667 loops=3` | **real** rows per loop × number of loops = 2001 total (3 processes: leader + 2 workers) |
| `Rows Removed by Filter` | rows read and thrown away, per loop. Big numbers here mean a missing index |
| `Buffers: shared hit=10310` | all 10,310 pages of the table were read (from PostgreSQL's cache) |
| `Gather` / `Workers` | **parallel query**: 2 extra processes each scanned part of the table |

**Dry run of the estimate:** 1,000,000 rows / 500 distinct vessels = 2,000 rows expected in total. The parallel plan divides that per worker, giving ~829 for each of about 2.4 "parallel shares" (the leader counts as part of one). The real total was 2,001. The estimate was close, so the plan can be trusted.

**Rule:** the first thing to check is **estimated rows vs actual rows**. If they are 100× off, the planner picked the plan for the wrong situation (section 5).

---

## 4. The four scan types (real)

**One line:** seq scan reads every page. An index scan walks the index and jumps into the heap per row. A bitmap scan collects all matching locations first and reads each heap page once, in order. An index-only scan doesn't touch the heap at all.

**4a. Index Scan (PK lookup):**
```text
 Index Scan using booking_pkey on booking  (cost=0.42..8.44 rows=1 width=50) (actual rows=1 loops=1)
   Index Cond: (id = 4242)
   Buffers: shared hit=7
 Execution Time: 0.026 ms
```
7 pages: about 3 B-tree levels, plus the heap page, plus metadata. Compare this with 10,310 pages for the seq scan.

**4b. Bitmap Heap Scan** (after `CREATE INDEX booking_vessel_idx ON booking (vessel)`):
```text
 Aggregate  (actual rows=1 loops=1)
   Buffers: shared hit=2000 read=4
   ->  Bitmap Heap Scan on booking  (cost=23.84..5024.12 rows=1989 width=0) (actual rows=2000 loops=1)
         Recheck Cond: (vessel = 'V7'::text)
         Heap Blocks: exact=2000
         ->  Bitmap Index Scan on booking_vessel_idx  (cost=0.00..23.34 rows=1989 width=0) (actual rows=2000 loops=1)
               Index Cond: (vessel = 'V7'::text)
               Buffers: shared read=4
 Execution Time: 2.456 ms
```
- 2,000 matching rows sit on **2,000 different pages** (`Heap Blocks: exact=2000`), because `g % 500` spreads them out. An index scan would jump around randomly. A bitmap scan sorts the page numbers and reads each page once, in order.
- `Recheck Cond` is used when the bitmap becomes "lossy" (whole pages instead of exact rows, which happens if `work_mem` is too small). Then every row on those pages is checked again.
- 27.5 ms → 2.5 ms.

**4c. Index Only Scan** (after `VACUUM`, which sets the visibility map):
```text
 Index Only Scan using booking_vessel_idx on booking  (cost=0.42..43.23 rows=1989 width=4) (actual rows=2000 loops=1)
   Index Cond: (vessel = 'V7'::text)
   Heap Fetches: 0
   Buffers: shared hit=5
 Execution Time: 0.109 ms
```
**5 pages instead of 2,004.** The query only needs `vessel`, which is in the index. `Heap Fetches: 0` means the visibility map said "every row on these pages is visible to everyone", so the heap wasn't needed (section 14).

**4d. When the index is not used** (90% of rows are `DONE`, and `amount` is not in any index):
```text
 Parallel Seq Scan on booking  (cost=0.00..15518.33 rows=374458 width=6) (actual rows=300000 loops=3)
   Filter: (status = 'DONE'::text)
   Rows Removed by Filter: 33333
 Execution Time: 44.732 ms
```
When most rows match, reading the table in order is cheaper than 900,000 random jumps.

**Surprise found on the box (disclosed):** `SELECT count(*) ... WHERE status = 'DONE'` (90% of rows) used a **Parallel Index Only Scan** on `booking_status_idx` instead of a seq scan (`actual rows=300000 loops=3`, `Heap Fetches: 0`, 21.6 ms). The table had just been vacuumed and `count(*)` needs no columns, so the smaller index was cheaper to read than the 81 MB heap. My first prediction ("90% → seq scan") was only right once a column outside the index (`amount`) was needed.

| Scan | Best when | Heap access |
|---|---|---|
| Seq Scan | many rows match, or the table is small | every page, in order |
| Index Scan | few rows, or `ORDER BY` matching the index with `LIMIT` | one random page per row |
| Bitmap Heap Scan | medium number of rows, spread out; combining indexes (`BitmapAnd`/`BitmapOr`) | each needed page once, in order |
| Index Only Scan | all needed columns are in the index, and the table is vacuumed | none (if the visibility map is set) |

---

## 5. Statistics: how the planner guesses rows (real `pg_stats`, `CREATE STATISTICS`)

**One line:** `ANALYZE` samples the table and stores, per column, the number of distinct values, the most common values with their frequencies, and a histogram. The planner multiplies these to estimate rows.

**Real output:**
```text
 attname | n_distinct |   most_common_vals    |        most_common_freqs        
---------+------------+-----------------------+---------------------------------
 status  |          3 | {DONE,PENDING,FAILED} | {0.89986664,0.0902,0.009933333}

 attname | n_distinct 
---------+------------
 id      |         -1
 vessel  |        500
 email   |         -1
```
- `n_distinct = -1` means "unique: distinct count = -1 × row count". A negative value is a fraction of the rows.
- The `FAILED` estimate is 0.009933 × 1,000,000 = 9,933 rows. The real EXPLAIN showed `rows=9933` estimated and `actual rows=10000`.

**Correlated columns (the classic wrong estimate).** `city` determines `country` (City42 is always in Country4). The planner assumes the two columns are independent and multiplies the selectivities: 1/100 × 1/10 × 100,000 = 100.
```text
before:  Seq Scan on port_call  (cost=0.00..2041.00 rows=95 width=15) (actual rows=1000 loops=1)
CREATE STATISTICS port_call_dep (dependencies) ON city, country FROM port_call;  ANALYZE port_call;
after:   Seq Scan on port_call  (cost=0.00..2041.00 rows=980 width=15) (actual rows=1000 loops=1)
```
The estimate went from 95 (10× too low) to 980. On a big query, a 10× under-estimate is how you get a nested loop over 1 million rows. Other kinds of extended statistics are `ndistinct` (for GROUP BY on several columns) and `mcv` (from memory, not run on the box).

**Autoanalyze** runs when changed rows > `50 + 0.1 × reltuples` (practice P1). After a big bulk load, run `ANALYZE` yourself.

---

## 6. Partial and expression indexes (real)

**One line:** a **partial** index only contains the rows matching a `WHERE`, so it is tiny and fast for "find the few interesting rows". An **expression** index indexes the result of a function, such as `lower(email)`.

**Partial index:**
```sql
CREATE INDEX booking_failed_idx ON booking (created_at) WHERE status = 'FAILED';
```
```text
 partial_size 
--------------
 240 kB                    ← 10,000 rows only (the full PK index is 21 MB)

SELECT * FROM booking WHERE status = 'FAILED' AND created_at > '2026-06-01' ORDER BY created_at LIMIT 5;
 Limit  (cost=0.29..0.49 rows=5 width=50) (actual rows=5 loops=1)
   ->  Index Scan using booking_failed_idx on booking  (...) (actual rows=5 loops=1)
         Index Cond: (created_at > '2026-06-01 00:00:00+00'::timestamp with time zone)
 Execution Time: 0.030 ms

same query with status = 'PENDING' (the partial index can't be used):
 Limit → Gather Merge → Sort (top-N heapsort) → Parallel Seq Scan ... Execution Time: 29.499 ms
```
- This is perfect for queues ("unprocessed rows"), soft deletes (`WHERE deleted_at IS NULL`) and "unique only among active rows" (`CREATE UNIQUE INDEX ... WHERE active`). MySQL has no partial indexes (from memory).
- The query's `WHERE` must **imply** the index predicate. `status = 'FAILED'` matches. `status IN ('FAILED','PENDING')` would not.

**Expression index:**
```text
WHERE lower(email) = 'user4242@mail.com'   (no index)    Parallel Seq Scan ... Rows Removed by Filter: 333333   Execution Time: 91.367 ms
CREATE INDEX booking_email_lower_idx ON booking (lower(email));
WHERE lower(email) = 'user4242@mail.com'                 Index Scan using booking_email_lower_idx ... Execution Time: 0.037 ms
WHERE email = 'user4242@mail.com'                        Parallel Seq Scan ... (actual rows=0)    ← different expression, index not used, and no match because of case
```
- PostgreSQL string comparison is **case-sensitive** by default. MySQL's default collations are case-insensitive (from memory). This trips up every migration: `WHERE email = ?` silently finds nothing. Use `lower()` with an expression index, or the `citext` type.
- MySQL 8.0.13+ also has functional indexes (from memory).

---

## 7. JSONB and GIN (real)

**One line:** `jsonb` stores parsed JSON, and a **GIN** index ("generalized inverted index", like a book's back-of-the-book index listing every key/value) makes containment queries fast.

```sql
CREATE INDEX evt_doc_gin ON evt USING gin (doc jsonb_path_ops);
SELECT count(*) FROM evt WHERE doc @> '{"type":"DELAY","port":"P0"}';
```
```text
 Bitmap Heap Scan on evt  (cost=30.40..1013.75 rows=970 width=0) (actual rows=1000 loops=1)
   Recheck Cond: (doc @> '{"port": "P0", "type": "DELAY"}'::jsonb)
   ->  Bitmap Index Scan on evt_doc_gin  (...) (actual rows=1000 loops=1)
 Execution Time: 1.319 ms
```
- `@>` means "contains". `jsonb_path_ops` gives a smaller index that only supports `@>`. The default `jsonb_ops` also supports `?` (key exists).
- `->` returns JSON and `->>` returns text: `doc->>'port' = 'P0'` needs an expression index on `(doc->>'port')`, not GIN.

---

## 8. `pg_stat_statements`: find your slowest queries (real)

**One line:** an extension that groups identical queries (literals replaced by `$1`) and keeps calls, total and mean time, rows and blocks. It's the first place to look on a slow database.

Needs `shared_preload_libraries = 'pg_stat_statements'` (a restart) and `CREATE EXTENSION pg_stat_statements;`.

```text
 calls | total_ms | mean_ms | rows | blocks |                        query                        
-------+----------+---------+------+--------+-----------------------------------------------------
     2 |     92.9 |   46.47 |    2 |  20620 | SELECT sum(amount) FROM booking WHERE email LIKE $1
     3 |      0.4 |    0.13 |    3 |     17 | SELECT count(*) FROM booking WHERE vessel = $1
     1 |      0.1 |    0.06 |    1 |      7 | SELECT * FROM booking WHERE id = $1
```
- The three `vessel = 'V1' / 'V2' / 'V3'` queries became **one** row (`calls = 3`) with `$1`.
- `LIKE '%9999%'` (leading wildcard) reads every page: 20,620 blocks over 2 calls. A B-tree can't help here. The fix is a trigram GIN index (`pg_trgm`, from memory, not run on the box).
- Sort by `total_exec_time` to find what costs the server most, and by `mean_exec_time` to find what users feel. MySQL's equivalent is `performance_schema.events_statements_summary_by_digest` (from memory).

---

## 9. MVCC: `xmin`, `xmax`, `ctid` (real, with `pageinspect`)

**One line:** every row version carries `xmin` (the transaction that created it) and `xmax` (the one that deleted or replaced it). An UPDATE is really a DELETE plus an INSERT, and each transaction sees the versions that fit its snapshot.

**Analogy:** a ledger written in pen. You never erase. To change a line, you strike it through, write who struck it (`xmax`), and add a new line below with who wrote it (`xmin`). Each reader is told "only believe lines written by people who had finished before you started".

```sql
CREATE TABLE acct (id int PRIMARY KEY, bal int) WITH (fillfactor = 100, autovacuum_enabled = off);
INSERT INTO acct VALUES (1, 100), (2, 200);
SELECT ctid, xmin, xmax, * FROM acct;
UPDATE acct SET bal = bal + 1 WHERE id = 1;
SELECT ctid, xmin, xmax, * FROM acct;
SELECT lp, t_xmin, t_xmax, t_ctid FROM heap_page_items(get_raw_page('acct', 0));   -- pageinspect: raw page 0
```
**Real output:**
```text
 ctid  | xmin | xmax | id | bal 
-------+------+------+----+-----
 (0,1) |  751 |    0 |  1 | 100
 (0,2) |  751 |    0 |  2 | 200

 ctid  | xmin | xmax | id | bal         ← after the UPDATE
-------+------+------+----+-----
 (0,2) |  751 |    0 |  2 | 200
 (0,3) |  752 |    0 |  1 | 101         ← id 1 moved to slot 3, written by transaction 752

 lp | t_xmin | t_xmax | t_ctid |        what        
----+--------+--------+--------+--------------------
  1 |    751 |    752 | (0,3)  | dead (old version)  ← still physically there; points to its newer version
  2 |    751 |      0 | (0,2)  | live
  3 |    752 |      0 | (0,3)  | live
```

**Dry run of visibility** (the rule used in practice P2): a version is visible to my snapshot if
1. its `xmin` committed before my snapshot (or `xmin` is me), and
2. its `xmax` is empty, aborted, still running (and not me), or committed **after** my snapshot.

A reader whose snapshot started before 752 committed sees slot 1 (`bal = 100`). Anyone later sees slot 3 (`bal = 101`). Nobody waits for anybody: **readers never block writers, writers never block readers.**

---

## 10. Bloat, VACUUM, VACUUM FULL, autovacuum (real)

**One line:** dead versions take up space until VACUUM marks it reusable. Plain VACUUM does **not** shrink the file. VACUUM FULL rewrites the table (and locks it).

**Real run** (200,000 rows with a 100-character payload, autovacuum off for the demo):
```text
size_after_insert                        27 MB
UPDATE bloat SET payload = repeat('y', 100);       -- every row updated once
size_after_update_all                    54 MB      n_live_tup = 200000, n_dead_tup = 200000
VACUUM bloat;
size_after_vacuum                        54 MB      n_live_tup = 200000, n_dead_tup = 0
UPDATE bloat SET payload = repeat('z', 100);       -- second full update
size_after_second_update_reuses_space    54 MB      ← reused the space VACUUM freed, didn't grow to 81 MB
VACUUM FULL bloat;
size_after_vacuum_full                   27 MB      ← rewritten compactly (takes an ACCESS EXCLUSIVE lock)
```

| Command | What it does | Lock |
|---|---|---|
| `VACUUM` | marks dead tuples' space reusable, updates the visibility map and free space map, freezes old xids | light (reads and writes continue) |
| `VACUUM FULL` | rewrites the whole table, giving space back to the OS | **ACCESS EXCLUSIVE** (blocks everything) |
| `ANALYZE` | refreshes statistics | light |
| autovacuum | background workers doing VACUUM/ANALYZE automatically | light |

**Autovacuum trigger** (real settings: `autovacuum_vacuum_threshold = 50`, `autovacuum_vacuum_scale_factor = 0.2`, `autovacuum_naptime = 60` s):
```text
vacuum  when  n_dead_tup > 50 + 0.2 × reltuples
        or    inserts since last vacuum > 1000 + 0.2 × reltuples   (PostgreSQL 13+, from the docs, from memory)
analyze when  changes since last analyze > 50 + 0.1 × reltuples
```
**Dry run:** on a 10-million-row table, autovacuum waits for 2,000,050 dead rows. On a hot table that's far too late. Tune it per table: `ALTER TABLE booking SET (autovacuum_vacuum_scale_factor = 0.01);`.

**Transaction ID wraparound:** xids are 32-bit. VACUUM must "freeze" old rows before about 2 billion transactions pass, or PostgreSQL stops accepting writes to protect the data (from memory, not run on the box). **Never disable autovacuum globally.**

**What blocks VACUUM from cleaning:** a long-running transaction, including an app session left `idle in transaction`. While it's open, no row version newer than its snapshot counts as dead. Check with `SELECT pid, state, xact_start FROM pg_stat_activity WHERE state LIKE 'idle in transaction%';` (from memory, not run on the box). Set `idle_in_transaction_session_timeout`.

---

## 11. HOT updates and fillfactor (real)

**One line:** if an UPDATE changes no indexed column **and** the new version fits on the same page, PostgreSQL makes a **HOT** (Heap-Only Tuple) update: no index entries are added. Leaving free space per page (`fillfactor`) makes that possible.

```sql
CREATE TABLE hot100 (id int PRIMARY KEY, status text, note text) WITH (fillfactor = 100, autovacuum_enabled = off);
CREATE TABLE hot70  (...same...)                                 WITH (fillfactor = 70,  autovacuum_enabled = off);
-- 100,000 rows each, then:
UPDATE hot100 SET status = 'DONE' WHERE id % 10 = 0;   -- status is not indexed
UPDATE hot70  SET status = 'DONE' WHERE id % 10 = 0;
```
**Real output:**
```text
 relname | n_tup_upd | n_tup_hot_upd |   size   
---------+-----------+---------------+----------
 hot100  |     10000 |             0 | 10000 kB
 hot70   |     10000 |         10000 | 13 MB
```
- fillfactor 100: the pages were full, so 0 of 10,000 updates were HOT. Every update added a new entry to the PK index too.
- fillfactor 70: all 10,000 were HOT, at the cost of a 30% bigger table.
- **Lesson:** for tables with frequent updates of non-indexed columns (status, counters, `updated_at`... but only if `updated_at` isn't indexed), use `fillfactor = 70–90` and **don't index columns you update often** unless you really query by them.
- **Disclosed:** my first HOT attempt reused the `bloat` table right after `VACUUM FULL` (which packs pages full) and showed only 60 HOT updates. Its counters also mixed with the earlier updates, because statistics are flushed after the statement. I redid the demo with the two clean tables above.

---

## 12. Isolation levels, run with two real connections (real JDBC)

**One line:** PostgreSQL has three real levels. READ UNCOMMITTED behaves like READ COMMITTED (there are never dirty reads). REPEATABLE READ is snapshot isolation that **raises 40001** on a write conflict. SERIALIZABLE (SSI) also catches write skew.

The Java program opened two pgjdbc connections (T1, T2), with `setAutoCommit(false)` and `setTransactionIsolation(...)`, and interleaved statements by hand. Same md5 on two runs (`f0af7739d604fed3dc95f1ef33383a6c`).

**Real output:**
```text
== 1. dirty read? T2 updates but has not committed
READ UNCOMMITTED  T1 sees bal=100
READ COMMITTED    T1 sees bal=100
== 2. non-repeatable read: T1 reads, T2 updates+commits, T1 reads again
READ COMMITTED    first read=100 second read=150
REPEATABLE READ   first read=100 second read=100
== 3. lost update: both read, both write read+10
READ COMMITTED    T1 commit OK
READ COMMITTED    final bal=110 (two +10 deposits from 100)
REPEATABLE READ   T1 failed: SQLState 40001: ERROR: could not serialize access due to concurrent update
REPEATABLE READ   final bal=110 (two +10 deposits from 100)
== 4. write skew: each doctor goes off call if at least 2 are on call
REPEATABLE READ   T1 commit OK; T2 commit OK -> doctors on call now: 0
SERIALIZABLE      T1 commit OK; T2 failed 40001: ERROR: could not serialize access due to read/write dependencies among transactions -> doctors on call now: 1
== 5. fix for lost update under READ COMMITTED: atomic UPDATE (bal = bal + 10)
T2 blocked on the row lock while T1 is open: true
final bal=120
```

**Reading each case:**
1. **No dirty reads ever.** PostgreSQL accepts `READ UNCOMMITTED` but runs it as READ COMMITTED.
2. **READ COMMITTED** takes a new snapshot per statement, so it saw 150 the second time. **REPEATABLE READ** takes one snapshot at the transaction's first statement, so it saw 100 both times.
3. **Lost update:**
   - Under READ COMMITTED, the app read 100 and wrote 110 twice, so one deposit **vanished** (final 110, not 120).
   - Under REPEATABLE READ, PostgreSQL refused T1's write because the row changed after T1's snapshot. The app must **retry** the transaction. The final value is 110 here only because the demo didn't retry. With a retry it would be 120.
4. **Write skew:** each transaction read "2 on call" and turned off a *different* row. There is no row conflict, so REPEATABLE READ let both commit, leaving 0 doctors on call and breaking the rule. **SERIALIZABLE** detected the read/write dependency cycle and failed one.
5. The simplest fix for counters is an atomic `UPDATE ... SET bal = bal + 10`. The second writer **waits** for the row lock (the real run shows it blocked), then re-reads the latest version, giving the correct 120. `SELECT ... FOR UPDATE` before the read-modify-write works too (from memory, not run on the box).

**PostgreSQL vs MySQL InnoDB** (MySQL side from memory, not run on the box):

| | PostgreSQL | MySQL InnoDB |
|---|---|---|
| Default | READ COMMITTED | REPEATABLE READ |
| READ UNCOMMITTED | same as READ COMMITTED | real dirty reads |
| REPEATABLE READ, plain SELECT | snapshot | snapshot (consistent read) |
| REPEATABLE READ, UPDATE of a row changed by a committed concurrent tx | **error 40001**, so you retry | updates the **latest** version: the lost update is possible if the app computed the value from its old read |
| Phantoms in REPEATABLE READ | none (snapshot) | prevented for locking reads by **gap/next-key locks** |
| SERIALIZABLE | SSI: optimistic, may fail with 40001 | every plain SELECT becomes `LOCK IN SHARE MODE` (pessimistic) |

**Spring Boot consequence:** with `@Transactional(isolation = Isolation.REPEATABLE_READ)` or `SERIALIZABLE` on PostgreSQL, you **must** retry on SQLState `40001`. Spring translates it to `CannotAcquireLockException` / `ConcurrencyFailureException` (from memory, not run on the box). Use Spring Retry `@Retryable(retryFor = ConcurrencyFailureException.class)` on a method **outside** the transactional one, so that each retry gets a new transaction.

---

## 13. MySQL → PostgreSQL syntax cheat sheet (real where marked)

**Real output:**
```text
SELECT 7 / 2 AS int_div, 7 / 2.0 AS num_div, 'a' || NULL AS concat_null, concat('a', NULL) AS concat_fn, '' IS NULL AS empty_is_null;
 int_div |      num_div       | concat_null | concat_fn | empty_is_null 
---------+--------------------+-------------+-----------+---------------
       3 | 3.5000000000000000 |             | a         | f
```
- `7 / 2` = **3** in PostgreSQL (integer division). MySQL gives 3.5000 (from memory). Watch out for averages and percentages.
- `||` is string concatenation, and NULL propagates. In MySQL `||` is logical OR unless `PIPES_AS_CONCAT` is set (from memory).

**Real output (identifiers):**
```text
CREATE TABLE "Vessel"(id int);
SELECT count(*) FROM "Vessel";   →  0
SELECT count(*) FROM Vessel;     →  ERROR:  relation "vessel" does not exist
```
Unquoted names are folded to **lowercase**. If you create a table with quotes and capitals, you must quote it forever. Rule: always use lowercase snake_case. Hibernate's default naming strategy already does this.

**Real output (upsert, RETURNING, transactional DDL):**
```text
INSERT INTO kv VALUES ('a', 1) ON CONFLICT (k) DO UPDATE SET v = kv.v + EXCLUDED.v RETURNING *;   →  a | 1
INSERT INTO kv VALUES ('a', 5) ON CONFLICT (k) DO UPDATE SET v = kv.v + EXCLUDED.v RETURNING *;   →  a | 6
BEGIN; CREATE TABLE ddl_in_tx (x int); ROLLBACK;
SELECT to_regclass('ddl_in_tx') AS ddl_rolled_back;   →  (null) — the CREATE TABLE was rolled back
```

| MySQL | PostgreSQL |
|---|---|
| `AUTO_INCREMENT` | `GENERATED ALWAYS AS IDENTITY` (or `serial`, the old style) |
| `INSERT ... ON DUPLICATE KEY UPDATE v = v + VALUES(v)` | `INSERT ... ON CONFLICT (k) DO UPDATE SET v = t.v + EXCLUDED.v` |
| `LAST_INSERT_ID()` | `INSERT ... RETURNING id` |
| `` `backticks` `` | `"double quotes"` (single quotes are for strings only) |
| `TINYINT(1)` as boolean | real `boolean` (`true`/`false`) |
| `DATETIME` | `timestamp` or (recommended) `timestamptz` |
| `IFNULL(a, b)` | `COALESCE(a, b)` (works in both) |
| `LIMIT 10, 20` | `LIMIT 20 OFFSET 10` |
| `GROUP_CONCAT(x)` | `string_agg(x, ',')` |
| `SHOW TABLES` / `DESCRIBE t` | `\dt` / `\d t` in psql |
| DDL auto-commits | DDL is transactional (Flyway/Liquibase migrations roll back cleanly) |
| case-insensitive `=` by default | case-sensitive (`citext` or `lower()`) |

**Spring Boot 3 setup** (from memory, not run on the box):
```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/mack
spring.datasource.username=mack
spring.jpa.properties.hibernate.jdbc.time_zone=UTC
spring.jpa.hibernate.ddl-auto=validate
```
Use `@GeneratedValue(strategy = GenerationType.SEQUENCE)` (pooled sequence, as in R11), not IDENTITY. IDENTITY disables JDBC batch inserts in Hibernate.

---

## 14. Built-in explained: how `count(*)` and the visibility map work

**One line:** PostgreSQL can't keep an exact row count, because each transaction may see a different count. So `count(*)` has to scan, but the **visibility map** lets it scan a small index instead of the heap.

**Simple equivalent code:**
```java
// visibility map: 2 bits per heap page: allVisible, allFrozen. Set by VACUUM, cleared by any write to the page.
long countStar(Snapshot snap) {
  long n = 0;
  for (IndexEntry e : smallestIndex) {                       // index-only scan
    if (visibilityMap.allVisible(e.ctid.page)) n++;          // no heap visit: "Heap Fetches" not incremented
    else if (heap.fetch(e.ctid).visibleTo(snap)) n++;        // must check xmin/xmax on the heap page
  }
  return n;
}
```
- **Complexity:** O(rows) either way, but with a well-vacuumed table the constant is much smaller (the index is smaller than the heap, and there are no random heap reads). The real run read 5 pages for 2,000 rows (`Heap Fetches: 0`).
- **Fast approximate count:** `SELECT reltuples FROM pg_class WHERE relname = 'booking'` (real: `1000000`), updated by VACUUM/ANALYZE. Good enough for a UI "about 1M rows".
- MySQL InnoDB also has no stored exact count for the same MVCC reason. MyISAM did (from memory).

---

## 15. Common mistakes and gotchas

1. Reading `EXPLAIN` without `ANALYZE`: you only see guesses.
2. Forgetting `loops`: `actual rows=667 loops=3` means 2,001 rows.
3. Expecting `email = ?` to match regardless of case, as in MySQL.
4. `7/2 = 3`: integer division.
5. Mixed-case quoted identifiers created by a tool, then queried unquoted.
6. Long transactions or `idle in transaction` sessions → VACUUM can't clean → bloat and slower queries.
7. Running `VACUUM FULL` in business hours: it locks the table. For online compaction use `pg_repack` (from memory).
8. Not retrying 40001 under REPEATABLE READ/SERIALIZABLE.
9. Indexing frequently updated columns → no HOT updates → index bloat.
10. Assuming the primary key order is the physical order. It isn't (heap). `CLUSTER` reorders once but isn't maintained.
11. Leading-wildcard `LIKE '%x%'` with a B-tree index: it's never used. Use `pg_trgm` GIN.
12. Using IDENTITY ids with Hibernate batch inserts: batching is silently disabled.
13. `SELECT count(*)` on a huge table for a dashboard: use `reltuples` or a cached count.

---

## 16. Interview Q&A

**Q1. How is PostgreSQL's storage different from InnoDB's?** PostgreSQL stores tables as heaps and all indexes point to `ctid`. InnoDB clusters rows by PK and secondary indexes point to the PK. PostgreSQL keeps old versions in the table, while InnoDB keeps them in undo logs.

**Q2. What is MVCC in PostgreSQL?** Each row version has `xmin`/`xmax`. An UPDATE writes a new version and marks the old one. A snapshot decides which versions are visible. Readers and writers don't block each other.

**Q3. Why does PostgreSQL need VACUUM?** To reclaim dead versions, update the visibility map (for index-only scans) and freeze old transaction ids (to prevent wraparound).

**Q4. VACUUM vs VACUUM FULL?** VACUUM makes space reusable without a heavy lock and doesn't shrink the file (real: 54 MB stayed 54 MB). VACUUM FULL rewrites the table compactly (real: 27 MB) under an exclusive lock.

**Q5. Explain seq / index / bitmap / index-only scans.** See the table in section 4. Bitmap = collect the TIDs from the index, sort them by page, and read each page once.

**Q6. What does `Heap Fetches: 0` mean?** The index-only scan found every page marked all-visible in the visibility map, so it never had to read the heap.

**Q7. The planner's estimate is wrong. What do you do?** Compare estimated with actual rows. Run `ANALYZE`, raise `default_statistics_target` or the per-column statistics, add `CREATE STATISTICS` for correlated columns (real: 95 → 980), and check that the predicates are written so the stats can be used (no functions on columns without an expression index).

**Q8. What is a partial index? Give a use case.** An index with a `WHERE`. Example: the few FAILED bookings (real: 240 kB vs a 21 MB full index, 0.03 ms), or a unique email only among active users.

**Q9. Isolation levels in PostgreSQL vs MySQL?** PostgreSQL defaults to RC, has no dirty reads, and its RR is snapshot isolation that raises 40001 on a write conflict. SERIALIZABLE uses SSI. MySQL defaults to RR with gap locks, and an UPDATE uses the latest version.

**Q10. What is write skew? How do you prevent it?** Two transactions read overlapping data and update different rows, breaking an invariant. Prevent it with SERIALIZABLE (real: one failed with 40001), with `SELECT ... FOR UPDATE` on the rows read, or with a constraint.

**Q11. What is a HOT update?** An update that doesn't change indexed columns and fits on the same page, so no new index entries are made. Use fillfactor < 100 (real: 0 HOT at fillfactor 100, 10,000 HOT at 70).

**Q12. How do you find slow queries in PostgreSQL?** Use `pg_stat_statements` sorted by `total_exec_time` and `mean_exec_time`, then `EXPLAIN (ANALYZE, BUFFERS)` on the top ones. `auto_explain` and `log_min_duration_statement` help too (from memory).

**Q13. Why is `count(*)` slow?** MVCC means different transactions see different counts, so there's no stored counter. Index-only scans help. Use `reltuples` for estimates.

---

## 17. Scenario questions

**S1. "We moved MACK-DMS from MySQL to PostgreSQL and login fails for some users."** Case-sensitive comparison of emails/usernames. Fix with `lower(email)` plus an expression index, or `citext`. Normalise the data on write.

**S2. "The booking table has grown from 5 GB to 40 GB but the row count is the same."** Bloat. Check `n_dead_tup` and `last_autovacuum` in `pg_stat_user_tables`, and look for long `idle in transaction` sessions in `pg_stat_activity`. Fix the long transactions, tune `autovacuum_vacuum_scale_factor` for this table, and compact once with `pg_repack` (online) or `VACUUM FULL` (in a maintenance window).

**S3. "A report query was fast yesterday, slow today, and nothing changed."** The statistics changed after an autoanalyze, or the data distribution shifted. Compare `EXPLAIN (ANALYZE, BUFFERS)` estimated vs actual rows. Add extended statistics or rewrite the query. Check `pg_stat_statements` for the regression.

**S4. "Two clerks adjust the same voyage cost at the same time and one change disappears."** A lost update under READ COMMITTED with read-modify-write in Java. Fixes: an atomic `UPDATE ... SET cost = cost + ?`, `SELECT ... FOR UPDATE`, optimistic locking with JPA `@Version`, or REPEATABLE READ with a retry on 40001.

**S5. "After switching a service to SERIALIZABLE we see random `could not serialize access` errors."** That's expected with SSI. Add a retry with backoff around the whole transaction, keep transactions short, and only use SERIALIZABLE where an invariant needs it.

**S6. "Index on `status` exists but the query `WHERE status = 'DONE'` doesn't use it."** 90% of rows match, so a seq scan is cheaper (real: 4d). If you need only the rare values, use a partial index.

---

## 18. Revision summary

- Heap + `ctid`-pointing indexes. No clustered PK. Old versions live in the table.
- `EXPLAIN (ANALYZE, BUFFERS)`: compare estimated vs `actual rows × loops`. Buffers hit/read are 8 KB pages.
- Scans (real): seq 10,310 pages / 27.5 ms → bitmap 2,004 pages / 2.5 ms → index-only 5 pages / 0.1 ms.
- Stats: `pg_stats` (n_distinct, MCVs). Correlated columns need `CREATE STATISTICS` (real 95 → 980).
- Partial index (240 kB, 0.03 ms) and expression index on `lower(email)` (91 ms → 0.04 ms). PostgreSQL comparison is case-sensitive.
- JSONB + GIN with `@>`.
- `pg_stat_statements` groups queries by shape (`$1`).
- MVCC: `xmin`/`xmax`. An UPDATE = new version + dead old one (seen with `pageinspect`).
- VACUUM keeps 54 MB but makes it reusable. VACUUM FULL → 27 MB with an exclusive lock. Autovacuum at 50 + 20% dead rows.
- HOT needs free page space: fillfactor 70 → 10,000/10,000 HOT. fillfactor 100 → 0.
- Isolation (real JDBC): no dirty reads; RC = new snapshot per statement (lost update possible); RR = one snapshot plus 40001 on conflict; SERIALIZABLE also stops write skew. Retry 40001.
- Syntax: `7/2 = 3`, lowercase identifiers, `ON CONFLICT`, `RETURNING`, transactional DDL, IDENTITY vs SEQUENCE for Hibernate.
