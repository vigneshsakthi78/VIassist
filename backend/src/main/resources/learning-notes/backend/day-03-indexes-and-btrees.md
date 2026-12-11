# Backend Day 3: Indexes and How a B-tree Index Works Inside

**Goal:** know when a query can use an index and when it can't, design single-column, composite, covering, unique, partial and expression indexes, read a query plan, and explain how a B-tree finds one row among millions in three or four page reads. Every query runs on the practice shop database ([shop.sql](shop.sql)) with Python's built-in `sqlite3` (SQLite 3.46.1), and every plan and result shown was produced by running it. Section 12 builds a B+tree in Java and checks it against `TreeMap` on 200,000 random operations, and section 13 opens SQLite's real index pages with the `dbstat` table to measure the depth of a 1-million-row index.

---

## 1. Simple explanation
> **In one line:** an index is a separate, sorted copy of one or more columns, each entry pointing back to its row, so the database can jump to matching rows (like a book's index) instead of reading the whole table.
>
> **Picture:** the index at the back of a textbook: to find "B-tree" you don't read all 600 pages; you look it up alphabetically, which tells you "page 412", and you open page 412.

Without an index, `WHERE customer_id = 42` on a table of 10 million orders reads all 10 million rows (a **full table scan**). With an index on `customer_id`, the database walks a sorted tree of about 3 or 4 pages to the entries for 42 and reads only those rows.

The price is paid on writes: every `INSERT`, every `DELETE` and every `UPDATE` of an indexed column must also update each index. An index is a trade-off: **faster reads of some queries, slower writes, more storage**.

Three facts carry most of this note:
1. A B-tree index keeps keys **sorted**, so it serves equality (`=`), ranges (`<`, `BETWEEN`, `LIKE 'abc%'`), `ORDER BY` and `MIN`/`MAX` on its columns.
2. A composite index on `(a, b)` is sorted by `a` first, then by `b`, like a phone book sorted by surname, then first name. It helps queries that constrain `a`, or `a` and `b`, but not `b` alone (the **leftmost-prefix rule**).
3. The index is used only if the query compares the **bare column**: `WHERE substr(order_date, 1, 7) = '2025-09'` can't use an index on `order_date`, but the equivalent range `order_date >= '2025-09-01' AND order_date < '2025-10-01'` can.

## 2. Key definitions
> **In one line:** a dozen terms cover indexing: scan vs seek, B-tree, page, fan-out, height, leaf, clustered vs secondary, composite, covering, selectivity and the planner's statistics.
>
> **Picture:** a library: the shelves are the table, the card catalogue is the index, and each drawer of cards is a page.

| Term | Meaning |
|---|---|
| Full table scan | read every row of the table (SQLite plan: `SCAN t`) |
| Index seek / search | walk the tree to the first matching key, then read forwards (`SEARCH t USING INDEX …`) |
| B-tree / B+tree | a balanced tree of pages; every leaf is at the same depth; keys in each page are sorted. In a B+tree all entries live in the leaves and the inner pages only route. |
| Page | the unit the database reads and writes (4 KB in SQLite by default, 8 KB in PostgreSQL, 16 KB in MySQL InnoDB) |
| Fan-out | how many children one inner page points to (hundreds, for small keys) |
| Height (depth) | number of page reads from the root to a leaf: about log_fanout(N) |
| Clustered index | the table itself is stored in key order (SQLite rowid tables, InnoDB primary key, SQL Server clustered index) |
| Secondary index | a separate tree of (key → row locator): rowid in SQLite, primary key in InnoDB, a tuple id (ctid) in PostgreSQL |
| Composite index | an index on several columns, sorted by the first, then the second, … |
| Covering index | contains every column the query needs, so the table is never touched (an "index-only scan") |
| Selectivity | the fraction of rows a condition keeps; an index pays off when it's small |
| Statistics | row counts and value distributions the planner uses to choose a plan (`ANALYZE`) |

## 3. Your first index, and how to see whether it's used
> **In one line:** `CREATE INDEX name ON table(columns)` builds the index; `EXPLAIN QUERY PLAN` (SQLite) or `EXPLAIN` (PostgreSQL, MySQL) shows whether a query **scans** the table or **searches** an index.
>
> **Picture:** before and after putting tabs on a thick binder: same pages, but now you can flip straight to the section.

```sql
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE customer_id = 1; -- before: no index on customer_id
CREATE INDEX idx_orders_customer ON orders(customer_id);                   -- build the index (a sorted copy of customer_id + rowid)
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE customer_id = 1; -- after: same query
SELECT id, order_date FROM orders WHERE customer_id = 1 ORDER BY id;        -- the result doesn't change, only the speed
```

```text
id  parent  notused  detail
--  ------  -------  -----------
2   0       0        SCAN orders

id  parent  notused  detail
--  ------  -------  -------------------------------------------------------------
3   0       0        SEARCH orders USING INDEX idx_orders_customer (customer_id=?)

id  order_date
--  ----------
1   2025-08-01
3   2025-08-15
11  2025-12-01
```

- **SCAN orders**: read every row and test the condition.
- **SEARCH orders USING INDEX idx_orders_customer (customer_id=?)**: walk the index to `customer_id = 1`, read the matching entries, and use each entry's rowid to fetch the row (for `order_date`).
- An index never changes **what** a query returns, only **how** it's computed. (One exception: without `ORDER BY`, the incidental row order can change when a new index is used, which is another reason to always write `ORDER BY`.)
- Naming convention: `idx_<table>_<columns>`. Remove an index with `DROP INDEX idx_orders_customer;`.

On a 12-row table both plans finish instantly; the difference shows up at scale (section 11 times it on 1 million rows). The **plan** is what you check during development, because it tells you how the query will behave when the table is large.

## 4. What a B-tree index can do: equality, ranges, sorting, MIN/MAX, joins
> **In one line:** because entries are sorted, one index serves `=`, `IN`, `<`/`>`/`BETWEEN`, prefix `LIKE`, `ORDER BY` without a sort, `MIN`/`MAX` in one lookup, and the inner side of joins.
>
> **Picture:** a dictionary: you can find one word, all words between "cat" and "dog", read them in order, or open the very first or last word, all because it's sorted.

```sql
CREATE INDEX idx_orders_date ON orders(order_date);                                          -- one sorted index on the date
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE order_date BETWEEN '2025-09-01' AND '2025-09-30'; -- range: seek to the start, read until the end
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders ORDER BY order_date DESC LIMIT 3;      -- ORDER BY: read the index backwards, no sort step
EXPLAIN QUERY PLAN SELECT MAX(order_date) FROM orders;                                     -- MAX: one lookup at the right edge of the tree
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE order_date > '2025-11-01' ORDER BY order_date; -- range AND order from the same index
```

```text
id  parent  notused  detail
--  ------  -------  ----------------------------------------------------------------------------------
2   0       0        SEARCH orders USING COVERING INDEX idx_orders_date (order_date>? AND order_date<?)

id  parent  notused  detail
--  ------  -------  ------------------------------------------------
4   0       0        SCAN orders USING COVERING INDEX idx_orders_date

id  parent  notused  detail
--  ------  -------  --------------------------------------------------
3   0       0        SEARCH orders USING COVERING INDEX idx_orders_date

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------------
3   0       0        SEARCH orders USING COVERING INDEX idx_orders_date (order_date>?)
```

Each of these used the index:
- **Range**: `SEARCH … (order_date>? AND order_date<?)`. `BETWEEN` became two bounds; the plan prints `>`/`<` for both strict and inclusive bounds, so don't read inclusiveness from it.
- **ORDER BY … DESC LIMIT 3**: `SCAN orders USING COVERING INDEX`, with no `USE TEMP B-TREE FOR ORDER BY` line. The index is already in order, so the database reads its last 3 entries and stops.
- **MAX**: a single search at one edge of the tree, which is why `MIN`/`MAX` on an indexed column is instant on any table size.
- **COVERING** appears in all four plans: each query needs only `order_date` and `id`, and the index entries already hold the date plus the rowid (which **is** `id` for an `INTEGER PRIMARY KEY`), so the table itself is never read (more in section 6).

**Joins:** Day 2's plan showed `SEARCH c USING INTEGER PRIMARY KEY` for `orders JOIN customers`: the join looked up each customer by its primary-key index. For the reverse direction (customer → their orders), the index from section 3 on `orders(customer_id)` does the same job:

```sql
CREATE INDEX idx_orders_customer ON orders(customer_id);                 -- index the foreign key
EXPLAIN QUERY PLAN SELECT c.name, COUNT(o.id) FROM customers c LEFT JOIN orders o ON o.customer_id = c.id GROUP BY c.id; -- Day 2's LEFT JOIN
```

```text
id  parent  notused  detail
--  ------  -------  ---------------------------------------------------------------------------
7   0       0        SCAN c
9   0       0        SEARCH o USING COVERING INDEX idx_orders_customer (customer_id=?) LEFT-JOIN
```

Compare with Day 2 (section 13.2): the `AUTOMATIC COVERING INDEX` and the Bloom filter are gone, because a real index exists. **Rule:** index your foreign-key columns. Some databases do it automatically (MySQL InnoDB requires an index on a foreign key and creates one); PostgreSQL and SQLite don't.

## 5. Composite indexes and the leftmost-prefix rule
> **In one line:** an index on `(a, b)` is sorted by `a`, and by `b` only **within** equal values of `a`; so it can seek on `a`, on `a = ? AND b …`, and serve `ORDER BY a, b`, but it can't seek on `b` alone.
>
> **Picture:** a phone book sorted by surname, then first name: finding every "Kumar" is easy, and so is "Kumar, Priya"; finding every "Priya" means reading the whole book.

**Dry run 1: the entries of an index on `orders(status, order_date)`, in index order**

| Position | status | order_date | rowid (id) |
|---|---|---|---|
| 1 | cancelled | 2025-09-02 | 4 |
| 2 | paid | 2025-08-01 | 1 |
| 3 | paid | 2025-09-10 | 5 |
| 4 | paid | 2025-10-05 | 7 |
| 5 | paid | 2025-11-02 | 9 |
| 6 | paid | 2025-12-01 | 11 |
| 7 | paid | 2025-12-03 | 12 |
| 8 | shipped | 2025-08-03 | 2 |
| 9 | shipped | 2025-08-15 | 3 |
| … | shipped | … | … |

- `status = 'paid' AND order_date > '2025-10-01'`: seek to (paid, 2025-10-01), read positions 4–7, stop at the first non-paid entry. **Both columns used.**
- `status = 'paid'`: positions 2–7, a contiguous block. **First column used.**
- `order_date > '2025-10-01'` alone: matching dates are scattered (positions 4–7 **and** somewhere among the shipped ones), so there's no single place to seek to. The database must read the **whole** index (or table).

```sql
CREATE INDEX idx_orders_status_date ON orders(status, order_date);  -- composite: status first, then date
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE status = 'paid' AND order_date > '2025-10-01'; -- both columns: seek
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE status = 'paid';                            -- leftmost column: seek
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE order_date > '2025-10-01';                  -- second column only: no seek
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE status = 'paid' ORDER BY order_date; -- seek AND sorted output
```

```text
id  parent  notused  detail
--  ------  -------  -------------------------------------------------------------------------------------
2   0       0        SEARCH orders USING COVERING INDEX idx_orders_status_date (status=? AND order_date>?)

id  parent  notused  detail
--  ------  -------  --------------------------------------------------------------------
2   0       0        SEARCH orders USING COVERING INDEX idx_orders_status_date (status=?)

id  parent  notused  detail
--  ------  -------  -------------------------------------------------------
2   0       0        SCAN orders USING COVERING INDEX idx_orders_status_date

id  parent  notused  detail
--  ------  -------  --------------------------------------------------------------------
3   0       0        SEARCH orders USING COVERING INDEX idx_orders_status_date (status=?)
```

The third plan says **SCAN** … USING COVERING INDEX: SQLite reads every index entry (cheaper than the table, because the index is narrower) but can't seek. The fourth plan has no sort step: within `status = 'paid'` the entries are already in date order.

**How to order the columns of a composite index:**
1. Columns tested with **equality** first, then the **range** or sort column: `(status, order_date)` serves `status = ? AND order_date > ?`; `(order_date, status)` would seek only on the date range and then filter status entry by entry.
2. Among equality columns, put the one used by the most queries first, so more queries can use the prefix. ("Most selective first" is a common rule of thumb, but query coverage matters more.)
3. An index on `(a, b)` makes a separate index on `(a)` redundant; an index on `(b)` is not.

Some databases can sometimes use a non-leading column: Oracle's and MySQL 8's **skip scan**, and SQLite's skip-scan after `ANALYZE` when the first column has very few distinct values. Treat it as a bonus, not a design tool.

## 6. Covering indexes: answering from the index alone
> **In one line:** if an index contains every column a query reads (in `SELECT`, `WHERE`, `ORDER BY`), the database never visits the table; SQLite says `USING COVERING INDEX`, PostgreSQL says `Index Only Scan`.
>
> **Picture:** the book's index itself lists the one fact you need ("B-tree: invented 1970"), so you never open page 412.

```sql
CREATE INDEX idx_items_product ON order_items(product_id);                                  -- key: product_id (+ rowid)
EXPLAIN QUERY PLAN SELECT product_id, COUNT(*) FROM order_items GROUP BY product_id;        -- needs only product_id: covered
EXPLAIN QUERY PLAN SELECT product_id, SUM(qty) FROM order_items GROUP BY product_id;        -- needs qty too: index + table
CREATE INDEX idx_items_product_qty ON order_items(product_id, qty);                         -- add qty to the index
EXPLAIN QUERY PLAN SELECT product_id, SUM(qty) FROM order_items GROUP BY product_id;        -- covered again
```

```text
id  parent  notused  detail
--  ------  -------  -------------------------------------------------------
6   0       0        SCAN order_items USING COVERING INDEX idx_items_product

id  parent  notused  detail
--  ------  -------  ----------------------------------------------
7   0       0        SCAN order_items USING INDEX idx_items_product

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------
6   0       0        SCAN order_items USING COVERING INDEX idx_items_product_qty
```

- Plan 2 reads `idx_items_product` in `product_id` order (so grouping needs no sort) but must fetch each row from the table for `qty`.
- After adding `(product_id, qty)`, plan 3 reads only the index. On a big table that removes one random page read per row.
- PostgreSQL 11+ and SQL Server can add non-key columns with `INCLUDE (qty)`: they're stored in the leaves for covering but don't affect the sort order.
- `order_items` has no rowid alias, but its `PRIMARY KEY (order_id, product_id)` built an automatic index (`sqlite_autoindex_order_items_1`) that is covering for queries on those two columns.

## 7. When an index can't help: sargable vs non-sargable conditions
> **In one line:** an index is only searchable when the condition compares the **bare column** with a value in a way that matches the sort order ("sargable"); wrapping the column in a function or arithmetic, a leading `%`, `<>` and (in SQLite) case-insensitive `LIKE` force a scan.
>
> **Picture:** a dictionary sorted by spelling can't help you find "words whose third letter is r": the sort order doesn't match the question.

```sql
CREATE INDEX idx_orders_date ON orders(order_date);                                  -- sorted by date text
CREATE INDEX idx_products_price ON products(price_cents);                            -- sorted by price
CREATE INDEX idx_products_name ON products(name);                                    -- sorted by name (binary)
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE substr(order_date, 1, 7) = '2025-09'; -- function on the column: scan
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE order_date >= '2025-09-01' AND order_date < '2025-10-01'; -- same rows as a range: search
EXPLAIN QUERY PLAN SELECT id FROM products WHERE price_cents / 100 > 10000;          -- arithmetic on the column: scan
EXPLAIN QUERY PLAN SELECT id FROM products WHERE price_cents > 1000000;              -- move the arithmetic to the value: search
EXPLAIN QUERY PLAN SELECT id FROM products WHERE name LIKE 'La%';                    -- SQLite's LIKE ignores case: can't use a binary index
EXPLAIN QUERY PLAN SELECT id FROM products WHERE name GLOB 'La*';                    -- case-sensitive prefix: search
EXPLAIN QUERY PLAN SELECT id FROM products WHERE name LIKE '%amp';                   -- leading wildcard: scan everywhere
```

```text
id  parent  notused  detail
--  ------  -------  ------------------------------------------------
2   0       0        SCAN orders USING COVERING INDEX idx_orders_date

id  parent  notused  detail
--  ------  -------  ----------------------------------------------------------------------------------
2   0       0        SEARCH orders USING COVERING INDEX idx_orders_date (order_date>? AND order_date<?)

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------
2   0       0        SCAN products USING COVERING INDEX idx_products_price

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------------------
2   0       0        SEARCH products USING COVERING INDEX idx_products_price (price_cents>?)

id  parent  notused  detail
--  ------  -------  ----------------------------------------------------
2   0       0        SCAN products USING COVERING INDEX idx_products_name

id  parent  notused  detail
--  ------  -------  --------------------------------------------------------------------------
2   0       0        SEARCH products USING COVERING INDEX idx_products_name (name>? AND name<?)

id  parent  notused  detail
--  ------  -------  ----------------------------------------------------
2   0       0        SCAN products USING COVERING INDEX idx_products_name
```

| Non-sargable | Sargable rewrite |
|---|---|
| `substr(order_date, 1, 7) = '2025-09'` | `order_date >= '2025-09-01' AND order_date < '2025-10-01'` |
| `price_cents / 100 > 10000` | `price_cents > 1000000` |
| `YEAR(created_at) = 2025` (MySQL) | `created_at >= '2025-01-01' AND created_at < '2026-01-01'` |
| `lower(email) = 'a@x.io'` | store emails lower-case, or an **expression index** on `lower(email)` |
| `name LIKE '%amp'` | full-text search (FTS5, PostgreSQL `tsvector`/trigram GIN) or a reversed-string column |
| `COALESCE(city, '') = 'Delhi'` | `city = 'Delhi'` (NULL can't equal 'Delhi' anyway) |

Notes on the plans above:
- "SCAN … USING COVERING INDEX" still reads every entry; it's a narrower scan, not a search.
- **LIKE and indexes differ by database.** SQLite uses an index for `LIKE 'La%'` only if the index is `COLLATE NOCASE` (or after `PRAGMA case_sensitive_like = ON`). MySQL uses its normal index for prefix `LIKE`. PostgreSQL needs the `C` collation or a `text_pattern_ops` index.
- **Implicit type conversion** is a classic MySQL trap: comparing a `VARCHAR` column with a number (`WHERE phone = 9876543210`) converts every row's value and can't use the index. Compare with a string literal.
- **`<>` and `NOT IN`** match almost everything, so a scan is usually the right plan anyway.

**Expression indexes** fix the function case when you can't rewrite the query:

```sql
CREATE INDEX idx_orders_month ON orders(substr(order_date, 1, 7));                  -- index the expression itself
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE substr(order_date, 1, 7) = '2025-09'; -- the same expression now searches
SELECT id FROM orders WHERE substr(order_date, 1, 7) = '2025-09' ORDER BY id;       -- same rows as before
```

```text
id  parent  notused  detail
--  ------  -------  -----------------------------------------------------
3   0       0        SEARCH orders USING INDEX idx_orders_month (<expr>=?)

id
--
4
5
6
```

The query must use **exactly** the indexed expression. PostgreSQL, Oracle and SQLite (3.9+) support expression indexes; MySQL 8.0.13+ supports functional key parts.

## 8. The cost of an index: slower writes and more storage
> **In one line:** every index is another B-tree to update on each `INSERT`, `DELETE` and change of an indexed column, and it takes disk and cache space; add indexes for real, frequent queries, not "just in case".
>
> **Picture:** every extra catalogue in a library means another card to file each time a new book arrives.

```python
import random, sqlite3, time                                    # data, database, timer

def load(n_indexes):                                            # insert 300k rows into a table with 0..3 secondary indexes
    random.seed(5)                                              # same data every time
    con = sqlite3.connect(":memory:")                           # fresh database
    con.execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INT, status TEXT, order_date TEXT, total INT)")  # wide-ish table
    ddl = ["CREATE INDEX i1 ON orders(customer_id)", "CREATE INDEX i2 ON orders(status, order_date)", "CREATE INDEX i3 ON orders(total)"]  # candidate indexes
    for stmt in ddl[:n_indexes]: con.execute(stmt)              # create them BEFORE loading
    rows = [(i, random.randint(1, 50_000), random.choice(["paid", "shipped", "cancelled"]),
             f"2025-{random.randint(1, 12):02d}-{random.randint(1, 28):02d}", random.randint(100, 100_000)) for i in range(300_000)]  # 300k rows
    t0 = time.perf_counter()                                    # time only the inserts
    con.executemany("INSERT INTO orders VALUES (?, ?, ?, ?, ?)", rows)  # one implicit transaction
    con.commit()                                                # finish it
    elapsed = time.perf_counter() - t0                          # seconds
    pages = con.execute("PRAGMA page_count").fetchone()[0]      # database size in 4 KB pages
    con.close()                                                 # done
    return elapsed, pages                                       # time and size

results = [load(k) for k in range(4)]                        # 0, 1, 2 and 3 secondary indexes
base_pages = results[0][1]                                      # size of the bare table
for k, (t, pages) in enumerate(results):                        # one line per configuration
    print(f"{k} secondary indexes: database size {pages / base_pages:.2f}x the bare table")  # page counts are exact
print("inserting with 3 indexes was slower than with none:", results[3][0] > results[0][0])  # times vary, so print a comparison
```

```text
0 secondary indexes: database size 1.00x the bare table
1 secondary indexes: database size 1.37x the bare table
2 secondary indexes: database size 2.24x the bare table
3 secondary indexes: database size 2.62x the bare table
inserting with 3 indexes was slower than with none: True
```

Measured over three runs on this box, inserting 300,000 rows took about 0.21 s with no secondary index, 0.41 s with one, 0.76 s with two and 1.0 s with three: almost **5 times** slower with three indexes. The database grew to 2.62 times the bare table's size. The `(status, order_date)` index costs the most, because its keys are long text values. Inserting rows in **random** key order into an index costs more than appending in order: each insert lands on a random leaf page, and on disk that means more page reads and more page splits. That's also why bulk loads often drop the indexes, load, and recreate them (building an index from sorted data is faster than inserting into it row by row).

## 9. Primary keys, unique indexes, clustered vs heap tables
> **In one line:** a primary key or `UNIQUE` constraint is enforced by a unique index; whether the **table itself** is stored in primary-key order (clustered: SQLite rowid tables, MySQL InnoDB) or as an unordered heap with separate indexes (PostgreSQL) changes what a secondary index points to and how expensive lookups are.
>
> **Picture:** clustered is a library where the books stand on the shelves in catalogue-number order; a heap is books placed wherever there's space, with every catalogue (including the main one) pointing to a shelf position.

```sql
CREATE UNIQUE INDEX idx_customers_name_city ON customers(name, city);   -- no two customers with the same name in the same city
INSERT INTO customers (id, name, city, joined) VALUES (9, 'Asha', 'Chennai', '2025-08-01'); -- duplicate (Asha, Chennai)
```

```text
Error: UNIQUE constraint failed: customers.name, customers.city
```

```sql
CREATE UNIQUE INDEX idx_customers_name_city ON customers(name, city);   -- same unique index
INSERT INTO customers (id, name, city, joined) VALUES (9, 'Priya', NULL, '2025-08-01'); -- a second (Priya, NULL)
SELECT id, name, city FROM customers WHERE name = 'Priya' ORDER BY id;  -- both rows exist
```

```text
id  name   city
--  -----  ----
5   Priya  NULL
9   Priya  NULL
```

**NULLs are not equal to each other in a unique index** (in SQLite, PostgreSQL and MySQL), so two `(Priya, NULL)` rows are allowed. **Oracle is the exception for multi-column keys:** only an all-NULL key is exempt; two `(Priya, NULL)` rows clash because the non-null parts are identical (Oracle Concepts, "Unique Constraints"). PostgreSQL 15+ has `UNIQUE NULLS NOT DISTINCT` to forbid them; SQL Server allows only one NULL by default.

| | SQLite (rowid table) | MySQL InnoDB | PostgreSQL |
|---|---|---|---|
| Table storage | B-tree keyed by rowid (`INTEGER PRIMARY KEY` **is** the rowid) | B+tree clustered by the primary key | heap (unordered pages) |
| Secondary index stores | key + rowid | key + **primary key** | key + tuple id (page, slot) |
| Lookup through a secondary index | index search, then rowid search | index search, then primary-key search | index search, then heap page fetch |
| Consequence | small integer keys keep everything compact | a wide primary key (UUID string) bloats every secondary index; random UUIDs scatter inserts | updates create new row versions; `VACUUM` and HOT updates matter |

SQLite also supports `WITHOUT ROWID` tables, which are clustered on their declared primary key like InnoDB.

## 10. Statistics and the planner: why the same index is used for one value and not another
> **In one line:** the planner estimates how many rows each condition matches from **statistics** (`ANALYZE`); if a value matches a large fraction of the table, a full scan is cheaper than thousands of index lookups, and if the statistics are only averages, skewed data can fool it.
>
> **Picture:** a delivery driver choosing a route from a traffic report: with an up-to-date report the choice is good; with "average traffic" for a road that's empty at night and jammed at 6 PM, the choice is often wrong.

Why not always use the index? Each index match costs a lookup into the table (a random page read on disk); reading the table sequentially costs one read per page for many rows. As a rule of thumb, when a condition matches more than roughly 5 to 20 % of the rows, a scan wins.

The program below builds 200,000 orders where 99.9 % are `paid` and 0.1 % are `refunded`, then shows the plans before and after `ANALYZE`:

```python
import random, sqlite3, time                                       # data, database, timer

random.seed(9)                                                     # repeatable
con = sqlite3.connect(":memory:")                                  # in-memory database
con.execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, status TEXT, total INTEGER)")  # simplified orders
con.executemany("INSERT INTO orders VALUES (?, ?, ?)",
                [(i, "refunded" if i % 1000 == 0 else "paid", random.randint(1, 1000)) for i in range(200_000)])  # 200 refunded, 199,800 paid
con.execute("CREATE INDEX idx_status ON orders(status)")          # index on a very skewed column
q_paid = "SELECT SUM(total) FROM orders WHERE status = 'paid'"     # matches 99.9% of rows
q_rare = "SELECT SUM(total) FROM orders WHERE status = 'refunded'" # matches 0.1% of rows

def plan(q): return con.execute("EXPLAIN QUERY PLAN " + q).fetchall()[0][3]  # the plan's detail text
def ms(q):                                                         # median of 5 runs, in milliseconds
    times = []                                                     # samples
    for _ in range(5):                                             # repeat to smooth out noise
        t0 = time.perf_counter(); con.execute(q).fetchall(); times.append((time.perf_counter() - t0) * 1000)  # one run
    return sorted(times)[2]                                        # median

print("no statistics:   paid ->", plan(q_paid), "| refunded ->", plan(q_rare))   # the planner guesses
con.execute("ANALYZE")                                             # collect statistics
print("stat1 row:", con.execute("SELECT idx, stat FROM sqlite_stat1").fetchall())  # what the planner learned
print("after ANALYZE:   paid ->", plan(q_paid), "| refunded ->", plan(q_rare))   # now it knows the AVERAGE
rare_scan = ms(q_rare)                                             # the rare value now gets a full scan
con.execute("CREATE INDEX idx_refunded ON orders(status) WHERE status = 'refunded'")  # a partial index for the rare value
print("partial index:   paid ->", plan(q_paid), "| refunded ->", plan(q_rare))   # the rare value gets an index again
print("refunded query at least 5x faster with the partial index:", ms(q_rare) * 5 < rare_scan)  # timings vary: print a comparison
```

```text
no statistics:   paid -> SEARCH orders USING INDEX idx_status (status=?) | refunded -> SEARCH orders USING INDEX idx_status (status=?)
stat1 row: [('idx_status', '200000 100000')]
after ANALYZE:   paid -> SCAN orders | refunded -> SCAN orders
partial index:   paid -> SCAN orders | refunded -> SEARCH orders USING INDEX idx_refunded (status=?)
refunded query at least 5x faster with the partial index: True
```

What happened:
- **Without statistics** SQLite assumed an equality on an indexed column is selective, so it used the index for both values. For `paid` that means 199,800 index lookups plus row fetches, slower than a scan.
- **`sqlite_stat1` = `200000 100000`** means "200,000 rows; on average 100,000 rows per distinct `status`". With only that average, both values look unselective, so SQLite now **scans** for both, which makes the rare `refunded` query slower than before.
- PostgreSQL keeps **most-common-value lists and histograms** per column (`pg_stats`), so it would scan for `paid` and use the index for `refunded`. SQLite can do this too when built with `SQLITE_ENABLE_STAT4`, but Python's bundled SQLite here isn't.
- A **partial index** (`… WHERE status = 'refunded'`) contains only the rare rows: it's tiny, cheap to maintain, and makes the rare query fast again. PostgreSQL and SQLite support partial indexes; MySQL doesn't.

**Practical rules:** run `ANALYZE` after bulk loads (PostgreSQL's autovacuum does it automatically; MySQL updates InnoDB statistics on its own), check plans with realistic data volumes, and treat a plan that changed after a data load as a statistics question first.

## 11. Keyset pagination: why `OFFSET` gets slower and a seek doesn't
> **In one line:** `LIMIT 20 OFFSET 500000` must walk past 500,000 entries before returning 20; keyset pagination (`WHERE id > :last_id ORDER BY id LIMIT 20`) seeks straight to the page through the index, so page 25,000 costs the same as page 1.
>
> **Picture:** finding page 500 of a book by flipping one page at a time from the start, vs opening it at the bookmark you left last time.

```python
import sqlite3, time                                                  # database, timer

con = sqlite3.connect(":memory:")                                     # in-memory database
con.execute("CREATE TABLE events (id INTEGER PRIMARY KEY, payload TEXT)")  # id is the rowid: already a B-tree key
con.executemany("INSERT INTO events VALUES (?, ?)", ((i, f"event {i}") for i in range(1, 1_000_001)))  # 1M rows

def best(q, args):                                                    # best of 5 runs, milliseconds
    out = []                                                          # samples
    for _ in range(5):                                                # repeat
        t0 = time.perf_counter(); rows = con.execute(q, args).fetchall(); out.append((time.perf_counter() - t0) * 1000)  # one run
    return min(out), rows                                             # fastest run and the rows

t_off, a = best("SELECT id FROM events ORDER BY id LIMIT 20 OFFSET 900000", ())   # page 45,001 by OFFSET
t_key, b = best("SELECT id FROM events WHERE id > ? ORDER BY id LIMIT 20", (900000,))  # same page by keyset
print("same 20 rows:", a == b, "| first id:", b[0][0], "| last id:", b[-1][0])   # correctness first
print("keyset at least 20x faster than OFFSET for a deep page:", t_key * 20 < t_off)  # timings vary: print a comparison
print("plan:", con.execute("EXPLAIN QUERY PLAN SELECT id FROM events WHERE id > ? ORDER BY id LIMIT 20", (900000,)).fetchall()[0][3])  # a seek
```

```text
same 20 rows: True | first id: 900001 | last id: 900020
keyset at least 20x faster than OFFSET for a deep page: True
plan: SEARCH events USING INTEGER PRIMARY KEY (rowid>?)
```

Over three runs on this box the OFFSET query took about 5.7 ms and the keyset query about 0.006 ms (roughly 900 times faster); the gap grows linearly with the page number. Keyset pagination needs a **unique, indexed sort key** (or a composite like `(created_at, id)` with `WHERE (created_at, id) > (?, ?)`). The client sends the last key it saw instead of a page number, so "jump to page 731" isn't possible; infinite scroll and APIs with `next_cursor` are the natural fit.

## 12. How a B-tree works inside
> **In one line:** a B-tree is a balanced tree of fixed-size pages, each holding hundreds of sorted keys; a search reads one page per level (about log base 200 of N: 3 or 4 pages for millions of rows), and an insert that overfills a page splits it in two and pushes a separator key up, so the tree grows at the root and stays perfectly balanced.
>
> **Picture:** a company's filing system: the front cabinet has labelled drawers ("A–F", "G–M", …), each drawer has labelled folders, and each folder has the papers. Three looks and you're holding the right paper; when a folder gets too fat, you split it into two folders and add a label in the drawer.

**12.1 Why a tree of pages, not a binary tree.** Disks and SSDs read whole pages (4–16 KB), and RAM caches work in blocks too. A binary search tree (like Java's `TreeMap`) of 1 million keys is about 20 levels deep, which is 20 random page reads if each node sits on a different page. A B-tree packs hundreds of keys into each page, so every read narrows the search by a factor of hundreds:

| Keys per page (fan-out) | Levels for 1 million keys | Levels for 1 billion keys |
|---|---|---|
| 2 (binary tree) | 20 | 30 |
| 100 | 3 | 5 |
| 300 | 3 | 4 |

Levels ≈ ⌈log_fanout(N)⌉. The root and the next level are almost always cached in memory, so a lookup in a billion-row table typically costs one or two real disk reads.

**12.2 B+tree layout** (what databases actually use):
- **Leaf pages** hold the keys in sorted order, each with its value (the row, for a clustered table) or a row locator (for a secondary index). Each leaf links to its right neighbour, so a range scan is "find the first leaf, then follow the links".
- **Inner pages** hold separator keys and child pointers: a child at position i contains the keys between separator i−1 and separator i.
- **All leaves are at the same depth.** The tree only grows at the top (when the root splits), which keeps it balanced without rotations.

**Dry run 2: inserting 10, 20, 30, 40, 50, 60 into a B+tree whose pages hold at most 3 keys**

| Insert | What happens | Tree afterwards (root on the left, leaves in brackets) |
|---|---|---|
| 10, 20, 30 | fill the single leaf | `[10 20 30]` |
| 40 | leaf has 4 keys > 3: split into `[10 20]` and `[30 40]`; **copy** 30 up as the separator; a new root is created | root `(30)` → `[10 20]`, `[30 40]` |
| 50 | 50 ≥ 30, so it goes right; the leaf has room | root `(30)` → `[10 20]`, `[30 40 50]` |
| 60 | right leaf overflows: split into `[30 40]`, `[50 60]`; copy 50 up | root `(30 50)` → `[10 20]`, `[30 40]`, `[50 60]` |

A search for 45 reads the root: 45 ≥ 30 and 45 < 50, so it takes the middle child. It reads `[30 40]` and finds no 45: 2 page reads. When an **inner** page overflows, its middle key **moves** up (it isn't copied, because inner keys only route). That's the one difference from a leaf split.

**Dry run 3: continuing with 70, 80, 90, 100, until the root itself splits** (checked by a Python simulation of the same algorithm)

| Insert | What happens | Tree afterwards |
|---|---|---|
| 70 | goes to the last leaf, which has room | root `(30 50)` → `[10 20]`, `[30 40]`, `[50 60 70]` |
| 80 | last leaf overflows `[50 60 70 80]`: split into `[50 60]`, `[70 80]`; copy 70 up; the root now holds 3 keys (still allowed) | root `(30 50 70)` → `[10 20]`, `[30 40]`, `[50 60]`, `[70 80]` |
| 90 | last leaf has room | root `(30 50 70)` → …, `[70 80 90]` |
| 100 | leaf splits into `[70 80]`, `[90 100]` and copies 90 up, so the root has 4 keys `(30 50 70 90)`, one too many. **Inner split:** left `(30 50)`, right `(90)`, and the middle key 70 **moves** up into a brand-new root | root `(70)` → `(30 50)` → `[10 20]`, `[30 40]`, `[50 60]`; and `(90)` → `[70 80]`, `[90 100]` |

The tree went from 2 to 3 levels in one step, and **every leaf is still at the same depth**: B-trees grow only at the root. 70 now appears once in an inner page (as a route) and once in a leaf (as data). In a B+tree only the leaf copy carries the row.

**12.3 A B+tree in Java, checked against TreeMap.** The program implements insert, point lookup and range scan with page splits exactly as in the dry run. It checks 200,000 random operations against `java.util.TreeMap`, then builds 1-million-key trees with 100 keys per page, inserting the keys in sequential and in random order:

```java
import java.util.*;                                              // ArrayList, TreeMap, Random, Collections

public class BPlusTree {                                         // a small B+tree: all values in leaves, leaves linked left to right
    static final class Node {                                    // one "page"
        final boolean leaf;                                      // leaf pages hold values; inner pages hold child pointers
        final ArrayList<Integer> keys = new ArrayList<>();       // sorted keys in this page
        final ArrayList<String> values = new ArrayList<>();      // leaf only: values[i] belongs to keys[i]
        final ArrayList<Node> children = new ArrayList<>();      // inner only: children.size() == keys.size() + 1
        Node next;                                               // leaf only: the leaf to the right (for range scans)
        Node(boolean leaf) { this.leaf = leaf; }                 // a page is either a leaf or an inner page
    }

    final int maxKeys;                                           // a page splits when it holds more keys than this
    Node root = new Node(true);                                  // an empty tree is one empty leaf
    int pageReads;                                               // pages touched by get() and range(), like a database's I/O counter

    BPlusTree(int maxKeys) { this.maxKeys = maxKeys; }           // the page capacity decides the fan-out

    static int childIndex(Node n, int key) {                     // which child of an inner page can contain key
        int i = Collections.binarySearch(n.keys, key);           // binary search inside the page
        return i >= 0 ? i + 1 : -i - 1;                          // equal to a separator: go right (separator = first key on the right)
    }

    String get(int key) {                                        // point lookup: one page per level
        Node n = root; pageReads++;                              // read the root
        while (!n.leaf) { n = n.children.get(childIndex(n, key)); pageReads++; } // descend one level per read
        int i = Collections.binarySearch(n.keys, key);           // search the leaf
        return i >= 0 ? n.values.get(i) : null;                  // found or absent
    }

    void put(int key, String value) {                            // insert or overwrite
        Object[] split = insert(root, key, value);               // non-null if the root split
        if (split != null) {                                     // the tree grows UP: a new root above the old one
            Node newRoot = new Node(false);                      // inner page
            newRoot.keys.add((Integer) split[0]);                // the separator pushed up from below
            newRoot.children.add(root);                          // left half
            newRoot.children.add((Node) split[1]);               // right half
            root = newRoot;                                      // height + 1, for every leaf at once (the tree stays balanced)
        }
    }

    private Object[] insert(Node n, int key, String value) {     // returns {separator, newRightPage} when n splits
        if (n.leaf) {                                            // reached the leaf
            int i = Collections.binarySearch(n.keys, key);       // position in the page
            if (i >= 0) { n.values.set(i, value); return null; } // existing key: overwrite, no structural change
            n.keys.add(-i - 1, key); n.values.add(-i - 1, value); // insert in sorted position
            if (n.keys.size() <= maxKeys) return null;           // still fits in the page
            int mid = n.keys.size() / 2;                         // overflow: split the leaf in half
            Node right = new Node(true);                         // new page for the upper half
            right.keys.addAll(n.keys.subList(mid, n.keys.size())); // move upper keys
            right.values.addAll(n.values.subList(mid, n.values.size())); // and their values
            n.keys.subList(mid, n.keys.size()).clear();          // left keeps the lower half
            n.values.subList(mid, n.values.size()).clear();      // and its values
            right.next = n.next; n.next = right;                 // keep the leaf chain linked
            return new Object[] {right.keys.get(0), right};      // COPY the first right key up as the separator
        }
        int c = childIndex(n, key);                              // inner page: pick the child
        Object[] split = insert(n.children.get(c), key, value);  // recurse
        if (split == null) return null;                          // child didn't split: done
        n.keys.add(c, (Integer) split[0]);                       // add the separator from below
        n.children.add(c + 1, (Node) split[1]);                  // and the new right child
        if (n.keys.size() <= maxKeys) return null;               // still fits
        int mid = n.keys.size() / 2;                             // overflow: split the inner page
        Node right = new Node(false);                            // new inner page
        int up = n.keys.get(mid);                                // the middle key MOVES up (not copied, unlike a leaf)
        right.keys.addAll(n.keys.subList(mid + 1, n.keys.size())); // keys after the middle
        right.children.addAll(n.children.subList(mid + 1, n.children.size())); // children after the middle
        n.keys.subList(mid, n.keys.size()).clear();              // left keeps keys before the middle
        n.children.subList(mid + 1, n.children.size()).clear();  // and children up to the middle
        return new Object[] {up, right};                         // push the middle key up
    }

    List<Integer> range(int lo, int hi) {                        // all keys in [lo, hi], in order
        Node n = root; pageReads++;                              // start at the root
        while (!n.leaf) { n = n.children.get(childIndex(n, lo)); pageReads++; } // descend to the leaf where lo would be
        List<Integer> out = new ArrayList<>();                   // results
        while (n != null) {                                      // walk the leaf chain to the right
            for (int k : n.keys) {                               // keys in this leaf
                if (k > hi) return out;                          // past the end: stop
                if (k >= lo) out.add(k);                         // inside the range
            }
            n = n.next; if (n != null) pageReads++;              // next leaf = one more page read
        }
        return out;                                              // reached the right edge
    }

    int height() { int h = 1; for (Node n = root; !n.leaf; n = n.children.get(0)) h++; return h; } // levels, leaf included
    double leafFill() {                                          // average fullness of leaf pages
        Node n = root; while (!n.leaf) n = n.children.get(0);    // leftmost leaf
        long keys = 0, leaves = 0;                               // counters
        for (; n != null; n = n.next) { keys += n.keys.size(); leaves++; } // walk every leaf
        return 100.0 * keys / (leaves * maxKeys);                // percent of capacity used
    }

    public static void main(String[] args) {                     // self-test against TreeMap, then measure shape
        Random rnd = new Random(42);                             // repeatable
        BPlusTree t = new BPlusTree(4);                          // tiny pages so splits happen constantly
        TreeMap<Integer, String> ref = new TreeMap<>();          // the reference: Java's red-black tree
        boolean ok = true;                                       // all checks so far
        for (int op = 0; op < 200_000; op++) {                   // random puts, gets and range scans
            int k = rnd.nextInt(5_000);                          // small key space: many overwrites
            int kind = rnd.nextInt(3);                           // 0 = put, 1 = get, 2 = range
            if (kind == 0) { t.put(k, "v" + op); ref.put(k, "v" + op); } // same write to both
            else if (kind == 1) ok &= Objects.equals(t.get(k), ref.get(k)); // same lookup result
            else { int hi = k + rnd.nextInt(50); ok &= t.range(k, hi).equals(new ArrayList<>(ref.subMap(k, true, hi, true).keySet())); } // same range
        }
        System.out.println("200000 random operations, B+tree (max 4 keys/page) == TreeMap: " + ok + ", keys: " + ref.size() + ", height: " + t.height()); // correctness summary
        for (boolean randomOrder : new boolean[] {false, true}) { // sequential vs random insertion order
            BPlusTree big = new BPlusTree(100);                  // about 100 keys per page, a realistic fan-out
            List<Integer> keys = new ArrayList<>();              // 1,000,000 keys
            for (int i = 0; i < 1_000_000; i++) keys.add(i);     // 0 .. 999,999
            if (randomOrder) Collections.shuffle(keys, new Random(7)); // random order like UUIDs or emails
            for (int k : keys) big.put(k, "row");                // build the index
            big.pageReads = 0;                                   // count reads for lookups only
            for (int i = 0; i < 1000; i++) big.get(rnd.nextInt(1_000_000)); // 1,000 random lookups
            System.out.printf("1M keys inserted in %s order: height %d, leaf pages %.0f%% full, page reads per lookup %.1f%n", // shape report
                randomOrder ? "random" : "sequential", big.height(), big.leafFill(), big.pageReads / 1000.0); // shape and cost
        }
    }
}
```

```text
200000 random operations, B+tree (max 4 keys/page) == TreeMap: true, keys: 5000, height: 7
1M keys inserted in sequential order: height 4, leaf pages 50% full, page reads per lookup 4.0
1M keys inserted in random order: height 4, leaf pages 70% full, page reads per lookup 4.0
```

What the numbers show:
- **Height 4 for a million keys** with 100-key pages, and exactly one page read per level on every lookup. With tiny 4-key pages the 5,000-key tree is already 7 levels deep: fan-out is everything.
- **Sequential inserts leave leaves 50 % full** with this simple "split in half" rule: each split leaves a left half that never receives another key. Random inserts settle around 70 % full (the classic result is about 69 %, ln 2). Real databases special-case appends: SQLite's balancing and PostgreSQL's B-tree fastpath fill pages much fuller for ever-increasing keys.
- **Random keys** (UUIDv4, hashed emails) insert into random leaves, which means more page splits, more dirty pages and worse caching than ever-increasing keys (auto-increment ids, UUIDv7, timestamps). That's why InnoDB tables with random UUID primary keys are notoriously slow to load.
- **Deletes** (not implemented here) remove the key from its leaf; real B-trees merge or rebalance underfull pages lazily or not at all, which is one reason indexes "bloat" and occasionally need `REINDEX` (PostgreSQL) or `OPTIMIZE TABLE` (MySQL).

## 13. Looking at real B-tree pages in SQLite
> **In one line:** SQLite's `dbstat` virtual table lists every page of every table and index; counting them on a 1-million-row table shows the theory holds: 3 levels, a root with a handful of entries, a dozen inner pages and thousands of leaves.
>
> **Picture:** opening the filing cabinet and counting the drawers, folders and papers instead of trusting the brochure.

In SQLite every table is itself a B-tree keyed by `rowid` (with the rows in its leaves), and every index is a separate B-tree of (indexed columns, rowid). `dbstat` gives one row per page, with its `path` from the root (`/` is the root, `/000/` is its first child, `/000/01a/` is a grandchild, and so on), its `pagetype` (`internal` or `leaf`) and `ncell` (the number of entries on it):

```python
import random, sqlite3                                              # data, database

random.seed(3)                                                      # repeatable
con = sqlite3.connect(":memory:")                                   # in-memory database, 4096-byte pages
con.execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER, total INTEGER, note TEXT)")  # table B-tree keyed by id
con.executemany("INSERT INTO orders VALUES (?, ?, ?, ?)",
                ((i, random.randint(1, 50_000), random.randint(1, 100_000), "x" * 20) for i in range(1, 1_000_001)))  # 1M rows
con.execute("CREATE INDEX idx_orders_customer ON orders(customer_id)")  # a second B-tree: (customer_id, rowid)

print("page size:", con.execute("PRAGMA page_size").fetchone()[0], "bytes")  # SQLite's default page size
query = """
SELECT name,                                                        -- table or index name
       COUNT(*)                                                     AS pages,         -- all its pages
       SUM(pagetype = 'internal')                                   AS inner_pages,   -- routing pages
       SUM(pagetype = 'leaf')                                       AS leaf_pages,    -- data pages
       MAX(length(path) - length(replace(path, '/', '')))           AS levels,        -- '/' count = depth
       MAX(CASE WHEN path = '/' THEN ncell END)                     AS root_entries,  -- entries in the root page
       CAST(AVG(CASE WHEN pagetype = 'leaf' THEN ncell END) AS INT) AS avg_per_leaf   -- entries per leaf page
FROM dbstat                                                         -- one row per page
WHERE name IN ('orders', 'idx_orders_customer')                     -- skip the schema page
GROUP BY name                                                       -- one line per B-tree
ORDER BY name                                                       -- stable output
"""
print(f"{'b-tree':<20} {'pages':>6} {'inner':>6} {'leaves':>7} {'levels':>7} {'root':>5} {'per leaf':>9}")  # header
for name, pages, inner, leaves, levels, root, per_leaf in con.execute(query):  # one row per B-tree
    print(f"{name:<20} {pages:>6} {inner:>6} {leaves:>7} {levels:>7} {root:>5} {per_leaf:>9}")  # aligned columns
```

```text
page size: 4096 bytes
b-tree                pages  inner  leaves  levels  root  per leaf
idx_orders_customer    2775     12    2763       3    10       360
orders                 8869     23    8846       3    21       113
```

Reading the output:
- **Both B-trees are 3 levels deep** for 1 million entries. Finding customer 4242 reads the index root, one inner page and one leaf, and then fetches each matching row from the table B-tree by rowid (3 more page reads per row). That second step is exactly the "table lookup" that a covering index avoids.
- **The index leaves hold about 360 entries per 4 KB page** because an entry is only (customer_id, rowid), a few bytes each. The table leaves hold only about 110 rows each because each row carries a 20-byte note and other columns. Smaller entries mean more fan-out, which is why narrow indexes are fast.
- **The root has only 10 or 21 entries**: the root is just whatever is left at the top, and it has room to grow. When it fills, it splits and the tree becomes 4 levels deep, at roughly 20 million entries for this index (about 250 children per inner page × 250 × 360 entries per leaf).
- Page counts tell you index size: 2,775 pages × 4 KB ≈ 11 MB for the index. In PostgreSQL the same questions are answered by `pg_relation_size('idx_name')` and the `pageinspect` extension (`bt_metap` shows the B-tree's level).

## 14. Dialect differences for indexes
> **In one line:** the B-tree and the rules above (leftmost prefix, sargability, covering, statistics) are the same everywhere; what differs is the syntax for partial, expression and covering indexes, whether the table itself is clustered, and the extra index types beyond B-tree.
>
> **Picture:** the same engine design in cars from different makers: the dashboards and the optional extras differ.

| Feature | SQLite | PostgreSQL | MySQL (InnoDB) | Oracle |
|---|---|---|---|---|
| Show the plan | `EXPLAIN QUERY PLAN` | `EXPLAIN` / `EXPLAIN (ANALYZE, BUFFERS)` | `EXPLAIN` / `EXPLAIN ANALYZE` (8.0.18+) | `EXPLAIN PLAN FOR …` + `DBMS_XPLAN` |
| Table storage | B-tree by rowid (clustered) | heap; every index points to a tuple id | clustered by primary key; secondary indexes store the PK | heap by default; index-organized tables optional |
| Partial index | `CREATE INDEX … WHERE cond` | `CREATE INDEX … WHERE cond` | not supported | not directly (function-based index trick) |
| Expression index | `ON t(lower(email))` | `ON t(lower(email))` | functional key parts `((lower(email)))` (8.0.13+) | function-based index |
| Covering extras | add the columns to the key | `INCLUDE (cols)` (11+) | add the columns to the key (the PK is always included) | add the columns to the key |
| Build without blocking writes | not applicable (single writer) | `CREATE INDEX CONCURRENTLY` | online DDL (`ALGORITHM=INPLACE, LOCK=NONE`) | `CREATE INDEX … ONLINE` |
| Refresh statistics | `ANALYZE` | `ANALYZE` (autovacuum does it too) | `ANALYZE TABLE` (also automatic) | `DBMS_STATS.GATHER_TABLE_STATS` |
| Other index types | none (plus FTS5 and R*Tree modules) | hash, GIN (arrays, JSONB, full text), GiST (geometry, ranges), BRIN (huge, naturally ordered tables) | full-text, spatial (R-tree), hash (MEMORY tables only) | bitmap, reverse-key, domain indexes |
| Descending index | `ON t(col DESC)` | `ON t(col DESC)` | `ON t(col DESC)` (8.0+; earlier versions ignored it) | `ON t(col DESC)` |
| Unique index and NULLs | many NULLs allowed | many NULLs allowed (`NULLS NOT DISTINCT` in 15+ forbids that) | many NULLs allowed | entries with all key columns NULL aren't indexed, so many are allowed |

Three practical consequences:
- **InnoDB secondary indexes contain the primary key**, so an index on `(customer_id)` is effectively `(customer_id, id)`, and a long primary key (a 36-character UUID string) bloats every index on the table.
- **PostgreSQL index-only scans** also need the visibility map to be up to date (vacuumed); right after a big update, an "index-only" scan may still visit the heap. `EXPLAIN (ANALYZE)` shows this as `Heap Fetches`.
- **`CREATE INDEX` on a busy PostgreSQL table** takes a lock that blocks writes for the whole build. In production use `CREATE INDEX CONCURRENTLY` (slower, and it can't run inside a transaction block), and check for an `INVALID` index if it fails.

## 15. Common mistakes
> **In one line:** index bugs are either "the index exists but the query can't use it" (wrong column order, a function on the column, a leading wildcard, a type mismatch) or "too many indexes" (slow writes, wasted space).
>
> **Picture:** a beautiful card catalogue sorted by surname, and a librarian asked to find everyone whose first name is Ravi.

1. **Wrong column order in a composite index.** `(order_date, status)` for `WHERE status = ? AND order_date > ?` seeks only on the date range. Put equality columns first.
2. **Expecting `(a, b)` to help `WHERE b = ?`.** It doesn't (no leftmost prefix), apart from occasional skip scans.
3. **Wrapping the column in a function**, such as `WHERE substr(order_date, 1, 7) = '2025-09'`, `WHERE lower(email) = ?` or `WHERE price * 1.18 > ?`. Rewrite as a range on the bare column, or create an expression index.
4. **Leading wildcard** `LIKE '%phone'`: no index can seek; use full-text search, or a reversed-string expression index for suffix searches.
5. **Type mismatch**, such as comparing a text column with a number (`WHERE phone = 9876543210`). MySQL then converts every row and scans; PostgreSQL raises an error or needs a cast. Compare with the column's own type.
6. **`OR` across different columns** without an index on each side: one missing index turns the whole query into a scan.
7. **Indexing every column "just in case".** Each index slows every insert and delete, and the planner rarely combines single-column indexes as well as one good composite.
8. **Redundant indexes**: `(a)` next to `(a, b)`, or a separate index duplicating the primary key.
9. **No index on foreign keys.** Joins and `ON DELETE` checks on the child table scan it. PostgreSQL doesn't create these automatically; MySQL does.
10. **Low-selectivity indexes** such as a boolean `is_active` that's true for 95 % of rows: the planner scans anyway. Use a partial index for the rare value.
11. **Trusting a plan from a 12-row dev database.** With tiny tables every plan is a scan; test plans with production-sized data and fresh statistics.
12. **Deep `OFFSET` pagination** on big tables: use keyset pagination.

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** for every slow or important query, ask which columns it filters, joins and sorts on, whether an index matches them in the right order on the bare columns, and what that index costs on writes.
>
> **Picture:** a pre-flight checklist: boring, quick, and it catches the mistake before take-off.

- [ ] **Plan:** did I run `EXPLAIN` (with realistic data) and see a SEARCH/Index Scan where I expected one?
- [ ] **Equality before range:** in each composite index, are the `=` columns first and the range or `ORDER BY` column last?
- [ ] **Leftmost prefix:** does every query that should use the index constrain its first column?
- [ ] **Sargable:** is the column bare on its side of the comparison (no function, arithmetic, cast or leading `%`)?
- [ ] **Types and collation:** does the literal have the column's type, and does a case-insensitive comparison have a matching index?
- [ ] **Covering:** could adding one or two columns (or PostgreSQL `INCLUDE`) avoid the table lookups for a hot query?
- [ ] **Sort:** does the index order serve `ORDER BY … LIMIT n` so no sort step appears?
- [ ] **Selectivity and skew:** is the condition selective? Is the data skewed so that a partial index fits better?
- [ ] **Statistics:** was `ANALYZE` run after the last bulk load?
- [ ] **Write cost:** how many indexes does this table now have, and is any redundant?
- [ ] **NULLs and uniqueness:** do unique indexes allow the NULLs I expect (many in most databases)?
- [ ] **Production build:** will creating the index lock the table (use `CONCURRENTLY` or online DDL)?

## 17. Interview questions with answers
> **In one line:** the index questions asked in nearly every backend interview, answered in two or three sentences.
>
> **Picture:** flashcards on the train: say the answer out loud before you flip.

1. **What is an index and what does it cost?** A separate sorted structure (usually a B+tree) mapping column values to rows, so lookups take O(log n) page reads instead of a full scan. It costs storage and slower writes, because every insert, delete and update of an indexed column must update it.
2. **Why a B-tree and not a hash table or a binary tree?** A B-tree keeps keys sorted, so it serves ranges, prefix `LIKE`, `ORDER BY` and `MIN`/`MAX`, which a hash index can't. Its wide pages keep the height at 3 or 4 for millions of rows, which a binary tree (about 20 levels) can't.
3. **B-tree vs B+tree?** A B+tree keeps all entries in the leaves, which are linked for range scans, and uses inner pages only for routing, so inner pages hold more keys (higher fan-out). Databases use B+trees.
4. **What is the leftmost-prefix rule?** A composite index on `(a, b, c)` is sorted by a, then b, then c, so it can seek on `a`, `a, b` or `a, b, c` (with a range allowed on the last column used), but not on `b` or `c` alone.
5. **What is a covering index?** One that contains every column the query reads, so the database answers from the index without touching the table (an index-only scan).
6. **When does the database ignore an index?** When the condition isn't sargable (a function on the column, a leading wildcard, a type conversion), when it isn't the leftmost prefix, or when it matches a large fraction of rows so a scan is cheaper.
7. **Clustered vs non-clustered index?** A clustered index stores the table rows themselves in key order (InnoDB primary key, SQLite rowid), so there's only one. A non-clustered (secondary) index stores keys plus a pointer to the row.
8. **How would you speed up a slow query?** Read the plan, find the scan or sort on a large table, add or reorder an index to match the filter, join and sort columns (equality first), make conditions sargable, refresh statistics, and confirm the new plan and timing.
9. **How many indexes should a table have?** As few as serve the important queries. OLTP tables commonly have a handful; each extra index slows writes, so drop unused and redundant ones (PostgreSQL's `pg_stat_user_indexes.idx_scan = 0` shows unused ones).
10. **Why is `OFFSET` pagination slow and what is the alternative?** The database must walk and discard every skipped row. Keyset pagination (`WHERE id > :last ORDER BY id LIMIT n`) seeks straight to the next page.
11. **What is selectivity, and why do statistics matter?** Selectivity is the fraction of rows a condition keeps. The planner estimates it from statistics, so stale or average-only statistics on skewed data lead to wrong plans.
12. **Is a random UUID a good primary key?** It's unique without coordination, but in a clustered table random keys insert into random pages: more splits, half-empty pages and poor caching. Prefer time-ordered ids (UUIDv7, ULID, sequences).

The index for "a customer's latest order" (questions 4 and 8): filter column first, sort column second, so the plan seeks and needs no sort:

```sql
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE customer_id = 1 ORDER BY order_date DESC LIMIT 1; -- before: scan + sort
CREATE INDEX idx_orders_cust_date ON orders(customer_id, order_date);                                      -- equality column, then sort column
EXPLAIN QUERY PLAN SELECT id, order_date FROM orders WHERE customer_id = 1 ORDER BY order_date DESC LIMIT 1; -- after: one seek, no sort
SELECT id, order_date FROM orders WHERE customer_id = 1 ORDER BY order_date DESC LIMIT 1;                  -- the answer itself
```

```text
id  parent  notused  detail
--  ------  -------  ----------------------------
4   0       0        SCAN orders
18  0       0        USE TEMP B-TREE FOR ORDER BY

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------------------
4   0       0        SEARCH orders USING COVERING INDEX idx_orders_cust_date (customer_id=?)

id  order_date
--  ----------
11  2025-12-01
```

## 18. Scenario-based questions
> **In one line:** production symptoms that trace back to an indexing rule from this note.
>
> **Picture:** a doctor hearing a symptom and knowing which test to order first.

1. **"Login got slow after we started matching emails case-insensitively with `WHERE lower(email) = ?`."** The function hides the column from its index. Add an expression index on `lower(email)` (or store a normalised column, or use PostgreSQL `citext`).
2. **"Bulk import of 50 million rows takes 6 hours."** Every row updates every index. Drop or disable the secondary indexes, load (ideally in primary-key order), then rebuild the indexes once, and run `ANALYZE`.
3. **"The order history page is fast for page 1 and times out on page 4,000."** Deep `OFFSET`. Switch to keyset pagination on `(created_at, id)`.
4. **"A query was fast for months and became slow overnight with no code change."** A plan change: new statistics after a data load, or data skew grew. Compare `EXPLAIN` before and after; refresh statistics; for skewed values use a partial index.
5. **"Monthly report filters `WHERE YEAR(created_at) = 2025` and scans 200 million rows."** Non-sargable. Rewrite as `created_at >= '2025-01-01' AND created_at < '2026-01-01'`.
6. **"Adding an index in production froze all checkouts for 10 minutes."** A blocking index build. Use `CREATE INDEX CONCURRENTLY` (PostgreSQL) or online DDL (MySQL), at a quiet time.
7. **"The `orders` table has 14 indexes and inserts are slow."** Find unused and redundant indexes (`(a)` next to `(a, b)`), drop them, and merge the rest into fewer composites that match the real queries.
8. **"Deleting a customer takes seconds."** The child table's foreign key column (`orders.customer_id`) isn't indexed, so each delete scans orders to check the constraint. Index the foreign key.
9. **"A new unique key on `(customer_id, coupon_code)` was rejected by Oracle during migration, though the same data loaded fine into PostgreSQL."** Two rows share a customer and both have a NULL coupon. Oracle treats partially-null composite keys as duplicates; PostgreSQL (by default) doesn't. Decide whether NULL coupons should be unique per customer and clean the data, or use a function-based index.
10. **"The `WHERE status = 'pending'` query ignores the status index on PostgreSQL."** Most rows used to be pending, so the planner chose a sequential scan. Now that pending is rare, `ANALYZE` refreshes the statistics; a partial index `WHERE status = 'pending'` keeps the index tiny.
11. **"A query on `phone` stopped using its index after a code change on MySQL."** The new code binds the phone as a number; MySQL converts the text column for every row. Bind it as a string.
12. **"Inserts became 3× slower after an index review added six indexes."** Every insert now maintains seven B-trees. Drop indexes no query uses (PostgreSQL `pg_stat_user_indexes.idx_scan = 0` over a full business cycle).
13. **"A UUIDv4 primary key made the table's inserts slow and the index huge."** Random keys land on random leaf pages, causing page splits and cache misses. Use a time-ordered key (`bigint` identity or UUIDv7) so inserts append to the right edge.

## 19. Practice tasks
> **In one line:** the practice set has 10 problems: designing indexes for given queries (checked both by results and by the plan), making conditions sargable, keyset pagination, and B-tree arithmetic checked by simulation.
>
> **Picture:** a gym session where each exercise is timed: correct is not enough, it also has to be fast.

Work through [day-03-practice-problems.md](day-03-practice-problems.md). Extra warm-ups from this note:
1. Write the index that serves `WHERE status = ? AND customer_id = ? ORDER BY order_date` with no sort step, and confirm with `EXPLAIN QUERY PLAN`.
2. Rewrite `WHERE substr(joined, 1, 4) = '2024'` on `customers` as a range, add an index on `joined`, and compare the plans.
3. For a B+tree with 200 keys per leaf and 300 children per inner page, how many levels does 1 billion keys need? (Answer: 200 × 300 × 300 = 18 million for 3 levels, 5.4 billion for 4, so 4.)
4. Change the Java B+tree in section 12 so that a leaf split for an append-only key keeps the left page full (split at the last key) and measure the leaf fill for sequential inserts.
5. Repeat the section 10 experiment with 30 % refunded rows and see which plan `ANALYZE` chooses.

## 20. Quick revision
> **In one line:** an index is a sorted B+tree of pages (3–4 levels for millions of rows); it serves equality, ranges, sorting and MIN/MAX on the bare, leftmost columns; composites go equality first; covering avoids table lookups; every index slows writes.
>
> **Picture:** the index at the back of a textbook: three looks to the right page, useless if you search by the third word of the entry.

- **Scan vs seek:** `SCAN t` reads everything; `SEARCH t USING INDEX` walks the tree. Check with `EXPLAIN QUERY PLAN` / `EXPLAIN`.
- **B-tree serves:** `=`, `<`, `>`, `BETWEEN`, `IN`, `LIKE 'abc%'` (with a matching collation), `ORDER BY`, `MIN`/`MAX`, join lookups.
- **Composite `(a, b)`:** sorted by a then b; seeks on `a` or `a, b`; not on `b` alone; equality columns first, range or sort last.
- **Covering:** the index holds every needed column, so there are no table lookups (`USING COVERING INDEX`, PostgreSQL `INCLUDE`).
- **Sargable:** bare column vs a value. No functions, arithmetic or leading `%`; otherwise use an expression index.
- **Costs:** every index slows inserts and deletes and takes space; drop redundant ones.
- **Unique:** enforces no duplicates; many NULLs are allowed in most databases.
- **Clustered vs heap:** SQLite and InnoDB store rows in primary-key order; PostgreSQL uses a heap with separate indexes.
- **Statistics:** `ANALYZE`; average-only statistics mis-plan skewed data, so use a partial index for rare values.
- **Pagination:** keyset (`WHERE id > :last LIMIT n`) beats deep `OFFSET`.
- **Inside:** pages of hundreds of sorted keys; height ≈ log_fanout(N); a full leaf splits in half and copies the first key of the right half up; a full inner page moves its middle key up; the tree grows at the root; leaves are linked for range scans.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit corrected the Oracle rule for NULLs in multi-column unique keys and adds the numbers behind "a B-tree is only 3 or 4 levels deep" plus the leftmost-prefix corners.
>
> **Picture:** a library's card catalogue: a few drawers on top, a few hundred cards per drawer, and any book found in three or four pulls.

**Fixed in this audit:** section 12 grouped Oracle with SQLite, PostgreSQL and MySQL for NULLs in a multi-column unique key. The Oracle Concepts guide says the opposite: two `(Priya, NULL)` rows clash because their non-null parts are identical; only all-NULL keys are exempt. SQL Server allows one NULL per unique column by default; PostgreSQL 15+ can opt into the same with `NULLS NOT DISTINCT`.

**More corners:**
- **Leftmost prefix:** an index on `(city, joined)` serves `WHERE city = ?`, `WHERE city = ? AND joined > ?` and `ORDER BY city, joined`, but not `WHERE joined > ?` alone (PostgreSQL 18 and Oracle can sometimes "skip scan" the first column when it has few distinct values; don't design for it).
- **A range stops the prefix:** with `(city, joined, status)`, `WHERE city = ? AND joined > ? AND status = ?` uses `city` and `joined` to seek, then filters `status` row by row inside the range.
- **Functions hide columns:** `WHERE LOWER(email) = ?` or `WHERE DATE(created) = ?` can't use a plain index on the column; use an expression index or rewrite as a range.
- **Implicit casts hide columns too:** comparing a text column to a number (`WHERE phone = 98400...` in MySQL) converts every row and skips the index.
- **Low selectivity:** an index on `status` with three values is often ignored for the common value; a partial index (`WHERE status = 'pending'`) keeps only the rare rows.
- **Every index costs writes:** each `INSERT` updates every index on the table, and each index takes disk and buffer cache.
- **Covering:** if the index holds every column the query needs (PostgreSQL `INCLUDE`, 11+), the plan shows `Index Only Scan` and skips the table.

**Internals, run on JDK 21:** why three or four levels are enough. A B-tree page holds many keys, so each level multiplies the reach. The program computes the height for a range of table sizes, assuming an 8 KB PostgreSQL page and about 16 bytes per entry for a `bigint` key (an index tuple header plus key plus alignment; real fan-out is a little lower because pages are kept about 90% full).

```java
public class BTreeHeight {                                                      // how many levels a B-tree needs
    public static void main(String[] args) {                                    // entry point
        int page = 8192, entry = 16;                                            // PostgreSQL page size, bytes per bigint index entry (approx.)
        int fanout = (int) (page * 0.9 / entry);                                // entries per page at a 90% fill factor
        System.out.println("fan-out per page ~ " + fanout);                     // about 460
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Rows | Levels (root to leaf) | Pages read per lookup |"); // table header
        System.out.println("|---|---|---|");                                   // header separator
        long[] sizes = {1_000, 100_000, 10_000_000, 1_000_000_000L};            // table sizes to try
        for (long n : sizes) {                                                  // each size
            int levels = 1; long reach = fanout;                                // one leaf level reaches fanout rows
            while (reach < n) { reach *= fanout; levels++; }                    // add a level until it reaches n
            System.out.println("| " + String.format("%,d", n) + " | " + levels + " | " + levels + " index + 1 heap |"); // one row
        }
        int lo = 0, hi = fanout - 1, key = 300, probes = 0;                     // binary search inside one page for slot 300
        while (lo <= hi) { probes++; int mid = (lo + hi) >>> 1; if (mid == key) break; if (mid < key) lo = mid + 1; else hi = mid - 1; } // classic binary search
        System.out.println("binary search inside one page: " + probes + " probes"); // never more than about log2(460) = 9
    }
}
```

```text
fan-out per page ~ 460
== DR1
| Rows | Levels (root to leaf) | Pages read per lookup |
|---|---|---|
| 1,000 | 2 | 2 index + 1 heap |
| 100,000 | 2 | 2 index + 1 heap |
| 10,000,000 | 3 | 3 index + 1 heap |
| 1,000,000,000 | 4 | 4 index + 1 heap |
binary search inside one page: 5 probes
```

**Dry run 4: B-tree height by table size** (copied from the output above)

| Rows | Levels (root to leaf) | Pages read per lookup |
|---|---|---|
| 1,000 | 2 | 2 index + 1 heap |
| 100,000 | 2 | 2 index + 1 heap |
| 10,000,000 | 3 | 3 index + 1 heap |
| 1,000,000,000 | 4 | 4 index + 1 heap |

Reading it: a billion rows need only 4 page reads in the index, and the top two levels are almost always cached, so a lookup costs one or two real I/Os. That is why "add the right index" turns a 10-second scan into a millisecond seek, and why a wider key (a long `text` or a UUID string) hurts: fewer entries per page means more levels and a bigger index to cache.

**Dry run 5: which predicates can use an index on `(city, joined)`**

| Query | Seek on | Then | Uses the index well? |
|---|---|---|---|
| `WHERE city = 'Pune'` | city | read the Pune range | yes |
| `WHERE city = 'Pune' AND joined >= '2025-03-01'` | city, joined | read a narrower range | yes |
| `WHERE joined >= '2025-03-01'` | nothing | full scan (or skip scan) | no |
| `WHERE city = 'Pune' ORDER BY joined` | city | rows already in joined order, no sort | yes |
| `WHERE LOWER(city) = 'pune'` | nothing | function hides the column | no (needs an expression index) |
