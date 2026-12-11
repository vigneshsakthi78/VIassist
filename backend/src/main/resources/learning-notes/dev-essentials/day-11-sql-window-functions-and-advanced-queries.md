# Dev Essentials Day 11: SQL Window Functions and Advanced Queries (ranking, running totals, frames, LAG/LEAD, top-N per group, dedupe, gaps and islands, CTEs and recursive CTEs, pivots, medians, anti-joins, upserts, and how MySQL 8 differs)

**Goal:**
- Understand a **window function**: a calculation over a set of rows related to the current row, that **keeps every row** (unlike `GROUP BY`, which collapses them).
- Know every part of `OVER (PARTITION BY ... ORDER BY ... frame)` and the **default frame trap** (running totals that jump on ties, `LAST_VALUE` that returns the current row).
- Use the ranking functions (`ROW_NUMBER`, `RANK`, `DENSE_RANK`, `PERCENT_RANK`, `CUME_DIST`, `NTILE`) and the value functions (`LAG`, `LEAD`, `FIRST_VALUE`, `LAST_VALUE`, `NTH_VALUE`).
- Solve the classic problems: **top-N per group**, **dedupe** (keep the latest row), **running totals and moving averages**, **percent of total**, **gaps and islands** (streaks), **hierarchies with recursive CTEs**, calendars, pivots, medians, `NOT IN` vs `NOT EXISTS`, upserts.
- Ready for: "Second-highest salary per department?", "RANK vs DENSE_RANK vs ROW_NUMBER?", "Running total?", "Delete duplicates keeping one?", "Longest login streak?", "What is a CTE? A recursive CTE?", "Window function vs GROUP BY?", "Why can't I use a window function in WHERE?".

**How this relates to the others:** [Day 10](day-10-sql-tuning-with-explain.md) covered indexes and `EXPLAIN` (Section 9 here shows the plan of a window query); [Day 17](INDEX.md) does aggregations in Elasticsearch; the [Java DSA track](../java-dsa/INDEX.md) has the prefix-sum and sliding-window ideas the lab uses.

