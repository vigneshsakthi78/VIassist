# Backend Day 2: Joins and Subqueries (INNER, LEFT, RIGHT, FULL, self joins, EXISTS, NOT IN, correlated subqueries, CTEs, set operations, top-N per group)

**Goal:** combine tables correctly: match orders to customers and products, keep the rows that have no match when the question needs them, avoid double counting, and answer "who has no…", "the latest … per …" and "above their group's average" questions with subqueries, CTEs and a first window function. Every query runs on the same practice shop database as [Day 1](day-01-sql-basics.md) ([shop.sql](shop.sql)), and every result shown was produced by running it with Python's built-in `sqlite3` (SQLite 3.46.1, which supports `RIGHT` and `FULL OUTER JOIN` since 3.39). Section 13 implements the three join algorithms databases use (nested loop, hash, sort-merge) in Python and Java and checks them against SQLite.

---

## 1. Simple explanation
> **In one line:** a join builds result rows by pairing rows from two tables whose values match a condition (usually a foreign key equals a primary key); a subquery is a query used as a value, a list or a table inside another query.
>
> **Picture:** two stacks of index cards, orders and customers. A join is laying each order card next to the customer card with the same customer number. A subquery is asking a colleague a side question ("which customers ordered in December?") and using their answer in your own question.

Day 1 answered questions about one table at a time. Real questions span tables:
- "Revenue per **customer name**" needs `orders`, `order_items` and `customers`.
- "Customers who **never** ordered" needs to find customers **without** a matching order.
- "Each customer's **latest** order" needs, per customer, the order whose date is the maximum.

The data is split across tables on purpose (**normalisation**): a customer's city is stored once in `customers`, not copied onto every order. So it never goes out of sync, and joins put it back together when you read.

```sql
SELECT o.id AS order_id, c.name, o.status       -- columns from both tables
FROM orders AS o                                -- o is a short alias for orders
JOIN customers AS c ON c.id = o.customer_id     -- pair each order with its customer
WHERE o.id <= 4                                 -- first four orders
ORDER BY o.id;                                  -- predictable order
```

```text
order_id  name   status
--------  -----  ---------
1         Asha   paid
2         Ravi   shipped
3         Asha   shipped
4         Meena  cancelled
```

## 2. Key definitions
> **In one line:** a join condition decides which pairs match; inner joins keep only matches, outer joins also keep the unmatched rows of one or both sides (padding the other side with NULLs), and subqueries come as scalars, lists, tables or existence tests.
>
> **Picture:** a school dance: an inner join lists only the couples; a left join lists every student from class A with their partner or "nobody"; a full join lists everyone from both classes.

| Term | Meaning | Shop example |
|---|---|---|
| `INNER JOIN` (`JOIN`) | rows that match on both sides | orders with their customer (guest order 12 disappears) |
| `LEFT [OUTER] JOIN` | every left row; right columns NULL when no match | every customer with their orders (Arun gets NULLs) |
| `RIGHT [OUTER] JOIN` | every right row (a LEFT JOIN with the tables swapped) | every order with its customer, guests included |
| `FULL [OUTER] JOIN` | every row from both sides | customers without orders **and** orders without customers |
| `CROSS JOIN` | every pair (Cartesian product) | 8 customers × 10 products = 80 rows |
| Self join | a table joined to itself under two aliases | employee and their manager |
| Join condition | the `ON` expression | `ON c.id = o.customer_id` |
| Scalar subquery | returns one value | `(SELECT MAX(price_cents) FROM products)` |
| `IN (subquery)` | membership in a one-column result | `id IN (SELECT customer_id FROM orders)` |
| `EXISTS (subquery)` | true if the subquery returns any row | a customer with at least one order |
| Correlated subquery | refers to the outer row, so it's (logically) re-run per row | each product vs **its own** category's average |
| Derived table / CTE | a subquery used as a table: `FROM (…) AS t` or `WITH t AS (…)` | revenue per order, then filter it |
| Semi-join / anti-join | "has a match" / "has no match" (EXISTS / NOT EXISTS) | customers who ordered / never ordered |

**Aliases** (`orders AS o`, or just `orders o`) keep queries short and are required for self joins. When two tables share a column name (`id`), you must qualify it: `o.id`, `c.id`.

## 3. INNER JOIN: only the matches
> **In one line:** `A JOIN B ON condition` returns one row for every pair (a, b) where the condition is true; rows with no partner (or a NULL key) vanish, and a row with several partners appears several times.
>
> **Picture:** a zip that only closes where both teeth line up: any tooth without a partner just isn't part of the closed zip.

**3.1 Two tables.** Orders with customer names:

```sql
SELECT c.name, COUNT(*) AS orders                -- orders per customer name
FROM orders o                                    -- 12 orders
JOIN customers c ON c.id = o.customer_id         -- inner: order 12 (customer_id NULL) has no match
GROUP BY c.id, c.name                            -- group by the key too: two customers may share a name
ORDER BY orders DESC, c.name;                    -- most orders first
```

```text
name     orders
-------  ------
Asha     3
Meena    2
Ravi     2
Divya    1
John     1
Karthik  1
Priya    1
```

The counts add up to 11, not 12: guest order 12 has `customer_id = NULL`, and `NULL = c.id` is never true, so the inner join drops it. Arun (no orders) is missing too: an inner join can only produce rows from matches.

**3.2 Three tables: revenue per customer from non-cancelled orders.** Join `order_items` → `orders` → `customers`, then group:

```sql
SELECT c.name,                                           -- who
       SUM(oi.qty * oi.unit_price_cents) AS revenue_cents -- line totals added up
FROM order_items oi                                      -- start from the lines (18 rows)
JOIN orders o    ON o.id = oi.order_id                   -- each line has exactly one order
JOIN customers c ON c.id = o.customer_id                 -- each order has at most one customer
WHERE o.status <> 'cancelled'                            -- Day 1's missing piece: status lives in orders
GROUP BY c.id, c.name                                    -- one row per customer
ORDER BY revenue_cents DESC, c.name;                     -- biggest spenders first
```

```text
name     revenue_cents
-------  -------------
Meena    6800000
Asha     6038600
Karthik  3000000
John     2900000
Ravi     249300
Divya    219900
Priya    45000
```

Meena's cancelled order 4 (a ₹12,000 desk) is excluded, which Day 1 couldn't do from `order_items` alone. The guest order disappears at the second join (no customer). Joining "down" a chain of many-to-one keys (line → order → customer) never multiplies rows: each line finds at most one order and each order at most one customer.

**3.3 How many rows does a join produce?** For every left row, one output row per matching right row. So:
- joining on a **foreign key to a primary key** (many-to-one) keeps the row count of the "many" side, or fewer with an inner join;
- joining **one-to-many** (customers → orders) repeats each customer once per order;
- joining two "many" sides to the same parent (orders → items **and** orders → payments) **multiplies** them: section 7's fan-out trap.

## 4. LEFT JOIN: keep the rows with no match
> **In one line:** `A LEFT JOIN B ON …` keeps every row of A; when no B row matches, B's columns are NULL, so "customers with zero orders" and "products never sold" become visible.
>
> **Picture:** a class register: every student is listed, and the "parent who came to the meeting" column is blank for those whose parents didn't come.

**4.1 Every customer with their order count, zeros included:**

```sql
SELECT c.name,                                 -- every customer
       COUNT(o.id) AS orders,                  -- counts matched orders only (NULL o.id is skipped)
       COUNT(*) AS rows_after_join             -- WRONG for this question: counts Arun's padded row as 1
FROM customers c                               -- the side we keep in full
LEFT JOIN orders o ON o.customer_id = c.id     -- unmatched customers get o.* = NULL
GROUP BY c.id, c.name                          -- one row per customer
ORDER BY orders DESC, c.name;                  -- busiest first
```

```text
name     orders  rows_after_join
-------  ------  ---------------
Asha     3       3
Meena    2       2
Ravi     2       2
Divya    1       1
John     1       1
Karthik  1       1
Priya    1       1
Arun     0       1
```

**Dry run 1: what LEFT JOIN builds for three customers**

| Left row (customer) | Matching orders | Rows produced | `o.id` values | `COUNT(o.id)` | `COUNT(*)` |
|---|---|---|---|---|---|
| Asha (1) | 1, 3, 11 | 3 | 1, 3, 11 | 3 | 3 |
| Priya (5) | 9 | 1 | 9 | 1 | 1 |
| Arun (8) | none | **1** (padded) | NULL | **0** | **1** |

