# Backend Day 1: SQL Basics (SELECT, WHERE, ORDER BY, GROUP BY, HAVING) on a Practice Shop Database

**Goal:** read and write the everyday SQL that backend interviews and real services use: pick columns, filter rows, sort, count and group, filter groups, and know exactly what NULL does to each of them. Every query in this note runs on a small practice database (a shop with customers, products, orders and order lines), and every result shown was produced by running the query. **How it was verified:** no database server, `sqlite3` command-line tool or H2 jar is installed on this box, so all SQL was run with **Python's built-in `sqlite3` module** (SQLite 3.46.1). Where PostgreSQL, MySQL or Oracle behave differently, the note says so (section 14); those differences are explained, not run.

---

## 1. Simple explanation
> **In one line:** a relational database stores data in tables (rows and columns), and SQL is the language for asking it questions: you describe **what** you want (which rows, which columns, in what order, grouped how), and the database works out **how** to get it.
>
> **Picture:** a library with a very fast librarian. You hand over a slip that says "all books by Tamil authors published after 2010, newest first", and the librarian decides which shelves and card indexes to use; you never say "walk to aisle 3".

A table looks like a spreadsheet with strict rules:
- every **row** is one thing (one customer, one order);
- every **column** has a name and a type (text, integer, date);
- a **primary key** column identifies each row uniquely.

A query reads like an English sentence:

```sql
SELECT name, city          -- which columns
FROM customers             -- from which table
WHERE city = 'Chennai'     -- which rows
ORDER BY name;             -- in what order
```

```text
name   city
-----  -------
Asha   Chennai
Divya  Chennai
Meena  Chennai
```

That's the whole idea. The rest of the note adds the pieces one at a time: expressions, filters, NULL, sorting, aggregates, grouping, filtering groups, and conditional counts.

Why a backend developer must know this well:
- Almost every Java service reads and writes a relational database (PostgreSQL, MySQL, Oracle, SQL Server). Even with an ORM such as Hibernate, the ORM generates SQL, and slow or wrong SQL is the most common cause of slow or wrong endpoints.
- SQL interview rounds ask exactly this note's material: "top customers by revenue", "departments with more than N people", "why does `COUNT(col)` differ from `COUNT(*)`?".

## 2. Key definitions
> **In one line:** about a dozen words cover everything in this note: table, row, column, type, primary key, NULL, query, clause, expression, aggregate, group and result set.
>
> **Picture:** the parts of a form: the form template is the table, each filled-in form is a row, each box on the form is a column.