**How this was verified, honestly:**
- **There is no MySQL server on the box.** Every query was run with **real SQLite 3.46.1** (Python 3.13's `sqlite3` module) on 9 Dec 2026, IST. SQLite and MySQL 8 share the standard window-function syntax, but not everything: **every statement about what MySQL supports, its versions and settings is from memory, not run on the box**, and each one is labelled (Section 10 lists the differences).
- `sqllab.py` runs 14 queries, 2 query plans and 11 feature probes on small fixed tables; 6 runs gave the same output (md5 `a6a55cbd`); the pasted output is a 7th run.
- `WindowLab` is one Java file with no libraries that implements 19 window functions/frames by hand (partitioning, sorting, peer groups, prefix sums). Same output on 6 runs (md5 `8774edef`); the pasted output is a 7th run.
- **Independent checks** (`xcheck.py`, seed 2111): 250 random tables (1–9 rows, 1–3 partitions, many tied `ORDER BY` values, negative numbers) × 19 functions = **4,750 cases**. Java vs **real SQLite** running the same window SQL: **0 differ**. Java vs a brute-force Python model that builds each row's frame from the SQL definition (no prefix sums): **0 differ**. A test of the test spoils 48 answers and the check detects exactly **48**.
- **What I changed after a run, disclosed:**
  - My first `sqllab.py` ranking query put `name` into the shared window's `ORDER BY` as a tie-breaker, so `RANK` and `DENSE_RANK` showed no ties at all, which hid the very difference the section is about; I gave `ROW_NUMBER` its own window with the tie-breaker and left `RANK`/`DENSE_RANK` on salary alone.
  - I removed trailing spaces from the printed tables.
  - After the first draft I added Section 9 (11 feature probes) so that the SQLite column of the comparison table in Section 10 is a real run, not memory.
  - In `WindowLab`, I first treated `LAST_VALUE` with the default frame as peer-dependent ("the last peer"); with unequal values among peers SQLite's answer would then depend on an undefined order, so before the check I gave it the `o, id` tie-breaker like the other order-sensitive functions (with a unique order it returns the current row, the trap Section 3 explains).

---

## 1. Words you need today
> **In one line:** a window function looks through a "window" of rows around the current row and writes its answer **next to** that row; nothing is collapsed.
>
> **Picture:** a class photo where each student holds a card with their rank in their own section: everyone is still in the photo, and each card is computed from their section.

- **Window function:** a function used with `OVER (...)`. **Aggregate as a window function:** `SUM`, `AVG`, `COUNT`, `MIN`, `MAX` with `OVER`.
- **Partition (`PARTITION BY`):** splits rows into groups; the window never crosses a partition. No `PARTITION BY` = one partition with all rows.
- **Window order (`ORDER BY` inside `OVER`):** the order inside each partition; it has nothing to do with the query's final `ORDER BY`.
- **Peers:** rows with equal window `ORDER BY` values. Ties.
- **Frame:** which rows of the partition the function sees for the current row. **`ROWS`** counts physical rows; **`RANGE`** uses the order value (so peers are always together); **`GROUPS`** counts peer groups (SQLite and PostgreSQL; not MySQL, from memory).
- **Frame bounds:** `UNBOUNDED PRECEDING`, `n PRECEDING`, `CURRENT ROW`, `n FOLLOWING`, `UNBOUNDED FOLLOWING`.
- **Default frame:** with `ORDER BY`: `RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW` (includes all peers of the current row); without `ORDER BY`: the whole partition.
- **CTE (common table expression):** `WITH name AS (SELECT ...)`, a named subquery for one statement. **Recursive CTE:** `WITH RECURSIVE`, a CTE that refers to itself (an anchor part `UNION ALL` a recursive part).
- **Top-N per group:** the N best rows in each group. **Dedupe:** keep one row per key. **Gaps and islands:** finding runs of consecutive values (islands) and the holes between them (gaps).
- **Pivot:** turn row values into columns. **Anti-join:** rows of A with no match in B (`NOT EXISTS`). **Upsert:** insert, or update if the key exists.

## 2. Window function vs GROUP BY, and when it runs
> **In one line:** `GROUP BY` gives one row per group; a window function gives every row plus a group-level fact; window functions are computed **after** `WHERE`, `GROUP BY` and `HAVING`, so you filter on them in an outer query.
>
> **Picture:** `GROUP BY` is the class average on the notice board; a window function is each student's report card that also prints the class average.

**The logical order of a SELECT** (standard SQL; MySQL and SQLite follow it):
1. `FROM` and `JOIN`s → 2. `WHERE` → 3. `GROUP BY` → 4. `HAVING` → 5. **window functions** → 6. `SELECT` list (aliases) → 7. `DISTINCT` → 8. `ORDER BY` → 9. `LIMIT`/`OFFSET`.
- So **`WHERE rn <= 2` doesn't work** on a window result in the same SELECT: wrap it in a CTE or subquery (`sqllab.py` Section 1). Some databases have `QUALIFY` for this (Snowflake, BigQuery, DuckDB, from memory); MySQL and SQLite don't.
- A window function **can** use `GROUP BY` results: `SUM(SUM(amount)) OVER ()` = the grand total next to each group's total.
- `WHERE` filters **before** the window: `WHERE dept = 'Backend'` then `RANK()` ranks only Backend people. To rank everyone but show only Backend, rank first in a CTE, then filter.

## 3. Frames: the part everyone gets wrong
> **In one line:** with an `ORDER BY` and no frame, the frame is `RANGE ... CURRENT ROW`, which **includes every peer** (so a running total jumps on ties) and **ends at the current row** (so `LAST_VALUE` returns the current row).
>
> **Picture:** a running scoreboard where everyone who finished at the same second is added at once (RANGE), versus one runner at a time (ROWS).

**Real SQLite output** (`sqllab.py` Section 2; day 2 has two sales):

| day | amount | `SUM() OVER (ORDER BY day)` | `... ORDER BY day, amount ROWS UNBOUNDED PRECEDING` |
|---|---|---|---|
| 1 | 100 | 100 | 100 |
| 2 | 60 | **300** | 160 |
| 2 | 140 | **300** | 300 |

- **Fix a running total:** add a tie-breaker to the window `ORDER BY` (`day, id`) and say `ROWS UNBOUNDED PRECEDING`. Or decide that per-day totals are what you want (then `GROUP BY day` first).
- **Moving average of the last 3 rows:** `AVG(x) OVER (ORDER BY day, id ROWS 2 PRECEDING)`. The first two rows average fewer rows (1 and 2): decide whether to show them or blank them (`CASE WHEN ROW_NUMBER() OVER (...) >= 3`).
- **"Last 7 days" (by value, not rows):** `RANGE BETWEEN 6 PRECEDING AND CURRENT ROW` on a numeric day, or `RANGE BETWEEN INTERVAL 6 DAY PRECEDING AND CURRENT ROW` on a date in MySQL (from memory). `ROWS 6 PRECEDING` is wrong when days are missing.
- **`LAST_VALUE` trap:** `LAST_VALUE(name) OVER (ORDER BY salary, name)` returned each row's own name; with `ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING` it returned the real last (Chitra). Simpler: `FIRST_VALUE(name) OVER (ORDER BY salary DESC, name DESC)`.
- **`GROUPS`:** `GROUPS BETWEEN 1 PRECEDING AND CURRENT ROW` = my peer group and the one before (the lab checks it on SQLite; MySQL doesn't have it, from memory).
- **`EXCLUDE CURRENT ROW / GROUP / TIES`:** SQLite and PostgreSQL only (from memory for PostgreSQL); "average of the others" in MySQL is `(SUM(x) OVER w - x) / (COUNT(*) OVER w - 1)`.
- **Ranking functions ignore frames:** `ROW_NUMBER`, `RANK`, `DENSE_RANK`, `PERCENT_RANK`, `CUME_DIST`, `NTILE`, `LAG`, `LEAD` work on the whole partition in order; a frame clause doesn't change them.

## 4. Ranking functions
> **In one line:** `ROW_NUMBER` numbers rows 1, 2, 3 (ties broken arbitrarily unless you break them); `RANK` gives ties the same number and skips (1, 1, 3); `DENSE_RANK` doesn't skip (1, 1, 2).
>
> **Picture:** a race: two runners tie for first. `RANK` says the next runner is third; `DENSE_RANK` says second; `ROW_NUMBER` makes the referee pick who is first.

| Function | Value | With ties 150, 150, 120 |
|---|---|---|
| `ROW_NUMBER()` | position in the partition | 1, 2, 3 (which 150 is 1 is **undefined** without a tie-breaker) |
| `RANK()` | 1 + rows before my peers | 1, 1, 3 |
| `DENSE_RANK()` | number of distinct values up to mine | 1, 1, 2 |
| `PERCENT_RANK()` | (rank − 1) / (rows − 1), 0 for a single row | 0, 0, 1 |
| `CUME_DIST()` | (rows up to and including my last peer) / rows | 0.667, 0.667, 1 |
| `NTILE(k)` | bucket 1..k, sizes differ by at most 1, bigger buckets first | for 7 rows and k = 3: 3, 2, 2 |

- **Which to use:** "the 2nd highest salary" (as a value) → `DENSE_RANK() = 2`; "the top 3 people, ties included" → `RANK() <= 3` (may return more than 3); "exactly one row per group" (dedupe, latest) → `ROW_NUMBER() = 1` **with a tie-breaker** (`ORDER BY at DESC, id DESC`).
- **Undefined order is real:** without a tie-breaker the database may return a different "first" row tomorrow (after a plan change), which makes duplicate-removal jobs delete different rows on different runs. Always add a unique column at the end.

## 5. Value functions: LAG, LEAD, FIRST_VALUE, LAST_VALUE, NTH_VALUE
> **In one line:** look at another row of the same partition: the previous (`LAG`), the next (`LEAD`), the first, the last, or the n-th of the frame.
>
> **Picture:** in a queue, asking the person behind you (LAG), in front of you (LEAD), the first in the queue, or the last.

- `LAG(x)` = previous row's x; `LAG(x, 2)` two back; `LAG(x, 1, 0)` = 0 instead of NULL when there is no previous row. `LEAD` is the same forwards.
- **Day-over-day change:** `revenue - LAG(revenue) OVER (ORDER BY day)` (`sqllab.py` Section 3). It compares with the previous **row**, not the previous **day**: day 5 is compared with day 3 because day 4 is missing. Fill a calendar first (Section 6) if you need "yesterday".
- **Time between events:** `LEAD(at) OVER (PARTITION BY doc ORDER BY at) - at` = how long each status lasted.
- **Sessionisation:** mark a new session when `at - LAG(at) > 30 minutes`, then a running `SUM` of those marks gives session numbers.
- `NTH_VALUE(x, 2)` is NULL on the first row with the default frame (the frame has only one row so far).

## 6. The classic patterns
> **In one line:** rank inside a CTE and filter outside (top-N, dedupe); subtract a row number (islands); recurse (trees, calendars); aggregate with `CASE` (pivots).
>
> **Picture:** a small toolbox where five tools solve most interview SQL questions.

**Top-N per group** (`sqllab.py` Section 1):
```sql
WITH ranked AS (SELECT dept, name, salary, DENSE_RANK() OVER (PARTITION BY dept ORDER BY salary DESC) AS r FROM emp)
SELECT * FROM ranked WHERE r <= 2;
```
- Index `(dept, salary)` lets the database read rows already in window order (Section 9).
- Before window functions (MySQL 5.7), people used correlated subqueries (`WHERE 2 > (SELECT COUNT(DISTINCT salary) FROM emp e2 WHERE e2.dept = e.dept AND e2.salary > e.salary)`), which is O(n²) per group.

**Dedupe, keeping the latest** (Section 4):
```sql
DELETE FROM doc_event WHERE id IN (
  SELECT id FROM (SELECT id, ROW_NUMBER() OVER (PARTITION BY doc_no ORDER BY at DESC, id DESC) AS rn FROM doc_event) x
  WHERE rn > 1);
```
- In MySQL the extra derived table (`x`) is needed because you can't select from the table you are deleting from in a direct subquery (error 1093, from memory). Then add a unique constraint so duplicates can't come back.
- On a big table delete in batches (`LIMIT 5000` in a loop) to keep transactions and replica lag small.

**Gaps and islands** (Section 5): inside a run of consecutive days, `day - ROW_NUMBER() OVER (ORDER BY day)` is constant, so `GROUP BY` that difference gives each streak. Vicky's logins 1, 2, 3, 5, 6, 9–12 → streaks 1–3, 5–6, 9–12 (the lab's Section 4 does it in Java). With duplicates, use `DENSE_RANK` or dedupe first; with dates use `DATE_SUB(day, INTERVAL rn DAY)` (MySQL, from memory).

**Recursive CTEs** (Section 6): a folder tree with depth and path; a calendar `WITH RECURSIVE cal(day) AS (SELECT 1 UNION ALL SELECT day + 1 FROM cal WHERE day < 6)` that shows missing days as 0 with a `LEFT JOIN`.
- **Termination:** the recursive part must eventually return no rows. A cycle in the data (folder A inside B inside A) with `UNION ALL` recurses forever: SQLite has no default depth limit (from memory), so add `LIMIT` or a depth column; MySQL stops with an error at `cte_max_recursion_depth` (default 1,000, from memory). Guard with a depth limit (`WHERE depth < 50`) or a path check (`path NOT LIKE '%/' || f.id || '/%'`).
- `UNION ALL` keeps duplicates (faster); `UNION` removes them, which also stops some cycles.

**Pivots** (Section 7): `SUM(CASE WHEN dept = 'QA' THEN salary ELSE 0 END) AS qa`. `ELSE 0` gives 0 for an empty group, no `ELSE` gives NULL. `FILTER (WHERE ...)` is standard SQL (SQLite, PostgreSQL) but not MySQL (from memory). Dynamic pivots (unknown columns) need generated SQL in the application.

**Median** (Section 7): the middle row(s) by `ROW_NUMBER` and `COUNT(*) OVER ()`: `rn IN ((n + 1) / 2, (n + 2) / 2)` picks one row for odd n and two for even n (integer division), then `AVG`. 8 salaries → the average of the 4th and 5th = 107.5. MySQL has no `MEDIAN` or `PERCENTILE_CONT` (from memory).

**`NOT IN` vs `NOT EXISTS`** (Section 7): `blocked` contains `'ram'` and a `NULL`; `NOT IN (SELECT user FROM blocked)` returned **0 users**, because `x NOT IN (..., NULL)` is never true (it is unknown). `NOT EXISTS` returned 1 (vicky). Always prefer `NOT EXISTS` (or `LEFT JOIN ... WHERE b.user IS NULL`).

**Upsert** (Section 8): SQLite/PostgreSQL `INSERT ... ON CONFLICT(day) DO UPDATE SET total = total + excluded.total`; MySQL `INSERT ... ON DUPLICATE KEY UPDATE total = total + VALUES(total)` (8.0.20+ prefers an alias: `INSERT ... AS new ON DUPLICATE KEY UPDATE total = total + new.total`, from memory). It needs a unique key to conflict on; without one it just inserts.

## 7. The real SQLite session

`sqllab.py` (standard library only; everything is in memory):

```python
# REAL SQLite 3.46.1 (python3's sqlite3 module): window functions and advanced queries on small, fixed tables (in memory).
import sqlite3
db = sqlite3.connect(':memory:', cached_statements=0)
def q(title, sql, args=()):
    cur = db.execute(sql, args); cols = [c[0] for c in cur.description]; rows = cur.fetchall()
    w = [max(len(str(c)), *(len(str(r[i])) for r in rows)) if rows else len(str(c)) for i, c in enumerate(cols)]
    print(f'-- {title}\n' + '\n'.join('   ' + line for line in sql.strip().split('\n')))
    print(('   ' + ' | '.join(str(c).ljust(w[i]) for i, c in enumerate(cols))).rstrip())
    for r in rows: print(('   ' + ' | '.join(str(v).ljust(w[i]) for i, v in enumerate(r))).rstrip())
    print()
db.executescript('''
CREATE TABLE emp(id INTEGER PRIMARY KEY, name TEXT, dept TEXT, salary INT);
INSERT INTO emp VALUES (1,'Anu','Backend',120),(2,'Bala','Backend',150),(3,'Chitra','Backend',150),(4,'Dinesh','Backend',90),
  (5,'Ezhil','QA',80),(6,'Farah','QA',95),(7,'Gopi','QA',80),(8,'Hari','DevOps',130);
CREATE TABLE sales(day INT, amount INT);
INSERT INTO sales VALUES (1,100),(2,140),(2,60),(3,90),(5,200),(6,50);
CREATE TABLE logins(user TEXT, day INT);
INSERT INTO logins VALUES ('vicky',1),('vicky',2),('vicky',3),('vicky',5),('vicky',6),('vicky',9),('vicky',10),('vicky',11),('vicky',12),('ram',4),('ram',5);
CREATE TABLE doc_event(id INTEGER PRIMARY KEY, doc_no TEXT, status TEXT, at INT);
INSERT INTO doc_event VALUES (1,'D-1','DRAFT',10),(2,'D-1','SENT',20),(3,'D-2','DRAFT',15),(4,'D-1','SENT',20),(5,'D-2','APPROVED',30),(6,'D-3','DRAFT',5);
CREATE TABLE folder(id INT PRIMARY KEY, parent_id INT, name TEXT);
INSERT INTO folder VALUES (1,NULL,'root'),(2,1,'vessels'),(3,2,'MV Chennai'),(4,3,'certificates'),(5,2,'MV Kochi'),(6,1,'templates');
CREATE TABLE blocked(user TEXT); INSERT INTO blocked VALUES ('ram'),(NULL);
''')
print('== 1. Ranking with ties: top 2 earners per department ==')
q('ROW_NUMBER vs RANK vs DENSE_RANK (Bala and Chitra tie at 150)', '''
SELECT dept, name, salary,
       ROW_NUMBER() OVER (PARTITION BY dept ORDER BY salary DESC, name) AS rn,
       RANK() OVER w AS rnk, DENSE_RANK() OVER w AS drnk
FROM emp WINDOW w AS (PARTITION BY dept ORDER BY salary DESC)
ORDER BY dept, salary DESC, name''')
q('top 2 per department: filter the window result in an outer query (no window functions in WHERE)', '''
WITH ranked AS (SELECT dept, name, salary, DENSE_RANK() OVER (PARTITION BY dept ORDER BY salary DESC) AS r FROM emp)
SELECT dept, name, salary, r FROM ranked WHERE r <= 2 ORDER BY dept, r, name''')
print('== 2. Running totals and the default frame ==')
q('day 2 has two rows: the default frame (RANGE) adds both at once; ROWS adds one row at a time', '''
SELECT day, amount,
       SUM(amount) OVER (ORDER BY day) AS range_total,
       SUM(amount) OVER (ORDER BY day, amount ROWS UNBOUNDED PRECEDING) AS rows_total,
       ROUND(AVG(amount) OVER (ORDER BY day, amount ROWS 2 PRECEDING), 2) AS moving_avg_3
FROM sales ORDER BY day, amount''')
q('LAST_VALUE with the default frame is the CURRENT row; widen the frame to get the real last', '''
SELECT name, salary,
       LAST_VALUE(name) OVER (ORDER BY salary, name) AS default_frame,
       LAST_VALUE(name) OVER (ORDER BY salary, name ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) AS whole_partition
FROM emp WHERE dept = 'Backend' ORDER BY salary, name''')
print('== 3. LAG/LEAD and percent of total ==')
q('daily revenue, change from the previous day, and share of the total', '''
WITH daily AS (SELECT day, SUM(amount) AS revenue FROM sales GROUP BY day)
SELECT day, revenue, LAG(revenue) OVER (ORDER BY day) AS prev,
       revenue - LAG(revenue) OVER (ORDER BY day) AS change,
       ROUND(100.0 * revenue / SUM(revenue) OVER (), 1) AS pct_of_total,
       LEAD(day) OVER (ORDER BY day) - day AS days_to_next
FROM daily ORDER BY day''')
print('== 4. Dedupe: keep the latest event per document ==')
q('ROW_NUMBER per doc_no, newest first (id breaks the tie between the two identical D-1 rows)', '''
SELECT id, doc_no, status, at, ROW_NUMBER() OVER (PARTITION BY doc_no ORDER BY at DESC, id DESC) AS rn
FROM doc_event ORDER BY doc_no, rn''')
db.execute('DELETE FROM doc_event WHERE id IN (SELECT id FROM (SELECT id, ROW_NUMBER() OVER (PARTITION BY doc_no ORDER BY at DESC, id DESC) AS rn FROM doc_event) WHERE rn > 1)')
q('after DELETE ... WHERE id IN (rows with rn > 1)', 'SELECT id, doc_no, status, at FROM doc_event ORDER BY doc_no')
print('== 5. Gaps and islands: login streaks ==')
q('day - ROW_NUMBER() is constant inside a run of consecutive days', '''
WITH g AS (SELECT user, day, day - ROW_NUMBER() OVER (PARTITION BY user ORDER BY day) AS grp FROM logins)
SELECT user, MIN(day) AS from_day, MAX(day) AS to_day, COUNT(*) AS days FROM g GROUP BY user, grp ORDER BY user, from_day''')
print('== 6. Recursive CTEs ==')
q('a folder tree with depth and path (MySQL 8 has WITH RECURSIVE too)', '''
WITH RECURSIVE tree(id, name, depth, path) AS (
  SELECT id, name, 0, name FROM folder WHERE parent_id IS NULL
  UNION ALL
  SELECT f.id, f.name, t.depth + 1, t.path || '/' || f.name FROM folder f JOIN tree t ON f.parent_id = t.id)
SELECT id, depth, path FROM tree ORDER BY path''')
q('a calendar of days 1..6 to show the missing days as 0', '''
WITH RECURSIVE cal(day) AS (SELECT 1 UNION ALL SELECT day + 1 FROM cal WHERE day < 6)
SELECT c.day, COALESCE(SUM(s.amount), 0) AS revenue FROM cal c LEFT JOIN sales s ON s.day = c.day GROUP BY c.day ORDER BY c.day''')
print('== 7. Pivot, median, and the NOT IN trap ==')
q('pivot: one column per department (SUM(CASE ...) works everywhere; FILTER is SQLite/PostgreSQL)', '''
SELECT COUNT(*) AS staff,
       SUM(CASE WHEN dept = 'Backend' THEN salary ELSE 0 END) AS backend,
       SUM(salary) FILTER (WHERE dept = 'QA') AS qa,
       SUM(CASE WHEN dept = 'DevOps' THEN salary END) AS devops
FROM emp''')
q('median salary: the middle row(s) by ROW_NUMBER and COUNT (MySQL has no MEDIAN or PERCENTILE_CONT)', '''
WITH o AS (SELECT salary, ROW_NUMBER() OVER (ORDER BY salary) AS rn, COUNT(*) OVER () AS n FROM emp)
SELECT AVG(salary) AS median FROM o WHERE rn IN ((n + 1) / 2, (n + 2) / 2)''')
q('NOT IN with a NULL in the list returns nothing; NOT EXISTS works', '''
SELECT (SELECT COUNT(DISTINCT user) FROM logins WHERE user NOT IN (SELECT user FROM blocked)) AS not_in,
       (SELECT COUNT(DISTINCT user) FROM logins l WHERE NOT EXISTS (SELECT 1 FROM blocked b WHERE b.user = l.user)) AS not_exists''')
print('== 8. Upsert and the plan of a window query ==')
db.execute('CREATE TABLE daily_total(day INT PRIMARY KEY, total INT)')
for d, a in [(1, 100), (2, 140), (2, 60)]:
    db.execute('INSERT INTO daily_total VALUES (?, ?) ON CONFLICT(day) DO UPDATE SET total = total + excluded.total', (d, a))
q('INSERT ... ON CONFLICT DO UPDATE (MySQL: ON DUPLICATE KEY UPDATE, from memory)', 'SELECT day, total FROM daily_total ORDER BY day')
for title in ('without an index', 'with INDEX emp(dept, salary)'):
    if 'with' in title and 'without' not in title: db.execute('CREATE INDEX idx_dept_sal ON emp(dept, salary)')
    plan = ' / '.join(r[3] for r in db.execute('EXPLAIN QUERY PLAN SELECT name, RANK() OVER (PARTITION BY dept ORDER BY salary) FROM emp'))
    print(f'-- plan {title}: {plan}')
print('\n== 9. Which features this SQLite has (the SQLite column of the lesson\'s Section 10) ==')
db.executescript('CREATE TABLE a(x INT, g INT); INSERT INTO a VALUES (1,1),(2,1),(3,2);')
for name, sql in [('GROUPS frame', 'SELECT SUM(x) OVER (ORDER BY x GROUPS BETWEEN 1 PRECEDING AND CURRENT ROW) FROM a'),
                  ('EXCLUDE CURRENT ROW', 'SELECT SUM(x) OVER (ORDER BY x ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING EXCLUDE CURRENT ROW) FROM a'),
                  ('FILTER (WHERE ...)', 'SELECT SUM(x) FILTER (WHERE g = 1) FROM a'), ('QUALIFY', 'SELECT x FROM a QUALIFY ROW_NUMBER() OVER (ORDER BY x) = 1'),
                  ('LATERAL', 'SELECT * FROM a, LATERAL (SELECT a.x + 1 AS y) t'), ('INTERSECT', 'SELECT x FROM a INTERSECT SELECT 2'),
                  ('EXCEPT', 'SELECT x FROM a EXCEPT SELECT 2'), ('FULL OUTER JOIN', 'SELECT * FROM a FULL OUTER JOIN a b ON a.x = b.x + 1'),
                  ('GROUP BY ... WITH ROLLUP', 'SELECT g, SUM(x) FROM a GROUP BY g WITH ROLLUP'),
                  ('PERCENTILE_CONT', 'SELECT PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY x) FROM a'), ('MEDIAN()', 'SELECT MEDIAN(x) FROM a')]:
    try: print(f'   {name:26} yes: {db.execute(sql).fetchall()}')
    except sqlite3.Error as e: print(f'   {name:26} no: {e}')
```

Real output (SQLite 3.46.1, 9 Dec 2026):

```text
== 1. Ranking with ties: top 2 earners per department ==
-- ROW_NUMBER vs RANK vs DENSE_RANK (Bala and Chitra tie at 150)
   SELECT dept, name, salary,
          ROW_NUMBER() OVER (PARTITION BY dept ORDER BY salary DESC, name) AS rn,
          RANK() OVER w AS rnk, DENSE_RANK() OVER w AS drnk
   FROM emp WINDOW w AS (PARTITION BY dept ORDER BY salary DESC)
   ORDER BY dept, salary DESC, name
   dept    | name   | salary | rn | rnk | drnk
   Backend | Bala   | 150    | 1  | 1   | 1
   Backend | Chitra | 150    | 2  | 1   | 1
   Backend | Anu    | 120    | 3  | 3   | 2
   Backend | Dinesh | 90     | 4  | 4   | 3
   DevOps  | Hari   | 130    | 1  | 1   | 1
   QA      | Farah  | 95     | 1  | 1   | 1
   QA      | Ezhil  | 80     | 2  | 2   | 2
   QA      | Gopi   | 80     | 3  | 2   | 2

-- top 2 per department: filter the window result in an outer query (no window functions in WHERE)
   WITH ranked AS (SELECT dept, name, salary, DENSE_RANK() OVER (PARTITION BY dept ORDER BY salary DESC) AS r FROM emp)
   SELECT dept, name, salary, r FROM ranked WHERE r <= 2 ORDER BY dept, r, name
   dept    | name   | salary | r
   Backend | Bala   | 150    | 1
   Backend | Chitra | 150    | 1
   Backend | Anu    | 120    | 2
   DevOps  | Hari   | 130    | 1
   QA      | Farah  | 95     | 1
   QA      | Ezhil  | 80     | 2
   QA      | Gopi   | 80     | 2

== 2. Running totals and the default frame ==
-- day 2 has two rows: the default frame (RANGE) adds both at once; ROWS adds one row at a time
   SELECT day, amount,
          SUM(amount) OVER (ORDER BY day) AS range_total,
          SUM(amount) OVER (ORDER BY day, amount ROWS UNBOUNDED PRECEDING) AS rows_total,
          ROUND(AVG(amount) OVER (ORDER BY day, amount ROWS 2 PRECEDING), 2) AS moving_avg_3
   FROM sales ORDER BY day, amount
   day | amount | range_total | rows_total | moving_avg_3
   1   | 100    | 100         | 100        | 100.0
   2   | 60     | 300         | 160        | 80.0
   2   | 140    | 300         | 300        | 100.0
   3   | 90     | 390         | 390        | 96.67
   5   | 200    | 590         | 590        | 143.33
   6   | 50     | 640         | 640        | 113.33

-- LAST_VALUE with the default frame is the CURRENT row; widen the frame to get the real last
   SELECT name, salary,
          LAST_VALUE(name) OVER (ORDER BY salary, name) AS default_frame,
          LAST_VALUE(name) OVER (ORDER BY salary, name ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) AS whole_partition
   FROM emp WHERE dept = 'Backend' ORDER BY salary, name
   name   | salary | default_frame | whole_partition
   Dinesh | 90     | Dinesh        | Chitra
   Anu    | 120    | Anu           | Chitra
   Bala   | 150    | Bala          | Chitra
   Chitra | 150    | Chitra        | Chitra

== 3. LAG/LEAD and percent of total ==
-- daily revenue, change from the previous day, and share of the total
   WITH daily AS (SELECT day, SUM(amount) AS revenue FROM sales GROUP BY day)
   SELECT day, revenue, LAG(revenue) OVER (ORDER BY day) AS prev,
          revenue - LAG(revenue) OVER (ORDER BY day) AS change,
          ROUND(100.0 * revenue / SUM(revenue) OVER (), 1) AS pct_of_total,
          LEAD(day) OVER (ORDER BY day) - day AS days_to_next
   FROM daily ORDER BY day
   day | revenue | prev | change | pct_of_total | days_to_next
   1   | 100     | None | None   | 15.6         | 1
   2   | 200     | 100  | 100    | 31.3         | 1
   3   | 90      | 200  | -110   | 14.1         | 2
   5   | 200     | 90   | 110    | 31.3         | 1
   6   | 50      | 200  | -150   | 7.8          | None

== 4. Dedupe: keep the latest event per document ==
-- ROW_NUMBER per doc_no, newest first (id breaks the tie between the two identical D-1 rows)
   SELECT id, doc_no, status, at, ROW_NUMBER() OVER (PARTITION BY doc_no ORDER BY at DESC, id DESC) AS rn
   FROM doc_event ORDER BY doc_no, rn
   id | doc_no | status   | at | rn
   4  | D-1    | SENT     | 20 | 1
   2  | D-1    | SENT     | 20 | 2
   1  | D-1    | DRAFT    | 10 | 3
   5  | D-2    | APPROVED | 30 | 1
   3  | D-2    | DRAFT    | 15 | 2
   6  | D-3    | DRAFT    | 5  | 1

-- after DELETE ... WHERE id IN (rows with rn > 1)
   SELECT id, doc_no, status, at FROM doc_event ORDER BY doc_no
   id | doc_no | status   | at
   4  | D-1    | SENT     | 20
   5  | D-2    | APPROVED | 30
   6  | D-3    | DRAFT    | 5

== 5. Gaps and islands: login streaks ==
-- day - ROW_NUMBER() is constant inside a run of consecutive days
   WITH g AS (SELECT user, day, day - ROW_NUMBER() OVER (PARTITION BY user ORDER BY day) AS grp FROM logins)
   SELECT user, MIN(day) AS from_day, MAX(day) AS to_day, COUNT(*) AS days FROM g GROUP BY user, grp ORDER BY user, from_day
   user  | from_day | to_day | days
   ram   | 4        | 5      | 2
   vicky | 1        | 3      | 3
   vicky | 5        | 6      | 2
   vicky | 9        | 12     | 4

== 6. Recursive CTEs ==
-- a folder tree with depth and path (MySQL 8 has WITH RECURSIVE too)
   WITH RECURSIVE tree(id, name, depth, path) AS (
     SELECT id, name, 0, name FROM folder WHERE parent_id IS NULL
     UNION ALL
     SELECT f.id, f.name, t.depth + 1, t.path || '/' || f.name FROM folder f JOIN tree t ON f.parent_id = t.id)
   SELECT id, depth, path FROM tree ORDER BY path
   id | depth | path
   1  | 0     | root
   6  | 1     | root/templates
   2  | 1     | root/vessels
   3  | 2     | root/vessels/MV Chennai
   4  | 3     | root/vessels/MV Chennai/certificates
   5  | 2     | root/vessels/MV Kochi

-- a calendar of days 1..6 to show the missing days as 0
   WITH RECURSIVE cal(day) AS (SELECT 1 UNION ALL SELECT day + 1 FROM cal WHERE day < 6)
   SELECT c.day, COALESCE(SUM(s.amount), 0) AS revenue FROM cal c LEFT JOIN sales s ON s.day = c.day GROUP BY c.day ORDER BY c.day
   day | revenue
   1   | 100
   2   | 200
   3   | 90
   4   | 0
   5   | 200
   6   | 50

== 7. Pivot, median, and the NOT IN trap ==
-- pivot: one column per department (SUM(CASE ...) works everywhere; FILTER is SQLite/PostgreSQL)
   SELECT COUNT(*) AS staff,
          SUM(CASE WHEN dept = 'Backend' THEN salary ELSE 0 END) AS backend,
          SUM(salary) FILTER (WHERE dept = 'QA') AS qa,
          SUM(CASE WHEN dept = 'DevOps' THEN salary END) AS devops
   FROM emp
   staff | backend | qa  | devops
   8     | 510     | 255 | 130

-- median salary: the middle row(s) by ROW_NUMBER and COUNT (MySQL has no MEDIAN or PERCENTILE_CONT)
   WITH o AS (SELECT salary, ROW_NUMBER() OVER (ORDER BY salary) AS rn, COUNT(*) OVER () AS n FROM emp)
   SELECT AVG(salary) AS median FROM o WHERE rn IN ((n + 1) / 2, (n + 2) / 2)
   median
   107.5

-- NOT IN with a NULL in the list returns nothing; NOT EXISTS works
   SELECT (SELECT COUNT(DISTINCT user) FROM logins WHERE user NOT IN (SELECT user FROM blocked)) AS not_in,
          (SELECT COUNT(DISTINCT user) FROM logins l WHERE NOT EXISTS (SELECT 1 FROM blocked b WHERE b.user = l.user)) AS not_exists
   not_in | not_exists
   0      | 1

== 8. Upsert and the plan of a window query ==
-- INSERT ... ON CONFLICT DO UPDATE (MySQL: ON DUPLICATE KEY UPDATE, from memory)
   SELECT day, total FROM daily_total ORDER BY day
   day | total
   1   | 100
   2   | 200

-- plan without an index: CO-ROUTINE (subquery-2) / SCAN emp / USE TEMP B-TREE FOR ORDER BY / SCAN (subquery-2)
-- plan with INDEX emp(dept, salary): CO-ROUTINE (subquery-2) / SCAN emp USING INDEX idx_dept_sal / SCAN (subquery-2)

== 9. Which features this SQLite has (the SQLite column of the lesson's Section 10) ==
   GROUPS frame               yes: [(1,), (3,), (5,)]
   EXCLUDE CURRENT ROW        yes: [(5,), (4,), (3,)]
   FILTER (WHERE ...)         yes: [(3,)]
   QUALIFY                    no: near "ROW_NUMBER": syntax error
   LATERAL                    no: near "SELECT": syntax error
   INTERSECT                  yes: [(2,)]
   EXCEPT                     yes: [(1,), (3,)]
   FULL OUTER JOIN            yes: [(1, 1, None, None), (2, 1, 1, 1), (3, 2, 2, 1), (None, None, 3, 2)]
   GROUP BY ... WITH ROLLUP   no: near "WITH": syntax error
   PERCENTILE_CONT            no: near "(": syntax error
   MEDIAN()                   no: no such function: MEDIAN
```

## 8. The lab: window functions by hand in Java

```java
import java.io.*; import java.util.*; import java.util.stream.*;
// Dev Essentials Day 11 lab: SQL window functions implemented by hand, in one file with no libraries.
// A row is (id, p, o, v): id = its position in the input, p = the PARTITION BY value, o = the ORDER BY value, v = the value.
// "exec" mode reads lines "fn#p:o:v,p:o:v,..." and prints one result per row in input order (space-separated, "N" = NULL).
// Functions whose answer depends on the order among peers (rows with equal o) use ORDER BY o, id (a tie-breaker); the others use ORDER BY o.
public class WindowLab {
    record Row(int id, int p, int o, int v) {}
    static final Set<String> TIE_BROKEN = Set.of("row_number", "lag1", "lead2", "sum_rows", "sum_rows_2p", "ntile3", "first_value", "last_value", "last_value_rows", "nth_value2");
    static String apply(String fn, List<Row> rows) {
        String[] out = new String[rows.size()];
        Map<Integer, List<Row>> parts = rows.stream().collect(Collectors.groupingBy(Row::p, TreeMap::new, Collectors.toList()));   // PARTITION BY p
        Comparator<Row> byO = Comparator.comparingInt(Row::o);
        for (List<Row> part : parts.values()) {
            List<Row> s = new ArrayList<>(part);
            s.sort(tb0(fn) ? byO.thenComparingInt(Row::id) : byO);             // ORDER BY o [, id] (stable sort keeps input order for peers)
            int n = s.size();
            boolean tb = TIE_BROKEN.contains(fn);                                                // with "o, id" every row is its own peer group
            int[] peerStart = new int[n], peerEnd = new int[n];                                  // [start, end] of each row's peer group
            for (int i = 0; i < n; i++) peerStart[i] = (i > 0 && !tb && s.get(i - 1).o() == s.get(i).o()) ? peerStart[i - 1] : i;
            for (int i = n - 1; i >= 0; i--) peerEnd[i] = (i < n - 1 && !tb && s.get(i + 1).o() == s.get(i).o()) ? peerEnd[i + 1] : i;
            long[] pre = new long[n + 1]; for (int i = 0; i < n; i++) pre[i + 1] = pre[i] + s.get(i).v();   // prefix sums: any frame sum in O(1)
            int dense = 0;
            for (int i = 0; i < n; i++) {
                Row r = s.get(i); if (i == peerStart[i]) dense++;
                String res = switch (fn) {
                    case "row_number" -> String.valueOf(i + 1);
                    case "rank" -> String.valueOf(peerStart[i] + 1);                             // 1 + rows strictly before my peers
                    case "dense_rank" -> String.valueOf(dense);                                  // number of distinct o values so far
                    case "percent_rank" -> String.valueOf(n == 1 ? 0.0 : (double) peerStart[i] / (n - 1));
                    case "cume_dist" -> String.valueOf((double) (peerEnd[i] + 1) / n);          // rows up to and including my last peer
                    case "ntile3" -> String.valueOf(ntile(i, n, 3));
                    case "lag1" -> i >= 1 ? String.valueOf(s.get(i - 1).v()) : "N";
                    case "lead2" -> i + 2 < n ? String.valueOf(s.get(i + 2).v()) : "N";
                    case "sum_range" -> String.valueOf(pre[peerEnd[i] + 1]);                     // DEFAULT frame: RANGE UNBOUNDED PRECEDING .. CURRENT ROW = includes peers
                    case "sum_rows" -> String.valueOf(pre[i + 1]);                               // ROWS UNBOUNDED PRECEDING .. CURRENT ROW
                    case "sum_rows_2p" -> String.valueOf(pre[i + 1] - pre[Math.max(0, i - 2)]);  // ROWS 2 PRECEDING .. CURRENT ROW
                    case "sum_range_1p" -> { int lo = i; while (lo > 0 && s.get(lo - 1).o() >= r.o() - 1) lo--;   // RANGE 1 PRECEDING: o in [o-1, o]
                        yield String.valueOf(pre[peerEnd[i] + 1] - pre[lo]); }
                    case "sum_groups_1p" -> { int g = peerStart[i]; int lo = g == 0 ? 0 : peerStart[g - 1];      // GROUPS 1 PRECEDING: my peer group and the one before
                        yield String.valueOf(pre[peerEnd[i] + 1] - pre[lo]); }
                    case "sum_all" -> String.valueOf(pre[n]);                                    // OVER (PARTITION BY p) with no ORDER BY: the whole partition
                    case "first_value" -> String.valueOf(s.get(0).v());
                    case "last_value" -> String.valueOf(s.get(peerEnd[i]).v());                  // default frame ends at the current row (its last peer): NOT the last row!
                    case "last_value_rows" -> String.valueOf(s.get(n - 1).v());                  // ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING
                    case "nth_value2" -> i >= 1 ? String.valueOf(s.get(1).v()) : "N";            // frame up to the current row: no 2nd row yet on row 1
                    case "count_range" -> String.valueOf(peerEnd[i] + 1);
                    default -> throw new IllegalArgumentException(fn);
                };
                out[r.id()] = res;
            }
        }
        return String.join(" ", out);
    }
    static boolean tb0(String fn) { return TIE_BROKEN.contains(fn); }
    static int ntile(int i, int n, int k) {           // the first (n % k) buckets get one extra row
        int small = n / k, big = n % k, edge = big * (small + 1);
        return i < edge ? i / (small + 1) + 1 : big + (i - edge) / Math.max(small, 1) + 1;
    }
    static List<Row> parse(String data) {
        List<Row> rows = new ArrayList<>(); String[] f = data.split(",");
        for (int i = 0; i < f.length; i++) { String[] x = f[i].split(":"); rows.add(new Row(i, Integer.parseInt(x[0]), Integer.parseInt(x[1]), Integer.parseInt(x[2]))); }
        return rows;
    }
    // ---- the classic patterns on a small table: (employee, dept, salary) and daily logins ----
    public static void main(String[] args) throws IOException {
        if (args.length > 0) {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in)); StringBuilder sb = new StringBuilder(); String l;
            while ((l = r.readLine()) != null) { String[] h = l.split("#"); sb.append(apply(h[0], parse(h[1]))).append('\n'); }
            System.out.print(sb); return;
        }
        String[] names = {"Anu", "Bala", "Chitra", "Dinesh", "Ezhil", "Farah", "Gopi"};
        // p = department (1 = Backend, 2 = QA), o = salary in thousands (the ORDER BY key), v = salary too
        String data = "1:120:120,1:150:150,1:150:150,1:90:90,2:80:80,2:95:95,2:80:80";
        List<Row> rows = parse(data);
        System.out.println("== 1. Ranking within each department, ORDER BY salary (ascending here; the lesson uses DESC for top-N) ==");
        System.out.printf("%-7s %-4s %6s | %10s %4s %10s %12s %9s %6s%n", "name", "dept", "salary", "row_number", "rank", "dense_rank", "percent_rank", "cume_dist", "ntile3");
        String[][] cols = Stream.of("row_number", "rank", "dense_rank", "percent_rank", "cume_dist", "ntile3").map(f -> apply(f, rows).split(" ")).toArray(String[][]::new);
        for (int c = 3; c <= 4; c++) for (int i = 0; i < cols[c].length; i++) cols[c][i] = String.format("%.4f", Double.parseDouble(cols[c][i]));   // 4 decimals for display only
        for (Row r : rows) System.out.printf("%-7s %-4s %6d | %10s %4s %10s %12s %9s %6s%n", names[r.id()], r.p() == 1 ? "BE" : "QA", r.o(),
            cols[0][r.id()], cols[1][r.id()], cols[2][r.id()], cols[3][r.id()], cols[4][r.id()], cols[5][r.id()]);
        System.out.println("\n== 2. Running totals: the default frame includes peers (RANGE), ROWS does not ==");
        String[][] sums = Stream.of("sum_range", "sum_rows", "sum_rows_2p", "sum_all", "last_value", "last_value_rows").map(f -> apply(f, rows).split(" ")).toArray(String[][]::new);
        System.out.printf("%-7s %6s | %9s %8s %11s %7s %10s %15s%n", "name", "salary", "sum_range", "sum_rows", "sum_rows_2p", "sum_all", "last_value", "last_value_rows");
        for (Row r : rows) System.out.printf("%-7s %6d | %9s %8s %11s %7s %10s %15s%n", names[r.id()], r.o(), sums[0][r.id()], sums[1][r.id()], sums[2][r.id()], sums[3][r.id()], sums[4][r.id()], sums[5][r.id()]);
        System.out.println("\n== 3. NTILE(3) bucket sizes: the first n % 3 buckets get one extra row ==");
        for (int n : new int[]{1, 2, 3, 4, 5, 7, 10}) {
            int[] cnt = new int[4]; for (int i = 0; i < n; i++) cnt[ntile(i, n, 3)]++;
            System.out.printf("n=%2d -> bucket sizes %d,%d,%d%n", n, cnt[1], cnt[2], cnt[3]);
        }
        System.out.println("\n== 4. Gaps and islands: streaks of consecutive login days (day - row_number is constant inside a streak) ==");
        int[] days = {1, 2, 3, 5, 6, 9, 10, 11, 12, 15};
        Map<Integer, List<Integer>> islands = new TreeMap<>();
        for (int i = 0; i < days.length; i++) islands.computeIfAbsent(days[i] - (i + 1), k -> new ArrayList<>()).add(days[i]);
        for (var e : islands.entrySet()) System.out.printf("group key %d: days %d..%d (%d day%s)%n", e.getKey(), e.getValue().get(0), e.getValue().get(e.getValue().size() - 1), e.getValue().size(), e.getValue().size() == 1 ? "" : "s");
    }
}
```

Real output (JDK 21):

```text
== 1. Ranking within each department, ORDER BY salary (ascending here; the lesson uses DESC for top-N) ==
name    dept salary | row_number rank dense_rank percent_rank cume_dist ntile3
Anu     BE      120 |          2    2          2       0.3333    0.5000      1
Bala    BE      150 |          3    3          3       0.6667    1.0000      2
Chitra  BE      150 |          4    3          3       0.6667    1.0000      3
Dinesh  BE       90 |          1    1          1       0.0000    0.2500      1
Ezhil   QA       80 |          1    1          1       0.0000    0.6667      1
Farah   QA       95 |          3    3          2       1.0000    1.0000      3
Gopi    QA       80 |          2    1          1       0.0000    0.6667      2

== 2. Running totals: the default frame includes peers (RANGE), ROWS does not ==
name    salary | sum_range sum_rows sum_rows_2p sum_all last_value last_value_rows
Anu        120 |       210      210         210     510        120             150
Bala       150 |       510      360         360     510        150             150
Chitra     150 |       510      510         420     510        150             150
Dinesh      90 |        90       90          90     510         90             150
Ezhil       80 |       160       80          80     255         80              95
Farah       95 |       255      255         255     255         95              95
Gopi        80 |       160      160         160     255         80              95

== 3. NTILE(3) bucket sizes: the first n % 3 buckets get one extra row ==
n= 1 -> bucket sizes 1,0,0
n= 2 -> bucket sizes 1,1,0
n= 3 -> bucket sizes 1,1,1
n= 4 -> bucket sizes 2,1,1
n= 5 -> bucket sizes 2,2,1
n= 7 -> bucket sizes 3,2,2
n=10 -> bucket sizes 4,3,3

== 4. Gaps and islands: streaks of consecutive login days (day - row_number is constant inside a streak) ==
group key 0: days 1..3 (3 days)
group key 1: days 5..6 (2 days)
group key 3: days 9..12 (4 days)
group key 5: days 15..15 (1 day)
```

**Reading the output:**
- **Section 1** (salary ascending): Bala and Chitra tie at 150: `ROW_NUMBER` 3 and 4 (input order broke the tie), `RANK` 3 and 3, `DENSE_RANK` 3 and 3; `CUME_DIST` is 1.0 for both because it counts up to the last peer. In QA, Ezhil and Gopi tie at 80: `RANK` 1, 1 and then Farah **3**, `DENSE_RANK` 2.
- **Section 2:** `sum_range` (the default frame) gives both 150s the same 510; `sum_rows` adds one at a time (360, 510). `sum_rows_2p` is a 3-row moving sum. `last_value` with the default frame is the row itself; `last_value_rows` with the full frame is the real last.
- **Section 3:** how `NTILE(3)` splits 1, 2, 4, 5, 7 and 10 rows; with fewer rows than buckets, some buckets are empty.
- **Section 4:** the islands trick.

**How the lab computes each function** (`apply`), once per partition after sorting it:
- `peerStart[i]` / `peerEnd[i]`: the first and last index of row i's peer group (two passes). Then `RANK = peerStart + 1`, `CUME_DIST = (peerEnd + 1) / n`, `PERCENT_RANK = peerStart / (n − 1)`, and `DENSE_RANK` counts group starts.
- **Prefix sums** `pre[k] = v₀ + ... + v_{k−1}`: any frame sum is `pre[end + 1] − pre[start]` in O(1), so a whole partition costs O(n log n) for the sort plus O(n) (the RANGE 1 PRECEDING case walks back, O(n) per row in the worst case). A database does the same: sort by (partition, order), then stream through it keeping running state.
- **`NTILE(k)`:** `n / k` rows per bucket, and the first `n % k` buckets get one more.

**Java inside: `Collectors.groupingBy(Row::p, TreeMap::new, Collectors.toList())`.** This is the lab's `PARTITION BY`. Inside (from the JDK sources): the collector's supplier creates the map (`TreeMap::new`); for each element, the accumulator computes the key and calls `map.computeIfAbsent(key, k -> downstreamSupplier.get())`, then adds the element to that list. With a `TreeMap` each step costs O(log p) for p partitions (O(n log p) total; keys come out sorted); with the default `HashMap` it is O(1) on average (O(n) total; no order). Space O(n) for the lists. A simple equivalent:

```java
static Map<Integer, List<Row>> partitionBy(List<Row> rows) {      // same result as groupingBy(Row::p, TreeMap::new, toList())
    Map<Integer, List<Row>> m = new TreeMap<>();                   // keys sorted: partitions come out in p order
    for (Row r : rows) m.computeIfAbsent(r.p(), k -> new ArrayList<>()).add(r);   // O(log p) per row
    return m;
}
```

The sort inside each partition is `List.sort` → `Arrays.sort` on the backing array: TimSort, **stable** (so rows with equal `o` keep their input order, which is why `ROW_NUMBER` numbered Bala before Chitra), O(n log n) ([Day 10](day-10-sql-tuning-with-explain.md) explains TimSort). A database doesn't promise that stability, so in SQL you must add the tie-breaker yourself.

**The independent check** (`xcheck.py`):

```python
# Independent check of WindowLab (seed 2111): random small tables, every function, answered by (1) REAL SQLite 3.46.1 window
# functions and (2) a brute-force Python model that builds each row's frame from the SQL definition (O(n^2), no prefix sums).
import sqlite3, random, subprocess, sys, tempfile, shutil
damage = 'damage' in sys.argv; R = random.Random(2111)
SQL = {'row_number': 'ROW_NUMBER() OVER (PARTITION BY p ORDER BY o, id)', 'rank': 'RANK() OVER (PARTITION BY p ORDER BY o)',
       'dense_rank': 'DENSE_RANK() OVER (PARTITION BY p ORDER BY o)', 'percent_rank': 'PERCENT_RANK() OVER (PARTITION BY p ORDER BY o)',
       'cume_dist': 'CUME_DIST() OVER (PARTITION BY p ORDER BY o)', 'ntile3': 'NTILE(3) OVER (PARTITION BY p ORDER BY o, id)',
       'lag1': 'LAG(v) OVER (PARTITION BY p ORDER BY o, id)', 'lead2': 'LEAD(v, 2) OVER (PARTITION BY p ORDER BY o, id)',
       'sum_range': 'SUM(v) OVER (PARTITION BY p ORDER BY o)', 'sum_rows': 'SUM(v) OVER (PARTITION BY p ORDER BY o, id ROWS UNBOUNDED PRECEDING)',
       'sum_rows_2p': 'SUM(v) OVER (PARTITION BY p ORDER BY o, id ROWS 2 PRECEDING)',
       'sum_range_1p': 'SUM(v) OVER (PARTITION BY p ORDER BY o RANGE BETWEEN 1 PRECEDING AND CURRENT ROW)',
       'sum_groups_1p': 'SUM(v) OVER (PARTITION BY p ORDER BY o GROUPS BETWEEN 1 PRECEDING AND CURRENT ROW)',
       'sum_all': 'SUM(v) OVER (PARTITION BY p)', 'first_value': 'FIRST_VALUE(v) OVER (PARTITION BY p ORDER BY o, id)',
       'last_value': 'LAST_VALUE(v) OVER (PARTITION BY p ORDER BY o, id)',
       'last_value_rows': 'LAST_VALUE(v) OVER (PARTITION BY p ORDER BY o, id ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)',
       'nth_value2': 'NTH_VALUE(v, 2) OVER (PARTITION BY p ORDER BY o, id)', 'count_range': 'COUNT(*) OVER (PARTITION BY p ORDER BY o)'}
TB = {'row_number', 'ntile3', 'lag1', 'lead2', 'sum_rows', 'sum_rows_2p', 'first_value', 'last_value', 'last_value_rows', 'nth_value2'}
def brute(fn, rows):                                # rows: list of (id, p, o, v)
    out = {}
    for me in rows:
        part = [r for r in rows if r[1] == me[1]]
        key = (lambda r: (r[2], r[0])) if fn in TB else (lambda r: (r[2],))
        part.sort(key=key); n = len(part); i = part.index(me)
        before = [r for r in part if key(r) < key(me)]; peers = [r for r in part if key(r) == key(me)]
        upto = before + peers                                          # RANGE UNBOUNDED PRECEDING .. CURRENT ROW (with peers)
        if fn == 'row_number': x = i + 1
        elif fn == 'rank': x = len(before) + 1
        elif fn == 'dense_rank': x = len({key(r) for r in before}) + 1
        elif fn == 'percent_rank': x = len(before) / (n - 1) if n > 1 else 0.0
        elif fn == 'cume_dist': x = len(upto) / n
        elif fn == 'ntile3':
            sizes = [n // 3 + (b < n % 3) for b in range(3)]; acc = 0
            for b, sz in enumerate(sizes):
                if i < acc + sz: x = b + 1; break
                acc += sz
        elif fn == 'lag1': x = part[i - 1][3] if i >= 1 else None
        elif fn == 'lead2': x = part[i + 2][3] if i + 2 < n else None
        elif fn in ('sum_range', 'sum_rows'): x = sum(r[3] for r in upto)
        elif fn == 'sum_rows_2p': x = sum(r[3] for r in part[max(0, i - 2):i + 1])
        elif fn == 'sum_range_1p': x = sum(r[3] for r in part if me[2] - 1 <= r[2] <= me[2])
        elif fn == 'sum_groups_1p':
            gs = sorted({r[2] for r in part}); g = gs.index(me[2]); ok = set(gs[max(0, g - 1):g + 1]); x = sum(r[3] for r in part if r[2] in ok)
        elif fn == 'sum_all': x = sum(r[3] for r in part)
        elif fn == 'first_value': x = part[0][3]
        elif fn == 'last_value': x = upto[-1][3]
        elif fn == 'last_value_rows': x = part[-1][3]
        elif fn == 'nth_value2': x = upto[1][3] if len(upto) >= 2 else None
        elif fn == 'count_range': x = len(upto)
        out[me[0]] = x
    return [out[r[0]] for r in rows]
def gen():
    n = R.randint(1, 9); np_ = R.randint(1, 3); span = R.choice([2, 4, 8])
    return [(i, R.randint(1, np_), R.randint(-span, span), R.randint(-20, 50)) for i in range(n)]
db = sqlite3.connect(':memory:')
def real(fn, rows):
    db.execute('DROP TABLE IF EXISTS t'); db.execute('CREATE TABLE t(id INT, p INT, o INT, v INT)'); db.executemany('INSERT INTO t VALUES (?,?,?,?)', rows)
    return [r[0] for r in db.execute(f'SELECT {SQL[fn]} FROM t ORDER BY id')]
cases = [(fn, gen()) for _ in range(250) for fn in SQL]
d = tempfile.mkdtemp(); subprocess.run(['javac', '-d', d, 'WindowLab.java'], check=True)
inp = '\n'.join(f"{fn}#{','.join(f'{p}:{o}:{v}' for _, p, o, v in rows)}" for fn, rows in cases) + '\n'
java = subprocess.run(['java', '-cp', d, 'WindowLab', 'exec'], input=inp, capture_output=True, text=True).stdout.split('\n')
shutil.rmtree(d)
conv = lambda s: None if s == 'N' else (float(s) if ('.' in s or 'E' in s) else int(s))
if damage: java = [j + ' 0' if k % 100 == 0 else j for k, j in enumerate(java)]
bad_real = bad_py = 0; per = {}
for k, (fn, rows) in enumerate(cases):
    got = [conv(s) for s in java[k].split(' ')]; want = real(fn, rows); py = brute(fn, rows)
    if got != want:
        bad_real += 1; per[fn] = per.get(fn, 0) + 1
        if bad_real < 3 and not damage: print('DIFF', fn, rows, got, want)
    if got != py: bad_py += 1
ties = sum(len({(r[1], r[2]) for r in rows}) < len(rows) for _, rows in cases)
print(f'{len(cases):,} cases ({len(SQL)} functions x 250 tables, {ties:,} with tied ORDER BY values): Java vs REAL SQLite {bad_real} differ; Java vs brute-force Python {bad_py} differ' + (f'; by function: {per}' if per and not damage else ''))
```

Real output (the second line is the same script run with `damage`, which spoils 1 in 100 Java answers):

```text
4,750 cases (19 functions x 250 tables, 2,185 with tied ORDER BY values): Java vs REAL SQLite 0 differ; Java vs brute-force Python 0 differ
4,750 cases (19 functions x 250 tables, 2,185 with tied ORDER BY values): Java vs REAL SQLite 48 differ; Java vs brute-force Python 48 differ
```

## 9. Performance of window queries
> **In one line:** a window function needs its rows sorted by (partition, order); an index on those columns removes the sort, and filtering early (in `WHERE`) shrinks the work.
>
> **Picture:** sorting the exam papers by section and marks before ranking them: if they already arrive sorted, the ranking is a single pass.

- **Real SQLite plans** (end of the session): without an index `SCAN emp / USE TEMP B-TREE FOR ORDER BY`; with `INDEX(dept, salary)` the sort disappears (`SCAN emp USING INDEX idx_dept_sal`).
- MySQL (from memory): `EXPLAIN FORMAT=TREE` shows `Window aggregate` and a `Sort` step; windows with different `PARTITION BY/ORDER BY` need separate sorts, so define fewer distinct windows (the `WINDOW w AS (...)` clause helps readability and reuse).
- Filter before the window when the logic allows (fewer rows to sort). Filter **after** when the filter must not change the ranking.
- Big frames are fine for `SUM`/`AVG`/`COUNT` (databases keep running state), but `MIN`/`MAX` over a sliding frame may cost more (from memory: MySQL can't always remove rows from a running MIN).
- For reports over millions of rows, a window query is usually much cheaper than the correlated-subquery version; for "latest row per key" on a hot OLTP path, an index on `(key, at)` with `ORDER BY at DESC LIMIT 1` per key may be faster than ranking everything.

## 10. MySQL 8 vs SQLite vs PostgreSQL (MySQL and PostgreSQL from memory, not run on the box; the SQLite column was probed in `sqllab.py` Section 9)
| Feature | MySQL 8.0 | SQLite 3.46 (real) | PostgreSQL |
|---|---|---|---|
| Window functions | yes (8.0+) | yes | yes |
| `ROWS` / `RANGE` frames | yes | yes | yes |
| `GROUPS` frames, `EXCLUDE` | no | yes | yes |
| `FILTER (WHERE ...)` on aggregates | no (use `CASE`) | yes | yes |
| `QUALIFY` | no | no | no |
| CTEs and `WITH RECURSIVE` | yes (8.0+), `cte_max_recursion_depth` 1,000 | yes | yes |
| `LATERAL` derived tables | yes (8.0.14+) | no | yes |
| `INTERSECT` / `EXCEPT` | 8.0.31+ | yes | yes |
| `FULL OUTER JOIN` | no (UNION of LEFT and RIGHT) | yes (added in 3.39, from memory) | yes |
| `GROUP BY ... WITH ROLLUP` / `GROUPING()` | yes | no | `ROLLUP(...)` |
| Upsert | `ON DUPLICATE KEY UPDATE` | `ON CONFLICT ... DO UPDATE` | `ON CONFLICT ... DO UPDATE` |
| Median / percentiles | no built-in | no built-in | `PERCENTILE_CONT` |
| MySQL 5.7 | **no window functions, no CTEs**: correlated subqueries or user variables (`@rn := @rn + 1`, unreliable) | | |

## 11. Common mistakes
- Filtering a window result in the same `WHERE` (it doesn't exist yet): wrap it.
- `ROW_NUMBER()` without a unique tie-breaker, then wondering why a dedupe job deleted different rows.
- Running totals with the default `RANGE` frame and duplicate order values.
- `LAST_VALUE` with the default frame.
- `LAG` "yesterday" when days are missing.
- `ROWS 6 PRECEDING` for "last 7 days" with gaps.
- `RANK() <= 3` and expecting exactly three rows.
- `NOT IN (subquery)` where the subquery can return NULL.
- A recursive CTE with no termination guard over data that can contain a cycle.
- `WHERE` before the window changing the ranking when you only wanted to change what is displayed.
- Assuming the final `ORDER BY` affects the window order (it doesn't, and the window order doesn't sort the output).
- Using MySQL 8 features on a 5.7 replica or an old reporting server.

## 12. Every-corner checklist
- [ ] I can write `OVER (PARTITION BY ... ORDER BY ... ROWS/RANGE ...)` from memory and say the default frame with and without `ORDER BY`.
- [ ] I can explain ROW_NUMBER vs RANK vs DENSE_RANK with ties, and PERCENT_RANK, CUME_DIST and NTILE.
- [ ] I can write top-N per group, second-highest per group, and "latest per key".
- [ ] I can dedupe safely (tie-breaker, batches, then a unique constraint).
- [ ] I can write a running total, a moving average and percent of total, and explain ROWS vs RANGE vs GROUPS.
- [ ] I can solve gaps and islands and sessionisation.
- [ ] I can write a recursive CTE for a tree and a calendar, and guard it against cycles.
- [ ] I can pivot with CASE, compute a median, and avoid the NOT IN NULL trap.
- [ ] I know the logical order of a SELECT and why window functions can't be in WHERE.
- [ ] I know which of these MySQL 8 supports and what to do on MySQL 5.7.

## 13. Interview questions with answers
1. **Window function vs GROUP BY?** GROUP BY collapses rows into one per group; a window function keeps every row and adds a value computed over related rows.
2. **ROW_NUMBER vs RANK vs DENSE_RANK?** 1,2,3 (arbitrary among ties) vs 1,1,3 vs 1,1,2.
3. **Second-highest salary per department?** `DENSE_RANK() OVER (PARTITION BY dept ORDER BY salary DESC)` in a CTE, then `WHERE r = 2`.
4. **Delete duplicates keeping one?** `ROW_NUMBER() OVER (PARTITION BY key ORDER BY at DESC, id DESC)`, delete `rn > 1` (through a derived table in MySQL), then add a unique constraint.
5. **Running total?** `SUM(x) OVER (ORDER BY day, id ROWS UNBOUNDED PRECEDING)`; without the tie-breaker and `ROWS`, ties are added together.
6. **What is the default frame?** With ORDER BY: `RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW` (with peers); without: the whole partition.
7. **Why can't a window function be in WHERE?** Window functions are computed after WHERE, GROUP BY and HAVING; filter in an outer query.
8. **Longest login streak?** Islands: `day - ROW_NUMBER() OVER (PARTITION BY user ORDER BY day)` as a group key, count per group, take the max.
9. **What is a recursive CTE?** An anchor query `UNION ALL` a query that joins the CTE to itself, repeated until it returns no new rows; used for trees and series.
10. **Month-over-month growth?** `LAG(revenue) OVER (ORDER BY month)` and `(revenue - prev) / prev`, after filling missing months.
11. **NOT IN vs NOT EXISTS?** NOT IN returns nothing if the subquery yields a NULL; NOT EXISTS behaves; it also optimises well as an anti-join.
12. **How do you make a window query fast?** Index (partition columns, order columns), filter early when allowed, reuse one window definition.

## 14. Scenario-based questions
1. **A DMS report needs each vessel's latest certificate status.** `ROW_NUMBER() OVER (PARTITION BY vessel_id ORDER BY issued_at DESC, id DESC) = 1` in a CTE; index `(vessel_id, issued_at)`.
2. **A nightly job "removes duplicate documents" and deleted different rows on two nights.** It used `ROW_NUMBER()` ordered by a non-unique `created_at`; add `id` as a tie-breaker and a unique constraint on the business key.
3. **A dashboard's running revenue jumps by two days' worth on one day.** Several rows share the same timestamp and the default RANGE frame adds them together; use `ROWS` with a tie-breaker, or aggregate per day first.
4. **Finance wants "average order value of the last 7 days" per day, and some days have no orders.** `RANGE BETWEEN INTERVAL 6 DAY PRECEDING AND CURRENT ROW` on a date (MySQL 8), or a calendar CTE plus `ROWS 6 PRECEDING`.
5. **Show each user's sessions where a gap over 30 minutes starts a new session.** `LAG(at)` for the gap, `CASE WHEN gap > 30 min THEN 1 ELSE 0 END` as a flag, `SUM(flag) OVER (PARTITION BY user ORDER BY at ROWS UNBOUNDED PRECEDING)` as the session number.
6. **The folder-tree query never finishes.** A cycle in `parent_id`; add a depth limit or path check, then fix the data and add a check in the application.
7. **The production database is still MySQL 5.7.** No window functions or CTEs: correlated subqueries or joins to a grouped derived table, or do the ranking in Java; plan the 8.0 upgrade (5.7 is end of life, from memory, Oct 2023).
8. **A "users not in the blocked list" query suddenly returns no users.** Someone inserted a NULL into `blocked.user`; switch to `NOT EXISTS` and make the column `NOT NULL`.
9. **Top 3 sellers per region must be exactly 3 rows even with ties.** `ROW_NUMBER` with a documented tie-breaker (e.g. higher revenue, then earlier first sale, then id).
10. **Rank 50 million rows by score for a leaderboard on every request.** Too heavy per request: precompute ranks periodically, or use Redis sorted sets; the window query is for the batch job.

## 15. Practice tasks
- In `sqllab.py`, change the running total to `ORDER BY day` with `ROWS UNBOUNDED PRECEDING` and see which day-2 row comes first; explain why that is unsafe.
- Write "the 2nd highest salary in each department, or NULL if there is none" with `DENSE_RANK` and a `LEFT JOIN` to the department list.
- Find each user's longest streak with the islands query plus `MAX`.
- Write a recursive CTE that lists all ancestors of folder 4 (`certificates`).
- The practice set: [day-11-practice-problems.md](day-11-practice-problems.md).

## 16. Quick revision
- Window = `f() OVER (PARTITION BY ... ORDER BY ... frame)`; keeps every row.
- Order of evaluation: FROM → WHERE → GROUP BY → HAVING → **window** → SELECT → DISTINCT → ORDER BY → LIMIT.
- ROW_NUMBER 1,2,3 · RANK 1,1,3 · DENSE_RANK 1,1,2 · always add a unique tie-breaker for ROW_NUMBER.
- Default frame with ORDER BY = RANGE ... CURRENT ROW (peers included, LAST_VALUE = current row).
- ROWS counts rows, RANGE uses values, GROUPS counts peer groups (not MySQL).
- Patterns: top-N (rank in a CTE, filter outside), dedupe (ROW_NUMBER > 1), islands (value − row_number), recursive CTE (anchor UNION ALL step, guard cycles), pivot (SUM(CASE)), median (middle rows), NOT EXISTS over NOT IN.
- MySQL 8: windows, CTEs, LATERAL; no GROUPS, FILTER, QUALIFY, FULL OUTER JOIN. MySQL 5.7: none of it.
- **Next:** Day 12, gRPC and protobuf.