**Rule:** after a `LEFT JOIN`, count a **right-side column that can't be NULL in a real match** (its primary key), never `COUNT(*)`.

**4.2 Products never sold (an anti-join with LEFT JOIN … IS NULL):**

```sql
SELECT p.id, p.name                            -- products with no order lines
FROM products p                                -- keep all products
LEFT JOIN order_items oi ON oi.product_id = p.id -- try to find a line
WHERE oi.product_id IS NULL                    -- no line was found: only padded rows have NULL here
ORDER BY p.id;                                 -- stable
```

```text
id  name
--  ----
10  Mug
```

Test a column that's **never NULL in a real match** (the join key or the primary key). Testing a nullable column like `oi.qty` would also catch real rows that happen to have NULL there.

**4.3 ⚠️ The WHERE-on-the-right-table trap.** "Every customer, with their **paid** orders counted":

```sql
SELECT c.name, COUNT(o.id) AS paid_orders      -- WRONG: the filter is in WHERE
FROM customers c LEFT JOIN orders o ON o.customer_id = c.id -- keeps everyone...
WHERE o.status = 'paid'                        -- ...then drops rows where status is NULL or not paid
GROUP BY c.id, c.name ORDER BY c.id;           -- customers with no paid order vanish
SELECT c.name, COUNT(o.id) AS paid_orders      -- RIGHT: the filter is part of the match
FROM customers c LEFT JOIN orders o ON o.customer_id = c.id AND o.status = 'paid' -- only paid orders can match
GROUP BY c.id, c.name ORDER BY c.id;           -- everyone stays; non-matches count 0
```

```text
name   paid_orders
-----  -----------
Asha   2
Ravi   1
John   1
Priya  1

name     paid_orders
-------  -----------
Asha     2
Ravi     1
Meena    0
John     1
Priya    1
Karthik  0
Divya    0
Arun     0
```

The first query lost Meena, Karthik, Divya and Arun: `WHERE` runs **after** the join, and for padded rows `o.status` is NULL, so `NULL = 'paid'` is unknown and the row is dropped. That silently turns the LEFT JOIN into an INNER JOIN. **Rule:** conditions on the **optional (right) table** go in `ON`; conditions on the **kept (left) table** go in `WHERE`.

