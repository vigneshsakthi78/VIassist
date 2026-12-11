# Backend Weak Spots: Easily Confused Concepts

**What this is:** the database and backend traps that catch beginners *and* interview candidates. Each item has a one-line rule, a picture to remember it by, and a tiny example that runs on the practice database ([shop.sql](../shop.sql)); the output under each example was produced by running it. Items marked ⚠️ are mistakes that show up most in real code reviews.

---

## 1. ⚠️ `= NULL` vs `IS NULL`
> **In one line:** `col = NULL` is never true (it's unknown), never an error, and silently matches nothing; only `IS NULL` / `IS NOT NULL` test for NULL.
>
> **Picture:** asking "is the sealed envelope's amount equal to an unknown amount?": nobody can say yes.

```sql
SELECT COUNT(*) AS eq_null FROM customers WHERE city = NULL;   -- 0: wrong test
SELECT COUNT(*) AS is_null FROM customers WHERE city IS NULL;  -- 1: right test
```

```text
eq_null
-------
0

is_null
-------
1
```

## 2. ⚠️ `<>` also drops the NULL rows
> **In one line:** `WHERE city <> 'Chennai'` keeps only rows where the city is known **and** different; NULL cities fail both `=` and `<>`, so the two counts don't add up to the total.
>
> **Picture:** a survey asking "Chennai: yes or no?": the people who left the box blank are in neither pile.

```sql
SELECT (SELECT COUNT(*) FROM customers WHERE city = 'Chennai') AS eq,   -- 3
       (SELECT COUNT(*) FROM customers WHERE city <> 'Chennai') AS ne,  -- 4, not 5
       (SELECT COUNT(*) FROM customers) AS total;                       -- 8
```

```text
eq  ne  total
--  --  -----
3   4   8
```

## 3. `COUNT(*)` vs `COUNT(col)`
> **In one line:** `COUNT(*)` counts rows; `COUNT(col)` counts rows where `col` is not NULL (like every other aggregate, it skips NULLs).
>
> **Picture:** counting chairs in a room vs counting chairs with someone sitting on them.

```sql
SELECT COUNT(*) AS all_rows, COUNT(category) AS with_category FROM products; -- 10 vs 9 (the Lamp)
```

```text
all_rows  with_category
--------  -------------
10        9
```

## 4. `WHERE` vs `HAVING`
> **In one line:** `WHERE` filters rows before grouping and can't see aggregates; `HAVING` filters groups after aggregation.
>
> **Picture:** `WHERE` picks who may run the race; `HAVING` picks which teams get a trophy once the points are added up.

```sql
SELECT customer_id, COUNT(*) AS n FROM orders         -- orders per customer
WHERE status <> 'cancelled' AND customer_id IS NOT NULL -- rows first
GROUP BY customer_id HAVING COUNT(*) >= 2             -- then groups
ORDER BY customer_id;                                 -- stable output
```

```text
customer_id  n
-----------  -
1            3
2            2
```

## 5. `SUM` of nothing is NULL, not 0
> **In one line:** with zero matching rows, `COUNT` gives 0 but `SUM`, `AVG`, `MIN` and `MAX` give NULL; wrap them in `COALESCE(…, 0)` before Java reads them.
>
> **Picture:** an empty till at the end of a closed day: the count of receipts is 0, but "the total of no receipts" is a blank, not ₹0.

```sql
SELECT COUNT(*) AS n, SUM(qty) AS raw_sum, COALESCE(SUM(qty), 0) AS safe_sum -- zero rows match
FROM order_items WHERE order_id = 999;                                       -- no such order
```

```text
n  raw_sum  safe_sum
-  -------  --------
0  NULL     0
```

## 6. ⚠️ Paging without a unique tie-breaker
> **In one line:** `ORDER BY salary DESC LIMIT 2 OFFSET 2` on tied salaries may show the same person on two pages; always end `ORDER BY` with a unique column such as the primary key.
>
> **Picture:** a stack of exam papers with equal marks shuffled each time you pick it up: page 2 depends on the shuffle.

```sql
SELECT id, name, salary FROM employees ORDER BY salary DESC, id LIMIT 2 OFFSET 1; -- Vikram (2) and Sara (3) tie; id fixes the order
```

```text
id  name    salary
--  ------  ------
2   Vikram  180000
3   Sara    180000
```

## 7. ⚠️ A WHERE on the LEFT-joined table turns it into an INNER JOIN
> **In one line:** after `LEFT JOIN orders o`, a `WHERE o.status = 'paid'` removes every padded (NULL) row, so customers without paid orders vanish; put conditions on the optional table in `ON`.
>
> **Picture:** inviting every student to the photo, then telling everyone not holding a trophy to leave: the "everyone" part is gone.

```sql
SELECT COUNT(DISTINCT c.id) AS customers_where FROM customers c LEFT JOIN orders o ON o.customer_id = c.id WHERE o.status = 'paid'; -- 4: the rest vanished
SELECT COUNT(DISTINCT c.id) AS customers_on FROM customers c LEFT JOIN orders o ON o.customer_id = c.id AND o.status = 'paid'; -- 8: everyone kept
```

```text
customers_where
---------------
4

customers_on
------------
8
```

## 8. ⚠️ `NOT IN` with a NULL in the subquery returns nothing
> **In one line:** `x NOT IN (…, NULL)` is never true, so "customers who never ordered" returns no rows as soon as one order has a NULL `customer_id`; use `NOT EXISTS`.
>
> **Picture:** a blacklist with one smudged, unreadable name: nobody can be cleared as "definitely not on the list".

```sql
SELECT COUNT(*) AS not_in FROM customers WHERE id NOT IN (SELECT customer_id FROM orders);                          -- 0 (guest order's NULL)
SELECT COUNT(*) AS not_exists FROM customers c WHERE NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id); -- 1 (Arun)
```

```text
not_in
------
0

not_exists
----------
1
```

## 9. `COUNT(*)` vs `COUNT(right.key)` after a LEFT JOIN
> **In one line:** a customer with no orders still produces one row (padded with NULLs), so `COUNT(*)` says 1; `COUNT(o.id)` skips the NULL and says 0.
>
> **Picture:** an empty chair kept at the table for someone who didn't come: count the people, not the chairs.

```sql
SELECT c.name, COUNT(*) AS count_star, COUNT(o.id) AS count_key -- the two counts differ only for Arun
FROM customers c LEFT JOIN orders o ON o.customer_id = c.id       -- everyone kept
WHERE c.id IN (1, 8) GROUP BY c.id, c.name ORDER BY c.id;          -- Asha and Arun
```

```text
name  count_star  count_key
----  ----------  ---------
Asha  3           3
Arun  1           0
```

## 10. ⚠️ Fan-out: two one-to-many joins multiply rows
> **In one line:** joining an order to its lines **and** its payments pairs every line with every payment, so both sums come out multiplied; aggregate each child separately, then join.
>
> **Picture:** every guest shaking hands with every waiter: count the handshakes and you'll think there were far more guests.

```sql
CREATE TABLE payments (order_id INTEGER, amount_cents INTEGER);  -- a second child table
INSERT INTO payments VALUES (1, 3000000), (1, 2599800);          -- order 1 paid in two parts
SELECT SUM(oi.qty * oi.unit_price_cents) AS wrong_items_total    -- 2 lines x 2 payments = 4 rows
FROM order_items oi JOIN payments p ON p.order_id = oi.order_id WHERE oi.order_id = 1; -- doubled
SELECT SUM(qty * unit_price_cents) AS right_items_total FROM order_items WHERE order_id = 1; -- aggregate the child alone
```

```text
wrong_items_total
-----------------
11199600

right_items_total
-----------------
5599800
```

## 11. ⚠️ Composite index column order: `(a, b)` doesn't help `WHERE b = ?`
> **In one line:** a composite index is sorted by its first column, so a query that only constrains the second column can't seek; at best it scans the whole (narrower) index.
>
> **Picture:** a phone book sorted by surname, then first name: finding every "Ravi" means reading every page.

```sql
CREATE INDEX idx_orders_status_date ON orders(status, order_date);                   -- status first
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE status = 'paid' AND order_date >= '2025-10-01'; -- both columns: SEARCH
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE order_date >= '2025-10-01';             -- second column alone: SCAN
```

```text
id  parent  notused  detail
--  ------  -------  -------------------------------------------------------------------------------------
2   0       0        SEARCH orders USING COVERING INDEX idx_orders_status_date (status=? AND order_date>?)

id  parent  notused  detail
--  ------  -------  -------------------------------------------------------
2   0       0        SCAN orders USING COVERING INDEX idx_orders_status_date
```

## 12. ⚠️ A function on the column hides it from the index
> **In one line:** `WHERE lower(name) = ?` or `WHERE substr(order_date, 1, 7) = ?` scans even with an index on the column; rewrite as a range on the bare column or index the expression.
>
> **Picture:** a library catalogue sorted by title, and a request for "titles whose third letter is k".

```sql
CREATE INDEX idx_orders_date ON orders(order_date);                                     -- plain index on the date
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE substr(order_date, 1, 7) = '2025-11';     -- function: SCAN
EXPLAIN QUERY PLAN SELECT id FROM orders WHERE order_date >= '2025-11-01' AND order_date < '2025-12-01'; -- range: SEARCH
```

```text
id  parent  notused  detail
--  ------  -------  ------------------------------------------------
2   0       0        SCAN orders USING COVERING INDEX idx_orders_date

id  parent  notused  detail
--  ------  -------  ----------------------------------------------------------------------------------
2   0       0        SEARCH orders USING COVERING INDEX idx_orders_date (order_date>? AND order_date<?)
```

## 13. ⚠️ SQLite's `LIKE 'La%'` scans a normal index; `GLOB` or a range doesn't
> **In one line:** SQLite's `LIKE` is case-insensitive while a default index is binary, so the prefix `LIKE` can't seek; `GLOB 'La*'` or `name >= 'La' AND name < 'Lb'` can (PostgreSQL has a similar issue with non-C collations, fixed with `text_pattern_ops`).
>
> **Picture:** a dictionary with separate sections for capital and small letters: "starts with la, any case" means two places to look.

```sql
CREATE INDEX idx_products_name ON products(name);                                -- binary (case-sensitive) index
EXPLAIN QUERY PLAN SELECT name FROM products WHERE name LIKE 'La%';              -- case-insensitive: SCAN
EXPLAIN QUERY PLAN SELECT name FROM products WHERE name GLOB 'La*';              -- case-sensitive: SEARCH
```

```text
id  parent  notused  detail
--  ------  -------  ----------------------------------------------------
2   0       0        SCAN products USING COVERING INDEX idx_products_name

id  parent  notused  detail
--  ------  -------  --------------------------------------------------------------------------
2   0       0        SEARCH products USING COVERING INDEX idx_products_name (name>? AND name<?)
```

## 14. ⚠️ Leaf split copies the key up; inner split moves it up
> **In one line:** when a B+tree leaf overflows, the first key of the right half is **copied** into the parent (it must stay in the leaf because leaves hold the data); when an inner page overflows, its middle key **moves** up (inner keys only route).
>
> **Picture:** splitting a full folder: the label on the new folder is copied onto the drawer's index card, and the folder keeps its own label. Splitting a full index card moves one label up to the cabinet.

Check yourself with the note's Dry run 3: inserting 10, 20, …, 100 with at most 3 keys per page ends with root `(70)` → `(30 50)` and `(90)`, and with 70 still present in the leaf `[70 80]`. Key 70 appears in the root (moved up from an inner split) and in a leaf (the copy from the leaf split), but never in an inner page below the root.

## 15. ⚠️ A failed statement doesn't roll back the transaction by itself (except in PostgreSQL)
> **In one line:** in SQLite, MySQL and Oracle an error undoes only the failing statement; earlier statements stay pending and would be committed if you `COMMIT`, so always `ROLLBACK` on error.
>
> **Picture:** a recipe where one step failed but the earlier steps are still in the pan: you have to throw the pan out yourself.

```python
import sqlite3                                                             # driver
con = sqlite3.connect(":memory:", isolation_level=None)                    # explicit transactions
con.execute("CREATE TABLE t (id INTEGER PRIMARY KEY)")                     # a table with a unique key
con.execute("BEGIN")                                                       # start
con.execute("INSERT INTO t VALUES (1)")                                    # succeeds
try: con.execute("INSERT INTO t VALUES (1)")                               # duplicate key: fails
except sqlite3.IntegrityError as e: print("error:", e)                     # the statement is undone...
print("still in a transaction:", con.in_transaction)                       # ...but the transaction is open
con.execute("COMMIT")                                                      # committing anyway keeps the first insert
print("rows after COMMIT:", con.execute("SELECT COUNT(*) FROM t").fetchone()[0])  # 1: half the work was saved
```

```text
error: UNIQUE constraint failed: t.id
still in a transaction: True
rows after COMMIT: 1
```

## 16. ⚠️ Read Committed does not prevent lost updates
> **In one line:** both requests read committed data and then write; nothing in Read Committed stops the second write from overwriting the first, so use an atomic update, `FOR UPDATE` or a version check.
>
> **Picture:** two people each reading "10" off the same signed, official notice board and each writing "9".

```sql
ALTER TABLE products ADD COLUMN stock INTEGER NOT NULL DEFAULT 10;          -- 10 units
UPDATE products SET stock = 9 WHERE id = 1;                                -- request A wrote 10 - 1, computed in the app
UPDATE products SET stock = 9 WHERE id = 1;                                -- request B also read 10: writes 9 again
SELECT stock AS read_modify_write FROM products WHERE id = 1;              -- 9: one sale lost
UPDATE products SET stock = 10 WHERE id = 1;                               -- reset
UPDATE products SET stock = stock - 1 WHERE id = 1 AND stock >= 1;         -- request A, atomic
UPDATE products SET stock = stock - 1 WHERE id = 1 AND stock >= 1;         -- request B, atomic
SELECT stock AS atomic FROM products WHERE id = 1;                         -- 8: both sales counted
```

```text
read_modify_write
-----------------
9

atomic
------
8
```

## 17. ⚠️ Snapshot isolation (PostgreSQL Repeatable Read) is not Serializable
> **In one line:** a snapshot stops dirty reads, non-repeatable reads, phantoms and lost updates on the same row, but two transactions that write **different** rows after reading the same data can still break a rule (write skew).
>
> **Picture:** two doctors looking at the same photo of the roster: both see a colleague on call, both leave.

The note's section 13 engine replays this: under SI both doctors commit and nobody is on call; SQLite's single writer and PostgreSQL's `SERIALIZABLE` refuse one of them. The rule of thumb: an invariant across several rows needs Serializable with retries, `FOR UPDATE` on the rows you read, or a single row that holds the count.

## 18. ⚠️ "Database is locked" in SQLite is a concurrency signal, not corruption
> **In one line:** `SQLITE_BUSY` means another connection holds the lock you need. Use WAL mode, a busy timeout, short transactions and `BEGIN IMMEDIATE` for read-then-write; `SQLITE_BUSY_SNAPSHOT` means roll back and retry the whole transaction.
>
> **Picture:** a "please wait" sign on the only door: wait a moment, don't call a locksmith.

```python
import os, sqlite3, tempfile                                               # files, driver, temp folder
path = os.path.join(tempfile.mkdtemp(), "x.db")                            # shared file
a = sqlite3.connect(path, isolation_level=None, timeout=0)                 # first connection, no waiting
b = sqlite3.connect(path, isolation_level=None, timeout=0)                 # second connection, no waiting
a.execute("CREATE TABLE t (v INTEGER)")                                    # a table
a.execute("BEGIN IMMEDIATE")                                               # a holds the write lock
try: b.execute("BEGIN IMMEDIATE")                                          # b wants it too
except sqlite3.OperationalError as e: print("b:", e, e.sqlite_errorname)   # busy, not broken
a.execute("COMMIT")                                                        # a done
b.execute("BEGIN IMMEDIATE"); b.execute("COMMIT"); print("b after a commits: ok")  # now it works
a.close(); b.close()                                                       # release
for f in os.listdir(os.path.dirname(path)): os.remove(os.path.join(os.path.dirname(path), f))  # clean up
os.rmdir(os.path.dirname(path))                                            # remove the folder
```

```text
b: database is locked SQLITE_BUSY
b after a commits: ok
```

## 19. ⚠️ `getInt` turns SQL NULL into 0; check `wasNull()` or use `getObject`
> **In one line:** primitive getters (`getInt`, `getLong`, `getDouble`, `getBoolean`) can't return null, so a NULL column silently becomes 0 or false; call `wasNull()` right after, or read with `getObject(col, Integer.class)`.
>
> **Picture:** a form where an empty box and a box with "0" written in it are typed into the computer the same way.

```java
import java.sql.*;                                                              // JDBC

public class NullZero {                                                         // getInt vs getObject on NULL
    public static void main(String[] args) throws Exception {                   // entry point
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:"); Statement s = c.createStatement()) { // in-memory database
            s.executeUpdate("CREATE TABLE p (name TEXT, stock INTEGER)");       // stock may be NULL
            s.executeUpdate("INSERT INTO p VALUES ('Pen', 0), ('Lamp', NULL)"); // a real 0 and an unknown
            try (ResultSet rs = s.executeQuery("SELECT name, stock FROM p ORDER BY name DESC")) { // Pen first, then Lamp
                while (rs.next()) {                                             // each row
                    int asInt = rs.getInt("stock");                             // NULL becomes 0 here
                    boolean wasNull = rs.wasNull();                             // must be called right after the getter
                    Integer boxed = rs.getObject("stock", Integer.class);       // null stays null
                    System.out.println(rs.getString("name") + ": getInt=" + asInt + " wasNull=" + wasNull + " getObject=" + boxed); // compare
                }                                                               // end of rows
            }                                                                   // result set closed
        }                                                                       // connection closed
    }                                                                           // end main
}                                                                               // end class
```

```text
Pen: getInt=0 wasNull=false getObject=0
Lamp: getInt=0 wasNull=true getObject=null
```

**Rule:** for nullable numeric columns, map to `Integer`/`Long`/`BigDecimal` with `getObject`, never to `int`. The same trap exists in reverse: `setInt` can't bind NULL, so use `setNull(i, Types.INTEGER)` or `setObject(i, null)`.

## 20. ⚠️ `setAutoCommit(true)` in the middle of a transaction commits it
> **In one line:** the JDBC spec says switching autocommit back on commits the pending work, so a `finally { c.setAutoCommit(true); }` without a `rollback()` in the `catch` saves half a failed transaction.
>
> **Picture:** a "save on close" document: if you close it after a mistake without pressing undo, the mistake is saved.

```java
import java.sql.*;                                                              // JDBC

public class HalfCommit {                                                       // the forgotten rollback
    public static void main(String[] args) throws Exception {                   // entry point
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:"); Statement s = c.createStatement()) { // in-memory database
            s.executeUpdate("CREATE TABLE acct (id INTEGER PRIMARY KEY, bal INTEGER CHECK (bal >= 0))"); // no negative balances
            s.executeUpdate("INSERT INTO acct VALUES (1, 100), (2, 0)");        // A has 100, B has 0
            c.setAutoCommit(false);                                             // start a transaction
            try {                                                               // transfer 150 from A to B
                s.executeUpdate("UPDATE acct SET bal = bal + 150 WHERE id = 2"); // credit B first: succeeds
                s.executeUpdate("UPDATE acct SET bal = bal - 150 WHERE id = 1"); // debit A: violates the CHECK
                c.commit();                                                     // never reached
            } catch (SQLException e) {                                          // the debit failed
                System.out.println("error: " + e.getMessage());                 // report it
                // BUG: no c.rollback() here                                    // the credit is still pending
            } finally {                                                         // cleanup
                c.setAutoCommit(true);                                          // this COMMITS the pending credit
            }                                                                   // end try
            try (ResultSet rs = s.executeQuery("SELECT id, bal FROM acct ORDER BY id")) { // what was saved?
                while (rs.next()) System.out.println("acct " + rs.getInt(1) + " = " + rs.getInt(2)); // B got money from nowhere
            }                                                                   // result set closed
        }                                                                       // connection closed
    }                                                                           // end main
}                                                                               // end class
```

```text
error: CHECK constraint failed: bal >= 0
acct 1 = 100
acct 2 = 150
```

**Rule:** `catch (SQLException e) { c.rollback(); throw e; } finally { c.setAutoCommit(true); }`. Rollback first, then restore the mode. Frameworks (Spring `@Transactional`) do exactly this for you.

## 21. ⚠️ `WHERE col = ?` with a bound null matches nothing
> **In one line:** binding null gives `col = NULL`, which is never true (three-valued logic from Day 1), so "find rows where city is the value the user picked" silently returns nothing when the value is null.
>
> **Picture:** asking the receptionist for "the visitor whose name is blank": no name is equal to blank, so nobody is found.

```java
import java.sql.*;                                                              // JDBC

public class NullBind {                                                         // = ? vs IS NOT DISTINCT FROM
    public static void main(String[] args) throws Exception {                   // entry point
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:"); Statement s = c.createStatement()) { // in-memory database
            s.executeUpdate("CREATE TABLE cust (name TEXT, city TEXT)");        // city may be NULL
            s.executeUpdate("INSERT INTO cust VALUES ('Asha', 'Chennai'), ('Ravi', NULL)"); // Ravi has no city
            String city = null;                                                 // the user picked "no city"
            for (String sql : new String[] {"SELECT COUNT(*) FROM cust WHERE city = ?", "SELECT COUNT(*) FROM cust WHERE city IS ?"}) { // plain = vs null-safe IS
                try (PreparedStatement ps = c.prepareStatement(sql)) {          // same bound value both times
                    ps.setObject(1, city);                                      // bind null
                    try (ResultSet rs = ps.executeQuery()) { rs.next(); System.out.println(sql.substring(sql.indexOf("WHERE")) + " -> " + rs.getInt(1)); } // count
                }                                                               // statement closed
            }                                                                   // end loop
        }                                                                       // connection closed
    }                                                                           // end main
}                                                                               // end class
```

```text
WHERE city = ? -> 0
WHERE city IS ? -> 1
```

**Rule:** the null-safe comparison is `IS ?` in SQLite, `IS NOT DISTINCT FROM ?` in PostgreSQL (and standard SQL), and `<=> ?` in MySQL. Or build two queries: `= ?` when the value is present, `IS NULL` when it isn't.

## 22. ⚠️ `ORDER BY ?` binds a constant, not a column, so nothing is sorted
> **In one line:** placeholders carry values only, so `ORDER BY ?` with "price" sorts every row by the same string 'price', which leaves them in whatever order the database returns; identifiers must come from an allow-list.
>
> **Picture:** telling the librarian "sort the books by the word 'title'": every book gets the same label, so they stay as they were.

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // List

public class OrderByBind {                                                      // bind vs allow-list
    static List<String> names(Connection c, String sql, String bind) throws SQLException { // run and collect names
        List<String> out = new ArrayList<>();                                   // result
        try (PreparedStatement ps = c.prepareStatement(sql)) {                  // prepare
            if (bind != null) ps.setString(1, bind);                            // bind the "column name" as a value
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getString(1)); } // read
        }                                                                       // statement closed
        return out;                                                             // names in returned order
    }                                                                           // end names
    public static void main(String[] args) throws Exception {                   // entry point
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:"); Statement s = c.createStatement()) { // in-memory database
            s.executeUpdate("CREATE TABLE prod (name TEXT, price INTEGER)");    // small catalogue
            s.executeUpdate("INSERT INTO prod VALUES ('Lamp', 900), ('Pen', 20), ('Desk', 5000)"); // inserted unsorted
            System.out.println("ORDER BY ? with 'price': " + names(c, "SELECT name FROM prod ORDER BY ?", "price")); // not sorted
            String userChoice = "price";                                        // what the user asked for
            String column = switch (userChoice) { case "price" -> "price"; case "name" -> "name"; default -> throw new IllegalArgumentException(userChoice); }; // allow-list
            System.out.println("allow-listed ORDER BY price: " + names(c, "SELECT name FROM prod ORDER BY " + column, null)); // really sorted
        }                                                                       // connection closed
    }                                                                           // end main
}                                                                               // end class
```

```text
ORDER BY ? with 'price': [Lamp, Pen, Desk]
allow-listed ORDER BY price: [Pen, Lamp, Desk]
```

**Rule:** table names, column names, `ASC`/`DESC` and `LIMIT` in some drivers can't (or shouldn't) be bound. Map the user's choice through a `switch` or `Map` to a fixed SQL fragment, and reject everything else. Concatenating the raw input would bring back SQL injection.

## 23. ⚠️ `Content-Length` counts bytes, not `String.length()`
> **In one line:** HTTP lengths are UTF-8 bytes; `length()` counts UTF-16 units, so any ₹, é or emoji makes a hand-set `Content-Length` too small and the client receives a cut-off body.
>
> **Picture:** paying for a parcel by the number of items instead of its weight: one heavy item and the label is wrong.

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class BytesNotChars {                                                    // the Content-Length trap
    public static void main(String[] args) {                                    // entry point
        String body = "{\"item\":\"Chai ☕\",\"price\":\"₹20\"}";              // a JSON body with two non-ASCII characters
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);                   // what actually goes on the wire
        System.out.println("length() = " + body.length() + ", UTF-8 bytes = " + bytes.length); // they differ
        String received = new String(bytes, 0, body.length(), StandardCharsets.UTF_8); // a client that trusts the wrong length
        System.out.println("client reads: " + received);                       // the end of the JSON is missing
    }                                                                           // end main
}                                                                               // end class
```