| Term | Meaning | Example in the shop database |
|---|---|---|
| Table (relation) | A named set of rows with the same columns | `customers`, `orders` |
| Row (tuple, record) | One entry in a table | Asha, Chennai, joined 2025-01-10 |
| Column (attribute, field) | A named, typed slot every row has | `city`, `price_cents` |
| Primary key | Column(s) whose value is unique and never NULL for each row | `customers.id`; `order_items(order_id, product_id)` |
| Foreign key | A column that refers to another table's primary key | `orders.customer_id` → `customers.id` |
| NULL | "No value / unknown"; not zero, not an empty string | Priya's `city`; guest order 12's `customer_id` |
| Query | A statement that reads data (`SELECT`) | `SELECT name FROM customers` |
| Clause | One part of a statement, started by a keyword | `WHERE ...`, `ORDER BY ...` |
| Expression | Something that computes a value per row | `qty * unit_price_cents` |
| Aggregate function | Turns many rows into one value | `COUNT`, `SUM`, `AVG`, `MIN`, `MAX` |
| Group | The rows that share the same `GROUP BY` value(s) | all orders with status `'paid'` |
| Result set | The table a query returns (it has no name and isn't stored) | the output under each query below |

SQL keywords are case-insensitive (`select` = `SELECT`); the convention is upper case for keywords. String values use **single quotes** (`'Chennai'`); double quotes are for identifiers (column or table names) in standard SQL.

## 3. The practice database (create it yourself in 10 seconds)
> **In one line:** five small tables (customers, products, orders, order lines, employees) with deliberate traps built in: a NULL city, a NULL category, a guest order with no customer, a customer who never ordered, a product never sold and discounted prices.
>
> **Picture:** a toy shop set up for a fire drill: every awkward situation you'll meet in production is placed there on purpose so you can practise on it safely.

**How to run the queries yourself (pick one):**
1. **Python** (installed almost everywhere; this is how this note was verified): the script below is saved next to this note as [shop.sql](shop.sql); load it with the small runner in section 13.1, or type `python3 -c "import sqlite3"` to check that sqlite3 is available.
2. **The `sqlite3` command-line tool**: `sqlite3 shop.db < shop.sql`, then `sqlite3 -header -column shop.db "SELECT * FROM customers;"`.
3. **A browser**: paste the script into an online SQL playground (DB Fiddle, SQLite Online, or OneCompiler's SQLite mode) and run queries underneath it.

Money is stored as **integer cents/paise** (`price_cents = 49900` means ₹499.00), because floating-point numbers can't represent most decimal amounts exactly (Day 2 of the Java track showed `0.1 + 0.2 != 0.3`). Dates are stored as `'YYYY-MM-DD'` text, which sorts and compares correctly as text.

```sql
-- db: empty
CREATE TABLE customers (                          -- people who buy from the shop
    id      INTEGER PRIMARY KEY,                  -- unique id for each customer
    name    TEXT    NOT NULL,                     -- every customer has a name
    city    TEXT,                                 -- may be NULL (unknown city)
    joined  TEXT    NOT NULL                      -- sign-up date as 'YYYY-MM-DD'
);                                                -- end of customers
CREATE TABLE products (                           -- things the shop sells
    id          INTEGER PRIMARY KEY,              -- unique id for each product
    name        TEXT    NOT NULL,                 -- product name
    category    TEXT,                             -- may be NULL (not categorised yet)
    price_cents INTEGER NOT NULL                  -- list price in paise/cents (no floating point money)
);                                                -- end of products
CREATE TABLE orders (                             -- one row per checkout
    id          INTEGER PRIMARY KEY,              -- order number
    customer_id INTEGER REFERENCES customers(id), -- NULL for a guest checkout
    order_date  TEXT    NOT NULL,                 -- 'YYYY-MM-DD'
    status      TEXT    NOT NULL                  -- 'paid', 'shipped' or 'cancelled'
);                                                -- end of orders
CREATE TABLE order_items (                        -- the lines of each order
    order_id         INTEGER NOT NULL REFERENCES orders(id),   -- which order
    product_id       INTEGER NOT NULL REFERENCES products(id), -- which product
    qty              INTEGER NOT NULL,            -- how many units
    unit_price_cents INTEGER NOT NULL,            -- price actually charged per unit (can differ from list price)
    PRIMARY KEY (order_id, product_id)            -- a product appears at most once per order
);                                                -- end of order_items
CREATE TABLE employees (                          -- the shop's staff (used on Day 2 for self-joins)
    id         INTEGER PRIMARY KEY,               -- employee id
    name       TEXT    NOT NULL,                  -- employee name
    dept       TEXT    NOT NULL,                  -- department
    manager_id INTEGER REFERENCES employees(id),  -- NULL for the top boss
    salary     INTEGER NOT NULL                   -- monthly salary in rupees
);                                                -- end of employees
INSERT INTO customers (id, name, city, joined) VALUES -- 8 customers
(1, 'Asha',    'Chennai',   '2025-01-10'),
(2, 'Ravi',    'Bengaluru', '2025-02-03'),
(3, 'Meena',   'Chennai',   '2025-03-15'),
(4, 'John',    'Mumbai',    '2025-03-20'),
(5, 'Priya',   NULL,        '2025-04-01'),
(6, 'Karthik', 'Bengaluru', '2025-05-12'),
(7, 'Divya',   'Chennai',   '2025-06-30'),
(8, 'Arun',    'Delhi',     '2025-07-07');    -- Arun never orders
INSERT INTO products (id, name, category, price_cents) VALUES -- 10 products
(1,  'Laptop',   'Electronics', 5500000),
(2,  'Mouse',    'Electronics',   49900),
(3,  'Keyboard', 'Electronics',  149900),
(4,  'Desk',     'Furniture',   1200000),
(5,  'Chair',    'Furniture',    850000),
(6,  'Notebook', 'Stationery',     9900),
(7,  'Pen',      'Stationery',     2000),
(8,  'Monitor',  'Electronics', 1500000),
(9,  'Lamp',     NULL,           199900),
(10, 'Mug',      'Kitchen',       29900);     -- the Mug is never ordered
INSERT INTO orders (id, customer_id, order_date, status) VALUES -- 12 orders
(1,  1,    '2025-08-01', 'paid'),
(2,  2,    '2025-08-03', 'shipped'),
(3,  1,    '2025-08-15', 'shipped'),
(4,  3,    '2025-09-02', 'cancelled'),
(5,  4,    '2025-09-10', 'paid'),
(6,  6,    '2025-09-21', 'shipped'),
(7,  2,    '2025-10-05', 'paid'),
(8,  7,    '2025-10-18', 'shipped'),
(9,  5,    '2025-11-02', 'paid'),
(10, 3,    '2025-11-20', 'shipped'),
(11, 1,    '2025-12-01', 'paid'),
(12, NULL, '2025-12-03', 'paid');             -- order 12 is a guest checkout
INSERT INTO order_items (order_id, product_id, qty, unit_price_cents) VALUES -- 18 order lines
(1,  1,  1, 5500000), (1, 2,  2, 49900),
(2,  3,  1,  149900), (2, 2,  1, 49900),
(3,  6, 10,    9900), (3, 7, 20,  2000),
(4,  4,  1, 1200000),
(5,  5,  2,  850000), (5, 4,  1, 1200000),
(6,  8,  2, 1500000),
(7,  6,  5,    9900),
(8,  9,  1,  199900), (8, 7, 10,  2000),
(9,  2,  1,   45000),
(10, 1,  1, 5300000), (10, 8, 1, 1500000),
(11, 3,  2,  149900),
(12, 7,  5,    2000);                         -- order 9 and order 10 got discounts
INSERT INTO employees (id, name, dept, manager_id, salary) VALUES -- 8 employees
(1, 'Lakshmi', 'Engineering', NULL, 300000),
(2, 'Vikram',  'Engineering', 1,    180000),
(3, 'Sara',    'Engineering', 1,    180000),
(4, 'Imran',   'Support',     1,    120000),
(5, 'Nisha',   'Support',     4,     70000),
(6, 'Gopal',   'Support',     4,     65000),
(7, 'Tara',    'Engineering', 2,     95000),
(8, 'Ben',     'Sales',       1,    110000);  -- Lakshmi is the top boss
SELECT (SELECT COUNT(*) FROM customers) AS customers,        -- count each table
       (SELECT COUNT(*) FROM products) AS products,          -- 10 products
       (SELECT COUNT(*) FROM orders) AS orders,              -- 12 orders
       (SELECT COUNT(*) FROM order_items) AS order_items,    -- 18 order lines
       (SELECT COUNT(*) FROM employees) AS employees;        -- 8 employees
```

```text
customers  products  orders  order_items  employees
---------  --------  ------  -----------  ---------
8          10        12      18           8
```

The relationships, drawn as boxes and arrows:

```text
customers (id) 1 ──< orders (customer_id)      a customer has 0..many orders; a guest order has NULL customer_id
orders    (id) 1 ──< order_items (order_id)    an order has 1..many lines
products  (id) 1 ──< order_items (product_id)  a product appears on 0..many lines
employees (id) 1 ──< employees (manager_id)    a manager has 0..many reports (Day 2)
```

Day 1 queries one table at a time. Combining tables (joins) is Day 2.

## 4. SELECT and FROM: columns, expressions, aliases, DISTINCT
> **In one line:** `SELECT` lists what to show for each row (columns or computed expressions, optionally renamed with `AS`), `FROM` names the table, and `DISTINCT` removes duplicate result rows.
>
> **Picture:** a camera pointed at a table: `FROM` chooses which table to point at, `SELECT` chooses the zoom and filters on the lens.

**4.1 Pick columns, compute, rename.** Each output row is computed from one input row:

```sql
SELECT name,                                        -- a plain column
       price_cents / 100.0 AS price_rupees,         -- an expression; 100.0 forces decimal division
       price_cents / 100 AS whole_rupees,           -- integer / integer = integer (truncated)
       5 / 2 AS int_div,                            -- 2, not 2.5: the fraction is dropped
       'INR' AS currency,                           -- a constant on every row
       UPPER(name) AS shout                         -- a function call per row
FROM products                                       -- the source table
WHERE id <= 3;                                      -- just the first three (WHERE is section 5)
```

```text
name      price_rupees  whole_rupees  int_div  currency  shout
--------  ------------  ------------  -------  --------  --------
Laptop    55000.0       55000         2        INR       LAPTOP
Mouse     499.0         499           2        INR       MOUSE
Keyboard  1499.0        1499          2        INR       KEYBOARD
```

- `AS` names a result column (an **alias**). The alias is for the output; whether you may use it in `WHERE` is covered in section 11 (you can't, in standard SQL).
- `price_cents / 100` is **integer division** in SQLite, PostgreSQL and SQL Server (`149900 / 100 = 1499`, and `5 / 2 = 2`); MySQL and Oracle return a decimal instead. Write `/ 100.0` or `CAST(x AS REAL)` when you want a fraction.

**4.2 `SELECT *`.** All columns, in table order. Fine for exploring; avoid it in application code: a new column changes your result shape, you transfer data you don't use, and an index can't "cover" the query (Day 3).

```sql
SELECT * FROM customers WHERE id = 5;   -- every column of one row
```

```text
id  name   city  joined
--  -----  ----  ----------
5   Priya  NULL  2025-04-01
```

**4.3 DISTINCT.** Removes duplicate **result rows** (all selected columns together), not duplicate values in one column:

```sql
SELECT DISTINCT city FROM customers;    -- one row per different city; NULL counts as one value here
SELECT COUNT(DISTINCT city) AS cities FROM customers; -- COUNT(DISTINCT ...) ignores NULL
```

```text
city
---------
Chennai
Bengaluru
Mumbai
NULL
Delhi

cities
------
4
```

Two surprises in one example: `DISTINCT` keeps one `NULL` row (for duplicates, NULLs are treated as equal), but `COUNT(DISTINCT city)` returns 4, not 5, because aggregates skip NULL (section 8). Also, without `ORDER BY` the order of rows is **not guaranteed**; this output happens to follow the order SQLite read them in, and another database (or the same one after an index is added) may differ.

## 5. WHERE: filtering rows
> **In one line:** `WHERE` keeps only the rows for which a condition is **true** (not false, and not unknown); conditions combine with `AND`, `OR`, `NOT`, and shortcuts `IN`, `BETWEEN`, `LIKE` and `IS NULL`.
>
> **Picture:** a bouncer at a door with a checklist: only people for whom every rule says a clear "yes" get in; "I'm not sure" means no.

| Operator | Meaning | Example |
|---|---|---|
| `=`, `<>` (or `!=`), `<`, `<=`, `>`, `>=` | comparison | `price_cents >= 100000` |
| `AND`, `OR`, `NOT` | combine conditions (`AND` binds tighter than `OR`) | `a = 1 OR b = 2 AND c = 3` means `a = 1 OR (b = 2 AND c = 3)` |
| `IN (v1, v2, ...)` | equals any value in the list | `status IN ('paid', 'shipped')` |
| `BETWEEN lo AND hi` | `>= lo AND <= hi` (both ends **included**) | `order_date BETWEEN '2025-09-01' AND '2025-09-30'` |
| `LIKE pattern` | text pattern: `%` = any run of characters, `_` = exactly one | `name LIKE 'M%'` |
| `IS NULL`, `IS NOT NULL` | the only correct test for NULL | `city IS NULL` |

**5.1 Ranges and lists.**

```sql
SELECT id, order_date, status              -- columns to show
FROM orders                                -- one row per order
WHERE order_date BETWEEN '2025-09-01' AND '2025-09-30' -- both ends included; ISO dates compare correctly as text
  AND status IN ('paid', 'shipped')        -- either status
ORDER BY id;                               -- predictable order
```

```text
id  order_date  status
--  ----------  -------
5   2025-09-10  paid
6   2025-09-21  shipped
```

Order 4 (2 Sep) is in the date range but is `cancelled`, so `IN` drops it.

**5.2 The AND/OR precedence trap.** "Chennai or Bengaluru customers who joined before April 2025":

```sql
SELECT name, city, joined FROM customers   -- WRONG: AND is evaluated first
WHERE city = 'Chennai' OR city = 'Bengaluru' AND joined < '2025-04-01' -- means Chennai OR (Bengaluru AND early)
ORDER BY id;                               -- predictable order
SELECT name, city, joined FROM customers   -- RIGHT: brackets say what you mean
WHERE (city = 'Chennai' OR city = 'Bengaluru') AND joined < '2025-04-01' -- both rules apply to both cities
ORDER BY id;                               -- predictable order
```

```text
name   city       joined
-----  ---------  ----------
Asha   Chennai    2025-01-10
Ravi   Bengaluru  2025-02-03
Meena  Chennai    2025-03-15
Divya  Chennai    2025-06-30

name   city       joined
-----  ---------  ----------
Asha   Chennai    2025-01-10
Ravi   Bengaluru  2025-02-03
Meena  Chennai    2025-03-15
```

The wrong version lets in Divya (Chennai, joined in June) because `AND` grouped only with the Bengaluru test. **Rule:** whenever `AND` and `OR` are mixed, add brackets, or use `city IN ('Chennai', 'Bengaluru')`.

**5.3 LIKE.** `%` matches any run (including empty), `_` exactly one character. SQLite's `LIKE` ignores case for ASCII letters; PostgreSQL's is case-sensitive (it has `ILIKE`); MySQL's depends on the column's collation (usually case-insensitive).

```sql
SELECT name FROM products WHERE name LIKE '%o%' ORDER BY name;   -- contains an o (SQLite: o or O)
SELECT name FROM products WHERE name LIKE '_o%' ORDER BY name;   -- second letter is o
```

```text
name
--------
Keyboard
Laptop
Monitor
Mouse
Notebook

name
--------
Monitor
Mouse
Notebook
```

A pattern that **starts** with `%` can't use a normal index on the column (Day 3), so `LIKE '%term%'` on a big table is a full scan; full-text search exists for that.

## 6. NULL and three-valued logic (the most tested trap in SQL)
> **In one line:** NULL means "unknown", so any comparison with NULL (even `NULL = NULL`) is **unknown**, not true or false; `WHERE` keeps only true rows, so rows with NULL silently disappear from both `= x` and `<> x`.
>
> **Picture:** a sealed envelope: asking "is the amount inside equal to ₹500?" can only be answered "I don't know" until someone opens it, and "is it different from ₹500?" gets the same answer.

```sql
SELECT name, city FROM customers WHERE city = 'Chennai' ORDER BY id;  -- 3 rows
SELECT name, city FROM customers WHERE city <> 'Chennai' ORDER BY id; -- 4 rows, not 5: Priya is neither
SELECT name, city FROM customers WHERE city IS NULL;                  -- the only way to find her
SELECT name FROM customers WHERE city = NULL;                         -- always unknown: no rows, no error!
```

```text
name   city
-----  -------
Asha   Chennai
Meena  Chennai
Divya  Chennai

name     city
-------  ---------
Ravi     Bengaluru
John     Mumbai
Karthik  Bengaluru
Arun     Delhi

name   city
-----  ----
Priya  NULL

name
----
(no rows)
```

3 + 4 = 7, but there are 8 customers: Priya (city NULL) fails both tests. `city = NULL` is a classic bug: it's valid SQL, it never errors, and it never matches anything.

**Dry run 1: how WHERE evaluates `city <> 'Chennai' OR joined > '2025-06-01'` row by row**

| Customer | city | `city <> 'Chennai'` | `joined > '2025-06-01'` | OR result | Kept? |
|---|---|---|---|---|---|
| Asha | Chennai | false | false | false | no |
| Ravi | Bengaluru | true | false | true | yes |
| Priya | NULL | **unknown** | false | **unknown** | **no** |
| Karthik | Bengaluru | true | false | true | yes |
| Divya | Chennai | false | true | true | yes |
| Arun | Delhi | true | true | true | yes |

(Meena and John behave like Asha and Ravi.) The truth tables for three-valued logic:

| A | B | A AND B | A OR B | NOT A |
|---|---|---|---|---|
| true | unknown | unknown | true | false |
| false | unknown | false | unknown | true |
| unknown | unknown | unknown | unknown | unknown |

Memory trick: treat unknown as "maybe". `false AND maybe` is surely false; `true OR maybe` is surely true; everything else involving maybe stays maybe.

```sql
SELECT name FROM customers WHERE city <> 'Chennai' OR joined > '2025-06-01' ORDER BY id; -- the dry run above
SELECT NULL = NULL AS eq, NULL IS NULL AS is_null, NULL + 5 AS plus, 'a' || NULL AS concat; -- NULL spreads through expressions
SELECT name, COALESCE(city, 'unknown') AS city FROM customers WHERE id IN (4, 5);          -- replace NULL for display
```

```text
name
-------
Ravi
John
Karthik
Divya
Arun

eq    is_null  plus  concat
----  -------  ----  ------
NULL  1        NULL  NULL

name   city
-----  -------
John   Mumbai
Priya  unknown
```

- `NULL + 5` is NULL, and `'a' || NULL` is NULL in SQLite and PostgreSQL. Oracle is the odd one out: it treats NULL like an empty string when concatenating, so `'a' || NULL` is `'a'`. In MySQL `||` means OR by default; use `CONCAT()`, which returns NULL if any argument is NULL.
- `is_null` shows `1` because SQLite has no boolean type: true is 1 and false is 0. PostgreSQL has a real `boolean` and prints `t`/`true`; MySQL also prints 1/0.
- `COALESCE(a, b, ...)` returns the first non-NULL argument; it's standard and works everywhere (`IFNULL`, `NVL` and `ISNULL` are vendor versions).
- `NOT IN` with a NULL in the list returns no rows at all: `x NOT IN (1, NULL)` means `x <> 1 AND x <> NULL`, and the second part is unknown. Day 2 meets this again with subqueries.

## 7. ORDER BY and LIMIT: sorting and paging
> **In one line:** rows have no order until you say `ORDER BY`; sort by one or more columns or expressions, each `ASC` (default) or `DESC`, then `LIMIT n OFFSET k` takes a page.
>
> **Picture:** a stack of exam papers dumped on a desk: they're in no particular order until someone sorts them by marks, then by name to break ties.

```sql
SELECT name, category, price_cents      -- columns to show
FROM products                           -- all 10 products
ORDER BY category, price_cents DESC     -- category A→Z, then most expensive first inside each category
LIMIT 6;                                -- first 6 rows only
```

```text
name      category     price_cents
--------  -----------  -----------
Lamp      NULL         199900
Laptop    Electronics  5500000
Monitor   Electronics  1500000
Keyboard  Electronics  149900
Mouse     Electronics  49900
Desk      Furniture    1200000
```

**Where do NULLs go?** SQLite and MySQL treat NULL as **smaller** than every value (first in `ASC`, last in `DESC`); PostgreSQL and Oracle treat it as **larger** (last in `ASC`). Standard SQL lets you say it explicitly with `NULLS FIRST` / `NULLS LAST` (PostgreSQL, Oracle, SQLite 3.30+; not MySQL). So the Lamp's NULL category comes first above, and would come last on PostgreSQL.

**Ties make paging unstable.** Vikram and Sara have the same salary:

```sql
SELECT name, salary FROM employees ORDER BY salary DESC LIMIT 2;            -- who is second? not guaranteed
SELECT name, salary FROM employees ORDER BY salary DESC, id LIMIT 2 OFFSET 2; -- page 2 (rows 3-4), tie broken by id
```

```text
name     salary
-------  ------
Lakshmi  300000
Vikram   180000

name   salary
-----  ------
Sara   180000
Imran  120000
```

With only `ORDER BY salary DESC`, the database may return Vikram or Sara second. With the `id` tie-breaker the order is fixed (Lakshmi, Vikram, Sara, Imran, ...), so page 2 is always Sara and Imran. Without it, page 1 and page 2 can **both** show the same person (or skip one) if the order changes between requests. **Always end `ORDER BY` with a unique column** (usually the primary key) when you page.

- `LIMIT n OFFSET k` is SQLite, PostgreSQL and MySQL; standard SQL (PostgreSQL, Oracle 12c+, SQL Server) also has `OFFSET k ROWS FETCH FIRST n ROWS ONLY`; SQL Server's old form is `SELECT TOP n`.
- `OFFSET 100000` still reads and throws away 100,000 rows. For deep pages, "keyset pagination" (`WHERE id > :last_seen_id ORDER BY id LIMIT 20`) is much faster; Day 3 explains why with indexes.
- You may sort by an alias or an expression: `ORDER BY qty * unit_price_cents DESC`. Sorting by column position (`ORDER BY 2`) works but breaks silently when someone edits the `SELECT` list.

## 8. Aggregate functions: COUNT, SUM, AVG, MIN, MAX
> **In one line:** an aggregate squeezes many rows into one value; `COUNT(*)` counts rows, while `COUNT(col)`, `SUM`, `AVG`, `MIN` and `MAX` all **skip NULLs**, and on zero rows `COUNT` gives 0 but the others give NULL.
>
> **Picture:** a cashier's end-of-day summary: number of receipts, total takings, average bill, smallest and biggest bill, all from one pile of receipts.

```sql
SELECT COUNT(*)          AS all_rows,       -- counts rows, NULLs included
       COUNT(category)   AS with_category,  -- skips the Lamp's NULL
       COUNT(DISTINCT category) AS categories, -- distinct non-NULL values
       SUM(price_cents)  AS total,          -- adds non-NULL values
       AVG(price_cents)  AS average,        -- SUM / COUNT(price_cents), always a decimal in SQLite
       MIN(name)         AS first_name,     -- MIN/MAX work on text too (alphabetical)
       MAX(price_cents)  AS dearest         -- largest value
FROM products;                              -- the whole table is one group
```

```text
all_rows  with_category  categories  total    average   first_name  dearest
--------  -------------  ----------  -------  --------  ----------  -------
10        9              4           9491500  949150.0  Chair       5500000
```

**Aggregates on zero rows, and AVG with NULLs:**

```sql
SELECT COUNT(*) AS n, SUM(price_cents) AS total, MAX(price_cents) AS top -- no product costs that much
FROM products WHERE price_cents > 100000000; -- zero rows match
SELECT AVG(manager_id) AS avg_skips_null,                  -- (1+1+1+4+4+2+1) / 7
       SUM(manager_id) * 1.0 / COUNT(*) AS avg_null_as_0   -- divides by all 8 rows
FROM employees;                                            -- Lakshmi's manager_id is NULL
```

```text
n  total  top
-  -----  ----
0  NULL   NULL

avg_skips_null  avg_null_as_0
--------------  -------------
2.0             1.75
```

- `SUM` over zero rows is **NULL**, not 0. In application code wrap it: `COALESCE(SUM(x), 0)`. Otherwise Java's `rs.getLong("total")` quietly returns 0 for NULL, but `rs.getObject` gives `null` and boxing it into a `long` throws a `NullPointerException` (Day 5 covers JDBC).
- `AVG` divides by the number of **non-NULL** values. If NULL really means 0 for your question, say so with `COALESCE(col, 0)` inside the aggregate.
- An aggregate query without `GROUP BY` always returns **exactly one row**, even when no rows match.

## 9. GROUP BY: one result row per group
> **In one line:** `GROUP BY` splits the filtered rows into groups that share the same value(s) of the listed columns, then each aggregate is computed once per group; every column in `SELECT` must be either grouped or inside an aggregate.
>
> **Picture:** sorting receipts into piles by month, then writing one summary line on top of each pile.

```sql
SELECT status,                               -- the grouping column
       COUNT(*) AS orders,                   -- rows in each group
       MIN(order_date) AS first_order,       -- earliest date per group
       MAX(order_date) AS last_order         -- latest date per group
FROM orders                                  -- 12 orders
GROUP BY status                              -- one pile per status
ORDER BY orders DESC, status;                -- biggest group first
```

```text
status     orders  first_order  last_order
---------  ------  -----------  ----------
paid       6       2025-08-01   2025-12-03
shipped    5       2025-08-03   2025-11-20
cancelled  1       2025-09-02   2025-09-02
```

**Revenue per order** from the order lines (an expression inside the aggregate):

```sql
SELECT order_id,                                         -- grouping column
       COUNT(*) AS lines,                                -- products on the order
       SUM(qty) AS units,                                -- items in the box
       SUM(qty * unit_price_cents) AS total_cents        -- revenue: multiply first, then add up
FROM order_items                                         -- 18 lines
GROUP BY order_id                                        -- one row per order
ORDER BY total_cents DESC, order_id                      -- biggest orders first
LIMIT 5;                                                 -- top 5
```

```text
order_id  lines  units  total_cents
--------  -----  -----  -----------
10        2      2      6800000
1         2      3      5599800
6         1      2      3000000
5         2      3      2900000
4         1      1      1200000
```

Order 4 is in the top 5 even though it was **cancelled**: `order_items` doesn't know the status, which lives in `orders`. A real revenue report must combine the two tables, which is exactly what Day 2's joins do.

**Dry run 2: `GROUP BY order_id` on the first five order lines**

| Step | order_id | Rows in the pile (qty × unit price) | lines | units | total_cents |
|---|---|---|---|---|---|
| 1 | 1 | 1 × 5,500,000; 2 × 49,900 | 2 | 3 | 5,599,800 |
| 2 | 2 | 1 × 149,900; 1 × 49,900 | 2 | 2 | 199,800 |
| 3 | 3 | 10 × 9,900 (only the first of order 3's two lines is in this sample) | 1 | 10 | 99,000 |

On the full table, order 3 also has 20 × 2,000, giving 2 lines, 30 units and 139,000. The database builds these piles either by **sorting** by the group key or with a **hash table** keyed by it (section 13 shows both).

**Group by more than one column, and group by an expression:**

```sql
SELECT substr(order_date, 1, 7) AS month,    -- 'YYYY-MM' from the date text
       status,                               -- second grouping column
       COUNT(*) AS orders                    -- one count per (month, status) pair
FROM orders                                  -- all orders
WHERE order_date >= '2025-10-01'             -- Q4 only
GROUP BY month, status                       -- SQLite, PostgreSQL and MySQL accept the alias here
ORDER BY month, status;                      -- chronological
```

```text
month    status   orders
-------  -------  ------
2025-10  paid     1
2025-10  shipped  1
2025-11  paid     1
2025-11  shipped  1
2025-12  paid     2
```

Standard SQL and Oracle/SQL Server don't allow a `SELECT` alias in `GROUP BY`; repeat the expression there (`GROUP BY substr(order_date, 1, 7), status`) to be portable.

**The "column must be grouped" rule.** What should this return for `name`?

```sql
SELECT category, name, MAX(price_cents) AS top FROM products GROUP BY category ORDER BY category; -- name is neither grouped nor aggregated
```

```text
category     name      top
-----------  --------  -------
NULL         Lamp      199900
Electronics  Laptop    5500000
Furniture    Desk      1200000
Kitchen      Mug       29900
Stationery   Notebook  9900
```

PostgreSQL, Oracle, SQL Server and MySQL 5.7.5+ (where `ONLY_FULL_GROUP_BY` became part of the default SQL mode) reject this with an error like "column products.name must appear in the GROUP BY clause or be used in an aggregate function". SQLite accepts it, and it has a special rule: with a single `MAX()` or `MIN()`, the bare column comes from the row that has the maximum, so here it happens to be right. With `COUNT` or `SUM` it would be an arbitrary row. Don't rely on it: Day 2 shows the portable ways (join back, a subquery, or a window function).

## 10. HAVING: filtering groups
> **In one line:** `WHERE` filters **rows before** grouping, `HAVING` filters **groups after** aggregation, so conditions on `COUNT`, `SUM` and friends go in `HAVING`.
>
> **Picture:** at a school sports day, `WHERE` decides which students may enter a race; `HAVING` decides which houses get a trophy after the points are added up.

"Customers with at least 2 non-cancelled orders":

```sql
SELECT customer_id, COUNT(*) AS orders      -- per customer
FROM orders                                 -- all orders
WHERE status <> 'cancelled'                 -- row filter: drop cancelled orders BEFORE counting
  AND customer_id IS NOT NULL               -- drop the guest order
GROUP BY customer_id                        -- one pile per customer
HAVING COUNT(*) >= 2                        -- group filter: keep piles with 2 or more
ORDER BY orders DESC, customer_id;          -- biggest first
```

```text
customer_id  orders
-----------  ------
1            3
2            2
```

**Dry run 3: WHERE, then GROUP BY, then HAVING**

| Step | What happens | Rows or groups left |
|---|---|---|
| FROM orders | all 12 orders | 12 rows |
| WHERE status <> 'cancelled' AND customer_id IS NOT NULL | drops order 4 (cancelled, Meena) and order 12 (guest) | 10 rows |
| GROUP BY customer_id | piles: 1 → {1, 3, 11}, 2 → {2, 7}, 3 → {10}, 4 → {5}, 5 → {9}, 6 → {6}, 7 → {8} | 7 groups |
| HAVING COUNT(*) >= 2 | keeps customer 1 (3 orders) and customer 2 (2 orders) | 2 groups |
| SELECT, ORDER BY | compute the output columns, sort | 2 rows |

Meena (customer 3) has 2 orders in the table, but one is cancelled; because `WHERE` ran first, her pile has only 1 order and `HAVING` drops it. Moving the status test into `HAVING` wouldn't even be valid here (`status` isn't grouped).

**WHERE vs HAVING for the same condition.** A condition on a **grouped column** can go in either place, but `WHERE` is better: it throws rows away before the expensive grouping work.

```sql
SELECT category, COUNT(*) AS n FROM products WHERE category <> 'Kitchen' GROUP BY category ORDER BY category;  -- filter rows first (preferred)
SELECT category, COUNT(*) AS n FROM products GROUP BY category HAVING category <> 'Kitchen' ORDER BY category; -- same answer, more work
SELECT category, COUNT(*) AS n FROM products WHERE COUNT(*) > 1 GROUP BY category;                              -- error: aggregates aren't allowed in WHERE
```

```text
category     n
-----------  -
Electronics  4
Furniture    2
Stationery   2

category     n
-----------  -
Electronics  4
Furniture    2
Stationery   2

Error: misuse of aggregate: COUNT()
```

Both valid versions drop the NULL category as well, because `NULL <> 'Kitchen'` is unknown (section 6). If you want the NULL group, write `WHERE category IS NULL OR category <> 'Kitchen'`.

## 11. The logical order of a SELECT (why aliases work in some places and not others)
> **In one line:** you **write** `SELECT … FROM … WHERE … GROUP BY … HAVING … ORDER BY … LIMIT`, but the database **logically evaluates** `FROM → WHERE → GROUP BY → HAVING → SELECT → DISTINCT → ORDER BY → LIMIT`, so a `SELECT` alias doesn't exist yet in `WHERE`, but does in `ORDER BY`.
>
> **Picture:** cooking from a recipe card whose steps are printed out of order: you still have to buy (FROM), wash and discard (WHERE), chop into bowls (GROUP BY), throw out the small bowls (HAVING), plate (SELECT), arrange (ORDER BY) and serve the first few (LIMIT).

| Logical step | Clause | Sees | Can use aggregates? | Can use SELECT aliases? |
|---|---|---|---|---|
| 1 | `FROM` | whole tables | — | — |
| 2 | `WHERE` | one row at a time | no | no (standard); SQLite allows it as an extension |
| 3 | `GROUP BY` | filtered rows | no | standard no; PostgreSQL, MySQL, SQLite yes |
| 4 | `HAVING` | one group at a time | yes | standard no; MySQL and SQLite yes |
| 5 | `SELECT` | one row or group | yes | defines them |
| 6 | `DISTINCT` | result rows | — | — |
| 7 | `ORDER BY` | result rows | yes | **yes, everywhere** |
| 8 | `LIMIT` / `FETCH` | sorted rows | — | — |

```sql
SELECT name, price_cents / 100 AS rupees FROM products WHERE rupees > 10000 ORDER BY rupees DESC; -- alias in WHERE: SQLite allows it
SELECT name, price_cents / 100 AS rupees FROM products WHERE price_cents / 100 > 10000 ORDER BY rupees DESC; -- portable: repeat the expression
```

```text
name     rupees
-------  ------
Laptop   55000
Monitor  15000
Desk     12000

name     rupees
-------  ------
Laptop   55000
Monitor  15000
Desk     12000
```

Both run on SQLite, but the first is a SQLite extension: PostgreSQL, Oracle and SQL Server fail with "column "rupees" does not exist", and MySQL fails with "Unknown column 'rupees' in 'where clause'". Write the portable form (or wrap the query in a subquery, Day 2). The real database doesn't literally run the steps in this order (it may push filters down or use an index to avoid sorting), but the **results** must be as if it did.

**Dry run 4: the logical order on one query**

```sql
SELECT category, COUNT(*) AS n, MAX(price_cents) AS top -- step 5: output columns per group
FROM products                                           -- step 1: 10 rows
WHERE price_cents >= 10000                              -- step 2: drops Notebook (9,900) and Pen (2,000)
GROUP BY category                                       -- step 3: piles by category (NULL is its own pile)
HAVING MAX(price_cents) > 100000                        -- step 4: drops the Kitchen pile (Mug, 29,900)
ORDER BY n DESC, category                               -- step 7: sort; NULL < any text in SQLite
LIMIT 3;                                                -- step 8: first 3
```

```text
category     n  top
-----------  -  -------
Electronics  4  5500000
Furniture    2  1200000
NULL         1  199900
```

| Step | Rows or groups after it |
|---|---|
| FROM | 10 products |
| WHERE `price_cents >= 10000` | 8 (Notebook and Pen are gone, so Stationery disappears entirely) |
| GROUP BY category | 4 piles: Electronics (4), Furniture (2), Kitchen (1), NULL (1: Lamp) |
| HAVING `MAX(price_cents) > 100000` | 3 piles: Kitchen's maximum is 29,900 |
| ORDER BY n DESC, category | Electronics 4, Furniture 2, NULL 1 |
| LIMIT 3 | all 3 fit |

## 12. CASE expressions and conditional aggregation
> **In one line:** `CASE WHEN cond THEN value … ELSE value END` is SQL's if/else per row; put it inside `SUM` or `COUNT` to count several categories in one pass, which turns rows into columns (a "pivot").
>
> **Picture:** a mail sorter with one pigeonhole per label: each letter drops into exactly one hole, then you count each hole.

```sql
SELECT name, price_cents,                       -- raw columns
       CASE                                     -- first matching WHEN wins
           WHEN price_cents >= 1000000 THEN 'premium' -- ₹10,000 and up
           WHEN price_cents >= 100000  THEN 'mid'     -- ₹1,000 to ₹9,999.99
           ELSE 'budget'                        -- everything else
       END AS band                              -- name of the computed column
FROM products                                   -- all products
ORDER BY price_cents DESC                       -- dearest first
LIMIT 5;                                        -- top 5
```

```text
name     price_cents  band
-------  -----------  -------
Laptop   5500000      premium
Monitor  1500000      premium
Desk     1200000      premium
Chair    850000       mid
Lamp     199900       mid
```

Without `ELSE`, a row that matches no `WHEN` gets NULL. The order of `WHEN`s matters: put the most specific (highest threshold) first.

**One row per customer with a count per status (a pivot):**

```sql
SELECT customer_id,                                                  -- one row per customer
       COUNT(*) AS total,                                            -- all their orders
       SUM(CASE WHEN status = 'paid' THEN 1 ELSE 0 END) AS paid,     -- count by adding 1s
       COUNT(CASE WHEN status = 'shipped' THEN 1 END) AS shipped,    -- COUNT skips the NULLs that a missing ELSE gives
       COUNT(*) FILTER (WHERE status = 'cancelled') AS cancelled     -- standard FILTER clause (PostgreSQL, SQLite 3.30+)
FROM orders                                                          -- 12 orders
WHERE customer_id IS NOT NULL                                        -- registered customers only
GROUP BY customer_id                                                 -- one pile each
ORDER BY customer_id;                                                -- by id
```

```text
customer_id  total  paid  shipped  cancelled
-----------  -----  ----  -------  ---------
1            3      2     1        0
2            2      1     1        0
3            2      0     1        1
4            1      1     0        0
5            1      1     0        0
6            1      0     1        0
7            1      0     1        0
```

The three styles give the same kind of answer: `SUM(CASE … 1 ELSE 0)` works everywhere; `COUNT(CASE … END)` relies on "COUNT skips NULL"; `FILTER (WHERE …)` is the clearest but MySQL, Oracle and SQL Server don't support it.

**CASE in ORDER BY: a custom sort order.**

```sql
SELECT id, status FROM orders WHERE id <= 6           -- a few orders
ORDER BY CASE status WHEN 'paid' THEN 1 WHEN 'shipped' THEN 2 ELSE 3 END, id; -- business order, not alphabetical
```

```text
id  status
--  ---------
1   paid
5   paid
2   shipped
3   shipped
6   shipped
4   cancelled
```

## 13. How it works inside: running a query, a mini engine, and the plan
> **In one line:** a database parses the SQL, picks a plan (which table to scan, whether to hash or sort for `GROUP BY`), then streams rows through operators: scan → filter → group → filter groups → project → sort → limit; below, a 60-line Python engine does the same and matches SQLite on hundreds of random queries.
>
> **Picture:** a factory line with stations: rows ride a conveyor belt from the storeroom (scan) past an inspector (WHERE), into labelled bins (GROUP BY), past a second inspector who rejects small bins (HAVING), to packing (SELECT) and dispatch in order (ORDER BY, LIMIT).

**13.1 Run SQL from Python (the tool used for this note).** Python ships with SQLite, so this works on any machine with Python 3, no installation:

```python
import sqlite3                                     # built into Python; no install needed

con = sqlite3.connect(":memory:")                  # a throwaway in-memory database ("shop.db" would save a file)
con.executescript("""
CREATE TABLE t (name TEXT, city TEXT);
INSERT INTO t VALUES ('Asha', 'Chennai'), ('Priya', NULL), ('Ravi', 'Bengaluru');
""")                                               # executescript runs several statements; use it for a schema file too
cur = con.execute("SELECT name, COALESCE(city, '?') FROM t WHERE name <> ? ORDER BY name", ("Ravi",))  # ? = a bound parameter, never string concatenation
print([d[0] for d in cur.description])             # column names
for row in cur.fetchall():                         # each row is a tuple
    print(row)                                     # e.g. ('Asha', 'Chennai')
con.close()                                        # release the database
```

```text
['name', "COALESCE(city, '?')"]
('Asha', 'Chennai')
('Priya', '?')
```

To load the practice database from a file: `con.executescript(open("shop.sql").read())`.

**13.2 A mini query engine that matches SQLite.** The engine below implements exactly the operators of this note on Python lists: a filter with three-valued logic (`None` = unknown), hash-based grouping, aggregates that skip NULL, `HAVING`, and a stable multi-key sort. It then generates 500 random tables (with NULLs) and random queries and checks that the engine and SQLite agree on every one.

```python
import random, sqlite3                                       # random data and the reference database

def cmp_gt(a, b):                                            # SQL '>' with three-valued logic
    return None if a is None or b is None else a > b         # None stands for "unknown"

def run(rows, min_x, min_count):                             # SELECT g, COUNT(*), COUNT(x), SUM(x), MAX(x) FROM t
    groups = {}                                              # WHERE x > min_x OR g IS NULL
    for g, x in rows:                                        # step 1: scan
        cond = cmp_gt(x, min_x)                              # step 2: WHERE, part 1 (may be unknown)
        keep = True if g is None else cond                   # OR: true OR anything = true; otherwise the other side
        if keep is not True:                                 # unknown and false are both dropped
            continue                                         # next row
        groups.setdefault(g, []).append(x)                   # step 3: hash grouping (NULL keys form one group)
    out = []                                                 # result rows
    for g, xs in groups.items():                             # one output row per group
        vals = [v for v in xs if v is not None]              # aggregates other than COUNT(*) skip NULL
        if len(xs) < min_count:                              # step 4: HAVING COUNT(*) >= min_count
            continue                                         # reject the group
        out.append((g, len(xs), len(vals), sum(vals) if vals else None, max(vals) if vals else None)) # step 5: SELECT
    # step 7: ORDER BY g (NULL first, like SQLite), then LIMIT is not used
    out.sort(key=lambda r: (r[0] is not None, r[0] if r[0] is not None else 0)) # NULL sorts before every value
    return out                                               # the result set

random.seed(7)                                               # repeatable random tests
agree = 0                                                    # counter
for case in range(500):                                      # 500 random tables and queries
    n = random.randint(0, 30)                                # 0 to 30 rows (empty tables included)
    rows = [(random.choice([None, 1, 2, 3]), random.choice([None, -5, 0, 4, 9, 9])) for _ in range(n)] # NULLs and duplicates
    min_x, min_count = random.choice([-6, 0, 4, 8]), random.randint(1, 3)                             # random thresholds
    con = sqlite3.connect(":memory:")                        # reference engine
    con.execute("CREATE TABLE t (g INTEGER, x INTEGER)")     # same shape
    con.executemany("INSERT INTO t VALUES (?, ?)", rows)     # same data
    ref = con.execute("SELECT g, COUNT(*), COUNT(x), SUM(x), MAX(x) FROM t WHERE x > ? OR g IS NULL "
                      "GROUP BY g HAVING COUNT(*) >= ? ORDER BY g", (min_x, min_count)).fetchall()      # SQLite's answer
    con.close()                                              # done with this case
    agree += run(rows, min_x, min_count) == ref              # compare row by row
print(f"{agree} of 500 random queries: mini engine == SQLite")  # expect 500
```

```text
500 of 500 random queries: mini engine == SQLite
```

What this shows about real databases:
- **Filtering is per row** and must treat unknown like false: the `keep is not True` line is the whole of three-valued logic for `WHERE`.
- **Grouping with a hash table** puts all NULL keys in one group, just as SQL does, even though `NULL = NULL` is unknown in `WHERE`. (`GROUP BY`, `DISTINCT` and `UNION` treat NULLs as "not distinct"; comparisons don't.)
- **Aggregates skip NULL** (`vals`), `COUNT(*)` doesn't (`len(xs)`), and `SUM`/`MAX` of nothing is `None`.

**13.3 The same GROUP BY + HAVING in Java streams.** SQL's grouping is what Day 46's `Collectors.groupingBy` does in memory. This program runs the section 10 query ("customers with at least 2 non-cancelled orders") over a Java copy of the `orders` table:

```java
import java.util.*;                                              // List, Map, TreeMap
import java.util.stream.*;                                       // Collectors

public class GroupByInJava {                                     // SQL GROUP BY/HAVING as a stream pipeline
    record Order(int id, Integer customerId, String date, String status) {} // Integer, not int: customerId can be NULL

    public static void main(String[] args) {                     // entry point
        List<Order> orders = List.of(                            // the 12 rows of the orders table
            new Order(1, 1, "2025-08-01", "paid"), new Order(2, 2, "2025-08-03", "shipped"), // rows 1-2
            new Order(3, 1, "2025-08-15", "shipped"), new Order(4, 3, "2025-09-02", "cancelled"), // rows 3-4
            new Order(5, 4, "2025-09-10", "paid"), new Order(6, 6, "2025-09-21", "shipped"), // rows 5-6
            new Order(7, 2, "2025-10-05", "paid"), new Order(8, 7, "2025-10-18", "shipped"), // rows 7-8
            new Order(9, 5, "2025-11-02", "paid"), new Order(10, 3, "2025-11-20", "shipped"), // rows 9-10
            new Order(11, 1, "2025-12-01", "paid"), new Order(12, null, "2025-12-03", "paid")); // rows 11-12; 12 is a guest
        Map<Integer, Long> perCustomer = orders.stream()         // FROM orders
            .filter(o -> !o.status().equals("cancelled"))        // WHERE status <> 'cancelled'
            .filter(o -> o.customerId() != null)                 // AND customer_id IS NOT NULL (groupingBy rejects null keys anyway)
            .collect(Collectors.groupingBy(Order::customerId, TreeMap::new, Collectors.counting())); // GROUP BY customer_id, COUNT(*)
        perCustomer.entrySet().stream()                          // one entry per group
            .filter(e -> e.getValue() >= 2)                      // HAVING COUNT(*) >= 2
            .sorted(Map.Entry.<Integer, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())) // ORDER BY orders DESC, customer_id
            .forEach(e -> System.out.println(e.getKey() + "  " + e.getValue())); // SELECT customer_id, orders
    }
}
```

```text
1  3
2  2
```

Same answer as SQL. Two differences matter in practice: `groupingBy` throws `NullPointerException` on a null key (SQL makes a NULL group), and the stream had to load **every row into the JVM** first. Pushing `WHERE`/`GROUP BY` into the database sends back 2 rows instead of the whole table, which is why "filter in SQL, not in Java" is a standard code-review comment.

**13.4 Ask the database for its plan.** `EXPLAIN QUERY PLAN` (SQLite), `EXPLAIN` / `EXPLAIN ANALYZE` (PostgreSQL, MySQL) show which operators the database chose:

```sql
EXPLAIN QUERY PLAN                                    -- describe the plan instead of running the query
SELECT customer_id, COUNT(*) AS orders FROM orders    -- the section 10 query
WHERE status <> 'cancelled' AND customer_id IS NOT NULL -- row filter
GROUP BY customer_id HAVING COUNT(*) >= 2             -- grouping and group filter
ORDER BY orders DESC;                                 -- sort by an aggregate
```

```text
id  parent  notused  detail
--  ------  -------  ----------------------------
7   0       0        SCAN orders
13  0       0        USE TEMP B-TREE FOR GROUP BY
49  0       0        USE TEMP B-TREE FOR ORDER BY
```

Read it as: **SCAN orders** = read every row (there's no index yet; Day 3 adds one and this line changes); **USE TEMP B-TREE FOR GROUP BY** = SQLite groups by sorting the rows into a temporary B-tree keyed by `customer_id` (PostgreSQL would often choose a **HashAggregate** instead); **USE TEMP B-TREE FOR ORDER BY** = a second sort, because the output order (by count) differs from the grouping order. The `id`/`parent` numbers are internal and change between SQLite versions.

**13.5 Timing at a realistic size.** One million order rows, grouped and filtered:

```python
import random, sqlite3, time                                # data, database, timer

random.seed(1)                                              # repeatable data
con = sqlite3.connect(":memory:")                           # in-memory database
con.execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER, status TEXT, total INTEGER)") # simplified orders
statuses = ["paid", "shipped", "cancelled"]                 # three statuses
rows = ((i, random.randint(1, 50_000), random.choice(statuses), random.randint(100, 100_000)) for i in range(1_000_000)) # 1M rows, 50k customers
t0 = time.perf_counter()                                    # start the load timer
con.executemany("INSERT INTO orders VALUES (?, ?, ?, ?)", rows) # bulk insert inside one implicit transaction
con.commit()                                                # make it durable (in memory here)
load = time.perf_counter() - t0                             # load time
t0 = time.perf_counter()                                    # start the query timer
top = con.execute("""SELECT customer_id, COUNT(*) AS n, SUM(total) AS revenue
                     FROM orders WHERE status <> 'cancelled'
                     GROUP BY customer_id HAVING COUNT(*) >= 20
                     ORDER BY revenue DESC, customer_id LIMIT 3""").fetchall() # the section 10 shape at scale
query = time.perf_counter() - t0                            # query time
groups = con.execute("SELECT COUNT(DISTINCT customer_id) FROM orders").fetchone()[0] # how many groups exist
print("rows:", con.execute("SELECT COUNT(*) FROM orders").fetchone()[0], "customers:", groups) # sizes
print("top 3 rows returned:", len(top), "| each has >= 20 orders:", all(r[1] >= 20 for r in top)) # sanity checks
print("load under 10 s:", load < 10, "| query under 5 s:", query < 5) # timings vary by machine, so print pass/fail
```

```text
rows: 1000000 customers: 50000
top 3 rows returned: 3 | each has >= 20 orders: True
load under 10 s: True | query under 5 s: True
```

On this box (8 CPUs, Python 3.13, SQLite 3.46.1) the load took about 1.4 s (including generating the random rows) and the grouped query about 0.25 s, over three separate timed runs; exact times vary by machine, so the program prints pass/fail instead. A full scan of a million narrow rows is fast; the same query on a table that doesn't fit in memory, run hundreds of times a second, is where indexes (Day 3) and a better plan become necessary.

## 14. SQLite vs PostgreSQL vs MySQL vs Oracle: the differences that bite
> **In one line:** the core of this note is standard SQL and runs everywhere, but integer division, paging syntax, NULL sort order, string concatenation, case sensitivity, booleans and how strictly `GROUP BY` is checked differ between databases.
>
> **Picture:** English spoken in Chennai, London and Texas: everyone understands the sentence, but a few words and spellings differ, and those are the ones that trip you up.

| Topic | SQLite (used here) | PostgreSQL | MySQL 8 | Oracle |
|---|---|---|---|---|
| `5 / 2` | 2 | 2 | 2.5000 | 2.5 |
| First n rows | `LIMIT n OFFSET k` | `LIMIT`/`OFFSET` or `FETCH FIRST n ROWS ONLY` | `LIMIT k, n` or `LIMIT n OFFSET k` | `FETCH FIRST n ROWS ONLY` (12c+), old: `ROWNUM` |
| NULLs in `ORDER BY ... ASC` | first | last | first | last |
| `NULLS FIRST/LAST` | yes (3.30+) | yes | no | yes |
| Concatenate | `a \|\| b` | `a \|\| b` | `CONCAT(a, b)` | `a \|\| b` (NULL acts as '') |
| `LIKE` case | insensitive for ASCII | sensitive (`ILIKE` for insensitive) | depends on collation (usually insensitive) | sensitive |
| Boolean type | none (1/0) | `boolean` | `TINYINT(1)` alias | none in tables before 23ai |
| Bare column with `GROUP BY` | allowed (arbitrary row) | error | error (`ONLY_FULL_GROUP_BY`) | error |
| Alias in `WHERE` | allowed | error | error | error |
| Typing | flexible ("type affinity") | strict | mostly strict (strict mode) | strict |
| Empty string `''` | a value | a value | a value | **same as NULL** |

The last two rows matter more than they look: SQLite will happily store the text `'abc'` in an `INTEGER` column (unless the table is declared `STRICT`), so a query that "works" on SQLite can fail on PostgreSQL. Treat SQLite as a great practice and test engine, and run important queries against the real production database before shipping.

## 15. Common mistakes
> **In one line:** nearly every SQL bug on Day 1 is one of these: NULL compared with `=`, aggregates confused with rows, AND/OR without brackets, unstable sorting, or integer division.
>
> **Picture:** the potholes on a road you drive every day: once you know where they are, you steer around them without thinking.

1. **`col = NULL` or `col <> NULL`.** Always unknown, never an error. Use `IS NULL` / `IS NOT NULL`.
2. **Forgetting NULL in `<>` filters.** `WHERE city <> 'Chennai'` also drops rows with NULL city. Add `OR city IS NULL` if they should stay.
3. **Mixing `AND` and `OR` without brackets.** `AND` binds tighter; bracket every `OR`.
4. **Aggregates in `WHERE`.** `WHERE COUNT(*) > 1` is an error; group conditions belong in `HAVING`.
5. **Row conditions in `HAVING`.** Valid for grouped columns but slower; filter rows in `WHERE`.
6. **Selecting a column that's neither grouped nor aggregated.** An error on most databases, and an arbitrary value on SQLite (and old MySQL).
7. **`COUNT(col)` when you meant `COUNT(*)`** (or the other way round). They differ exactly by the NULLs in `col`.
8. **`SUM` of zero rows treated as 0.** It's NULL; use `COALESCE(SUM(x), 0)`.
9. **Integer division.** `price_cents / 100` truncates on SQLite, PostgreSQL and SQL Server; `AVG(int_col)` in PostgreSQL returns a numeric, but `SUM(a) / COUNT(*)` is integer division.
10. **Assuming an order without `ORDER BY`.** Results may come back in any order, and the order can change when data or indexes change.
11. **Paging with ties.** `ORDER BY salary LIMIT 10 OFFSET 10` can repeat or skip rows; add a unique tie-breaker.
12. **Storing money as floating point.** Use integer minor units (cents/paise) or `DECIMAL(p, s)`.
13. **Comparing dates stored as text in a non-ISO format.** `'01/12/2025' < '02/01/2025'` compares as text; store `'YYYY-MM-DD'` or a real `DATE` type.
14. **`BETWEEN` on timestamps.** `BETWEEN '2025-09-01' AND '2025-09-30'` misses `'2025-09-30 14:00'`; use `>= '2025-09-01' AND < '2025-10-01'`.

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** before trusting a query, check it on the awkward rows: NULLs, empty results, ties, duplicates, boundaries and data you didn't expect.
>
> **Picture:** a pilot's walk-around before take-off: the same quick circle every time, however simple the flight.

- [ ] **NULLs:** which columns can be NULL? What happens to those rows in every `WHERE`, `=`, `<>`, `NOT IN`, `COUNT(col)`, `AVG` and `ORDER BY`?
- [ ] **Empty input:** what does the query return when no rows match? (Aggregates without `GROUP BY` return one row with NULLs and 0.)
- [ ] **Empty groups:** groups with zero rows don't appear at all (Arun has no orders, so he's missing from any `GROUP BY customer_id` on `orders`; Day 2's `LEFT JOIN` fixes this).
- [ ] **Duplicates:** do you need `DISTINCT`, or `COUNT(DISTINCT …)`? Is a value that looks unique really unique (a primary key or `UNIQUE` constraint)?
- [ ] **Ties:** does `ORDER BY` end with a unique column? Does "top 1" have several equal winners?
- [ ] **Boundaries:** `BETWEEN` includes both ends; `>` vs `>=` at the threshold; dates with times on the last day.
- [ ] **Types:** integer division, text vs numeric comparison (`'10' < '9'` as text), money in floats.
- [ ] **Precedence:** brackets around every `OR` mixed with `AND`.
- [ ] **Portability:** aliases in `WHERE`, `LIMIT` syntax, NULL ordering, `||`, `FILTER`, bare columns with `GROUP BY`.
- [ ] **Scale:** does it scan the whole table? Run `EXPLAIN` on realistic data (Day 3).

## 17. Interview questions with answers
> **In one line:** these come up in almost every SQL screening round; answer each in two or three sentences and, when you can, write the one-line query.
>
> **Picture:** flashcards on the train: the question side first, then say the answer out loud before you flip.

1. **What's the difference between `WHERE` and `HAVING`?** `WHERE` filters individual rows before grouping and can't use aggregates; `HAVING` filters groups after aggregation and usually tests aggregates (`HAVING COUNT(*) > 5`). Put conditions on plain columns in `WHERE` so fewer rows get grouped.
2. **`COUNT(*)` vs `COUNT(col)` vs `COUNT(DISTINCT col)`?** Rows; rows where `col` is not NULL; distinct non-NULL values of `col`. In the shop database: 10, 9 and 4 for `products.category`.
3. **Why does `WHERE col = NULL` return nothing?** Any comparison with NULL is unknown, and `WHERE` keeps only true rows. Use `IS NULL`.
4. **What's the logical order of evaluation of a SELECT?** FROM, WHERE, GROUP BY, HAVING, SELECT, DISTINCT, ORDER BY, LIMIT. That's why a `SELECT` alias can be used in `ORDER BY` but not (portably) in `WHERE`.
5. **What does `GROUP BY` do with NULLs?** All NULLs of the grouping column form one group, even though `NULL = NULL` is unknown in comparisons.
6. **`DISTINCT` vs `GROUP BY`?** `SELECT DISTINCT a, b` equals `SELECT a, b … GROUP BY a, b` with no aggregates; use `GROUP BY` when you need aggregates per group. Most planners execute both the same way.
7. **How do you find the second-highest salary?** `SELECT MAX(salary) FROM employees WHERE salary < (SELECT MAX(salary) FROM employees)`; or `SELECT DISTINCT salary … ORDER BY salary DESC LIMIT 1 OFFSET 1`. Both handle ties (`DISTINCT`), and both return no value or NULL when there's no second salary. Shown below.
8. **What does `SUM` return for no rows, and how do you get 0?** NULL; wrap it: `COALESCE(SUM(x), 0)`.
9. **What is three-valued logic?** SQL conditions are true, false or unknown (anything involving NULL). `NOT unknown` is unknown; `false AND unknown` is false; `true OR unknown` is true.
10. **`UNION` vs `UNION ALL`?** `UNION` removes duplicate rows (an extra sort or hash step); `UNION ALL` keeps everything and is faster. Use `UNION ALL` unless you need de-duplication. (Day 2 covers set operations.)
11. **Why shouldn't you use `SELECT *` in application code?** It returns columns you don't need (more I/O and network), breaks code when columns are added or reordered, and prevents index-only scans.
12. **Why is deep `OFFSET` paging slow, and what's the alternative?** The database still reads and discards all skipped rows. Keyset pagination: `WHERE id > :last_id ORDER BY id LIMIT 20`, which uses an index to jump straight to the page.

The second-highest salary, both ways (Vikram and Sara tie at 180,000):

```sql
SELECT MAX(salary) AS second_highest FROM employees WHERE salary < (SELECT MAX(salary) FROM employees); -- subquery version
SELECT DISTINCT salary AS second_highest FROM employees ORDER BY salary DESC LIMIT 1 OFFSET 1;          -- DISTINCT so ties count once
SELECT MAX(salary) AS no_match FROM employees WHERE salary > 1000000;                                  -- nobody earns that: one row with NULL
```

```text
second_highest
--------------
180000

second_highest
--------------
180000

no_match
--------
NULL
```

## 18. Scenario-based questions
> **In one line:** real tickets rarely say "write a GROUP BY"; they describe a symptom, and you have to recognise which Day 1 rule explains it.
>
> **Picture:** a doctor hearing "my arm hurts when I lift it": the job is to go from the symptom to the cause.

1. **"The dashboard says 7 customers outside Chennai, but we have 8 customers and only 3 in Chennai."** One customer has a NULL city, so `city <> 'Chennai'` is unknown for them and they're dropped. Decide whether "unknown city" counts as outside Chennai; if yes, `WHERE city <> 'Chennai' OR city IS NULL` (or `COALESCE(city, '') <> 'Chennai'`).
2. **"Page 2 of the employee list shows someone who was already on page 1."** `ORDER BY salary` with ties and `LIMIT/OFFSET`: the database is free to order tied rows differently per query. Add the primary key as the last sort column.
3. **"Average order value went up after we added a nullable discount column."** `AVG(discount)` ignores NULLs, so it averages only discounted orders. If NULL means "no discount = 0", use `AVG(COALESCE(discount, 0))`.
4. **"A report shows `null` for revenue on a quiet day and the Java code crashed."** `SUM` over zero rows returns NULL; `Long revenue = (Long) rs.getObject(1)` is null and unboxing it throws `NullPointerException`. Use `COALESCE(SUM(...), 0)` in SQL, and `rs.getLong` + `rs.wasNull()` in JDBC (Day 5).
5. **"The query works on the developer's SQLite but fails on production PostgreSQL with 'must appear in the GROUP BY clause'."** A bare, non-aggregated column in the `SELECT` list. Group by it, aggregate it, or fetch it with a join or window function (Day 2).
6. **"September's revenue misses orders placed on the 30th afternoon."** The column is a timestamp and the filter used `BETWEEN '2025-09-01' AND '2025-09-30'`, which ends at midnight on the 30th. Use a half-open range: `>= '2025-09-01' AND < '2025-10-01'`.
7. **"An endpoint loads every order and filters in Java; it's slow."** Move `WHERE`, `GROUP BY` and `LIMIT` into SQL so the database returns a handful of rows instead of the whole table (section 13.3).
8. **"`SELECT COUNT(DISTINCT city)` says 4, but the city dropdown shows 5 entries."** The dropdown uses `SELECT DISTINCT city`, which keeps NULL as its own row; `COUNT(DISTINCT ...)` skips NULL. Decide whether "unknown" is a choice users should see, then label it (`COALESCE(city, 'unknown')`).
9. **"Prices filtered as `price_cents / 100 > 10` include a ₹10.99 product on MySQL but not on PostgreSQL."** PostgreSQL does integer division (`1099 / 100 = 10`), MySQL's `/` returns `10.99`. Compare in cents (`price_cents > 1000`) so every database agrees.
10. **"The search for customer 'asha' finds her in staging (MySQL) but not in the new PostgreSQL database."** MySQL's default collation is case-insensitive; PostgreSQL compares exactly. Use `LOWER(name) = LOWER(?)` with an expression index (Day 3), or `citext`/`ILIKE` in PostgreSQL.
11. **"A query with `HAVING COUNT(*) > 100` and no `GROUP BY` returns nothing instead of a row saying 37."** Without `GROUP BY` the whole table is one group, and `HAVING` drops that group. If you want the number, select `COUNT(*)` and compare in code.
12. **"After an index was added, the 'latest 5 orders' widget started showing different orders."** The query had `LIMIT 5` with no `ORDER BY`, so the rows came out in whatever order the new plan produced. Add `ORDER BY order_date DESC, id DESC`.
13. **"A colleague's report sorts by `ORDER BY 3`; after a new column was added in the middle, the report is sorted by the wrong field."** Positional `ORDER BY` follows the `SELECT` list. Name the column or alias.

## 19. Practice tasks
> **In one line:** the practice set has 10 problems on the same shop database, from single-table filters to grouped reports with HAVING and CASE, each checked against a Python brute force.
>
> **Picture:** a driving test route: the same roads you practised on, now with an examiner watching.

Work through [day-01-practice-problems.md](day-01-practice-problems.md). Write each query before looking at the solution, run it on the practice database (section 3), and compare your output with the expected output. Then try these extra warm-ups from this note:
1. List products that cost between ₹1,000 and ₹15,000 inclusive, cheapest first.
2. Count customers per city, showing NULL as `'unknown'`, biggest city first.
3. For each month of 2025 that has orders, show the number of paid orders and the number of shipped orders in one row.
4. Find the categories whose average list price is above ₹5,000.
5. Return the 3rd page (page size 3) of products ordered by price, with a stable order.

## 20. Quick revision
> **In one line:** SELECT what, FROM where, WHERE which rows, GROUP BY into piles, HAVING which piles, ORDER BY how, LIMIT how many; and NULL is unknown everywhere except `IS NULL`, `GROUP BY` and `DISTINCT`.
>
> **Picture:** the eight stations of the factory line from section 13, in order, with a big "unknown = rejected" sign at both inspection points.

- **Logical order:** FROM → WHERE → GROUP BY → HAVING → SELECT → DISTINCT → ORDER BY → LIMIT.
- **NULL:** `= NULL` never matches; use `IS NULL`. `<>` drops NULL rows too. `NOT IN (…, NULL)` returns nothing. `COALESCE` replaces NULL.
- **Aggregates:** `COUNT(*)` counts rows; everything else skips NULL. With zero rows: `COUNT` = 0, others = NULL. No `GROUP BY` → exactly one row.
- **GROUP BY:** every selected column is grouped or aggregated; NULLs form one group.
- **HAVING:** filters groups and can use aggregates; plain-column filters go in `WHERE`.
- **ORDER BY:** no order without it; `ASC` default; NULL first in SQLite/MySQL, last in PostgreSQL/Oracle; end with a unique column before paging.
- **CASE:** first matching `WHEN` wins, `ELSE` defaults to NULL; `SUM(CASE WHEN … THEN 1 ELSE 0 END)` counts by category.
- **Portability:** integer division, `LIMIT` vs `FETCH FIRST`, `||` vs `CONCAT`, alias in `WHERE` (SQLite-only), `FILTER`.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** a second pass over Day 1 checked every version number and default against the official manuals, fixed one, and adds the corners and a step-by-step model of how a grouped query really runs.
>
> **Picture:** a mechanic's second inspection after the service: same car, a checklist ticked line by line, and one loose bolt tightened.

**Fixed in this audit:** MySQL rejects bare columns in a grouped `SELECT` since **5.7.5**, when `ONLY_FULL_GROUP_BY` joined the default SQL mode (it said "5.7+"). Everything else in this note matched the manuals (SQLite `NULLS FIRST/LAST` 3.30+, window functions 3.25+).

**More corners:**
- `COUNT(DISTINCT city)` skips NULL, so 8 customers with 4 named cities and one NULL give 4, not 5; `SELECT DISTINCT city` shows the NULL as its own row.
- `ORDER BY 2` sorts by the second selected column. It works everywhere but breaks silently when someone reorders the `SELECT` list; name the column.
- `LIMIT` without `ORDER BY` returns "some" rows; even the same query twice may differ after a vacuum, an index change or a parallel plan.
- `WHERE price_cents / 100 > 10` uses integer division in SQLite, PostgreSQL and SQL Server (`1099 / 100 = 10`), but MySQL's `/` returns a decimal (`10.99`). Use `DIV` in MySQL or compare in cents.
- `HAVING` without `GROUP BY` treats the whole table as one group: `SELECT COUNT(*) FROM orders HAVING COUNT(*) > 100` returns zero rows, not a row with 0.
- String comparison is case-sensitive in SQLite and PostgreSQL by default (`'asha' = 'Asha'` is false) but case-insensitive in MySQL's default collation (`utf8mb4_0900_ai_ci`).

**Internals, run on JDK 21:** the database doesn't run `SELECT` first. This program pushes 8 orders through the logical stages one at a time and prints how many rows survive each one, which is the shape every engine's plan must respect (the optimizer may reorder physical steps, never the meaning).

```java
import java.util.*;                                                             // List, Map, TreeMap
import java.util.stream.*;                                                      // Collectors

public class LogicalOrder {                                                     // simulate FROM, WHERE, GROUP BY, HAVING, SELECT, ORDER BY, LIMIT
    record Order(int id, String city, String status, int cents) {}             // one input row
    public static void main(String[] args) {                                    // entry point
        List<Order> from = List.of(                                             // FROM orders (8 rows)
            new Order(1, "Chennai", "paid", 1200), new Order(2, "Pune", "paid", 800), // rows 1-2
            new Order(3, "Chennai", "cancelled", 500), new Order(4, null, "paid", 300), // rows 3-4
            new Order(5, "Pune", "shipped", 2500), new Order(6, "Chennai", "paid", 700), // rows 5-6
            new Order(7, "Delhi", "paid", 400), new Order(8, "Delhi", "shipped", 100)); // rows 7-8
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Stage | Rule | Rows or groups left |");           // table header
        System.out.println("|---|---|---|");                                   // header separator
        System.out.println("| FROM | all orders | " + from.size() + " |");      // 8 rows enter
        List<Order> where = from.stream().filter(o -> !o.status().equals("cancelled")).toList(); // WHERE status <> 'cancelled'
        System.out.println("| WHERE | status <> 'cancelled' | " + where.size() + " |"); // row filter
        Map<String, List<Order>> groups = new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder())); // GROUP BY city, NULL is one group
        for (Order o : where) groups.computeIfAbsent(o.city(), k -> new ArrayList<>()).add(o); // put each row in its pile
        System.out.println("| GROUP BY | city (NULL is one pile) | " + groups.size() + " groups |"); // piles
        Map<String, Integer> having = new LinkedHashMap<>();                    // city -> SUM(cents) for kept piles
        for (var e : groups.entrySet()) {                                       // HAVING SUM(cents) >= 1000
            int sum = e.getValue().stream().mapToInt(Order::cents).sum();       // aggregate per pile
            if (sum >= 1000) having.put(e.getKey(), sum);                       // keep big piles only
        }
        System.out.println("| HAVING | SUM(cents) >= 1000 | " + having.size() + " groups |"); // group filter
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(having.entrySet()); // SELECT city, SUM(cents) AS total
        sorted.sort(Map.Entry.<String, Integer>comparingByValue().reversed());  // ORDER BY total DESC (alias usable here)
        System.out.println("| SELECT + ORDER BY | total DESC | " + sorted.size() + " rows |"); // projection and sort
        List<Map.Entry<String, Integer>> limited = sorted.subList(0, Math.min(2, sorted.size())); // LIMIT 2
        System.out.println("| LIMIT | 2 | " + limited.size() + " rows |");       // final count
        System.out.println("result: " + limited);                              // the answer
        System.out.println("NULL pile total: " + groups.get(null).stream().mapToInt(Order::cents).sum()); // the NULL group exists, just too small
    }
}
```

```text
== DR1
| Stage | Rule | Rows or groups left |
|---|---|---|
| FROM | all orders | 8 |
| WHERE | status <> 'cancelled' | 7 |
| GROUP BY | city (NULL is one pile) | 4 groups |
| HAVING | SUM(cents) >= 1000 | 2 groups |
| SELECT + ORDER BY | total DESC | 2 rows |
| LIMIT | 2 | 2 rows |
result: [Pune=3300, Chennai=1900]
NULL pile total: 300
```

**Dry run 5: one grouped query, stage by stage** (copied from the output above)

| Stage | Rule | Rows or groups left |
|---|---|---|
| FROM | all orders | 8 |
| WHERE | status <> 'cancelled' | 7 |
| GROUP BY | city (NULL is one pile) | 4 groups |
| HAVING | SUM(cents) >= 1000 | 2 groups |
| SELECT + ORDER BY | total DESC | 2 rows |
| LIMIT | 2 | 2 rows |

Reading it: the cancelled order disappears at `WHERE` (before grouping, so it never affects any sum); the NULL city forms its own pile of 300 and is removed by `HAVING`, not by `WHERE`; the `total` alias exists only from `SELECT` onwards, which is why `ORDER BY total` works and `WHERE total > 0` doesn't (except in SQLite's lenient mode).

**Dry run 6: three-valued logic on `WHERE city <> 'Chennai'`**

| Row's city | `city <> 'Chennai'` | Kept by WHERE? | With `OR city IS NULL` |
|---|---|---|---|
| Pune | TRUE | yes | yes |
| Chennai | FALSE | no | no |
| NULL | UNKNOWN | no | yes |