## 5. RIGHT JOIN and FULL OUTER JOIN
> **In one line:** `RIGHT JOIN` keeps every row of the right table (it's a LEFT JOIN written backwards); `FULL OUTER JOIN` keeps unmatched rows from **both** sides, which is how you find mismatches between two sets.
>
> **Picture:** reconciling a bank statement with your own ledger: you want the entries only the bank has **and** the ones only you have.

```sql
SELECT c.name AS customer, o.id AS order_id     -- NULL on whichever side has no partner
FROM customers c                                -- left side
FULL OUTER JOIN orders o ON o.customer_id = c.id -- keep unmatched rows from both sides
WHERE c.id IS NULL OR o.id IS NULL              -- show only the mismatches
ORDER BY customer, order_id;                    -- NULL sorts first in SQLite
```

```text
customer  order_id
--------  --------
NULL      12
Arun      NULL
```

One customer without an order (Arun) and one order without a customer (guest order 12), in one query.
- `RIGHT JOIN` is rarely written in practice: swap the table order and use `LEFT JOIN`, which reads naturally ("keep all of the first table").
- MySQL has no `FULL OUTER JOIN`. Emulate it with `A LEFT JOIN B … UNION ALL` the rows of `B` that have no match in `A` (`B LEFT JOIN A … WHERE A.key IS NULL`). SQLite added `RIGHT` and `FULL` in 3.39 (2022).

## 6. CROSS JOIN and self joins
> **In one line:** a cross join pairs every row with every row (rarely wanted, sometimes useful for building grids); a self join joins a table to itself under two aliases, for hierarchies (employee → manager) and pairs (two customers in the same city).
>
> **Picture:** a self join is a class photo where each student points at their mentor, who is also in the same photo.

**6.1 Employees with their manager's name (a self join, LEFT so the boss stays):**

```sql
SELECT e.name AS employee, e.dept,             -- the employee row
       m.name AS manager                       -- the manager row of the same table
FROM employees e                               -- alias 1: the employee
LEFT JOIN employees m ON m.id = e.manager_id   -- alias 2: the manager; LEFT keeps Lakshmi (no manager)
ORDER BY e.id;                                 -- stable
```

```text
employee  dept         manager
--------  -----------  -------
Lakshmi   Engineering  NULL
Vikram    Engineering  Lakshmi
Sara      Engineering  Lakshmi
Imran     Support      Lakshmi
Nisha     Support      Imran
Gopal     Support      Imran
Tara      Engineering  Vikram
Ben       Sales        Lakshmi
```

**6.2 Pairs of customers in the same city.** `a.id < b.id` keeps each pair once and stops a customer pairing with themselves:

```sql
SELECT a.name AS first, b.name AS second, a.city -- one row per unordered pair
FROM customers a                                 -- first copy
JOIN customers b ON b.city = a.city AND a.id < b.id -- same city; '<' removes self-pairs and mirror pairs
ORDER BY a.city, a.id, b.id;                     -- stable
```

```text
first  second   city
-----  -------  ---------
Ravi   Karthik  Bengaluru
Asha   Meena    Chennai
Asha   Divya    Chennai
Meena  Divya    Chennai
```

With `a.id <> b.id` you'd get every pair twice (Asha–Meena and Meena–Asha); without it, everyone also pairs with themselves. Priya (NULL city) pairs with nobody, because `NULL = NULL` isn't true.

**6.3 CROSS JOIN for a grid.** Every (status, month) combination, so that months with zero orders still appear (Day 1's practice problem 5 couldn't show empty months):

```sql
WITH months(m) AS (VALUES ('2025-08'), ('2025-09'), ('2025-10'), ('2025-11'), ('2025-12')), -- a tiny calendar table
     statuses(s) AS (VALUES ('paid'), ('shipped'), ('cancelled'))                         -- every status
SELECT months.m AS month, statuses.s AS status,              -- one row per grid cell
       COUNT(o.id) AS orders                                 -- 0 when no order matches the cell
FROM months CROSS JOIN statuses                              -- 5 x 3 = 15 cells
LEFT JOIN orders o ON substr(o.order_date, 1, 7) = months.m AND o.status = statuses.s -- fill each cell
WHERE statuses.s = 'cancelled'                               -- show one column of the grid to keep it short
GROUP BY months.m, statuses.s                                -- one row per cell
ORDER BY month;                                              -- chronological
```

```text
month    status     orders
-------  ---------  ------
2025-08  cancelled  0
2025-09  cancelled  1
2025-10  cancelled  0
2025-11  cancelled  0
2025-12  cancelled  0
```

The `WHERE` here filters the **kept** side (`statuses`), so it's safe; the condition on `orders` stays in `ON`.

## 7. ⚠️ The fan-out trap: joins that multiply rows and double-count
> **In one line:** joining a parent to two independent child tables (or aggregating a parent column after joining a child) repeats rows, so `SUM` and `COUNT(*)` come out too big; aggregate each child separately first, or count `DISTINCT` keys.
>
> **Picture:** a party where every guest shakes hands with every waiter: counting handshakes tells you nothing about how many guests came.

**7.1 Counting orders after joining their lines:**

```sql
SELECT c.name,                                   -- per customer
       COUNT(*) AS joined_rows,                  -- one row per order LINE, not per order
       COUNT(DISTINCT o.id) AS orders            -- distinct orders: the real answer
FROM customers c                                 -- customers
JOIN orders o ON o.customer_id = c.id            -- one-to-many
JOIN order_items oi ON oi.order_id = o.id        -- one-to-many again: rows multiply
WHERE c.id IN (1, 2)                             -- Asha and Ravi
GROUP BY c.id, c.name ORDER BY c.id;             -- one row each
```

```text
name  joined_rows  orders
----  -----------  ------
Asha  5            3
Ravi  3            2
```

**7.2 Two child tables at once.** Suppose payments are recorded per order, and order 1 was paid in two instalments. Joining lines **and** payments to orders pairs every line with every payment:

```sql
CREATE TABLE payments (order_id INTEGER, amount_cents INTEGER); -- a second child table of orders
INSERT INTO payments VALUES (1, 3000000), (1, 2599800), (2, 199800); -- order 1 paid in two parts
SELECT o.id,                                                   -- WRONG: lines x payments
       SUM(oi.qty * oi.unit_price_cents) AS items_total,       -- doubled for order 1
       SUM(p.amount_cents) AS paid_total                       -- doubled for order 1
FROM orders o                                                  -- parent
JOIN order_items oi ON oi.order_id = o.id                      -- 2 lines for order 1
JOIN payments p ON p.order_id = o.id                           -- 2 payments for order 1: 2 x 2 = 4 rows
GROUP BY o.id ORDER BY o.id;                                   -- per order
SELECT o.id, i.items_total, pay.paid_total                     -- RIGHT: aggregate each child first
FROM orders o                                                  -- parent
JOIN (SELECT order_id, SUM(qty * unit_price_cents) AS items_total FROM order_items GROUP BY order_id) i ON i.order_id = o.id -- one row per order
JOIN (SELECT order_id, SUM(amount_cents) AS paid_total FROM payments GROUP BY order_id) pay ON pay.order_id = o.id         -- one row per order
ORDER BY o.id;                                                 -- per order
```

```text
id  items_total  paid_total
--  -----------  ----------
1   11199600     11199600
2   199800       399600

id  items_total  paid_total
--  -----------  ----------
1   5599800      5599800
2   199800       199800
```

**Dry run 2: the four rows the wrong query builds for order 1**

| Line (product, qty × price) | Payment | Line total | Payment amount |
|---|---|---|---|
| Laptop, 1 × 5,500,000 | 3,000,000 | 5,500,000 | 3,000,000 |
| Laptop, 1 × 5,500,000 | 2,599,800 | 5,500,000 | 2,599,800 |
| Mouse, 2 × 49,900 | 3,000,000 | 99,800 | 3,000,000 |
| Mouse, 2 × 49,900 | 2,599,800 | 99,800 | 2,599,800 |
| **Sum** | | **11,199,600** (2 × 5,599,800) | **11,199,600** (2 × 5,599,800) |

Each side is inflated by the number of rows on the **other** side: order 1's totals are doubled by its 2 payments and 2 lines, and order 2's single payment is counted twice because order 2 has 2 lines (399,600 instead of 199,800), while its items total happens to be right. A test with one line and one payment per order would never catch this bug. **Rule:** before `SUM`, ask "can this join repeat the row I'm summing?" If yes, pre-aggregate in a derived table or CTE.

## 8. Subqueries: a query inside a query
> **In one line:** a subquery in `( … )` can stand for a single value (scalar), a list (`IN`), a yes/no test (`EXISTS`) or a whole table (`FROM (…) AS t`); `NOT IN` against a list that contains NULL returns nothing, so prefer `NOT EXISTS` for "has no match".
>
> **Picture:** a manager asking an assistant a side question, then using the answer: "find the price of our dearest product" first, then "which products cost more than half of that?".

**8.1 Scalar subquery** (exactly one row and one column; zero rows gives NULL, more than one is an error in PostgreSQL):

```sql
SELECT name, price_cents,                                         -- each product
       ROUND(100.0 * price_cents / (SELECT MAX(price_cents) FROM products), 1) AS pct_of_max -- share of the dearest price
FROM products                                                     -- all products
WHERE price_cents > (SELECT AVG(price_cents) FROM products)       -- above the overall average (949,150)
ORDER BY price_cents DESC;                                        -- dearest first
```

```text
name     price_cents  pct_of_max
-------  -----------  ----------
Laptop   5500000      100.0
Monitor  1500000      27.3
Desk     1200000      21.8
```

**8.2 `IN` and `EXISTS`: customers who ordered in August.**

```sql
SELECT name FROM customers                                        -- IN: membership in a list
WHERE id IN (SELECT customer_id FROM orders WHERE order_date BETWEEN '2025-08-01' AND '2025-08-31') -- the list is (1, 2, 1)
ORDER BY id;                                                      -- stable
SELECT name FROM customers c                                      -- EXISTS: is there at least one matching row?
WHERE EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id AND o.order_date BETWEEN '2025-08-01' AND '2025-08-31') -- correlated: uses c
ORDER BY id;                                                      -- stable
```

```text
name
----
Asha
Ravi

name
----
Asha
Ravi
```

Both are **semi-joins**: each customer appears at most once, however many matching orders they have (a plain `JOIN` would list Asha twice, once for each of her two August orders). `SELECT 1` inside `EXISTS` is a convention: only "is there a row?" matters, not what it contains.

**8.3 ⚠️ `NOT IN` with a NULL in the list.** "Customers who never ordered":

```sql
SELECT name FROM customers WHERE id NOT IN (SELECT customer_id FROM orders); -- WRONG: the list contains NULL (order 12)
SELECT name FROM customers c WHERE NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id); -- RIGHT
SELECT name FROM customers WHERE id NOT IN (SELECT customer_id FROM orders WHERE customer_id IS NOT NULL); -- also right
```

```text
name
----
(no rows)

name
----
Arun

name
----
Arun
```

The first query returns **nothing**, not even Arun. `8 NOT IN (1, 2, 1, …, NULL)` means `8 <> 1 AND 8 <> 2 AND … AND 8 <> NULL`, and the last comparison is unknown, so the whole condition is never true (Day 1, section 6). This bug appears the day the first guest checkout is stored. **Rule:** use `NOT EXISTS` (or `LEFT JOIN … IS NULL`) for anti-joins; use `NOT IN` only on a column that is `NOT NULL`.

## 9. Correlated subqueries: a question asked once per row
> **In one line:** a correlated subquery refers to a column of the outer row, so logically it runs again for every outer row; it answers "compared with **its own** group" questions such as "products dearer than their category's average".
>
> **Picture:** a teacher grading each student against the average of **that student's own class**, not the whole school: for every student, she first looks up their class average.

```sql
SELECT p.name, p.category, p.price_cents              -- each product
FROM products p                                       -- outer query: one product at a time
WHERE p.price_cents > (                               -- compare with...
    SELECT AVG(p2.price_cents)                        -- ...the average price
    FROM products p2                                  -- of the same table under another alias
    WHERE p2.category = p.category                    -- correlated: same category as the outer row
)                                                     -- re-evaluated per outer row (logically)
ORDER BY p.category, p.price_cents DESC;              -- stable
```

```text
name      category     price_cents
--------  -----------  -----------
Laptop    Electronics  5500000
Desk      Furniture    1200000
Notebook  Stationery   9900
```

**Dry run 3: the subquery's value for each outer row**

| Outer product | category | Subquery: AVG of that category | price > avg? |
|---|---|---|---|
| Laptop | Electronics | (5,500,000 + 49,900 + 149,900 + 1,500,000) / 4 = 1,799,950 | yes |
| Monitor | Electronics | 1,799,950 | no (1,500,000) |
| Desk | Furniture | (1,200,000 + 850,000) / 2 = 1,025,000 | yes |
| Notebook | Stationery | (9,900 + 2,000) / 2 = 5,950 | yes |
| Pen | Stationery | 5,950 | no |
| Mug | Kitchen | 29,900 (only itself) | no (equal, not greater) |
| Lamp | NULL | `p2.category = NULL` matches nothing → AVG of nothing = **NULL** | unknown → dropped |

The Lamp shows NULL spreading again: its subquery compares `p2.category = NULL`, finds no rows, returns NULL, and `price > NULL` is unknown.

**Performance:** "runs once per row" is the **logical** meaning. Real planners often rewrite a correlated subquery into a join or cache its result per distinct key (SQLite builds an automatic index; PostgreSQL may turn `EXISTS` into a hash semi-join). Still, a correlated subquery in the `SELECT` list over a big table can be a hidden N+1 problem; check the plan (Day 3).

**The latest order per customer** (a classic correlated subquery):

```sql
SELECT c.name, o.id AS order_id, o.order_date         -- one row per customer's latest order
FROM customers c                                      -- each customer
JOIN orders o ON o.customer_id = c.id                 -- their orders
WHERE o.order_date = (SELECT MAX(o2.order_date)       -- keep the order whose date is the customer's latest
                      FROM orders o2                  -- same table again
                      WHERE o2.customer_id = c.id)    -- correlated on the customer
ORDER BY c.id;                                        -- stable
```

```text
name     order_id  order_date
-------  --------  ----------
Asha     11        2025-12-01
Ravi     7         2025-10-05
Meena    10        2025-11-20
John     5         2025-09-10
Priya    9         2025-11-02
Karthik  6         2025-09-21
Divya    8         2025-10-18
```

If a customer had two orders on their latest date, both would appear. Section 12 shows how to pick exactly one.

## 10. Derived tables and CTEs (WITH), including recursive CTEs
> **In one line:** a derived table (`FROM (SELECT …) AS t`) or a common table expression (`WITH t AS (SELECT …)`) names an intermediate result so you can build a query in readable steps; `WITH RECURSIVE` repeats a step until no new rows appear, which walks hierarchies like the management chain.
>
> **Picture:** cooking with prepared bowls: chop the onions into one bowl (step 1), mix the sauce in another (step 2), then combine them, instead of doing everything in one pan at once.

**10.1 A CTE in steps: customers whose non-cancelled spend is above the average customer's.**

```sql
WITH order_totals AS (                                      -- step 1: one row per order
    SELECT o.id, o.customer_id, SUM(oi.qty * oi.unit_price_cents) AS total -- order value
    FROM orders o JOIN order_items oi ON oi.order_id = o.id  -- lines of each order
    WHERE o.status <> 'cancelled' AND o.customer_id IS NOT NULL -- real, registered orders
    GROUP BY o.id, o.customer_id                             -- one row per order
),                                                          -- end of step 1
customer_spend AS (                                         -- step 2: one row per customer
    SELECT customer_id, SUM(total) AS spend, COUNT(*) AS orders -- built on step 1
    FROM order_totals GROUP BY customer_id                  -- per customer
)                                                           -- end of step 2
SELECT c.name, s.orders, s.spend                            -- step 3: final answer
FROM customer_spend s JOIN customers c ON c.id = s.customer_id -- add names
WHERE s.spend > (SELECT AVG(spend) FROM customer_spend)     -- reuse step 2 a second time
ORDER BY s.spend DESC;                                      -- biggest first
```

```text
name     orders  spend
-------  ------  -------
Meena    1       6800000
Asha     3       6038600
Karthik  1       3000000
John     1       2900000
```

The average customer spend is 19,252,800 / 7 ≈ 2,750,400 cents, so four customers are above it. Without a CTE, `customer_spend` would have to be written out twice. CTEs are named per query and disappear afterwards; whether the database computes a CTE once ("materialises" it) or inlines it like a view depends on the database and version (PostgreSQL 12+ inlines unless you write `AS MATERIALIZED`).

**10.2 `WITH RECURSIVE`: everyone above Tara in the management chain.**

```sql
WITH RECURSIVE chain(id, name, manager_id, depth) AS (       -- columns of the growing result
    SELECT id, name, manager_id, 0 FROM employees WHERE id = 7  -- anchor: start at Tara
    UNION ALL                                                -- then repeatedly add...
    SELECT e.id, e.name, e.manager_id, ch.depth + 1           -- ...the manager of the last row added
    FROM employees e JOIN chain ch ON e.id = ch.manager_id    -- one step up the tree
)                                                            -- stops when a step adds no rows (Lakshmi has no manager)
SELECT depth, name FROM chain ORDER BY depth;                -- Tara, her manager, their manager...
```

```text
depth  name
-----  -------
0      Tara
1      Vikram
2      Lakshmi
```

How it runs: the anchor gives `{Tara}`; step 1 joins Tara's `manager_id` (2) and adds Vikram; step 2 adds Lakshmi; step 3 finds no employee with `id = NULL` and stops. Recursive CTEs also walk category trees, bill-of-materials and graphs (with a depth limit or a visited check, because a cycle in the data would loop forever; PostgreSQL 14+ has a `CYCLE` clause).

## 11. Set operations: UNION, UNION ALL, INTERSECT, EXCEPT
> **In one line:** set operations stack the results of two queries with the same number of compatible columns: `UNION ALL` keeps everything, `UNION` removes duplicates, `INTERSECT` keeps rows in both, `EXCEPT` keeps rows in the first but not the second.
>
> **Picture:** two guest lists: merged (UNION), people on both (INTERSECT), people only on mine (EXCEPT).

```sql
SELECT customer_id FROM orders WHERE status = 'paid'      -- customers with a paid order
INTERSECT                                                 -- ...who also have
SELECT customer_id FROM orders WHERE status = 'shipped'   -- a shipped order
ORDER BY 1;                                               -- ORDER BY applies to the whole result
SELECT id FROM customers                                  -- all customer ids
EXCEPT                                                    -- minus
SELECT customer_id FROM orders;                           -- ids that ordered (NULL in the list is harmless here)
SELECT 'customer' AS kind, name FROM customers WHERE city = 'Mumbai' -- rows of one shape...
UNION ALL                                                 -- ...stacked on
SELECT 'employee', name FROM employees WHERE dept = 'Sales' -- rows of the same shape
ORDER BY kind, name;                                      -- column names come from the first query
```

```text
customer_id
-----------
1
2

id
--
8

kind      name
--------  ----
customer  John
employee  Ben
```

- `EXCEPT` treats NULLs as equal (like `DISTINCT`), so unlike `NOT IN`, the guest order's NULL causes no trouble. Oracle calls it `MINUS`; MySQL supports `INTERSECT` and `EXCEPT` only since 8.0.31.
- `UNION` (without `ALL`) removes duplicates, which costs a sort or a hash; use `UNION ALL` when duplicates are impossible or wanted.
- Columns are matched **by position**, not by name; the result takes its column names from the first query.

## 12. Top-N per group: three ways (and a first window function)
> **In one line:** "the most expensive product per category" or "each customer's latest order" is the greatest-n-per-group problem: join back to a grouped MAX, use a correlated subquery, or number the rows per group with `ROW_NUMBER() OVER (PARTITION BY … ORDER BY …)` and keep row 1.
>
> **Picture:** a sports day podium for each house: line each house's runners up by time, give out numbers 1, 2, 3 within each line, and keep the number 1s.

Two versions below answer "the dearest product in each category"; the third way, a correlated subquery, is the "latest order per customer" query in section 9:

```sql
SELECT p.category, p.name, p.price_cents               -- 1) join back to a grouped MAX
FROM products p                                        -- every product
JOIN (SELECT category, MAX(price_cents) AS top FROM products GROUP BY category) m -- the max per category
  ON m.category = p.category AND p.price_cents = m.top -- NULL category can't match with '='
ORDER BY p.category;                                   -- stable
SELECT p.category, p.name, p.price_cents               -- 2) window function: number rows inside each group
FROM (SELECT p.*, ROW_NUMBER() OVER (PARTITION BY category ORDER BY price_cents DESC, id) AS rn -- 1 = dearest; id breaks ties
      FROM products p) p                               -- derived table, because WHERE can't see window results directly
WHERE rn = 1                                           -- keep the winner of each partition
ORDER BY p.category;                                   -- NULL category forms its own partition
```

```text
category     name      price_cents
-----------  --------  -----------
Electronics  Laptop    5500000
Furniture    Desk      1200000
Kitchen      Mug       29900
Stationery   Notebook  9900

category     name      price_cents
-----------  --------  -----------
NULL         Lamp      199900
Electronics  Laptop    5500000
Furniture    Desk      1200000
Kitchen      Mug       29900
Stationery   Notebook  9900
```

The window version also returns the Lamp's NULL category, because `PARTITION BY` (like `GROUP BY`) treats NULLs as one group, while the join version's `m.category = p.category` can't match NULL to NULL. (`IS NOT DISTINCT FROM`, or SQLite's `IS`, would fix the join.)