```text
length() = 31, UTF-8 bytes = 35
client reads: {"item":"Chai ☕","price":"₹
```

**Rule:** compute the length from `body.getBytes(StandardCharsets.UTF_8)` and write those same bytes. Better still, let the framework set it.

## 24. ⚠️ Retrying a POST can create duplicates; use an idempotency key
> **In one line:** a timeout doesn't mean the request failed; the server may have created the order and only the reply was lost, so a blind retry creates a second one, unless the client sends an `Idempotency-Key` that the server remembers.
>
> **Picture:** pressing the lift button twice calls one lift, but posting the same cheque twice pays twice unless the bank checks the cheque number.

```java
import java.util.*;                                                             // maps

public class IdempotentPost {                                                   // the same retry, with and without a key
    static final List<String> orders = new ArrayList<>();                       // created orders
    static final Map<String, String> seen = new HashMap<>();                    // idempotency key -> stored response (a table with a unique key in real life)
    static String post(String item, String key) {                               // POST /orders
        if (key != null && seen.containsKey(key)) return seen.get(key);         // a repeat: replay the stored answer
        orders.add(item); String resp = "201 order " + orders.size();           // do the work
        if (key != null) seen.put(key, resp);                                   // remember the answer for this key
        return resp;                                                            // reply (imagine it gets lost)
    }                                                                           // end post
    public static void main(String[] args) {                                    // entry point
        System.out.println(post("mug", null) + ", retry: " + post("mug", null) + " -> orders " + orders); // duplicate
        orders.clear();                                                         // start again
        System.out.println(post("mug", "k-77") + ", retry: " + post("mug", "k-77") + " -> orders " + orders); // one order
    }                                                                           // end main
}                                                                               // end class
```

```text
201 order 1, retry: 201 order 2 -> orders [mug, mug]
201 order 1, retry: 201 order 1 -> orders [mug]
```

**Rule:** GET, PUT and DELETE may be retried; POST and PATCH only with an idempotency key (stored under a unique constraint, so two concurrent retries can't both insert).

## 25. ⚠️ A JWT is signed, not encrypted: anyone can read its payload
> **In one line:** the payload is just base64url, so decoding it needs no key; the signature stops changes, not reading, so never put secrets or personal data in a JWT.
>
> **Picture:** a sealed glass box: you can't change what's inside without breaking the seal, but everyone can see it.

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.Base64;                                                        // base64url

public class JwtIsReadable {                                                    // decoding without the secret
    public static void main(String[] args) {                                    // entry point
        String token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiJhc2hhIiwicm9sZSI6InVzZXIiLCJleHAiOjE3NjcyMjU2MDB9._tw-E8Y2pTC0a_fdAMJH_LI9TbWv4U72g-Nwcpk3FLw"; // Day 6's token
        String payload = token.split("\\.")[1];                                 // the middle part
        System.out.println(new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8)); // no key needed
    }                                                                           // end main
}                                                                               // end class
```

```text
{"sub":"asha","role":"user","exp":1767225600}
```

**Rule:** treat JWT claims as public. If the contents must be secret, use an opaque token with a server-side lookup, or an encrypted JWE.

## 26. ⚠️ Java's `HttpClient` doesn't follow redirects unless you ask
> **In one line:** the default is `Redirect.NEVER`, so after a URL moves your code gets a 301/308 with an empty body, and naive code treats that as "no data".
>
> **Picture:** a "we've moved" sign on a shop door: a person walks to the new address, but a delivery robot without instructions just reports "closed".

```java
import com.sun.net.httpserver.HttpServer;                                       // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client

