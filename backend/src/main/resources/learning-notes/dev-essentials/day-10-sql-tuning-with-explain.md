# Dev Essentials Day 10: SQL Tuning with EXPLAIN (how a query runs, B+tree indexes, reading EXPLAIN in MySQL, composite indexes and the leftmost prefix, sargable predicates, joins, sorting and pagination, finding slow queries, and the JPA side)

**Goal:**
- Understand what the database does with your SQL: **parse, optimise (choose a plan), execute**, and why the same query can be fast on Monday and slow on Friday.
- Know indexes from the inside: **B+trees**, InnoDB's **clustered primary key**, **secondary indexes** that hold the primary key, **lookups back to the table**, **covering indexes**.
- Read **MySQL `EXPLAIN`** column by column (`type`, `key`, `key_len`, `rows`, `filtered`, `Extra`), plus `EXPLAIN ANALYZE` and `FORMAT=TREE`.
- Design **composite indexes** (the leftmost-prefix rule, equality before range, an index that also sorts), write **sargable** predicates, fix joins, sorting and pagination, and find slow queries in production.
- Ready for: "How do you tune a slow query?", "What does EXPLAIN show?", "What is a covering index?", "Why isn't my index used?", "Clustered vs secondary index?", "Composite index column order?", "OFFSET pagination is slow, why?", "What is the N+1 problem?".

**How this relates to the others:** the [backend track](../backend/INDEX.md) covers databases and JPA in theory; [Day 9](day-09-git-in-daily-use.md) showed `bisect` for finding the commit that made a query slow; [Day 11](INDEX.md) continues with window functions and advanced SQL.