How `ROW_NUMBER() OVER (PARTITION BY category ORDER BY price_cents DESC, id)` works:
- **PARTITION BY** splits the rows into groups, like `GROUP BY`, but **keeps every row**.
- **ORDER BY** sorts inside each group.
- **ROW_NUMBER()** numbers the rows 1, 2, 3, … within each group.
- `RANK()` gives tied rows the same number and leaves gaps (1, 1, 3); `DENSE_RANK()` gives ties the same number without gaps (1, 1, 2).

```sql
SELECT name, dept, salary,                                               -- each employee
       ROW_NUMBER() OVER (PARTITION BY dept ORDER BY salary DESC) AS row_num, -- ties broken arbitrarily
       RANK()       OVER (PARTITION BY dept ORDER BY salary DESC) AS rnk,     -- ties share, then a gap
       DENSE_RANK() OVER (PARTITION BY dept ORDER BY salary DESC) AS dense    -- ties share, no gap
FROM employees WHERE dept = 'Engineering'                                -- Vikram and Sara tie
ORDER BY salary DESC, name;                                              -- stable display
```

```text
name     dept         salary  row_num  rnk  dense
-------  -----------  ------  -------  ---  -----
Lakshmi  Engineering  300000  1        1    1
Sara     Engineering  180000  3        2    2
Vikram   Engineering  180000  2        2    2
Tara     Engineering  95000   4        4    3
```