public class RedirectTrap {                                                     // NEVER vs NORMAL
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/v1/tasks", ex -> { ex.getResponseHeaders().set("Location", "/v2/tasks"); ex.sendResponseHeaders(308, -1); ex.close(); }); // moved for good
        server.createContext("/v2/tasks", ex -> { byte[] b = "[\"Buy milk\"]".getBytes(); ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close(); }); // the new home
        server.start();                                                         // listen
        try {                                                                   // always stop
            URI u = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/tasks"); // the old URL
            HttpResponse<String> a = HttpClient.newHttpClient().send(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.ofString()); // default client
            HttpResponse<String> b = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build().send(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.ofString()); // following client
            System.out.println("default: " + a.statusCode() + " body '" + a.body() + "'");  // 308, empty
            System.out.println("NORMAL:  " + b.statusCode() + " body '" + b.body() + "' from " + b.uri().getPath()); // 200 from /v2/tasks
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
default: 308 body ''
NORMAL:  200 body '["Buy milk"]' from /v2/tasks
```

**Rule:** decide deliberately. API clients usually want `Redirect.NORMAL` (which never downgrades HTTPS to HTTP) and should check for unexpected 3xx in tests.

## 27. ⚠️ PUT replaces the whole resource: fields you don't send are reset
> **In one line:** PUT means "here is the complete new version", so a client that sends only the field it changed wipes every other optional field; use PATCH (merge patch) for partial changes.
>
> **Picture:** handing in a new copy of a form with only your phone number filled in: the office files the whole form, blanks included.

```java
import java.util.*;                                                             // maps

public class PutWipes {                                                         // PUT vs merge PATCH on the same stored task
    static Map<String, Object> defaults() { Map<String, Object> m = new LinkedHashMap<>(); m.put("title", null); m.put("done", false); m.put("priority", null); m.put("due", null); return m; } // every field, default values
    static Map<String, Object> put(Map<String, Object> body) { Map<String, Object> m = defaults(); m.putAll(body); return m; } // full replace: start from defaults
    static Map<String, Object> patch(Map<String, Object> cur, Map<String, Object> body) { Map<String, Object> m = new LinkedHashMap<>(cur); m.putAll(body); return m; } // merge: start from current, overwrite only what was sent
    public static void main(String[] args) {                                    // entry point
        Map<String, Object> stored = new LinkedHashMap<>(Map.of("title", "Pay rent")); stored = put(stored); stored.put("priority", 1); stored.put("due", "2026-12-31"); // a full task
        System.out.println("stored:      " + stored);                          // before
        System.out.println("PUT done:    " + put(Map.of("title", "Pay rent", "done", true))); // priority and due are gone
        System.out.println("PATCH done:  " + patch(stored, Map.of("done", true))); // only done changed
    }                                                                           // end main
}                                                                               // end class
```

```text
stored:      {title=Pay rent, done=false, priority=1, due=2026-12-31}
PUT done:    {title=Pay rent, done=true, priority=null, due=null}
PATCH done:  {title=Pay rent, done=true, priority=1, due=2026-12-31}
```

**Rule:** PUT bodies must be complete (document the defaults), PATCH bodies contain only changes. In Day 7's lab, PUT without `priority` sets it to `null`, which is exactly what this shows.

## 28. ⚠️ `+` in a query string means a space
> **In one line:** query strings use form encoding, where `+` decodes to a space, so `?after=+2` arrives as `" 2"` and `?q=C++` as `"C  "`; a literal plus must be sent as `%2B`.
>
> **Picture:** a shorthand where a plus sign stands for "gap": write a real plus in shorthand and the reader sees a gap.

```java
import java.net.URLDecoder;                                                     // form decoding
import java.net.URLEncoder;                                                     // form encoding
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class PlusIsSpace {                                                      // the query-string plus trap
    public static void main(String[] args) {                                    // entry point
        for (String raw : new String[]{"+2", "%2B2", "C++", "C%2B%2B", "buy+milk"}) // raw query values
            System.out.printf("%-10s -> [%s]%n", raw, URLDecoder.decode(raw, StandardCharsets.UTF_8)); // what the server sees
        System.out.println("encode(\"C++ & Java\") = " + URLEncoder.encode("C++ & Java", StandardCharsets.UTF_8)); // the safe way to build one
        try { Long.parseLong(URLDecoder.decode("+2", StandardCharsets.UTF_8)); } catch (NumberFormatException e) { System.out.println("parseLong(\" 2\") fails: " + e.getMessage()); } // why ?after=+2 is a 400
    }                                                                           // end main
}                                                                               // end class
```

```text
+2         -> [ 2]
%2B2       -> [+2]
C++        -> [C  ]
C%2B%2B    -> [C++]
buy+milk   -> [buy milk]
encode("C++ & Java") = C%2B%2B+%26+Java
parseLong(" 2") fails: For input string: " 2"
```

**Rule:** build query strings with `URLEncoder.encode` (or the HTTP client's URI builder), never by string concatenation. In paths, `+` is a literal plus; only query strings and form bodies treat it as a space.

## 29. ⚠️ `substring` can cut an emoji in half, and `getBytes` hides the damage
> **In one line:** an emoji is two `char`s (a surrogate pair), so cutting a `String` at a fixed index can leave half of one, and encoding that half to UTF-8 silently turns it into `?`.
>
> **Picture:** cutting a two-page spread in half at the fold: each half is a valid page, but the picture across the middle is ruined.

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class HalfEmoji {                                                        // surrogate pairs and truncation
    public static void main(String[] args) {                                    // entry point
        String title = "Party 🎉🎉";                                            // 8 code points, 10 chars
        System.out.println("length() = " + title.length() + ", code points = " + title.codePointCount(0, title.length())); // they differ
        String bad = title.substring(0, 7);                                     // cuts the first emoji in half
        System.out.println("substring(0, 7) as UTF-8: " + new String(bad.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)); // the half became '?'
        String good = title.substring(0, title.offsetByCodePoints(0, 7));       // cut by code points instead
        System.out.println("by code points: " + good);                         // a whole emoji
    }                                                                           // end main
}                                                                               // end class
```

```text
length() = 10, code points = 8
substring(0, 7) as UTF-8: Party ?
by code points: Party 🎉
```

**Rule:** truncate with `offsetByCodePoints`, say which unit a length limit uses, and when a test compares text across languages, compare char codes (or bytes) so the test itself can't hide a lone surrogate. Day 7's JSON comparison first reported two false differences for exactly this reason.

## 30. ⚠️ ~40 ms per response on localhost: Nagle's algorithm meets delayed ACK
> **In one line:** a server that writes headers and body in two small writes, with Nagle's algorithm on, waits for an ACK that the client delays by up to 40 ms, so every response with a body is slow; turning on `TCP_NODELAY` fixes it.
>
> **Picture:** two people at a door, each politely waiting for the other to go first.

```java
import com.sun.net.httpserver.HttpServer;                                       // the JDK's server
import java.net.*;                                                               // addresses
import java.net.http.*;                                                          // HttpClient

public class NagleTrap {                                                        // same server, two settings, measured in child JVMs
    public static void main(String[] args) throws Exception {                   // parent or child
        if (args.length == 1) {                                                 // child: measure 20 requests
            HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // 127.0.0.1 only
            s.createContext("/", ex -> { byte[] b = "hello".getBytes(); ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close(); }); // headers, then body
            s.start(); HttpClient c = HttpClient.newHttpClient(); URI u = URI.create("http://127.0.0.1:" + s.getAddress().getPort() + "/"); // client
            try { c.send(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.ofString()); long t = System.nanoTime(); // warm up, then time
                for (int i = 0; i < 20; i++) c.send(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.ofString()); // keep-alive requests
                System.out.print((System.nanoTime() - t) / 20_000_000); } finally { s.stop(0); } // average ms, then stop
            return;                                                             // child done
        }                                                                       // end child
        for (String flag : new String[]{"-Dsun.net.httpserver.nodelay=false", "-Dsun.net.httpserver.nodelay=true"}) { // two runs
            Process p = new ProcessBuilder(ProcessHandle.current().info().command().orElse("java"), flag, "-cp", System.getProperty("java.class.path"), "NagleTrap", "child").start(); // child JVM
            long ms = Long.parseLong(new String(p.getInputStream().readAllBytes()).trim()); p.waitFor(); // its average
            System.out.println(flag.substring(2) + ": " + (ms >= 25 ? "slow (tens of ms per request)" : "fast (a few ms per request)")); // classification
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
sun.net.httpserver.nodelay=false: slow (tens of ms per request)
sun.net.httpserver.nodelay=true: fast (a few ms per request)
```

**Rule:** when HTTP calls take ~40 ms for no visible reason, compare a response with a body against one without (a 204 or 304). If only the body ones are slow, enable `TCP_NODELAY`: set `sun.net.httpserver.nodelay=true` before the first JDK server starts (Tomcat, Jetty and Netty already do it by default).

## 31. ⚠️ Version strings are not text: `1.10` is newer than `1.9`, and `1.0-SNAPSHOT` is newer than `1.0-RC1`
> **In one line:** compare versions item by item, numbers as numbers and qualifiers by rank, never with `String.compareTo`.
>
> **Picture:** sorting house numbers alphabetically puts number 10 between 1 and 2.

```java
import java.util.*;                                                             // lists

public class VersionText {                                                      // text order vs numeric order
    static int numeric(String a, String b) {                                    // numbers only, item by item
        String[] x = a.split("\\."), y = b.split("\\.");                        // split at dots
        for (int i = 0; i < Math.max(x.length, y.length); i++) {                // position by position
            int p = i < x.length ? Integer.parseInt(x[i]) : 0, q = i < y.length ? Integer.parseInt(y[i]) : 0; // missing counts as 0
            if (p != q) return Integer.compare(p, q);                           // first difference decides
        }                                                                       // end loop
        return 0;                                                               // equal
    }                                                                           // end numeric
    public static void main(String[] args) {                                    // entry point
        List<String> vs = new ArrayList<>(List.of("1.9", "1.10", "1.2", "1.0.0", "1")); // a mixed list
        System.out.println("text:    " + vs.stream().sorted().toList());       // String order: wrong
        vs.sort(VersionText::numeric);                                          // numeric order (stable: 1.0.0 and 1 stay in input order)
        System.out.println("numeric: " + vs);                                   // right
        System.out.println("text puts 1.0-SNAPSHOT after 1.0-RC1? " + ("1.0-SNAPSHOT".compareTo("1.0-RC1") > 0) + " (agrees with Maven, by luck: 'S' > 'R')"); // right for the wrong reason
        System.out.println("text says 1.0-alpha > 1.0-SNAPSHOT? " + ("1.0-alpha".compareTo("1.0-SNAPSHOT") > 0) + " (Maven: alpha is older)"); // lower-case letters sort after upper-case ones
    }                                                                           // end main
}                                                                               // end class
```

```text
text:    [1, 1.0.0, 1.10, 1.2, 1.9]
numeric: [1.0.0, 1, 1.2, 1.9, 1.10]
text puts 1.0-SNAPSHOT after 1.0-RC1? true (agrees with Maven, by luck: 'S' > 'R')
text says 1.0-alpha > 1.0-SNAPSHOT? true (Maven: alpha is older)
```

**Rule:** use a real version comparator (Maven's `ComparableVersion`, Gradle's version ordering, or Day 8's simplified model). Text order happens to be right sometimes, which is what makes the bug survive code review.

## 32. ⚠️ The same dependency graph gives different versions in Maven and Gradle
> **In one line:** Maven picks the version declared *nearest* to your project (ties: first declared), Gradle picks the *highest* version requested anywhere, so moving a project between the two can silently change a library version.
>
> **Picture:** Maven listens to the closest relative's advice; Gradle buys the biggest size anyone asked for.

```java
import java.util.*;                                                             // maps, queues

public class NearestVsHighest {                                                 // one graph, two resolution rules
    static final Map<String, List<String>> DEPS = Map.of(                       // node -> its dependencies (name:version)
        "app", List.of("web:1.0", "json:2.10"),                                 // the project declares json 2.10 itself
        "web:1.0", List.of("http:1.0"), "http:1.0", List.of("json:2.15"),       // json 2.15 two levels down
        "json:2.10", List.of(), "json:2.15", List.of());                        // leaves
    static int minor(String v) { return Integer.parseInt(v.split("\\.")[1]); } // "2.15" -> 15 (enough for this graph: same major)
    public static void main(String[] args) {                                    // entry point
        Map<String, String> maven = new LinkedHashMap<>(); Deque<String> q = new ArrayDeque<>(List.of("app")); // breadth-first from the project
        while (!q.isEmpty()) for (String d : DEPS.get(q.poll())) { String name = d.split(":")[0]; if (!maven.containsKey(name)) { maven.put(name, d.split(":")[1]); q.add(d); } } // first seen (nearest) wins
        Map<String, String> gradle = new TreeMap<>();                           // highest requested anywhere
        for (List<String> ds : DEPS.values()) for (String d : ds) gradle.merge(d.split(":")[0], d.split(":")[1], (x, y) -> minor(x) >= minor(y) ? x : y); // keep the higher version
        System.out.println("Maven  json = " + maven.get("json") + " (declared directly, depth 1)"); // nearest
        System.out.println("Gradle json = " + gradle.get("json") + " (highest of 2.10 and 2.15)"); // highest
    }                                                                           // end main
}                                                                               // end class
```

```text
Maven  json = 2.10 (declared directly, depth 1)
Gradle json = 2.15 (highest of 2.10 and 2.15)
```

**Rule:** in Maven, pin the version you want in `dependencyManagement` (or a BOM); in Gradle, use constraints or `strictly`. Then check with `mvn dependency:tree -Dverbose` or `gradle dependencies` (both not run here) instead of trusting the rule.

## 33. ⚠️ `provided` / `compileOnly` compiles fine and then fails at runtime
> **In one line:** these scopes put a jar on the compile classpath but not in your package, so the code compiles and the first call fails with `NoClassDefFoundError` unless the server really provides the jar.
>
> **Picture:** packing for a hotel that promised towels: fine if the hotel has them, a wet walk home if it doesn't.

```java
import javax.tools.ToolProvider;                                                // in-process javac
import java.nio.file.*;                                                         // files
import java.util.*;                                                             // lists

public class ProvidedTrap {                                                     // compile with a class, run without it
    public static void main(String[] args) throws Exception {                   // entry point
        Path d = Files.createTempDirectory("ws33");                             // scratch folder
        try {                                                                   // always clean up
            Path api = Files.createDirectories(d.resolve("api")), app = Files.createDirectories(d.resolve("app")); // two output folders
            Files.writeString(d.resolve("Servlet.java"), "public class Servlet { public static String hi() { return \"hi from the container\"; } }"); // the 'provided' API
            Files.writeString(d.resolve("Main.java"), "public class Main { public static void main(String[] a) { System.out.println(\"start\"); System.out.println(Servlet.hi()); } }"); // our code uses it
            var javac = ToolProvider.getSystemJavaCompiler();                   // the compiler
            javac.run(null, null, null, "-d", api.toString(), d.resolve("Servlet.java").toString()); // build the API
            int rc = javac.run(null, null, null, "-cp", api.toString(), "-d", app.toString(), d.resolve("Main.java").toString()); // compile WITH it
            System.out.println("compile with the API on the classpath: exit " + rc); // fine
            for (String cp : List.of(app + java.io.File.pathSeparator + api, app.toString())) { // run with, then without
                Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", cp, "Main").redirectErrorStream(true).start(); // a child JVM
                String out = new String(p.getInputStream().readAllBytes()).lines().filter(l -> !l.startsWith("\t") && !l.startsWith("Caused by")).reduce((a, b) -> a + " / " + b).orElse(""); // first lines only
                System.out.println((cp.contains("api") ? "run WITH the API:    " : "run WITHOUT the API: ") + out + " (exit " + p.waitFor() + ")"); // result
            }                                                                   // end runs
        } finally { try (var s = Files.walk(d)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } } // remove the scratch folder
    }                                                                           // end main
}                                                                               // end class
```

```text
compile with the API on the classpath: exit 0
run WITH the API:    start / hi from the container (exit 0)
run WITHOUT the API: start / Exception in thread "main" java.lang.NoClassDefFoundError: Servlet (exit 1)
```

**Rule:** use `provided`/`compileOnly` only for what the runtime really supplies (a servlet container's API, Lombok's annotations). Note that `start` printed first: the failure happens at the first use, which may be deep inside a rarely-used code path.

## 34. ⚠️ `java -jar` ignores `-cp` and `CLASSPATH`
> **In one line:** with `-jar`, the classpath comes only from the jar and its manifest's `Class-Path`, so `java -cp lib/* -jar app.jar` silently drops `lib/*`.
>
> **Picture:** a sealed lunchbox: whatever you hold in your other hand doesn't get into it.

```java
import javax.tools.ToolProvider;                                                // in-process javac
import java.nio.file.*;                                                         // files
import java.util.*;                                                             // lists

public class JarIgnoresCp {                                                     // -jar vs -cp
    public static void main(String[] args) throws Exception {                   // entry point
        Path d = Files.createTempDirectory("ws34");                             // scratch folder
        try {                                                                   // always clean up
            Path lib = Files.createDirectories(d.resolve("lib")), app = Files.createDirectories(d.resolve("app")); // class folders
            Files.writeString(d.resolve("Util.java"), "public class Util { public static String v() { return \"util ok\"; } }"); // a library class
            Files.writeString(d.resolve("Main.java"), "public class Main { public static void main(String[] a) { System.out.println(Util.v()); } }"); // the app
            var javac = ToolProvider.getSystemJavaCompiler();                   // compiler
            javac.run(null, null, null, "-d", lib.toString(), d.resolve("Util.java").toString()); // build the library
            javac.run(null, null, null, "-cp", lib.toString(), "-d", app.toString(), d.resolve("Main.java").toString()); // build the app against it
            var jar = java.util.spi.ToolProvider.findFirst("jar").orElseThrow(); // the jar tool (the other ToolProvider)
            jar.run(System.out, System.err, "--create", "--file", d.resolve("app.jar").toString(), "--main-class", "Main", "-C", app.toString(), "."); // app.jar holds Main only
            String launcher = Path.of(System.getProperty("java.home"), "bin", "java").toString(); // the java launcher
            List<List<String>> runs = List.of(List.of(launcher, "-cp", lib.toString(), "-jar", d.resolve("app.jar").toString()), // -cp plus -jar
                                              List.of(launcher, "-cp", d.resolve("app.jar") + java.io.File.pathSeparator + lib, "Main")); // -cp with the main class named
            for (List<String> cmd : runs) {                                     // each command
                Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start(); // a child JVM
                String first = new String(p.getInputStream().readAllBytes()).lines().findFirst().orElse(""); // first line of output
                System.out.println((cmd.contains("-jar") ? "java -cp lib -jar app.jar : " : "java -cp app.jar:lib Main : ") + first + " (exit " + p.waitFor() + ")"); // result
            }                                                                   // end runs
        } finally { try (var s = Files.walk(d)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } } // remove the scratch folder
    }                                                                           // end main
}                                                                               // end class
```

```text
java -cp lib -jar app.jar : Exception in thread "main" java.lang.NoClassDefFoundError: Util (exit 1)
java -cp app.jar:lib Main : util ok (exit 0)
```

**Rule:** with `-jar`, put dependencies in the manifest's `Class-Path` (relative paths, space-separated) or build a fat jar; otherwise drop `-jar` and name the main class with `-cp`.

## 35. ⚠️ `@Transactional` does nothing when the method is called from the same class
> **In one line:** transactions live in the proxy around the bean, and a call on `this` goes straight to the object, so the inner method's annotation is skipped.
>
> **Picture:** a receptionist logs every call that comes through the switchboard, but not two colleagues talking across a desk.

```java
import java.lang.reflect.Proxy;                                                 // JDK dynamic proxies
import java.util.*;                                                             // lists

public class SelfInvocation {                                                   // why this.method() skips the proxy
    interface Orders { void place(); void audit(); }                            // the bean's interface
    static final List<String> log = new ArrayList<>();                          // what happened
    static class OrdersImpl implements Orders {                                 // the real object
        public void place() { log.add("place"); audit(); }                      // calls audit on this
        public void audit() { log.add("audit"); }                               // meant to run in its own transaction
    }                                                                           // end class
    public static void main(String[] args) {                                    // entry point
        Orders target = new OrdersImpl();                                       // the object
        Orders bean = (Orders) Proxy.newProxyInstance(Orders.class.getClassLoader(), new Class<?>[]{Orders.class}, (p, m, a) -> { // what the container hands out
            log.add("BEGIN " + m.getName()); Object r = m.invoke(target, a); log.add("COMMIT " + m.getName()); return r; }); // every proxied call gets a transaction
        bean.place(); System.out.println("bean.place(): " + log); log.clear(); // audit ran without its own BEGIN
        bean.audit(); System.out.println("bean.audit(): " + log);               // from outside: wrapped
    }                                                                           // end main
}                                                                               // end class
```

```text
bean.place(): [BEGIN place, place, audit, COMMIT place]
bean.audit(): [BEGIN audit, audit, COMMIT audit]
```

**Rule:** if a method needs its own transaction (`REQUIRES_NEW`), `@Async` or `@Cacheable`, call it from another bean. Also remember that `private` and `final` methods are never intercepted.

## 36. ⚠️ A forgotten `SHOP_TAXRATE` silently beats your `SHOP_TAX_RATE`
> **In one line:** for `shop.tax-rate` Spring Boot first tries the documented variable `SHOP_TAXRATE` (dots → `_`, dashes removed) and only then the legacy name `SHOP_TAX_RATE` (dashes → `_`), so the legacy one works only while the documented one isn't set.
>
> **Picture:** two keys to one flat: the landlord always tries the key on the main ring first, and only reaches for the spare when the main key is missing.

Checked in Spring Boot's `SystemEnvironmentPropertyMapper` (2.7, 3.3 and current sources, 4 Dec 2026): its test maps `foo.the-bar` to `FOO_THEBAR` and then `FOO_THE_BAR`.

```java
import java.util.*;                                                             // lists and maps

public class EnvNames {                                                         // the names Boot tries for one property
    static List<String> candidates(String property) {                           // documented first, legacy second
        String documented = property.replace(".", "_").replace("-", "").toUpperCase(Locale.ROOT); // dashes removed
        String legacy = property.replace(".", "_").replace("-", "_").toUpperCase(Locale.ROOT);    // dashes become _
        return documented.equals(legacy) ? List.of(documented) : List.of(documented, legacy);    // no dash: one name
    }                                                                           // end candidates
    static String lookup(String property, Map<String, String> env) {            // the first candidate that is set
        for (String name : candidates(property)) if (env.containsKey(name)) return env.get(name) + " (from " + name + ")"; // first wins
        return "not set";                                                       // neither
    }                                                                           // end lookup
    public static void main(String[] args) {                                    // entry point
        for (String p : List.of("shop.tax-rate", "server.port", "spring.jpa.open-in-view")) System.out.printf("%-24s tries %s%n", p, candidates(p)); // the names
        System.out.println("only legacy set:  " + lookup("shop.tax-rate", Map.of("SHOP_TAX_RATE", "0.05"))); // the fallback works
        System.out.println("both set:         " + lookup("shop.tax-rate", Map.of("SHOP_TAX_RATE", "0.05", "SHOP_TAXRATE", "0.18"))); // the old one wins
    }                                                                           // end main
}                                                                               // end class
```

```text
shop.tax-rate            tries [SHOP_TAXRATE, SHOP_TAX_RATE]
server.port              tries [SERVER_PORT]
spring.jpa.open-in-view  tries [SPRING_JPA_OPENINVIEW, SPRING_JPA_OPEN_IN_VIEW]
only legacy set:  0.05 (from SHOP_TAX_RATE)
both set:         0.18 (from SHOP_TAXRATE)
```

**Rule:** use the documented name (`SHOP_TAXRATE`) and grep the deployment for both spellings; check what was actually bound with Actuator's `/actuator/env` or `/actuator/configprops` instead of guessing.

## 37. ⚠️ A prototype bean injected into a singleton is created only once
> **In one line:** "prototype" means a new instance per *request to the container*; a singleton's constructor makes one request, so it keeps that one instance for its whole life.
>
> **Picture:** ordering a fresh cup of coffee once and gluing it to your desk: it's still the same cup tomorrow.

```java
import java.util.*;                                                             // lists
import java.util.function.Supplier;                                             // a provider

public class PrototypeInSingleton {                                             // the trap and the fix
    static int made = 0;                                                        // carts created
    static class Cart { final int id = ++made; }                                // a prototype: new instance per request
    static class StuckCheckout { final Cart cart; StuckCheckout(Cart cart) { this.cart = cart; } } // receives one cart
    static class FixedCheckout { final Supplier<Cart> carts; FixedCheckout(Supplier<Cart> carts) { this.carts = carts; } } // receives a provider
    public static void main(String[] args) {                                    // entry point
        Supplier<Cart> container = Cart::new;                                   // "getBean(Cart.class)"
        StuckCheckout stuck = new StuckCheckout(container.get());               // the singleton is built once
        FixedCheckout fixed = new FixedCheckout(container);                     // also built once
        List<Integer> a = new ArrayList<>(), b = new ArrayList<>();             // cart ids per customer
        for (int customer = 0; customer < 3; customer++) { a.add(stuck.cart.id); b.add(fixed.carts.get().id); } // three customers
        System.out.println("stuck: cart ids " + a + "   fixed: cart ids " + b); // shared vs fresh
    }                                                                           // end main
}                                                                               // end class
```

```text
stuck: cart ids [1, 1, 1]   fixed: cart ids [2, 3, 4]
```

**Rule:** inject `ObjectProvider<Cart>` (or `Provider<Cart>`) and call `getObject()` each time; for request or session data, use a scoped proxy; best of all, keep beans stateless and pass per-request data as arguments.

## 38. ⚠️ A component in a sibling package is never found
> **In one line:** Spring Boot scans the main class's package and its subpackages only, matching whole segments, so `com.shopping.coupons` is outside `com.shop`, and the failure shows up later as "required a bean ... that could not be found".
>
> **Picture:** a postman whose round is "Shop Street and every lane off it" doesn't deliver to Shopping Street.

```java
import java.util.*;                                                             // lists

public class ScanScope {                                                        // which packages a scan covers
    static boolean scanned(String pkg, String base) { return pkg.equals(base) || pkg.startsWith(base + "."); } // whole segments
    public static void main(String[] args) {                                    // entry point
        String base = "com.shop";                                               // the @SpringBootApplication class's package
        for (String pkg : List.of("com.shop", "com.shop.orders", "com.shop.web.admin", "com.shopping.coupons", "com")) // packages to test
            System.out.printf("%-22s scanned: %-5b  (naive startsWith: %b)%n", pkg, scanned(pkg, base), pkg.startsWith(base)); // the rule vs the trap
    }                                                                           // end main
}                                                                               // end class
```

```text
com.shop               scanned: true   (naive startsWith: true)
com.shop.orders        scanned: true   (naive startsWith: true)
com.shop.web.admin     scanned: true   (naive startsWith: true)
com.shopping.coupons   scanned: false  (naive startsWith: true)
com                    scanned: false  (naive startsWith: false)
```

**Rule:** keep the `@SpringBootApplication` class in the root package of the application. If code must live elsewhere, list it in `scanBasePackages` or import its configuration explicitly with `@Import`.

---

## 39. ⚠️ An optional primitive `@RequestParam` turns a missing value into a 500
> **In one line:** `@RequestParam(required = false) int page` can't hold `null`, so when `page` is absent Spring throws `IllegalStateException` and the client gets 500; only `boolean` quietly becomes `false`.
>
> **Picture:** an empty box on a form that the clerk must copy into a field that has no "blank" option, so the clerk gives up.

```java
import java.util.*;                                                             // lists

public class OptionalPrimitive {                                                // what a missing optional parameter becomes
    static String missing(String type, String defaultValue) {                   // Spring's handleNullValue, simplified
        if (defaultValue != null) return defaultValue;                          // a default always wins
        if (type.equals("boolean")) return "false";                             // the one primitive with a safe "nothing"
        if (Character.isLowerCase(type.charAt(0))) return "500 (IllegalStateException: optional " + type + " parameter can't be null)"; // other primitives
        return "null";                                                          // wrappers can be null
    }                                                                           // end missing
    public static void main(String[] args) {                                    // entry point
        for (String[] c : List.of(new String[]{"int", null}, new String[]{"Integer", null}, new String[]{"int", "0"}, new String[]{"boolean", null})) // declarations
            System.out.println(c[0] + (c[1] == null ? "" : " (defaultValue " + c[1] + ")") + " -> " + missing(c[0], c[1])); // the result
    }                                                                           // end main
}                                                                               // end class
```

```text
int -> 500 (IllegalStateException: optional int parameter can't be null)
Integer -> null
int (defaultValue 0) -> 0
boolean -> false
```

**Rule:** an optional parameter is either a wrapper (`Integer page`), an `Optional<Integer>`, or has `defaultValue = "0"`. Test the request without the parameter.

---

## 40. ⚠️ A filter's "after" code is skipped when the request fails
> **In one line:** code after `chain.doFilter(...)` runs only if the call returns normally; when an exception escapes the servlet, a timing or cleanup filter without `try/finally` silently does nothing.
>
> **Picture:** "close the door behind you" written on the inside of a room that people leave through the fire exit.

```java
import java.util.*;                                                             // lists

public class FilterFinally {                                                    // why filters need finally
    static List<String> log = new ArrayList<>();                                // what happened
    static void servlet(boolean fail) { if (fail) throw new IllegalStateException("boom"); } // the rest of the chain
    static void plainFilter(boolean fail) { log.add("start timer"); servlet(fail); log.add("stop timer"); } // after-code without finally
    static void safeFilter(boolean fail) { log.add("start timer"); try { servlet(fail); } finally { log.add("stop timer"); } } // after-code in finally
    public static void main(String[] args) {                                    // entry point
        for (boolean safe : new boolean[]{false, true}) {                       // both filters
            log.clear();                                                        // fresh log
            try { if (safe) safeFilter(true); else plainFilter(true); } catch (IllegalStateException e) { log.add("container sends 500"); } // a failing request
            System.out.println((safe ? "with finally:    " : "without finally: ") + log); // what ran
        }                                                                       // end filters
    }                                                                           // end main
}                                                                               // end class
```

```text
without finally: [start timer, container sends 500]
with finally:    [start timer, stop timer, container sends 500]
```

**Rule:** anything that must always happen after the chain (stopping timers, clearing `ThreadLocal`/MDC values, releasing resources) goes in `finally`. In interceptors, use `afterCompletion`, never `postHandle`.

---

## 41. ⚠️ `/orders/` doesn't match `/orders` any more
> **In one line:** since Spring Framework 6 (Boot 3), trailing-slash matching is off, so a client calling `/api/orders/` gets 404 from an endpoint mapped to `/api/orders`.
>
> **Picture:** a door number "12" that no longer answers to "12/".

```java
import java.util.*;                                                             // lists

public class TrailingSlash {                                                    // Spring 5 vs Spring 6 matching
    static boolean matches(String pattern, String path, boolean trailingSlashMatch) { // segment comparison
        if (trailingSlashMatch && path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1); // Spring 5's lenient default
        return Arrays.equals(pattern.split("/", -1), path.split("/", -1));      // empty last segment counts
    }                                                                           // end matches
    public static void main(String[] args) {                                    // entry point
        for (String path : List.of("/api/orders", "/api/orders/"))              // two requests
            System.out.printf("%-13s Spring 5: %-5b Spring 6: %b%n", path, matches("/api/orders", path, true), matches("/api/orders", path, false)); // both rules
    }                                                                           // end main
}                                                                               // end class
```

```text
/api/orders   Spring 5: true  Spring 6: true
/api/orders/  Spring 5: true  Spring 6: false
```

**Rule:** pick one canonical URL (no trailing slash) and make clients use it; if old clients must keep working for a while, redirect or rewrite in a filter or at the proxy rather than mapping both.

---

## 42. ⚠️ An `@ExceptionHandler(Exception.class)` turns Spring's 400 and 405 into 500
> **In one line:** a catch-all handler in an advice runs before Spring's `DefaultHandlerExceptionResolver`, so type mismatches, unreadable JSON and wrong methods, which would be 400/405/415, all become your generic 500.
>
> **Picture:** a receptionist told "send every problem to the emergency ward" who now sends people with the wrong appointment time there too.

```java
import java.util.*;                                                             // maps, lists

public class CatchAllHandler {                                                  // resolver order: advices before Spring's defaults
    static final Map<String, Integer> SPRING_DEFAULTS = Map.of("MethodArgumentTypeMismatchException", 400, "HttpRequestMethodNotSupportedException", 405, "HttpMediaTypeNotSupportedException", 415); // DefaultHandlerExceptionResolver
    static int status(String exception, boolean catchAllAdvice) {               // what the client gets
        if (catchAllAdvice) return 500;                                         // ExceptionHandlerExceptionResolver runs first and matches Exception
        return SPRING_DEFAULTS.getOrDefault(exception, 500);                    // otherwise Spring's own mapping
    }                                                                           // end status
    public static void main(String[] args) {                                    // entry point
        for (String e : List.of("MethodArgumentTypeMismatchException", "HttpRequestMethodNotSupportedException", "HttpMediaTypeNotSupportedException")) // Spring's own exceptions
            System.out.printf("%-40s without catch-all: %d   with catch-all: %d%n", e, status(e, false), status(e, true)); // both setups
    }                                                                           // end main
}                                                                               // end class
```

```text
MethodArgumentTypeMismatchException      without catch-all: 400   with catch-all: 500
HttpRequestMethodNotSupportedException   without catch-all: 405   with catch-all: 500
HttpMediaTypeNotSupportedException       without catch-all: 415   with catch-all: 500
```

**Rule:** extend `ResponseEntityExceptionHandler` in your advice (it maps Spring's own exceptions to the right status with `ProblemDetail`), or enable `spring.mvc.problemdetails.enabled`, and keep the `Exception` handler as the last resort for real bugs only.

---

## 43. ⚠️ `timeout=30` in a `Duration` property means 30 milliseconds, not 30 seconds
> **In one line:** when a `Duration` value has no unit, Boot reads it as milliseconds (unless the field has `@DurationUnit`), so `30` is 0.03 seconds.
>
> **Picture:** an oven timer that reads "30" as thirty milliseconds: the cake goes in and straight back out.

```java
import java.time.Duration;                                                      // the target type
import java.util.List;                                                          // sample values

public class BareDuration {                                                     // the simple-format rule
    static Duration parse(String v) {                                           // a small version of Boot's simple style
        String t = v.trim();                                                    // spaces around the value are ignored
        if (t.matches("-?\\d+")) return Duration.ofMillis(Long.parseLong(t));    // no unit: milliseconds
        if (t.endsWith("ms")) return Duration.ofMillis(Long.parseLong(t.substring(0, t.length() - 2))); // explicit ms
        if (t.endsWith("s")) return Duration.ofSeconds(Long.parseLong(t.substring(0, t.length() - 1))); // seconds
        if (t.endsWith("m")) return Duration.ofMinutes(Long.parseLong(t.substring(0, t.length() - 1))); // minutes, not months
        return Duration.parse(t);                                               // ISO style such as PT30S
    }                                                                           // end parse
    public static void main(String[] args) {                                    // entry point
        for (String v : List.of("30", "30ms", "30s", "PT30S", "5m"))             // what people write
            System.out.printf("%-6s -> %s%n", v, parse(v));                      // Java prints durations in ISO form
    }                                                                           // end main
}                                                                               // end class
```

```text
30     -> PT0.03S
30ms   -> PT0.03S
30s    -> PT30S
PT30S  -> PT30S
5m     -> PT5M
```

**Rule:** always write the unit (`30s`, `500ms`, `PT30S`). In your own `@ConfigurationProperties`, add `@DurationUnit(ChronoUnit.SECONDS)` if the field should default to seconds.

---

## 44. ⚠️ `SHOP_TAX_RATE` is ambiguous: it reaches `shop.tax.rate` and, as a fallback, `shop.tax-rate`
> **In one line:** read on its own, every `_` in a variable becomes a `.`, so `SHOP_TAX_RATE` is the property `shop.tax.rate`; Boot also accepts it as the legacy name of `shop.tax-rate`, but only when `SHOP_TAXRATE` is missing, so prefer `SHOP_TAXRATE`.
>
> **Picture:** a nickname shared by two people in the office: the message usually reaches the one you meant, unless the other one answers first.

```java
import java.util.*;                                                             // lists

public class EnvNames {                                                         // Boot's environment-variable mapping (simplified)
    static String fromEnv(String env) {                                         // the property a variable is, read on its own
        List<String> parts = new ArrayList<>();                                 // the dotted elements
        for (String p : env.toLowerCase(Locale.ROOT).split("_"))                // every underscore separates elements
            parts.add(p.matches("\\d+") ? "[" + p + "]" : p);                   // numbers become list indexes
        return String.join(".", parts).replace(".[", "[");                      // join, keeping indexes attached
    }                                                                           // end fromEnv
    static String documented(String property) { return property.replace(".", "_").replace("-", "").replace("[", "_").replace("]", "").toUpperCase(Locale.ROOT); } // dashes removed
    static String legacy(String property) { return property.replace(".", "_").replace("-", "_").replace("[", "_").replace("]", "").toUpperCase(Locale.ROOT); }    // dashes become _
    public static void main(String[] args) {                                    // entry point
        String target = "shop.tax-rate";                                        // the property we want to set
        for (String env : List.of("SHOP_TAX_RATE", "SHOP_TAXRATE", "SHOP_SERVERS_0_HOST")) { // three env names
            String how = env.equals(documented(target)) ? "yes, documented name" : env.equals(legacy(target)) ? "yes, legacy fallback" : "no"; // which rule
            System.out.printf("%-20s is %-20s sets %s? %s%n", env, fromEnv(env), target, how); // compare
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
SHOP_TAX_RATE        is shop.tax.rate        sets shop.tax-rate? yes, legacy fallback
SHOP_TAXRATE         is shop.taxrate         sets shop.tax-rate? yes, documented name
SHOP_SERVERS_0_HOST  is shop.servers[0].host sets shop.tax-rate? no
```

**Rule:** take the property name, remove the dashes, turn dots (and indexes) into underscores and use capitals: `shop.tax-rate` → `SHOP_TAXRATE`, `shop.servers[0].host` → `SHOP_SERVERS_0_HOST`. Treat `SHOP_TAX_RATE` as a legacy spelling that loses to `SHOP_TAXRATE`.

---

## 45. ⚠️ One list entry in a higher source wipes out the whole list from the file
> **In one line:** lists are not merged: if the command line or the environment sets `shop.admins[0]`, every entry from `application.yml` is gone, not just the first one (maps, in contrast, merge key by key).
>
> **Picture:** handing the waiter a new menu with one dish on it: the old menu is taken away entirely, not updated.

```java
import java.util.*;                                                             // lists and maps

public class ListReplace {                                                      // list vs map binding across sources
    public static void main(String[] args) {                                    // entry point
        List<String> fileAdmins = List.of("ana", "bo", "cy");                   // application.yml has three admins
        List<String> envAdmins = List.of("root");                               // SHOP_ADMINS_0=root in the environment
        List<String> bound = envAdmins.isEmpty() ? fileAdmins : envAdmins;      // the highest source owns the whole list
        System.out.println("admins = " + bound);                                // what the bean receives

        Map<String, Integer> limits = new TreeMap<>(Map.of("orders", 10, "carts", 5)); // the file's map (sorted for printing)
        limits.putAll(Map.of("orders", 99));                                    // the environment changes one key only
        System.out.println("limits = " + limits);                               // the other keys survive
    }                                                                           // end main
}                                                                               // end class
```

```text
admins = [root]
limits = {carts=5, orders=99}
```

**Rule:** when you override a list from outside, write every entry you want (`SHOP_ADMINS_0`, `SHOP_ADMINS_1`, ...), or use a comma-separated single value (`SHOP_ADMINS=ana,bo,root`). Use a map when items should be overridable one by one.

---

## 46. ⚠️ A misspelled property is silently ignored
> **In one line:** Boot doesn't complain about keys nobody binds to, so `shop.tax-rat=0.2` leaves the default in place and the application starts happily with the wrong value.
>
> **Picture:** a note in the suggestion box addressed to a manager who doesn't exist: nobody reads it, and nobody tells you.

```java
import java.util.*;                                                             // maps

public class TypoKey {                                                          // binding only reads the keys it knows
    record Shop(double taxRate, int maxItems) {}                                // the @ConfigurationProperties class
    static Shop bind(Map<String, String> props) {                               // a tiny binder with defaults
        double tax = Double.parseDouble(props.getOrDefault("shop.tax-rate", "0.18")); // known key, default 0.18
        int max = Integer.parseInt(props.getOrDefault("shop.max-items", "50"));  // known key, default 50
        return new Shop(tax, max);                                              // unknown keys are never looked at
    }                                                                           // end bind
    public static void main(String[] args) {                                    // entry point
        Map<String, String> props = new LinkedHashMap<>();                      // what the file contains
        props.put("shop.tax-rat", "0.20");                                      // typo: missing the final e
        props.put("shop.max-items", "10");                                      // spelled correctly
        System.out.println(bind(props));                                        // the typo has no effect
        Set<String> known = Set.of("shop.tax-rate", "shop.max-items");          // keys the metadata knows
        for (String k : props.keySet()) if (!known.contains(k)) System.out.println("unknown key: " + k); // what an IDE or a check would flag
    }                                                                           // end main
}                                                                               // end class
```

```text
Shop[taxRate=0.18, maxItems=10]
unknown key: shop.tax-rat
```

**Rule:** add `spring-boot-configuration-processor` so the IDE warns about unknown keys, put `@Validated` with constraints such as `@NotNull` on the properties class for required values, and check `/actuator/configprops` to see what was actually bound.

---

## 47. ⚠️ `this.method()` skips `@Transactional`, `@Async` and `@Cacheable`
> **In one line:** the annotation works through a proxy that sits *in front of* the bean, so a call from one of the bean's own methods to another never passes through it.
>
> **Picture:** a receptionist who logs calls from outside; when the boss talks to himself, nobody logs anything.

```java
import java.lang.reflect.Proxy;                                                 // the proxy
import java.util.List;                                                          // rows

public class SelfCall {                                                         // the trap in ten lines
    interface Importer { void importAll(List<String> rows); void importOne(String row); } // the bean's interface
    static class RealImporter implements Importer {                             // the real bean
        public void importAll(List<String> rows) { for (String r : rows) importOne(r); } // this.importOne(...)
        public void importOne(String row) { System.out.println("  import " + row); } // meant to be @Transactional
    }                                                                           // end RealImporter
    public static void main(String[] args) {                                    // entry point
        Importer real = new RealImporter();                                     // the bean
        Importer proxy = (Importer) Proxy.newProxyInstance(Importer.class.getClassLoader(), new Class<?>[]{Importer.class}, // what others receive
            (p, m, a) -> { if (m.getName().equals("importOne")) System.out.println("  [tx] " + m.getName()); return m.invoke(real, a); }); // advice on importOne
        System.out.println("caller -> importOne:");                             // through the proxy
        proxy.importOne("r1");                                                  // advised
        System.out.println("caller -> importAll -> this.importOne:");           // the trap
        proxy.importAll(List.of("r2", "r3"));                                   // not advised
    }                                                                           // end main
}                                                                               // end class
```

```text
caller -> importOne:
  [tx] importOne
  import r1
caller -> importAll -> this.importOne:
  import r2
  import r3
```

**Rule:** put the annotated method in a different bean and call it through the injected reference. Self-injection (`@Lazy` or `ObjectProvider`) works but reads oddly.

---

## 48. ⚠️ A `final` method on a CGLIB-proxied bean runs on the empty proxy
> **In one line:** a class-based proxy can't override a `final` method, so the call runs on the proxy object itself, whose fields were never set: no advice, and often a `NullPointerException`.
>
> **Picture:** a stunt double asked to do a scene that can't be re-shot: he plays it himself, without the real actor's props.

```java
public class FinalOnProxy {                                                     // what CGLIB's subclass does with final methods
    static class Repo { String name() { return "main-db"; } }                   // a dependency
    static class Inventory {                                                    // the bean class
        protected final Repo repo;                                              // set by the constructor
        Inventory(Repo repo) { this.repo = repo; }                              // constructor injection
        String reserve(String sku) { return sku + " in " + repo.name(); }       // overridable
        final String describe() { return "inventory in " + repo.name(); }       // final: not overridable
    }                                                                           // end Inventory
    static class InventoryProxy extends Inventory {                             // a hand-written CGLIB-style proxy
        final Inventory target;                                                 // the real bean
        InventoryProxy(Inventory target) { super(null); this.target = target; } // its own repo stays null (Objenesis skips constructors entirely)
        @Override String reserve(String sku) { System.out.println("  [tx] reserve"); return target.reserve(sku); } // advised
    }                                                                           // end InventoryProxy
    public static void main(String[] args) {                                    // entry point
        Inventory bean = new InventoryProxy(new Inventory(new Repo()));         // what others receive
        System.out.println(bean.reserve("sku-1"));                              // through the advice
        try { System.out.println(bean.describe()); }                            // the final method
        catch (NullPointerException e) { System.out.println("describe(): NullPointerException"); } // ran on the proxy's empty field
    }                                                                           // end main
}                                                                               // end class
```

```text
  [tx] reserve
sku-1 in main-db
describe(): NullPointerException
```

**Rule:** methods that carry `@Transactional`, `@Async`, `@Cacheable` or `@PreAuthorize`, and the classes that declare them, must not be `final` (in Kotlin use the `kotlin-spring` plugin).

---

## 49. ⚠️ A prototype injected into a singleton is created only once
> **In one line:** injection happens once, when the singleton is built, so a `@Scope("prototype")` dependency is effectively shared by every caller of that singleton.
>
> **Picture:** a theatre that prints one programme for the first visitor and then hands the same copy to everyone.

```java
import java.util.*;                                                             // lists
import java.util.function.Supplier;                                             // stands in for ObjectProvider

public class PrototypeTrap {                                                    // the trap and the fix
    static int made = 0;                                                        // carts created
    static class Cart { final int id = ++made; final List<String> items = new ArrayList<>(); } // a prototype
    public static void main(String[] args) {                                    // entry point
        Supplier<Cart> container = Cart::new;                                   // the container's prototype factory
        Cart injected = container.get();                                        // injected once into the singleton
        for (String user : List.of("ana", "bo")) {                              // two requests
            injected.items.add(user);                                           // the trap: one cart for all
            Cart fresh = container.get(); fresh.items.add(user);                // the fix: ObjectProvider.getObject()
            System.out.println(user + ": injected cart #" + injected.id + " " + injected.items + ", provider cart #" + fresh.id + " " + fresh.items); // compare
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
ana: injected cart #1 [ana], provider cart #2 [ana]
bo: injected cart #1 [ana, bo], provider cart #3 [bo]
```

**Rule:** inject `ObjectProvider<Cart>` and call `getObject()` each time, or use a `@Lookup` method or a scoped proxy. Better still, keep per-user state out of beans.

---

## 50. ⚠️ `@Primary` beats a perfectly named parameter
> **In one line:** naming a constructor parameter `istClock` doesn't select the `istClock` bean if another bean of the type is `@Primary`, because Spring checks `@Primary` before parameter names; only `@Qualifier` filters first.
>
> **Picture:** the casting director gives the role to the star with top billing, even though another actor's name is already written in the script.

```java
import java.util.*;                                                             // lists

public class PrimaryVsName {                                                    // determineAutowireCandidate, the relevant steps
    record Bean(String name, boolean primary) {}                                // two Clock beans
    static String pick(List<Bean> beans, String param, String qualifier) {      // one injection point
        List<Bean> c = beans.stream().filter(b -> qualifier == null || b.name().equals(qualifier)).toList(); // the qualifier filters first
        if (c.size() == 1) return c.get(0).name();                              // a single candidate
        for (Bean b : c) if (b.primary()) return b.name();                      // @Primary next
        for (Bean b : c) if (b.name().equals(param)) return b.name();           // the parameter name only after that
        return "NoUniqueBeanDefinitionException";                               // undecided
    }                                                                           // end pick
    public static void main(String[] args) {                                    // entry point
        List<Bean> clocks = List.of(new Bean("utcClock", true), new Bean("istClock", false)); // utcClock is @Primary
        System.out.println("Clock istClock                       -> " + pick(clocks, "istClock", null)); // the name loses
        System.out.println("@Qualifier(\"istClock\") Clock clock   -> " + pick(clocks, "clock", "istClock")); // the qualifier wins
    }                                                                           // end main
}                                                                               // end class
```

```text
Clock istClock                       -> utcClock
@Qualifier("istClock") Clock clock   -> istClock
```

**Rule:** select specific beans with `@Qualifier` (or a custom qualifier annotation), never with parameter names: a rename or a new `@Primary` silently changes what gets injected.

---

## 51. ⚠️ `@Size`, `@Email`, `@Pattern` and `@Min` all accept `null`
> **In one line:** only `@NotNull`, `@NotEmpty` and `@NotBlank` reject a missing value; every other constraint returns "valid" for `null`, so a required field needs one of the three as well.
>
> **Picture:** a bouncer who checks the age on every ID he's shown, and waves through people who show no ID at all.

```java
import java.util.*;                                                             // lists

public class NullPasses {                                                       // Hibernate Validator's null rule
    static boolean size(String s, int min, int max) { return s == null || (s.length() >= min && s.length() <= max); } // @Size: null is valid
    static boolean pattern(String s, String rx) { return s == null || s.matches(rx); } // @Pattern: null is valid
    static boolean notBlank(String s) { return s != null && !s.trim().isEmpty(); } // @NotBlank: null is invalid

    public static void main(String[] args) {                                    // entry point
        for (String v : Arrays.asList("SHOE-1234", "x", null)) {                // a good value, a bad one, a missing one
            System.out.println(v + ": @Size(2,20)=" + size(v, 2, 20) + " @Pattern=" + pattern(v, "SHOE-\\d{4}") // the optional rules
                    + " @NotBlank=" + notBlank(v));                             // the required rule
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
SHOE-1234: @Size(2,20)=true @Pattern=true @NotBlank=true
x: @Size(2,20)=false @Pattern=false @NotBlank=true
null: @Size(2,20)=true @Pattern=true @NotBlank=false
```

**Rule:** for every required field, add `@NotNull` (objects, numbers), `@NotBlank` (text) or `@NotEmpty` (collections) next to the shape rules.

---

## 52. ⚠️ A list of objects without `@Valid` is never looked inside
> **In one line:** constraints on `Line.quantity` run only if the `lines` field (or its type argument) has `@Valid`; without it, `quantity: 0` reaches the database while the request "passes validation".
>
> **Picture:** a customs officer who checks the suitcase's label but never opens it.

```java
import java.util.*;                                                             // lists

public class NoCascade {                                                        // what @Valid changes
    record Line(String sku, int quantity) {}                                    // has @Min(1) on quantity
    static List<String> validate(List<Line> lines, boolean cascade) {           // the Order's lines field
        List<String> errors = new ArrayList<>();                                // violations
        if (lines.isEmpty()) errors.add("lines: must not be empty");            // @NotEmpty on the field itself always runs
        if (cascade) for (int i = 0; i < lines.size(); i++)                     // only with @Valid
            if (lines.get(i).quantity() < 1) errors.add("lines[" + i + "].quantity: must be greater than or equal to 1"); // @Min(1)
        return errors;                                                          // the result
    }                                                                           // end validate

    public static void main(String[] args) {                                    // entry point
        List<Line> lines = List.of(new Line("SHOE-1234", 2), new Line("SHOE-5678", 0)); // the second line is bad
        System.out.println("without @Valid: " + validate(lines, false));        // nothing reported
        System.out.println("with @Valid:    " + validate(lines, true));         // the real error
    }                                                                           // end main
}                                                                               // end class
```

```text
without @Valid: []
with @Valid:    [lines[1].quantity: must be greater than or equal to 1]
```

**Rule:** write `@Valid` on every field that holds another constrained object (`@Valid Address address`, `List<@Valid Line> lines`), and keep a test with a bad nested value that expects the nested path.

---

## 53. ⚠️ A custom validation group skips every ungrouped (Default) constraint
> **In one line:** `@Validated(OnUpdate.class)` runs only constraints in `OnUpdate`; a plain `@NotBlank` belongs to `Default` and is silently skipped, unless `OnUpdate extends Default`.
>
> **Picture:** a night-shift guard who checks only the doors on the night list; the doors on the general list stay unchecked.

```java
import java.util.*;                                                             // sets and maps

public class DefaultTrap {                                                      // group selection
    static List<String> runs(Map<String, String> constraints, String requested, boolean extendsDefault) { // field -> group
        Set<String> active = new HashSet<>(List.of(requested));                 // the requested group
        if (extendsDefault) active.add("Default");                              // OnUpdate extends Default
        List<String> out = new ArrayList<>();                                   // constraints that run
        constraints.forEach((field, group) -> { if (active.contains(group)) out.add(field); }); // in a shared group
        return out;                                                             // the result
    }                                                                           // end runs

    public static void main(String[] args) {                                    // entry point
        Map<String, String> c = new LinkedHashMap<>();                          // in declaration order
        c.put("id (@NotNull, groups = OnUpdate)", "OnUpdate");                  // grouped
        c.put("customer (@NotBlank)", "Default");                               // ungrouped
        System.out.println("interface OnUpdate {}                 runs " + runs(c, "OnUpdate", false)); // the trap
        System.out.println("interface OnUpdate extends Default {} runs " + runs(c, "OnUpdate", true)); // the fix
    }                                                                           // end main
}                                                                               // end class
```

```text
interface OnUpdate {}                 runs [id (@NotNull, groups = OnUpdate)]
interface OnUpdate extends Default {} runs [id (@NotNull, groups = OnUpdate), customer (@NotBlank)]
```

**Rule:** declare `interface OnCreate extends Default {}` (and the same for `OnUpdate`), or pass both groups: `@Validated({OnUpdate.class, Default.class})`. Test create and update separately.

---

## 54. ⚠️ The first advice by `@Order` wins, not the most specific handler
> **In one line:** Spring asks each `@ControllerAdvice` in order and stops at the first that has *any* matching handler, so a high-priority advice with a catch-all `Exception` handler hides a perfect `OrderNotFoundException` handler in a later advice.
>
> **Picture:** asking departments in a fixed order; the first one that says "I can deal with that" gets your case, even if the specialist sits next door.

```java
import java.util.*;                                                             // lists and maps

public class FirstAdviceWins {                                                  // ExceptionHandlerExceptionResolver's loop
    static final Map<String, String> PARENT = Map.of("OrderNotFoundException", "RuntimeException", "RuntimeException", "Exception"); // a hierarchy

    static int depth(String c, String handler) {                                // steps up, or -1
        for (int d = 0; c != null; d++, c = PARENT.get(c)) if (c.equals(handler)) return d; // walk up
        return -1;                                                              // no match
    }                                                                           // end depth

    record Advice(String name, int order, List<String> handlers) {}             // an advice bean

    static String pick(List<Advice> advices, String ex) {                       // the search
        List<Advice> sorted = new ArrayList<>(advices);                         // copy
        sorted.sort(Comparator.comparingInt(Advice::order));                    // @Order: lowest first
        for (Advice a : sorted) {                                               // each advice
            String best = null; int bd = Integer.MAX_VALUE;                     // closest inside this advice
            for (String h : a.handlers()) { int d = depth(ex, h); if (d >= 0 && d < bd) { best = h; bd = d; } } // compare
            if (best != null) return a.name() + "." + best;                     // first advice with a match wins
        }                                                                       // end advices
        return "none";                                                          // unhandled
    }                                                                           // end pick

    public static void main(String[] args) {                                    // entry point
        Advice generic = new Advice("GlobalAdvice", Ordered.HIGHEST, List.of("Exception")); // catch-all, high priority
        Advice orders = new Advice("OrderAdvice", 0, List.of("OrderNotFoundException")); // the specialist
        System.out.println("generic first: " + pick(List.of(generic, orders), "OrderNotFoundException")); // the trap
        Advice genericLast = new Advice("GlobalAdvice", Ordered.LOWEST, List.of("Exception")); // the fix
        System.out.println("generic last:  " + pick(List.of(genericLast, orders), "OrderNotFoundException")); // the specialist answers
    }                                                                           // end main

    interface Ordered { int HIGHEST = Integer.MIN_VALUE, LOWEST = Integer.MAX_VALUE; } // like Spring's Ordered constants
}                                                                               // end class
```

```text
generic first: GlobalAdvice.Exception
generic last:  OrderAdvice.OrderNotFoundException
```

**Rule:** keep one global advice, or give the catch-all advice `@Order(Ordered.LOWEST_PRECEDENCE)` and specific advice higher priority. Inside one advice the closest type wins, so a single advice class avoids the problem.


---

## 55. ⚠️ A checked exception inside `@Transactional` commits
> **In one line:** by default Spring rolls back only for `RuntimeException` and `Error`; a checked exception (`extends Exception`) leaves the method with an exception *and* commits everything it wrote.
>
> **Picture:** a cashier who hears "card declined" but still hands over the shopping, because the rule book only mentions "fire alarm" as a reason to take it back.

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // lists

public class CheckedCommits {                                                   // Spring's default rollback rule on real SQLite
    static class PaymentDeclined extends Exception {                            // a checked exception
        PaymentDeclined(String m) { super(m); }                                 // message
    }                                                                           // end class

    static void placeOrder(Connection con, int id) throws Exception {           // the @Transactional method body
        try (PreparedStatement ps = con.prepareStatement("INSERT INTO orders (id) VALUES (?)")) { ps.setInt(1, id); ps.executeUpdate(); } // the write
        if (id == 1) throw new PaymentDeclined("card declined");                // checked
        if (id == 2) throw new IllegalStateException("out of stock");           // unchecked
    }                                                                           // end placeOrder

    static void proxy(Connection con, int id, boolean rollbackForException) throws SQLException { // what TransactionInterceptor does
        try {                                                                   // around the method
            placeOrder(con, id);                                                // call the target
            con.commit(); System.out.println("order " + id + ": returned -> COMMIT"); // normal return
        } catch (Exception e) {                                                 // something escaped
            boolean rb = e instanceof RuntimeException || rollbackForException; // the default rule (Error is also rolled back)
            if (rb) con.rollback(); else con.commit();                          // the decision
            System.out.println("order " + id + ": " + e.getClass().getSimpleName() + " -> " + (rb ? "ROLLBACK" : "COMMIT")); // what happened
        }                                                                       // end catch
    }                                                                           // end proxy

    public static void main(String[] args) throws Exception {                   // entry point
        try (Connection con = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // real SQLite
            try (Statement st = con.createStatement()) { st.executeUpdate("CREATE TABLE orders (id INTEGER PRIMARY KEY)"); } // the table
            con.setAutoCommit(false);                                           // transactions on
            proxy(con, 1, false); proxy(con, 2, false); proxy(con, 3, true);    // checked, unchecked, checked with rollbackFor
            try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT id FROM orders ORDER BY id")) { // what was kept
                List<Integer> ids = new ArrayList<>();                          // collect
                while (rs.next()) ids.add(rs.getInt(1));                        // each row
                System.out.println("rows in orders: " + ids);                   // the result
            }                                                                   // end query
        }                                                                       // close
    }                                                                           // end main
}                                                                               // end class
```

```text
order 1: PaymentDeclined -> COMMIT
order 2: IllegalStateException -> ROLLBACK
order 3: returned -> COMMIT
rows in orders: [1, 3]
```

**Rule:** declare `@Transactional(rollbackFor = Exception.class)` on methods that can throw checked exceptions, or make your business exceptions extend `RuntimeException`. (Since Spring 6.2, `@EnableTransactionManagement(rollbackOn = RollbackOn.ALL_EXCEPTIONS)` changes the default for the whole application.) Order 3 above is a normal success, so it commits either way.

---

## 56. ⚠️ Catching an inner `REQUIRED` failure doesn't save the transaction
> **In one line:** the inner method joined the outer transaction, so its exception marked the *shared* transaction rollback-only; the outer `try/catch` swallows the exception, but the commit turns into a rollback and throws `UnexpectedRollbackException`.
>
> **Picture:** one shared bank transfer form: a clerk who tears it in half in the back office can't be undone by the front desk smiling and saying "never mind".

```java
import java.util.*;                                                             // lists

public class CaughtInner {                                                      // the rollback-only mark
    static class Tx { boolean rollbackOnly; List<String> rows = new ArrayList<>(); } // one physical transaction
    static Tx current;                                                          // the bound transaction
    static List<String> table = new ArrayList<>();                              // committed rows

    static void auditRequired(boolean requiresNew) {                            // @Transactional(REQUIRED or REQUIRES_NEW)
        Tx outer = current, mine = (requiresNew || outer == null) ? new Tx() : null; // join or start
        current = mine != null ? mine : outer;                                  // what the body sees
        try {                                                                   // the body
            current.rows.add("audit");                                          // a write
            throw new IllegalStateException("audit service down");              // unchecked failure
        } catch (RuntimeException e) {                                          // the interceptor sees it
            if (mine == null) outer.rollbackOnly = true;                        // participating: mark the shared tx
            current = outer;                                                    // resume the caller's transaction
            throw e;                                                            // rethrow to the caller
        }                                                                       // end catch
    }                                                                           // end auditRequired

    static void placeOrder(boolean requiresNew) {                               // @Transactional on the outer method
        current = new Tx(); Tx mine = current; table.clear();                   // begin
        mine.rows.add("order");                                                 // the main write
        try { auditRequired(requiresNew); }                                     // the inner call
        catch (RuntimeException e) { System.out.println("  caught: " + e.getMessage()); } // "it's only the audit"
        current = null;                                                         // the method returns normally
        if (mine.rollbackOnly) System.out.println("  commit -> UnexpectedRollbackException, table=" + table); // the surprise
        else { table.addAll(mine.rows); System.out.println("  commit -> OK, table=" + table); } // a real commit
    }                                                                           // end placeOrder

    public static void main(String[] args) {                                    // entry point
        System.out.println("inner REQUIRED:"); placeOrder(false);               // joined
        System.out.println("inner REQUIRES_NEW:"); placeOrder(true);            // separate transaction
    }                                                                           // end main
}                                                                               // end class
```

```text
inner REQUIRED:
  caught: audit service down
  commit -> UnexpectedRollbackException, table=[]
inner REQUIRES_NEW:
  caught: audit service down
  commit -> OK, table=[order]
```

**Rule:** if a failure inside a call must not cancel the caller's work, run that call in its own transaction (`REQUIRES_NEW`, or `NESTED` with a JDBC savepoint) or don't make it transactional, and never "fix" an `UnexpectedRollbackException` by catching more. Remember that `REQUIRES_NEW` needs a second connection.

---

## 57. ⚠️ Delete-then-insert with the same unique key fails at flush
> **In one line:** Hibernate flushes inserts before deletes whatever order the code ran them, so removing a row and persisting a replacement with the same unique value hits the unique constraint.
>
> **Picture:** a receptionist who books the new guest into room 12 before checking the old guest out, then finds the room still occupied.

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // lists

public class DeleteThenInsert {                                                 // Hibernate's flush order on real SQLite
    record Action(String kind, String sql, Object... params) {}                 // a queued statement

    static void flush(Connection con, List<Action> queue) throws SQLException { // inserts, updates, deletes
        for (String kind : List.of("insert", "update", "delete"))               // fixed order
            for (Action a : queue)                                              // each pending action
                if (a.kind().equals(kind)) try (PreparedStatement ps = con.prepareStatement(a.sql())) { // that kind now
                    for (int i = 0; i < a.params().length; i++) ps.setObject(i + 1, a.params()[i]); // bind
                    ps.executeUpdate(); System.out.println("  " + a.kind() + " " + Arrays.toString(a.params())); // run and log
                }                                                               // close
        queue.clear();                                                          // nothing pending
    }                                                                           // end flush

    static void replace(Connection con, boolean flushAfterRemove) throws SQLException { // remove(old); persist(new)
        List<Action> q = new ArrayList<>();                                     // the action queue
        try {                                                                   // the transaction
            q.add(new Action("delete", "DELETE FROM users WHERE id = ?", 1));   // em.remove(old)
            if (flushAfterRemove) flush(con, q);                                // the fix
            q.add(new Action("insert", "INSERT INTO users (id, email) VALUES (?, ?)", 2, "ana@shop.in")); // em.persist(new)
            flush(con, q); con.commit(); System.out.println("  COMMIT");        // commit
        } catch (SQLException e) {                                              // the constraint
            System.out.println("  failed: " + e.getMessage()); con.rollback(); System.out.println("  ROLLBACK"); // undone
        }                                                                       // end try
    }                                                                           // end replace

    public static void main(String[] args) throws Exception {                   // entry point
        try (Connection con = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // real SQLite
            try (Statement st = con.createStatement()) {                        // setup
                st.executeUpdate("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT UNIQUE)"); // a unique key
                st.executeUpdate("INSERT INTO users VALUES (1, 'ana@shop.in')"); // the old row
            }                                                                   // end setup
            con.setAutoCommit(false);                                           // transactions on
            System.out.println("remove + persist:"); replace(con, false);       // the trap
            System.out.println("remove + flush + persist:"); replace(con, true); // the fix
        }                                                                       // close
    }                                                                           // end main
}                                                                               // end class
```

```text
remove + persist:
  failed: UNIQUE constraint failed: users.email
  ROLLBACK
remove + flush + persist:
  delete [1]
  insert [2, ana@shop.in]
  COMMIT
```

**Rule:** call `em.flush()` (or `saveAndFlush`/`flush()` in Spring Data) right after the delete when the replacement reuses a unique value, or update the existing row instead of deleting and re-inserting it.

---

## 58. ⚠️ `@ManyToOne` is EAGER by default and causes N+1 by itself
> **In one line:** to-one associations default to `FetchType.EAGER`; a JPQL query for orders then runs one extra query per distinct customer, even if the code never touches `order.getCustomer()`.
>
> **Picture:** ordering one book and the shop insists on also posting you the author's biography, one parcel per author.

```java
import java.util.*;                                                             // collections

public class EagerToOne {                                                       // counting queries for a JPQL load
    public static void main(String[] args) {                                    // entry point
        int[] customerOfOrder = {1, 2, 1, 3, 4, 2, 5, 6, 7, 8};                 // 10 orders, 8 distinct customers
        for (String fetch : List.of("EAGER (default)", "LAZY", "LAZY + join fetch")) { // three mappings
            int queries = 1;                                                    // select o from Order o
            Set<Integer> loaded = new HashSet<>();                              // customers in the persistence context
            if (fetch.startsWith("EAGER"))                                      // JPQL ignores the mapping, then fills it
                for (int c : customerOfOrder) if (loaded.add(c)) queries++;     // one select per new customer
            if (fetch.endsWith("join fetch")) for (int c : customerOfOrder) loaded.add(c); // same query brings them
            System.out.println(fetch + ": " + queries + (queries == 1 ? " query" : " queries") + ", customers loaded: " + loaded.size() + " (code never touched a customer)"); // the count
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
EAGER (default): 9 queries, customers loaded: 8 (code never touched a customer)
LAZY: 1 query, customers loaded: 0 (code never touched a customer)
LAZY + join fetch: 1 query, customers loaded: 8 (code never touched a customer)
```

**Rule:** write `@ManyToOne(fetch = FetchType.LAZY)` and `@OneToOne(fetch = FetchType.LAZY)` on every to-one association, then fetch what each use case needs with `join fetch`, `@EntityGraph` or a DTO query. `findById` (`em.find`) can join an EAGER association in one query; the extra queries come from JPQL and derived queries.


---

## 59. ⚠️ Offset pagination shows a row twice when data arrives
> **In one line:** `LIMIT 3 OFFSET 3` counts positions in today's order, so one new row at the top pushes an already-seen row onto page 2; keyset pagination ("after the last row I saw") doesn't move.
>
> **Picture:** counting "skip the first three" in a queue while someone joins at the front: you meet the third person again.

```java
import java.util.*;                                                             // lists

public class OffsetRepeats {                                                    // page 1, a new row, page 2
    public static void main(String[] args) {                                    // entry point
        List<Integer> feed = new ArrayList<>(List.of(9, 8, 7, 6, 5, 4));         // newest first
        List<Integer> page1 = new ArrayList<>(feed.subList(0, 3));              // LIMIT 3 OFFSET 0
        feed.add(0, 10);                                                        // a new post arrives at the top
        List<Integer> offsetPage2 = feed.subList(3, 6);                         // LIMIT 3 OFFSET 3
        int last = page1.get(2);                                                // the keyset cursor: last id seen
        List<Integer> keysetPage2 = feed.stream().filter(id -> id < last).limit(3).toList(); // WHERE id < ? LIMIT 3
        System.out.println("page 1:          " + page1);                        // what the user saw
        System.out.println("offset page 2:   " + offsetPage2 + "  <- 7 again"); // the repeat
        System.out.println("keyset page 2:   " + keysetPage2);                  // continues correctly
    }                                                                           // end main
}                                                                               // end class
```

```text
page 1:          [9, 8, 7]
offset page 2:   [7, 6, 5]  <- 7 again
keyset page 2:   [6, 5, 4]
```

**Rule:** use keyset (cursor) pagination for feeds, infinite scroll and exports; keep offset for small admin tables with page numbers. Put a unique column (`id`) in both the sort and the cursor.

---

## 60. ⚠️ A "copy non-null fields" PATCH can never clear a field
> **In one line:** once the body is bound into a DTO, `{"phone": null}` and `{}` both give `phone == null`, so "remove my phone" is silently ignored; merge-patch semantics need to know whether the key was present.
>
> **Picture:** an eraser that only works on boxes you've already written in, so a box can never be made blank.

```java
import java.util.*;                                                             // maps

public class PatchCantClear {                                                   // absent vs null
    public static void main(String[] args) {                                    // entry point
        Map<String, String> stored = new LinkedHashMap<>(Map.of("name", "Asha")); // the customer
        stored.put("phone", "98400");                                           // with a phone (insertion order kept)
        Map<String, String> body = new HashMap<>(); body.put("phone", null);    // PATCH {"phone": null}

        Map<String, String> copyNonNull = new LinkedHashMap<>(stored);          // the common handler
        body.forEach((k, v) -> { if (v != null) copyNonNull.put(k, v); });      // nulls skipped
        Map<String, String> mergePatch = new LinkedHashMap<>(stored);           // RFC 7396
        body.forEach((k, v) -> { if (v == null) mergePatch.remove(k); else mergePatch.put(k, v); }); // null removes

        System.out.println("copy non-null: " + copyNonNull + "  <- phone still there"); // the bug
        System.out.println("merge patch:   " + mergePatch);                     // what the client asked for
    }                                                                           // end main
}                                                                               // end class
```

```text
copy non-null: {name=Asha, phone=98400}  <- phone still there
merge patch:   {name=Asha}
```

**Rule:** for partial updates, read the body as a JSON tree (or three-state fields) so "absent" and "null" differ, apply merge-patch rules, then validate the merged result. Add a test that clears a field.

---

## 61. ⚠️ Spring Data's `?sort=` isn't validated for you
> **In one line:** `Pageable`/`Sort` carry whatever property names the client typed; Spring Data's reference says applications must verify them, or clients can sort by hidden fields, cause errors, or force slow scans.
>
> **Picture:** a waiter who writes down any instruction the customer says, including "and bring me the staff rota".

```java
import java.util.*;                                                             // collections

public class SortNotValidated {                                                 // pass-through vs whitelist
    static final Map<String, String> ALLOWED = Map.of("createdAt", "created_at", "total", "total"); // API name -> column

    static String passThrough(String prop) { return "ORDER BY " + prop + ", id"; } // what an unchecked Sort amounts to

    static String whitelisted(String prop) {                                    // the fix
        String col = ALLOWED.get(prop);                                         // known?
        return col == null ? "400 cannot sort by '" + prop + "'" : "ORDER BY " + col + ", id"; // reject or map
    }                                                                           // end whitelisted

    public static void main(String[] args) {                                    // entry point
        for (String p : List.of("total", "internalScore", "passwordHash"))      // a normal, a hidden and a secret property
            System.out.printf("sort=%-14s pass-through: %-28s whitelist: %s%n", p, passThrough(p), whitelisted(p)); // compare
    }                                                                           // end main
}                                                                               // end class
```

```text
sort=total          pass-through: ORDER BY total, id           whitelist: ORDER BY total, id
sort=internalScore  pass-through: ORDER BY internalScore, id   whitelist: 400 cannot sort by 'internalScore'
sort=passwordHash   pass-through: ORDER BY passwordHash, id    whitelist: 400 cannot sort by 'passwordHash'
```

**Rule:** map allowed API sort names to columns, reject everything else with `400`, add a default sort and an `id` tie-breaker, and index the sortable columns.

---

## 62. ⚠️ JSON numbers: money as double and 64-bit ids lose precision
> **In one line:** `0.1 + 0.2` is `0.30000000000000004` in binary floating point, and a JavaScript client parses every JSON number as a double, so ids above 2^53 silently change.
>
> **Picture:** a ruler marked only in eighths of an inch: perfect for some lengths, slightly off for most.

```java
import java.math.BigDecimal;                                                    // exact money

public class JsonNumbers {                                                      // what clients really get
    public static void main(String[] args) {                                    // entry point
        System.out.println("double:     " + (0.1 + 0.2));                       // a binary fraction
        System.out.println("BigDecimal: " + new BigDecimal("0.1").add(new BigDecimal("0.2"))); // exact
        long id = 9_007_199_254_740_993L;                                       // 2^53 + 1
        System.out.println("id in Java: " + id + ", in JavaScript: " + (long) (double) id); // rounded by the client
    }                                                                           // end main
}                                                                               // end class
```

```text
double:     0.30000000000000004
BigDecimal: 0.3
id in Java: 9007199254740993, in JavaScript: 9007199254740992
```

**Rule:** send money as a decimal string with a currency (or integer minor units), send 64-bit ids as strings, and keep `BigDecimal` for money on the server.


---

## 63. ⚠️ `hasRole("ADMIN")` needs the authority `ROLE_ADMIN`, and JWT scopes become `SCOPE_x`
> **In one line:** `hasRole("X")` silently adds the `ROLE_` prefix, `hasAuthority("X")` doesn't, and a resource server turns the token's `scope` claim into `SCOPE_` authorities, so roles from a token never match `hasRole` until you map them.
>
> **Picture:** a door that reads "ROLE_" plus whatever you name, while the badge printer wrote just "ADMIN".

```java
import java.util.*;                                                             // collections

public class RolePrefix {                                                       // what hasRole and hasAuthority really compare
    static boolean hasRole(Set<String> a, String r) { return a.contains("ROLE_" + r); } // adds the prefix
    static boolean hasAuthority(Set<String> a, String x) { return a.contains(x); }      // exact string

    public static void main(String[] args) {                                    // entry point
        Set<String> fromDb = Set.of("ADMIN");                                   // loaded without a prefix
        Set<String> fromJwt = Set.of("SCOPE_orders.read", "SCOPE_admin");       // default scope mapping
        Set<String> mapped = Set.of("ROLE_ADMIN");                              // roles claim + authority-prefix=ROLE_
        System.out.println("db 'ADMIN',   hasRole(ADMIN):      " + hasRole(fromDb, "ADMIN"));      // false
        System.out.println("db 'ADMIN',   hasAuthority(ADMIN): " + hasAuthority(fromDb, "ADMIN")); // true
        System.out.println("jwt scopes,   hasRole(ADMIN):      " + hasRole(fromJwt, "ADMIN"));     // false
        System.out.println("jwt scopes,   hasAuthority(SCOPE_orders.read): " + hasAuthority(fromJwt, "SCOPE_orders.read")); // true
        System.out.println("mapped roles, hasRole(ADMIN):      " + hasRole(mapped, "ADMIN"));      // true
    }                                                                           // end main
}                                                                               // end class
```

```text
db 'ADMIN',   hasRole(ADMIN):      false
db 'ADMIN',   hasAuthority(ADMIN): true
jwt scopes,   hasRole(ADMIN):      false
jwt scopes,   hasAuthority(SCOPE_orders.read): true
mapped roles, hasRole(ADMIN):      true
```

**Rule:** store roles as `ROLE_X` (or use `User.withUsername(..).roles("X")`, which adds it); use `hasAuthority("SCOPE_x")` for scopes; for roles in a token set `authorities-claim-name` and `authority-prefix=ROLE_`.

---

## 64. ⚠️ A JWT is signed, not encrypted: anyone can read the claims
> **In one line:** the payload is plain base64url JSON; the signature only proves nobody changed it, so emails, internal ids or secrets in a token are readable by whoever holds it.
>
> **Picture:** a postcard with a wax seal: the seal shows it wasn't altered, but the postman can still read every word.

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.Base64;                                                        // decoding

public class JwtIsReadable {                                                    // no key needed to read a token
    public static void main(String[] args) {                                    // entry point
        String token = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhc2hhIiwiZW1haWwiOiJhc2hhQHNob3AuaW4iLCJjcmVkaXRMaW1pdCI6NTAwMDB9.c2lnbmF0dXJl"; // header.payload.signature
        String[] p = token.split("\\.");                                        // three parts
        System.out.println("header:  " + new String(Base64.getUrlDecoder().decode(p[0]), StandardCharsets.UTF_8)); // algorithm
        System.out.println("payload: " + new String(Base64.getUrlDecoder().decode(p[1]), StandardCharsets.UTF_8)); // every claim, no key used
    }                                                                           // end main
}                                                                               // end class
```

```text
header:  {"alg":"HS256"}
payload: {"sub":"asha","email":"asha@shop.in","creditLimit":50000}
```

**Rule:** put only identifiers and permissions in a JWT, never secrets or personal data you wouldn't show the user; keep tokens short-lived; use JWE (encrypted tokens) or opaque tokens if the content must stay private.

---

## 65. ⚠️ CSRF protection ignores GET, so a state-changing GET stays exposed
> **In one line:** `CsrfFilter` only checks unsafe methods (POST, PUT, PATCH, DELETE), and `SameSite=Lax` cookies still travel on top-level cross-site GET navigations, so `GET /transfer?to=evil` works for an attacker even with CSRF on.
>
> **Picture:** a bank that checks the secret code on every cheque but lets anyone phone in "please transfer" without it.

```java
import java.util.*;                                                             // collections

public class CsrfIgnoresGet {                                                   // CsrfFilter + a Lax cookie
    static String attack(String method, boolean topLevelNavigation) {           // evil.example triggers a request to bank.in
        boolean cookieSent = method.equals("GET") && topLevelNavigation;        // SameSite=Lax rule for cross-site requests
        boolean csrfChecked = !Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(method); // CsrfFilter's default matcher
        if (csrfChecked) return "403 invalid CSRF token";                       // the attacker has no token
        return cookieSent ? "200: transfer executed as the user" : "401: anonymous"; // GET passes the CSRF filter
    }                                                                           // end attack

    public static void main(String[] args) {                                    // entry point
        System.out.println("POST /transfer (auto-submitted form): " + attack("POST", true)); // blocked
        System.out.println("GET  /transfer?to=evil (link):        " + attack("GET", true));  // the hole
        System.out.println("GET  /transfer?to=evil (img tag):     " + attack("GET", false)); // Lax keeps the cookie back
    }                                                                           // end main
}                                                                               // end class
```

```text
POST /transfer (auto-submitted form): 403 invalid CSRF token
GET  /transfer?to=evil (link):        200: transfer executed as the user
GET  /transfer?to=evil (img tag):     401: anonymous
```

**Rule:** never change state on GET (or HEAD); use POST, PUT, PATCH or DELETE, which `CsrfFilter` protects, and keep `SameSite` cookies as defence in depth.

---

## 66. ⚠️ `@PreAuthorize` is skipped when a method calls another method on `this`
> **In one line:** method security lives in a proxy around the bean; `bulkCancel()` calling `this.cancel(id)` talks to the real object, so `cancel`'s check never runs.
>
> **Picture:** a guarded front door and an unguarded corridor: once you're inside one room, you can walk into the next without being checked.

```java
import java.lang.reflect.*;                                                     // a real JDK dynamic proxy
import java.util.*;                                                             // collections

public class SelfInvocationSkipsSecurity {                                      // how Spring's security proxy can be bypassed
    interface Orders { String cancel(int id); String bulkCancel(List<Integer> ids); } // the bean's interface

    static class OrdersImpl implements Orders {                                 // the real bean
        public String cancel(int id) { return "cancelled " + id; }              // imagine @PreAuthorize("hasRole('ADMIN')") here
        public String bulkCancel(List<Integer> ids) {                           // no annotation: anyone may call it
            List<String> out = new ArrayList<>();                               // results
            for (int id : ids) out.add(this.cancel(id));                        // 'this' is the real object, not the proxy
            return String.join(", ", out);                                      // joined
        }                                                                       // end bulkCancel
    }                                                                           // end OrdersImpl

    public static void main(String[] args) {                                    // entry point
        Set<String> caller = Set.of("ROLE_USER");                               // a normal user
        Orders target = new OrdersImpl();                                       // the real bean
        Orders proxy = (Orders) Proxy.newProxyInstance(Orders.class.getClassLoader(), new Class<?>[]{Orders.class}, // what Spring injects
            (p, m, a) -> {                                                      // the security interceptor
                if (m.getName().equals("cancel") && !caller.contains("ROLE_ADMIN")) return "403 AuthorizationDeniedException"; // the check
                return m.invoke(target, a);                                     // pass through to the real bean
            });                                                                 // end handler
        System.out.println("proxy.cancel(7):          " + proxy.cancel(7));     // checked: refused
        System.out.println("proxy.bulkCancel([7, 8]): " + proxy.bulkCancel(List.of(7, 8))); // inner calls unchecked
    }                                                                           // end main
}                                                                               // end class
```

```text
proxy.cancel(7):          403 AuthorizationDeniedException
proxy.bulkCancel([7, 8]): cancelled 7, cancelled 8
```

**Rule:** put the check on every public entry point (here `bulkCancel` too), or call the secured method through another bean; don't rely on an annotation on a method that is only reached through `this`.

---

## 67. ⚠️ A rolled-back JPA test can pass without ever sending the SQL
> **In one line:** JPA keeps changes in the persistence context until a flush, and `@DataJpaTest` rolls back at the end, so a `save` that would break a constraint may never reach the database; call `flush()` (or `saveAndFlush`) in the test.
>
> **Picture:** writing a cheque and tearing it up before the bank sees it: it never bounces, which proves nothing about your balance.

```java
import java.util.*;                                                             // collections

public class FlushHidesErrors {                                                 // a tiny persistence context in front of a table
    static Set<String> table = new HashSet<>();                                 // committed emails (unique)
    static List<String> pending = new ArrayList<>();                            // the persistence context: not sent yet

    static void save(String email) { pending.add(email); }                      // like repository.save: just remembered
    static void flush() {                                                       // send the SQL now
        for (String e : pending)                                                // each queued insert
            if (!table.add(e)) throw new IllegalStateException("unique email violated: " + e); // the database says no
        pending.clear();                                                        // all sent
    }                                                                           // end flush
    static void rollback() { pending.clear(); }                                 // the test transaction ends

    static String test(boolean flushInTest) {                                   // one @DataJpaTest-style test
        table = new HashSet<>(Set.of("asha@x"));                                // existing row
        try {                                                                   // the test body
            save("asha@x");                                                     // duplicate!
            if (flushInTest) flush();                                           // only if the test forces it
            return "PASSED";                                                    // no error seen
        } catch (IllegalStateException e) {                                     // the database rejected it
            return "FAILED (" + e.getMessage() + ")";                           // the bug is caught
        } finally { rollback(); }                                               // always rolled back
    }                                                                           // end test

    public static void main(String[] args) {                                    // entry point
        System.out.println("save only, rolled back: " + test(false));           // green, but wrong
        System.out.println("saveAndFlush:           " + test(true));            // the real behaviour
    }                                                                           // end main
}                                                                               // end class
```

```text
save only, rolled back: PASSED
saveAndFlush:           FAILED (unique email violated: asha@x)
```

**Rule:** in repository tests, flush after the write you're testing (`saveAndFlush`, `entityManager.flush()`), and remember that deferred constraints and commit-time behaviour still need a test that really commits.

---

## 68. ⚠️ `@Transactional` on a `RANDOM_PORT` test doesn't roll back the server's work
> **In one line:** a transaction is bound to the current thread; with a real HTTP server the request runs on a server thread in its own transaction, so it commits and the test's rollback can't undo it.
>
> **Picture:** cancelling your own shopping trolley doesn't undo what another customer already paid for at the next till.

```java
import java.util.*;                                                             // collections
import java.util.concurrent.*;                                                  // a thread pool as the "server"

public class ThreadBoundTx {                                                    // why the test transaction doesn't cover the server
    static final List<String> committed = Collections.synchronizedList(new ArrayList<>()); // the real table
    static final ThreadLocal<List<String>> tx = new ThreadLocal<>();            // like TransactionSynchronizationManager

    static void insert(String row) {                                            // a repository write
        List<String> t = tx.get();                                              // this thread's transaction, if any
        if (t != null) t.add(row); else committed.add(row);                     // buffered, or auto-committed
    }                                                                           // end insert

    public static void main(String[] args) throws Exception {                   // entry point
        ExecutorService server = Executors.newSingleThreadExecutor();           // the HTTP server's worker thread
        tx.set(new ArrayList<>());                                              // @Transactional test: begin on the test thread
        insert("row from MockMvc-style call");                                  // MockMvc runs the controller on this thread
        server.submit(() -> insert("row from real HTTP call")).get();           // RANDOM_PORT: runs on the server thread
        tx.remove();                                                            // end of test: roll back this thread's work
        server.shutdown();                                                      // stop the worker
        System.out.println("left in the table after rollback: " + committed);   // what the next test will see
    }                                                                           // end main
}                                                                               // end class
```

```text
left in the table after rollback: [row from real HTTP call]
```

**Rule:** with `MockMvc` (same thread) a `@Transactional` test rolls back; with `RANDOM_PORT` or `DEFINED_PORT`, clean up explicitly (`@Sql` cleanup scripts, deleting in `@AfterEach`, or a fresh container) and never rely on the rollback.

---

## 69. ⚠️ Every different `@MockitoBean` set starts a new Spring context
> **In one line:** the test context cache key includes the bean overrides, so ten test classes that each mock a slightly different set of beans start ten contexts, and the suite becomes slow.
>
> **Picture:** a hotel that rebuilds a room from scratch for every guest who wants one different pillow.

```java
import java.util.*;                                                             // collections

public class MockSetsAndCache {                                                 // count contexts per distinct configuration
    record Key(String config, Set<String> mocks, String profile) {}            // simplified MergedContextConfiguration

    static int contexts(List<Key> classes) {                                    // run the test classes in order
        Set<Key> cache = new HashSet<>();                                       // unlimited cache for this demo
        for (Key k : classes) cache.add(k);                                     // a new key means a new context
        return cache.size();                                                    // contexts started
    }                                                                           // end contexts

    public static void main(String[] args) {                                    // entry point
        List<Key> adHoc = List.of(                                              // each class mocks what it fancies
            new Key("App", Set.of("Mailer"), "test"),                           // class 1
            new Key("App", Set.of("Mailer", "Clock"), "test"),                  // class 2
            new Key("App", Set.of("PaymentGateway"), "test"),                   // class 3
            new Key("App", Set.of("Clock", "Mailer"), "test"),                  // class 4: same set as 2 in another order
            new Key("App", Set.of("Mailer"), "it"));                            // class 5: another profile
        Key shared = new Key("App", Set.of("Mailer", "Clock", "PaymentGateway"), "test"); // one base class for all
        System.out.println("ad hoc mocks:     " + contexts(adHoc) + " contexts for 5 classes"); // 4
        System.out.println("shared base class: " + contexts(List.of(shared, shared, shared, shared, shared)) + " context for 5 classes"); // 1
    }                                                                           // end main
}                                                                               // end class
```

```text
ad hoc mocks:     4 contexts for 5 classes
shared base class: 1 context for 5 classes
```

**Rule:** put common `@MockitoBean`s, profiles and properties on one abstract base class (or a meta-annotation) that integration tests extend, so they share one cached context; enable `logging.level.org.springframework.test.context.cache=DEBUG` to see hits and misses.

---

## 70. ⚠️ An unstubbed or mismatched Mockito call returns null, 0 or empty, silently
> **In one line:** when the arguments don't match any stub (another id, an unequal object), a mock quietly returns the default value, so the code under test goes down a "not found" path and the failure shows up far away; strict stubs report the unused stub instead.
>
> **Picture:** a receptionist who answers "no such guest" for anyone whose name isn't spelled exactly as on the list.

```java
import java.lang.reflect.*;                                                     // Proxy, InvocationHandler
import java.util.*;                                                             // collections

public class SilentDefaults {                                                   // a mini mock with exact-argument stubs
    interface Repo { Optional<String> find(long id); int count(); String name(long id); } // the collaborator

    public static void main(String[] args) {                                    // entry point
        Map<String, Object> stubs = new HashMap<>();                            // method+args -> answer
        Set<String> used = new HashSet<>();                                     // which stubs were matched
        stubs.put("find[42]", Optional.of("Asha"));                             // when(repo.find(42L)).thenReturn(...)
        InvocationHandler h = (proxy, m, a) -> {                                // every call lands here
            String key = m.getName() + Arrays.toString(a == null ? new Object[0] : a); // e.g. find[7]
            if (stubs.containsKey(key)) { used.add(key); return stubs.get(key); } // a matching stub
            Class<?> r = m.getReturnType();                                     // otherwise Mockito's defaults
            if (r == Optional.class) return Optional.empty();                   // empty Optional
            if (r == int.class) return 0;                                       // zero for primitives
            return null;                                                        // null for other objects
        };                                                                      // end handler
        Repo repo = (Repo) Proxy.newProxyInstance(Repo.class.getClassLoader(), new Class<?>[]{Repo.class}, h); // the mock
        long idFromRequest = 7;                                                 // the test sends a different id by mistake
        System.out.println("find(7)  -> " + repo.find(idFromRequest));          // empty, not an error
        System.out.println("count()  -> " + repo.count());                      // 0
        System.out.println("name(7)  -> " + repo.name(7));                      // null
        for (String s : stubs.keySet()) if (!used.contains(s)) System.out.println("strict stubs would report: unnecessary stubbing " + s); // the useful hint
    }                                                                           // end main
}                                                                               // end class
```

```text
find(7)  -> Optional.empty
count()  -> 0
name(7)  -> null
strict stubs would report: unnecessary stubbing find[42]
```

**Rule:** keep Mockito's strict stubs on (the default with `MockitoExtension`), stub with the exact values the code will pass or with deliberate matchers (`eq`, `any()`), and assert the result directly instead of trusting that the stub was hit.

---

## 71. ⚠️ A dependency in the liveness probe turns an outage into a restart storm
> **In one line:** liveness failures make Kubernetes restart the pod, so a liveness check that includes a shared database restarts every pod whenever the database blips; dependencies belong (at most) in readiness, which only stops traffic.
>
> **Picture:** calling an ambulance for every shop assistant because the shared card machine is down.

```java
public class RestartStorm {                                                     // pods probed every 10 s during a 2-minute DB outage
    static String simulate(boolean dbInLiveness) {                              // one deployment setting
        int pods = 5, restarts = 0, servingSeconds = 0;                         // counters
        int[] downUntil = new int[pods];                                        // a restarting pod is unavailable until this time
        for (int t = 0; t < 300; t += 10) {                                     // 5 minutes of probes
            boolean dbUp = t < 60 || t >= 180;                                  // outage from 60 s to 180 s
            for (int p = 0; p < pods; p++) {                                    // each pod
                if (t < downUntil[p]) continue;                                 // still restarting
                boolean live = !dbInLiveness || dbUp;                           // liveness answer
                if (!live) { restarts++; downUntil[p] = t + 45; continue; }     // Kubernetes kills it; 45 s to start again
                if (dbUp) servingSeconds += 10;                                 // ready and serving
            }                                                                   // end pods
        }                                                                       // end probes
        return String.format("db in liveness=%-5s restarts=%2d, pod-seconds serving=%d", dbInLiveness, restarts, servingSeconds); // summary
    }                                                                           // end simulate

    public static void main(String[] args) {                                    // entry point
        System.out.println(simulate(true));                                     // the mistake
        System.out.println(simulate(false));                                    // readiness only: pods wait, then serve at once
    }                                                                           // end main
}                                                                               // end class
```

```text
db in liveness=true  restarts=15, pod-seconds serving=750
db in liveness=false restarts= 0, pod-seconds serving=900
```

**Rule:** liveness = the process's own state only (`/actuator/health/liveness`); add a dependency to readiness only if this instance truly can't serve without it, and remember readiness on a shared dependency can take the whole service out at once.

---

## 72. ⚠️ `log.error("failed: " + e)` loses the stack trace and the cause
> **In one line:** concatenating or formatting an exception prints only `e.toString()` (type and message); the stack trace and the `Caused by` chain appear only when the exception is passed as the last argument, not consumed by a placeholder.
>
> **Picture:** a doctor's note that says "patient ill" without the test results attached.

```java
import java.io.*;                                                               // StringWriter, PrintWriter

public class LostCause {                                                        // what each logging style keeps
    static void pay() { throw new IllegalStateException("payment failed", new IOException("connection reset by gateway")); } // a wrapped root cause

    public static void main(String[] args) {                                    // entry point
        try { pay(); } catch (IllegalStateException e) {                        // the failure
            System.out.println("concatenated: failed: " + e);                   // like log.error("failed: " + e)
            System.out.println("getMessage:   failed: " + e.getMessage());      // like log.error("failed: {}", e.getMessage())
            StringWriter sw = new StringWriter(); e.printStackTrace(new PrintWriter(sw)); // what an appender writes for log.error("failed", e)
            for (String line : sw.toString().split("\n"))                       // keep the output short and stable
                if (!line.contains("\tat ") || line.contains("pay(")) System.out.println("as throwable: " + line.strip()); // headline, cause and our frame
        }                                                                       // end catch
    }                                                                           // end main
}                                                                               // end class
```

```text
concatenated: failed: java.lang.IllegalStateException: payment failed
getMessage:   failed: payment failed
as throwable: java.lang.IllegalStateException: payment failed
as throwable: at LostCause.pay(LostCause.java:4)
as throwable: Caused by: java.io.IOException: connection reset by gateway
as throwable: ... 2 more
```

**Rule:** `log.error("Payment {} failed", orderId, e)`: exception last, not inside a placeholder; log it once where it's handled, and keep the cause when wrapping (`new XException("...", e)`).

---

## 73. ⚠️ The average of p99s is not a p99
> **In one line:** percentiles describe one distribution and can't be averaged across instances or time windows; sum histogram buckets and compute the percentile from the total instead.
>
> **Picture:** averaging each class's top mark doesn't tell you the school's top 1% score.

```java
import java.util.*;                                                             // collections

public class AveragePercentiles {                                               // why dashboards must not average p99s
    static int p99(List<Integer> xs) { List<Integer> s = new ArrayList<>(xs); Collections.sort(s); return s.get((int) Math.ceil(0.99 * s.size()) - 1); } // nearest rank

    public static void main(String[] args) {                                    // entry point
        show("busy instance has a slow 2%", 10_000, 200, 100, 0);               // the average halves the real tail
        show("quiet instance is slow", 10_000, 0, 100, 50);                     // the average raises a false alarm
    }                                                                           // end main

    static void show(String label, int busyN, int busySlow, int quietN, int quietSlow) { // one scenario
        List<Integer> busy = new ArrayList<>(), quiet = new ArrayList<>();      // two instances
        for (int i = 0; i < busyN; i++) busy.add(i < busySlow ? 2000 : 40);     // busy: fast, some slow
        for (int i = 0; i < quietN; i++) quiet.add(i < quietSlow ? 3000 : 30);  // quiet: few requests
        List<Integer> all = new ArrayList<>(busy); all.addAll(quiet);           // everything users saw
        System.out.println(label + ": p99 busy=" + p99(busy) + " quiet=" + p99(quiet) // per instance
                + ", average of p99s=" + (p99(busy) + p99(quiet)) / 2 + " ms, true p99=" + p99(all) + " ms"); // wrong vs right
    }                                                                           // end show
}                                                                               // end class
```

```text
busy instance has a slow 2%: p99 busy=2000 quiet=30, average of p99s=1015 ms, true p99=2000 ms
quiet instance is slow: p99 busy=40 quiet=3000, average of p99s=1520 ms, true p99=40 ms
```

**Rule:** publish histograms (`percentiles-histogram`, SLO buckets) and use `histogram_quantile(0.99, sum by (le) (rate(..._bucket[5m])))`; client-side `percentiles=0.99` values are per instance and can't be combined.

---

## 74. ⚠️ An unbounded metric tag multiplies time series
> **In one line:** every distinct tag value creates a new time series that lives in memory until the app restarts and costs storage in the backend; a `userId` or raw-path tag grows without limit.
>
> **Picture:** a separate electricity meter for every lightbulb switch-on.

```java
import java.util.*;                                                             // collections

public class Cardinality {                                                      // series count per tagging choice
    public static void main(String[] args) {                                    // entry point
        Random r = new Random(3);                                               // fixed seed
        Set<String> bounded = new HashSet<>(), byUser = new HashSet<>();        // series identities
        for (int i = 0; i < 50_000; i++) {                                      // a day of requests
            String status = r.nextInt(50) == 0 ? "500" : "200";                 // 2% errors
            int user = r.nextInt(20_000);                                       // 20,000 active users
            bounded.add("GET /orders/{id} " + status);                          // method + template + status
            byUser.add("GET /orders/{id} " + status + " user=" + user);         // plus a user tag
        }                                                                       // end requests
        System.out.println("series without user tag: " + bounded.size());       // 2
        System.out.println("series with user tag:    " + byUser.size());        // thousands
        System.out.println("each series is kept for every histogram bucket too: x" + 70 + " buckets = " + byUser.size() * 70); // a histogram multiplies it again
    }                                                                           // end main
}                                                                               // end class
```

```text
series without user tag: 2
series with user tag:    19262
each series is kept for every histogram bucket too: x70 buckets = 1348340
```

**Rule:** tag only with small, known value sets (method, status, URI template, outcome, region); put user and order ids in logs and trace attributes (high-cardinality key-values go to traces only).


---

## 75. ⚠️ `max-size` does nothing while the executor's queue has room
> **In one line:** a thread pool grows past its core size only when the queue is full, so with Boot's default unbounded queue the executor never uses more than its 8 core threads, however high you set `max-size`.
>
> **Picture:** temporary tellers who are only called when every waiting chair is taken, in a bank with endless chairs.

```java
import java.util.concurrent.*;                                                  // ThreadPoolExecutor and queues

public class MaxSizeIgnored {                                                   // core 2, max 10, two queue choices
    static String test(BlockingQueue<Runnable> queue, String label) throws Exception { // submit 20 blocking tasks
        CountDownLatch release = new CountDownLatch(1);                         // keeps tasks busy
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 10, 60, TimeUnit.SECONDS, queue); // core 2, max 10
        for (int i = 0; i < 20; i++) pool.execute(() -> { try { release.await(); } catch (InterruptedException e) { } }); // 20 tasks
        String r = String.format("%-22s threads=%2d queued=%2d", label, pool.getPoolSize(), pool.getQueue().size()); // state under load
        release.countDown(); pool.shutdown(); pool.awaitTermination(5, TimeUnit.SECONDS); // clean up
        return r;                                                               // report
    }                                                                           // end test

    public static void main(String[] args) throws Exception {                   // entry point
        System.out.println(test(new LinkedBlockingQueue<>(), "unbounded queue:"));  // like Boot's default
        System.out.println(test(new ArrayBlockingQueue<>(10), "queue capacity 10:")); // bounded: extra threads start
    }                                                                           // end main
}                                                                               // end class
```

```text
unbounded queue:       threads= 2 queued=18
queue capacity 10:     threads=10 queued=10
```

**Rule:** set `spring.task.execution.pool.queue-capacity` (and a rejection policy) whenever you rely on `max-size`; watch `executor.queued` and `executor.active` metrics.

---

## 76. ⚠️ A cached `null` is a hit, and `condition` is not `unless`
> **In one line:** without `unless = "#result == null"`, a "not found" result is stored and served from the cache even after the row is created; `condition` is checked before the call and switches caching off entirely, while `unless` is checked after and only stops storing.
>
> **Picture:** a receptionist who wrote "no such guest" on a card and keeps reading it out after the guest has checked in.

```java
import java.util.*;                                                             // maps

public class CachedNull {                                                       // @Cacheable with and without unless
    static final Map<Integer, String> db = new HashMap<>();                     // the "database"
    static String lookup(Map<Integer, String> cache, int id, boolean unlessNull) { // the interceptor's logic
        if (cache.containsKey(id)) return "HIT " + cache.get(id);               // a stored null is still a hit
        String v = db.get(id);                                                  // run the method
        if (!(unlessNull && v == null)) cache.put(id, v);                       // unless vetoes storing nulls
        return "MISS " + v;                                                     // computed value
    }                                                                           // end lookup

    public static void main(String[] args) {                                    // entry point
        for (boolean unless : new boolean[]{false, true}) {                     // both settings
            db.clear(); Map<Integer, String> cache = new HashMap<>();           // fresh start
            String a = lookup(cache, 7, unless);                                // product 7 doesn't exist yet
            db.put(7, "Pen");                                                   // now it's created
            String b = lookup(cache, 7, unless);                                // what users see
            System.out.println("unless=" + unless + ": " + a + " -> " + b);     // the difference
        }                                                                       // end settings
    }                                                                           // end main
}                                                                               // end class
```

```text
unless=false: MISS null -> HIT null
unless=true: MISS null -> MISS Pen
```

**Rule:** decide deliberately whether "not found" should be cached; usually add `unless = "#result == null"` (or a short TTL for negative caching), and evict when the item is created.

---

## 77. ⚠️ A slow `fixedRate` job doesn't run in parallel; it catches up (and cron skips)
> **In one line:** on Spring's scheduler a scheduled method never overlaps itself: fixed-rate runs that fall behind start back to back until the timetable is restored, while cron runs computed from the last completion simply skip the missed slots.
>
> **Picture:** a late bus doesn't clone itself; it either rushes through the delayed departures one after another or skips them.

```java
import java.util.*;                                                             // lists

public class RateCatchUp {                                                      // period 10, first run takes 35
    public static void main(String[] args) {                                    // entry point
        int[] d = {35, 2, 2, 2, 2};                                             // run durations
        List<String> rate = new ArrayList<>(), cron = new ArrayList<>();        // start times
        int end = 0;                                                            // fixed rate
        for (int i = 0; i < d.length; i++) { int s = Math.max(i * 10, end); end = s + d[i]; rate.add(s + (s > i * 10 ? "*" : "")); } // * = late start
        end = 0; int next = 0;                                                  // cron every 10
        for (int i = 0; i < d.length; i++) { int s = next; end = s + d[i]; next = (end / 10 + 1) * 10; cron.add(String.valueOf(s)); } // next slot after the end
        System.out.println("fixedRate starts: " + rate + "  (no two runs at once)"); // catch-up burst
        System.out.println("cron starts:      " + cron + "  (slots 10, 20, 30 skipped)"); // skipped slots
    }                                                                           // end main
}                                                                               // end class
```

```text
fixedRate starts: [0, 35*, 37*, 39*, 41*]  (no two runs at once)
cron starts:      [0, 40, 50, 60, 70]  (slots 10, 20, 30 skipped)
```

**Rule:** if runs can be slower than the period, prefer `fixedDelay` (polling) or cron (business times) over `fixedRate`, and log duration; a method only overlaps itself if you also make it `@Async`.

---

## 78. ⚠️ A `@TransactionalEventListener` without a transaction is never called
> **In one line:** the listener waits for a transaction phase; if the event is published outside a transaction (a batch job, a test, a non-transactional service), it is skipped silently unless `fallbackExecution = true`.
>
> **Picture:** a photographer booked for "after the vows" who goes home when there's no wedding.

```java
import java.util.*;                                                             // lists

public class NoTxNoListener {                                                   // the delivery rule
    static boolean txActive = false;                                            // TransactionSynchronizationManager.isSynchronizationActive()
    static final List<Runnable> afterCommit = new ArrayList<>();                // parked listeners

    static void publish(String event, boolean fallbackExecution) {              // @TransactionalEventListener delivery
        Runnable listener = () -> System.out.println("  points added for " + event); // the listener
        if (txActive) afterCommit.add(listener);                                // wait for the commit
        else if (fallbackExecution) listener.run();                             // run now
        else System.out.println("  (nothing happens for " + event + ")");       // silently skipped
    }                                                                           // end publish

    public static void main(String[] args) {                                    // entry point
        System.out.println("web request (@Transactional):");                    // case 1
        txActive = true; publish("order-1", false);                             // parked
        txActive = false; afterCommit.forEach(Runnable::run); afterCommit.clear(); // commit runs it
        System.out.println("batch import (no transaction):");                   // case 2
        publish("order-2", false);                                              // skipped
        System.out.println("batch import, fallbackExecution = true:");          // case 3
        publish("order-3", true);                                               // runs immediately
    }                                                                           // end main
}                                                                               // end class
```

```text
web request (@Transactional):
  points added for order-1
batch import (no transaction):
  (nothing happens for order-2)
batch import, fallbackExecution = true:
  points added for order-3
```

**Rule:** publish transaction-bound events inside a transaction (wrap batch steps in `@Transactional`), or set `fallbackExecution = true` when running without one is acceptable; test the listener through a real commit.


---

## 79. ⚠️ A timeout ends your wait, not the other side's work
> **In one line:** when a call times out, the server usually finishes the work anyway, so retrying a non-idempotent call (a charge, an order) without an idempotency key does it twice.
>
> **Picture:** hanging up on a shop that's already packing your parcel; ring again and order again, and two parcels arrive.

```java
import java.util.concurrent.*;                                                  // executor, Future, TimeoutException
import java.util.concurrent.atomic.AtomicInteger;                               // charge counter

public class TimeoutKeepsWorking {                                              // client timeout vs server work
    static final AtomicInteger charges = new AtomicInteger();                   // real charges on the "server"

    public static void main(String[] args) throws Exception {                   // entry point
        ExecutorService server = Executors.newFixedThreadPool(2);               // the payment service's threads
        Callable<String> charge = () -> { Thread.sleep(200); return "ch_" + charges.incrementAndGet(); }; // slow but successful
        for (int attempt = 1; attempt <= 2; attempt++) {                        // the client retries once
            Future<String> f = server.submit(charge);                           // send the request
            try { System.out.println("attempt " + attempt + ": " + f.get(100, TimeUnit.MILLISECONDS)); } // wait 100 ms only
            catch (TimeoutException e) { System.out.println("attempt " + attempt + ": timed out, client gives up"); } // not a failure!
        }                                                                       // end attempts
        server.shutdown(); server.awaitTermination(2, TimeUnit.SECONDS);        // let the server finish
        System.out.println("charges actually made: " + charges.get());          // both attempts charged
    }                                                                           // end main
}                                                                               // end class
```

```text
attempt 1: timed out, client gives up
attempt 2: timed out, client gives up
charges actually made: 2
```

**Rule:** treat a timeout as "unknown", not "failed". Retry non-idempotent calls only with an `Idempotency-Key` that the server claims atomically, and propagate deadlines so servers can stop work nobody is waiting for.

---

## 80. ⚠️ `maxRetries = 3` is 4 attempts, and retries multiply across layers
> **In one line:** `@Retryable`'s `maxRetries` counts retries after the first attempt, the waits add to the total time, and when several layers each retry, the attempts multiply.
>
> **Picture:** three managers who each tell the next one to "try three times": the worker at the bottom tries 27 times.

```java
public class RetryCounting {                                                    // attempts, time and amplification
    public static void main(String[] args) {                                    // entry point
        int maxRetries = 3; long delay = 1000, timeout = 2000;                  // @Retryable defaults (3 retries, 1 s) + a 2 s timeout
        int attempts = 1 + maxRetries;                                          // the first try + retries
        long worst = attempts * timeout + maxRetries * delay;                   // every attempt times out, plus the waits
        System.out.println("attempts=" + attempts + ", worst-case blocking=" + worst + " ms"); // not 2 s!
        for (int layers = 1; layers <= 3; layers++)                             // gateway, service, client...
            System.out.println(layers + " layer(s) retrying -> " + (int) Math.pow(attempts, layers) + " calls to the bottom service"); // 4^layers
    }                                                                           // end main
}                                                                               // end class
```

```text
attempts=4, worst-case blocking=11000 ms
1 layer(s) retrying -> 4 calls to the bottom service
2 layer(s) retrying -> 16 calls to the bottom service
3 layer(s) retrying -> 64 calls to the bottom service
```

**Rule:** count attempts as 1 + maxRetries, fit attempts plus waits inside the caller's deadline, retry at one layer only (the one closest to the dependency), and add jitter and a circuit breaker.

---

## 81. ⚠️ Adding partitions moves keys and can break ordering
> **In one line:** a keyed record's partition is `toPositive(murmur2(key)) % partitions`, so changing the count sends most keys to a different partition while their older events are still in the old one.
>
> **Picture:** renumbering the sorting bins: new letters for a street go to a new bin while old letters are still waiting in the old one.

```java
import java.nio.charset.StandardCharsets;                                       // key bytes

public class PartitionsMoveKeys {                                               // Kafka's key -> partition rule
    static int murmur2(byte[] d) {                                              // Kafka's Utils.murmur2
        int len = d.length, m = 0x5bd1e995, h = 0x9747b28c ^ len, blocks = len >> 2; // seed, constant, blocks
        for (int i = 0; i < blocks; i++) {                                      // mix 4-byte little-endian blocks
            int j = i << 2;                                                     // block start
            int k = (d[j] & 0xff) | (d[j + 1] & 0xff) << 8 | (d[j + 2] & 0xff) << 16 | (d[j + 3] & 0xff) << 24; // read the block
            k *= m; k ^= k >>> 24; k *= m; h *= m; h ^= k;                      // mix and fold
        }                                                                       // end blocks
        int idx = blocks << 2;                                                  // leftover bytes start
        switch (len - idx) {                                                    // falls through
            case 3: h ^= (d[idx + 2] & 0xff) << 16;                             // third
            case 2: h ^= (d[idx + 1] & 0xff) << 8;                              // second
            case 1: h ^= d[idx] & 0xff; h *= m;                                 // first, then mix
        }                                                                       // end switch
        h ^= h >>> 13; h *= m; h ^= h >>> 15;                                   // final mixing
        return h;                                                               // signed hash
    }                                                                           // end murmur2

    public static void main(String[] args) {                                    // entry point
        int moved = 0, total = 1000;                                            // keys order-0 .. order-999
        for (int i = 0; i < total; i++) {                                       // each key
            int h = murmur2(("order-" + i).getBytes(StandardCharsets.UTF_8)) & 0x7fffffff; // toPositive
            if (h % 6 != h % 8) moved++;                                        // partition before vs after
        }                                                                       // end loop
        System.out.println("6 -> 8 partitions: " + moved + " of " + total + " keys change partition"); // most of them
    }                                                                           // end main
}                                                                               // end class
```

```text
6 -> 8 partitions: 746 of 1000 keys change partition
```

**Rule:** choose the partition count up front with headroom; treat increases as a migration (drain first, or a new topic); make consumers tolerate out-of-order events by checking state transitions.

---

## 82. ⚠️ Spring Kafka's default error handling drops failed records
> **In one line:** with no recoverer configured, `DefaultErrorHandler` retries a failed record 9 times with no wait (10 attempts), then only logs it and commits past it, so the record is lost.
>
> **Picture:** a letter that won't go through the machine is tried ten times in a second, then dropped in the bin with a note in the logbook.

```java
import java.util.*;                                                             // List

public class DefaultHandlerDrops {                                              // FixedBackOff(0, 9) + log-only recoverer, simulated
    public static void main(String[] args) {                                    // entry point
        String[] partition = {"pay-1", "pay-2 (new currency code)", "pay-3"};   // pay-2 always fails
        List<String> ledger = new ArrayList<>(), dlt = new ArrayList<>();       // what got processed / kept
        boolean useDlt = false;                                                 // the default: no DeadLetterPublishingRecoverer
        for (String rec : partition) {                                          // records in order
            int attempts = 0;                                                   // deliveries of this record
            boolean ok = !rec.contains("new currency");                         // would the listener succeed?
            while (true) {                                                      // deliver until done or given up
                attempts++;                                                     // one more delivery
                if (ok) { ledger.add(rec); break; }                             // processed
                if (attempts == 1 + 9) {                                        // FixedBackOff(0L, 9): retries used up
                    if (useDlt) dlt.add(rec);                                   // kept for replay
                    System.out.println(rec + ": " + attempts + " attempts, then " + (useDlt ? "sent to the DLT" : "logged and skipped")); // the outcome
                    break;                                                      // offset committed past it
                }                                                               // end give up
            }                                                                   // end deliveries
        }                                                                       // end records
        System.out.println("ledger=" + ledger + " dlt=" + dlt);                 // pay-2 is gone
    }                                                                           // end main
}                                                                               // end class
```

```text
pay-2 (new currency code): 10 attempts, then logged and skipped
ledger=[pay-1, pay-3] dlt=[]
```

**Rule:** always configure a `DefaultErrorHandler` with a `DeadLetterPublishingRecoverer` (records go to `<topic>-dlt`), a short spaced back-off, not-retryable exceptions for bad data, alerts on DLT traffic and a tested replay procedure.


---

## 83. ⚠️ Shell-form `ENTRYPOINT` swallows SIGTERM
> **In one line:** with `ENTRYPOINT java -jar app.jar` (shell form) the shell is PID 1 and doesn't pass SIGTERM on, so graceful shutdown never runs and the pod is SIGKILLed at the end of the grace period.
>
> **Picture:** a receptionist who takes the fire-alarm call and doesn't tell anyone: the building is only cleared when the fire brigade breaks the door down.

```java
import java.util.*;                                                             // List

public class ShellFormEntrypoint {                                              // who receives the kubelet's SIGTERM?
    static String stop(boolean execForm, int grace, int shutdownSecs) {         // simulate one pod stop
        List<String> log = new ArrayList<>();                                   // what happens, in order
        String pid1 = execForm ? "java" : "sh";                                 // the process that gets signals
        log.add("t=0 SIGTERM -> " + pid1);                                      // the kubelet signals PID 1 only
        if (execForm) {                                                         // java receives it directly
            log.add("t=0 Spring: stop accepting, finish in-flight requests");   // graceful shutdown starts
            log.add("t=" + shutdownSecs + " exit 143 (clean)");                 // done before the grace period
        } else {                                                                // the shell ignores it and doesn't forward it
            log.add("t=0 sh does not forward the signal; java keeps serving");  // nothing happens
            log.add("t=" + grace + " SIGKILL -> exit 137 (in-flight requests cut)"); // the kubelet runs out of patience
        }                                                                       // end forms
        return String.join("\n", log);                                          // the timeline
    }                                                                           // end stop

    public static void main(String[] args) {                                    // compare both forms
        System.out.println("shell form: ENTRYPOINT java -jar app.jar");         // header
        System.out.println(stop(false, 30, 4));                                 // the bad case
        System.out.println("exec form: ENTRYPOINT [\"java\",\"-jar\",\"app.jar\"]"); // header
        System.out.println(stop(true, 30, 4));                                  // the good case
    }                                                                           // end main
}                                                                               // end class
```

```text
shell form: ENTRYPOINT java -jar app.jar
t=0 SIGTERM -> sh
t=0 sh does not forward the signal; java keeps serving
t=30 SIGKILL -> exit 137 (in-flight requests cut)
exec form: ENTRYPOINT ["java","-jar","app.jar"]
t=0 SIGTERM -> java
t=0 Spring: stop accepting, finish in-flight requests
t=4 exit 143 (clean)
```

**Rule:** use exec form (`ENTRYPOINT ["java", "-jar", "app.jar"]`), or `exec java ...` as the last line of a start script, so java is PID 1 and gets SIGTERM. Seeing exit code 137 on every deploy, and shutdowns that always take exactly the grace period, are the clues.

---

## 84. ⚠️ The JVM uses only 25% of the container's memory for heap by default
> **In one line:** without flags the maximum heap is `MaxRAMPercentage` = 25% of the container limit, so a 1 GB pod gets a 256 MB heap and throws `OutOfMemoryError` while the pod looks three-quarters empty.
>
> **Picture:** renting a four-room flat and living in the kitchen because nobody told you the other rooms were yours.

```java
import java.io.*;                                                               // reading the child's output
import java.util.*;                                                             // List

public class DefaultHeapInContainer {                                           // ask a real JVM what heap it would pick
    static long maxHeapMb(String maxRam, String extra) throws Exception {       // start a child JVM with a pretend memory limit
        String java = ProcessHandle.current().info().command().orElse("java");  // the same java binary as this one
        List<String> cmd = new ArrayList<>(List.of(java, "-XX:MaxRAM=" + maxRam, "-XX:+PrintFlagsFinal", "-version")); // print final flag values
        if (!extra.isEmpty()) cmd.add(1, extra);                                // an optional extra flag
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();  // run it
        long bytes = -1;                                                        // MaxHeapSize when found
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) { // read all output
            for (String line; (line = r.readLine()) != null; )                  // each line
                if (line.contains(" MaxHeapSize ")) bytes = Long.parseLong(line.trim().split("\\s+")[3]); // the value column
        }                                                                       // end reading
        p.waitFor();                                                            // wait for the child to exit
        return bytes / (1024 * 1024);                                           // in MB
    }                                                                           // end maxHeapMb

    public static void main(String[] args) throws Exception {                   // a few limits
        for (String limit : List.of("512m", "1g", "2g"))                        // typical pod limits
            System.out.println("limit " + limit + ": default heap " + maxHeapMb(limit, "") + " MB"); // 25%
        System.out.println("limit 1g with -XX:MaxRAMPercentage=75: heap " + maxHeapMb("1g", "-XX:MaxRAMPercentage=75") + " MB"); // fixed
    }                                                                           // end main
}                                                                               // end class
```

```text
limit 512m: default heap 128 MB
limit 1g: default heap 256 MB
limit 2g: default heap 512 MB
limit 1g with -XX:MaxRAMPercentage=75: heap 768 MB
```

**Rule:** set `-XX:MaxRAMPercentage` (often 50–75) through `JAVA_TOOL_OPTIONS` or the entrypoint, and leave room for metaspace, thread stacks, code cache, direct buffers and GC overhead. Don't hard-code `-Xmx` that ignores the limit. (`MaxRAM` here stands in for a container limit; in a real container the JVM reads the cgroup limit itself.)

---

## 85. ⚠️ A liveness probe that checks the database causes a restart storm
> **In one line:** when the database is down, a liveness probe that includes it fails on every pod at once, so Kubernetes restarts them all, which can't fix the database and makes recovery slower.
>
> **Picture:** sending every cashier home because the card machine network is down: when the network comes back, there's nobody at the tills.

```java
public class LivenessOnDatabase {                                               // what a DB outage does with each probe design
    static String outage(boolean dbInLiveness, int pods, int dbDownFrom, int dbDownTo) { // simulate one outage
        int restarts = 0, readySum = 0, seconds = 120;                          // counters
        int[] backAt = new int[pods];                                           // when each pod is serving again after a restart
        int[] fails = new int[pods];                                            // consecutive liveness failures per pod
        for (int t = 0; t < seconds; t++) {                                     // one second at a time
            boolean dbUp = t < dbDownFrom || t >= dbDownTo;                     // is the database reachable?
            for (int p = 0; p < pods; p++) {                                    // each pod
                boolean running = t >= backAt[p];                               // not in the middle of a restart
                if (running && dbInLiveness && t % 10 == 0) {                   // a liveness probe every 10 s
                    fails[p] = dbUp ? 0 : fails[p] + 1;                         // count consecutive failures
                    if (fails[p] == 3) { restarts++; fails[p] = 0; backAt[p] = t + 40; running = false; } // restart: 40 s to start again
                }                                                               // end liveness
                if (running && dbUp) readySum++;                                // readiness: serving traffic this second
            }                                                                   // end pods
        }                                                                       // end time
        return "restarts=" + restarts + " pod-seconds serving=" + readySum + " of " + pods * seconds; // summary
    }                                                                           // end outage

