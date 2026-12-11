# Backend Flashcards (cumulative)

**How to use:** read the question, say your answer out loud (or write it), then open the answer. Mark the ones you missed and come back to them tomorrow (spaced repetition: you remember best what you almost forgot).

Answers are hidden inside ▶ **Answer** arrows (GitHub, VS Code preview and Obsidian fold them; a plain editor shows them directly below the question).

_Built from the interview sections, quick revisions and practice sets of every backend day note. Extended as new notes are added._

**Total cards: 450**

## Backend Day 1: SQL basics  
> **In one line:** recall how a single-table query filters, groups, sorts and pages, and where NULL changes the answer.
>
> **Picture:** sorting a box of receipts: pick some, pile them by shop, total each pile, then line the piles up.

_Source: `day-01-sql-basics.md` and `day-01-practice-problems.md`_

**1. In what order does a SELECT logically run?**
<details><summary>Answer</summary>

FROM → WHERE → GROUP BY → HAVING → SELECT → DISTINCT → ORDER BY → LIMIT. That's why a SELECT alias works in ORDER BY but not (portably) in WHERE.

</details>

**2. `WHERE` vs `HAVING`?**
<details><summary>Answer</summary>

WHERE filters rows before grouping and can't use aggregates; HAVING filters groups after aggregation. Put plain-column conditions in WHERE so fewer rows get grouped.

</details>

**3. Why does `WHERE city = NULL` return no rows, and no error?**
<details><summary>Answer</summary>

Any comparison with NULL is unknown, and WHERE keeps only true rows. Use `city IS NULL`.

</details>

**4. 8 customers, 3 in Chennai; `WHERE city <> 'Chennai'` returns 4. Why not 5?**
<details><summary>Answer</summary>

One customer has a NULL city: `NULL <> 'Chennai'` is unknown, so that row is dropped too. Add `OR city IS NULL` if it should count.

</details>

**5. `COUNT(*)` vs `COUNT(col)` vs `COUNT(DISTINCT col)`?**
<details><summary>Answer</summary>

Rows; rows where col is not NULL; distinct non-NULL values. On `products.category` in the shop DB: 10, 9, 4.

</details>

**6. What do `COUNT(*)`, `SUM(x)` and `MAX(x)` return on zero rows?**
<details><summary>Answer</summary>