Use `ROW_NUMBER` for "exactly one per group", `RANK`/`DENSE_RANK` for "everyone tied for first". Window functions are supported by PostgreSQL, Oracle, SQL Server, MySQL 8+ and SQLite 3.25+. A later backend day covers them fully (running totals, `LAG`/`LEAD`, frames).

## 13. How it works inside: nested loop, hash and sort-merge joins
> **In one line:** a database joins with one of three algorithms: a **nested loop** (for each left row, look for matches, fast when the inner side has an index), a **hash join** (build a hash table on one side, probe it with the other: O(n + m)), or a **sort-merge join** (sort both sides by the key and walk them together); the planner picks one based on table sizes and indexes.
>
> **Picture:** matching guests to name badges: check every badge for every guest (nested loop); sort the badges into pigeonholes by surname first (hash); or line up both guests and badges alphabetically and walk the two lines together (sort-merge).

**13.1 The three algorithms in Python, checked against SQLite.** Each function computes `SELECT … FROM L JOIN R ON L.k = R.k` (and a LEFT JOIN variant) on lists of `(key, value)` pairs, with NULL keys and duplicate keys, and counts the key comparisons it makes:

```python
import random, sqlite3                                         # random data, reference database

def nested_loop(L, R):                                         # O(n * m) comparisons
    out, cmp = [], 0                                           # result rows, comparison counter
    for lk, lv in L:                                           # every left row...
        for rk, rv in R:                                       # ...against every right row
            cmp += 1                                           # one comparison
            if lk is not None and lk == rk:                    # NULL never equals anything
                out.append((lv, rv))                           # a matching pair
    return out, cmp                                            # rows and work done

def hash_join(L, R, left=False):                               # O(n + m) expected
    table = {}                                                 # build phase: key -> right values
    for rk, rv in R:                                           # one pass over the build side
        if rk is not None:                                     # NULL keys can never match: don't store them
            table.setdefault(rk, []).append(rv)                # duplicates kept in a list
    out, cmp = [], 0                                           # probe phase
    for lk, lv in L:                                           # one pass over the probe side
        cmp += 1                                               # one hash lookup
        matches = table.get(lk, []) if lk is not None else []  # all right rows with this key
        for rv in matches:                                     # one output row per match
            out.append((lv, rv))                               # inner-join row
        if left and not matches:                               # LEFT JOIN: keep the unmatched left row
            out.append((lv, None))                             # pad the right side with NULL
    return out, cmp                                            # rows and work done

def sort_merge(L, R):                                          # O(n log n + m log m) for the sorts, then O(n + m)
    A = sorted((p for p in L if p[0] is not None), key=lambda p: p[0])  # sort the left side by key, dropping NULL keys
    B = sorted((p for p in R if p[0] is not None), key=lambda p: p[0])  # sort the right side by key
    out, i, j, cmp = [], 0, 0, 0                               # two cursors
    while i < len(A) and j < len(B):                           # walk both lists together
        cmp += 1                                               # compare the current keys
        if A[i][0] < B[j][0]: i += 1                           # left key smaller: advance left
        elif A[i][0] > B[j][0]: j += 1                         # right key smaller: advance right
        else:                                                  # equal keys: emit the block of duplicates
            k = A[i][0]; j0 = j                                # remember where the right block starts
            while j < len(B) and B[j][0] == k: j += 1          # find the end of the right block
            while i < len(A) and A[i][0] == k:                 # every left row with this key...
                out += [(A[i][1], B[x][1]) for x in range(j0, j)] # ...pairs with every right row in the block
                i += 1                                         # next left row
    return out, cmp                                            # rows and work done

random.seed(3)                                                 # repeatable
ok = 0                                                         # cases where everything agrees
for case in range(500):                                        # 500 random pairs of tables
    L = [(random.choice([None, 1, 2, 3, 4]), f"l{i}") for i in range(random.randint(0, 12))]  # NULLs and duplicate keys
    R = [(random.choice([None, 2, 3, 3, 5]), f"r{i}") for i in range(random.randint(0, 12))]  # a different key range
    con = sqlite3.connect(":memory:")                          # reference engine
    con.execute("CREATE TABLE l (k, v)"); con.execute("CREATE TABLE r (k, v)")  # two tables
    con.executemany("INSERT INTO l VALUES (?, ?)", L); con.executemany("INSERT INTO r VALUES (?, ?)", R)  # same data
    inner = sorted(con.execute("SELECT l.v, r.v FROM l JOIN r ON l.k = r.k").fetchall())       # SQLite inner join
    outer = sorted(con.execute("SELECT l.v, r.v FROM l LEFT JOIN r ON l.k = r.k").fetchall(), key=str) # SQLite left join
    con.close()                                                # done
    same = sorted(nested_loop(L, R)[0]) == sorted(hash_join(L, R)[0]) == sorted(sort_merge(L, R)[0]) == inner # 3 algorithms = SQLite
    same &= sorted(hash_join(L, R, left=True)[0], key=str) == outer   # LEFT JOIN variant = SQLite
    ok += same                                                 # count agreement
print(f"{ok} of 500 random cases: nested loop == hash == sort-merge == SQLite (inner), hash LEFT == SQLite LEFT")

L = [(i % 1000, i) for i in range(2000)]                       # 2,000 rows, 1,000 distinct keys
R = [(i, -i) for i in range(2000)]                             # 2,000 rows, unique keys
for name, f in [("nested loop", nested_loop), ("hash join", hash_join), ("sort-merge", sort_merge)]: # same join, three ways
    rows, cmp = f(L, R)                                        # run it
    print(f"{name:11s}: {len(rows)} rows, {cmp:,} key comparisons/lookups")  # the work each one did
```

```text
500 of 500 random cases: nested loop == hash == sort-merge == SQLite (inner), hash LEFT == SQLite LEFT
nested loop: 2000 rows, 4,000,000 key comparisons/lookups
hash join  : 2000 rows, 2,000 key comparisons/lookups
sort-merge : 2000 rows, 1,000 key comparisons/lookups
```

The work counts are the point: the nested loop compared 2,000 × 2,000 = 4 million pairs, while the hash join did 2,000 lookups (plus 2,000 inserts to build the table), and the merge made 1,000 key comparisons after sorting (plus a walk through each block of duplicate keys). That's why a nested loop is only used when the inner side is tiny, or when it can **look up** matches through an index instead of scanning (an "index nested loop", which is what SQLite does next). NULL keys never match in any of the three, which is exactly why inner joins drop the guest order.

**13.2 What SQLite actually chose.** `EXPLAIN QUERY PLAN` for a join on a primary key, a LEFT JOIN on a non-indexed foreign key, and an anti-join:

```sql
EXPLAIN QUERY PLAN SELECT o.id, c.name FROM orders o JOIN customers c ON c.id = o.customer_id; -- join on the primary key
EXPLAIN QUERY PLAN SELECT c.name, COUNT(o.id) FROM customers c LEFT JOIN orders o ON o.customer_id = c.id GROUP BY c.id; -- no index on orders.customer_id
EXPLAIN QUERY PLAN SELECT p.name FROM products p WHERE NOT EXISTS (SELECT 1 FROM order_items oi WHERE oi.product_id = p.id); -- anti-join
```

```text
id  parent  notused  detail
--  ------  -------  --------------------------------------------
3   0       0        SCAN o
5   0       0        SEARCH c USING INTEGER PRIMARY KEY (rowid=?)

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------------
7   0       0        SCAN c
11  0       0        BLOOM FILTER ON o (customer_id=?)
20  0       0        SEARCH o USING AUTOMATIC COVERING INDEX (customer_id=?) LEFT-JOIN

id  parent  notused  detail
--  ------  -------  -----------------------------------------------------------
2   0       0        SCAN p
5   0       0        CORRELATED SCALAR SUBQUERY 1
9   5       0        SCAN oi USING COVERING INDEX sqlite_autoindex_order_items_1
```

How to read these plans:
- **Query 1** is an index nested loop. SQLite scans `orders` and, for each order, **searches** `customers` by its integer primary key, a B-tree lookup of O(log n) per row (Day 3 explains B-trees).
- **Query 2** has no index on `orders.customer_id`, so SQLite builds a temporary **automatic index** on it for this query alone. It adds a **Bloom filter** (a compact "definitely not here" test) to skip pointless lookups. SQLite doesn't do hash joins; the automatic index plays the same role. PostgreSQL would typically choose a **Hash Right Join** here.
- **Query 3** runs the `NOT EXISTS` as a **correlated scalar subquery** per product. It scans the `order_items` primary-key index, but `product_id` is the **second** column of that key `(order_id, product_id)`, so the index can't jump to a product. An index on `order_items(product_id)` would turn the scan into a search; Day 3 adds exactly that.
- The numbers in the first columns are internal ids that change between versions.