    public static void main(String[] args) {                                    // database down from t=10 to t=50
        System.out.println("DB in liveness : " + outage(true, 3, 10, 50));      // all pods restart
        System.out.println("DB in readiness: " + outage(false, 3, 10, 50));     // pods wait and come back at once
    }                                                                           // end main
}                                                                               // end class
```

```text
DB in liveness : restarts=3 pod-seconds serving=180 of 360
DB in readiness: restarts=0 pod-seconds serving=240 of 360
```

**Rule:** liveness answers "is this process broken beyond repair?" and must not depend on external systems; Spring Boot's liveness group doesn't include the database by default. Put dependencies in readiness (or nowhere) so a pod stops getting traffic but isn't killed.

---

## 86. ⚠️ Deleting a secret in a later layer doesn't remove it from the image
> **In one line:** `RUN rm /root/.npmrc` in a later step only hides the file; the layer that added it is still part of the image and anyone who pulls it can read the secret.
>
> **Picture:** sticking a note over a password written on a whiteboard: the next person just lifts the note.

```java
import java.util.*;                                                             // maps and lists

public class DeletedSecretStillShips {                                          // merged view vs layer contents
    public static void main(String[] args) {                                    // a three-step image
        List<Map<String, String>> layers = new ArrayList<>();                   // bottom to top; value null = whiteout (deleted)
        layers.add(Map.of("/root/.npmrc", "token=abc123"));                     // COPY .npmrc /root/
        layers.add(Map.of("/app/node_modules", "..."));                         // RUN npm ci
        Map<String, String> del = new HashMap<>(); del.put("/root/.npmrc", null); layers.add(del); // RUN rm /root/.npmrc
        Map<String, String> view = new TreeMap<>();                             // what `ls` in the container shows
        for (Map<String, String> l : layers)                                    // apply bottom to top
            for (var e : l.entrySet()) { if (e.getValue() == null) view.remove(e.getKey()); else view.put(e.getKey(), e.getValue()); } // whiteout or add
        System.out.println("container sees: " + view.keySet());                 // the secret is hidden
        for (int i = 0; i < layers.size(); i++)                                 // what `docker save` + tar shows
            for (var e : layers.get(i).entrySet())                              // every entry of every layer
                if (e.getValue() != null && e.getValue().startsWith("token")) System.out.println("layer " + i + " still contains " + e.getKey() + " = " + e.getValue()); // leaked
    }                                                                           // end main
}                                                                               // end class
```

```text
container sees: [/app/node_modules]
layer 0 still contains /root/.npmrc = token=abc123
```

**Rule:** never put a secret into any layer. Use `RUN --mount=type=secret,id=npmrc ...` (BuildKit) or a build stage whose files aren't copied into the final image, and pass runtime secrets as mounted files or environment variables. If a secret was ever pushed in a layer, rotate it.

---

## 87. ⚠️ Averaging p99s across pods gives a meaningless number
> **In one line:** the fleet's p99 is not the average of each pod's p99, because pods serve different amounts of traffic; merge the histograms first, then take the percentile.
>
> **Picture:** averaging the slowest checkout time of a busy supermarket and a tiny corner shop, and calling it "the city's slowest checkout".

```java
import java.util.*;                                                             // lists

public class AveragedP99 {                                                      // wrong vs right fleet p99
    static long p99(List<Long> v) {                                             // nearest-rank p99
        List<Long> s = new ArrayList<>(v); Collections.sort(s);                 // sorted copy
        return s.get((int) Math.ceil(0.99 * s.size()) - 1);                     // position ceil(0.99 n)
    }                                                                           // end p99