**How this was verified, honestly:**
- **There is no MySQL server on the box.** Everything runnable was run with **real SQLite 3.46.1** (through Python 3.13's `sqlite3` module) on 9 Dec 2026, IST. SQLite and MySQL share the ideas (B+tree indexes, the leftmost-prefix rule, sargability, covering indexes, keyset pagination), but their `EXPLAIN` output and some rules differ. **Every MySQL `EXPLAIN` output, column meaning, version number and server setting in this note is from memory, not run on the box**, and each one is labelled.
- `sqllab.py` runs 12 tuning experiments on a 100,000-row `orders` table. Instead of a stopwatch (different on every run) it counts **SQLite virtual-machine steps**, which are repeatable: 6 runs gave the same output (md5 `14dba0a0`). The pasted output is a 7th run.
- `ExplainLab` is one Java file with no libraries: a model of SQLite's index choice for one composite index, an index-based executor (binary search plus a walk over the sorted entries), B+tree depth arithmetic and pagination costs. Same output on 6 runs (md5 `d05aaa96`); the pasted output is a 7th run.
- **Independent checks** (`xcheck.py`, seed 2010):
  - 3,000 random (index, query) pairs: Java's predicted plan vs the plan **real SQLite prints**: **1 of 3,000 differ** (shown and explained in Section 12: a cost-model choice I did not model). Java vs an independent Python rule table: **0 of 3,000 differ**.
  - 1,000 of them executed on the same 2,000 rows: Java's result (count and sum of ids) vs **real SQLite**: **0 of 1,000 differ**; Java's "index entries examined" vs a Python model using `bisect`: **0 of 1,000 differ**.
  - Seeds 2011 and 77 also gave exactly 1 of 3,000 plan differences each (both the same kind of cost-model choice). A test of the test spoils 20 plan answers and 20 execution answers; the check detects them (21 = 20 + the known 1, and 20).
- **What I changed after a run, disclosed:**
  - The first `xcheck.py` run showed **168 of 3,000** plans differing: my Java model always added a sort for `ORDER BY e` even when the query also says `e = 5`; real SQLite knows the column is constant and skips the sort. I added that rule. (The first Python model also crashed: it iterated over the index text `"a,b"` character by character; I split it on commas.)
  - Then 1 difference was left. I tried a rule that fit it ("index scan when two `=` columns are in the index"), but on fresh seeds 2011 and 77 that rule was wrong once each, so I removed it rather than over-fit. The 1 remaining difference is reported, not hidden.
  - Java's executor kept extending the index prefix past a range that happened to cover a single value (`b > 4 AND b < 6`), so its "examined" count differed from Python's on 1 of 1,000; the plan says the search stops after the range column, so I made the executor stop there too.
  - In `sqllab.py`: Python's statement cache made `EXPLAIN` after a `DROP INDEX` still print the dropped index (I turned the cache off: `cached_statements=0`; I did not investigate the cause further); counting every 100 VM steps showed "~0" for fast queries (now every 10); my first type-conversion example matched no rows so it proved nothing (now a `pincode` TEXT column); my first join example got the same plan with and without the index (SQLite drove from `orders`), so I changed it to a join that starts from one customer.

---

## 1. Words you need today
> **In one line:** a database turns your SQL into a **plan** (which index, which join order, whether to sort), and tuning means making the cheap plan possible and making the optimiser see it.
>
> **Picture:** a library: the books are rows, the card catalogue is an index, and the librarian (optimiser) decides whether to use the catalogue or walk every shelf.

- **Query plan (execution plan):** the steps the database will take. **`EXPLAIN`:** shows the plan without running the query (MySQL `EXPLAIN ANALYZE` runs it and shows real times and row counts).
- **Optimiser:** the part that picks a plan. **Cost-based:** it estimates the cost of each candidate plan from **statistics** (row counts, how many distinct values a column has) and takes the cheapest.
- **Full table scan:** read every row (MySQL `type: ALL`; SQLite `SCAN t`). **Index lookup / range scan:** jump into an index and read only matching entries (MySQL `ref`/`range`; SQLite `SEARCH t USING INDEX`).
- **Index:** a sorted copy of some columns with a pointer to the row, kept as a **B+tree** (a wide, shallow tree whose leaves hold the sorted entries, linked left to right).
- **Clustered index:** the table itself stored in primary-key order (InnoDB always does this). **Secondary index:** any other index; in InnoDB its entries hold the indexed columns **plus the primary key**.
- **Lookup back to the table** (MySQL docs call the reverse "covering"; other databases say "bookmark lookup" or "table access by rowid"): reading the full row after finding it in a secondary index.
- **Covering index:** an index that contains every column the query needs, so no lookups are needed (MySQL `Extra: Using index`).
- **Composite index:** an index on several columns, sorted by the first, then the second within equal firsts, and so on. **Leftmost prefix:** the leading columns of a composite index.
- **Selectivity:** the fraction of rows a condition keeps (low fraction = selective = good for an index). **Cardinality:** the number of distinct values (MySQL `SHOW INDEX` shows an estimate).
- **Sargable** (from "Search ARGument ABLE"): a condition the database can answer with an index range, like `created_at >= '2026-03-05'`. `date(created_at) = '2026-03-05'` is **not sargable**.
- **Filesort:** MySQL's name for sorting rows that did not come out of an index already in order (SQLite: `USE TEMP B-TREE FOR ORDER BY`). **Temporary table:** an intermediate table for `GROUP BY`, `DISTINCT` or `UNION`.
- **Nested-loop join:** for each row of the outer table, find matches in the inner table (fast if the inner table has an index on the join column). **Hash join:** build a hash table from one side, probe with the other.
- **Keyset pagination (seek method):** "the next 20 after the last id I showed", instead of `OFFSET`.
- **N+1 problem:** one query for a list, then one more query per item (often from lazy loading in JPA/Hibernate).
- **Slow query log:** MySQL's log of statements slower than `long_query_time`.

## 2. How a query runs
> **In one line:** parse → rewrite → choose the cheapest plan using statistics → execute it row by row; `EXPLAIN` shows the third step.
>
> **Picture:** a cab ride: you give the address (SQL), the driver's app compares routes using traffic data (statistics), then the driver drives (executor). A wrong traffic report gives a bad route.

1. **Parse and check:** syntax, tables and columns exist, you have permission.
2. **Rewrite:** constant folding (`1 = 1` disappears), turning some subqueries into joins, removing a sort on a column that is fixed by `=` (the lab found SQLite does this, Section 12).
3. **Optimise:** for each table, which access path (scan, which index, which range); for joins, which order and method. The cost model uses estimated rows per step.
4. **Execute:** pull rows through the plan; filter, join, sort, group, limit; send them over the network.
- **Why plans change:** statistics change (a table grows, data skews), a new index appears, a parameter value is unusual (one customer with 2 million orders), or the server version changes the cost model. That is how "it was fast yesterday" happens.
- **Where the time goes:** usually **I/O and rows touched**, not CPU. The goal of tuning is to **touch fewer rows and pages**.

## 3. Indexes inside: B+trees, clustered and secondary
> **In one line:** an InnoDB table is a B+tree ordered by the primary key; every other index is a B+tree of (columns, primary key), so a non-covering secondary lookup costs two tree walks per row.
>
> **Picture:** a phone directory sorted by name (the clustered index) and a separate index at the back sorted by area code that only tells you the name to look up (a secondary index).

- **B+tree shape:** inner pages hold keys and child pointers; leaf pages hold the entries in order and are linked, so a range scan is "find the start, then walk right". Because each 16 KB page (InnoDB's default page size, from memory) holds hundreds of keys, the tree is **3–4 levels deep even for a billion rows** (lab Section 3).
- **Clustered (InnoDB):** the leaves *are* the rows. A primary-key lookup is one tree walk. Rows are physically near their neighbours by PK, so `WHERE id BETWEEN ...` is cheap. A random UUID primary key inserts all over the tree (page splits, a bigger, colder index); an auto-increment or time-ordered key appends at the right edge (from memory, a well-known InnoDB guideline).
- **Secondary:** leaves hold (indexed columns, primary key). `WHERE customer_id = 42` walks this tree, gets PKs, then walks the clustered tree for each row: **a lookup back to the table per row**. That is why the lab's Section 4 shows the index losing to a scan when it must fetch many rows.
- **Covering:** if the query needs only the indexed columns and the PK, the second walk disappears (MySQL `Using index`; SQLite `COVERING INDEX`; `sqllab.py` Section 3).
- **The cost of indexes:** every insert, update of an indexed column and delete must update each index; indexes take disk and buffer-pool memory. Five to eight indexes on a hot table is already a lot (a rule of thumb, not a law).
- **The rule of thumb about selectivity:** a secondary index helps when it keeps a **small fraction** of rows (often quoted as under 5–20%, depending on how much is cached; the lab's crude worst case puts the cross-over under 1% for 10 million rows because it assumes every lookup is a separate random read). Caching moves the line, so measure.

## 4. Reading MySQL EXPLAIN, column by column (from memory, not run on the box)
> **In one line:** look at `type` (how the table is accessed), `key` and `key_len` (which index and how much of it), `rows × filtered` (how many rows it expects), and `Extra` (the warning lights).
>
> **Picture:** a car dashboard: speed (`type`), which gear (`key`), fuel estimate (`rows`), warning lights (`Extra`).

An illustrative MySQL 8.0 output for the lab's first query **after** adding `idx_cust_status(customer_id, status)` (from memory, the format of MySQL's tabular `EXPLAIN`; the numbers are made up to show the shape, they were not measured):

```text
mysql> EXPLAIN SELECT id, amount_paise FROM orders WHERE customer_id = 42 AND status = 'PENDING';
+----+-------------+--------+------------+------+-----------------+-----------------+---------+-------------+------+----------+-------+
| id | select_type | table  | partitions | type | possible_keys   | key             | key_len | ref         | rows | filtered | Extra |
+----+-------------+--------+------------+------+-----------------+-----------------+---------+-------------+------+----------+-------+
|  1 | SIMPLE      | orders | NULL       | ref  | idx_cust_status | idx_cust_status | 87      | const,const |    5 |   100.00 | NULL  |
+----+-------------+--------+------------+------+-----------------+-----------------+---------+-------------+------+----------+-------+
```

| Column | What it means | What to look for |
|---|---|---|
| `id`, `select_type` | which SELECT in the statement (`SIMPLE`, `PRIMARY`, `SUBQUERY`, `DERIVED`, `UNION`) | `DEPENDENT SUBQUERY` = runs once per outer row |
| `table` | the table or alias of this step; one row per table in join order | the first row is the driving table |
| `type` | access type, best to worst: `system`, `const` (one row by PK/unique), `eq_ref` (one row per outer row, by PK/unique), `ref` (equality on a non-unique index), `range`, `index` (whole index scan), `ALL` (full table scan) | `ALL` on a big table; `index` = scanning the whole index |
| `possible_keys` / `key` | indexes considered / the one chosen | `key = NULL` with possible keys = the optimiser preferred a scan (stats? low selectivity?) |
| `key_len` | bytes of the index key used: tells **how many columns** of a composite index are used | shorter than expected = the prefix stopped early |
| `ref` | what is compared with the index (`const`, `db.c.id`, `func`) | `func` can mean a conversion |
| `rows` | estimated rows examined **for this step** | multiply along a join for total work |
| `filtered` | % of those rows left after the other conditions | low % = the index isn't selective for the full condition |
| `Extra` | `Using index` (covering), `Using where` (filter after reading), `Using index condition` (index condition pushdown: filter on index columns before fetching the row), `Using filesort`, `Using temporary`, `Using join buffer (hash join)`, `Using MRR`, `Select tables optimized away` | `Using filesort` + `Using temporary` on big inputs |

**`key_len` arithmetic** (from memory; utf8mb4): `INT` = 4, `BIGINT` = 8, `DATETIME` = 5, `DATE` = 3, `VARCHAR(n)` = 4n + 2; **add 1 if the column is nullable**. In the example, `customer_id INT NOT NULL` (4) + `status VARCHAR(20) NULL` (80 + 2 + 1 = 83) = **87**, so both columns are used; `key_len = 4` would mean only `customer_id`.

**Other forms (from memory):**
- `EXPLAIN FORMAT=TREE` (8.0.16+): the plan as an indented tree with cost and row estimates, like SQLite's.
- `EXPLAIN ANALYZE` (8.0.18+): **runs** the query and adds `actual time=first..last rows=N loops=L` per step. Compare estimated `rows` with actual `rows`: a big gap means bad statistics. Careful: it really runs the statement.
- `EXPLAIN FORMAT=JSON`: costs per step (`query_cost`, `read_cost`, `eval_cost`); `SHOW WARNINGS` after `EXPLAIN` shows the rewritten query.
- **Optimizer trace** (`SET optimizer_trace='enabled=on'`, then read `information_schema.OPTIMIZER_TRACE`): why a plan was chosen, with the cost of each alternative.

**SQLite ↔ MySQL, side by side** (SQLite real, MySQL from memory):

| SQLite `EXPLAIN QUERY PLAN` (real) | Roughly MySQL `EXPLAIN` |
|---|---|
| `SCAN t` | `type: ALL` |
| `SCAN t USING COVERING INDEX i` | `type: index`, `Extra: Using index` |
| `SEARCH t USING INDEX i (a=?)` | `type: ref`, `key: i` |
| `SEARCH t USING INDEX i (a=? AND b>?)` | `type: range`, `key_len` covers a and b |
| `SEARCH t USING COVERING INDEX i (...)` | ... plus `Extra: Using index` |
| `SEARCH t USING INTEGER PRIMARY KEY (rowid=?)` | `type: const` / `eq_ref` on `PRIMARY` |
| `USE TEMP B-TREE FOR ORDER BY` | `Extra: Using filesort` |
| `MULTI-INDEX OR` | `type: index_merge`, `Using union(...)` |
| `ANY(a) AND b=?` (skip-scan, after `ANALYZE`) | `Using index for skip scan` (8.0.13+) |

## 5. Composite indexes: the leftmost-prefix rule
> **In one line:** an index on `(a, b, c)` helps conditions on `a`, `a+b`, `a+b+c`, using equality columns first; the first **range** column is the last one used for the search, and `ORDER BY` is free only when the order column comes right after the equality columns.
>
> **Picture:** a phone book sorted by surname, then first name, then city: you can find "Kumar", or "Kumar Vignesh", but not "everyone named Vignesh" without reading the whole book.

**The rules, as the lab checked them on real SQLite** (Section 12; MySQL follows the same leftmost-prefix rule, from memory):
1. Walk the index columns left to right. A column with `=` (or `IN`) extends the search; **stop at the first column with no condition**.
2. A **range** column (`>`, `<`, `BETWEEN`, `LIKE 'abc%'`) is used, and then the walk **stops**: index `(a, b, c)` with `a = 3 AND b > 6 AND c = 1` searches on `a, b` only; `c` is checked row by row (MySQL can check it on the index entry first, `Using index condition`).
3. No condition on the first column → the index cannot be searched (SQLite may still **scan** it if it covers the query or gives the `ORDER BY`; after `ANALYZE` it may **skip-scan**, as `sqllab.py` Section 12 shows).
4. **`ORDER BY x` needs no sort** if the index is used and `x` comes right after the `=` columns (or is one of them). `IN` breaks the order (each value is a separate range), and a column fixed by `=` never needs sorting.
5. **Covering:** if every column the query touches is in the index (the primary key is always there), no lookups back to the table.

**Designing the column order (the "ESR" guideline, Equality → Sort → Range):**
- Columns tested with `=` first (the most selective first is a tie-breaker, not a rule: for equality the order among them doesn't change the rows touched).
- Then the `ORDER BY` column, so the index returns rows already sorted and `LIMIT` can stop early.
- Then the range column.
- Example: `WHERE customer_id = ? AND status = 'PAID' AND created_at >= ? ORDER BY created_at` → `(customer_id, status, created_at)`.
- `sqllab.py` Section 8: the "latest 5 orders of a customer" query needed a sort with `(customer_id, status)` (~480 steps) but none with `(customer_id, created_at)` (~30 steps), even for `DESC`: a B+tree can be walked in either direction.

**Edge cases:**
- **Redundant indexes:** `(a)` is redundant next to `(a, b)`. MySQL's `sys.schema_redundant_indexes` lists them (from memory).
- **Low-cardinality columns** (a `status` with 3 values) are poor alone but good as the second column after a selective one.
- **Mixed directions:** `ORDER BY a ASC, b DESC` needs an index declared `(a ASC, b DESC)` (MySQL 8.0 supports descending indexes, from memory).
- **Long strings:** MySQL prefix indexes (`INDEX (email(20))`) save space but can't cover the query or sort.

## 6. Sargable predicates: don't hide the column
> **In one line:** keep the indexed column bare on one side of the comparison; functions, arithmetic, type conversions and leading wildcards force a scan.
>
> **Picture:** asking the librarian for "books whose title, reversed, starts with K": the catalogue is sorted by the title, not by its reverse, so they must read every card.

All of these were run in `sqllab.py` (SQLite); the MySQL notes are from memory.
- **Function on the column:** `date(created_at) = '2026-03-05'` scanned the whole index (~400,000 steps); the range `created_at >= '2026-03-05' AND created_at < '2026-03-06'` searched it (~1,000 steps; Section 4). Same in MySQL with `DATE(created_at)`, `YEAR(...)`, `LOWER(email)`. MySQL 8.0.13+ supports **functional indexes** (`INDEX ((LOWER(email)))`) and indexes on **generated columns** when you can't change the query.
- **Arithmetic:** `customer_id + 0 = 42` scanned. Write `customer_id = 42 - 0` (move the arithmetic to the constant side).
- **Type conversion:** in SQLite, `pincode = 600042` (a number against a TEXT column) still used the index, because SQLite converts the number to text first (column affinity). **MySQL does the opposite** (from memory): comparing a `VARCHAR` column with a number converts **every row's value to a number**, so the index can't be used, and `'600042abc'` even matches `600042`. `sqllab.py` shows the cost of that per-row conversion with `CAST(pincode AS INTEGER) = 600042`: a full scan. **Always bind strings as strings** (`setString`, not `setLong`, for a VARCHAR column).
- **Charset/collation mismatch in joins** (MySQL, from memory): joining a `utf8mb3` column with a `utf8mb4` one, or two different collations, adds a conversion and can stop index use on the inner table.
- **`LIKE`:** `'INV-0123%'` (a prefix) can use an index; `'%0123'` can't. A real trap shown in Section 5 of the run: SQLite's `LIKE` ignores case while the index is case-sensitive, so even the prefix `LIKE` scanned, and the case-sensitive `GLOB 'INV-0123*'` searched. MySQL's equivalent trap is a collation mismatch (from memory). For "contains" searches use a full-text index or Elasticsearch ([Day 17](INDEX.md)).
- **`OR`:** `customer_id = 42 OR ref = 'INV-000123'` used both indexes (`MULTI-INDEX OR`; MySQL `index_merge`, from memory). If the optimiser won't, rewrite as `UNION ALL` of two indexed queries (with care for duplicates).
- **`!=`, `NOT IN`, `NOT LIKE`:** usually keep most rows, so a scan is right; it isn't the index's fault.
- **`IS NULL`:** can use an index in MySQL (`ref_or_null`, from memory). **`NOT IN (subquery)` with a NULL** in the subquery returns no rows at all: a correctness trap, use `NOT EXISTS`.

## 7. Joins
> **In one line:** most joins are nested loops, so the **inner** table needs an index on the join column; check the join order in `EXPLAIN` and make the join columns the same type.
>
> **Picture:** for each name on the guest list, look the person up in the phone book (fast) instead of reading the whole phone book for each guest (slow).

- `sqllab.py` Section 10: "orders of customer C42" did ~6,300 steps with an index on `orders.customer_id` (the plan: `SCAN c / SEARCH o USING INDEX`) and ~500,000 without it (the plan flipped to scanning all orders and looking customers up by primary key).
- **MySQL join methods (from memory):** nested loop with an index (`eq_ref`/`ref` on the inner table); **hash join** since 8.0.18 for equality joins without a usable index (`Using join buffer (hash join)`), replacing the older block nested loop. A hash join is fine for a report, but an OLTP query should have the index.
- **Join order:** the optimiser picks the driving table by estimated rows; `STRAIGHT_JOIN` or the `JOIN_ORDER` hint force it (use rarely, and with a comment).
- **Same types:** `orders.customer_id BIGINT` joined with `customers.id INT UNSIGNED` or a `VARCHAR` id causes conversions.
- **Every foreign key column needs an index** (InnoDB creates one for a declared foreign key if none exists, from memory).
- **Subqueries:** MySQL 8 turns many `IN (SELECT ...)` into semi-joins; check `EXPLAIN` for `DEPENDENT SUBQUERY` (runs per outer row) and rewrite as a join or `EXISTS` if you see it.

## 8. Sorting, grouping, counting and pagination
> **In one line:** let an index deliver rows in order so `LIMIT` can stop early; replace deep `OFFSET`s with keyset pagination; don't count millions of rows on every page view.
>
> **Picture:** finding page 5,000 of a book by counting pages from the start (`OFFSET`) vs opening at the bookmark (keyset).

- **`ORDER BY ... LIMIT`:** with the right index the database reads only `LIMIT` rows; without it, it reads **all** matching rows, sorts them, and keeps the top (MySQL: `Using filesort`, maybe a priority queue for small limits, from memory).
- **`OFFSET` is linear:** `LIMIT 20 OFFSET 90000` walked ~90,000 rows and threw them away (~180,000 steps); `WHERE id > 90000 ORDER BY id LIMIT 20` jumped there (~100 steps, `sqllab.py` Section 9). The lab's Section 5 gives the general numbers. Keyset with a non-unique sort column needs a tie-breaker: `WHERE (created_at, id) < (?, ?) ORDER BY created_at DESC, id DESC`. Its limits: no "jump to page 734", and the client must send the last key.
- **`GROUP BY`:** an index on the grouping columns avoids a temporary table (`Using temporary`).
- **`COUNT(*)`:** InnoDB has no stored row count (MVCC: each transaction may see a different count, from memory), so it walks the smallest index. For "total pages" on a big table, show an estimate, cache the count, or drop it ("load more").
- **`SELECT *`:** prevents covering indexes, transfers columns you don't use, and breaks when columns change. Select what you need.

## 9. Finding slow queries in MySQL (from memory, not run on the box)
> **In one line:** turn on the slow query log, rank statements by total time with `pt-query-digest` or `performance_schema`, `EXPLAIN ANALYZE` the top ones, fix, and measure again.
>
> **Picture:** a hospital triage desk: you treat the patients that cost the most total time, not the loudest one.

1. **Slow query log:** `slow_query_log = ON`, `long_query_time = 0.5` (seconds), optionally `log_queries_not_using_indexes`. On RDS/Aurora these are parameter-group settings ([Day 3](day-03-aws-essentials-for-backend-developers.md)).
2. **Rank:** `pt-query-digest slow.log` (Percona Toolkit) groups statements by fingerprint and sorts by **total** time (a 5 ms query run 2 million times a day beats a 10 s report). Or `performance_schema.events_statements_summary_by_digest`, and the `sys` schema views `sys.statements_with_full_table_scans`, `sys.statements_with_sorting`, `sys.schema_unused_indexes`.
3. **Right now:** `SHOW FULL PROCESSLIST` (or `performance_schema.processlist`); locks: `sys.innodb_lock_waits`. A query "slow" because it waits on a lock needs a transaction fix, not an index.
4. **Explain:** `EXPLAIN` / `EXPLAIN ANALYZE` the real statement with real parameter values (the plan for `status = 'FAILED'` can differ from `'PAID'`).
5. **Fix**, in order of preference: rewrite to be sargable → add or change an index (test with an **invisible index** first: `ALTER TABLE ... ALTER INDEX i INVISIBLE` hides it from the optimiser without dropping it) → refresh statistics (`ANALYZE TABLE`, **histograms** `ANALYZE TABLE t UPDATE HISTOGRAM ON col` for skewed non-indexed columns) → hints (`FORCE INDEX`, `/*+ INDEX(...) */`) as a last resort, because they freeze a plan that may become wrong.
6. **Ship safely:** adding an index to a big table uses online DDL (`ALGORITHM=INPLACE, LOCK=NONE`) or tools like gh-ost / pt-online-schema-change; run it off-peak and watch replica lag.
7. **Measure again** with the same tool; keep the before/after in the ticket.

## 10. The Java and Spring side
> **In one line:** most slow SQL in a Spring app comes from the ORM (N+1, `SELECT *`-style entity loads, count queries for pages, missing batch settings) rather than a hand-written query; log the SQL and count statements per request.
>
> **Picture:** a waiter who walks to the kitchen once per plate instead of carrying the whole order on one tray.

- **N+1:** `orderRepository.findAll()` then `order.getCustomer().getName()` in a loop issues 1 + N queries when the relation is lazy. Fixes: `JOIN FETCH` in JPQL, `@EntityGraph(attributePaths = "customer")`, or `hibernate.default_batch_fetch_size` (loads lazy relations with `IN (...)` batches). `sqllab.py` Section 11 shows that the database work for 100 single queries and one `IN` query is the same order of magnitude; **the real cost of N+1 is 100 network round trips** (on a real server roughly 0.2–1 ms each inside a data centre, from memory), plus connection-pool time.
- **See the SQL:** `spring.jpa.show-sql=true` (only locally), `logging.level.org.hibernate.SQL=DEBUG`, `hibernate.generate_statistics=true`, or a proxy such as datasource-proxy / p6spy that logs each statement with its time; in tests, assert the number of statements per request.
- **Pagination:** Spring Data's `Page<T>` runs an extra `COUNT` query; use `Slice<T>` or keyset (Spring Data's `ScrollPosition`/`Window` API in 3.1+, from memory) for big tables.
- **Projections:** an interface or DTO projection selects only the needed columns, which can make an index covering.
- **Batch writes:** `hibernate.jdbc.batch_size`, and for MySQL Connector/J `rewriteBatchedStatements=true` (from memory) so 1,000 inserts become a few multi-row statements; `IDENTITY` id generation disables Hibernate insert batching.
- **Prepared statements:** always bind parameters (`?`), never concatenate (SQL injection, [Day 18](INDEX.md)); bind the right Java type (Section 6).
- **Timeouts:** set a query timeout (`spring.jpa.properties.jakarta.persistence.query.timeout`, or `Statement.setQueryTimeout`) and the pool's connection timeout, so one slow query doesn't take every connection.

## 11. The real SQLite session

`sqllab.py` (Python standard library only; the database is in memory and disappears when the script ends):

```python
# REAL SQLite 3.46.1 (python3's sqlite3 module) on the box: the tuning moves from the lesson on a 100,000-row orders table.
# "work" = SQLite virtual-machine instructions executed (counted with a progress handler every 10 instructions), a repeatable
# stand-in for time: the same query on the same data always does the same work, unlike a stopwatch.
import sqlite3
db = sqlite3.connect(':memory:', cached_statements=0); steps = [0]   # no statement cache: a cached EXPLAIN showed a dropped index (see the note)
db.set_progress_handler(lambda: steps.__setitem__(0, steps[0] + 1) or 0, 10)
def plan(sql, args=()): return ' / '.join(r[3] for r in db.execute('EXPLAIN QUERY PLAN ' + sql, args))
def show(title, sql, args=()):
    steps[0] = 0; rows = db.execute(sql, args).fetchall(); w = steps[0] * 10
    print(f'{title}\n  SQL : {sql}\n  plan: {plan(sql, args)}\n  rows: {len(rows)}{"  first: " + str(rows[0]) if rows else ""}  work: ~{w:,} VM steps')
db.executescript('''
CREATE TABLE customers(id INTEGER PRIMARY KEY, name TEXT, city TEXT);
CREATE TABLE orders(id INTEGER PRIMARY KEY, customer_id INT, status TEXT, created_at TEXT, amount_paise INT, ref TEXT, pincode TEXT);''')
x = 7
def rnd(n):
    global x; x = (x * 1103515245 + 12345) % 2147483648; return (x >> 16) % n
db.executemany('INSERT INTO customers VALUES (?,?,?)', [(i, f'C{i}', ['Chennai', 'Mumbai', 'Pune', 'Delhi'][rnd(4)]) for i in range(1, 2001)])
st = ['PAID'] * 85 + ['PENDING'] * 10 + ['FAILED'] * 5
db.executemany('INSERT INTO orders VALUES (?,?,?,?,?,?,?)', [(i, 1 + rnd(2000), st[rnd(100)], f'2026-{1 + rnd(12):02d}-{1 + rnd(28):02d} {rnd(24):02d}:{rnd(60):02d}',
               100 * (1 + rnd(5000)), f'INV-{i:06d}', f'600{rnd(120):03d}') for i in range(1, 100001)])
print('== 1. No index: a full table scan ==')
show('one customer\'s pending orders', "SELECT id, amount_paise FROM orders WHERE customer_id = ? AND status = 'PENDING'", (42,))
print('\n== 2. Add a composite index (equality columns first) ==')
db.execute('CREATE INDEX idx_cust_status ON orders(customer_id, status)')
show('same query', "SELECT id, amount_paise FROM orders WHERE customer_id = ? AND status = 'PENDING'", (42,))
show('leftmost prefix: customer only (still uses the index)', 'SELECT id FROM orders WHERE customer_id = ?', (42,))
show('second column alone (cannot use it: no leftmost column)', "SELECT count(*) FROM orders WHERE status = 'FAILED'")
print('\n== 3. Covering index: everything needed is in the index ==')
show('id and status only', 'SELECT id, status FROM orders WHERE customer_id = ?', (42,))
print('\n== 4. Sargable or not: a function on the column hides it from the index ==')
db.execute('CREATE INDEX idx_created ON orders(created_at)')
show('date() on the column', "SELECT count(*) FROM orders WHERE date(created_at) = '2026-03-05'")
show('the same as a range', "SELECT count(*) FROM orders WHERE created_at >= '2026-03-05' AND created_at < '2026-03-06'")
show('arithmetic on the column', 'SELECT count(*) FROM orders WHERE customer_id + 0 = ?', (42,))
print('\n== 5. LIKE: prefix vs leading wildcard, and the collation trap ==')
db.execute('CREATE INDEX idx_ref ON orders(ref)')
show("LIKE 'INV-0123%' (SQLite's LIKE ignores case, the index is case-sensitive)", "SELECT count(*) FROM orders WHERE ref LIKE 'INV-0123%'")
show("GLOB 'INV-0123*' (case-sensitive like the index)", "SELECT count(*) FROM orders WHERE ref GLOB 'INV-0123*'")
show("LIKE '%0123' (leading wildcard)", "SELECT count(*) FROM orders WHERE ref LIKE '%0123'")
print('\n== 6. Comparing a TEXT column with a number (pincode is TEXT) ==')
db.execute('CREATE INDEX idx_pin ON orders(pincode)')
show('pincode = 600042 (a number)', 'SELECT count(*) FROM orders WHERE pincode = 600042')
show("pincode = '600042' (a string)", "SELECT count(*) FROM orders WHERE pincode = '600042'")
show('CAST(pincode AS INTEGER) = 600042 (what MySQL does to every row, from memory)', 'SELECT count(*) FROM orders WHERE CAST(pincode AS INTEGER) = 600042')
print('\n== 7. OR across two indexed columns ==')
show('customer OR ref', "SELECT count(*) FROM orders WHERE customer_id = 42 OR ref = 'INV-000123'")
print('\n== 8. ORDER BY ... LIMIT: let the index do the sorting ==')
show('latest 5 for a customer, index (customer_id, status)', 'SELECT id, created_at FROM orders WHERE customer_id = ? ORDER BY created_at DESC LIMIT 5', (42,))
db.execute('CREATE INDEX idx_cust_created ON orders(customer_id, created_at)')
show('same, with index (customer_id, created_at)', 'SELECT id, created_at FROM orders WHERE customer_id = ? ORDER BY created_at DESC LIMIT 5', (42,))
print('\n== 9. Pagination: OFFSET walks and throws away; keyset jumps ==')
show('OFFSET 90,000', 'SELECT id, amount_paise FROM orders ORDER BY id LIMIT 20 OFFSET 90000')
show('keyset after id 90,000', 'SELECT id, amount_paise FROM orders WHERE id > ? ORDER BY id LIMIT 20', (90000,))
print('\n== 10. Joins: the inner table needs an index on the join column ==')
J = "SELECT count(*), sum(o.amount_paise) FROM customers c JOIN orders o ON o.customer_id = c.id WHERE c.name = 'C42'"
show('one customer by name, orders indexed by customer_id', J)
for i in ('idx_cust_status', 'idx_cust_created'): db.execute(f'DROP INDEX {i}')
show('same join, no index on orders.customer_id', J)
db.execute('CREATE INDEX idx_cust_status ON orders(customer_id, status)')
print('\n== 11. N+1 vs one batched query (what JPA lazy loading does) ==')
ids = list(range(1, 101)); steps[0] = 0
for i in ids: db.execute('SELECT count(*) FROM orders WHERE customer_id = ?', (i,)).fetchall()
print(f'  100 single queries: ~{steps[0] * 10:,} VM steps (+ 100 network round trips on a real server)')
q = f"SELECT customer_id, count(*) FROM orders WHERE customer_id IN ({','.join('?' * 100)}) GROUP BY customer_id"; steps[0] = 0
r = db.execute(q, ids).fetchall(); print(f'  1 IN query: {len(r)} groups, ~{steps[0] * 10:,} VM steps (1 round trip); plan: {plan(q, ids)}')
print('\n== 12. Statistics: ANALYZE fills sqlite_stat1 (MySQL: ANALYZE TABLE / innodb_stats) ==')
db.execute('ANALYZE'); [print('  ', r) for r in db.execute("SELECT tbl, idx, stat FROM sqlite_stat1 WHERE tbl = 'orders' ORDER BY idx")]
show('after ANALYZE: status alone', "SELECT count(*) FROM orders WHERE status = 'FAILED'")
```

Real output (SQLite 3.46.1, 9 Dec 2026):

```text
== 1. No index: a full table scan ==
one customer's pending orders
  SQL : SELECT id, amount_paise FROM orders WHERE customer_id = ? AND status = 'PENDING'
  plan: SCAN orders
  rows: 8  first: (7737, 69000)  work: ~300,130 VM steps

== 2. Add a composite index (equality columns first) ==
same query
  SQL : SELECT id, amount_paise FROM orders WHERE customer_id = ? AND status = 'PENDING'
  plan: SEARCH orders USING INDEX idx_cust_status (customer_id=? AND status=?)
  rows: 8  first: (7737, 69000)  work: ~50 VM steps
leftmost prefix: customer only (still uses the index)
  SQL : SELECT id FROM orders WHERE customer_id = ?
  plan: SEARCH orders USING COVERING INDEX idx_cust_status (customer_id=?)
  rows: 49  first: (37488,)  work: ~200 VM steps
second column alone (cannot use it: no leftmost column)
  SQL : SELECT count(*) FROM orders WHERE status = 'FAILED'
  plan: SCAN orders USING COVERING INDEX idx_cust_status
  rows: 1  first: (5019,)  work: ~305,030 VM steps

== 3. Covering index: everything needed is in the index ==
id and status only
  SQL : SELECT id, status FROM orders WHERE customer_id = ?
  plan: SEARCH orders USING COVERING INDEX idx_cust_status (customer_id=?)
  rows: 49  first: (37488, 'FAILED')  work: ~250 VM steps

== 4. Sargable or not: a function on the column hides it from the index ==
date() on the column
  SQL : SELECT count(*) FROM orders WHERE date(created_at) = '2026-03-05'
  plan: SCAN orders USING COVERING INDEX idx_created
  rows: 1  first: (324,)  work: ~400,330 VM steps
the same as a range
  SQL : SELECT count(*) FROM orders WHERE created_at >= '2026-03-05' AND created_at < '2026-03-06'
  plan: SEARCH orders USING COVERING INDEX idx_created (created_at>? AND created_at<?)
  rows: 1  first: (324,)  work: ~980 VM steps
arithmetic on the column
  SQL : SELECT count(*) FROM orders WHERE customer_id + 0 = ?
  plan: SCAN orders USING COVERING INDEX idx_cust_status
  rows: 1  first: (49,)  work: ~400,060 VM steps

== 5. LIKE: prefix vs leading wildcard, and the collation trap ==
LIKE 'INV-0123%' (SQLite's LIKE ignores case, the index is case-sensitive)
  SQL : SELECT count(*) FROM orders WHERE ref LIKE 'INV-0123%'
  plan: SCAN orders USING COVERING INDEX idx_ref
  rows: 1  first: (100,)  work: ~400,110 VM steps
GLOB 'INV-0123*' (case-sensitive like the index)
  SQL : SELECT count(*) FROM orders WHERE ref GLOB 'INV-0123*'
  plan: SEARCH orders USING COVERING INDEX idx_ref (ref>? AND ref<?)
  rows: 1  first: (100,)  work: ~310 VM steps
LIKE '%0123' (leading wildcard)
  SQL : SELECT count(*) FROM orders WHERE ref LIKE '%0123'
  plan: SCAN orders USING COVERING INDEX idx_ref
  rows: 1  first: (10,)  work: ~400,020 VM steps

== 6. Comparing a TEXT column with a number (pincode is TEXT) ==
pincode = 600042 (a number)
  SQL : SELECT count(*) FROM orders WHERE pincode = 600042
  plan: SEARCH orders USING COVERING INDEX idx_pin (pincode=?)
  rows: 1  first: (818,)  work: ~2,460 VM steps
pincode = '600042' (a string)
  SQL : SELECT count(*) FROM orders WHERE pincode = '600042'
  plan: SEARCH orders USING COVERING INDEX idx_pin (pincode=?)
  rows: 1  first: (818,)  work: ~2,460 VM steps
CAST(pincode AS INTEGER) = 600042 (what MySQL does to every row, from memory)
  SQL : SELECT count(*) FROM orders WHERE CAST(pincode AS INTEGER) = 600042
  plan: SCAN orders USING COVERING INDEX idx_pin
  rows: 1  first: (818,)  work: ~400,820 VM steps

== 7. OR across two indexed columns ==
customer OR ref
  SQL : SELECT count(*) FROM orders WHERE customer_id = 42 OR ref = 'INV-000123'
  plan: MULTI-INDEX OR / INDEX 1 / SEARCH orders USING INDEX idx_cust_status (customer_id=?) / INDEX 2 / SEARCH orders USING INDEX idx_ref (ref=?)
  rows: 1  first: (50,)  work: ~410 VM steps

== 8. ORDER BY ... LIMIT: let the index do the sorting ==
latest 5 for a customer, index (customer_id, status)
  SQL : SELECT id, created_at FROM orders WHERE customer_id = ? ORDER BY created_at DESC LIMIT 5
  plan: SEARCH orders USING INDEX idx_cust_status (customer_id=?) / USE TEMP B-TREE FOR ORDER BY
  rows: 5  first: (44052, '2026-12-22 22:46')  work: ~480 VM steps
same, with index (customer_id, created_at)
  SQL : SELECT id, created_at FROM orders WHERE customer_id = ? ORDER BY created_at DESC LIMIT 5
  plan: SEARCH orders USING COVERING INDEX idx_cust_created (customer_id=?)
  rows: 5  first: (44052, '2026-12-22 22:46')  work: ~30 VM steps

== 9. Pagination: OFFSET walks and throws away; keyset jumps ==
OFFSET 90,000
  SQL : SELECT id, amount_paise FROM orders ORDER BY id LIMIT 20 OFFSET 90000
  plan: SCAN orders
  rows: 20  first: (90001, 440800)  work: ~180,130 VM steps
keyset after id 90,000
  SQL : SELECT id, amount_paise FROM orders WHERE id > ? ORDER BY id LIMIT 20
  plan: SEARCH orders USING INTEGER PRIMARY KEY (rowid>?)
  rows: 20  first: (90001, 440800)  work: ~100 VM steps

== 10. Joins: the inner table needs an index on the join column ==
one customer by name, orders indexed by customer_id
  SQL : SELECT count(*), sum(o.amount_paise) FROM customers c JOIN orders o ON o.customer_id = c.id WHERE c.name = 'C42'
  plan: SCAN c / SEARCH o USING INDEX idx_cust_created (customer_id=?)
  rows: 1  first: (49, 13471100)  work: ~6,310 VM steps
same join, no index on orders.customer_id
  SQL : SELECT count(*), sum(o.amount_paise) FROM customers c JOIN orders o ON o.customer_id = c.id WHERE c.name = 'C42'
  plan: SCAN o / SEARCH c USING INTEGER PRIMARY KEY (rowid=?)
  rows: 1  first: (49, 13471100)  work: ~500,160 VM steps

== 11. N+1 vs one batched query (what JPA lazy loading does) ==
  100 single queries: ~16,270 VM steps (+ 100 network round trips on a real server)
  1 IN query: 100 groups, ~43,250 VM steps (1 round trip); plan: SEARCH orders USING COVERING INDEX idx_cust_status (customer_id=?)

== 12. Statistics: ANALYZE fills sqlite_stat1 (MySQL: ANALYZE TABLE / innodb_stats) ==
   ('orders', 'idx_created', '100000 2')
   ('orders', 'idx_cust_status', '100000 50 18')
   ('orders', 'idx_pin', '100000 834')
   ('orders', 'idx_ref', '100000 1')
after ANALYZE: status alone
  SQL : SELECT count(*) FROM orders WHERE status = 'FAILED'
  plan: SEARCH orders USING COVERING INDEX idx_cust_status (ANY(customer_id) AND status=?)
  rows: 1  first: (5019,)  work: ~29,060 VM steps
```

**What it shows, section by section:**
- **1–2:** a full scan did ~300,000 steps; the composite index found the same 8 rows in ~50. The prefix `customer_id` alone still used the index; `status` alone could not (it scanned the whole index because the index happened to cover the count).
- **3:** `id, status` came from the index alone (`COVERING`).
- **4:** a function or arithmetic on the column → scan (~400,000 steps); the equivalent range → search (~1,000 steps), about 400 times less work.
- **5:** the `LIKE`/collation trap and the leading wildcard.
- **6:** SQLite's type affinity rescued `pincode = 600042`; MySQL would not (Section 6), as the explicit `CAST` scan shows.
- **7:** `OR` across two indexed columns used both.
- **8:** the right index removed the sort (~480 → ~30 steps).
- **9:** `OFFSET 90000` vs keyset: about 1,800 times less work.
- **10:** a join without an index on the join column did about 80 times more work.
- **11:** N+1 vs `IN`: the one `IN` query with `GROUP BY` actually did more VM work here (~43,000 vs ~16,000 steps), the same order of magnitude; what N+1 really costs is 100 round trips.
- **12:** after `ANALYZE`, SQLite knew `customer_id` has few rows per value (`100000 50 ...`: about 50 rows per customer) and chose a **skip-scan** for `status` alone (`ANY(customer_id) AND status=?`), cutting the work about 10 times. Statistics change plans.

## 12. The lab: an index chooser and executor in Java

```java
import java.io.*; import java.util.*;
// Dev Essentials Day 10 lab: how an index is chosen and used, in one file with no libraries.
// Table t(id INTEGER PRIMARY KEY, a, b, c, d, e) and ONE composite index i on 1-3 of its columns.
// A query line is "indexCols|selectCols|predicates|orderCol", e.g. "a,b,c|*|a= b>|c" means
//   CREATE INDEX i ON t(a,b,c);  SELECT * FROM t WHERE a=? AND b>? ORDER BY c
// Predicate ops (written right after the one-letter column): "=" , "IN" (two values), ">" , "<" (a column may have both > and <). "-" = none.
// Modes: (no args) the demo; "plan" reads query lines from stdin and prints the predicted plan;
//        "exec" reads "query#v1,v2,..." lines (one value per predicate, two for in) and runs it over the 2,000-row table.
public class ExplainLab {
    record Q(List<String> idx, Set<String> sel, boolean star, Map<String, List<String>> preds, String order) {}
    static Q parse(String line) {
        String[] f = line.split("\\|", -1);
        List<String> idx = List.of(f[0].split(","));
        boolean star = f[1].equals("*"); Set<String> sel = new LinkedHashSet<>(star ? List.of() : List.of(f[1].split(",")));
        Map<String, List<String>> preds = new LinkedHashMap<>();
        if (!f[2].equals("-")) for (String p : f[2].split(" ")) {
            int k = 1; preds.computeIfAbsent(p.substring(0, k), x -> new ArrayList<>()).add(p.substring(k));
        }
        return new Q(idx, sel, star, preds, f[3].equals("-") ? null : f[3]);
    }
    // ---- the planner model: what SQLite's EXPLAIN QUERY PLAN prints for one index (rules checked against real SQLite) ----
    static String plan(Q q) {
        int eqCount = 0, used = 0; List<String> parts = new ArrayList<>(); boolean stillEqual = true;
        for (String col : q.idx()) {                                  // the leftmost-prefix rule
            List<String> ops = q.preds().get(col);
            if (ops == null) break;
            if (ops.contains("=") || ops.contains("IN")) {            // equality (IN counts as equality for the search)
                parts.add(col + "=?"); used++;
                if (ops.contains("=") && stillEqual) eqCount++; else stillEqual = false;
                continue;
            }
            if (ops.contains(">")) parts.add(col + ">?");             // the first range column is used, then the walk stops
            if (ops.contains("<")) parts.add(col + "<?");
            used++; stillEqual = false; break;
        }
        Set<String> need = new HashSet<>(q.sel()); need.addAll(q.preds().keySet()); if (q.order() != null) need.add(q.order());
        need.remove("id");                                            // the rowid is stored in every index entry
        boolean covering = !q.star() && q.idx().containsAll(need);
        int pos = q.order() == null ? -1 : q.idx().indexOf(q.order());
        boolean sortedByIndex = pos >= 0 && pos <= eqCount;           // order column comes right after (or inside) the = prefix
        String access;
        if (used > 0) access = "SEARCH t USING " + (covering ? "COVERING " : "") + "INDEX i (" + String.join(" AND ", parts) + ")";
        else if (covering) access = "SCAN t USING COVERING INDEX i";
        else if (pos == 0) access = "SCAN t USING INDEX i";           // walk the index just to avoid the sort
        else access = "SCAN t";
        boolean indexOrder = !access.equals("SCAN t");
        boolean sort = q.order() != null && !constantOrder(q) && !(indexOrder && sortedByIndex);   // ORDER BY a column fixed by "=" is a no-op
        return sort ? access + " / USE TEMP B-TREE FOR ORDER BY" : access;
    }
    static boolean constantOrder(Q q) { return q.order() != null && q.preds().getOrDefault(q.order(), List.of()).contains("="); }
    // ---- executing with the index: binary search to the first matching entry, walk while the prefix still matches ----
    static final int N = 2000; static final int[][] T = new int[N][6];      // T[r] = {id, a, b, c, d, e}
    static { long x = 42; for (int r = 0; r < N; r++) { T[r][0] = r + 1; for (int c = 1; c < 6; c++) { x = (x * 1103515245L + 12345) % 2147483648L; T[r][c] = (int) ((x >> 16) % 10); } } }
    static int col(String c) { return c.equals("id") ? 0 : c.charAt(0) - 'a' + 1; }
    static String exec(String line) {
        String[] h = line.split("#"); Q q = parse(h[0]); String[] vs = h[1].split(",");
        Map<String, int[]> lo = new HashMap<>(), hi = new HashMap<>(); Map<String, Set<Integer>> in = new HashMap<>(); int v = 0;
        for (var e : q.preds().entrySet()) for (String op : e.getValue()) {        // each predicate as an allowed interval [lo, hi] (or a set for IN)
            lo.putIfAbsent(e.getKey(), new int[]{Integer.MIN_VALUE}); hi.putIfAbsent(e.getKey(), new int[]{Integer.MAX_VALUE});
            switch (op) {
                case "=" -> { int k = Integer.parseInt(vs[v++]); lo.get(e.getKey())[0] = Math.max(lo.get(e.getKey())[0], k); hi.get(e.getKey())[0] = Math.min(hi.get(e.getKey())[0], k); }
                case ">" -> lo.get(e.getKey())[0] = Math.max(lo.get(e.getKey())[0], Integer.parseInt(vs[v++]) + 1);
                case "<" -> hi.get(e.getKey())[0] = Math.min(hi.get(e.getKey())[0], Integer.parseInt(vs[v++]) - 1);
                case "IN" -> in.put(e.getKey(), new HashSet<>(List.of(Integer.parseInt(vs[v++]), Integer.parseInt(vs[v++]))));
                default -> throw new IllegalArgumentException("unknown op " + op);
            }
        }
        java.util.function.IntPredicate match = r -> { for (String c : q.preds().keySet()) { int x = T[r][col(c)];
            if (x < lo.get(c)[0] || x > hi.get(c)[0] || (in.containsKey(c) && !in.get(c).contains(x))) return false; } return true; };
        // the index: row numbers sorted by (index columns..., id), like a B+tree's leaf level
        Integer[] ix = new Integer[N]; for (int r = 0; r < N; r++) ix[r] = r;
        Comparator<Integer> cmp = Comparator.comparingInt(r -> 0); for (String c : q.idx()) { int k = col(c); cmp = cmp.thenComparingInt(r -> T[r][k]); }
        Arrays.sort(ix, cmp.thenComparingInt(r -> T[r][0]));
        // the usable prefix: '=' columns (one key each), then at most one range column; IN expands into one search per value
        List<int[]> keysLo = new ArrayList<>(List.of(new int[0])), keysHi = new ArrayList<>(List.of(new int[0]));
        for (String c : q.idx()) {
            if (!q.preds().containsKey(c)) break;
            List<int[]> nl = new ArrayList<>(), nh = new ArrayList<>();
            List<Integer> vals = in.containsKey(c) ? new ArrayList<>(new TreeSet<>(in.get(c))) : null;
            boolean range = !q.preds().get(c).contains("=") && vals == null;     // a > or < column: use it, then stop (like the plan)
            for (int s = 0; s < keysLo.size(); s++) {
                if (vals != null) for (int val : vals) { nl.add(append(keysLo.get(s), val)); nh.add(append(keysHi.get(s), val)); }
                else { nl.add(append(keysLo.get(s), lo.get(c)[0])); nh.add(append(keysHi.get(s), hi.get(c)[0])); }
            }
            keysLo = nl; keysHi = nh; if (range) break;
        }
        int examined = 0, count = 0; long sum = 0; int prefix = keysLo.get(0).length;
        if (prefix == 0) { for (int r = 0; r < N; r++) { examined++; if (match.test(r)) { count++; sum += T[r][0]; } } }
        else for (int s = 0; s < keysLo.size(); s++) {
            int[] kl = keysLo.get(s), kh = keysHi.get(s);
            if (compare(kl, kh) > 0) continue;                                   // an empty interval (e.g. a>5 AND a<3)
            int p = lowerBound(ix, q.idx(), kl);                                 // O(log n) to find the first entry >= kl
            for (; p < N && compareRow(ix[p], q.idx(), kh) <= 0; p++) {          // walk the leaf level while within kh
                examined++; int r = ix[p]; if (match.test(r)) { count++; sum += T[r][0]; }
            }
        }
        return "rows " + count + " sumId " + sum + " examined " + examined;
    }
    static int[] append(int[] a, int v) { int[] b = Arrays.copyOf(a, a.length + 1); b[a.length] = v; return b; }
    static int compare(int[] x, int[] y) { for (int i = 0; i < x.length; i++) if (x[i] != y[i]) return Integer.compare(x[i], y[i]); return 0; }
    static int compareRow(int r, List<String> idx, int[] key) {               // compares only the first key.length index columns
        for (int i = 0; i < key.length; i++) { int x = T[r][col(idx.get(i))]; if (x != key[i]) return Integer.compare(x, key[i]); } return 0; }
    static int lowerBound(Integer[] ix, List<String> idx, int[] key) {
        int lo = 0, hi = N; while (lo < hi) { int m = (lo + hi) >>> 1; if (compareRow(ix[m], idx, key) < 0) lo = m + 1; else hi = m; } return lo; }
    // ---- B+tree arithmetic ----
    // leaf pages hold perLeaf entries; each level above holds up to fanout child pointers per page; returns the levels = pages read per lookup
    static int height(long rows, int perLeaf, int fanout) { long pages = (rows + perLeaf - 1) / perLeaf; int h = 1; while (pages > 1) { pages = (pages + fanout - 1) / fanout; h++; } return h; }
    public static void main(String[] args) throws IOException {
        if (args.length > 0) {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in)); StringBuilder sb = new StringBuilder(); String l;
            while ((l = r.readLine()) != null) sb.append(args[0].equals("plan") ? plan(parse(l)) : exec(l)).append('\n');
            System.out.print(sb); return;
        }
        System.out.println("== 1. The planner model (index i on the listed columns) ==");
        String[] demo = {"a,b,c|*|a= b>|-", "a,b,c|a,b|a= c=|-", "a,b,c|*|b=|-", "a,b,c|*|a=|b", "a,b,c|*|a=|c", "a,b,c|*|a> b=|-",
            "a,b,c|id|a= bIN|-", "a,b,c|*|-|a", "a,b,c|a|-|b", "a,b,c|*|aIN|b", "a,b,c|*|a= b> b<|b", "b,a|a,b|a= b=|-", "c|*|c= d=|e"};
        for (String d : demo) System.out.printf("%-20s -> %s%n", d, plan(parse(d)));
        System.out.println("\n== 2. Running queries with the index vs a full scan (2,000 rows, values 0-9) ==");
        String[] ex = {"a,b,c|*|a= b=|-#3,7", "a,b,c|*|a= c=|-#3,7", "a,b,c|*|b= c=|-#3,7", "a,b,c|*|a= b>|-#3,6", "a,b,c|*|aIN b=|-#1,2,5", "a|*|a> a<|-#2,6", "a|*|a> a<|-#6,2"};
        for (String e : ex) System.out.printf("%-24s -> %s%n", e, exec(e));
        System.out.println("\n== 3. B+tree depth: pages read to find one row (assumed: 16 KB pages, 50 rows per clustered leaf, 600 entries per secondary leaf, 1,200 pointers per inner page) ==");
        for (long rows : new long[]{1_000, 1_000_000, 10_000_000, 1_000_000_000L}) {
            int pk = height(rows, 50, 1200), sec = height(rows, 600, 1200);
            System.out.printf("%,15d rows: PK lookup %d pages; secondary index %d + PK %d = %d pages per row; full scan ~%,d leaf pages%n",
                rows, pk, sec, pk, sec + pk, (rows + 49) / 50);
        }
        System.out.println("\n== 4. When an index stops paying: a secondary index fetching k of 10,000,000 rows ==");
        int sec = height(10_000_000, 600, 1200), pk = height(10_000_000, 50, 1200); long scan = 10_000_000 / 50;
        for (long k : new long[]{10, 1_000, 100_000, 1_000_000, 5_000_000}) {
            long viaIdx = sec + k * pk;   // worst case: every row's page is a separate random read
            System.out.printf("k=%,10d (%5.2f%%): index ~%,12d page reads (random) vs scan %,d (sequential) -> %s%n", k, k * 100.0 / 10_000_000, viaIdx, scan, viaIdx < scan ? "index" : "scan");
        }
        System.out.println("\n== 5. OFFSET vs keyset pagination: index entries read to show 20 rows ==");
        for (int page : new int[]{1, 100, 5_000, 50_000}) { long offset = (long) (page - 1) * 20;
            System.out.printf("page %,6d: LIMIT 20 OFFSET %,9d reads %,9d entries; WHERE id > :lastId LIMIT 20 reads %d (+%d pages to descend)%n", page, offset, offset + 20, 20, height(1_000_000, 600, 1200) - 1); }
    }
}
```

Real output (JDK 21):

```text
== 1. The planner model (index i on the listed columns) ==
a,b,c|*|a= b>|-      -> SEARCH t USING INDEX i (a=? AND b>?)
a,b,c|a,b|a= c=|-    -> SEARCH t USING COVERING INDEX i (a=?)
a,b,c|*|b=|-         -> SCAN t
a,b,c|*|a=|b         -> SEARCH t USING INDEX i (a=?)
a,b,c|*|a=|c         -> SEARCH t USING INDEX i (a=?) / USE TEMP B-TREE FOR ORDER BY
a,b,c|*|a> b=|-      -> SEARCH t USING INDEX i (a>?)
a,b,c|id|a= bIN|-    -> SEARCH t USING COVERING INDEX i (a=? AND b=?)
a,b,c|*|-|a          -> SCAN t USING INDEX i
a,b,c|a|-|b          -> SCAN t USING COVERING INDEX i / USE TEMP B-TREE FOR ORDER BY
a,b,c|*|aIN|b        -> SEARCH t USING INDEX i (a=?) / USE TEMP B-TREE FOR ORDER BY
a,b,c|*|a= b> b<|b   -> SEARCH t USING INDEX i (a=? AND b>? AND b<?)
b,a|a,b|a= b=|-      -> SEARCH t USING COVERING INDEX i (b=? AND a=?)
c|*|c= d=|e          -> SEARCH t USING INDEX i (c=?) / USE TEMP B-TREE FOR ORDER BY

== 2. Running queries with the index vs a full scan (2,000 rows, values 0-9) ==
a,b,c|*|a= b=|-#3,7      -> rows 20 sumId 21834 examined 20
a,b,c|*|a= c=|-#3,7      -> rows 18 sumId 20644 examined 195
a,b,c|*|b= c=|-#3,7      -> rows 25 sumId 19082 examined 2000
a,b,c|*|a= b>|-#3,6      -> rows 60 sumId 60886 examined 60
a,b,c|*|aIN b=|-#1,2,5   -> rows 32 sumId 27578 examined 32
a|*|a> a<|-#2,6          -> rows 625 sumId 606753 examined 625
a|*|a> a<|-#6,2          -> rows 0 sumId 0 examined 0

== 3. B+tree depth: pages read to find one row (assumed: 16 KB pages, 50 rows per clustered leaf, 600 entries per secondary leaf, 1,200 pointers per inner page) ==
          1,000 rows: PK lookup 2 pages; secondary index 2 + PK 2 = 4 pages per row; full scan ~20 leaf pages
      1,000,000 rows: PK lookup 3 pages; secondary index 3 + PK 3 = 6 pages per row; full scan ~20,000 leaf pages
     10,000,000 rows: PK lookup 3 pages; secondary index 3 + PK 3 = 6 pages per row; full scan ~200,000 leaf pages
  1,000,000,000 rows: PK lookup 4 pages; secondary index 4 + PK 4 = 8 pages per row; full scan ~20,000,000 leaf pages

== 4. When an index stops paying: a secondary index fetching k of 10,000,000 rows ==
k=        10 ( 0.00%): index ~          33 page reads (random) vs scan 200,000 (sequential) -> index
k=     1,000 ( 0.01%): index ~       3,003 page reads (random) vs scan 200,000 (sequential) -> index
k=   100,000 ( 1.00%): index ~     300,003 page reads (random) vs scan 200,000 (sequential) -> scan
k= 1,000,000 (10.00%): index ~   3,000,003 page reads (random) vs scan 200,000 (sequential) -> scan
k= 5,000,000 (50.00%): index ~  15,000,003 page reads (random) vs scan 200,000 (sequential) -> scan

== 5. OFFSET vs keyset pagination: index entries read to show 20 rows ==
page      1: LIMIT 20 OFFSET         0 reads        20 entries; WHERE id > :lastId LIMIT 20 reads 20 (+2 pages to descend)
page    100: LIMIT 20 OFFSET     1,980 reads     2,000 entries; WHERE id > :lastId LIMIT 20 reads 20 (+2 pages to descend)
page  5,000: LIMIT 20 OFFSET    99,980 reads   100,000 entries; WHERE id > :lastId LIMIT 20 reads 20 (+2 pages to descend)
page 50,000: LIMIT 20 OFFSET   999,980 reads 1,000,000 entries; WHERE id > :lastId LIMIT 20 reads 20 (+2 pages to descend)
```

**Reading the output:**
- **Section 1:** the leftmost-prefix rules of Section 5, one line each. `a,b,c|*|a> b=` searches on `a` only (the range stopped it). `b,a|a,b|a= b=`: the order of conditions in the WHERE doesn't matter, the order of **index** columns does. `c|*|c= d=|e` searches on `c` and sorts for `e`.
- **Section 2:** the same index `(a, b, c)` examined 20 entries for `a = 3 AND b = 7`, 195 for `a = 3 AND c = 7` (all of `a = 3`, then filtered), and all 2,000 rows for `b = 3 AND c = 7`. The impossible range `a > 6 AND a < 2` examined nothing.
- **Section 3:** depth 3–4 even at a billion rows (with the stated assumptions); a non-covering secondary lookup costs about twice a PK lookup per row.
- **Section 4:** fetching 1% of 10 million rows through a secondary index (worst case, every row a random read) costs more page reads than scanning everything sequentially. Real systems cache the upper levels and many leaves, so the cross-over is usually higher, but the shape is why the optimiser sometimes ignores your index.
- **Section 5:** `OFFSET` grows with the page number; keyset doesn't.

**Java inside: `Arrays.sort(Object[], Comparator)` and the binary search.** The lab builds the index by sorting row numbers with a `Comparator` chain (`comparingInt(...).thenComparingInt(...)`). For object arrays, `Arrays.sort` is **TimSort** (from the JDK sources): it finds already-sorted runs, extends short ones with binary insertion sort (runs of at least 32 elements), and merges runs with "galloping". It is **stable** (equal keys keep their order), **O(n log n)** time worst case, O(n) on already-sorted input, and up to **n/2 extra references** of space. Each `thenComparingInt` wraps the previous comparator: compare by the first key, and only if equal, by the next, which is exactly a composite index's order. A simple equivalent with the same result (stable, O(n log n) time, O(n) extra space):

```java
static void mergeSort(Integer[] a, Comparator<Integer> cmp) {           // what Arrays.sort guarantees, without TimSort's tricks
    if (a.length < 2) return;
    Integer[] l = Arrays.copyOfRange(a, 0, a.length / 2), r = Arrays.copyOfRange(a, a.length / 2, a.length);
    mergeSort(l, cmp); mergeSort(r, cmp);
    for (int i = 0, j = 0, k = 0; k < a.length; k++)
        a[k] = (j == r.length || (i < l.length && cmp.compare(l[i], r[j]) <= 0)) ? l[i++] : r[j++];   // <= keeps it stable
}
```

`lowerBound` is the classic "first position with key ≥ target" binary search: keep `[lo, hi)` so that everything left of `lo` is smaller and everything from `hi` on is ≥; **O(log n)** comparisons, O(1) space. `(lo + hi) >>> 1` avoids the int overflow that `(lo + hi) / 2` has for huge arrays. `Arrays.binarySearch` is similar but returns **any** matching position (or `-(insertion point) - 1`), so it can't find the **first** of many equal keys, which an index range needs.

**The independent check** (`xcheck.py`):

```python
# Independent check of ExplainLab (seed 2010): random one-index queries answered by (1) REAL SQLite 3.46.1 (EXPLAIN QUERY PLAN,
# and the query itself on the same 2,000 rows) and (2) an independent Python model (a written-out rule table; bisect for rows examined).
import sqlite3, random, subprocess, sys, tempfile, shutil, bisect
damage = 'damage' in sys.argv; SEED = int(next((a for a in sys.argv[1:] if a.isdigit()), 2010))
R = random.Random(SEED); COLS = 'abcde'
def gen():
    idx = R.sample(COLS, R.randint(1, 3)); preds = []
    for c in R.sample(COLS, R.randint(0, 3)):
        op = R.choice(['=', '=', 'IN', '>', '<', '><']); preds += [c + '>', c + '<'] if op == '><' else [c + op]
    sel = R.choice(['*', '*', 'id'] + [','.join(R.sample(COLS, R.randint(1, 3)))])
    order = R.choice(['-', '-'] + list(COLS))
    return f"{','.join(idx)}|{sel}|{' '.join(preds) or '-'}|{order}"
def sql(q, vals=None):
    idx, sel, preds, order = q.split('|'); w = []; vi = iter(vals or [])
    for p in ([] if preds == '-' else preds.split()):
        c, op = p[0], p[1:]
        w.append(f'{c} IN ({next(vi, 1)},{next(vi, 2)})' if op == 'IN' else f'{c}{op}{next(vi, 5)}')
    return (f"SELECT {sel} FROM t" + (' WHERE ' + ' AND '.join(w) if w else '') + (f' ORDER BY {order}' if order != '-' else ''))
def py_plan(q):                                   # a rule table written out case by case, not a translation of the Java loop
    idx, sel, preds, order = q.split('|'); idx = idx.split(','); P = {}
    for p in ([] if preds == '-' else preds.split()): P.setdefault(p[0], set()).add(p[1:])
    shown, eq_prefix, broke_order = [], 0, False
    for c in idx:
        ops = P.get(c, set())
        if '=' in ops or 'IN' in ops:
            shown.append(f'{c}=?')
            if 'IN' in ops and '=' not in ops: broke_order = True
            if not broke_order: eq_prefix += 1
        elif ops:
            shown += [f'{c}{o}?' for o in ('>', '<') if o in ops]; break
        else: break
    needed = set(P) | ({order} if order != '-' else set()) | (set() if sel == '*' else set(sel.split(','))) - {'id'}
    needed.discard('id'); cover = sel != '*' and needed <= set(idx)
    if shown: line = f"SEARCH t USING {'COVERING ' * cover}INDEX i ({' AND '.join(shown)})"
    elif cover: line = 'SCAN t USING COVERING INDEX i'
    elif order != '-' and idx[0] == order: line = 'SCAN t USING INDEX i'
    else: line = 'SCAN t'
    no_sort = order == '-' or '=' in P.get(order, set()) or (line != 'SCAN t' and order in idx and idx.index(order) <= eq_prefix)
    return line if no_sort else line + ' / USE TEMP B-TREE FOR ORDER BY'
db = sqlite3.connect(':memory:'); db.execute('CREATE TABLE t(id INTEGER PRIMARY KEY, a INT, b INT, c INT, d INT, e INT)')
x = 42; rows = []
for r in range(2000):
    v = []
    for _ in range(5): x = (x * 1103515245 + 12345) % 2147483648; v.append((x >> 16) % 10)
    rows.append((r + 1, *v))
db.executemany('INSERT INTO t VALUES (?,?,?,?,?,?)', rows)
def real_plan(q):
    idx = q.split('|')[0]; db.execute('DROP INDEX IF EXISTS i'); db.execute(f'CREATE INDEX i ON t({idx})')
    return ' / '.join(r[3] for r in db.execute('EXPLAIN QUERY PLAN ' + sql(q)))
def py_examined(q, vals):                          # entries walked in the sorted index: bisect over tuples, IN expanded
    idx, sel, preds, order = q.split('|'); idx = idx.split(','); P = {}; vi = iter(vals)
    for p in ([] if preds == '-' else preds.split()):
        c, op = p[0], p[1:]; P.setdefault(c, []).append((op, (next(vi), next(vi)) if op == 'IN' else next(vi)))
    keys = sorted(tuple(row[' abcde'.index(c)] for c in idx) + (row[0],) for row in rows)
    boxes = [((), ())]
    for c in idx:
        if c not in P: break
        ops = dict(P[c]); lo, hi = -10**9, 10**9
        if '=' in ops: boxes = [(a + (ops['='],), b + (ops['='],)) for a, b in boxes]; continue
        if 'IN' in ops: boxes = [(a + (v,), b + (v,)) for a, b in boxes for v in sorted(set(ops['IN']))]; continue
        if '>' in ops: lo = ops['>'] + 1
        if '<' in ops: hi = ops['<'] - 1
        boxes = [(a + (lo,), b + (hi,)) for a, b in boxes]; break
    if not boxes[0][0]: return len(rows)
    n = 0
    for a, b in boxes:
        if a > b: continue
        n += bisect.bisect_right(keys, b + (10**9,)) - bisect.bisect_left(keys, a)
    return n
qs = [gen() for _ in range(3000)]
d = tempfile.mkdtemp(); subprocess.run(['javac', '-d', d, 'ExplainLab.java'], check=True)
java = subprocess.run(['java', '-cp', d, 'ExplainLab', 'plan'], input='\n'.join(qs) + '\n', capture_output=True, text=True).stdout.split('\n')
if damage: java = [j + ' (spoilt)' if k % 150 == 0 else j for k, j in enumerate(java)]
vs_real = [k for k, q in enumerate(qs) if java[k] != real_plan(q)]; vs_py = [k for k, q in enumerate(qs) if java[k] != py_plan(q)]
for k in vs_real[:3]: print('DIFF', qs[k], '|', java[k], '|', real_plan(qs[k]))
kinds = {}
for k, q in enumerate(qs): t = real_plan(q).split(' (')[0].split(' / ')[0]; kinds[t] = kinds.get(t, 0) + 1
print(f'seed {SEED}: plans: Java vs REAL SQLite EXPLAIN QUERY PLAN: {len(vs_real)} of {len(qs)} differ; Java vs Python rule table: {len(vs_py)} of {len(qs)} differ')
print('  plan kinds seen:', ', '.join(f'{k} {v}' for k, v in sorted(kinds.items())), f'| with a sort step: {sum("TEMP B-TREE" in real_plan(q) for q in qs)}')
ex = []
for q in qs[:1000]:
    np_ = sum(2 if p.endswith('IN') else 1 for p in q.split('|')[2].split()) if q.split('|')[2] != '-' else 0
    ex.append((q, [R.randint(0, 9) for _ in range(np_)]))
jx = subprocess.run(['java', '-cp', d, 'ExplainLab', 'exec'], input='\n'.join(f"{q}#{','.join(map(str, v)) or '0'}" for q, v in ex) + '\n', capture_output=True, text=True).stdout.split('\n')
if damage: jx = [j + '1' if k % 50 == 0 else j for k, j in enumerate(jx)]
bad_rows = bad_exam = 0; saved = 0
for k, (q, v) in enumerate(ex):
    s = sql(q, v); cnt, sm = db.execute(s.replace('SELECT ' + q.split('|')[1], 'SELECT count(*), coalesce(sum(id),0)', 1).split(' ORDER BY')[0]).fetchone()
    e = py_examined(q, v); want = f'rows {cnt} sumId {sm} examined {e}'
    if jx[k].split(' examined')[0] != want.split(' examined')[0]: bad_rows += 1
    if jx[k] != want:
        bad_exam += 1
        if bad_exam < 3: print('EXEC DIFF', q, v, '|', jx[k], '|', want)
    saved += e < 2000
print(f'execution: Java vs REAL SQLite results (count, sum of ids): {bad_rows} of {len(ex)} differ; rows examined vs Python bisect: {bad_exam} of {len(ex)} differ; {saved} of {len(ex)} used the index (examined < 2,000)')
shutil.rmtree(d)
```

Real output (the last line comes from the same script run with `damage`, which spoils 1 in 150 plan answers and 1 in 50 execution answers):

```text
DIFF c,a,e|d,b|e= a= b<|e | SCAN t | SCAN t USING INDEX i
seed 2010: plans: Java vs REAL SQLite EXPLAIN QUERY PLAN: 1 of 3000 differ; Java vs Python rule table: 0 of 3000 differ
  plan kinds seen: SCAN t 1656, SCAN t USING COVERING INDEX i 154, SCAN t USING INDEX i 255, SEARCH t USING COVERING INDEX i 54, SEARCH t USING INDEX i 881 | with a sort step: 1516
execution: Java vs REAL SQLite results (count, sum of ids): 0 of 1000 differ; rows examined vs Python bisect: 0 of 1000 differ; 294 of 1000 used the index (examined < 2,000)
seed 2010: plans: Java vs REAL SQLite EXPLAIN QUERY PLAN: 21 of 3000 differ; Java vs Python rule table: 20 of 3000 differ
execution: Java vs REAL SQLite results (count, sum of ids): 0 of 1000 differ; rows examined vs Python bisect: 20 of 1000 differ; 294 of 1000 used the index (examined < 2,000)
```

**The one difference, explained:** for index `(c, a, e)` and `SELECT d, b ... WHERE e = ? AND a = ? AND b < ? ORDER BY e`, real SQLite chose `SCAN t USING INDEX i`: no condition on `c`, so it can't search, but walking the index lets it test `a` and `e` on each entry before fetching the row. My rules say `SCAN t`. With only one `=` column in the index, or on seeds 2011 and 77 with similar shapes, SQLite chose `SCAN t`, so this is a cost-model decision (estimates of rows and lookups) and not a simple rule; I left it unmodelled. MySQL's equivalent decisions are also cost-based: **the rules tell you which plans are possible; `EXPLAIN` tells you which one was chosen.**

## 13. Common mistakes
- Adding an index per column (`(a)`, `(b)`, `(c)`) instead of one composite index for the query.
- Putting the range column before the equality columns in a composite index.
- Wrapping the indexed column in a function (`DATE()`, `LOWER()`, `+ 0`) or comparing a VARCHAR with a number.
- Judging a query by its time on a laptop with 1,000 rows; plans change with data size and statistics.
- Reading only `key` in EXPLAIN and ignoring `rows`, `filtered` and `Extra`.
- Trusting `EXPLAIN`'s `rows` as a fact (it's an estimate; use `EXPLAIN ANALYZE`).
- `OFFSET` pagination over millions of rows, and a `COUNT(*)` on every page.
- `SELECT *` with an ORM, then wondering why the covering index isn't used.
- Fixing with `FORCE INDEX` first and forgetting it when the data changes.
- Adding an index on a hot table during peak hours without online DDL.
- Not indexing foreign-key columns used in joins.
- Running `EXPLAIN ANALYZE` on an `UPDATE`/`DELETE` in production (it executes it).
- Ignoring lock waits: an index can't fix a query that is waiting for another transaction.

## 14. Every-corner checklist
- [ ] I can draw a B+tree and say why it is 3–4 levels deep.
- [ ] I can explain clustered vs secondary indexes in InnoDB and the lookup back to the table.
- [ ] I can say what a covering index is and spot it in EXPLAIN (`Using index`).
- [ ] I can read every EXPLAIN column, compute `key_len`, and list the `type` values best to worst.
- [ ] I know the leftmost-prefix rule, why a range stops it, and the ESR order.
- [ ] I can list five non-sargable patterns and their rewrites.
- [ ] I know when a scan beats an index (low selectivity) and why statistics matter (`ANALYZE TABLE`, histograms).
- [ ] I can fix `ORDER BY ... LIMIT` with an index and replace `OFFSET` with keyset pagination.
- [ ] I know nested loop vs hash join and why join columns need indexes and matching types.
- [ ] I can find slow queries (slow log, `pt-query-digest`, `performance_schema`, `sys`) and rank by total time.
- [ ] I can spot and fix N+1 in JPA (`JOIN FETCH`, `@EntityGraph`, batch fetch size).
- [ ] I know the costs of indexes (writes, space) and how to test one safely (invisible indexes, online DDL).

## 15. Interview questions with answers
1. **How do you tune a slow query?** Find it (slow log, APM, `pt-query-digest`), reproduce with real parameters, `EXPLAIN ANALYZE` it, look for scans, filesorts, temporary tables and estimate-vs-actual gaps, fix (sargable rewrite, the right composite index, fresher statistics, fewer rows/columns), then measure again under realistic data; check locks if the plan looks fine.
2. **Clustered vs secondary index?** In InnoDB the clustered index is the table in PK order; a secondary index stores the indexed columns plus the PK, so a non-covering lookup does a second walk through the clustered index.
3. **What is a covering index?** One that holds all columns the query needs, so no table lookups; EXPLAIN shows `Using index`.
4. **Composite index column order?** Equality columns first, then the sort column, then one range column (ESR); the leftmost-prefix rule decides which queries it serves.
5. **Why isn't my index used?** No condition on the leading column; a function, arithmetic or type conversion on the column; a leading wildcard; low selectivity (a scan is cheaper); stale statistics; a collation mismatch; or a cheaper index exists.
6. **`type: ALL` vs `index` vs `range` vs `ref`?** Full table scan; full index scan; a range of one index; equality lookup on a non-unique index (best non-unique case), with `eq_ref`/`const` for unique ones.
7. **What does `Using filesort` mean?** Rows needed sorting after being read; not necessarily on disk; fix with an index that delivers the order, if the query is hot.
8. **Why is `OFFSET 100000` slow?** The database reads and discards 100,000 rows; use keyset pagination (`WHERE id > :last ORDER BY id LIMIT 20`).
9. **What is the N+1 problem?** One query for N parents and one per parent for children; fix with a fetch join, entity graph or batch fetching; detect by counting statements per request.
10. **How many indexes are too many?** When write cost, memory and plan confusion outweigh read gains; remove unused and redundant ones (`sys.schema_unused_indexes`, `schema_redundant_indexes`).
11. **`EXPLAIN` vs `EXPLAIN ANALYZE`?** Estimated plan without running vs actually running and reporting real times and rows per step.
12. **What is a sargable predicate?** One the database can turn into an index range: the bare column compared with a constant or a range.

## 16. Scenario-based questions
1. **The DMS document search page takes 8 s since the table reached 20 million rows.** Slow log → the query uses `LIKE '%keyword%'` on the title: no index can help; move text search to Elasticsearch (already used at Solverminds) or a full-text index, and keep MySQL for exact filters.
2. **`WHERE vessel_code = 12345` is slow; `vessel_code` is VARCHAR.** The number forces a per-row conversion in MySQL; bind it as a string.
3. **A report filters `WHERE YEAR(created_at) = 2026 AND MONTH(created_at) = 3`.** Rewrite as a range on `created_at`, or add a generated column/functional index if the query can't change.
4. **An index was added but EXPLAIN still shows `ALL`.** Check selectivity (`status = 'PAID'` keeps 85%: the scan is right), the leading column, types/collations, and run `ANALYZE TABLE`; test with `FORCE INDEX` only to compare costs.
5. **After a big data import, a query that used an index switched to a scan.** Stale or skewed statistics; `ANALYZE TABLE`, maybe a histogram; compare `EXPLAIN ANALYZE` estimates with actuals.
6. **An API listing "latest orders of a customer" sorts 50,000 rows for each call.** Index `(customer_id, created_at)` so the database reads 20 rows backwards; select only listed columns.
7. **An admin grid paginates with `Page<T>` over 30 million rows.** Drop the exact count (or cache it), use keyset with a tie-breaker, and allow filters that hit indexes.
8. **A request issues 401 queries.** N+1: add `JOIN FETCH`/`@EntityGraph` or batch fetching; assert the statement count in a test.
9. **A slow `UPDATE ... WHERE status = 'PENDING' AND created_at < ?` locks many rows.** Without a suitable index, InnoDB locks every row it scans (from memory); add `(status, created_at)` and update in batches of a few thousand.
10. **A query is slow only sometimes.** Check lock waits, the buffer-pool hit rate (cold cache after a restart), parameter-dependent plans and noisy neighbours, not just the index.

## 17. Practice tasks
- Run `sqllab.py`, then add `EXPLAIN QUERY PLAN` for `WHERE status = 'PAID' AND customer_id = 42` and confirm the WHERE order doesn't matter.
- In the lab, give index `(a, b, c)` the query `a = ? ORDER BY b` and then `a IN (?, ?) ORDER BY b`; explain why only the second sorts.
- Compute `key_len` for an index `(tenant_id BIGINT NOT NULL, doc_type VARCHAR(30) NULL, created_at DATETIME NOT NULL)` when all three are used (8 + 123 + 5 = 136).
- Rewrite five non-sargable WHERE clauses from your own codebase.
- The practice set: [day-10-practice-problems.md](day-10-practice-problems.md).

## 18. Quick revision
- Tuning = touch fewer rows and pages. Measure with `EXPLAIN ANALYZE`, not a feeling.
- InnoDB: clustered PK + secondary (cols, PK); covering = no lookups.
- EXPLAIN: `type` (const > eq_ref > ref > range > index > ALL), `key`, `key_len`, `rows × filtered`, `Extra` (`Using index` good; `Using filesort`/`temporary` watch).
- Composite index: leftmost prefix; equality, sort, range; a range stops the search; `IN` breaks the order.
- Sargable: bare column vs constant; no functions, arithmetic, conversions or leading wildcards.
- Joins: index the inner join column, same types and collations.
- `ORDER BY ... LIMIT` from an index; keyset instead of `OFFSET`; avoid counts on huge tables.
- Production: slow log → rank by total time → explain → fix → measure; invisible indexes and online DDL for safe changes.
- JPA: N+1, fetch joins, entity graphs, batch fetching, projections, statement counts in tests.
- **Next:** Day 11, SQL window functions and advanced queries.