**13.3 A hash join in Java.** The LEFT JOIN of section 4.1 (every customer with their order count) done by hand, the way a database's hash join does it:

```java
import java.util.*;                                              // HashMap, List, ArrayList

public class HashJoinDemo {                                      // customers LEFT JOIN orders, then COUNT(o.id)
    record Customer(int id, String name) {}                      // left table row
    record Order(int id, Integer customerId) {}                  // right table row; Integer because it can be NULL

    public static void main(String[] args) {                     // entry point
        List<Customer> customers = List.of(new Customer(1, "Asha"), new Customer(2, "Ravi"), new Customer(3, "Meena"), // left side
            new Customer(4, "John"), new Customer(5, "Priya"), new Customer(6, "Karthik"), new Customer(7, "Divya"), new Customer(8, "Arun")); // 8 rows
        int[][] raw = {{1, 1}, {2, 2}, {3, 1}, {4, 3}, {5, 4}, {6, 6}, {7, 2}, {8, 7}, {9, 5}, {10, 3}, {11, 1}}; // order id, customer id
        List<Order> orders = new ArrayList<>();                  // right side
        for (int[] r : raw) orders.add(new Order(r[0], r[1]));   // 11 registered orders
        orders.add(new Order(12, null));                         // the guest order: NULL key

        Map<Integer, List<Order>> build = new HashMap<>();       // build phase: hash the right side by join key
        for (Order o : orders) {                                 // one pass over orders
            if (o.customerId() == null) continue;                // a NULL key can never match: skip it
            build.computeIfAbsent(o.customerId(), k -> new ArrayList<>()).add(o); // duplicates go in a list
        }
        for (Customer c : customers) {                           // probe phase: one pass over the kept side
            List<Order> matches = build.getOrDefault(c.id(), List.of()); // O(1) expected lookup
            int count = matches.size();                          // COUNT(o.id): 0 when there's no match
            System.out.println(c.name() + "  " + count);         // LEFT JOIN keeps unmatched customers (count 0)
        }
    }
}
```

```text
Asha  3
Ravi  2
Meena  2
John  1
Priya  1
Karthik  1
Divya  1
Arun  0
```

The same numbers as section 4.1 (in customer-id order). The `continue` on a null key is the Java version of "NULL never equals anything". Without it, `HashMap` would happily store a `null` key and match it, a subtle difference from SQL.

**13.4 Timing a join at a realistic size.** One million orders joined to 50,000 customers and grouped, with and without an index on the foreign key:

```python
import random, sqlite3, time                                    # data, database, timer

random.seed(2)                                                  # repeatable
con = sqlite3.connect(":memory:")                               # in-memory database
con.execute("CREATE TABLE customers (id INTEGER PRIMARY KEY, city TEXT)")  # 50k customers
con.execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER, total INTEGER)")  # 1M orders
cities = ["Chennai", "Bengaluru", "Mumbai", "Delhi", None]       # includes NULL cities
con.executemany("INSERT INTO customers VALUES (?, ?)", ((i, random.choice(cities)) for i in range(1, 50_001)))  # load customers
con.executemany("INSERT INTO orders VALUES (?, ?, ?)", ((i, random.randint(1, 50_000), random.randint(100, 10_000)) for i in range(1_000_000)))  # load orders
q = """SELECT c.city, COUNT(*) AS orders, SUM(o.total) AS revenue
       FROM orders o JOIN customers c ON c.id = o.customer_id
       GROUP BY c.city ORDER BY revenue DESC"""                 # join + group at scale
t0 = time.perf_counter(); rows = con.execute(q).fetchall(); t_pk = time.perf_counter() - t0   # join via customers' primary key
print("cities:", len(rows), "| orders joined:", sum(r[1] for r in rows))  # every order has a customer here
q2 = """SELECT c.id, COUNT(o.id) FROM customers c LEFT JOIN orders o ON o.customer_id = c.id
        WHERE c.id <= 1000 GROUP BY c.id"""                    # probe orders by customer_id for 1,000 customers
t0 = time.perf_counter(); a = con.execute(q2).fetchall(); t_auto = time.perf_counter() - t0   # no index: SQLite builds an automatic one
con.execute("CREATE INDEX idx_orders_customer ON orders(customer_id)")   # a real index (Day 3)
t0 = time.perf_counter(); b = con.execute(q2).fetchall(); t_idx = time.perf_counter() - t0    # now each probe is a B-tree search
print("same answer with and without the index:", a == b, "| customers:", len(b))  # correctness first
print("index made the LEFT JOIN at least 5x faster:", t_auto > 5 * t_idx)  # automatic index costs a full build every time
print("primary-key join of 1M rows under 5 s:", t_pk < 5)       # timings vary, so print pass/fail
```

```text
cities: 5 | orders joined: 1000000
same answer with and without the index: True | customers: 1000
index made the LEFT JOIN at least 5x faster: True
primary-key join of 1M rows under 5 s: True
```

Over three separate timed runs on this box: the 1M-row join and group took about 0.6 s. The LEFT JOIN probe for 1,000 customers took about 1.4 s without an index, because SQLite builds an automatic index over all 1M orders on every run, and about 0.002 s with a real index, roughly 700 times faster. That's the motivation for Day 3.

## 14. Dialect differences for joins and subqueries
> **In one line:** the `JOIN … ON` syntax is standard everywhere; the differences are FULL JOIN support, `EXCEPT` vs `MINUS`, old comma-and-`(+)` joins, `USING`/`NATURAL`, NULL-safe equality and `LATERAL`.
>
> **Picture:** the same road rules in different states, with a few local signs you need to recognise.

| Feature | SQLite 3.46 | PostgreSQL | MySQL 8 | Oracle |
|---|---|---|---|---|
| `FULL OUTER JOIN` | yes (3.39+) | yes | **no** (emulate with UNION ALL) | yes |
| `RIGHT JOIN` | yes (3.39+) | yes | yes | yes |
| Set difference | `EXCEPT` | `EXCEPT` | `EXCEPT` (8.0.31+) | `MINUS` (`EXCEPT` in 21c+) |
| NULL-safe equality | `a IS b` | `a IS NOT DISTINCT FROM b` | `a <=> b` | `DECODE(a, b, 1, 0) = 1` |
| Old outer-join syntax | — | — | — | `WHERE a.id = b.id(+)` (avoid) |
| `LATERAL` (per-row subquery in FROM) | no | yes | yes (8.0.14+) | yes (`CROSS APPLY` too) |
| Window functions | yes (3.25+) | yes | yes (8.0+) | yes |
| Recursive CTE | `WITH RECURSIVE` | `WITH RECURSIVE` | `WITH RECURSIVE` (8.0+) | `WITH` (no keyword) or `CONNECT BY` |

Two shortcuts to know (and mostly avoid):
- `JOIN … USING (col)` joins on equally named columns and shows the column once.
- `NATURAL JOIN` joins on **every** column with the same name, so a later `created_at` column in both tables silently changes the join. Always prefer explicit `ON`.

The old comma join `FROM orders o, customers c WHERE c.id = o.customer_id` is an inner join written the 1980s way. It still works everywhere, but forgetting the `WHERE` produces a full cross join, so use explicit `JOIN … ON`.

## 15. Common mistakes
> **In one line:** join bugs are almost always lost rows (an inner join or a WHERE that should have been in ON) or extra rows (fan-out), and subquery bugs are almost always NULL inside `NOT IN`.
>
> **Picture:** a ledger that either misses customers or counts some twice: both look plausible until you check a total.

1. **Inner join when the question says "all customers".** Customers without orders vanish; use `LEFT JOIN`.
2. **Filtering the optional table in `WHERE`.** It turns a LEFT JOIN into an inner join; move the condition into `ON`.
3. **`COUNT(*)` after a LEFT JOIN.** Counts the padded row as 1; count the right table's key.
4. **Fan-out double counting.** Two one-to-many joins (or summing a parent column after joining children) inflate `SUM`/`COUNT`; pre-aggregate each child, or use `COUNT(DISTINCT key)` for counts.
5. **`NOT IN (subquery)` where the subquery can return NULL.** Returns nothing; use `NOT EXISTS`.
6. **Testing a nullable column for "no match"** (`WHERE oi.qty IS NULL`). Test the join key or primary key of the right table.
7. **Joining on the wrong column**, such as `ON o.id = c.id` instead of `ON o.customer_id = c.id`. It runs and returns nonsense; read every `ON` as "foreign key = primary key".
8. **Grouping by name instead of id.** Two customers called "Ravi" merge into one; group by the key (and the name, for display).
9. **A scalar subquery that can return several rows.** It's an error in PostgreSQL ("more than one row returned by a subquery used as an expression"), and SQLite quietly takes the first row.
10. **Using a correlated subquery in `SELECT` over a big table** without checking the plan: N separate lookups.
11. **Self join with `<>` instead of `<`.** Every pair appears twice.
12. **`UNION` when `UNION ALL` is meant.** Silently removes legitimate duplicate rows (two identical payments) and costs a sort.

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** for every join, ask: which rows have no partner, which have several, and which keys are NULL?
>
> **Picture:** checking a zip before you pull it: are both sides there, are any teeth missing, and are any doubled up?