    public static void main(String[] args) {                                    // two pods
        List<Long> busy = new ArrayList<>(), quiet = new ArrayList<>();         // latencies in ms
        for (int i = 0; i < 9900; i++) busy.add(50L);                           // busy pod: 9,900 fast requests...
        for (int i = 0; i < 100; i++) busy.add(120L);                           // ...and 100 a little slower
        for (int i = 0; i < 100; i++) quiet.add(i < 90 ? 60L : 2000L);          // quiet pod on a bad node: 10 of 100 very slow
        List<Long> all = new ArrayList<>(busy); all.addAll(quiet);              // what users actually experienced
        System.out.println("busy pod p99  = " + p99(busy) + " ms");             // 10,000 requests
        System.out.println("quiet pod p99 = " + p99(quiet) + " ms");            // 100 requests
        System.out.println("average of the two = " + (p99(busy) + p99(quiet)) / 2 + " ms (wrong)"); // looks alarming
        System.out.println("true fleet p99     = " + p99(all) + " ms");         // computed from all requests
    }                                                                           // end main
}                                                                               // end class
```

```text
busy pod p99  = 50 ms
quiet pod p99 = 2000 ms
average of the two = 1025 ms (wrong)
true fleet p99     = 120 ms
```

**Rule:** aggregate histograms (sum the bucket counts across pods, then `histogram_quantile`), and look at per-pod percentiles separately to find outliers like the quiet pod.

---

## 88. ⚠️ Retries without jitter march in lockstep
> **In one line:** clients that fail together and retry on the same schedule (fixed or exponential) arrive together again, so every retry is a wave; only randomness (jitter) spreads them out.
>
> **Picture:** a whole office that leaves the canteen queue and comes back exactly 5 minutes later, all at once.

```java
import java.util.*;                                                             // Random, arrays

public class LockstepRetries {                                                  // when do 8 failed clients retry?
    public static void main(String[] args) {                                    // compare schedules
        Random rnd = new Random(7);                                             // repeatable jitter
        for (String mode : List.of("fixed 100 ms", "exponential", "exp + jitter")) { // three policies
            int[] perSlot = new int[16];                                        // retries per 100 ms slot over 1.6 s
            for (int c = 0; c < 8; c++) {                                       // 8 clients, all failed at t = 0
                int t = 0;                                                      // time in 100 ms slots
                for (int attempt = 1; attempt <= 3; attempt++) {                // three retries each
                    int cap = 1 << (attempt - 1);                               // exponential: 1, 2, 4 slots
                    int delay = switch (mode) {                                 // the policy
                        case "fixed 100 ms" -> 1;                               // always one slot
                        case "exponential" -> cap;                              // 1, 2, 4 slots
                        default -> 1 + rnd.nextInt(cap * 2);                    // random in [1, 2 x cap]
                    };                                                          // end switch
                    t += delay; if (t < 16) perSlot[t]++;                       // count the retry in its slot
                }                                                               // end attempts
            }                                                                   // end clients
            System.out.printf("%-13s %s%n", mode, Arrays.toString(perSlot));    // arrivals per slot
        }                                                                       // end modes
    }                                                                           // end main
}                                                                               // end class
```

```text
fixed 100 ms  [0, 8, 8, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
exponential   [0, 8, 0, 8, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0]
exp + jitter  [0, 3, 5, 4, 1, 3, 0, 1, 0, 2, 1, 3, 1, 0, 0, 0]
```

**Rule:** exponential backoff **with** jitter (full jitter: a random wait between 0 and the backoff), a cap on attempts, retries in one layer only. Watch for the same lockstep in cache TTLs set at the same moment and in cron jobs on every pod.

---

## 89. ⚠️ A bigger pool doesn't buy throughput when the database is the bottleneck
> **In one line:** once the database's CPUs are busy, more connections just make every query slower: throughput stays flat and latency grows, so pool size should follow Little's law, not hope.
>
> **Picture:** opening more doors into a kitchen with the same four cooks: more orders get in, none come out faster.

```java
public class BiggerPool {                                                       // pool size vs a database with 8 cores
    public static void main(String[] args) {                                    // simple model
        int cores = 8; double cpuMs = 40;                                       // each query needs 40 ms of one core
        System.out.println("pool  query time  throughput");                     // header
        for (int pool : new int[]{4, 8, 16, 50, 100}) {                         // all connections busy under load
            double queryMs = cpuMs * Math.max(1.0, pool / (double) cores);      // more queries than cores: they share CPU
            double perSecond = pool * 1000 / queryMs;                           // Little's law: throughput = in flight / time
            System.out.printf("%4d  %7.0f ms  %6.0f/s%n", pool, queryMs, perSecond); // the row
        }                                                                       // end pools
    }                                                                           // end main
}                                                                               // end class
```

```text
pool  query time  throughput
   4       40 ms     100/s
   8       40 ms     200/s
  16       80 ms     200/s
  50      250 ms     200/s
 100      500 ms     200/s
```

**Rule:** throughput stops rising at about the database's real parallelism (here 8 cores × 25 queries/s = 200/s); beyond that, a bigger pool only adds waiting inside the database, plus more memory and locks. Size pools from measured hold times, keep the total across pods under the database limit, and make queries cheaper instead.

---

## 90. ⚠️ p99 can't see a problem that hits fewer than 1% of requests
> **In one line:** if 0.5% of requests take 3 seconds, p99 still looks perfect; watch p99.9, the maximum, or simply count requests over your SLO threshold.
>
> **Picture:** a smoke detector that only reports the 99th smokiest room: one burning room in 200 never shows up.

```java
import java.util.*;                                                             // lists

public class HiddenTail {                                                       // what p99 misses
    static long pct(List<Long> s, double p) { return s.get((int) Math.ceil(p / 100 * s.size()) - 1); } // nearest rank on sorted data

    public static void main(String[] args) {                                    // 10,000 requests
        List<Long> v = new ArrayList<>();                                       // latencies in ms
        for (int i = 0; i < 10_000; i++) v.add(i % 200 == 0 ? 3000L : 40L + i % 30); // 0.5% take 3 s
        Collections.sort(v);                                                    // for percentiles
        long over = v.stream().filter(x -> x > 300).count();                    // requests over a 300 ms SLO
        System.out.println("p99   = " + pct(v, 99) + " ms");                    // looks healthy
        System.out.println("p99.9 = " + pct(v, 99.9) + " ms");                  // shows the problem
        System.out.println("max   = " + v.get(v.size() - 1) + " ms");           // so does the maximum
        System.out.println("requests over 300 ms: " + over + " of " + v.size()); // the SLI view: 50 bad requests
    }                                                                           // end main
}                                                                               // end class
```

```text
p99   = 69 ms
p99.9 = 3000 ms
max   = 3000 ms
requests over 300 ms: 50 of 10000
```

**Rule:** define the SLI as "share of requests under X ms" (a count, not a percentile), and keep p99.9 and the maximum on dashboards; a problem affecting 1 in 200 users is still a lot of users.

---
_Updated 4 Dec 2026 (items 87 to 90 from Backend Day 22; items 83 to 86 from Backend Day 21; items 79 to 82 from Backend Day 20; items 75 to 78 from Backend Day 19; items 71 to 74 from Backend Day 18; items 67 to 70 from Backend Day 17; items 63 to 66 from Backend Day 16; items 59 to 62 from Backend Day 15; items 55 to 58 from Backend Day 14; items 51 to 54 from Backend Day 13; items 47 to 50 from Backend Day 12; items 43 to 46 from Backend Day 11; items 39 to 42 from Backend Day 10; items 35 to 38 from Backend Day 9; items 31 to 34 from Backend Day 8; items 27 to 30 from Backend Day 7; items 23 to 26 from Backend Day 6; items 19 to 22 from Backend Day 5; items 15 to 18 from Backend Day 4; items 11 to 14 from Backend Day 3; items 7 to 10 from Backend Day 2; items 1 to 6 from Backend Day 1). New confusions are added here whenever they show up in practice._