0, NULL, NULL (one row, because there's no GROUP BY). Use `COALESCE(SUM(x), 0)` when you need 0.

</details>

**7. What does `AVG(col)` divide by when col has NULLs?**
<details><summary>Answer</summary>

By the number of non-NULL values. If NULL should mean 0, use `AVG(COALESCE(col, 0))`.

</details>

**8. What does GROUP BY do with NULL keys?**
<details><summary>Answer</summary>

All NULLs form one group (GROUP BY, DISTINCT and UNION treat NULLs as not distinct), even though `NULL = NULL` is unknown in WHERE.

</details>

**9. Why does `SELECT category, name, MAX(price) FROM products GROUP BY category` fail on PostgreSQL?**
<details><summary>Answer</summary>

`name` is neither grouped nor aggregated, so it has no single value per group. SQLite allows it (and picks the row with the MAX for a lone MAX/MIN); PostgreSQL, Oracle, SQL Server and MySQL with ONLY_FULL_GROUP_BY reject it.

</details>

**10. `a = 1 OR b = 2 AND c = 3` means?**
<details><summary>Answer</summary>

`a = 1 OR (b = 2 AND c = 3)`, because AND binds tighter. Bracket every OR mixed with AND.

</details>

**11. Is `BETWEEN 10 AND 20` inclusive?**
<details><summary>Answer</summary>

Yes, both ends: `>= 10 AND <= 20`. On timestamps use a half-open range (`>= '2025-09-01' AND < '2025-10-01'`) so the last day's afternoon isn't lost.

</details>

**12. What is `5 / 2` in SQLite and PostgreSQL, and in MySQL?**
<details><summary>Answer</summary>

2 (integer division) in SQLite, PostgreSQL and SQL Server; 2.5000 in MySQL (2.5 in Oracle). Write `5 / 2.0` or CAST for a fraction.

</details>

**13. Where do NULLs sort in `ORDER BY col ASC`?**
<details><summary>Answer</summary>

First in SQLite and MySQL, last in PostgreSQL and Oracle. Say it explicitly with `NULLS FIRST/LAST` where supported.

</details>

**14. Why must a paged query's ORDER BY end with a unique column?**
<details><summary>Answer</summary>

Tied rows can come back in a different order on each request, so a row can appear on two pages or on none. Add the primary key as the last sort key.

</details>

**15. How do you count several statuses in one row per group?**
<details><summary>Answer</summary>

Conditional aggregation: `SUM(CASE WHEN status = 'paid' THEN 1 ELSE 0 END)`, or `COUNT(*) FILTER (WHERE status = 'paid')` on PostgreSQL/SQLite.

</details>

**16. What does `CASE` return when no WHEN matches and there's no ELSE?**
<details><summary>Answer</summary>

NULL. The first matching WHEN wins, so put the most specific condition first.

</details>

**17. Second-highest salary, handling ties?**
<details><summary>Answer</summary>

`SELECT MAX(salary) FROM employees WHERE salary < (SELECT MAX(salary) FROM employees)`, or `SELECT DISTINCT salary … ORDER BY salary DESC LIMIT 1 OFFSET 1`.

</details>

**18. Why is `x NOT IN (1, NULL)` never true?**
<details><summary>Answer</summary>

It means `x <> 1 AND x <> NULL`; the second part is unknown, so the whole condition is never true.

</details>

**19. Why store money as integer cents (or DECIMAL), not REAL/DOUBLE?**
<details><summary>Answer</summary>

Binary floating point can't represent most decimal amounts exactly (0.1 + 0.2 ≠ 0.3), so sums drift. Integer minor units or DECIMAL(p, s) are exact.

</details>

**20. Why prefer filtering and grouping in SQL over loading rows and using Java streams?**
<details><summary>Answer</summary>

The database sends back only the few result rows instead of the whole table, can use indexes, and avoids memory blow-ups in the JVM.

</details>

**21. How do you get page n of size s?**
<details><summary>Answer</summary>

`ORDER BY <stable keys> LIMIT s OFFSET (n - 1) * s`. Deep OFFSETs are slow; keyset paging (`WHERE id > :last ORDER BY id LIMIT s`) scales.

</details>

**22. `SUM(qty) * unit_price` vs `SUM(qty * unit_price)` for revenue?**
<details><summary>Answer</summary>

Only `SUM(qty * unit_price)` is right when lines have different (discounted) prices; the other isn't even valid without grouping by unit_price.

</details>

## Backend Day 2: Joins and subqueries  
> **In one line:** recall how tables combine, which rows each join keeps, and the NULL and fan-out traps.
>
> **Picture:** matching two guest lists: who is on both, who is only on one, and who got counted twice.

_Source: `day-02-joins-and-subqueries.md` and `day-02-practice-problems.md`_

**23. INNER vs LEFT vs RIGHT vs FULL OUTER JOIN?**
<details><summary>Answer</summary>

INNER keeps matching pairs; LEFT keeps every left row (right columns NULL when unmatched); RIGHT is LEFT with the tables swapped; FULL keeps unmatched rows from both sides.

</details>

**24. Why does an inner join between orders and customers drop the guest order?**
<details><summary>Answer</summary>

Its customer_id is NULL, and `NULL = c.id` is never true, so it has no partner.

</details>

**25. After `customers LEFT JOIN orders`, why is `COUNT(*)` wrong for "orders per customer"?**
<details><summary>Answer</summary>

A customer with no orders still produces one padded row, so COUNT(*) says 1. Count the right table's key: `COUNT(o.id)`.

</details>

**26. Why does `LEFT JOIN orders o … WHERE o.status = 'paid'` lose customers?**
<details><summary>Answer</summary>

WHERE runs after the join; padded rows have `o.status` NULL, so they're dropped, turning it into an inner join. Put the condition in ON.

</details>

**27. Rule for where join conditions go?**
<details><summary>Answer</summary>

Conditions on the optional (right) table go in ON; conditions on the kept (left) table go in WHERE.

</details>

**28. Customers with no orders: three ways, and which one to avoid?**
<details><summary>Answer</summary>

`NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id)`; `LEFT JOIN … WHERE o.id IS NULL`; `NOT IN (SELECT customer_id …)`. Avoid NOT IN when the column can be NULL.

</details>

**29. Why does `id NOT IN (SELECT customer_id FROM orders)` return nothing in the shop DB?**
<details><summary>Answer</summary>

The guest order puts NULL in the list; `x <> NULL` is unknown, so NOT IN is never true.

</details>

**30. What is the fan-out problem?**
<details><summary>Answer</summary>

Joining a parent to two child tables (lines and payments) pairs every line with every payment, so SUMs are multiplied. Pre-aggregate each child in a subquery/CTE, then join.

</details>

**31. After joining orders to their lines, how do you count orders per customer?**
<details><summary>Answer</summary>

`COUNT(DISTINCT o.id)`, because each order now appears once per line.

</details>

**32. `IN` vs `EXISTS`?**
<details><summary>Answer</summary>

Both are semi-joins (each outer row at most once) and usually get the same plan; EXISTS stops at the first match. Their negations differ: NOT IN breaks on NULL, NOT EXISTS doesn't.

</details>

**33. What is a correlated subquery?**
<details><summary>Answer</summary>

A subquery that references the outer row, so it's logically re-evaluated per row, e.g. comparing a product with its own category's average.

</details>

**34. How do you list each employee's manager?**
<details><summary>Answer</summary>

Self join: `FROM employees e LEFT JOIN employees m ON m.id = e.manager_id`; LEFT keeps the top boss.

</details>

**35. How do you list unordered pairs of customers in the same city?**
<details><summary>Answer</summary>

`JOIN customers b ON b.city = a.city AND a.id < b.id`; `<` removes self-pairs and mirror duplicates.

</details>

**36. Top row per group, exactly one even with ties?**
<details><summary>Answer</summary>

`ROW_NUMBER() OVER (PARTITION BY g ORDER BY x DESC, id)` in a derived table or CTE, keep `rn = 1`. A join to `MAX` returns all ties and drops a NULL group.

</details>

**37. ROW_NUMBER vs RANK vs DENSE_RANK on salaries 300, 180, 180, 95?**
<details><summary>Answer</summary>

ROW_NUMBER 1,2,3,4 (ties in arbitrary order); RANK 1,2,2,4; DENSE_RANK 1,2,2,3.

</details>

**38. What does `WITH RECURSIVE` do?**
<details><summary>Answer</summary>

Runs the anchor query, then repeatedly runs the recursive part on the rows added last, until it adds nothing; used to walk hierarchies and graphs (guard against cycles).

</details>

**39. `UNION` vs `UNION ALL` vs `INTERSECT` vs `EXCEPT`?**
<details><summary>Answer</summary>

UNION ALL stacks all rows; UNION removes duplicates; INTERSECT keeps rows in both; EXCEPT keeps rows only in the first (Oracle: MINUS). Columns match by position.

</details>

**40. Nested loop vs hash vs sort-merge join?**
<details><summary>Answer</summary>

Nested loop: for each outer row find matches (fast with an index on the inner side). Hash: build a hash table on one side, probe with the other, O(n + m). Sort-merge: sort both by key, walk together.

</details>

**41. In SQLite's plan, what does `SEARCH c USING INTEGER PRIMARY KEY` mean in a join?**
<details><summary>Answer</summary>

An index nested loop: for each outer row, a B-tree lookup by primary key instead of a scan.

</details>

**42. Which database lacks FULL OUTER JOIN, and how do you emulate it?**
<details><summary>Answer</summary>

MySQL. `A LEFT JOIN B … UNION ALL` the B rows with no match (`B LEFT JOIN A … WHERE A.key IS NULL`).

</details>

**43. Why avoid NATURAL JOIN?**
<details><summary>Answer</summary>

It joins on every equally named column, so adding a column like created_at to both tables silently changes the join. Use explicit ON.

</details>

## Backend Day 3: Indexes and B-trees  
> **In one line:** recall when an index can seek, how column order and functions change that, and how a B+tree stays shallow.
>
> **Picture:** a book's index: alphabetical, a few levels deep, useless if you look up by the third word of each entry.

_Source: `day-03-indexes-and-btrees.md` and `day-03-practice-problems.md`_

**44. What is an index, in one sentence, and what does it cost?**
<details><summary>Answer</summary>

A separate sorted structure (a B+tree) of column values pointing back to rows, so lookups read 3–4 pages instead of the whole table; it costs storage and slows every insert, delete and update of indexed columns.

</details>

**45. Scan vs search in an SQLite plan?**
<details><summary>Answer</summary>

`SCAN t` reads every row; `SEARCH t USING INDEX i (col=?)` walks the B-tree to the first match and reads forward. `USING COVERING INDEX` means the table wasn't touched at all.

</details>

**46. Which conditions can a B-tree index serve?**
<details><summary>Answer</summary>

`=`, `<`, `>`, `BETWEEN`, `IN`, prefix `LIKE 'ab%'` (with a matching collation), `ORDER BY` and `MIN`/`MAX` on its columns, and join lookups.

</details>

**47. The leftmost-prefix rule?**
<details><summary>Answer</summary>

An index on (a, b, c) is sorted by a, then b, then c, so it seeks on a, (a, b) or (a, b, c), with a range allowed on the last column used, but not on b or c alone.

</details>

**48. How do you order the columns of a composite index?**
<details><summary>Answer</summary>

Equality columns first, then the range or ORDER BY column. Example: (status, order_date) for `status = ? AND order_date > ?`.

</details>

**49. What is a covering index?**
<details><summary>Answer</summary>

An index containing every column the query reads, so it's answered from the index alone (an index-only scan). PostgreSQL can add non-key columns with `INCLUDE`.

</details>

**50. What makes a condition non-sargable? Give three examples.**
<details><summary>Answer</summary>

Anything that hides the bare column: `substr(order_date, 1, 7) = '2025-09'`, `lower(email) = ?`, `price * 1.18 > ?`, a leading wildcard `LIKE '%x'`, or a type conversion.

</details>

**51. Fix `WHERE substr(order_date, 1, 7) = '2025-11'`.**
<details><summary>Answer</summary>

Use a half-open range on the bare column: `order_date >= '2025-11-01' AND order_date < '2025-12-01'`, or create an expression index on the substr.

</details>

**52. Why doesn't SQLite's `LIKE 'La%'` use a normal index?**
<details><summary>Answer</summary>

SQLite's LIKE is case-insensitive and the default index is binary (case-sensitive). Use `GLOB 'La*'`, the range `name >= 'La' AND name < 'Lb'`, or a `COLLATE NOCASE` index.

</details>

**53. Clustered vs secondary index?**
<details><summary>Answer</summary>

Clustered: the table rows themselves are stored in key order (InnoDB primary key, SQLite rowid), so there's only one. Secondary: a separate tree of key → row locator (rowid in SQLite, primary key in InnoDB, ctid in PostgreSQL).

</details>

**54. Does a unique index allow several NULLs?**
<details><summary>Answer</summary>

Yes in SQLite, PostgreSQL and MySQL, because NULLs aren't equal to each other. PostgreSQL 15+ can forbid it with `NULLS NOT DISTINCT`.

</details>

**55. Why might the planner ignore a perfectly good index?**
<details><summary>Answer</summary>

The condition matches a big fraction of rows (a scan is cheaper than many lookups), statistics are stale or average-only on skewed data, or the condition isn't sargable or isn't the leftmost prefix.

</details>

**56. What does `ANALYZE` do, and what went wrong with skewed status data in SQLite?**
<details><summary>Answer</summary>

It collects statistics for the planner. Without histograms (no STAT4), SQLite saw "100,000 rows per status on average" and scanned for the rare 'refunded' value too. A partial index `WHERE status = 'refunded'` fixed it.

</details>

**57. Why is deep OFFSET slow, and what replaces it?**
<details><summary>Answer</summary>

OFFSET n must walk and discard n rows. Keyset pagination `WHERE (date, id) < (:last_date, :last_id) ORDER BY date DESC, id DESC LIMIT k` seeks straight to the page (about 5.7 ms vs 0.006 ms at offset 900,000 on 1M rows).

</details>

**58. Why B-trees and not binary trees for databases?**
<details><summary>Answer</summary>

Disks read whole pages. A B-tree packs hundreds of keys per page, so 1M keys need 3 levels instead of about 20 for a binary tree; levels ≈ log_fanout(N).

</details>

**59. B-tree vs B+tree?**
<details><summary>Answer</summary>

A B+tree keeps all entries in linked leaves and uses inner pages only to route, which gives higher fan-out and cheap range scans. Databases use B+trees.

</details>

**60. What happens when a leaf page overflows? And an inner page?**
<details><summary>Answer</summary>

A leaf splits in half and COPIES the first key of the right half up as a separator. An inner page splits and MOVES its middle key up. When the root splits, a new root is created: the tree grows only at the top, so all leaves stay at the same depth.

</details>

**61. Height of a packed B+tree with 100 entries per leaf and 200 children per inner page, for 4M and 5M keys?**
<details><summary>Answer</summary>

4,000,000 keys fit exactly in 3 levels (200 × 200 × 100). 5,000,000 needs 50,000 leaves → 250 → 2 → 1 = 4 levels.

</details>

**62. How full are leaves after sequential vs random inserts with a split-in-half rule?**
<details><summary>Answer</summary>

Sequential: about 50 % (each left half is never touched again). Random: about 70 % (ln 2 ≈ 69 %). Real engines special-case appends to keep them nearly full.

</details>

**63. Why are random UUID primary keys slow in InnoDB?**
<details><summary>Answer</summary>

The table is clustered by the primary key, so random keys insert into random pages: more page splits, half-empty pages and poor caching. Every secondary index also stores the long key. Prefer time-ordered ids (UUIDv7, ULID, sequences).

</details>

**64. How do you add an index to a busy PostgreSQL table safely?**
<details><summary>Answer</summary>

`CREATE INDEX CONCURRENTLY` (no write lock; slower; not inside a transaction block; check for an INVALID index if it fails). MySQL: online DDL; Oracle: `ONLINE`.

</details>

**65. What did dbstat show for a 1M-row SQLite index?**
<details><summary>Answer</summary>

3 levels: a root with 10 entries, 12 inner pages and 2,763 leaves of about 360 entries each (4 KB pages), so about 11 MB.

</details>

## Backend Day 4: Transactions, ACID and isolation  
> **In one line:** recall what ACID promises, what each isolation level lets through, and how to stop lost updates, write skew and deadlocks.
>
> **Picture:** two people editing one shared spreadsheet: who sees whose changes, and when.

_Source: `day-04-transactions-and-isolation.md` and `day-04-practice-problems.md`_

**66. What does each letter of ACID promise?**
<details><summary>Answer</summary>

Atomicity: all or nothing. Consistency: declared constraints hold after every transaction. Isolation: concurrent transactions don't see each other's partial work. Durability: committed data survives a crash.

</details>

**67. What's the default commit mode in most databases and in JDBC?**
<details><summary>Answer</summary>

Autocommit: every statement is its own transaction unless you BEGIN (or call setAutoCommit(false) in JDBC). Oracle's SQL*Plus is the exception: it opens a transaction implicitly.

</details>

**68. A statement fails inside a transaction. What happens in SQLite/MySQL vs PostgreSQL?**
<details><summary>Answer</summary>

SQLite, MySQL and Oracle undo just that statement and keep the transaction open (you must ROLLBACK or fix it). PostgreSQL marks the whole transaction aborted and accepts only ROLLBACK or ROLLBACK TO SAVEPOINT.

</details>

**69. What does ROLLBACK TO SAVEPOINT s do?**
<details><summary>Answer</summary>

It undoes the work after the savepoint, keeps the earlier work and keeps the transaction open. RELEASE s forgets the savepoint. It's how "nested transactions" (Spring NESTED) work.

</details>

**70. SQLite consistency trap?**
<details><summary>Answer</summary>

Foreign keys aren't enforced unless `PRAGMA foreign_keys = ON` is run on each connection.

</details>

**71. How is durability achieved?**
<details><summary>Answer</summary>

Write-ahead logging: the log (WAL/redo) is fsynced before COMMIT returns; after a crash, recovery redoes committed work and undoes uncommitted work. SQLite's rollback journal restores the original pages from a "hot" journal.

</details>

**72. Name the five concurrency anomalies.**
<details><summary>Answer</summary>

Dirty read, non-repeatable read, phantom, lost update, write skew.

</details>

**73. Standard isolation levels and what each still allows?**
<details><summary>Answer</summary>

Read Uncommitted: dirty reads. Read Committed: non-repeatable reads and phantoms. Repeatable Read: phantoms (in the standard). Serializable: nothing.

</details>

**74. Default isolation of PostgreSQL, MySQL InnoDB, Oracle and SQLite?**
<details><summary>Answer</summary>

PostgreSQL: Read Committed. MySQL InnoDB: Repeatable Read. Oracle: Read Committed. SQLite: Serializable (one writer at a time).

</details>

**75. Read Committed vs snapshot isolation in one sentence?**
<details><summary>Answer</summary>

Read Committed shows the latest committed data at each statement; snapshot isolation shows the data committed before the transaction's first read, for the whole transaction.

</details>

**76. What is a lost update? Give the four fixes.**
<details><summary>Answer</summary>

Two read-modify-writes overwrite each other. Fixes: an atomic `SET x = x - 1 WHERE x >= 1` (check the row count), `SELECT … FOR UPDATE`, a version column with `WHERE version = ?`, or Serializable with retry.

</details>

**77. Optimistic vs pessimistic locking: when to use each?**
<details><summary>Answer</summary>

Pessimistic (FOR UPDATE) locks before reading, so others wait; use it under high contention. Optimistic (a version check) doesn't lock and retries on 0 rows; use it when conflicts are rare or there's user think time (JPA @Version).

</details>

**78. What is write skew, and which levels allow it?**
<details><summary>Answer</summary>

Two transactions read overlapping data and write different rows, together breaking a rule (two doctors go off call). Read Committed and snapshot isolation (PostgreSQL RR, Oracle Serializable) allow it; PostgreSQL SERIALIZABLE (SSI) and SQLite prevent it.

</details>

**79. Why must code using Serializable / Repeatable Read retry?**
<details><summary>Answer</summary>

The database aborts conflicting transactions (SQLSTATE 40001, SQLITE_BUSY_SNAPSHOT); the whole transaction must be re-run from its first read.

</details>

**80. What is MVCC?**
<details><summary>Answer</summary>

Writers add new row versions; readers see the versions committed before their snapshot, so readers and writers don't block each other. Old versions are cleaned up later (PostgreSQL VACUUM, InnoDB undo purge).

</details>

**81. How does snapshot isolation stop a lost update?**
<details><summary>Answer</summary>

First-committer-wins (PostgreSQL: first-updater-wins). If a row you wrote was committed by someone else after your snapshot, your transaction is aborted.

</details>

**82. What is a deadlock, and how do you prevent it?**
<details><summary>Answer</summary>

A cycle of transactions each waiting for a lock another holds; the database aborts a victim. Prevent it by locking rows in one global order (for example by id), keeping transactions short and retrying victims.

</details>

**83. How does SQLite behave with two writers?**
<details><summary>Answer</summary>

Only one writer at a time. A second BEGIN IMMEDIATE gets "database is locked" (SQLITE_BUSY), and a stale snapshot trying to write gets SQLITE_BUSY_SNAPSHOT. Use WAL, a busy timeout and BEGIN IMMEDIATE for read-then-write.

</details>

**84. What is SELECT … FOR UPDATE SKIP LOCKED for?**
<details><summary>Answer</summary>

Work queues: each worker locks a different unclaimed row instead of waiting on rows other workers hold (PostgreSQL 9.5+, MySQL 8+, Oracle).

</details>

**85. How do you make a retried request safe?**
<details><summary>Answer</summary>

Use an idempotency key from the client plus a unique constraint: `INSERT … ON CONFLICT (key) DO NOTHING` (PostgreSQL/SQLite) or INSERT IGNORE / ON DUPLICATE KEY (MySQL).

</details>

**86. Why keep external calls out of transactions?**
<details><summary>Answer</summary>

Locks and connections are held while waiting on the network, and an email or charge can't be rolled back. Commit first, then do side effects (an outbox table makes them reliable).

</details>

**87. How many sales were lost by naive read-then-write with 8 Java threads x 50,000?**
<details><summary>Answer</summary>

About 317,000–321,000 of 400,000 over three runs; the compareAndSet version check and synchronized versions both ended at exactly 0 stock.

</details>

## Backend Day 5: JDBC  
> **In one line:** recall the five JDBC steps, safe binding, NULL reads, transactions, batches, pools and retries from Java.
>
> **Picture:** a universal travel adapter: the same plug every time, a different driver for each wall socket.

_Source: `day-05-jdbc.md` and `day-05-practice-problems.md`_

**88. What are the five steps of every JDBC call?**
<details><summary>Answer</summary>

Connect (DriverManager or, in real services, a pooled DataSource) → prepare a statement → bind the values → execute → read the results and close everything, using try-with-resources.

</details>

**89. How does DriverManager find a driver without Class.forName?**
<details><summary>Answer</summary>

Since JDBC 4, it uses ServiceLoader. Each driver jar lists its class in META-INF/services/java.sql.Driver, and DriverManager asks each driver whether it accepts the URL. "No suitable driver" means the jar is missing or the URL prefix is wrong.

</details>

**90. Why does a PreparedStatement stop SQL injection?**
<details><summary>Answer</summary>

The SQL text with `?` is fixed before any user data arrives. Values are sent separately and are always treated as data, never parsed as SQL, so `x' OR '1'='1` is just a strange name.

</details>

**91. Can you bind a table name, column name or ORDER BY direction with `?`**
<details><summary>Answer</summary>

No. Placeholders are only for values. Identifiers must be picked from an allow-list in code (for example a switch from "price" to the column name), never concatenated from input.

</details>

**92. Are JDBC parameter and column indexes 0-based or 1-based?**
<details><summary>Answer</summary>

1-based: `setString(1, …)` binds the first `?`, and `getString(1)` reads the first column. Reading by label (`getString("name")`) is clearer.

</details>

**93. What does `rs.getInt("x")` return when x is SQL NULL?**
<details><summary>Answer</summary>

0, which is indistinguishable from a real 0. Call `rs.wasNull()` right after, or use `getObject("x", Integer.class)`, which returns null.

</details>

**94. How do you bind a NULL parameter?**
<details><summary>Answer</summary>

`ps.setNull(i, Types.INTEGER)` (or `setObject(i, null)`). And remember that `WHERE col = ?` with null matches nothing; use `IS NULL` or `IS NOT DISTINCT FROM`.

</details>

**95. What does executeUpdate return, and why check it?**
<details><summary>Answer</summary>

The number of rows changed. 0 means your WHERE matched nothing: wrong id, already deleted, or a stale version in optimistic locking. Ignoring it hides lost updates.

</details>

**96. How do you get an auto-generated id back after an INSERT?**
<details><summary>Answer</summary>

Pass `Statement.RETURN_GENERATED_KEYS` to `prepareStatement` and read `ps.getGeneratedKeys()` after executing. PostgreSQL can also use `INSERT ... RETURNING id` with executeQuery.

</details>

**97. What's the standard transaction shape in JDBC?**
<details><summary>Answer</summary>

`c.setAutoCommit(false)`; do the work; `c.commit()`. In `catch`, call `c.rollback()` and rethrow. In `finally`, call `c.setAutoCommit(true)` (the pool may hand this connection to someone else next).

</details>

**98. Why roll back before restoring autocommit, not just call setAutoCommit(true)?**
<details><summary>Answer</summary>

The JDBC spec says turning autocommit back on mid-transaction commits the pending work. After an error that would save half a transaction. Roll back first.

</details>

**99. What happens to uncommitted work when a connection is closed?**
<details><summary>Answer</summary>

The spec leaves it to the driver. Most roll back (the teaching driver does), but Oracle commits. Never rely on it: commit or roll back explicitly.

</details>

**100. How do you undo only part of a JDBC transaction?**
<details><summary>Answer</summary>

`Savepoint sp = c.setSavepoint()`; later `c.rollback(sp)` undoes the work after it and keeps the earlier work and the transaction.

</details>

**101. Why is inserting 1,000 rows slow in autocommit mode, and what fixes it?**
<details><summary>Answer</summary>

Each row is its own transaction with its own disk sync. One transaction plus `addBatch`/`executeBatch` fixes it. On this machine: 345–575 ms in autocommit vs 23–28 ms in one transaction.

</details>

**102. What does executeBatch return?**
<details><summary>Answer</summary>

An int[] with one row count per batched statement (or SUCCESS_NO_INFO = -2). If one fails, it throws BatchUpdateException; getUpdateCounts() shows what ran.

</details>

**103. How do you implement optimistic locking in JDBC?**
<details><summary>Answer</summary>

Read the row with its version. `UPDATE ... SET ..., version = version + 1 WHERE id = ? AND version = ?`. If executeUpdate returns 0, someone changed it: re-read and retry (with a limit) or report a conflict.

</details>

**104. Which SQLException should a retry helper retry?**
<details><summary>Answer</summary>

Transient failures: SQLState class 40 (40001 serialization failure, 40P01 deadlock in PostgreSQL) or SQLTransientException. Retry the whole transaction with a cap and backoff. Never retry constraint violations (class 23) or syntax errors (42).

</details>

**105. Why use a connection pool?**
<details><summary>Answer</summary>

Opening a connection costs a network handshake, authentication and a server process or thread. A pool (HikariCP) keeps some open and lends them out. `close()` returns the connection to the pool instead of closing it.

</details>

**106. How big should a connection pool be?**
<details><summary>Answer</summary>

Small. HikariCP's rule of thumb is about CPU cores × 2 + disks on the database side, often 10–20 for a whole service. A bigger pool only adds contention in the database.

</details>

**107. What is a connection leak and how do you catch it?**
<details><summary>Answer</summary>

Borrowing a connection without closing it. After maximumPoolSize leaks, every request waits and times out. Use try-with-resources; Hikari's leakDetectionThreshold logs where the leaked connection was borrowed.

</details>

**108. What is the N+1 query problem?**
<details><summary>Answer</summary>

Loading a list with one query, then running one more query per row (for example customers, then orders per customer). The fix is one JOIN or one `IN (...)` query, then grouping in Java. ORMs cause it through lazy loading.

</details>

**109. What do Spring JdbcTemplate, JPA/Hibernate, jOOQ and MyBatis have in common?**
<details><summary>Answer</summary>

They all run on JDBC. They remove boilerplate (mapping, closing, exception translation), but the same rules about transactions, pools, NULLs and N+1 still apply underneath.

</details>

## Backend Day 6: How the web works  
> **In one line:** recall what an HTTP message contains, which method and status to use, which headers matter, and how cookies, sessions and tokens remember a login.
>
> **Picture:** the counter at a restaurant: what you order, how, what you get back, and how they remember you.

_Source: `day-06-how-the-web-works.md` and `day-06-practice-problems.md`_

**110. What are the parts of an HTTP/1.1 request and response?**
<details><summary>Answer</summary>

Request: a request line (method, target, version), `Name: value` headers, a blank line (CRLF CRLF), then an optional body. Response: a status line (version, code, reason), headers, a blank line, then the body. `Content-Length` counts body bytes.

</details>

**111. What do "safe" and "idempotent" mean, and which methods are which?**
<details><summary>Answer</summary>

Safe means no state change (GET, HEAD, OPTIONS). Idempotent means repeating it leaves the same state as doing it once (the safe ones plus PUT and DELETE). POST and PATCH aren't guaranteed idempotent.

</details>

**112. PUT vs POST vs PATCH?**
<details><summary>Answer</summary>

POST creates under a collection (the server picks the id) or triggers an action. PUT replaces the whole resource at a known URL (idempotent). PATCH changes some fields.

</details>

**113. Is DELETE idempotent if the second call returns 404?**
<details><summary>Answer</summary>

Yes. Idempotency is about the server's state, not the response: after one or two deletes the resource is gone either way.

</details>

**114. What should a successful POST that creates something return?**
<details><summary>Answer</summary>

201 Created with a `Location` header pointing to the new resource (e.g. `/tasks/8`), usually with the created representation or its id in the body.

</details>

**115. 401 vs 403?**
<details><summary>Answer</summary>

401: not authenticated (missing or bad credentials), sent with a `WWW-Authenticate` challenge. 403: authenticated, but not allowed; logging in again won't help.

</details>

**116. When do you use 405, and what must it include?**
<details><summary>Answer</summary>

When the URL exists but doesn't support the method. It must include an `Allow` header listing the supported methods.

</details>

**117. 400 vs 409 vs 422?**
<details><summary>Answer</summary>

400: a malformed request (bad JSON, wrong types). 422: well-formed but fails business validation (many APIs use 400 for both, consistently). 409: conflicts with the current state (a duplicate email, an invalid workflow step).

</details>

**118. What do 304 and 412 mean, and which headers trigger them?**
<details><summary>Answer</summary>

304 Not Modified: `If-None-Match` matched the current ETag on a GET, so the cached copy is still valid. 412 Precondition Failed: `If-Match` didn't match on a write, meaning someone else changed the resource (optimistic locking over HTTP).

</details>

**119. Does Java's HttpClient follow redirects by default?**
<details><summary>Answer</summary>

No. The default is `Redirect.NEVER`, so you get the 3xx with a `Location` header. Use `HttpClient.newBuilder().followRedirects(Redirect.NORMAL)`.

</details>

**120. What happens if a handler on the JDK's HttpServer throws without sending a response?**
<details><summary>Answer</summary>

The connection is dropped. The client got `IOException: HTTP/1.1 header parser received no bytes`, with no status code at all. Wrap handlers so unexpected errors become a generic 500.

</details>

**121. Why must Content-Length be computed from bytes?**
<details><summary>Answer</summary>

It counts bytes on the wire. `String.length()` counts UTF-16 units, so ₹ (3 UTF-8 bytes) or emoji (4 bytes, 2 chars) make it too small, and the body gets truncated.

</details>

**122. What do Accept, Content-Type, 406 and 415 have to do with each other?**
<details><summary>Answer</summary>

`Accept` lists the response types the client can read (with q weights); the server picks one and labels it with `Content-Type`. 406: it can't produce any acceptable type. 415: the request body's `Content-Type` isn't supported.

</details>

**123. Which Set-Cookie attributes should a session cookie have, and why?**
<details><summary>Answer</summary>

`HttpOnly` (scripts can't read it, so XSS can't steal it), `Secure` (HTTPS only), `SameSite=Lax/Strict` (not sent on cross-site requests, which blocks most CSRF), a narrow `Path` and a sensible `Max-Age`.

</details>

**124. What's in a JWT, and is it encrypted?**
<details><summary>Answer</summary>

`header.payload.signature`, each part base64url-encoded. The payload's claims (sub, exp, iss, aud…) are readable by anyone: a signed JWT isn't encrypted. The signature (HMAC or RSA/EC) only proves nobody changed it.

</details>

**125. How should a server verify a JWT?**
<details><summary>Answer</summary>

Check the algorithm against a fixed allow-list (reject `none` and unexpected algorithms), verify the signature in constant time, then check `exp`, `nbf`, `iss` and `aud`. Only then trust the claims.

</details>

**126. Cookies + sessions vs bearer JWTs: the key trade-offs?**
<details><summary>Answer</summary>

Sessions: easy instant logout, a server-side store, CSRF risk, and `HttpOnly` protects them. JWTs: stateless and verifiable anywhere, no CSRF from the header itself, hard to revoke, and risky in localStorage. Common pairing: a short access JWT plus a refresh token in an HttpOnly cookie.

</details>

**127. Does CORS protect an API?**
<details><summary>Answer</summary>

No. Browsers enforce it, to stop a page on another origin reading responses. Non-browser clients ignore it. Authenticate and authorise every request; answer preflight `OPTIONS` with an origin allow-list.

</details>

**128. Name five REST design rules.**
<details><summary>Answer</summary>

Plural nouns for resources (`/tasks/7`); methods as verbs; query parameters for filters, sorting and paging (with a max limit); correct status codes with one error shape (problem+json); versioning (`/v1`) and only additive changes; idempotency keys for retried POSTs.

</details>

**129. Why does the server's thread model matter?**
<details><summary>Answer</summary>

Handlers mostly wait on databases and other services. Measured here, 20 requests that each take 100 ms needed 2.1 s on the JDK server's default single thread, 0.5 s on 4 threads and 0.11 s on virtual threads.

</details>

**130. HTTP/1.1 vs HTTP/2 vs HTTP/3 in one line each?**
<details><summary>Answer</summary>

1.1: text, one request at a time per connection. 2: binary frames, many streams over one TCP connection, compressed headers. 3: the same over QUIC (UDP) with TLS 1.3 built in, so one lost packet doesn't stall other streams.

</details>

## Backend Day 7: A mini REST API in plain Java  
> **In one line:** recall how a REST API is layered, how JSON, validation, errors, versions and paging work, and how it was tested.
>
> **Picture:** a restaurant: the waiter takes orders, the chef applies the rules, the store room keeps the stock.

_Source: `day-07-mini-rest-api.md`, `day-07-practice-problems.md` and `rest-lab/`_

**131. What does each of the three layers do, and what must each not know?**
<details><summary>Answer</summary>

Controller: HTTP in and out (path, method, headers, status, JSON text), no business rules. Service: the rules (validation, defaults, merging, versions), no HTTP. Repository: storing and finding objects, no rules and no HTTP. Wiring connects them through constructors (dependency injection).

</details>

**132. Why does `createContext("/tasks", handler)` need an exact path check inside the handler?**
<details><summary>Answer</summary>

The JDK's contexts are prefix matches: `/tasks`, `/tasks/7`, `/tasksx` and `/tasks/7/extra` all reach the handler. The controller must check the exact shape (e.g. `/tasks/[1-9][0-9]{0,17}`) and answer 404 otherwise.

</details>

**133. How does a hand-written JSON parser decide what comes next?**
<details><summary>Answer</summary>

By the first character at the cursor: `{` object, `[` array, `"` string, `-` or a digit number, `t`/`f`/`n` a literal; anything else is an error. Each kind has a function that consumes exactly its characters, and after the value only whitespace may remain.

</details>

**134. Name five things a strict JSON parser rejects.**
<details><summary>Answer</summary>

Trailing commas, leading zeros (`01`), `1.` / `.5` / `1e`, raw control characters inside strings, unknown escapes like `\x`, single quotes, `NaN`/`Infinity`, junk after the value, and duplicate keys (a choice, for safety).

</details>

**135. Why reject duplicate JSON keys?**
<details><summary>Answer</summary>

The standard doesn't say which value wins and parsers differ (first vs last). If a gateway and a service disagree, `{"role":"user","role":"admin"}` can pass one check and be used differently by the other.

</details>

**136. Which characters must a JSON writer escape?**
<details><summary>Answer</summary>

`"` and `\`, plus every control character below 32 (`\n \r \t \b \f`, others as `\u00XX`). Everything else, including `/`, `é`, `₹` and emoji, may appear as is in UTF-8.

</details>

**137. Why collect all validation errors instead of throwing at the first?**
<details><summary>Answer</summary>

The client can fix everything in one round trip, and a fixed check order (unknown fields, then each field in order) makes the error list predictable for clients and tests.

</details>

**138. What is problem+json, and which members does it have?**
<details><summary>Answer</summary>

RFC 9457's error format, sent as `application/problem+json`: `type` (a URL or `about:blank`), `title`, `status`, `detail`, `instance`, plus extensions such as our `errors` list of `{field, message}`.

</details>

**139. In what order does Day 7's API check a PUT, and why does the order matter?**
<details><summary>Answer</summary>

Media type (415), JSON syntax (400), If-Match shape (400), body is an object (400), field validation (400), task exists (404), version current (412). The order is part of the contract: a client with several problems always gets the same answer.

</details>

**140. PUT vs merge PATCH: what happens to a field you don't send, and to one you send as null?**
<details><summary>Answer</summary>

PUT: an unsent field resets to its default; `null` sets an optional field to null. Merge PATCH (RFC 7396): an unsent field is unchanged; `null` removes it (allowed for optional fields, an error for required ones like `title`).

</details>

**141. How do ETag and If-Match stop lost updates in the lab?**
<details><summary>Answer</summary>

Each task has a version, sent as `ETag: "vN"`. A client sends `If-Match: "vN"` with PUT/PATCH; the repository saves only if the stored version is still N (compare-and-set) and bumps it, otherwise it answers 412 with the current ETag.

</details>

**142. Why must HEAD and OPTIONS be handled, and how?**
<details><summary>Answer</summary>

HTTP requires HEAD wherever GET works: same status and headers, no body, and `Content-Length` showing the GET size. OPTIONS answers 204 with `Allow`. Day 7's first version returned 405 for HEAD; random testing found it.

</details>

**143. How does keyset paging work in the lab, and why is it better than offset?**
<details><summary>Answer</summary>

`?after=N&limit=L` returns up to L tasks with id > N, plus `next` = the last id if more remain (null otherwise). Deleting or inserting rows between pages doesn't skip or repeat items, and in SQL `WHERE id > ? ORDER BY id LIMIT ?` stays fast at any depth.

</details>

**144. Why does `?after=+2` give 400?**
<details><summary>Answer</summary>

In a query string `+` means a space, so the value decodes to `" 2"`, which isn't a number. A literal plus must be sent as `%2B`.

</details>

**145. How do you limit the size of a request body safely?**
<details><summary>Answer</summary>

Read at most `MAX + 1` bytes (`readNBytes(MAX + 1)`). If you got more than MAX, answer 413. Never `readAllBytes()` on untrusted input.

</details>

**146. What is model-based testing, and what did it check in Day 7?**
<details><summary>Answer</summary>

Writing an independent, simpler model of the rules (here in Python) and comparing it with the real system on random operation sequences. 20,696 random requests matched in status, headers and bodies, and it found the HEAD bug and a bug in the model itself.

</details>

**147. Why plant bugs (mutants) in code that already passes its tests?**
<details><summary>Answer</summary>

To prove the tests can fail. In Day 7, three of four mutants were caught at once; the fourth (PATCH ignoring null) was only caught after the random generator was improved.

</details>

**148. Why did every response with a body take ~45 ms on localhost?**
<details><summary>Answer</summary>

Nagle's algorithm held back the body (the second small write) until the headers were ACKed, and the client delayed its ACK by up to 40 ms. Bodyless 304s were fast. `-Dsun.net.httpserver.nodelay=true` (TCP_NODELAY) cut it to ~3 ms.

</details>

**149. What does an Idempotency-Key store remember, and what if the same key comes with a different body?**
<details><summary>Answer</summary>

The key, the request body (or its hash) and the response. The same key and body replay the stored response without creating anything; the same key with a different body is refused (422). Keys expire after a set time.

</details>

**150. What do 412 and 428 mean for updates?**
<details><summary>Answer</summary>

412 Precondition Failed: the `If-Match` tag didn't match the current version (or `If-None-Match: *` found an existing resource). 428 Precondition Required: the server insists on `If-Match` and the client didn't send one.

</details>

## Backend Day 8: Maven, Gradle and project structure  
> **In one line:** recall what a build tool automates, how versions and conflicts are resolved, what a command runs, and why the classpath breaks.
>
> **Picture:** a kitchen's prep list: the same steps in the same order every service, so nobody improvises.

_Source: `day-08-maven-gradle-basics.md` and `day-08-practice-problems.md`_

**151. Which steps does a build tool automate that you'd otherwise do by hand?**
<details><summary>Answer</summary>

Downloading dependencies (and their dependencies), compiling main and test code with the right classpaths, copying resources, running tests, packaging a jar or war, and installing or publishing it. Day 8's `BuildByHand` did these with `javac`, `jar` and `java` to show what's underneath.

</details>

**152. What is "convention over configuration" in a Maven or Gradle project?**
<details><summary>Answer</summary>

A standard layout that the tools assume without being told: `src/main/java`, `src/main/resources`, `src/test/java`, `src/test/resources`, and output in `target/` (Maven) or `build/` (Gradle). You configure only what differs.

</details>

**153. What are a dependency's coordinates, and where does `com.shop:shop-api:1.4.0` live in a repository?**
<details><summary>Answer</summary>

`groupId:artifactId:version` (optionally packaging and classifier). The groupId's dots become folders: `com/shop/shop-api/1.4.0/shop-api-1.4.0.jar` (with a classifier: `shop-api-1.4.0-sources.jar`).

</details>

**154. What does `1.4.0-SNAPSHOT` mean, and why must a release never depend on one?**
<details><summary>Answer</summary>

"The code that will become 1.4.0": its content changes on every build. A release that depends on it would give different code on different days for the same version number, so builds aren't repeatable.

</details>

**155. How does Maven order versions? Give three examples that text ordering gets wrong.**
<details><summary>Answer</summary>

Item by item: numbers numerically, qualifiers by rank alpha < beta < milestone < rc < snapshot < release < sp, unknown qualifiers after known ones, and a number beats a qualifier. Text gets `1.10` vs `1.9`, `1.0-alpha` vs `1.0-SNAPSHOT` (lower-case sorts after upper-case) and `1.0.1` vs `1.0-sp1` wrong.

</details>

**156. What does the version range `[1.0,2.0)` mean, and why do most teams avoid ranges?**
<details><summary>Answer</summary>

At least 1.0 and below 2.0. The resolved version depends on what's published on the day, so the same build can produce different results; teams pin exact versions instead.

</details>

**157. Name Maven's main scopes and where each puts a jar.**
<details><summary>Answer</summary>

`compile` (default): compile, test and runtime classpaths, packaged. `provided`: compile and test only, expected from the runtime (e.g. the servlet API). `runtime`: test and runtime, not compile (e.g. a JDBC driver). `test`: test classpath only. Gradle's equivalents: `implementation`, `compileOnly`, `runtimeOnly`, `testImplementation`.

</details>

**158. Maven and Gradle meet two versions of the same library in a graph. Which does each pick?**
<details><summary>Answer</summary>

Maven: the nearest to your project in the tree, ties broken by declaration order (and a losing version's own dependencies are not expanded). Gradle: the highest version requested anywhere, recomputed until nothing changes. The same graph can give different versions.

</details>

**159. How do you force a version of a transitive dependency?**
<details><summary>Answer</summary>

Maven: declare it in `dependencyManagement` (or import a BOM), or declare it directly so it's nearest; exclusions remove a branch. Gradle: a constraint, a platform/BOM, or `strictly`. Then check the tree (`mvn dependency:tree`, `gradle dependencies`).

</details>

**160. What is a BOM?**
<details><summary>Answer</summary>

A "bill of materials": a POM that lists tested versions for a family of libraries (e.g. Spring Boot's or Jackson's). Importing it lets you declare those dependencies without versions, and they stay consistent with each other.

</details>

**161. What's the difference between a Maven phase and a goal?**
<details><summary>Answer</summary>

A phase is a named step in a fixed lifecycle (validate, compile, test, package, verify, install, deploy); a goal is real work done by a plugin (`compiler:compile`, `surefire:test`). Goals are bound to phases, and running a phase runs every earlier phase and their goals.

</details>

**162. What do `mvn install` and `mvn package install` run?**
<details><summary>Answer</summary>

`install` runs validate → compile → test → package → verify → install, with their bound goals, so tests run too. `package install` runs the prefix up to package, then the whole prefix up to install again, so packaging happens twice.

</details>

**163. How does Gradle decide the order of tasks?**
<details><summary>Answer</summary>

Tasks declare dependencies, forming a directed acyclic graph; Gradle runs only the tasks needed for the requested one, each after its dependencies (a topological order). A cycle is reported as a circular dependency error.

</details>

**164. What makes a Gradle task "UP-TO-DATE"?**
<details><summary>Answer</summary>

Its inputs (files, properties) and outputs are fingerprinted; if they match the previous run, the task is skipped. A change re-runs that task and, through its outputs, the tasks that depend on it, nothing else.

</details>

**165. Why does a reproducible jar need more than the same source code?**
<details><summary>Answer</summary>

Jar entries store timestamps (and order), so two builds of the same code give different checksums. Fixing the entry date (e.g. `jar --date`, or `project.build.outputTimestamp` in Maven) and the order makes them byte-identical.

</details>

**166. What is a fat (uber) jar, and how does Spring Boot's differ from a shaded jar?**
<details><summary>Answer</summary>

A single jar with the app and all its dependencies. Shading unpacks every dependency's classes into one jar (clashing files must be merged). Spring Boot keeps dependency jars nested in `BOOT-INF/lib` and uses its own launcher class to load them, since the JDK can't load nested jars.

</details>

**167. Two jars on the classpath contain the same class. Which one is used?**
<details><summary>Answer</summary>

The first one in classpath order; later copies are silently shadowed. If the shadowed version is the one you compiled against, you get `NoSuchMethodError` or `NoSuchFieldError` at runtime.

</details>

**168. `NoClassDefFoundError` vs `ClassNotFoundException`: what's the difference?**
<details><summary>Answer</summary>

`ClassNotFoundException` is thrown when code asks for a class by name (`Class.forName`, a class loader) and it isn't found. `NoClassDefFoundError` is thrown when a class that was present at compile time is missing at runtime (or failed to initialise), e.g. a `provided` jar that isn't really provided.

</details>

**169. What does `java -cp lib/util.jar -jar app.jar` do with `lib/util.jar`?**
<details><summary>Answer</summary>

Ignores it. With `-jar`, the classpath is the jar plus its manifest's `Class-Path` entries; `-cp` and `CLASSPATH` are ignored. Use the manifest, a fat jar, or `java -cp app.jar:lib/util.jar Main`.

</details>

**170. Name three rules of the jar manifest format.**
<details><summary>Answer</summary>

Lines are at most 72 bytes; a longer value continues on the next line, which starts with one space; each attribute is `Name: value` with exactly `: ` between them (so `Main-Class:App` is ignored); sections after the main one start with `Name:`; attribute names are case-insensitive. The file should end with a newline.

</details>

## Backend Day 9: Spring Boot concepts, IoC and DI  
> **In one line:** recall what the container does at startup, how it chooses and creates beans, and how Boot configures itself.
>
> **Picture:** a film set's production office: it casts everyone, builds the set and tells each actor who's in the scene.

_Source: `day-09-spring-boot-ioc-di.md` and `day-09-practice-problems.md`_

**171. What is inversion of control, and how is dependency injection related?**
<details><summary>Answer</summary>

IoC: the framework creates your objects and calls your code, instead of your code creating and calling everything. DI is how Spring does it: objects receive their dependencies (constructor, setter or field) from the container instead of creating them with `new`.

</details>

**172. What is a composition root, and do you need a container for DI?**
<details><summary>Answer</summary>

The one place (often `main`) where objects are created and wired together. No: manual constructor injection in `main` is DI too. A container helps when there are many objects, shared resources, lifecycles and cross-cutting behaviour such as transactions.

</details>

**173. What does `@SpringBootApplication` combine?**
<details><summary>Answer</summary>

`@SpringBootConfiguration` (a `@Configuration`), `@EnableAutoConfiguration` (Boot's conditional configurations) and `@ComponentScan` (this class's package and all subpackages).

</details>

**174. What is a bean's default name?**
<details><summary>Answer</summary>

For a scanned class: its short name decapitalised (`OrderService` → `orderService`), except when the first two letters are capitals (`URLShortener` stays as it is); nested `Outer$Inner` → `outer.Inner`. For a `@Bean` method: the method name.

</details>

**175. In what order does the container create singletons?**
<details><summary>Answer</summary>

In registration order, each one after its constructor's dependencies: a depth-first walk in which a bean is finished only after everything it needs. Already-created beans are reused.

</details>

**176. Why is constructor injection preferred over field injection?**
<details><summary>Answer</summary>

Dependencies can't be forgotten, fields can be `final`, the object is never half-built, tests use plain `new` with fakes, cycles fail fast, and a long constructor shows a class doing too much. Field injection leaves `null`s when a test uses `new`.

</details>

**177. How does a container do field injection?**
<details><summary>Answer</summary>

With reflection: find fields marked `@Autowired`, call `Field.setAccessible(true)`, then `Field.set(bean, dependency)` after the constructor has run.

</details>

**178. Two beans implement `PaymentGateway`. How does Spring choose for `OrderService(PaymentGateway g)`?**
<details><summary>Answer</summary>

By type, then a `@Qualifier` narrows by name, then a single `@Primary` wins, then a bean whose name equals the parameter name (needs `-parameters`); otherwise startup fails with "required a single bean, but 2 were found". `List<PaymentGateway>` receives all of them.

</details>

**179. Singleton vs prototype scope?**
<details><summary>Answer</summary>

Singleton (default): one instance per container, created at startup, shared, so it must be stateless or thread-safe, and destroyed at shutdown. Prototype: a new instance for each injection or `getBean`, never destroyed by the container.

</details>

**180. What happens when a prototype is injected into a singleton, and how do you fix it?**
<details><summary>Answer</summary>

The singleton gets one instance at construction and keeps it for ever. Inject `ObjectProvider<T>` / `Provider<T>` and call it each time, use `@Lookup`, or a scoped proxy for request/session scope.

</details>

**181. How does a container detect a circular dependency?**
<details><summary>Answer</summary>

It keeps the set of beans currently being created; meeting one of them again while resolving dependencies is a cycle, and the set (in order) gives the path, e.g. `a -> b -> c -> a`. Without this, recursion ends in `StackOverflowError`.

</details>

**182. What does Spring Boot do with circular dependencies today?**
<details><summary>Answer</summary>

Constructor cycles always fail (`BeanCurrentlyInCreationException`, with a cycle diagram). Field/setter cycles fail too since Boot 2.6, unless `spring.main.allow-circular-references=true`. Fix the design: a third bean, events, or rarely `@Lazy`/`ObjectProvider`.

</details>

**183. Why does Spring subclass a `@Configuration` class?**
<details><summary>Answer</summary>

So that a `@Bean` method calling another `@Bean` method gets the existing singleton instead of running the method again (`proxyBeanMethods = true`, the default). With `false`, the inner call creates a second instance, so take dependencies as method parameters.

</details>

**184. List the bean lifecycle steps.**
<details><summary>Answer</summary>

Constructor → field/setter injection → aware callbacks → `@PostConstruct` (in post-processors' before-init step) → `afterPropertiesSet`/init method → after-init post-processors (proxies) → in use → at shutdown `@PreDestroy`, `destroy()`, destroy method, in reverse creation order.

</details>

**185. Why doesn't `@Transactional` work on a method called from the same class?**
<details><summary>Answer</summary>

Transactions are added by a proxy around the bean. A call on `this` reaches the object directly and skips the proxy, so the inner method gets no transaction of its own (and `REQUIRES_NEW`, `@Async`, `@Cacheable` are ignored). `private` and `final` methods are never intercepted either.

</details>

**186. In what order does Spring Boot read configuration (the common sources)?**
<details><summary>Answer</summary>

Highest first: command-line arguments, Java system properties, OS environment variables, `application-{profile}.properties`, `application.properties`; files outside the jar beat files inside it. The first source that has a key wins.

</details>

**187. Which environment variable sets `shop.tax-rate`?**
<details><summary>Answer</summary>

`SHOP_TAXRATE`: dots become `_`, dashes are removed, then upper-case. Boot also tries the legacy name `SHOP_TAX_RATE` (dashes as `_`), but only when `SHOP_TAXRATE` isn't set, and that name also means `shop.tax.rate`, so prefer `SHOP_TAXRATE`. List indexes become `_0_`-style segments (`MY_LIST_0_HOST`).

</details>

**188. How do `${...}` placeholders work in Spring properties?**
<details><summary>Answer</summary>

`${key}` is replaced by the key's value (resolved recursively); `${key:default}` uses everything after the first colon if the key is missing; a missing key without a default fails startup with "Could not resolve placeholder"; a value referring back to itself is a circular-placeholder error.

</details>

**189. How does auto-configuration decide what to create?**
<details><summary>Answer</summary>

After your own configuration, Boot loads the auto-configurations listed in `META-INF/spring/...AutoConfiguration.imports` and applies each only if its conditions pass: `@ConditionalOnClass` (a jar is present), `@ConditionalOnMissingBean` (you haven't defined one), `@ConditionalOnBean`, `@ConditionalOnProperty`. `--debug` prints the report.

</details>

**190. What is a starter, and what changed with Spring Boot 4?**
<details><summary>Answer</summary>

A starter is a dependency (mostly a POM) bringing a tested set of libraries, such as `spring-boot-starter-web`. Boot 4 (November 2025, on Spring Framework 7) keeps the same container model; among other changes it splits Boot into smaller modules and moves to Jackson 3 (`tools.jackson`, a `JsonMapper` bean, `JsonMapperBuilderCustomizer`).

</details>

## Backend Day 10: the Spring MVC request flow  
> **In one line:** trace one request through filters, the DispatcherServlet, mapping, arguments, your method, converters and exception handlers, and name the step behind every status code.
>
> **Picture:** a hospital reception desk: one front door, a signboard to the right ward, forms filled in for the doctor, and a standard procedure when something goes wrong.

_Source: `day-10-spring-mvc-flow.md` and `day-10-practice-problems.md`_

**191. What is the `DispatcherServlet`?**
<details><summary>Answer</summary>

Spring MVC's front controller: the one servlet that receives every request, finds the handler (`HandlerMapping`), runs interceptors, calls the method through a `HandlerAdapter`, writes the result with a message converter, and resolves exceptions.

</details>

**192. List the steps of one request in Spring MVC, in order.**
<details><summary>Answer</summary>

Container thread → filters → `DispatcherServlet` → handler mapping → interceptors' `preHandle` → argument resolution (+ validation) → controller method → return-value handling (converter by `Accept`) → `postHandle` → `afterCompletion` → filters → response.

</details>

**193. How does Spring pick between `/orders/new` and `/orders/{id}`?**
<details><summary>Answer</summary>

The most specific matching pattern wins: fewer URI variables (and wildcards) first, then the longer pattern counting each variable as one character. If the best two are still equal, "Ambiguous handler methods" → 500.

</details>

**194. 404 vs 405: which step decides, and what does 405 add?**
<details><summary>Answer</summary>

Both come from handler mapping: 404 when no pattern matches the path; 405 when the path matches but not the method, with an `Allow` header listing the supported methods.

</details>

**195. A request has both the wrong method and the wrong `Content-Type`. Which status?**
<details><summary>Answer</summary>

405. Among mappings whose path matched, Spring reports a method mismatch first, then `consumes` (415), then `produces` (406), then params (400).

</details>

**196. What happens to `@RequestParam(required = false) int page` when `page` is missing?**
<details><summary>Answer</summary>

`IllegalStateException` → 500, because `int` can't be null. Use `Integer`, `Optional<Integer>` or `defaultValue`. (An optional `boolean` becomes `false`.)

</details>

**197. Which strings convert to a `boolean` parameter, and is enum conversion case-sensitive?**
<details><summary>Answer</summary>

`true/on/yes/1` and `false/off/no/0`, any case. Enums use `Enum.valueOf`, so `paid` doesn't match `PAID` (400).

</details>

**198. What do `?tags=red,blue` and `?tags=red&tags=blue` give a `List<String> tags`? And a `String q` for `?q=a&q=b`?**
<details><summary>Answer</summary>

Both give `["red", "blue"]` (a single value is split at commas and trimmed; several values are kept as they are). `String q` gets `"a,b"`; an `int` takes the first value.

</details>

**199. How is the response's media type chosen, and when is it 406?**
<details><summary>Answer</summary>

From the `Accept` header (ordered by quality, then specificity) intersected with what the handler (`produces`) and the converters can write; the first compatible type wins. No overlap → 406.

</details>

**200. When does a request get 415?**
<details><summary>Answer</summary>

When the method consumes a body type (JSON) and the request's `Content-Type` is different or missing.

</details>

**201. What does `@Valid` on a `@RequestBody` do on failure, and which constraints accept `null`?**
<details><summary>Answer</summary>

Throws `MethodArgumentNotValidException` → 400, listing every violation. Every constraint except `@NotNull`, `@NotEmpty` and `@NotBlank` treats `null` as valid.

</details>

**202. In what order are exception handlers searched?**
<details><summary>Answer</summary>

The controller's own `@ExceptionHandler`s, then `@ControllerAdvice` beans in order (the first advice with any match wins; within one class the closest type wins), then `@ResponseStatus`/`ResponseStatusException`, then Spring's defaults (`DefaultHandlerExceptionResolver`); otherwise the container's `/error`.

</details>

**203. Why can an `@ExceptionHandler(Exception.class)` break your 400s?**
<details><summary>Answer</summary>

Advices run before Spring's default resolver, so type mismatches, unreadable JSON and wrong methods are caught and turned into your 500. Extend `ResponseEntityExceptionHandler` or enable problem details.

</details>

**204. What is `ProblemDetail`?**
<details><summary>Answer</summary>

Spring's RFC 9457 error body (`type`, `title`, `status`, `detail`, `instance`, extra properties), sent as `application/problem+json`.

</details>

**205. Interceptor order: `preHandle`, `postHandle`, `afterCompletion`?**
<details><summary>Answer</summary>

`preHandle` in order (false stops the chain); `postHandle` in reverse, only on success; `afterCompletion` in reverse, always, only for interceptors whose `preHandle` returned true. It gets the exception only if no resolver handled it.

</details>

**206. Filter vs interceptor?**
<details><summary>Answer</summary>

A filter is a servlet-container component around everything (static files, `/error`, security); an interceptor is Spring MVC's, inside the `DispatcherServlet`, and knows the chosen handler. Filter after-code needs `try/finally` to run on failures.

</details>

**207. Why must controllers be stateless?**
<details><summary>Answer</summary>

One controller instance serves all requests on many threads at once; a field holding request data is shared, so users can see each other's data under load.

</details>

**208. What do virtual threads change for a Spring MVC app?**
<details><summary>Answer</summary>

`spring.threads.virtual.enabled=true` runs each request on a virtual thread, so many requests can wait on I/O cheaply. They don't fix shared-state bugs, don't speed up CPU work, and don't add database connections (HikariCP's default pool is 10).

</details>

**209. How do you test a controller without a server?**
<details><summary>Answer</summary>

`@WebMvcTest(MyController.class)` with `MockMvc`/`MockMvcTester` and `@MockitoBean` for services: the real `DispatcherServlet`, no port. Boot 4 moved it to `spring-boot-webmvc-test`; `@MockBean` was removed.

</details>

**210. What happens to `/api/orders/` when the mapping is `/api/orders`, and to `GET /shop` with context path `/shop`?**
<details><summary>Answer</summary>

404 since Spring 6 (trailing-slash matching is off). `GET /shop` gets a 302 redirect to `/shop/` from Tomcat.

</details>

## Backend Day 11: Spring Boot project anatomy and configuration  
> **In one line:** know what each file in a Boot project does, and predict which configuration value wins and how it is bound.
>
> **Picture:** a stack of notes on a fridge: the note on top wins, and every note is read by the same careful clerk.

_Source: `day-11-spring-boot-config.md` and `day-11-practice-problems.md`_

**211. What does `@SpringBootApplication` combine?**
<details><summary>Answer</summary>

`@SpringBootConfiguration` (a `@Configuration`), `@EnableAutoConfiguration` (load auto-configurations whose conditions match) and `@ComponentScan` (scan the main class's package and everything below it).

</details>

**212. Why should the main class sit in the root package?**
<details><summary>Answer</summary>

Component scanning starts at the main class's package, so classes in sibling or parent packages are not found.

</details>

**213. What is a starter, and which web starter does Boot 4 use?**
<details><summary>Answer</summary>

A dependency bundle with no code of its own that pulls in a technology and its auto-configuration. Boot 4 uses `spring-boot-starter-webmvc` (the old `spring-boot-starter-web` is deprecated) and has a matching test starter per technology, such as `spring-boot-starter-webmvc-test`.

</details>

**214. Name the top few configuration sources from highest to lowest priority.**
<details><summary>Answer</summary>

Devtools global settings (when DevTools is active) → test properties (`@TestPropertySource`, `properties` on test annotations) → command-line arguments → `SPRING_APPLICATION_JSON` → servlet parameters → JNDI → Java system properties → OS environment variables → random values → config files → `@PropertySource` → defaults.

</details>

**215. In what order do the four config-file levels win?**
<details><summary>Answer</summary>

Lowest to highest: `application.properties` inside the jar < `application-{profile}` inside the jar < `application.properties` outside the jar < `application-{profile}` outside the jar. At the same level, `.properties` beats `.yml`.

</details>

**216. How does YAML become property keys?**
<details><summary>Answer</summary>

Nested keys are joined with dots (`shop: tax: rate:` → `shop.tax.rate`) and list items get indexes (`shop.admins[0]`).

</details>

**217. What does `on-profile: prod & !eu` mean, and what is wrong with `a & b | c`?**
<details><summary>Answer</summary>

The document applies when `prod` is active and `eu` is not. Mixing `&` and `|` without parentheses is a malformed expression; write `(a & b) | c`.

</details>

**218. In what order are profiles activated when you use include and groups?**
<details><summary>Answer</summary>

Included profiles first, then active ones; each profile's group members are expanded right after it, depth first; duplicates are skipped; if nothing is active the profile is `default`.

</details>

**219. Which settings are forbidden inside a profile-specific document?**
<details><summary>Answer</summary>

`spring.profiles.active`, `spring.profiles.include`, `spring.profiles.group` and `spring.profiles.default`; Boot fails at startup with `InvalidConfigDataPropertyException`.

</details>

**220. What does `#---` do in `application.properties`?**
<details><summary>Answer</summary>

It splits the file into several documents (like `---` in YAML); later documents override earlier ones when their `spring.config.activate.on-profile` matches.

</details>

**221. How is `30` parsed for a `Duration` property, and how is `1h30m`?**
<details><summary>Answer</summary>

`30` is 30 milliseconds (unless `@DurationUnit` says otherwise). `1h30m` is not the simple style; Boot's simple style takes one number and one unit (`90m`), and ISO style (`PT1H30M`) handles combinations.

</details>

**222. How is `10MB` parsed for a `DataSize` property?**
<details><summary>Answer</summary>

As 10 × 1024 × 1024 = 10,485,760 bytes: units are binary (B, KB, MB, GB, TB), and a bare number is bytes unless `@DataSizeUnit` says otherwise.

</details>

**223. What is relaxed binding?**
<details><summary>Answer</summary>

`shop.tax-rate`, `shop.taxRate`, `shop.tax_rate` and `SHOP_TAXRATE` all bind to the same property; kebab case is the recommended form in files.

</details>

**224. Which environment variable sets `shop.tax-rate`?**
<details><summary>Answer</summary>

`SHOP_TAXRATE`: dashes are removed and dots become underscores. `SHOP_TAX_RATE` is only a legacy fallback: it loses to `SHOP_TAXRATE` and also means `shop.tax.rate`.

</details>

**225. If a file has three list entries and an environment variable sets `shop.admins[0]`, what is bound?**
<details><summary>Answer</summary>

Only the environment's single entry: the highest source owns the whole list. Map entries, in contrast, merge key by key across sources.

</details>

**226. When should you use `@ConfigurationProperties` instead of `@Value`?**
<details><summary>Answer</summary>

For groups of related settings: it supports relaxed binding, nested objects, lists and maps, validation with `@Validated` and IDE metadata. `@Value` is for a single value and needs the exact key (and supports SpEL).

</details>

**227. What does `spring.config.location=a/,b/` vs `a/;b/` change?**
<details><summary>Answer</summary>

A comma separates location groups (a later group beats an earlier one). A semicolon keeps locations in one group, so profile files from both locations beat plain files from both.

</details>

**228. What is inside a Boot fat jar, and why doesn't `java -cp app.jar` work?**
<details><summary>Answer</summary>

`BOOT-INF/classes` (your classes), `BOOT-INF/lib` (dependency jars) and Boot's launcher at the root with `Main-Class` pointing to it. Plain `-cp` can't load jars nested inside a jar, so only `java -jar` (the launcher) works.

</details>

**229. How do you see which value won and where it came from?**
<details><summary>Answer</summary>

`/actuator/env` lists property sources in priority order (values masked by default since Boot 3), and `/actuator/configprops` shows what each `@ConfigurationProperties` bean received.

</details>

**230. How should secrets reach a Boot application in production?**
<details><summary>Answer</summary>

Not in the jar: use environment variables, a mounted config tree (`spring.config.import=configtree:/run/secrets/`) or a secrets manager, and never commit them to `application.yml`.

</details>

## Backend Day 12: beans, scopes, lifecycle and proxies  
> **In one line:** know what the container does with each bean: name, choose, create, call back, wrap in a proxy and destroy.
>
> **Picture:** a theatre's stage manager who hires actors, hands them props, tapes on microphones and sends them home in reverse order.

_Source: `day-12-beans-and-proxies.md` and `day-12-practice-problems.md`_

**231. What is a bean definition?**
<details><summary>Answer</summary>

The recipe for a bean: class or factory method, scope, dependencies, init and destroy methods, `primary`/`fallback` flags. Spring reads all definitions first and creates beans afterwards.

</details>

**232. How does Spring name a scanned class `com.shop.URLShortener`, and why?**
<details><summary>Answer</summary>

`URLShortener`: it uses `Introspector.decapitalize`, which keeps the name unchanged when the first two letters are capitals. `OrderService` becomes `orderService`; a nested `Config$Clocks` becomes `config.Clocks`.

</details>

**233. List the bean lifecycle steps in order.**
<details><summary>Answer</summary>

Constructor → populate (fields/setters) → `setBeanName`, `setBeanClassLoader`, `setBeanFactory` → post-processors before init (`ApplicationContextAware`, then `@PostConstruct`) → `afterPropertiesSet` → custom init method → post-processors after init (proxies) → in use → `@PreDestroy` → `destroy()` → destroy method.

</details>

**234. Why can't a `@PostConstruct` method rely on its own bean's `@Transactional` methods?**
<details><summary>Answer</summary>

`@PostConstruct` runs on the raw object before `postProcessAfterInitialization` creates the proxy, so no transaction is applied. Use `ApplicationRunner` or an `ApplicationReadyEvent` listener.

</details>

**235. Which beans get a destroy method inferred?**
<details><summary>Answer</summary>

`@Bean` methods (default `(inferred)`): `close()` or `shutdown()` if public; and any bean that is `AutoCloseable` (or an `ExecutorService`), even a scanned one. Never for a `DisposableBean`. `@Bean(destroyMethod = "")` turns it off.

</details>

**236. What scopes exist, and which ones get destroy callbacks?**
<details><summary>Answer</summary>

Singleton, prototype, request, session, application (and websocket). All except prototype get destroy callbacks; the container forgets prototypes after handing them out.

</details>

**237. What is the prototype-in-singleton trap, and the fixes?**
<details><summary>Answer</summary>

The prototype is injected once, when the singleton is created, so it's shared. Fix with `ObjectProvider<T>.getObject()`, a `@Lookup` method, or a scoped proxy.

</details>

**238. In what order does Spring 6.2/7 choose among several candidates?**
<details><summary>Answer</summary>

Qualifier/type filter → a single `@Primary` (two primaries fail) → a single non-`@Fallback` bean → a bean named like the parameter → the lowest `@Priority` (a tie fails) → `NoUniqueBeanDefinitionException`.

</details>

**239. Does an optional injection point (`Optional<Clock>`) avoid `NoUniqueBeanDefinitionException`?**
<details><summary>Answer</summary>

No. It gives `null`/empty only when nothing matches; with two undecided candidates it still fails. Only collections and `ObjectProvider.getIfUnique` stay quiet.

</details>

**240. What are Spring's three singleton caches?**
<details><summary>Answer</summary>

`singletonObjects` (finished beans), `earlySingletonObjects` (early references already handed out), `singletonFactories` (functions that make an early reference, possibly an AOP proxy, for a constructed but unpopulated bean).

</details>

**241. Why can't constructor cycles be resolved?**
<details><summary>Answer</summary>

Neither bean can be constructed before the other exists, so there's no half-made object to hand out early. Only field/setter cycles can use early references.

</details>

**242. What does Boot do with circular dependencies by default?**
<details><summary>Answer</summary>

Since Boot 2.6, `spring.main.allow-circular-references=false`: any cycle fails at startup with the "form a cycle" report.

</details>

**243. What does "injected into other beans in its raw version" mean?**
<details><summary>Answer</summary>

In a cycle, another bean got the raw early reference, but a post-processor that can't create early proxies (such as the `@Async` one) wrapped the bean at the end, so two different objects would exist; Spring refuses.

</details>

**244. JDK dynamic proxy vs CGLIB proxy?**
<details><summary>Answer</summary>

JDK: implements the interfaces, so only interface methods are advised and the proxy isn't an instance of the class. CGLIB: a generated subclass, injectable by class, but `final`/`private`/`static` methods escape it and `final` classes can't be proxied. Boot defaults to CGLIB.

</details>

**245. Why does a `final` method on a CGLIB proxy sometimes throw `NullPointerException`?**
<details><summary>Answer</summary>

It isn't overridden, so it runs on the proxy object itself, whose fields were never set (proxies are created without running constructors).

</details>

**246. What is the self-invocation trap?**
<details><summary>Answer</summary>

`this.otherMethod()` inside a bean calls the real object, not the proxy, so the other method's `@Transactional`, `@Async`, `@Cacheable` or security annotations don't apply.

</details>

**247. Full vs lite `@Configuration`?**
<details><summary>Answer</summary>

Full (default `proxyBeanMethods = true`): a CGLIB subclass intercepts `@Bean` method calls and returns the container's singleton. Lite (`proxyBeanMethods = false` or `@Bean` in a `@Component`): a call creates a new object. Prefer `@Bean` method parameters.

</details>

**248. `BeanFactoryPostProcessor` vs `BeanPostProcessor`?**
<details><summary>Answer</summary>

The first edits bean definitions before any bean is created (placeholders, configuration parsing, conditions); the second handles each bean instance around initialization (injection, `@PostConstruct`, proxies).

</details>

**249. Why is `@ConditionalOnMissingBean` reliable on auto-configurations but not on your own configuration classes?**
<details><summary>Answer</summary>

Auto-configurations are processed after all user configuration, so the condition sees your beans; between your own classes the result depends on processing order.

</details>

**250. In what order does a context shut down?**
<details><summary>Answer</summary>

`SmartLifecycle` beans stop from the highest phase down (the web server first), then singletons are destroyed in reverse creation order, each one after the beans that depend on it.

</details>

## Backend Day 13: validation and global exception handling  
> **In one line:** check every request's shape at the edge and answer every error in one safe problem-details format.
>
> **Picture:** an airport desk with one checklist, one notice form for every refusal, and a back-office notebook for the details.

_Source: `day-13-validation-and-errors.md` and `day-13-practice-problems.md`_

**251. Which constraints reject `null`, and which accept it?**
<details><summary>Answer</summary>

Only `@NotNull`, `@NotEmpty` and `@NotBlank` reject `null`. `@Size`, `@Pattern`, `@Email`, `@Min`, `@Max`, `@Positive` and the rest treat `null` as valid, so a required field needs one of the three as well.

</details>

**252. `@NotNull` vs `@NotEmpty` vs `@NotBlank` for the values `null`, `""` and `"  "`?**
<details><summary>Answer</summary>

`@NotNull`: only `null` fails. `@NotEmpty`: `null` and `""` fail. `@NotBlank`: all three fail (it trims first). `@NotBlank` works on text only; `@NotEmpty` also works on collections, maps and arrays.

</details>

**253. Does `@Pattern(regexp = "\\d+")` accept `"abc1"`?**
<details><summary>Answer</summary>

No. `@Pattern` uses `Matcher.matches()`, so the whole string must match. Write `.*\d+.*` if you really mean "contains digits".

</details>

**254. How do you make Spring validate a request body, and what happens when it's invalid?**
<details><summary>Answer</summary>

Add `spring-boot-starter-validation` and write `@Valid @RequestBody OrderDto dto`. An invalid body raises `MethodArgumentNotValidException`, which Spring turns into a 400.

</details>

**255. When are a nested object's constraints checked?**
<details><summary>Answer</summary>

Only when the field holding it has `@Valid` (or the type argument does: `List<@Valid Line>`). Container element constraints like `List<@NotBlank String>` run without `@Valid`. Paths look like `lines[1].quantity` and `tags[0].<list element>`.

</details>

**256. What is the Default-group trap?**
<details><summary>Answer</summary>

`@Validated(OnUpdate.class)` runs only `OnUpdate` constraints; constraints without `groups` belong to `Default` and are skipped. Fix it with `interface OnUpdate extends Default {}`, or validate both groups.

</details>

**257. What are the parts of a custom constraint?**
<details><summary>Answer</summary>

An annotation with `@Constraint(validatedBy = SkuValidator.class)` and the three required attributes `message`, `groups` and `payload`, plus a `ConstraintValidator<Sku, String>` whose `isValid` returns `true` for `null` (leave nulls to `@NotNull`). It must be stateless and thread-safe.

</details>

**258. How does a class-level (cross-field) constraint report on a specific field?**
<details><summary>Answer</summary>

In `isValid`, call `context.disableDefaultConstraintViolation()`, then `context.buildConstraintViolationWithTemplate(msg).addPropertyNode("to").addConstraintViolation()`. Otherwise the violation's path is empty: it belongs to the whole object.

</details>

**259. Which exception does Spring MVC 6.1+ raise for `list(@RequestParam @Min(1) int size)` with `size=0`?**
<details><summary>Answer</summary>

`HandlerMethodValidationException` (400) from built-in method validation, because a parameter carries a constraint. If the controller class has `@Validated`, an AOP proxy validates instead and raises `ConstraintViolationException`, which is a 500 unless you handle it.

</details>

**260. What happens before validation when the body is malformed JSON or `/orders/abc` is sent for a `long id`?**
<details><summary>Answer</summary>

Jackson fails first with `HttpMessageNotReadableException` (400); type conversion fails with `MethodArgumentTypeMismatchException` (400). Validation never runs, and the first failing parameter stops argument resolution.

</details>

**261. What is an RFC 9457 problem detail?**
<details><summary>Answer</summary>

A JSON error body sent as `application/problem+json` with the standard members `type` (default `about:blank`), `title`, `status`, `detail`, `instance`, plus any extension members such as `errors` or `traceId`. Spring models it as `ProblemDetail`.

</details>

**262. How do you get problem details for Spring MVC's own exceptions?**
<details><summary>Answer</summary>

Either set `spring.mvc.problemdetails.enabled=true`, or write a `@RestControllerAdvice` that extends `ResponseEntityExceptionHandler` and override the handlers you want to customise, such as `handleMethodArgumentNotValid`.

</details>

**263. Two `@ExceptionHandler` methods in one advice match the thrown exception. Which one runs?**
<details><summary>Answer</summary>

The one whose declared type is closest to the thrown exception's class (fewest superclass steps), as decided by `ExceptionDepthComparator`. If nothing matches the exception itself, Spring tries its cause chain.

</details>

**264. Two advice classes can both handle an exception. Which one wins?**
<details><summary>Answer</summary>

The first one in `@Order` order that has any matching handler, even if a later advice has a more specific one. Controller-local `@ExceptionHandler` methods are tried before any advice.

</details>

**265. What must a 500 response contain, and what must it never contain?**
<details><summary>Answer</summary>

A generic detail and a reference (trace or correlation id) that also appears in the server's log line. Never stack traces, SQL, class names, file paths, hostnames or secrets.

</details>

**266. What are Boot's `server.error.include-*` defaults, and should you change them in production?**
<details><summary>Answer</summary>

`include-message`, `include-binding-errors` and `include-stacktrace` are `never`, and `include-exception` is `false`. Keep them that way in production; they control Boot's `/error` page.

</details>

**267. Which log level for which error status?**
<details><summary>Answer</summary>

400 and 404 at DEBUG or INFO (client mistakes are normal); 401, 403 and 409 at WARN if spikes matter; every 5xx at ERROR with the stack trace. Log once, in the advice, with the correlation id from the MDC.

</details>

**268. Why must the MDC be cleared in `finally`?**
<details><summary>Answer</summary>

The MDC is a `ThreadLocal`. Pool threads are reused, so a leftover correlation id would be stamped on the next, unrelated request's log lines.

</details>

**269. Where does the text of `@Min(value = 1, message = "{order.quantity.min}")` come from?**
<details><summary>Answer</summary>

The key is looked up in the message files for the request's language (`Accept-Language`, falling back from `fr-CA` to `fr` to the default file). Boot's validator also reads Spring's `messages*.properties`. Then `{value}` is filled from the annotation. An unknown key stays visible as `{order.quantity.min}`.

</details>

**270. Which rules belong in annotations, and which in the service?**
<details><summary>Answer</summary>

Annotations handle the shape: required, length, format, ranges, cross-field date order. Rules that need the database or other services (stock, uniqueness, ownership) go in the service and raise business exceptions mapped to 409, 404 or 403.

</details>

## Backend Day 14: JPA, Hibernate and transactions  
> **In one line:** map tables to objects, let the persistence context track changes, load only what each screen needs, and draw transaction boundaries on purpose.
>
> **Picture:** a hotel front desk that keeps a guest list, writes changes on a pad and only phones the kitchen when it must.

_Source: `day-14-jpa-and-transactions.md` and `day-14-practice-problems.md`_

**271. What are the four entity states, and which methods move an entity between them?**
<details><summary>Answer</summary>

Transient (`new`, not known to JPA), managed (in the persistence context, changes tracked), detached (was managed, context closed or `detach`/`clear`), removed (scheduled for DELETE). `persist` makes a transient entity managed; `remove` makes a managed one removed; commit, `clear` or `detach` make it detached; `merge` copies a detached object onto a managed copy and returns that copy.

</details>

**272. What does `merge` return, and what is the classic bug with it?**
<details><summary>Answer</summary>

It returns a managed copy; the object you passed stays detached. Code that keeps changing the argument after `merge(order)` changes nothing in the database. Write `order = em.merge(order);` (Spring Data's `save` returns the merged copy for the same reason).

</details>

**273. What is dirty checking?**
<details><summary>Answer</summary>

When an entity is loaded, Hibernate keeps a snapshot of its field values. At flush it compares each managed entity with its snapshot and sends an UPDATE for each changed one. You never call `save` for a managed entity; setting a field inside a transaction is enough.

</details>

**274. When does Hibernate flush (send pending SQL)?**
<details><summary>Answer</summary>

At commit, when you call `flush()`, and with the default AUTO mode before a JPQL or native query whose tables have pending changes, so the query sees your own writes. `persist` alone usually sends nothing yet (except with `IDENTITY` ids, which need the INSERT to get the id).

</details>

**275. In what order does a flush send statements, and what trap follows?**
<details><summary>Answer</summary>

Inserts, then updates, then deletes (plus collection changes in between), whatever order the code ran them. So deleting a row and inserting a new row with the same unique key fails with a constraint violation: the INSERT runs before the DELETE. Fix: call `flush()` after the delete, or update the existing row instead.

</details>

**276. Why does `@ManyToOne` often cause N+1 queries even when you never touch it?**
<details><summary>Answer</summary>

`@ManyToOne` and `@OneToOne` are EAGER by default. Loading 100 orders with a JPQL query runs 1 query, then one query per distinct customer to fill the eager field. Make every to-one association `fetch = FetchType.LAZY` and fetch what each use case needs explicitly.

</details>

**277. What is the N+1 problem, and four ways to fix it?**
<details><summary>Answer</summary>

One query loads N parents, then touching each parent's lazy association runs one query each: N+1 in total. Fixes: a fetch join (`join fetch`), `@EntityGraph(attributePaths = ...)` on the repository method, batch fetching (`@BatchSize` or `hibernate.default_batch_fetch_size`, about N/size extra queries), or a DTO projection that selects only the columns needed.

</details>

**278. What is the catch with `join fetch` on a collection plus pagination?**
<details><summary>Answer</summary>

The join returns one row per child, so `LIMIT` can't be applied in SQL; Hibernate warns (HHH90003004, "firstResult/maxResults specified with collection fetch; applying in memory") and pages in memory, or fails if `hibernate.query.fail_on_pagination_over_collection_fetch` is set. Page the parent ids first, then fetch their children in a second query.

</details>

**279. What causes `LazyInitializationException`, and what is the wrong fix?**
<details><summary>Answer</summary>

Touching an uninitialised lazy proxy or collection after its persistence context has closed (usually after the `@Transactional` service method returned). The wrong fixes are switching to EAGER everywhere or relying on open-in-view (`spring.jpa.open-in-view`, on by default with a warning), which keeps a connection-holding session open during view rendering. Fetch what you need inside the transaction, or return a DTO.

</details>

**280. Does calling `getId()` on a lazy proxy run a query?**
<details><summary>Answer</summary>

No. The proxy already holds the id (it came from the foreign key), so `getId()` is free even after the session closed. Any other getter initialises the proxy and needs an open session.

</details>

**281. Which exceptions roll back a `@Transactional` method by default?**
<details><summary>Answer</summary>

Unchecked ones: `RuntimeException` and `Error`. A checked exception (for example `IOException` or your own `extends Exception`) commits the work done so far. Use `rollbackFor = Exception.class` or make the exception unchecked; since Spring 6.2 `@EnableTransactionManagement(rollbackOn = ALL_EXCEPTIONS)` changes the default globally.

</details>

**282. How does Spring choose between several rollback rules?**
<details><summary>Answer</summary>

Each rule (`rollbackFor`/`noRollbackFor`, by class or by name) is matched against the thrown exception and its superclasses; the rule whose type is closest to the thrown exception (smallest depth) wins. Name-based rules match by substring of the class name, so a short pattern can match more than you meant.

</details>

**283. What happens when an inner `REQUIRED` method throws and the outer method catches the exception?**
<details><summary>Answer</summary>

The inner method joined the outer transaction, so its failure marks the shared transaction rollback-only. The outer method carries on, and at commit Spring rolls back and throws `UnexpectedRollbackException`. Catching an exception does not undo the rollback-only mark.

</details>

**284. `REQUIRED` vs `REQUIRES_NEW` vs `NESTED`?**
<details><summary>Answer</summary>

`REQUIRED` (default) joins the current transaction or starts one. `REQUIRES_NEW` suspends the current one and runs in a separate physical transaction with its own connection, committing or rolling back independently. `NESTED` stays in the same transaction but sets a JDBC savepoint, so an inner failure rolls back only to the savepoint (it works with `DataSourceTransactionManager`; with `JpaTransactionManager` it is off by default, and the savepoint covers only the JDBC connection, not the entities the `EntityManager` has cached).

</details>

**285. Why can `REQUIRES_NEW` freeze an application under load?**
<details><summary>Answer</summary>

Each request holds its outer connection while waiting for a second one for the inner transaction. If all pool connections are held by outer transactions, every thread waits forever (until the pool timeout). Size the pool above the number of concurrent threads (with one level of nesting, threads + 1 is enough to always make progress), or avoid `REQUIRES_NEW` on hot paths.

</details>

**286. Why does `@Transactional` on a private method or a self-call do nothing?**
<details><summary>Answer</summary>

Transactions come from a proxy around the bean. A call from inside the same object (`this.save()`) never goes through the proxy, so no transaction starts. Private methods can't be proxied at all. (Since Spring 6.0, protected and package-private methods work with class-based proxies.) Move the method to another bean or call through the injected proxy.

</details>

**287. What does `@Transactional(readOnly = true)` really do?**
<details><summary>Answer</summary>

It is a hint: Spring sets the JDBC connection read-only where the driver supports it, and Hibernate sets the session's flush mode to manual and can skip dirty-checking snapshots, which saves memory and CPU. It does not stop you calling `save`. Replica-routing data sources can use the flag to send reads to a replica.

</details>

**288. How does optimistic locking with `@Version` prevent a lost update?**
<details><summary>Answer</summary>

Each UPDATE becomes `... set total = ?, version = version + 1 where id = ? and version = ?`. If someone else saved first, the version no longer matches, zero rows are updated, and Hibernate throws `OptimisticLockException` (Spring: `ObjectOptimisticLockingFailureException`). The caller reloads and retries, or returns 409 Conflict. Without `@Version`, the last writer silently wins.

</details>

**289. Optimistic vs pessimistic locking: when do you use each?**
<details><summary>Answer</summary>

Optimistic (`@Version`): no locks held, conflicts are detected at write time; best when conflicts are rare and you can retry. Pessimistic (`@Lock(PESSIMISTIC_WRITE)`, which becomes `select ... for update`): the row is locked until commit; best for short, highly contended updates such as stock counters, at the cost of waiting and possible deadlocks.

</details>

**290. How does Spring Data turn `findTop3ByCustomerCityIgnoreCaseOrderByCreatedAtDesc` into a query, and when are errors found?**
<details><summary>Answer</summary>

It parses the method name: subject `findTop3By`, property path `customer.city` (split at capitals, resolved through the `Customer` entity), `IgnoreCase` → `upper(...) = upper(?1)`, then `order by createdAt desc` with a limit of 3. Name errors (for example `findByStatuz`) fail at startup with "No property 'statuz' found for type 'Order'", so the application doesn't start.

</details>

## Backend Day 15: REST API best practices  
> **In one line:** name resources with nouns, use standard methods and honest status codes, keep entities out of the API, and make lists, retries, updates and versions safe.
>
> **Picture:** a well-run post office: clear counter signs, a few standard forms, printed reply codes, numbered tickets.

_Source: `day-15-rest-best-practices.md` and `day-15-practice-problems.md`_

**291. What is the difference between a safe and an idempotent HTTP method?**
<details><summary>Answer</summary>

Safe methods don't change server state (`GET`, `HEAD`, `OPTIONS`). Idempotent methods have the same effect whether sent once or many times (`PUT`, `DELETE`, plus the safe ones). `POST` is neither, and `PATCH` isn't guaranteed to be. A repeat may get a different status (`201` then `200`, `204` then `404`), but the server state must be the same.

</details>

**292. How does an `Idempotency-Key` make `POST /orders` safe to retry?**
<details><summary>Answer</summary>

The client sends a unique key per logical request. The server claims the key (a unique row) before doing the work, stores the response with a fingerprint of the body, and replays that response for a retry with the same key and body. A different body gives `409`, as does a retry while the first attempt is still running. Keys expire (often after 24 hours), and the key row commits in the same transaction as the order.

</details>

**293. When do you return 201, 202 and 204?**
<details><summary>Answer</summary>

`201 Created` after creating a resource, with a `Location` header pointing to it. `202 Accepted` when the work was queued, with a status URL to poll. `204 No Content` for success with nothing to return (`DELETE`, actions).

</details>

**294. 401 vs 403, and 409 vs 412 vs 428?**
<details><summary>Answer</summary>

`401`: not authenticated (send credentials). `403`: authenticated but not allowed. `409 Conflict`: the request clashes with the current state (duplicate, invalid transition). `412 Precondition Failed`: the `If-Match` ETag is no longer current. `428 Precondition Required`: the server demands `If-Match` and it was missing.

</details>

**295. Why shouldn't a controller accept or return JPA entities?**
<details><summary>Answer</summary>

Accepting them allows mass assignment: clients can set `role`, `price`, `credit`, even `id`. Returning them leaks fields such as password hashes, can trigger lazy loading or `LazyInitializationException` during serialisation, and turns the database schema into the public contract. Use request and response DTOs (records) per use case.

</details>

**296. Why can't a "copy non-null fields" PATCH handler clear a value?**
<details><summary>Answer</summary>

After binding into a DTO, `{"phone": null}` and `{}` both leave `phone` null, so the handler can't tell "clear it" from "leave it". JSON Merge Patch (RFC 7396) defines absent = keep, `null` = remove, objects merge recursively, arrays replace. Read the body as a JSON tree (or use three-state fields), merge, then validate the result.

</details>

**297. What are Spring Data's `Pageable` request parameters and defaults?**
<details><summary>Answer</summary>

`page` (0-based, default 0), `size` (default 20) and `sort=property,property(,asc|desc)(,ignorecase)`, repeatable. `@PageableDefault` changes the defaults, and `spring.data.web.pageable.max-page-size` caps `size` (Boot's default cap is 2000).

</details>

**298. Why does Spring Data recommend `PagedModel` over returning `Page`?**
<details><summary>Answer</summary>

`PageImpl` is a domain type whose JSON shape may change between versions; Spring Data logs a warning when you serialise it. `new PagedModel<>(page)`, or `@EnableSpringDataWebSupport(pageSerializationMode = VIA_DTO)` (Boot: `spring.data.web.pageable.serialization-mode=via-dto`), gives a stable `{"content": [...], "page": {size, number, totalElements, totalPages}}`.

</details>

**299. What goes wrong with offset pagination while data changes, and how does keyset pagination fix it?**
<details><summary>Answer</summary>

Offset counts positions in the current order, so a row inserted in front pushes an already-seen row onto the next page (a duplicate) and a deleted row pulls an unseen one back (a gap). Deep offsets also read and discard every skipped row. Keyset pagination asks for rows after the last one seen (`WHERE (created_at, id) < (?, ?) ORDER BY created_at DESC, id DESC LIMIT n`), which is stable and uses the index directly, but it can't jump to page N.

</details>

**300. `Page` vs `Slice` vs `Window` in Spring Data?**
<details><summary>Answer</summary>

`Page` runs an extra count query to know the totals. `Slice` fetches `size + 1` rows to know only whether there's a next page. `Window` with `ScrollPosition.keyset()` (Spring Data 3.1+) gives keyset scrolling.

</details>

**301. Is `?sort=` from Spring Data validated against your model?**
<details><summary>Answer</summary>

No. The Spring Data reference says `Sort.Order` property names are passed through as-is, and applications must verify them. Whitelist API names, map them to columns, reject the rest with `400`, and always append a unique tie-breaker such as `id`.

</details>

**302. How does Spring Framework 7 choose a handler for `API-Version: 1.3` among `@GetMapping`, `version = "1.1"`, `"1.2+"` and `"1.5"`?**
<details><summary>Answer</summary>

First the version must be supported (declared in a mapping or configured), or the request gets `400 InvalidApiVersionException`. Then the highest versioned mapping at or below 1.3 wins: `1.2+` (a baseline), which matches. For 1.5 the fixed `1.5` wins. For 1.6, `1.5` supersedes the rest but is fixed, so the request gets `400 NotAcceptableApiVersionException`. The unversioned method is the lowest-priority fallback.

</details>

**303. How do you configure API versioning in Spring Boot 4?**
<details><summary>Answer</summary>

With properties such as `spring.mvc.apiversion.use.header=API-Version` (or `use.query-parameter`, `use.path-segment`, `use.media-type-parameter`), `spring.mvc.apiversion.default`, `required`, `supported` and `detect-supported`, or by overriding `WebMvcConfigurer.configureApiVersioning`. A missing required version gets `400 MissingApiVersionException`.

</details>

**304. Which API changes are breaking?**
<details><summary>Answer</summary>

Removing or renaming a response field, changing a field's type, making a response field optional, adding a required request field, making an optional request field required, and changing status codes or error formats. Adding response fields, optional request fields and new endpoints is safe, provided clients ignore unknown fields.

</details>

**305. How do ETags stop lost updates and save bandwidth?**
<details><summary>Answer</summary>

The server sends `ETag: "v7"`. A `GET` with `If-None-Match: "v7"` gets `304 Not Modified` if nothing changed (weak comparison). A `PUT` with `If-Match: "v7"` gets `412` if someone saved a newer version (strong comparison). Requiring `If-Match` (`428`) stops clients from skipping the check. `If-Match: *` means "only if it exists", and `If-None-Match: *` on `PUT` means "create only".

</details>

**306. Where do you get OpenAPI docs for a Boot 4 application?**
<details><summary>Answer</summary>

Add springdoc-openapi 3.x (`springdoc-openapi-starter-webmvc-ui`). It generates the document at runtime from controllers, records and validation constraints: `/v3/api-docs` (JSON), `/v3/api-docs.yaml`, and Swagger UI at `/swagger-ui.html`. Use `io.swagger.v3.oas.annotations` (`@Operation`, `@ApiResponse`, `@Tag`) for what code can't express, and disable or protect it in production if the API isn't public.

</details>

**307. How should money, big ids and timestamps appear in JSON?**
<details><summary>Answer</summary>

Money as a decimal string with a currency (`"1499.50"`, `"INR"`) or as integer minor units, never as a double. 64-bit ids as strings, because JavaScript numbers lose precision above 2^53. Timestamps as ISO-8601 instants or offsets (`2026-12-04T15:00:00Z`), never as zone-less local times. Enums as strings.

</details>

**308. How does a token-bucket rate limiter work?**
<details><summary>Answer</summary>

A bucket holds up to C tokens and refills at R per second, computed lazily from the elapsed time. Each request takes a token, and an empty bucket means `429 Too Many Requests` with `Retry-After` in whole seconds, rounded up. It allows bursts up to C while capping the long-run rate at R. In production it runs at the gateway or through Bucket4j, keyed per client, with Redis shared across instances.

</details>

**309. How do you design an endpoint for work that takes minutes?**
<details><summary>Answer</summary>

`POST` answers `202 Accepted` with `Location: /jobs/{id}`. The work runs asynchronously, with its state in a table. Clients poll the status URL with back-off (or get a webhook), and the finished job points to the result. Holding a request open for minutes ties up server threads and hits load balancer timeouts.

</details>

**310. What does `PUT` do to fields the client leaves out?**
<details><summary>Answer</summary>

`PUT` replaces the whole representation, so omitted fields become empty or default. Clients must send the full resource (usually after a `GET`, with `If-Match`). For partial updates, use `PATCH` with merge patch or JSON Patch.

</details>

## Backend Day 16: Spring Security  
> **In one line:** filters in front of everything; authentication builds an `Authentication`, authorization judges it; slow salted hashes; short signed tokens checked properly; CSRF for cookies; CORS is a browser rule; check ownership on every record.
>
> **Picture:** an office building: a receptionist checks badges, floor readers decide which doors open, and the security desk refuses forged parcels.

_Source: `day-16-security.md` and `day-16-practice-problems.md`_

**311. How does a request reach Spring Security's filters?**
<details><summary>Answer</summary>

The servlet container calls `DelegatingFilterProxy`, which hands the request to the Spring bean `FilterChainProxy`. That bean picks the **first** `SecurityFilterChain` whose `securityMatcher` matches and runs its filters in order (CSRF, logout, authentication, `ExceptionTranslationFilter`, `AuthorizationFilter`), then clears the `SecurityContext`.

</details>

**312. Authentication vs authorization, and which status code does each failure give?**
<details><summary>Answer</summary>

Authentication answers "who are you?" (credentials become an `Authentication` in the `SecurityContextHolder`); failing it gives 401. Authorization answers "may you do this?" (URL rules, `@PreAuthorize`, ownership checks); failing it as a known user gives 403.

</details>

**313. Which component turns exceptions into 401 and 403?**
<details><summary>Answer</summary>

`ExceptionTranslationFilter`. For an anonymous caller it calls the `AuthenticationEntryPoint` (401 or a redirect to the login page); for an authenticated caller it calls the `AccessDeniedHandler` (403).

</details>

**314. What happens during a username and password login?**
<details><summary>Answer</summary>

The filter builds an unauthenticated token and calls `AuthenticationManager` (`ProviderManager`) → `DaoAuthenticationProvider` → `UserDetailsService.loadUserByUsername` → `PasswordEncoder.matches`. On success the session id changes and the authenticated token is stored in the `SecurityContext`; every failure becomes "Bad credentials".

</details>

**315. How should passwords be stored, and what does `{bcrypt}` mean?**
<details><summary>Answer</summary>

With a slow, salted, adaptive hash (bcrypt, argon2, scrypt or PBKDF2) behind `DelegatingPasswordEncoder`. The `{id}` prefix names the algorithm, so old hashes keep working and are upgraded on the next successful login. Never use reversible encryption or fast hashes like SHA-256; bcrypt's default strength is 10.

</details>

**316. In what order are `authorizeHttpRequests` rules checked?**
<details><summary>Answer</summary>

Top to bottom, and the first matching rule decides. Put specific matchers (`/api/admin/**`) before broad ones (`/api/**`) and finish with `anyRequest()`; Spring refuses rules after `anyRequest()`.

</details>

**317. `hasRole("ADMIN")` vs `hasAuthority("ADMIN")`?**
<details><summary>Answer</summary>

`hasRole("ADMIN")` checks for the authority `ROLE_ADMIN`; `hasAuthority("ADMIN")` checks the exact string. JWT scopes become `SCOPE_x` authorities, so they need `hasAuthority("SCOPE_x")`.

</details>

**318. What is IDOR, and how do you prevent it?**
<details><summary>Answer</summary>

Insecure direct object reference: an authenticated user changes an id in the URL and reads someone else's record, because only the URL was protected. Check ownership on every object access (best inside the query, `findByIdAndOwner`), answer 404 for others' records, and write negative tests.

</details>

**319. Why can `@PreAuthorize` fail to run?**
<details><summary>Answer</summary>

Method security is a proxy: it needs `@EnableMethodSecurity`, and it doesn't see private methods or calls through `this` from the same class. Move the check to a public method on another bean or secure every entry point.

</details>

**320. Session vs JWT: what are the trade-offs?**
<details><summary>Answer</summary>

A session keeps state on the server behind an opaque cookie: instantly revocable, needs shared storage when scaled, needs CSRF protection. A JWT carries signed claims: stateless and verifiable anywhere, but valid until `exp` unless you keep a denylist, so keep it short-lived with refresh tokens.

</details>

**321. How is a JWT verified, in order?**
<details><summary>Answer</summary>

Split into three parts; check that the header's `alg` is on your allowlist (refuse `none`); verify the signature; then check `exp` and `nbf` (with clock skew, 60 s by default in Spring), `iss` and `aud`. Only then trust the claims.

</details>

**322. Is a JWT's content secret?**
<details><summary>Answer</summary>

No. It is signed, not encrypted: the payload is base64url JSON that anyone holding the token can read. Never put secrets or sensitive personal data in it.

</details>

**323. What does Spring Boot do with `spring.security.oauth2.resourceserver.jwt.issuer-uri`?**
<details><summary>Answer</summary>

It discovers the issuer's metadata and JWKS keys, validates every bearer token's signature, timestamps and issuer, and maps the `scope`/`scp` claim to `SCOPE_` authorities. Add `audiences` to require your API's audience, and `authorities-claim-name` plus `authority-prefix` to map a roles claim.

</details>

**324. Authorization code + PKCE vs client credentials?**
<details><summary>Answer</summary>

Code + PKCE is for users: the app redirects to the authorization server, the user logs in there, and the app exchanges a one-time code plus its PKCE verifier for tokens. Client credentials is for service-to-service calls with no user: the service authenticates as itself.

</details>

**325. When is CSRF protection needed?**
<details><summary>Answer</summary>

Whenever the browser sends credentials automatically, as session or auth cookies (including a BFF). APIs that accept only `Authorization: Bearer` headers aren't exposed. `CsrfFilter` checks unsafe methods only, so never change state on GET. For SPAs, Spring Security 7 offers `csrf(c -> c.spa())`.

</details>

**326. What does `SameSite` do, and does it replace CSRF tokens?**
<details><summary>Answer</summary>

It controls whether the browser sends a cookie on cross-site requests: `Strict` never, `Lax` only on top-level GET navigations, `None` always (and only with `Secure`). It's useful defence in depth but doesn't replace tokens: GETs under Lax, same-site subdomains and older browsers remain.

</details>

**327. What is CORS, and why doesn't it secure an API?**
<details><summary>Answer</summary>

A browser rule: a script from origin A may read origin B's response only if B allows A (`Access-Control-Allow-Origin`), with an `OPTIONS` preflight for non-simple requests. curl and servers ignore it, so it only controls which web front ends can read responses. Authentication and authorization still do the protecting.

</details>

**328. Why do preflight requests fail with 401 after adding Spring Security, and what's the `*` trap?**
<details><summary>Answer</summary>

Preflights carry no credentials, so CORS must run in the security chain (`http.cors(...)` with a `CorsConfigurationSource`), not only in Spring MVC. `allowCredentials(true)` can't be combined with `allowedOrigins("*")`: list the origins or use `allowedOriginPatterns`.

</details>

**329. Which security headers does Spring add by default, and what should you add?**
<details><summary>Answer</summary>

`Cache-Control: no-cache, no-store, max-age=0, must-revalidate` (plus `Pragma` and `Expires`), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `X-XSS-Protection: 0`, and HSTS on HTTPS responses. Add a `Content-Security-Policy`.

</details>

**330. What's new in Spring Security 7?**
<details><summary>Answer</summary>

The lambda DSL only (`and()` removed), `authorizeHttpRequests` only, `PathPatternRequestMatcher` instead of the Ant and MVC matchers, built-in multi-factor authentication (`@EnableMultiFactorAuthentication`, `FactorGrantedAuthority`), `csrf().spa()`, and Spring Authorization Server merged into Spring Security; the OAuth 2.0 password grant is gone.

</details>

## Backend Day 17: Testing Spring Boot  
> **In one line:** test the logic with plain unit tests, each layer with a slice, the wiring with a few `@SpringBootTest`s, and the database with a real one; keep tests independent of order, time and each other.
>
> **Picture:** a car factory: each part is checked on a bench, then each assembly on a rig, and only a few whole cars go on the test track.

_Source: `day-17-testing.md` and `day-17-practice-problems.md`_

**331. What is the test pyramid, and why does it matter in a Spring Boot project?**
<details><summary>Answer</summary>

Many fast **unit tests** (plain Java, no Spring, milliseconds), fewer **slice tests** (`@WebMvcTest`, `@DataJpaTest`: part of the context), and a few **full tests** (`@SpringBootTest`, Testcontainers). Lower tests are fast and pinpoint failures; higher ones prove the wiring. Testing everything with `@SpringBootTest` makes the suite slow and failures vague.

</details>

**332. In what order does JUnit Jupiter run lifecycle methods, and how many test-class instances does it create?**
<details><summary>Answer</summary>

`@BeforeAll` once, then for each test `@BeforeEach` → the test → `@AfterEach`, and finally `@AfterAll` once. By default a **new instance per test method** (so fields don't leak between tests); `@TestInstance(PER_CLASS)` uses one instance, which lets `@BeforeAll` be non-static but shares field state. If `@BeforeEach` fails, the test body is skipped but `@AfterEach` still runs.

</details>

**333. What is in `spring-boot-starter-test`?**
<details><summary>Answer</summary>

JUnit (the Jupiter API; JUnit 6 with Boot 4), Spring Test and Spring Boot Test, AssertJ, Hamcrest, Mockito, JSONassert, JsonPath and Awaitility. Testcontainers and `spring-security-test` are added separately.

</details>

**334. Mock vs stub vs spy vs fake?**
<details><summary>Answer</summary>

A **stub** returns canned answers; a **mock** also records calls so you can `verify` them; a **spy** wraps a real object and calls real methods unless stubbed; a **fake** is a working lightweight implementation (an in-memory repository). Prefer fakes and real objects for simple collaborators, and mocks at boundaries you don't own (payment gateways, clocks, email).

</details>

**335. What does a Mockito mock return for an unstubbed call, and which stub wins when several match?**
<details><summary>Answer</summary>

Defaults: `null` for objects, 0/false for primitives, empty collections and `Optional.empty()`. The **most recently** declared matching stub wins. `thenReturn(a, b)` answers a, then b, then b forever.

</details>

**336. `@Mock` vs `@MockitoBean`?**
<details><summary>Answer</summary>

`@Mock` (with `MockitoExtension`) creates a mock in a plain unit test, without Spring. `@MockitoBean` (`org.springframework.test.context.bean.override.mockito`) replaces or adds a bean **in the Spring test context**; it replaced the deprecated `@MockBean`. It is part of the context-cache key, so different mock sets mean different contexts.

</details>

**337. What does `@WebMvcTest` load and what doesn't it load?**
<details><summary>Answer</summary>

Only the MVC layer: `@Controller`, `@ControllerAdvice`, Jackson components, `Converter`/`GenericConverter`, `Filter`, `HandlerInterceptor`, `WebMvcConfigurer`, `WebMvcRegistrations` and `HandlerMethodArgumentResolver` beans, plus `MockMvc`. Services and repositories aren't created, so each one a controller needs must be a `@MockitoBean`. `@WebMvcTest(OrderController.class)` narrows it to one controller. In Boot 4 it lives in `org.springframework.boot.webmvc.test.autoconfigure`.

</details>

**338. What does `@DataJpaTest` do by default?**
<details><summary>Answer</summary>

Loads JPA entities, repositories, the `DataSource` and `EntityManager` (with `TestEntityManager`), but no services or controllers. It replaces the database with an embedded one unless you say `@AutoConfigureTestDatabase(replace = NONE)` or use `@ServiceConnection`, and each test is **transactional and rolled back** at the end.

</details>

**339. Why can a rolled-back `@DataJpaTest` pass while production fails?**
<details><summary>Answer</summary>

Nothing is committed and maybe nothing is even flushed: JPA delays SQL until a flush, and deferred constraints are checked only at commit. Constraint violations, triggers and commit-time behaviour stay hidden. Call `flush()` (or `saveAndFlush`) in the test, and use a real database of the same kind as production.

</details>

**340. How does the Spring TestContext framework avoid starting a context for every test class?**
<details><summary>Answer</summary>

It caches application contexts by a key built from the configuration: locations, classes, initializers, context customizers (`@MockitoBean`, `@DynamicPropertySource`, `@TestBean`...), the loader, the parent, active profiles and `@TestPropertySource`. Equal keys share one context. The cache is LRU with a default maximum of 32 (`spring.test.context.cache.maxSize`).

</details>

**341. What breaks context caching in practice?**
<details><summary>Answer</summary>

Every class with its own mix of `@MockitoBean`s, profiles or properties gets a different key and a new context, and `@DirtiesContext` throws a context away. Fix: put shared test configuration in a common base class or annotation, and use `@DirtiesContext` only when a test really corrupts the context.

</details>

**342. `MockMvc` vs a real HTTP test with `RANDOM_PORT`?**
<details><summary>Answer</summary>

`MockMvc` calls the `DispatcherServlet` in the same thread, with no network or server: fast, and `@Transactional` tests still roll back. `@SpringBootTest(webEnvironment = RANDOM_PORT)` starts a real server on a free port and sends real HTTP requests, so the server code runs in other threads: test transactions don't cover the server's work, and data must be cleaned up explicitly.

</details>

**343. What problem does Testcontainers solve, and what does `@ServiceConnection` add?**
<details><summary>Answer</summary>

It starts real dependencies (PostgreSQL, Kafka, Redis) in Docker for the test, so you test against the same engine as production instead of H2. `@ServiceConnection` on a `@Container` field lets Boot derive the connection properties (URL, user, password) from the container automatically, replacing a `@DynamicPropertySource` method.

</details>

**344. Name four common causes of flaky tests and the fix for each.**
<details><summary>Answer</summary>

**Time** (`LocalDate.now()`): inject a `Clock`. **Async work** (`Thread.sleep`): poll with Awaitility. **Shared state between tests** (static fields, leftover rows): reset in `@BeforeEach` or roll back, and never depend on test order. **Unordered collections** (`HashMap`/`Set.of` iteration): sort or compare as sets. Also random ports and real networks.

</details>

**345. Why poll with Awaitility instead of `Thread.sleep`?**
<details><summary>Answer</summary>

A sleep is a guess: too short and it fails on a slow CI machine, too long and it wastes time every run. `await().atMost(5, SECONDS).until(...)` checks repeatedly, returns as soon as the condition holds, and fails with a clear `ConditionTimeoutException` only when it truly never happens.

</details>

**346. How do you test code that depends on the current date in a time zone?**
<details><summary>Answer</summary>

Pass a `java.time.Clock` (bean in production, `Clock.fixed(instant, zone)` in tests) and an explicit `ZoneId` instead of calling `LocalDate.now()`. Test the edges: just before and after local midnight, a different offset from the machine's, and the exact expiry instant.

</details>

**347. In `@CsvSource`, what's the difference between `a, , ''` values?**
<details><summary>Answer</summary>

Unquoted values are trimmed. An **empty unquoted** value becomes `null`; a quoted `''` becomes the **empty string**; `nullValues = "NIL"` makes that unquoted token `null` too. Use single quotes to keep commas or spaces inside a value.

</details>

**348. What is mutation testing, and why is line coverage not enough?**
<details><summary>Answer</summary>

A tool such as PIT makes small changes to the code (flip `>=` to `>`, change constants, swap returns) and reruns the tests; a **surviving** mutant shows behaviour no test checks. Coverage only proves a line ran, not that any assertion would notice it being wrong. Equivalent mutants (identical behaviour) can't be killed and are excluded.

</details>

**349. A test passes alone but fails in the full suite. How do you find the cause?**
<details><summary>Answer</summary>

Another test leaves state behind (a polluter): static fields, caches, committed rows, system properties, a mocked singleton. Run the victim after each earlier test on its own to find the polluter, then fix the isolation (reset in `@BeforeEach`/`@AfterEach`, roll back, use unique data) instead of fixing the order. A test that fails alone but passes in the suite secretly depends on another test's leftovers.

</details>

**350. What makes a good test, in one checklist?**
<details><summary>Answer</summary>

One behaviour per test with a name that says it; arrange-act-assert; tests the public behaviour, not private details; independent of order, time zone, clock and network; fast; deterministic data from builders; fails with a clear message (AssertJ); and checked for meaning, not just coverage.

</details>

## Backend Day 18: Actuator, logging and metrics  
> **In one line:** health says "send traffic or restart?", logs explain one event, metrics detect trends, traces locate the slow step; expose little, keep tags bounded, use histograms, and carry one trace id everywhere.
>
> **Picture:** a hospital patient: the nurse's quick check, the chart, the heart monitor, and a tracer dye following one dose.

_Source: `day-18-actuator-logging.md` and `day-18-practice-problems.md`_

**351. What does Spring Boot Actuator expose over HTTP by default, and how do you change it?**
<details><summary>Answer</summary>

Only `health` (over HTTP and JMX). Use `management.endpoints.web.exposure.include=health,info,prometheus` (or `*`) and `exclude` (which wins over include). Quote `"*"` in YAML. Every exposed endpoint is a potential leak, so expose the minimum and secure the rest.

</details>

**352. Exposure vs access for actuator endpoints?**
<details><summary>Answer</summary>

Access (`management.endpoint.<id>.access` = `none`, `read-only`, `unrestricted`; `management.endpoints.access.default`; capped by `management.endpoints.access.max-permitted`) decides whether the endpoint exists and allows writes; inaccessible endpoints are removed. Exposure decides whether an accessible endpoint is reachable over HTTP or JMX. All endpoints are unrestricted by default except `shutdown` and `heapdump`.

</details>

**353. How do you secure actuator endpoints?**
<details><summary>Answer</summary>

Expose few; put them on an internal management port (`management.server.port`); define a `SecurityFilterChain` with `securityMatcher(EndpointRequest.toAnyEndpoint())` and role rules. If Spring Security is present and you define no chain, Boot secures every actuator endpoint except `/health`. CSRF makes POSTs to `loggers`/`shutdown` fail with 403 under default security.

</details>

**354. How is the overall health status computed and mapped to HTTP?**
<details><summary>Answer</summary>

Each `HealthIndicator` returns a status; the aggregator picks the first in the order DOWN, OUT_OF_SERVICE, UP, UNKNOWN (statuses it doesn't know are ignored; none known → UNKNOWN). DOWN and OUT_OF_SERVICE map to 503, everything else to 200. Custom statuses need `management.endpoint.health.status.order` and `...status.http-mapping.<status>`.

</details>

**355. Liveness vs readiness probes?**
<details><summary>Answer</summary>

Liveness: "is the process healthy, or should Kubernetes restart it?" — must not depend on external systems. Readiness: "should traffic be sent here now?" — refusing during startup, warm-up and graceful shutdown, and may include dependencies this instance needs. Boot exposes them as `/actuator/health/liveness` and `/readiness` (and `/livez`, `/readyz` with `probes.add-additional-paths=true`).

</details>

**356. Why must the database never be in the liveness group?**
<details><summary>Answer</summary>

When the shared database goes down, every pod fails liveness and Kubernetes restarts all of them, repeatedly; recovery is slower and the restarted pods hammer the database when it returns. A database problem should at most make pods unready, never restart them.

</details>

**357. How do you write a custom health indicator, and what's its id?**
<details><summary>Answer</summary>

A bean implementing `HealthIndicator` (Boot 4 package `org.springframework.boot.health.contributor`) returning `Health.up()` or `Health.down().withDetail(...)`. The id is the bean name without the `HealthIndicator` suffix (`paymentGatewayHealthIndicator` → `paymentGateway`). Keep it fast with timeouts; Boot warns about indicators slower than 10 s.

</details>

**358. What do `show-details` and `show-components` control?**
<details><summary>Answer</summary>

How much of the health response is shown: `never` (default), `when-authorized` (users in `management.endpoint.health.roles`, or any authenticated user if no roles), `always`. Hiding details stops leaking connection strings and versions.

</details>

**359. SLF4J vs Logback, and what does Boot use by default?**
<details><summary>Answer</summary>

SLF4J is the logging API your code calls; Logback is the implementation Boot uses by default (with bridges routing JUL, Commons Logging and Log4j into it). Levels: TRACE < DEBUG < INFO < WARN < ERROR (OFF disables); Logback has no FATAL, Boot maps it to ERROR. Default root level INFO.

</details>

**360. How is a logger's effective level found, and what are log groups?**
<details><summary>Answer</summary>

From the nearest configured ancestor by whole dotted segments (`com.example` covers `com.example.orders.Api`), else `logging.level.root`. Groups set several loggers at once: `logging.group.tomcat=org.apache.catalina,...` then `logging.level.tomcat=trace`; predefined `web` and `sql` (`org.springframework.jdbc.core`, `org.hibernate.SQL`).

</details>

**361. Why use `{}` placeholders, and how do you log an exception?**
<details><summary>Answer</summary>

`log.debug("Order {}", order)` formats only if DEBUG is enabled; concatenation always builds the string. Pass the exception as the last argument, not consumed by a placeholder: `log.error("Payment {} failed", id, e)` prints the stack trace; `"... failed: {}", id, e` prints only `e.toString()`. Log once, where the error is handled.

</details>

**362. How does Boot write and rotate log files?**
<details><summary>Answer</summary>

Console only by default. `logging.file.name` (wins) or `logging.file.path` enable a file; Logback rotates at `logging.logback.rollingpolicy.max-file-size` (10 MB) and keeps `max-history` (7) archives, with `total-size-cap` and `file-name-pattern`. Prefer `logback-spring.xml` for custom config (adds `<springProfile>`). In containers, log JSON to stdout.

</details>

**363. How do you change a log level in production without restarting?**
<details><summary>Answer</summary>

POST `{"configuredLevel":"DEBUG"}` to `/actuator/loggers/com.example.orders` (endpoint exposed and secured); POST `null` to reset. It affects one instance until restart; switch it back after diagnosing.

</details>

**364. What is the MDC, and what are its two classic bugs?**
<details><summary>Answer</summary>

A per-thread map (`ThreadLocal`) whose entries are added to every log line on that thread (traceId, userId). Bugs: (1) not clearing it in `finally` on pooled threads leaks one request's id into the next request's logs; (2) work on another thread (`@Async`, executors, `CompletableFuture`) starts without it unless a `TaskDecorator`/context propagation copies it.

</details>

**365. Why structured (JSON) logging, and how do you turn it on in Boot?**
<details><summary>Answer</summary>

Fields are queryable without fragile regexes, multi-line stack traces stay in one event, MDC entries and `addKeyValue` pairs become fields, and escaping prevents log injection. `logging.structured.format.console=ecs` (or `gelf`, `logstash`; also `.file`).

</details>

**366. Counter, gauge, timer, distribution summary?**
<details><summary>Answer</summary>

Counter: only increases (events; read with `rate()`). Gauge: current value sampled on demand (queue size). Timer: count, total time and max of events, optionally histogram buckets. DistributionSummary: like a timer for non-time sizes (bytes, items). Register through the injected `MeterRegistry`, not static `Metrics`.

</details>

**367. What is metric cardinality, and how do you keep it under control?**
<details><summary>Answer</summary>

The number of distinct tag-value combinations; each is a time series. Use bounded tags only (method, status, URI **template**, outcome, region); never user ids, order ids, raw paths or exception messages. Use `MeterFilter` or `management.metrics.enable.<prefix>=false` to drop meters; put high-cardinality detail in logs and traces.

</details>

**368. Why can't you average percentiles, and what do you do instead?**
<details><summary>Answer</summary>

A percentile describes one distribution; averaging two instances' p99s doesn't give the p99 of the combined traffic and hides the bad instance. Publish histogram buckets (`management.metrics.distribution.percentiles-histogram.<meter>=true`, SLO buckets with `slo`) and compute `histogram_quantile(0.99, sum by (le)(rate(..._bucket[5m])))`.

</details>

**369. How does Prometheus `rate()` handle an application restart?**
<details><summary>Answer</summary>

A counter value lower than the previous one is treated as a reset, and the new value counts as fresh increase, so the rate never goes negative. Timers expose `_count`, `_sum`, `_max` (and `_bucket`); mean latency = `rate(_sum)/rate(_count)`.

</details>

**370. How does distributed tracing work in Boot, and what's the default sampling?**
<details><summary>Answer</summary>

Micrometer Tracing (OpenTelemetry or Brave) creates spans for incoming and outgoing calls, propagates context in the W3C `traceparent` header (version-traceId-parentSpanId-flags), puts `traceId`/`spanId` in the MDC (logs show `[traceId-spanId]`) and exports spans (OTLP via `spring-boot-starter-opentelemetry`, Zipkin). Boot samples 10% by default (`management.tracing.sampling.probability`); the decision is made at the root and followed by children.

</details>

## Backend Day 19: Caching, scheduling, async and events  
> **In one line:** caching remembers answers, `@Async` hands work to a pool, `@Scheduled` follows a timetable, events announce what happened; bound every resource, choose keys and phases deliberately, and assume several instances.
>
> **Picture:** a busy café: the menu board, the runners, the cleaning rota and the bell that rings when coffee is ready.

_Source: `day-19-caching-scheduling-async-events.md` and `day-19-practice-problems.md`_

**371. How does `@Cacheable` work, and what turns it on?**
<details><summary>Answer</summary>

`@EnableCaching` makes Spring wrap the bean in a proxy. On each call the proxy builds a key, looks in the named cache, and on a hit returns the stored value without running the method; on a miss it runs the method and stores the result (unless `unless` vetoes it). Calls from inside the same class skip the proxy and aren't cached.

</details>

**372. What is Spring's default cache key?**
<details><summary>Answer</summary>

`SimpleKeyGenerator`: no parameters → `SimpleKey.EMPTY`; one parameter → the parameter itself; several → a `SimpleKey` of all of them. The method name isn't included, so two methods sharing a cache name collide on equal keys. Use separate caches or an explicit `key`.

</details>

**373. `@Cacheable` vs `@CachePut` vs `@CacheEvict`?**
<details><summary>Answer</summary>

`@Cacheable` skips the method on a hit. `@CachePut` always runs the method and stores the result. `@CacheEvict` removes one key, or every entry with `allEntries = true`, after the method succeeds (or before it with `beforeInvocation = true`).

</details>

**374. `condition` vs `unless` on `@Cacheable`?**
<details><summary>Answer</summary>

`condition` is evaluated before the call; if false there's no lookup and no store. `unless` is evaluated after the call, can use `#result`, and only prevents storing. Without `unless = "#result == null"`, null results are cached and served as hits.

</details>

**375. Which cache provider does Spring Boot pick?**
<details><summary>Answer</summary>

With no `CacheManager` bean it checks, in order: Generic, JCache, Hazelcast, Infinispan, Couchbase, Redis, Caffeine, Cache2k, and finally Simple (an unbounded `ConcurrentHashMap`, not for production). `spring.cache.type` forces one; `none` disables caching.

</details>

**376. Caffeine or Redis for caching?**
<details><summary>Answer</summary>

Caffeine is in-process (nanosecond reads, bounded with `spring.cache.caffeine.spec=maximumSize=...,expireAfterWrite=...`) but each pod has its own copy. Redis is shared and survives restarts (`spring.cache.redis.time-to-live`) but costs a network hop and serialisation. Often a small local cache sits in front of Redis.

</details>

**377. `expireAfterWrite` vs `expireAfterAccess`?**
<details><summary>Answer</summary>

After write: the entry dies a fixed time after it was stored, however often it's read, which caps staleness. After access: it dies only after a period without reads, so hot entries can stay (and be stale) forever. `refreshAfterWrite` reloads in the background while serving the old value.

</details>

**378. What is a cache stampede, and how do you prevent it?**
<details><summary>Answer</summary>

When a hot key expires, all concurrent requests miss and recompute it at once. Prevent it with `@Cacheable(sync = true)` (one loader per key per JVM, the others wait), refresh-ahead, jittered TTLs, or a distributed lock around very expensive loads.

</details>

**379. How do you keep cached data consistent with the database?**
<details><summary>Answer</summary>

Evict on every write path (API, admin, imports, direct DB changes via messages), always keep a TTL as a safety net, prefer eviction to `@CachePut`, cache DTOs rather than entities, and with several pods use a shared cache or broadcast evictions. A slow reader can still put an old value back after an eviction (the stale-write race); a TTL or a delayed second eviction limits it.

</details>

**380. How does `@Async` work, and what may it return?**
<details><summary>Answer</summary>

`@EnableAsync` creates a proxy that submits the call to an executor and returns immediately. Return `void` (errors go to the `AsyncUncaughtExceptionHandler`) or `CompletableFuture`/`Future` (errors are stored in the future). Any other return type gives the caller `null`. Self-invocation and private methods run synchronously.

</details>

**381. Which executor runs `@Async` methods in Spring Boot 4?**
<details><summary>Answer</summary>

`@Async("name")` picks a bean; otherwise an `AsyncConfigurer`'s executor; otherwise Boot's `applicationTaskExecutor`: a `ThreadPoolTaskExecutor` (8 core threads, unbounded queue, names `task-N`), or a virtual-thread `SimpleAsyncTaskExecutor` when `spring.threads.virtual.enabled=true`. Defining your own `Executor` bean makes Boot's back off unless `spring.task.execution.mode=force`.

</details>

**382. In what order does a thread pool use core threads, the queue and max threads?**
<details><summary>Answer</summary>

New task: start a thread if below core size; else queue it if there's room; else start an extra thread if below max size; else reject (`TaskRejectedException` in Spring). With an unbounded queue the max size is never used, so set `spring.task.execution.pool.queue-capacity`.

</details>

**383. Does `@Async` code see the caller's transaction, MDC and logged-in user?**
<details><summary>Answer</summary>

No: all three are ThreadLocal-bound. The async method runs outside the caller's transaction (it may not even see uncommitted rows), without MDC values and without the security context unless you propagate them (`TaskDecorator`, `spring.task.execution.propagate-context`, `DelegatingSecurityContextAsyncTaskExecutor`). Pass ids as arguments and trigger after commit when needed.

</details>

**384. `fixedDelay` vs `fixedRate` vs `cron`?**
<details><summary>Answer</summary>

fixedDelay: start N after the previous run ends (good for polling). fixedRate: start every N from the previous start; late runs start back to back to catch up, without overlapping. cron: six fields with seconds first, evaluated in `zone` (or the server's zone); the next time is computed after the run completes, so missed slots are skipped. Default unit is milliseconds (`timeUnit` changes it).

</details>

**385. Why do my scheduled jobs delay each other?**
<details><summary>Answer</summary>

Boot's `ThreadPoolTaskScheduler` has one thread by default, so a long job blocks all others. Raise `spring.task.scheduling.pool.size`, or have long jobs hand their work to an executor. With virtual threads Boot uses a `SimpleAsyncTaskScheduler`, which ignores the pool settings.

</details>

**386. How do you make a `@Scheduled` job run once in a cluster?**
<details><summary>Answer</summary>

Every instance runs every scheduled method. Use a distributed lock such as ShedLock (`@SchedulerLock(name, lockAtMostFor, lockAtLeastFor)` with a shared lock table), a single dedicated runner, a Kubernetes CronJob, or clustered Quartz, and make the job idempotent anyway.

</details>

**387. How does a Spring cron expression treat day-of-month and day-of-week?**
<details><summary>Answer</summary>

Spring's `CronExpression` checks every field, so both must match: `0 0 0 13 * FRI` is only Friday the 13th (Unix cron would OR them). Days of week are 0–7 (0 and 7 are Sunday) or `MON`–`SUN`; macros like `@daily` and `@hourly` exist. Test with `CronExpression.parse(...).next(...)`.

</details>

**388. Are Spring application events synchronous?**
<details><summary>Answer</summary>

Yes by default: `publishEvent` calls matching listeners on the same thread, in `@Order` order, inside the publisher's transaction, and returns afterwards; a listener's exception propagates to the publisher and later listeners don't run. A listener's return value is published as a new event. `@Async` listeners run on an executor and their exceptions don't reach the publisher.

</details>

**389. What does `@TransactionalEventListener` do, and what if there's no transaction?**
<details><summary>Answer</summary>

It parks the listener until a transaction phase: AFTER_COMMIT (default), BEFORE_COMMIT (an exception rolls back), AFTER_ROLLBACK or AFTER_COMPLETION. After-phase exceptions are only logged. Published with no active transaction, the listener isn't called unless `fallbackExecution = true`. DB writes in it need `@Transactional(propagation = REQUIRES_NEW)` (Spring 6.1+ rejects plain `@Transactional` there).

</details>

**390. After-commit listener or transactional outbox?**
<details><summary>Answer</summary>

An after-commit listener runs only if the data committed, but its side effect is lost if the process dies between commit and listener, or if the listener fails. An outbox row written in the same transaction survives crashes and is published later by a relay (at least once), so receivers must be idempotent. Use the outbox for side effects that must happen.

</details>

## Backend Day 20: Microservices and messaging  
> **In one line:** every remote call needs a timeout, a retry policy, a breaker and a bulkhead, and every message can arrive twice, late or out of order unless you design for it.
>
> **Picture:** a market of separate food stalls: runners carry orders between them, runners get lost, and sometimes a dish is made twice.

_Source: `day-20-microservices-messaging.md` and `day-20-practice-problems.md`_

**391. What changes when a method call becomes a call to another service?**
<details><summary>Answer</summary>

It can be slow, fail, or succeed without you knowing (the response was lost), and there's no shared transaction. Design every call to be bounded (timeouts), careful (safe retries), self-protecting (breakers, bulkheads) and repeatable (idempotency).

</details>

**392. Connect timeout vs read timeout, and how do you set them in Boot 4?**
<details><summary>Answer</summary>

Connect: the longest wait to open the TCP connection. Read/response: the longest wait for the answer. `spring.http.clients.connect-timeout`/`read-timeout` for every client; `spring.http.serviceclient.<group>.read-timeout` for one HTTP service group.

</details>

**393. What happens on the server when the client times out?**
<details><summary>Answer</summary>

Usually nothing stops: the server keeps working and may complete the action (reserve stock, charge a card). A timeout only ends your wait, so non-idempotent calls need idempotency keys, and deadlines should travel with the request.

</details>

**394. What is a deadline budget?**
<details><summary>Answer</summary>

The edge sets a deadline; each hop uses `timeout = min(own default, remaining − margin)` and skips the call when nothing is left. Fixed per-hop timeouts can finish after the client has gone; a budget fails before the deadline instead.

</details>

**395. Which failures should be retried?**
<details><summary>Answer</summary>

Transient ones: timeouts, connection resets, 502/503/504, and 429 after `Retry-After`, only on idempotent operations or with an idempotency key. Never 400/404/422 or validation errors; usually not 500 bugs.

</details>

**396. What are Spring Framework 7's `@Retryable` defaults?**
<details><summary>Answer</summary>

Enabled by `@EnableResilientMethods`: any exception, `maxRetries = 3` (4 attempts), 1 s delay; `includes`/`excludes` also match nested causes; `multiplier`, `maxDelay` and `jitter` shape waits. The caller sees the last exception. Retry wraps `@Transactional`, so each attempt gets a new transaction.

</details>

**397. Why add jitter, and why retry at only one layer?**
<details><summary>Answer</summary>

Without jitter, every client retries at the same instant and knocks the recovering service over again. Retries multiply across layers: 3 attempts at each of 3 layers is 27 calls per click. Retry close to the dependency; everyone else fails fast.

</details>

**398. Explain the circuit breaker's three states.**
<details><summary>Answer</summary>

CLOSED records results in a sliding window and opens when, after `minimumNumberOfCalls`, the failure (or slow-call) rate is at or above the threshold. OPEN rejects calls at once for `waitDurationInOpenState`. HALF_OPEN lets a few trial calls through; their failure rate decides CLOSED or OPEN again.

</details>

**399. Resilience4j circuit breaker defaults?**
<details><summary>Answer</summary>

failureRateThreshold 50%, slidingWindowType COUNT_BASED, slidingWindowSize 100, minimumNumberOfCalls 100, waitDurationInOpenState 60 s, permittedNumberOfCallsInHalfOpenState 10, slowCallDurationThreshold 60 s with slowCallRateThreshold 100%. Too cautious for low-traffic dependencies, so tune them.

</details>

**400. What is a bulkhead, and how does `@ConcurrencyLimit` behave?**
<details><summary>Answer</summary>

A per-dependency cap on concurrent calls (semaphore or own pool), so one slow dependency can't take every thread. `@ConcurrencyLimit(n)` makes extra callers wait by default; a rejecting bulkhead returns a fallback at once, which keeps latency flat.

</details>

**401. How do idempotency keys work?**
<details><summary>Answer</summary>

The client creates one key per logical operation and sends it on every retry. The server claims it atomically (a unique key), does the work and stores the response; repeats get the stored response, the same key with a different body gets 422, and keys expire after a retention period.

</details>

**402. How does Kafka choose a partition for a keyed record?**
<details><summary>Answer</summary>

`toPositive(murmur2(keyBytes)) % numPartitions` (Kafka's `BuiltInPartitioner.partitionForKey`). The same key always goes to the same partition, which keeps its order; records without a key are spread by the sticky partitioner. Adding partitions moves most keys.

</details>

**403. What guarantees does Kafka give about order?**
<details><summary>Answer</summary>

Only within one partition. To keep events for one order in order, key them by order id; adding partitions, mixed partitioners, retry topics and dead-lettering can still reorder events, so consumers should check state transitions.

</details>

**404. How does a consumer group divide the work?**
<details><summary>Answer</summary>

Members with the same `group.id` share the partitions; each partition goes to exactly one member, and extra members sit idle. Different groups each get every message. Offsets are committed per group and partition; lag = log end − committed.

</details>

**405. What triggers a rebalance, and why does it cause duplicates?**
<details><summary>Answer</summary>

A member joining or leaving, missing heartbeats (`session.timeout.ms`), or not calling `poll()` within `max.poll.interval.ms` (300 s by default). The new owner resumes from the last committed offset, so records processed but not yet committed are delivered again.

</details>

**406. At-most-once vs at-least-once vs exactly-once?**
<details><summary>Answer</summary>

Commit before processing: a crash loses the record (at-most-once). Commit after: a crash repeats it (at-least-once, the normal choice; Spring's default `AckMode.BATCH` can repeat a whole batch). Kafka transactions give exactly-once only for Kafka-to-Kafka; external side effects need idempotent consumers.

</details>

**407. What does Spring Kafka's `DefaultErrorHandler` do by default?**
<details><summary>Answer</summary>

It seeks back and redelivers the failed record with `FixedBackOff(0, 9)` (10 attempts, no wait), then the default recoverer logs and skips it, so the record is lost. Fatal errors such as `DeserializationException` skip retries. The partition is blocked while retrying.

</details>

**408. How do you set up dead-letter handling?**
<details><summary>Answer</summary>

A `DefaultErrorHandler` bean with a `DeadLetterPublishingRecoverer` and a short back-off such as `FixedBackOff(1000, 2)`; records go to `<topic>-dlt` on the same partition with exception headers. Add `addNotRetryableExceptions(...)` for validation errors, an `ErrorHandlingDeserializer` for bad bytes, and alerts plus a replay tool.

</details>

**409. What is the transactional outbox, and why is it needed?**
<details><summary>Answer</summary>

`save(order); kafka.send(event)` can lose or invent events because the two writes don't share a transaction. Instead, write the event to an `outbox` table in the same transaction, and let a relay (polling or CDC) publish it at least once; consumers deduplicate by event id (the inbox).

</details>

**410. What is a saga, and what are the rules for compensations?**
<details><summary>Answer</summary>

A business transaction made of local steps across services; on failure, completed steps are undone in reverse order by compensating actions (refund, release stock). Compensations must be idempotent and retried, the saga state is persisted, and if one can't succeed the saga stops in a visible NEEDS_ATTENTION state. Orchestration uses one coordinator, choreography uses events.

</details>

## Backend Day 21: Docker and deployment  
> **In one line:** a good deployment is a small layered image, a JVM sized for its container, honest probes, and a shutdown that finishes in-flight work before the kubelet's grace period ends.
>
> **Picture:** moving house with labelled boxes: heavy furniture first, fragile things last, and the old house is only locked after everyone has walked out.

_Source: `day-21-docker-deploy.md` and `day-21-practice-problems.md`_

**411. Why does the order of Dockerfile steps matter?**
<details><summary>Answer</summary>

Each step's cache key includes the layer below it, so the first changed step and every step after it run again. Put rarely changing things (JRE, dependencies) first and the frequently changing application code last.

</details>

**412. What layers does a Spring Boot layered jar have, and how do you extract them?**
<details><summary>Answer</summary>

`dependencies`, `spring-boot-loader`, `snapshot-dependencies`, `application` (least to most likely to change). Extract with `java -Djarmode=tools -jar app.jar extract --layers --destination extracted`, then `COPY` each folder in that order.

</details>

**413. Is a rebuilt layer always pushed again?**
<details><summary>Answer</summary>

No. Registries store layers by content digest; a `COPY` of unchanged files reproduces the same digest and isn't uploaded. `RUN` steps usually produce different bytes (timestamps, downloads), so they are pushed again.

</details>

**414. You delete a secret file in a later Dockerfile step. Is it gone?**
<details><summary>Answer</summary>

Only from the merged view. The earlier layer still contains it and anyone who pulls the image can extract it. Use BuildKit secret mounts (`RUN --mount=type=secret`) or a build stage that isn't shipped.

</details>

**415. What are buildpacks in Spring Boot?**
<details><summary>Answer</summary>

`mvn spring-boot:build-image` or `gradle bootBuildImage` builds an OCI image with Cloud Native Buildpacks: no Dockerfile, a layered image, a memory calculator for the JVM, and an easy base-image rebuild.

</details>

**416. Why is shell-form `ENTRYPOINT java -jar app.jar` a problem?**
<details><summary>Answer</summary>

The shell is PID 1 and doesn't forward SIGTERM to java, so Spring's graceful shutdown never runs; the kubelet waits the grace period and then SIGKILLs (exit 137). Use exec form `ENTRYPOINT ["java","-jar","app.jar"]` or `exec java ...` in a script.

</details>

**417. What do exit codes 143 and 137 mean?**
<details><summary>Answer</summary>

128 + signal: 143 = SIGTERM (a normal stop, usually clean), 137 = SIGKILL (killed: grace period exceeded or the OOM killer). 137 with `OOMKilled` in `kubectl describe` means the container passed its memory limit.

</details>

**418. How does graceful shutdown work in Spring Boot?**
<details><summary>Answer</summary>

On by default for embedded servers: on SIGTERM the server stops accepting new requests and waits for active ones, up to `spring.lifecycle.timeout-per-shutdown-phase` (default 30 s). `server.shutdown=immediate` turns it off.

</details>

**419. Why add a preStop sleep in Kubernetes?**
<details><summary>Answer</summary>

Removing the pod from Service endpoints happens in parallel with SIGTERM. Without a short delay the app closes its listener while load balancers still send traffic, giving 502s/connection refused. `preStop: sleep` (or an exec sleep) keeps it serving for a few seconds.

</details>

**420. What must fit inside `terminationGracePeriodSeconds`?**
<details><summary>Answer</summary>

preStop time + Spring's shutdown phase timeout + closing resources. The default grace period is 30 s; after it the kubelet sends SIGKILL. So with a 10 s preStop and a 30 s phase timeout, raise the grace period to about 45 s.

</details>

**421. How much heap does the JVM take in a container by default?**
<details><summary>Answer</summary>

`MaxRAMPercentage` defaults to 25% of the container limit: 512 MB gives a 128 MB heap. Raise it (often 50–75%) but leave room for metaspace, thread stacks, code cache, direct buffers and GC overhead.

</details>

**422. Which garbage collector does the JVM choose in a small container?**
<details><summary>Answer</summary>

With fewer than 2 CPUs or less than about 1792 MB it isn't a 'server-class machine' and picks Serial GC; otherwise G1. Set `-XX:+UseG1GC` (or another collector) explicitly if you care.

</details>

**423. Liveness vs readiness vs startup probe?**
<details><summary>Answer</summary>

Liveness: 'am I broken beyond repair?' (failure restarts the container). Readiness: 'can I take traffic now?' (failure removes the pod from endpoints). Startup: holds back the other probes until a slow start finishes.

</details>

**424. Why must liveness not check the database?**
<details><summary>Answer</summary>

If the database goes down, every pod fails liveness and gets restarted, which doesn't fix the database and adds a restart storm. Put external dependencies in readiness (or nowhere) and keep liveness about the app's own state.

</details>

**425. Which endpoints does Boot give for probes?**
<details><summary>Answer</summary>

`/actuator/health/liveness` and `/actuator/health/readiness` (enabled automatically on Kubernetes); `management.endpoint.health.probes.add-additional-paths=true` also serves `/livez` and `/readyz` on the main port.

</details>

**426. How does `SPRING_DATASOURCE_URL` map to a property?**
<details><summary>Answer</summary>

Relaxed binding: dots become `_`, dashes are removed, letters uppercase, `[n]` becomes `_n`. So `spring.datasource.url` ← `SPRING_DATASOURCE_URL`, `my.list[0]` ← `MY_LIST_0`. A dash in the variable name doesn't bind. Lower-case names and the legacy form (`MY_PROP_NAME` for `my.prop-name`) also work, but only the documented form is the convention, and the legacy one loses to it.

</details>

**427. How do you mount Kubernetes secrets as Spring properties?**
<details><summary>Answer</summary>

Mount the Secret as files and use `spring.config.import=optional:configtree:/etc/config/`: each file name becomes a property name and its content the value, so secrets don't appear in env dumps.

</details>

**428. maxSurge vs maxUnavailable?**
<details><summary>Answer</summary>

maxSurge: extra pods allowed above the replica count during a rollout (faster, needs spare capacity). maxUnavailable: pods allowed below it (saves resources, lowers capacity). `maxUnavailable: 0` keeps full capacity.

</details>

**429. How do you rename a column with zero downtime?**
<details><summary>Answer</summary>

Expand/contract: add the new column (and write both), deploy code that reads the new one, backfill, and drop the old column only when no running or rollback version uses it. A one-step rename breaks the old pods mid-rollout.

</details>

**430. What is a canary release, and what makes its judgement trustworthy?**
<details><summary>Answer</summary>

Send a small share of traffic to the new version and compare it to the baseline on the same traffic. Wait for enough requests, compare error rate and latency with both relative and absolute thresholds, then promote step by step or roll back.

</details>

## Backend Day 22: master sheet and production scenarios  
> **In one line:** incidents are chains of small gaps: find the saturated resource, mitigate first, then fix the cause and add the safeguard that was missing.
>
> **Picture:** an accident investigator's binder: no single broken part, but small gaps that lined up on one bad day.

_Source: `day-22-master-sheet-production-scenarios.md` and `day-22-practice-problems.md`_

**431. What are the five steps of the incident method?**
<details><summary>Answer</summary>

Scope (what, who, since when), evidence (metrics → traces → logs → dumps), mitigate (roll back, flag off, shed load), fix the real cause, prevent (a test, an alert, a limit, a runbook). Ask "what changed?" first and look at saturation first.

</details>

**432. State Little's law and one way to use it.**
<details><summary>Answer</summary>

In flight = arrival rate × time in the system (L = λW). 300 requests/s holding a connection for 20 ms keep 6 connections busy on average, so a pool of 10 leaves headroom for bursts.

</details>

**433. What is the throughput ceiling of a pool of 10 connections with 50 ms hold time?**
<details><summary>Answer</summary>

10 / 0.05 s = 200 requests per second. Above that the queue grows without limit until requests hit the 30 s `connection-timeout`.

</details>

**434. Why does latency explode near 100% utilisation even with no errors?**
<details><summary>Answer</summary>

Queueing: when arrivals exceed capacity even briefly, a queue forms, and bursty traffic makes that happen long before average utilisation reaches 100%. Keep bottlenecks well below 100% at peak.

</details>

**435. How is a nearest-rank percentile computed?**
<details><summary>Answer</summary>

Sort the n values and take the one at position ⌈p/100 × n⌉ (1-based). With fewer than 100 values, p99 is the maximum.

</details>

**436. Why can't you average p99s across pods?**
<details><summary>Answer</summary>

Pods carry different traffic, so the mean of their p99s is neither the fleet's p99 nor a bound on it. Sum the histogram buckets first, then compute the percentile (`histogram_quantile` over `sum by (le)`).

</details>

**437. What is the tail at scale?**
<details><summary>Answer</summary>

A page that waits for n parallel calls is slow if any of them is: `1 − (1 − p)ⁿ`. Ten calls that are each slow 1% of the time make about 9.6% of pages slow.

</details>

**438. How does a slow dependency take down endpoints that never call it?**
<details><summary>Answer</summary>

Each call holds a request thread while it waits. Without a timeout, all threads end up waiting for the slow dependency and every other request is rejected (a cascading failure).

</details>

**439. Timeout vs bulkhead vs circuit breaker in a cascade?**
<details><summary>Answer</summary>

A timeout limits how long each call holds a thread; a bulkhead limits how many threads can wait on one dependency; a circuit breaker stops calling it for a while so it can recover.

</details>

**440. What is an error budget for 99.9% over 30 days?**
<details><summary>Answer</summary>

0.1% of requests may fail: about 43 minutes of total outage, or 30,000 failures at 1,000,000 requests a day.

</details>

**441. What is the burn rate?**
<details><summary>Answer</summary>

Current error rate divided by the allowed error rate. 0.1% errors at a 99.9% SLO is burn rate 1 (the budget lasts the window); 5% is burn rate 50 (gone in about 14 hours).

</details>

**442. Which burn-rate alerts does the SRE Workbook recommend?**
<details><summary>Answer</summary>

Page at 2% of the budget in 1 hour (burn rate 14.4) or 5% in 6 hours (burn rate 6); ticket at 10% in 3 days (burn rate 1). Each long window has a short window 1/12 its length, and both must exceed the threshold.

</details>

**443. Why add a short window to a burn-rate alert?**
<details><summary>Answer</summary>

A long window keeps firing long after errors stop (up to an hour for a 1-hour window). Requiring the short window too makes the alert stop about 5 minutes after recovery.

</details>

**444. Why do fixed-interval retries make recovery worse?**
<details><summary>Answer</summary>

All clients fail together and retry together, so each wave hits the recovering server far above capacity, and overload makes it even less efficient. Exponential backoff alone keeps them in lockstep; jitter spreads them out.

</details>

**445. Why might scaling out the app make an incident worse?**
<details><summary>Answer</summary>

If the database is the bottleneck, more pods mean more connections and more concurrent queries against it. Find the saturated resource before scaling anything.

</details>

**446. Customers were charged twice after timeouts. What's the chain and the fix?**
<details><summary>Answer</summary>

The provider was slow, the client timed out and retried, and there was no idempotency key or unique constraint, so both captures succeeded. Fix: an idempotency key, a unique `(order_id, kind)` constraint, retries only on safe errors, reconciliation.

</details>

**447. Pods are `OOMKilled` after adding `@Cacheable`. Likely chain?**
<details><summary>Answer</summary>

No cache library, so Boot used the Simple cache (unbounded, no expiry), plus `-Xmx` equal to the container limit, so heap plus non-heap passes the limit. Fix: Caffeine with a size and TTL, `MaxRAMPercentage` about 70.

</details>

**448. Why should incident responders reach for feature flags first?**
<details><summary>Answer</summary>

Turning a code path off takes seconds and needs no deploy or rollback, so users stop suffering while you investigate.

</details>

**449. What goes into a blameless postmortem?**
<details><summary>Answer</summary>

Timeline, impact, detection (how and how fast), the chain of causes (what allowed it, not who), what went well, and actions with owners and dates.

</details>

**450. Name five defaults that cause production surprises.**
<details><summary>Answer</summary>

Tomcat 200 threads; Hikari 10 connections with a 30 s wait; the Simple cache (unbounded); `@Async`'s unbounded queue; Kafka's error handler (10 attempts, then log); 30 s grace period; 25% heap.

</details>