- [ ] **Unmatched left rows:** should customers or products without matches appear? Then use `LEFT JOIN`, with right-side conditions in `ON`.
- [ ] **Unmatched right rows:** orders without a customer (guest checkouts)? Then you need `RIGHT`/`FULL` or a separate query.
- [ ] **NULL join keys:** they never match with `=`. Is that what the question wants?
- [ ] **Multiplicity:** is each join many-to-one (safe), or one-to-many (rows repeat)? Is there more than one one-to-many join in the same query (fan-out)?
- [ ] **Counts after joins:** `COUNT(*)`, `COUNT(right.key)` or `COUNT(DISTINCT key)`?
- [ ] **Anti-joins:** `NOT EXISTS` or `LEFT JOIN … IS NULL` on the key, never `NOT IN` on a nullable column.
- [ ] **Ties in "latest/top per group":** `ROW_NUMBER` for exactly one row, `RANK` or the MAX join for all ties.
- [ ] **Duplicate names:** group by keys, not by display names.
- [ ] **Empty tables:** an inner join with an empty side returns nothing; a LEFT JOIN keeps the left side.
- [ ] **Plan check:** are the join columns indexed (Day 3)? Is a correlated subquery doing a lookup per row?

## 17. Interview questions with answers
> **In one line:** the questions every SQL round asks about joins and subqueries, with two-to-three-sentence answers and the query when one helps.
>
> **Picture:** flashcards on the train: the question side first, then say the answer out loud before you flip.

1. **INNER vs LEFT vs FULL OUTER JOIN?** Inner keeps only matching pairs; LEFT keeps every left row (NULLs when unmatched); FULL keeps unmatched rows from both sides. RIGHT is LEFT with the tables swapped.
2. **How do you find customers with no orders?** `NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id)`, or `LEFT JOIN orders o … WHERE o.id IS NULL`. Avoid `NOT IN` unless the subquery column is `NOT NULL`.
3. **Why can `NOT IN` return no rows?** If the subquery returns a NULL, `x NOT IN (…, NULL)` is never true, because the comparison with NULL is unknown.
4. **`IN` vs `EXISTS`?** Both are semi-joins and usually get the same plan in modern databases. `EXISTS` stops at the first match and handles NULLs predictably; their negations differ (`NOT IN` vs `NOT EXISTS`) because of NULL.
5. **What is a correlated subquery?** A subquery that references the outer row, so it's logically evaluated per outer row (for example, comparing a product with its own category's average). Planners often rewrite it as a join.
6. **Why does a LEFT JOIN sometimes behave like an INNER JOIN?** A `WHERE` condition on the right table removes the padded NULL rows; put that condition in `ON`.
7. **What is the fan-out problem?** Joining a parent to two child tables multiplies the rows (lines × payments), so sums double. Aggregate each child in a subquery or CTE first.
8. **How do you get the top row per group?** Use `ROW_NUMBER() OVER (PARTITION BY g ORDER BY x DESC)` and keep row 1; or join to `SELECT g, MAX(x) … GROUP BY g`; or use a correlated `MAX` subquery. The last two return all ties.
9. **`UNION` vs `UNION ALL`?** `UNION` removes duplicates (with an extra sort or hash); `UNION ALL` keeps every row and is faster.
10. **What join algorithms do databases use?** Nested loop (with an index lookup on the inner side), hash join (build a hash table on the smaller side, probe with the other) and sort-merge join (sort both sides, then merge). The planner picks one based on sizes, indexes and sort order.
11. **CTE vs subquery vs temporary table?** A CTE names a subquery for one statement (readable, reusable within the query, and recursive when needed). A temporary table persists for the session and can be indexed.
12. **How do you write a self join for employee–manager?** `FROM employees e LEFT JOIN employees m ON m.id = e.manager_id`; use LEFT so the top boss (NULL manager) stays.

The anti-join from question 2 and the top-per-group from question 8, side by side:

```sql
SELECT c.name FROM customers c LEFT JOIN orders o ON o.customer_id = c.id WHERE o.id IS NULL; -- Q2 via LEFT JOIN ... IS NULL
SELECT dept, name, salary FROM (                                             -- Q8: highest paid per department
    SELECT e.*, ROW_NUMBER() OVER (PARTITION BY dept ORDER BY salary DESC, id) AS rn FROM employees e -- number within dept
) WHERE rn = 1 ORDER BY dept;                                                -- keep the first of each department
```

```text
name
----
Arun

dept         name     salary
-----------  -------  ------
Engineering  Lakshmi  300000
Sales        Ben      110000
Support      Imran    120000
```

## 18. Scenario-based questions
> **In one line:** production symptoms that trace back to a join or subquery rule from this note.
>
> **Picture:** a mechanic hearing a rattle and knowing which bolt to check first.

1. **"The customer report lost all customers who haven't ordered this month after we added a month filter."** The filter `WHERE o.order_date >= …` is on the LEFT-joined table and removed the padded rows; move it into `ON`.
2. **"Revenue on the finance dashboard doubled for some orders after payments were added to the query."** Fan-out: order lines × payments. Pre-aggregate lines and payments per order in two subqueries, then join them.
3. **"The 'inactive customers' email list was empty the day we launched guest checkout."** `WHERE id NOT IN (SELECT customer_id FROM orders)` and guest orders have NULL `customer_id`. Switch to `NOT EXISTS`.
4. **"The 'latest order per customer' API sometimes returns two orders."** Two orders share the customer's latest date (the `MAX` approach returns ties). Use `ROW_NUMBER()` with a tie-breaker (`ORDER BY order_date DESC, id DESC`).
5. **"An endpoint got slow as the orders table grew; the plan shows a correlated subquery executed per row."** Rewrite it as a join to a grouped derived table, or add an index on the correlated column so each lookup is a B-tree search (Day 3).
6. **"Two different customers named Ravi show up as one line with combined revenue."** The report grouped by name; group by `customer_id` (and the name, for display).
7. **"The MySQL migration failed on `FULL OUTER JOIN`."** MySQL doesn't support it; rewrite as `LEFT JOIN … UNION ALL` the unmatched rows of a `RIGHT JOIN` (or of a swapped LEFT JOIN with `IS NULL`).
8. **"Revenue per order doubled after we joined the payments table into the items report."** Fan-out: each item row is repeated for each payment row. Aggregate items and payments in separate subqueries (or CTEs) keyed by order, then join the totals.
9. **"The 'customers with no orders' report counts 1 order for everyone."** It used `COUNT(*)` after a `LEFT JOIN`; the NULL-extended row counts as one. Use `COUNT(o.id)`.
10. **"Moving a filter from `ON` to `WHERE` made inactive customers vanish from a LEFT JOIN report."** A `WHERE` condition on the right table rejects the NULL rows. Keep right-table filters in the `ON` clause.
11. **"The query works on PostgreSQL but MySQL says `FULL OUTER JOIN` is a syntax error."** MySQL has no full outer join. Emulate it with `LEFT JOIN` `UNION` `RIGHT JOIN` (or `UNION ALL` plus an anti-join to avoid dropping real duplicates).
12. **"A report with a scalar subquery in the SELECT list takes 40 seconds for 50,000 rows."** The subquery runs per outer row. Rewrite it as a join to a grouped subquery, or a window function, so the database aggregates once.
13. **"A hash join started spilling to disk after the customer table grew."** The build side no longer fits in `work_mem`; `EXPLAIN (ANALYZE)` shows multiple batches. Filter earlier, select fewer columns, or raise `work_mem` for that session only.

## 19. Practice tasks
> **In one line:** the practice set has 10 problems on the shop database, from a two-table join to anti-joins, fan-out-safe totals, top-N per group and a recursive org chart, each checked against a Python brute force.
>
> **Picture:** a jigsaw that only makes sense when the pieces from different boxes are joined correctly.

Work through [day-02-practice-problems.md](day-02-practice-problems.md). Extra warm-ups from this note:
1. List every product with the number of distinct customers who bought it (0 for never sold), most popular first.
2. For each city, the customer who spent the most (non-cancelled orders), using `ROW_NUMBER`.
3. Find orders whose items total differs from what the list prices would give (the discounted orders), with the discount in cents.
4. Show each employee with the number of people who report to them directly (0 included).
5. Rewrite the MySQL-compatible version of the FULL OUTER JOIN in section 5 and check that it returns the same two rows.

## 20. Quick revision
> **In one line:** INNER keeps matches, LEFT keeps the left side, FULL keeps both; right-side filters go in ON; count the right key; beware fan-out; anti-join with NOT EXISTS; top-N per group with ROW_NUMBER.
>
> **Picture:** two stacks of cards being paired on a table, with an empty card placed wherever a partner is missing.

- **INNER JOIN:** matching pairs only; NULL keys never match; one row per match (so rows can repeat).
- **LEFT JOIN:** all left rows; unmatched right columns are NULL; conditions on the right table go in `ON`; count `right.key`, not `*`.
- **FULL / RIGHT:** FULL finds mismatches in both directions; MySQL lacks FULL.
- **Self join:** two aliases; `a.id < b.id` for unordered pairs; LEFT for hierarchies.
- **Fan-out:** two one-to-many joins multiply rows; pre-aggregate children or use `COUNT(DISTINCT)`.
- **Subqueries:** scalar (one value), `IN` (list), `EXISTS` (yes/no), derived table (`FROM (…) t`); correlated = per outer row.
- **NOT IN + NULL = no rows.** Use `NOT EXISTS`.
- **CTE:** `WITH a AS (…), b AS (…) SELECT …`; `WITH RECURSIVE` walks trees.
- **Set ops:** `UNION ALL` keeps duplicates, `UNION`/`INTERSECT`/`EXCEPT` treat NULLs as equal.
- **Top-N per group:** `ROW_NUMBER() OVER (PARTITION BY g ORDER BY x DESC, id)`, keep `rn = 1`; `RANK`/`DENSE_RANK` for ties.
- **Inside:** nested loop (with an index), hash join O(n + m), sort-merge; check with `EXPLAIN`.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit found no wrong claims in Day 2; it adds the join corners that bite in production and shows the three join algorithms a database picks between.
>
> **Picture:** three ways to match guests to their tables at a wedding: walk the whole hall for every guest, make a seating card index first, or line both lists up alphabetically and walk them together.

**More corners:**
- **Fan-out before aggregation:** joining `orders` to `order_items` and to `payments` in one query multiplies rows (2 items × 2 payments = 4 rows per order), so `SUM(amount)` doubles. Aggregate each child in a subquery first, then join.
- **`LEFT JOIN ... WHERE right.col = x`** throws away the NULL-extended rows and silently becomes an inner join; put the condition in `ON`.
- **`COUNT(*)` after a `LEFT JOIN`** counts the NULL-extended row as 1; count a right-side column (`COUNT(o.id)`) to get 0 for customers without orders.
- **`NOT IN (subquery)`** returns no rows if the subquery yields a single NULL; `NOT EXISTS` doesn't have this trap.
- **`JOIN ... USING (id)`** merges the two `id` columns into one (no table prefix allowed in standard SQL); `ON a.id = b.id` keeps both.
- **`FULL OUTER JOIN`** exists in PostgreSQL, SQL Server, Oracle and SQLite 3.39+, but not in MySQL (emulate with `LEFT JOIN ... UNION ... RIGHT JOIN`).
- **A correlated subquery** may run once per outer row in the naive plan; modern optimizers often rewrite `EXISTS`/`IN` into a semi-join, but scalar subqueries in the `SELECT` list frequently stay per-row.

**Internals, run on JDK 21:** the same equi-join done three ways. The program counts how much work each algorithm does, which is what the planner estimates when it picks one (`EXPLAIN` shows `Nested Loop`, `Hash Join` or `Merge Join` in PostgreSQL).

```java
import java.util.*;                                                             // List, Map, HashMap, ArrayList

public class JoinAlgorithms {                                                   // nested loop, hash join, merge join on the same data
    record Customer(int id, String name) {}                                     // left table row
    record Order(int id, int customerId) {}                                     // right table row
    public static void main(String[] args) {                                    // entry point
        List<Customer> cs = List.of(new Customer(1, "Asha"), new Customer(2, "Ravi"), new Customer(3, "Meena")); // 3 customers
        List<Order> os = List.of(new Order(10, 2), new Order(11, 1), new Order(12, 2), new Order(13, 9)); // 4 orders, one with no customer
        int cmp = 0, nl = 0;                                                    // comparisons and matches for the nested loop
        for (Customer c : cs) for (Order o : os) { cmp++; if (c.id() == o.customerId()) nl++; } // every pair is compared
        System.out.println("nested loop: " + cmp + " comparisons, " + nl + " matches"); // 3 x 4 = 12
        Map<Integer, List<Customer>> build = new HashMap<>();                   // hash join: build on the smaller input
        for (Customer c : cs) build.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(c); // one pass over customers
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Probe order | customer_id | Bucket found | Output row |"); // table header
        System.out.println("|---|---|---|---|");                               // header separator
        int hj = 0;                                                             // matches for the hash join
        for (Order o : os) {                                                    // probe with each order
            List<Customer> hit = build.getOrDefault(o.customerId(), List.of()); // one hash lookup
            String out = hit.isEmpty() ? "none (inner join drops it)" : hit.get(0).name() + " + order " + o.id(); // what the join emits
            System.out.println("| " + o.id() + " | " + o.customerId() + " | " + (hit.isEmpty() ? "no" : "yes") + " | " + out + " |"); // one table row
            hj += hit.size();                                                   // count matches
        }
        System.out.println("hash join: " + cs.size() + " inserts + " + os.size() + " probes, " + hj + " matches"); // 3 + 4 operations
        List<Order> sorted = new ArrayList<>(os);                               // merge join needs both inputs sorted on the key
        sorted.sort(Comparator.comparingInt(Order::customerId));                // customers are already sorted by id
        int i = 0, j = 0, steps = 0, mj = 0;                                    // two cursors
        while (i < cs.size() && j < sorted.size()) {                            // walk both lists once
            steps++;                                                            // one comparison per step
            int a = cs.get(i).id(), b = sorted.get(j).customerId();             // current keys
            if (a < b) i++;                                                     // left is behind: advance left
            else if (a > b) j++;                                                // right is behind: advance right
            else { mj++; j++; }                                                 // equal: emit, advance right (left may match again)
        }
        System.out.println("merge join: " + steps + " steps after sorting, " + mj + " matches"); // linear walk
    }
}
```

```text
nested loop: 12 comparisons, 3 matches
== DR1
| Probe order | customer_id | Bucket found | Output row |
|---|---|---|---|
| 10 | 2 | yes | Ravi + order 10 |
| 11 | 1 | yes | Asha + order 11 |
| 12 | 2 | yes | Ravi + order 12 |
| 13 | 9 | no | none (inner join drops it) |
hash join: 3 inserts + 4 probes, 3 matches
merge join: 6 steps after sorting, 3 matches
```

**Dry run 4: the hash join's probe phase** (copied from the output above)

| Probe order | customer_id | Bucket found | Output row |
|---|---|---|---|
| 10 | 2 | yes | Ravi + order 10 |
| 11 | 1 | yes | Asha + order 11 |
| 12 | 2 | yes | Ravi + order 12 |
| 13 | 9 | no | none (inner join drops it) |

Reading it: all three algorithms find the same 3 matches; they differ in cost. Nested loop is `n × m` but wins when the inner side has an index (each "comparison" becomes an index lookup). Hash join is `n + m` but needs memory for the build side (PostgreSQL's `work_mem`, 4 MB by default, spills to disk beyond that). Merge join is linear once both sides are sorted, so it shines when an index already delivers sorted rows. Order 13 has no customer: an inner join drops it, a `RIGHT JOIN` would keep it with NULLs.

**Dry run 5: fan-out doubling a sum**

| orders.id | order_items row | payments row | Joined rows | `SUM(payments.amount)` |
|---|---|---|---|---|
| 1 | pen, book | ₹300 + ₹200 | 2 × 2 = 4 | 1000 (true total 500) |
| 1, fixed | pre-aggregated: 2 items | pre-aggregated: ₹500 | 1 | 500 |
