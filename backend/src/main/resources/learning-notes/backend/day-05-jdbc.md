# Backend Day 5: JDBC, Calling the Database from Java

**Goal:**
- Connect to a database from Java.
- Run queries with `PreparedStatement` (and know why string concatenation is a security hole).
- Read results without the NULL trap.
- Get generated keys.
- Group statements into transactions with `commit`/`rollback`, batch thousands of inserts, and retry on conflicts.
- Understand connection pools and how a DAO maps rows to objects.

This is where Days 1–4 meet the Java of Days 1–53.

**How this was verified, honestly:**
- This machine has the JDK's `java.sql` API but **no JDBC driver jar**: no sqlite-jdbc, H2, Derby, HSQLDB or PostgreSQL driver, and no Maven cache. Downloading one would change the system, so I didn't.
- Instead I wrote a small **teaching driver**, [jdbc-lab/MiniSqlite.java](jdbc-lab/MiniSqlite.java), about 300 commented lines. It implements the parts of `java.sql` this note uses (`Driver`, `Connection`, `Statement`, `PreparedStatement`, `ResultSet`, `Savepoint`, batches, generated keys, error mapping) and forwards each statement to Python's built-in `sqlite3` in a helper process.
- Every Java program in this note was compiled with JDK 21 and run against it, and its real output is pasted below. The driver itself passed a self-test: 2,000 random rows with tabs, newlines, quotes and emoji round-tripped exactly, plus rollback, savepoint, batch, generated-key, error-mapping and two-connection locking checks.
- The JDBC code is **standard**. With a real driver (for example `org.xerial:sqlite-jdbc`, `com.h2database:h2` or `org.postgresql:postgresql`), only the connection URL changes.
- Section 3 lists the few places where the teaching driver behaves differently from a production one.

---

## 1. Simple explanation
> **In one line:** JDBC is Java's standard plug for databases: your code talks to a set of interfaces (`Connection`, `PreparedStatement`, `ResultSet`), and a vendor's **driver** turns those calls into that database's network protocol.
>
> **Picture:** a universal power adapter: your laptop (Java code) always has the same plug, and the adapter (driver) fits the wall socket of each country (PostgreSQL, MySQL, SQLite).

Every database call from Java follows the same five steps:
1. **Get a connection**: `DriverManager.getConnection(url, user, password)`, or in real applications `dataSource.getConnection()` from a connection pool.
2. **Prepare a statement**: `connection.prepareStatement("SELECT … WHERE city = ?")`.
3. **Bind parameters**: `ps.setString(1, "Chennai")`. Values travel separately from the SQL text, which makes SQL injection impossible.
4. **Execute**: `executeQuery()` for SELECT (returns a `ResultSet`), `executeUpdate()` for INSERT/UPDATE/DELETE (returns the row count).
5. **Read and close**: loop with `rs.next()`, read columns with `getString`/`getInt`, and close everything, ideally with try-with-resources.

Frameworks you'll use later (Spring's `JdbcTemplate`, JPA/Hibernate, jOOQ, MyBatis) are all built on JDBC. When they misbehave (a leaked connection, an N+1 query storm, a transaction that didn't roll back), the explanation is at this level.

## 2. Key definitions
> **In one line:** a dozen JDBC types and words cover almost all database code in Java.
>
> **Picture:** the controls of a car: wheel, pedals, gears; once you know them, every model drives the same.

| Term | Meaning |
|---|---|
| Driver | the vendor library implementing `java.sql.Driver`; found automatically through `META-INF/services/java.sql.Driver` (JDBC 4+) |
| JDBC URL | which driver and which database: `jdbc:postgresql://host:5432/shop`, `jdbc:mysql://host:3306/shop`, `jdbc:sqlite:shop.db`, `jdbc:h2:mem:test` |
| `DriverManager` | asks each registered driver "is this URL yours?" and returns a new physical connection |
| `DataSource` | a factory for connections, usually a **pool** (HikariCP); what applications use instead of `DriverManager` |
| `Connection` | one session with the database: its own transaction, autocommit flag and isolation level |
| `Statement` | runs a fixed SQL string; never build it from user input |
| `PreparedStatement` | SQL with `?` placeholders and bound values: safe from injection, and reusable |
| `ResultSet` | a cursor over the rows of a query: `next()`, then `getXxx(column)` |
| `SQLException` | every database error; `getSQLState()` (a standard 5-character code) and `getErrorCode()` (the vendor's code) say what happened |
| Autocommit | on by default: each statement commits immediately; `setAutoCommit(false)` starts manual transactions |
| Batch | `addBatch()` many times, then one `executeBatch()`: fewer round trips |
| Connection pool | keeps open connections and lends them out, because opening one costs a network handshake and authentication |

## 3. Running the examples: the teaching driver and real drivers
> **In one line:** compile your program together with `jdbc-lab/MiniSqlite.java`, put the `jdbc-lab` folder on the classpath so `DriverManager` finds the driver, and use URLs like `jdbc:minisqlite::memory:`; for a real project, add a real driver dependency and change only the URL.
>
> **Picture:** a flight simulator with the same cockpit as the real plane: everything you practise transfers, and the instructor tells you the few things that feel different.

**To run any program from this note** (from the `backend` folder; `FirstQuery` is the example in section 4):

```bash
# not run: commands to type yourself in your own project folder (they compile into an out folder there)
javac -d out jdbc-lab/MiniSqlite.java FirstQuery.java   # compile your program together with the teaching driver
java -cp out:jdbc-lab FirstQuery                         # jdbc-lab holds META-INF/services, so DriverManager finds the driver
```

Programs read `shop.sql` from the current folder, so run them inside `backend`. The URL `jdbc:minisqlite::memory:` gives a fresh in-memory database per connection; `jdbc:minisqlite:shop.db?busy_timeout=0` opens a file, failing at once instead of waiting when it's locked.

**For a real project**, add one dependency and change the URL:

| Database | Maven dependency (groupId:artifactId) | URL |
|---|---|---|
| SQLite | `org.xerial:sqlite-jdbc` | `jdbc:sqlite:shop.db` |
| H2 (in-memory, great for tests) | `com.h2database:h2` | `jdbc:h2:mem:shop;DB_CLOSE_DELAY=-1` |
| PostgreSQL | `org.postgresql:postgresql` | `jdbc:postgresql://localhost:5432/shop` |
| MySQL | `com.mysql:mysql-connector-j` | `jdbc:mysql://localhost:3306/shop` |
| Oracle | `com.oracle.database.jdbc:ojdbc11` | `jdbc:oracle:thin:@//localhost:1521/FREEPDB1` |

**Where the teaching driver differs from production drivers** (so nothing here misleads you):
- **Fetching:** it fetches all rows of a query at once. Real drivers stream rows in chunks (`setFetchSize`); PostgreSQL needs autocommit off for that.
- **Error codes:** errors become `SQLException`s with standard-looking states: `23000` for constraint violations (as `SQLIntegrityConstraintViolationException`), `40001` for "database is locked", `HY000`/`42000` for the rest. The real sqlite-jdbc driver reports SQLite's own result codes instead.
- **Isolation:** `setTransactionIsolation` is recorded but changes nothing, because SQLite is always serializable.
- **Types:** only numbers, text and NULL are supported, plus `BigDecimal` and dates as text. There's no `getDate`, and no scrollable or updatable result sets.
- **Cost:** each connection starts a small Python process, which takes milliseconds, like a real network connection, so it's useful for showing why pools exist. Statements cost a pipe round trip each, so timings in this note are about **round trips and fsyncs**, not raw database speed.

## 4. Your first query: connect, prepare, bind, execute, read, close
> **In one line:** open the connection, statement and result set in a try-with-resources block so they close automatically (even on exceptions), bind parameters with `setXxx(index, value)` (1-based), and loop with `while (rs.next())`.
>
> **Picture:** borrowing a library book with a due-date slip: try-with-resources is the librarian who always takes the book back, even if you trip on the stairs.

```java
import java.nio.file.*;                                                          // read shop.sql
import java.sql.*;                                                               // the JDBC API

public class FirstQuery {                                                        // the five steps of every JDBC call
    static void loadShop(Connection c) throws Exception {                        // create the practice tables and rows
        String sql = String.join("\n", Files.readAllLines(Path.of("shop.sql")).stream().map(l -> l.split("--")[0]).toList()); // drop comments
        try (Statement s = c.createStatement()) {                                // a plain Statement is fine for trusted, fixed SQL
            for (String stmt : sql.split(";")) if (!stmt.isBlank()) s.executeUpdate(stmt); // one statement at a time
        }
    }

    public static void main(String[] args) throws Exception {                    // run once
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // 1. connect (closed automatically)
            loadShop(c);                                                         // the practice database
            System.out.println("connected to " + c.getMetaData().getDatabaseProductName() + " " + c.getMetaData().getDatabaseProductVersion()); // which database
            String sql = "SELECT id, name, joined FROM customers WHERE city = ? ORDER BY id"; // 2. SQL with a placeholder
            try (PreparedStatement ps = c.prepareStatement(sql)) {               // prepared once
                for (String city : new String[]{"Chennai", "Mumbai"}) {          // reused with different values
                    ps.setString(1, city);                                       // 3. bind parameter 1 (1-based!)
                    try (ResultSet rs = ps.executeQuery()) {                     // 4. execute: rows come back as a cursor
                        System.out.println(city + ":");                          // heading
                        while (rs.next()) {                                      // 5. move to the next row; false when done
                            System.out.printf("  %d %-6s joined %s%n", rs.getInt("id"), rs.getString("name"), rs.getString("joined")); // read by column label
                        }
                    }                                                            // result set closed here
                }
            }                                                                    // statement closed here
        }                                                                        // connection closed here
    }
}
```

```text
connected to SQLite 3.46.1
Chennai:
  1 Asha   joined 2025-01-10
  3 Meena  joined 2025-03-15
  7 Divya  joined 2025-06-30
Mumbai:
  4 John   joined 2025-03-20
```

Rules worth memorising from this program:
- **Indexes are 1-based**, both for parameters (`setString(1, …)`) and for columns (`getInt(1)`).
- **Read columns by label** (`rs.getString("name")`), not by position, unless you're counting columns in a tight loop: it survives someone adding a column to the `SELECT`.
- **Close in reverse order.** try-with-resources does it for you: `ResultSet`, then `PreparedStatement`, then `Connection`. Leaking connections is the number one production JDBC bug, and a pool hides it until the pool is empty.
- **A `ResultSet` is tied to its statement:** re-executing the statement or closing it closes the result set. Copy the values you need into objects before moving on.
- **The `PreparedStatement` was reused** with a new parameter. Real drivers can keep the parsed plan on the server (PostgreSQL switches to a server-side prepared statement after 5 executions by default).

## 5. PreparedStatement vs string concatenation: SQL injection
> **In one line:** never build SQL by gluing user input into the string; with `?` placeholders the value is sent separately and can never change the meaning of the SQL.
>
> **Picture:** a bank form with a box for the amount: whatever someone writes in the box is an amount, never a new instruction to the cashier.

A login-style lookup by name, first written the dangerous way and then the right way, fed a normal name, a name with an apostrophe, and an attack string:

```java
import java.nio.file.*;                                                          // read shop.sql
import java.sql.*;                                                               // JDBC
import java.util.*;                                                              // lists

public class InjectionDemo {                                                     // the same lookup, unsafe and safe
    static void loadShop(Connection c) throws Exception {                        // practice data
        String sql = String.join("\n", Files.readAllLines(Path.of("shop.sql")).stream().map(l -> l.split("--")[0]).toList()); // drop comments
        try (Statement s = c.createStatement()) { for (String st : sql.split(";")) if (!st.isBlank()) s.executeUpdate(st); } // run each statement
    }
    static List<String> unsafe(Connection c, String name) throws SQLException {  // DON'T: user input pasted into SQL
        String sql = "SELECT name, city FROM customers WHERE name = '" + name + "'"; // the input becomes part of the SQL text
        List<String> out = new ArrayList<>();                                    // results
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) { while (rs.next()) out.add(rs.getString(1)); } // run it
        return out;                                                              // rows found
    }
    static List<String> safe(Connection c, String name) throws SQLException {    // DO: a placeholder
        List<String> out = new ArrayList<>();                                    // results
        try (PreparedStatement ps = c.prepareStatement("SELECT name, city FROM customers WHERE name = ?")) { // fixed SQL text
            ps.setString(1, name);                                               // the input is only ever a value
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getString(1)); } // run it
        }
        return out;                                                              // rows found
    }
    public static void main(String[] args) throws Exception {                    // try three inputs
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // fresh database
            loadShop(c);                                                         // data
            for (String input : new String[]{"Asha", "O'Brien", "x' OR '1'='1"}) { // normal, apostrophe, attack
                String u;                                                        // unsafe result
                try { u = unsafe(c, input).toString(); } catch (SQLException e) { u = "ERROR " + e.getMessage(); } // may even crash
                System.out.printf("%-14s unsafe: %-62s safe: %s%n", input, u, safe(c, input)); // compare
            }
        }
    }
}
```

```text
Asha           unsafe: [Asha]                                                         safe: [Asha]
O'Brien        unsafe: ERROR near "Brien": syntax error                               safe: []
x' OR '1'='1   unsafe: [Asha, Ravi, Meena, John, Priya, Karthik, Divya, Arun]         safe: []
```

- The attack string turned the `WHERE` into `name = 'x' OR '1'='1'`, which is always true, so the **unsafe** version returned every customer. With `'; DROP TABLE customers; --` on a driver that allows multiple statements, it could delete data.
- An honest customer called O'Brien **crashed** the unsafe version: the apostrophe ended the string early. Injection bugs are also everyday correctness bugs.
- The **safe** version treated each input as a plain value: it found Asha, found no O'Brien, and found nobody literally named `x' OR '1'='1`.
- Placeholders work for **values only**, not for table names, column names or `ORDER BY` directions. For those, pick from a fixed allow-list in code (`Map.of("name", "name", "joined", "joined").get(userChoice)`), never pass the input through.
- `LIKE` searches still use a placeholder: `WHERE name LIKE ?` with `ps.setString(1, prefix + "%")`. Escape `%` and `_` in the user's text if they should be literal.

## 6. Reading values: types, NULL and the `wasNull` trap
> **In one line:** `getInt`, `getLong`, `getDouble` and `getBoolean` return 0 or false for SQL NULL, so a missing value looks like a real zero; use `getObject(col, Integer.class)`-style reads or check `wasNull()` straight after the getter.
>
> **Picture:** an exam sheet where a blank answer is marked as "0": you can't tell "didn't answer" from "answered zero" unless someone ticks a "blank" box.

```java
import java.sql.*;                                                               // JDBC

public class NullTrap {                                                          // NULL vs zero
    public static void main(String[] args) throws Exception {                    // run once
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:"); Statement s = c.createStatement()) { // fresh database
            s.executeUpdate("CREATE TABLE readings (sensor TEXT, value INTEGER)"); // a nullable column
            s.executeUpdate("INSERT INTO readings VALUES ('kitchen', 0), ('garage', NULL), ('attic', 21)"); // a real 0, a missing value, a normal one
            try (ResultSet rs = s.executeQuery("SELECT sensor, value FROM readings ORDER BY sensor")) { // read them
                while (rs.next()) {                                              // each row
                    int naive = rs.getInt("value");                              // NULL silently becomes 0
                    boolean missing = rs.wasNull();                              // must be asked right after the getter
                    Object boxed = rs.getObject("value");                        // null stays null (an Integer otherwise)
                    Integer value = missing ? null : naive;                      // the correct Java value
                    System.out.printf("%-8s getInt=%-3d wasNull=%-5b getObject=%-5s -> %s%n", rs.getString("sensor"), naive, missing, boxed, value == null ? "no reading" : value + " degrees"); // compare
                }
            }
            try (ResultSet rs = s.executeQuery("SELECT AVG(value) AS avg_value, COUNT(value) AS n, COUNT(*) AS all_rows FROM readings")) { // aggregates and NULL
                rs.next();                                                       // one row
                System.out.println("AVG ignores NULL: " + rs.getDouble("avg_value") + " over " + rs.getInt("n") + " of " + rs.getInt("all_rows") + " rows"); // (0 + 21) / 2
            }
        }
    }
}
```

```text
attic    getInt=21  wasNull=false getObject=21    -> 21 degrees
garage   getInt=0   wasNull=true  getObject=null  -> no reading
kitchen  getInt=0   wasNull=false getObject=0     -> 0 degrees
AVG ignores NULL: 10.5 over 2 of 3 rows
```

Type mapping to remember (standard JDBC):

| SQL type | Getter | Java type | NULL gives |
|---|---|---|---|
| `INTEGER`, `BIGINT` | `getInt`, `getLong` | `int`, `long` | 0, so check `wasNull()` |
| `NUMERIC(12,2)`, money | `getBigDecimal` | `BigDecimal` | `null` (never use `double` for money) |
| `REAL`, `DOUBLE` | `getDouble` | `double` | 0.0, so check `wasNull()` |
| `VARCHAR`, `TEXT` | `getString` | `String` | `null` |
| `BOOLEAN` | `getBoolean` | `boolean` | false, so check `wasNull()` |
| `DATE`, `TIMESTAMP` | `getObject(i, LocalDate.class)`, `getObject(i, OffsetDateTime.class)` | `java.time` types (JDBC 4.2) | `null` |
| any | `getObject(i)` / `getObject(i, Integer.class)` | boxed type | `null` |

Since JDBC 4.1, `rs.getObject("value", Integer.class)` returns `null` for SQL NULL and is the neatest option (JDBC 4.2 added the `java.time` classes). The teaching driver supports it for `Integer`, `Long`, `Double`, `String` and `BigDecimal` but not for dates. The program above uses `wasNull()` because that works on every driver. On the way in, use `ps.setNull(i, Types.INTEGER)` (or `setObject(i, null)`) for NULL; `setInt` can't take a null.

## 7. Writing: executeUpdate, row counts and generated keys
> **In one line:** `executeUpdate()` returns how many rows changed, so check it; pass `Statement.RETURN_GENERATED_KEYS` to `prepareStatement` and read `getGeneratedKeys()` to learn the id the database assigned.
>
> **Picture:** handing in a parcel at the post office: the receipt says how many parcels were accepted and gives each a tracking number.

```java
import java.nio.file.*;                                                          // read shop.sql
import java.sql.*;                                                               // JDBC

public class WriteDemo {                                                         // insert, update, delete with counts and keys
    static void loadShop(Connection c) throws Exception {                        // practice data
        String sql = String.join("\n", Files.readAllLines(Path.of("shop.sql")).stream().map(l -> l.split("--")[0]).toList()); // drop comments
        try (Statement s = c.createStatement()) { for (String st : sql.split(";")) if (!st.isBlank()) s.executeUpdate(st); } // run each statement
    }
    public static void main(String[] args) throws Exception {                    // run once
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // fresh database
            loadShop(c);                                                         // data
            long newId;                                                          // the id the database assigns
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO customers (name, city, joined) VALUES (?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) { // ask for keys
                ps.setString(1, "Farah"); ps.setString(2, "Pune"); ps.setString(3, "2025-12-04"); // bind the values
                int rows = ps.executeUpdate();                                   // run: rows inserted
                try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); newId = keys.getLong(1); } // the new primary key
                System.out.println("inserted " + rows + " row, new id " + newId); // 1 row, id 9
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE products SET price_cents = price_cents * 9 / 10 WHERE category = ?")) { // 10% off a category
                ps.setString(1, "Stationery"); System.out.println("discounted " + ps.executeUpdate() + " stationery products"); // 2 rows
                ps.setString(1, "Toys"); System.out.println("discounted " + ps.executeUpdate() + " toys (no such category: 0 is not an error)"); // 0 rows
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM customers WHERE id = ?")) { // delete by key
                ps.setLong(1, newId);                                            // the customer we just added
                int rows = ps.executeUpdate();                                   // 1 if it existed
                if (rows != 1) throw new IllegalStateException("expected to delete exactly one customer, deleted " + rows); // guard
                System.out.println("deleted customer " + newId + ": " + rows + " row"); // confirm
            }
        }
    }
}
```

```text
inserted 1 row, new id 9
discounted 2 stationery products
discounted 0 toys (no such category: 0 is not an error)
deleted customer 9: 1 row
```

- **0 rows is not an exception.** An `UPDATE` that matched nothing returns 0. Treat it as "not found" (an HTTP 404) or "conflict" (an optimistic-lock failure), never as success.
- **Generated keys:** PostgreSQL also supports `INSERT … RETURNING id` (read it with `executeQuery`), and SQLite 3.35+ supports `RETURNING` too. MySQL drivers return `AUTO_INCREMENT` values through `getGeneratedKeys`. Oracle needs the column names: `prepareStatement(sql, new String[]{"ID"})`.
- **DDL** through `executeUpdate` returns 0.

## 8. Transactions in JDBC: setAutoCommit(false), commit, rollback
> **In one line:** turn autocommit off, run the statements, `commit()` if all succeed, `rollback()` in the `catch` block if anything throws, and restore autocommit in `finally` (essential with pools, where the connection goes back to be reused).
>
> **Picture:** a theatre's safety curtain: everything happens behind it until the cue (commit); if anything goes wrong, the curtain stays down and the stage is reset.

The template every Java developer should be able to write from memory, used for a transfer that must fail when the source account would go negative:

```java
import java.sql.*;                                                               // JDBC

public class TransferDemo {                                                      // the commit/rollback template
    static void transfer(Connection c, String from, String to, int amount) throws SQLException { // one unit of work
        boolean oldAutoCommit = c.getAutoCommit();                               // remember, to restore later
        c.setAutoCommit(false);                                                  // start manual transaction mode
        try (PreparedStatement debit = c.prepareStatement("UPDATE accounts SET balance = balance - ? WHERE name = ?"); // statements
             PreparedStatement credit = c.prepareStatement("UPDATE accounts SET balance = balance + ? WHERE name = ?")) { // both prepared up front
            credit.setInt(1, amount); credit.setString(2, to);                   // bind the credit
            if (credit.executeUpdate() != 1) throw new SQLException("no account " + to); // missing account: fail
            debit.setInt(1, amount); debit.setString(2, from);                   // bind the debit
            if (debit.executeUpdate() != 1) throw new SQLException("no account " + from); // the CHECK may also throw here
            c.commit();                                                          // both succeeded: make them permanent
        } catch (SQLException e) {                                               // anything failed
            c.rollback();                                                        // undo everything since setAutoCommit(false)
            throw e;                                                             // let the caller know
        } finally {                                                              // always
            c.setAutoCommit(oldAutoCommit);                                      // leave the connection as we found it
        }
    }
    static String balances(Connection c) throws SQLException {                   // current state as text
        StringBuilder b = new StringBuilder();                                   // output
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT name, balance FROM accounts ORDER BY name")) { // read
            while (rs.next()) b.append(rs.getString(1)).append('=').append(rs.getInt(2)).append(' '); // name=balance
        }
        return b.toString().trim();                                              // e.g. Asha=100 Ravi=50
    }
    public static void main(String[] args) throws Exception {                    // three transfers
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // fresh database
            try (Statement s = c.createStatement()) {                            // schema with a rule
                s.executeUpdate("CREATE TABLE accounts (name TEXT PRIMARY KEY, balance INTEGER NOT NULL CHECK (balance >= 0))"); // never negative
                s.executeUpdate("INSERT INTO accounts VALUES ('Asha', 100), ('Ravi', 50)"); // total 150
            }
            Object[][] tries = {{"Asha", "Ravi", 30}, {"Asha", "Ravi", 500}, {"Asha", "Nobody", 10}}; // ok, too much, unknown account
            for (Object[] t : tries) {                                           // each attempt
                String result;                                                   // what happened
                try { transfer(c, (String) t[0], (String) t[1], (Integer) t[2]); result = "committed"; } // success
                catch (SQLException e) { result = "rolled back (" + e.getMessage() + ")"; } // failure
                System.out.printf("%s -> %-6s %3d: %-52s | %s | autocommit=%b%n", t[0], t[1], t[2], result, balances(c), c.getAutoCommit()); // state after
            }
        }
    }
}
```

```text
Asha -> Ravi    30: committed                                            | Asha=70 Ravi=80 | autocommit=true
Asha -> Ravi   500: rolled back (CHECK constraint failed: balance >= 0)  | Asha=70 Ravi=80 | autocommit=true
Asha -> Nobody  10: rolled back (no account Nobody)                      | Asha=70 Ravi=80 | autocommit=true
```

**Dry run 1: the 500 transfer through the template**

| Step | Code | Database state (inside the transaction) | Visible to others |
|---|---|---|---|
| 1 | `setAutoCommit(false)` | Asha 70, Ravi 80 | Asha 70, Ravi 80 |
| 2 | credit Ravi +500 → 1 row | Asha 70, Ravi **580** | unchanged (not committed) |
| 3 | debit Asha −500 → the CHECK fails, so `SQLException` | Asha 70 (statement undone), Ravi 580 | unchanged |
| 4 | `catch`: `rollback()` | Asha 70, Ravi 80 | unchanged |
| 5 | `finally`: `setAutoCommit(true)` | back to autocommit mode | |
| 6 | the exception reaches `main` | the total is still 150 | Asha 70, Ravi 80 |

Without step 4 the credit would still be pending, and the next statement on this connection (in a pool, possibly another user's request) could commit it. With `setAutoCommit(true)` in step 5, JDBC itself **commits** any open transaction. That's why the rollback must come first.

Notes on the template:
- **Spring's `@Transactional`** generates exactly this code around your method (rollback on unchecked exceptions by default). Knowing the template explains its rules, such as "calling a `@Transactional` method from the same class bypasses the proxy, so there's no transaction".
- **Savepoints in JDBC:** `Savepoint sp = c.setSavepoint("gift"); …; c.rollback(sp);`, the same as Day 4's SQL `SAVEPOINT`.
- **Isolation per connection:** `c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ)`, set before the transaction starts. Pools reset it when the connection is returned.

## 9. Many rows: autocommit vs one transaction vs batches
> **In one line:** in autocommit mode every insert is its own transaction with its own disk flush, so inserting thousands of rows one by one is slow; wrap them in one transaction (and use `addBatch`/`executeBatch` to cut network round trips).
>
> **Picture:** posting 1,000 letters: one trip to the post office per letter, versus one trip with a sack.

```java
import java.nio.file.*;                                                          // temp file
import java.sql.*;                                                               // JDBC

public class BatchDemo {                                                         // 1,000 inserts three ways, on a real file
    static long insert(Connection c, String mode) throws SQLException {          // returns elapsed nanoseconds
        try (Statement s = c.createStatement()) { s.executeUpdate("DELETE FROM events"); } // start empty
        long t0 = System.nanoTime();                                             // start the clock
        if (!mode.equals("autocommit")) c.setAutoCommit(false);                  // one transaction for the whole load
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO events (id, payload) VALUES (?, ?)")) { // prepared once
            for (int i = 1; i <= 1000; i++) {                                    // 1,000 rows
                ps.setInt(1, i); ps.setString(2, "event " + i);                  // bind
                if (mode.equals("batch")) ps.addBatch(); else ps.executeUpdate(); // queue it, or send it now
            }
            if (mode.equals("batch")) ps.executeBatch();                         // send the queued rows
        }
        if (!mode.equals("autocommit")) { c.commit(); c.setAutoCommit(true); }   // one flush to disk
        return System.nanoTime() - t0;                                           // elapsed
    }
    public static void main(String[] args) throws Exception {                    // compare
        Path file = Files.createTempFile("batch", ".db");                        // a real database file: commits must reach the disk
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite:" + file)) { // connect
            try (Statement s = c.createStatement()) { s.executeUpdate("CREATE TABLE events (id INTEGER PRIMARY KEY, payload TEXT)"); } // table
            long auto = insert(c, "autocommit"), txn = insert(c, "transaction"), batch = insert(c, "batch"); // three loads
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT COUNT(*), SUM(id) FROM events")) { rs.next(); System.out.println("rows after the last load: " + rs.getInt(1) + ", sum of ids: " + rs.getLong(2)); } // 1000, 500500
            System.out.println("one transaction at least 10x faster than autocommit: " + (txn * 10 < auto)); // timings vary: print a comparison
            System.out.println("batch inside a transaction at least 10x faster than autocommit: " + (batch * 10 < auto)); // same for the batch
        } finally { Files.deleteIfExists(file); Files.deleteIfExists(Path.of(file + "-journal")); } // clean up
    }
}
```

```text
rows after the last load: 1000, sum of ids: 500500
one transaction at least 10x faster than autocommit: true
batch inside a transaction at least 10x faster than autocommit: true
```

Measured on this machine (three runs of the same loads with timing printed): autocommit took **345–575 ms**, while one transaction and the batch each took **23–28 ms**. Almost all the autocommit time is 1,000 separate commits, each waiting for the disk.

- **Batches save round trips** to a **server** database: with real drivers, 1,000 single inserts over a network are 1,000 round trips, and a batch is one or a few. MySQL's driver needs `rewriteBatchedStatements=true` to really combine them; PostgreSQL's has `reWriteBatchedInserts=true`. The teaching driver sends batch entries one by one over its pipe, so here the batch and the plain transaction cost about the same.
- **Batch size:** flush every 500–5,000 rows (`executeBatch()` in the loop) so memory stays bounded.
- **Errors:** a failing row throws `BatchUpdateException`; `getUpdateCounts()` says which rows ran. Inside a transaction, roll back the whole load.
- **The fastest bulk path** is the database's own loader: PostgreSQL `COPY` (`CopyManager` in its JDBC driver), MySQL `LOAD DATA`.

## 10. Concurrency from Java: version checks and a retry helper
> **In one line:** Day 4's lost update happens just as easily through JDBC; prevent it with a guarded `UPDATE … WHERE version = ?` and check `executeUpdate() == 1`, and wrap transactions in a helper that retries the **whole** unit of work on retryable errors (SQLSTATE `40001`, deadlocks, `SQLITE_BUSY`).
>
> **Picture:** a ticket booth with a "now serving" number: if your number was called while you were filling in the form, you go back to the end of the queue and start again.

```java
import java.nio.file.*;                                                          // temp file
import java.sql.*;                                                               // JDBC
import java.util.concurrent.*;                                                   // a background thread holding a lock

public class ConcurrencyDemo {                                                   // lost update, version check, retry helper
    interface Work<T> { T run(Connection c) throws SQLException; }               // a unit of work inside a transaction

    static <T> T inTransaction(Connection c, int maxAttempts, Work<T> work, int[] attemptsUsed) throws SQLException { // retry the whole unit
        for (int attempt = 1; ; attempt++) {                                     // until success or give up
            attemptsUsed[0] = attempt;                                           // report how many tries it took
            c.setAutoCommit(false);                                              // start a transaction
            try {                                                                // one attempt
                T result = work.run(c);                                          // all statements of the unit
                c.commit();                                                      // success
                return result;                                                   // done
            } catch (SQLException e) {                                           // something failed
                c.rollback();                                                    // always undo the partial attempt
                boolean retryable = "40001".equals(e.getSQLState()) || "40P01".equals(e.getSQLState()); // serialization failure, deadlock (PostgreSQL)
                if (!retryable || attempt == maxAttempts) throw e;               // give up: not retryable, or out of attempts
                try { Thread.sleep(20L * attempt); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw e; } // back off a little longer each time
            } finally { c.setAutoCommit(true); }                                 // leave the connection clean
        }
    }
    static int qty(Connection c) throws SQLException {                           // current stock
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT qty FROM stock WHERE id = 1")) { rs.next(); return rs.getInt(1); } // one value
    }
    public static void main(String[] args) throws Exception {                    // three experiments
        Path file = Files.createTempFile("conc", ".db");                         // shared database file
        String url = "jdbc:minisqlite:" + file + "?busy_timeout=0";              // fail fast instead of waiting
        try (Connection a = DriverManager.getConnection(url); Connection b = DriverManager.getConnection(url)) { // two "requests"
            try (Statement s = a.createStatement()) {                            // setup
                s.executeUpdate("PRAGMA journal_mode = WAL");                    // readers don't block the writer
                s.executeUpdate("CREATE TABLE stock (id INTEGER PRIMARY KEY, qty INTEGER, version INTEGER)"); // versioned row
                s.executeUpdate("INSERT INTO stock VALUES (1, 10, 0)");          // 10 units, version 0
            }
            int qa = qty(a), qb = qty(b);                                        // 1. both read 10
            try (PreparedStatement w = a.prepareStatement("UPDATE stock SET qty = ? WHERE id = 1")) { w.setInt(1, qa - 1); w.executeUpdate(); } // A writes 9
            try (PreparedStatement w = b.prepareStatement("UPDATE stock SET qty = ? WHERE id = 1")) { w.setInt(1, qb - 1); w.executeUpdate(); } // B writes 9
            System.out.println("1. read-modify-write: stock " + qty(a) + " (two sales, should be 8)"); // lost update

            String guarded = "UPDATE stock SET qty = qty - 1, version = version + 1 WHERE id = 1 AND version = ?"; // 2. optimistic
            int va, vb;                                                          // versions each request saw
            try (Statement s = a.createStatement(); ResultSet rs = s.executeQuery("SELECT version FROM stock WHERE id = 1")) { rs.next(); va = rs.getInt(1); } // A reads the version
            try (Statement s = b.createStatement(); ResultSet rs = s.executeQuery("SELECT version FROM stock WHERE id = 1")) { rs.next(); vb = rs.getInt(1); } // B reads the same version
            int ra, rb;                                                          // rows changed
            try (PreparedStatement w = a.prepareStatement(guarded)) { w.setInt(1, va); ra = w.executeUpdate(); } // A wins
            try (PreparedStatement w = b.prepareStatement(guarded)) { w.setInt(1, vb); rb = w.executeUpdate(); } // B is stale: 0 rows
            System.out.println("2. version check: A changed " + ra + " row, B changed " + rb + " rows -> B must reload and retry; stock " + qty(a)); // no silent overwrite

            ExecutorService bg = Executors.newSingleThreadExecutor();            // 3. another session holds the write lock for a moment
            CountDownLatch locked = new CountDownLatch(1);                       // signal: the lock is taken
            Future<?> holder = bg.submit(() -> {                                 // background "long transaction"
                try (Connection h = DriverManager.getConnection(url); Statement s = h.createStatement()) { // its own connection
                    s.executeUpdate("BEGIN IMMEDIATE"); locked.countDown();      // take the write lock
                    Thread.sleep(150); s.executeUpdate("COMMIT");                // hold it for 150 ms
                } catch (Exception e) { throw new RuntimeException(e); }         // surface problems
                return null;                                                     // Callable result
            });
            locked.await();                                                      // wait until the lock is really held
            int[] attempts = {0};                                                // filled by the helper
            int left = inTransaction(b, 10, c -> {                               // sell one unit, retrying on SQLITE_BUSY
                try (PreparedStatement w = c.prepareStatement("UPDATE stock SET qty = qty - 1 WHERE id = 1 AND qty >= 1")) { if (w.executeUpdate() != 1) throw new SQLException("sold out", "P0001"); } // atomic and guarded
                return qty(c);                                                   // read inside the same transaction
            }, attempts);                                                        // how many tries
            holder.get(); bg.shutdown();                                         // background done
            System.out.println("3. retry helper: succeeded after more than one attempt: " + (attempts[0] > 1) + ", stock now " + left); // retried, then sold
        } finally { for (String suffix : new String[]{"", "-wal", "-shm"}) Files.deleteIfExists(Path.of(file + suffix)); } // clean up
    }
}
```

```text
1. read-modify-write: stock 9 (two sales, should be 8)
2. version check: A changed 1 row, B changed 0 rows -> B must reload and retry; stock 8
3. retry helper: succeeded after more than one attempt: true, stock now 7
```

- The helper retries the **whole** unit, including the reads, because after a serialization failure everything read in that transaction may be stale.
- **What's retryable:** SQLSTATE `40001` (serialization failure; MySQL deadlock 1213 also maps to `40001`), `40P01` (PostgreSQL deadlock) and lock timeouts. Not retryable: constraint violations (`23xxx`), syntax errors (`42xxx`), and business errors like "sold out".
- **Cap the attempts and back off** (here 20 ms, 40 ms, …). Infinite retry loops turn a contention spike into an outage.
- **Idempotency:** if the commit itself times out, you don't know whether it happened. Retrying a payment is safe only with an idempotency key (Day 4's practice problem 5).
- Spring offers this as `@Retryable` around `@Transactional` (the retry must sit **outside** the transaction).

## 11. Connection pools and DataSource
> **In one line:** opening a connection costs a network handshake, authentication and session setup (milliseconds), while a query on an open connection can take microseconds, so applications keep a small **pool** of open connections, lend one per request, and get it back when the code calls `close()`.
>
> **Picture:** a bike-sharing dock: you don't build a bike for each trip; you take one, ride, and dock it for the next person.

The program builds a tiny pool on top of the same driver. Its `close()` returns the connection to the pool instead of closing it, exactly the trick real pools (HikariCP, the default in Spring Boot) use. It measures the difference and runs 3 threads through a 2-connection pool:

```java
import java.lang.reflect.*;                                                      // Proxy: intercept close()
import java.sql.*;                                                               // JDBC
import java.util.concurrent.*;                                                   // queue, threads, counters
import java.util.concurrent.atomic.*;                                            // thread-safe counters

public class PoolDemo {                                                          // a minimal connection pool
    static final String URL = "jdbc:minisqlite::memory:";                        // each physical connection = a new session
    static final AtomicInteger physicalOpens = new AtomicInteger();              // how many real connections were created
    static final AtomicInteger inUse = new AtomicInteger(), maxInUse = new AtomicInteger(); // borrowed now, and the peak

    static final class TinyPool {                                                // fixed-size pool
        final BlockingQueue<Connection> idle;                                    // connections waiting to be borrowed
        TinyPool(int size) throws SQLException {                                 // open all connections up front
            idle = new ArrayBlockingQueue<>(size);                               // capacity = pool size
            for (int i = 0; i < size; i++) { idle.add(DriverManager.getConnection(URL)); physicalOpens.incrementAndGet(); } // real connections
        }
        Connection borrow() throws Exception {                                   // like dataSource.getConnection()
            Connection real = idle.poll(2, TimeUnit.SECONDS);                    // wait for a free one (Hikari: connectionTimeout)
            if (real == null) throw new SQLTransientConnectionException("pool exhausted"); // everyone is busy for too long
            maxInUse.accumulateAndGet(inUse.incrementAndGet(), Math::max);       // track the peak
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> { // wrapper
                if (m.getName().equals("close")) {                               // the user "closes" it...
                    if (!real.getAutoCommit()) { real.rollback(); real.setAutoCommit(true); } // ...reset its state, as real pools do
                    inUse.decrementAndGet(); idle.add(real); return null;        // ...and it goes back to the pool
                }
                try { return m.invoke(real, a); } catch (InvocationTargetException e) { throw e.getCause(); } // everything else goes to the real connection
            });
        }
    }
    static int query(Connection c) throws SQLException {                         // a tiny unit of work
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT 6 * 7")) { rs.next(); return rs.getInt(1); } // 42
    }
    public static void main(String[] args) throws Exception {                    // compare and demonstrate
        long t0 = System.nanoTime();                                             // 20 requests, each opening its own connection
        for (int i = 0; i < 20; i++) try (Connection c = DriverManager.getConnection(URL)) { query(c); } // open, query, really close
        long noPool = System.nanoTime() - t0;                                    // elapsed
        TinyPool pool = new TinyPool(2);                                         // 2 connections, opened once
        t0 = System.nanoTime();                                                  // 20 requests through the pool
        for (int i = 0; i < 20; i++) try (Connection c = pool.borrow()) { query(c); } // borrow, query, return
        long pooled = System.nanoTime() - t0;                                    // elapsed
        System.out.println("pool at least 10x faster for 20 small requests: " + (pooled * 10 < noPool)); // timings vary: print a comparison

        ExecutorService threads = Executors.newFixedThreadPool(3);               // 3 request threads share 2 connections
        AtomicInteger served = new AtomicInteger();                              // completed requests
        for (int i = 0; i < 15; i++) threads.submit(() -> {                      // 15 requests
            try (Connection c = pool.borrow()) { if (query(c) == 42) served.incrementAndGet(); Thread.sleep(5); } // hold it briefly
            catch (Exception e) { System.out.println("failed: " + e); }          // pool exhausted or SQL error
            return null;                                                         // Callable result
        });
        threads.shutdown(); threads.awaitTermination(10, TimeUnit.SECONDS);      // wait for all
        System.out.println("requests served: " + served.get() + ", physical connections ever opened by the pool: " + (physicalOpens.get()) + ", most borrowed at once: " + maxInUse.get()); // 15, 2, 2
    }
}
```

```text
pool at least 10x faster for 20 small requests: true
requests served: 15, physical connections ever opened by the pool: 2, most borrowed at once: 2
```

Measured on this machine (three runs, timings printed separately): 20 requests opening their own connections took **370–381 ms**; through the pool they took **12–17 ms** (mostly pipe round trips and first-call warm-up). The teaching driver starts a process per connection; a real PostgreSQL connection costs a TCP handshake, TLS, authentication and a server backend process, similar magnitudes.

**Dry run 2: three threads, a pool of two**

| Time | Thread 1 | Thread 2 | Thread 3 | Idle connections |
|---|---|---|---|---|
| 0 | borrows C1 | borrows C2 | `borrow()`: queue empty, **waits** | none |
| 1 | `close()` → C1 returned | still working | gets C1 | none |
| 2 | borrows again: waits | `close()` → C2 returned | working | none (thread 1 takes C2) |
| 3 | working on C2 | borrows: waits | `close()` → C1 returned | none (thread 2 takes C1) |

With 3 threads and 2 connections, someone always waits briefly, and nobody fails unless a wait exceeds the timeout (2 s here; HikariCP's `connectionTimeout` defaults to 30 s).

**Pool rules for production:**
- **Size:** small. HikariCP's guidance is roughly `connections ≈ CPU cores × 2 + effective disk spindles` on the **database** side, often 10–20 for a whole service. More connections than the database can run at once only adds contention.
- **Always close** (try-with-resources). A leaked connection never returns, and after `maximumPoolSize` leaks every request times out. Hikari's `leakDetectionThreshold` logs where the leaked connection was borrowed.
- **The pool resets state on return** (autocommit, isolation, read-only), but don't rely on it: restore what you change.
- **Use `DataSource`** in application code (`dataSource.getConnection()`). Spring Boot builds the HikariCP `DataSource` from `spring.datasource.url`, `username` and `password`.

## 12. Mapping rows to objects: a small DAO, and the N+1 query problem
> **In one line:** keep SQL in one place (a DAO or repository) that maps each row to an object with a small row-mapper function; and never run one query per item in a loop (N+1), when one join or `IN` query can fetch everything.
>
> **Picture:** a waiter who takes the whole table's order at once, versus one trip to the kitchen per person.

```java
import java.nio.file.*;                                                          // read shop.sql
import java.sql.*;                                                               // JDBC
import java.util.*;                                                              // lists and maps

public class DaoDemo {                                                           // records, a row mapper, and N+1 vs one query
    record Customer(long id, String name, String city) {}                        // one row as an immutable object
    interface RowMapper<T> { T map(ResultSet rs) throws SQLException; }          // how to turn the current row into a T
    static int queries = 0;                                                      // statements sent, to expose N+1

    static <T> List<T> query(Connection c, String sql, RowMapper<T> mapper, Object... params) throws SQLException { // generic helper (like JdbcTemplate.query)
        queries++;                                                               // count every round trip
        try (PreparedStatement ps = c.prepareStatement(sql)) {                   // always a PreparedStatement
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]); // bind 1..n
            try (ResultSet rs = ps.executeQuery()) {                             // run
                List<T> out = new ArrayList<>();                                 // mapped rows
                while (rs.next()) out.add(mapper.map(rs));                       // map each row
                return out;                                                      // copied out before the result set closes
            }
        }
    }
    static final RowMapper<Customer> CUSTOMER = rs -> new Customer(rs.getLong("id"), rs.getString("name"), rs.getString("city")); // the mapping, written once

    public static void main(String[] args) throws Exception {                    // compare two ways to get order counts per customer
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:")) { // fresh database
            String sql = String.join("\n", Files.readAllLines(Path.of("shop.sql")).stream().map(l -> l.split("--")[0]).toList()); // practice data
            try (Statement s = c.createStatement()) { for (String st : sql.split(";")) if (!st.isBlank()) s.executeUpdate(st); } // load it
            queries = 0;                                                         // N+1: one query for the list, one per customer
            Map<String, Integer> nPlusOne = new LinkedHashMap<>();               // name -> orders
            for (Customer cu : query(c, "SELECT id, name, city FROM customers ORDER BY id", CUSTOMER)) // 1 query
                nPlusOne.put(cu.name(), query(c, "SELECT COUNT(*) AS n FROM orders WHERE customer_id = ?", rs -> rs.getInt("n"), cu.id()).get(0)); // + 1 per customer
            int nPlusOneQueries = queries;                                       // how many round trips
            queries = 0;                                                         // one query with a join and GROUP BY
            Map<String, Integer> oneQuery = new LinkedHashMap<>();               // same answer
            for (Object[] row : query(c, "SELECT c.name, COUNT(o.id) AS n FROM customers c LEFT JOIN orders o ON o.customer_id = c.id GROUP BY c.id, c.name ORDER BY c.id", rs -> new Object[]{rs.getString("name"), rs.getInt("n")})) // Day 2's LEFT JOIN + COUNT(key)
                oneQuery.put((String) row[0], (Integer) row[1]);                 // collect
            System.out.println("same result: " + nPlusOne.equals(oneQuery) + " -> " + oneQuery); // identical maps
            System.out.println("queries sent: N+1 = " + nPlusOneQueries + ", join = " + queries); // 9 vs 1
            System.out.println("customers in Chennai: " + query(c, "SELECT id, name, city FROM customers WHERE city = ? ORDER BY id", CUSTOMER, "Chennai")); // records print nicely
        }
    }
}
```

```text
same result: true -> {Asha=3, Ravi=2, Meena=2, John=1, Priya=1, Karthik=1, Divya=1, Arun=0}
queries sent: N+1 = 9, join = 1
customers in Chennai: [Customer[id=1, name=Asha, city=Chennai], Customer[id=3, name=Meena, city=Chennai], Customer[id=7, name=Divya, city=Chennai]]
```

- With 8 customers, N+1 is 9 queries. With 10,000 customers on a network database at 0.5 ms per round trip, it's 5 seconds of pure waiting. **ORMs create N+1 silently** with lazy-loaded relations (Hibernate's `@OneToMany` iterated in a loop); the fixes are join fetches, `@EntityGraph`, batch fetching, or the explicit `IN (…)` query.
- The DAO keeps SQL out of business code, and its row mapper is the single place where column names meet Java fields. Spring's `JdbcTemplate.query(sql, rowMapper, args…)` is this helper, made production-ready.
- Records (Java 16+) are ideal row objects: immutable, with `equals`, `hashCode` and `toString` for free.

## 13. How it works inside: DriverManager, drivers, proxies and the wire
> **In one line:** `DriverManager` loads every driver listed in `META-INF/services/java.sql.Driver` files on the classpath and asks each one "is this URL yours?". The chosen driver returns its own `Connection` implementation, which turns your `prepareStatement`/`setXxx`/`executeQuery` calls into messages on the database's protocol, and decodes the reply into a `ResultSet`.
>
> **Picture:** a hotel concierge with a list of taxi companies: you say where you're going (the URL), the concierge calls the company that serves that route, and from then on you talk to that driver directly.

**13.1 Discovery.** Since JDBC 4 (Java 6), no `Class.forName("org.postgresql.Driver")` is needed: the driver jar contains a file `META-INF/services/java.sql.Driver` naming its class, and `java.util.ServiceLoader` finds it. This note's [jdbc-lab](jdbc-lab/) folder has the same file, which is why `-cp out:jdbc-lab` is enough. If no driver accepts the URL, you get the famous `SQLException: No suitable driver found for jdbc:…`, which means a missing jar or a typo in the URL.

**13.2 Interfaces + proxies.** Your code only ever sees interfaces (`Connection`, `PreparedStatement`), so anything can sit in between: pools (section 11), statement loggers (P6Spy, datasource-proxy), tracing (OpenTelemetry), or Spring's transaction-aware `DataSource`. The program wraps a connection with a `java.lang.reflect.Proxy` that logs every statement and its time. The teaching driver is built the same way:

```java
import java.lang.reflect.*;                                                      // Proxy and InvocationHandler
import java.sql.*;                                                               // JDBC
import java.util.*;                                                              // list of drivers

public class LoggingProxyDemo {                                                  // intercept JDBC calls without touching the driver
    static Connection logged(Connection real, List<String> log) {                // wrap a connection
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> { // every Connection call
            Object result;                                                       // what the real method returns
            try { result = m.invoke(real, a); } catch (InvocationTargetException e) { throw e.getCause(); } // forward, unwrap errors
            if (m.getName().equals("prepareStatement")) {                        // wrap statements too, to see executions
                PreparedStatement ps = (PreparedStatement) result; String sql = (String) a[0]; Map<Integer, Object> binds = new TreeMap<>(); // remember SQL and parameters
                return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class}, (q, mm, aa) -> { // statement wrapper
                    if (mm.getName().startsWith("set") && aa != null && aa.length == 2 && aa[0] instanceof Integer i) binds.put(i, aa[1]); // capture binds
                    long t0 = System.nanoTime();                                 // time the call
                    try { return mm.invoke(ps, aa); } catch (InvocationTargetException e) { throw e.getCause(); } // forward
                    finally { if (mm.getName().startsWith("execute")) log.add(String.format("%s %s binds=%s (%s)", mm.getName(), sql, binds.values(), System.nanoTime() - t0 < 1_000_000_000L ? "under 1 s" : "slow")); } // log executions
                });
            }
            return result;                                                       // other methods unchanged
        });
    }
    public static void main(String[] args) throws Exception {                    // demonstrate
        Collections.list(DriverManager.getDrivers()).forEach(d -> System.out.println("registered driver: " + d.getClass().getName())); // found via ServiceLoader
        try { DriverManager.getConnection("jdbc:postgresql://localhost/shop"); } catch (SQLException e) { System.out.println("postgres URL: " + e.getMessage()); } // no such driver here
        List<String> log = new ArrayList<>();                                    // captured statements
        try (Connection c = logged(DriverManager.getConnection("jdbc:minisqlite::memory:"), log)) { // the code below doesn't know it's wrapped
            try (PreparedStatement ps = c.prepareStatement("CREATE TABLE t (id INTEGER PRIMARY KEY, name TEXT)")) { ps.executeUpdate(); } // DDL
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO t (name) VALUES (?)")) { ps.setString(1, "Asha"); ps.executeUpdate(); ps.setString(1, "Ravi"); ps.executeUpdate(); } // two inserts
            try (PreparedStatement ps = c.prepareStatement("SELECT name FROM t WHERE id = ?")) { ps.setInt(1, 2); try (ResultSet rs = ps.executeQuery()) { rs.next(); System.out.println("query result: " + rs.getString(1)); } } // a query
        }
        log.forEach(line -> System.out.println("LOG " + line));                  // what the proxy saw
    }
}
```

```text
registered driver: MiniSqlite
postgres URL: No suitable driver found for jdbc:postgresql://localhost/shop
query result: Ravi
LOG executeUpdate CREATE TABLE t (id INTEGER PRIMARY KEY, name TEXT) binds=[] (under 1 s)
LOG executeUpdate INSERT INTO t (name) VALUES (?) binds=[Asha] (under 1 s)
LOG executeUpdate INSERT INTO t (name) VALUES (?) binds=[Ravi] (under 1 s)
LOG executeQuery SELECT name FROM t WHERE id = ? binds=[2] (under 1 s)
```

**Dry run 3: what happens on `ps.setString(1, "Chennai"); ps.executeQuery()`**

| Layer | Teaching driver (this note) | PostgreSQL JDBC driver (real) |
|---|---|---|
| Your code | `setString` stores parameter 1 = "Chennai" in the statement object | same: parameters are kept in the statement until execution |
| `executeQuery()` | if autocommit is off and no transaction is open, first send `BEGIN` | if autocommit is off, the first statement opens the transaction implicitly (`BEGIN` is sent with it) |
| Encode | one line: the SQL text, a tab, `s:Chennai` (type letter + escaped value) | protocol messages: **Parse** (SQL with `$1`), **Bind** (parameter values, in binary or text), **Execute**, **Sync** |
| Transport | a pipe to a Python process | a TCP socket (usually TLS) to a server backend process |
| Database | Python's `sqlite3` binds the value and runs the statement | PostgreSQL plans (or reuses the plan of a named prepared statement) and runs it |
| Reply | `cols…`, `row…` lines, then `done` with the row count, or `err` with an error | **RowDescription**, **DataRow** messages, **CommandComplete**, **ReadyForQuery**, or **ErrorResponse** with a SQLSTATE |
| Decode | lines become a `ResultSet` (all rows in memory) | rows are buffered: by default all of them, or `fetchSize` at a time with a cursor (autocommit off) |

Two things follow from the right-hand column:
- **The value never becomes part of the SQL text.** It travels in the Bind message, so injection is impossible by construction. (Some drivers, such as older MySQL settings, substitute values client-side, but they escape them correctly.)
- **Large results:** with default settings PostgreSQL's driver reads the **whole** result into memory. For millions of rows, set autocommit off and `setFetchSize(1000)`, or stream with keyset pagination (Day 3).

## 14. Drivers and dialects: what changes between databases
> **In one line:** the JDBC calls are identical everywhere; what changes is the URL, the SQL dialect inside the strings, generated-key support, batching flags, fetch behaviour, error codes and the default isolation level.
>
> **Picture:** the same remote control working several TV brands: the buttons are the same, the channel numbers aren't.

| Topic | SQLite (sqlite-jdbc) | PostgreSQL (pgjdbc) | MySQL (Connector/J) | Oracle (ojdbc) |
|---|---|---|---|---|
| URL | `jdbc:sqlite:file.db` | `jdbc:postgresql://host:5432/db` | `jdbc:mysql://host:3306/db` | `jdbc:oracle:thin:@//host:1521/service` |
| Generated keys | `getGeneratedKeys`, `RETURNING` (3.35+) | `RETURNING`, or `getGeneratedKeys` (adds `RETURNING *`) | `getGeneratedKeys` for AUTO_INCREMENT | `prepareStatement(sql, new String[]{"ID"})` |
| Faster batches | already local | `reWriteBatchedInserts=true` | `rewriteBatchedStatements=true` | built-in batching |
| Streaming large results | steps through rows | `setAutoCommit(false)` + `setFetchSize(n)` | `setFetchSize(Integer.MIN_VALUE)` or `useCursorFetch=true` | `setFetchSize(n)` (default 10) |
| Default isolation | Serializable | Read Committed | Repeatable Read | Read Committed |
| Retryable errors | `SQLITE_BUSY` (result code 5) | SQLSTATE `40001`, `40P01` | 1213 deadlock (`40001`), 1205 lock wait timeout | ORA-08177, ORA-00060 |
| Unique violation | result code 19 (`SQLITE_CONSTRAINT`) | SQLSTATE `23505` | 1062 (`23000`) | ORA-00001 (`23000`) |

**Above JDBC:**
- **Spring `JdbcTemplate` / `JdbcClient`:** JDBC without the boilerplate, plus exception translation into `DataAccessException` subclasses (`DuplicateKeyException`, `CannotAcquireLockException`).
- **JPA/Hibernate:** maps objects to tables and writes the SQL for you. It's powerful, but watch for N+1, lazy-loading surprises and flush timing.
- **jOOQ:** type-safe SQL built in Java.
- **MyBatis:** SQL in XML or annotations, with row mapping.
- **R2DBC:** a non-blocking alternative to JDBC for reactive stacks. With Java 21's virtual threads, plain blocking JDBC scales well for most services.

## 15. Common mistakes
> **In one line:** JDBC bugs are leaks (connections, statements), injection (string concatenation), lost errors (swallowed exceptions, missing rollback) and NULL confusion.
>
> **Picture:** a kitchen where nobody washes up, someone mixes up salt and sugar, and the smoke alarm's battery was removed because it was annoying.

1. **Not closing connections** (no try-with-resources): the pool runs dry and every request times out.
2. **Building SQL with `+` and user input:** SQL injection, and crashes on apostrophes.
3. **`getInt` on a nullable column without `wasNull()`:** NULL silently becomes 0.
4. **No `rollback()` in the `catch` block,** or committing after an error, or not restoring autocommit before returning a pooled connection.
5. **Ignoring the row count** of `executeUpdate()`: "updated" nothing, reported success.
6. **N+1 queries** in loops (or via ORM lazy loading).
7. **Inserting thousands of rows in autocommit mode,** one commit (and one disk flush) per row.
8. **Opening a new connection per request** instead of using a pool (`DataSource`).
9. **Catching `SQLException` and logging only the message:** log the SQLSTATE and vendor code too, and keep the cause.
10. **Retrying a single statement** instead of the whole transaction, or retrying non-retryable errors (constraint violations).
11. **Using `double` for money:** use `BigDecimal` with `getBigDecimal`/`setBigDecimal` (or integer cents, as the shop database does).
12. **Holding a transaction open across slow work** (HTTP calls, user input): locks and a pooled connection are tied up the whole time.

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** for every method that touches the database, check resources, parameters, NULLs, row counts, transaction boundaries, errors and volume.
>
> **Picture:** a pilot's walk-around: tyres, flaps, fuel, lights, every flight.

- [ ] **Resources:** every `Connection`, `Statement` and `ResultSet` is in try-with-resources.
- [ ] **Parameters:** all user values are bound with `?`; table, column and sort names come from an allow-list.
- [ ] **NULLs:** nullable numeric columns are read with `wasNull()` or `getObject`; NULLs are written with `setNull`/`setObject(i, null)`.
- [ ] **Row counts:** every `executeUpdate()` result is checked (0 = not found or conflict).
- [ ] **Transactions:** multi-statement changes use `setAutoCommit(false)`, `commit()`, `rollback()` in the `catch`, and autocommit is restored in `finally`.
- [ ] **Concurrency:** read-then-write paths use an atomic update, `FOR UPDATE`, or a version check.
- [ ] **Retries:** retryable SQLSTATEs (`40001`, `40P01`) re-run the whole unit, with a cap and backoff; payments use idempotency keys.
- [ ] **Volume:** bulk writes are batched inside a transaction; big reads use a fetch size or pagination.
- [ ] **N+1:** no queries inside loops over query results.
- [ ] **Types:** money is `BigDecimal` or integer cents; dates use `java.time` with `getObject(i, LocalDate.class)`.
- [ ] **Connections:** obtained from a pooled `DataSource`; the pool size is small and deliberate; leak detection is on in staging.
- [ ] **Errors:** logged with SQLSTATE, vendor code and the cause, without leaking SQL or data to end users.

## 17. Interview questions with answers
> **In one line:** the JDBC questions Java backend interviews ask, answered in two or three sentences.
>
> **Picture:** flashcards on the train: say the answer out loud before you flip.

1. **What is JDBC and what does a driver do?** JDBC is Java's standard API for relational databases: interfaces like `Connection`, `PreparedStatement` and `ResultSet`. A vendor driver implements them and speaks the database's network protocol.
2. **`Statement` vs `PreparedStatement`?** `PreparedStatement` has `?` placeholders with values bound separately. That prevents SQL injection, handles quoting and types, and lets the database reuse the parsed plan. `Statement` runs a fixed string; use it only for trusted, constant SQL.
3. **How do you prevent SQL injection in JDBC?** Bind every user value with `PreparedStatement`; never concatenate. For identifiers (table, column, sort direction), use an allow-list.
4. **`execute`, `executeQuery`, `executeUpdate`?** `executeQuery` returns a `ResultSet` (SELECT). `executeUpdate` returns the affected row count (INSERT/UPDATE/DELETE, 0 for DDL). `execute` returns a boolean saying whether a result set is available, for unknown statements.
5. **How do you manage a transaction in JDBC?** `setAutoCommit(false)`, run the statements, `commit()`; in `catch`, `rollback()` and rethrow; in `finally`, restore autocommit. Use savepoints for partial rollback.
6. **Why use a connection pool?** Opening a connection costs a handshake, authentication and a server process, while queries on an open connection are fast. A pool reuses a small number of connections and caps the load on the database (HikariCP).
7. **How do you read a nullable integer?** Call `getInt` then `wasNull()`, or `getObject(col, Integer.class)` in JDBC 4.2. `getInt` alone returns 0 for NULL.
8. **How do you get an auto-generated id?** Pass `Statement.RETURN_GENERATED_KEYS` (or column names) to `prepareStatement`, then read `getGeneratedKeys()`; or use `INSERT … RETURNING id` where supported.
9. **How do you insert 100,000 rows efficiently?** Use one transaction (or chunks of a few thousand), a `PreparedStatement` with `addBatch`/`executeBatch`, and driver batch rewriting enabled; for the fastest path, `COPY` / `LOAD DATA`.
10. **What is the N+1 query problem?** One query fetches N parents, then one query per parent fetches its children: N+1 round trips. Use a join, an `IN (…)` query, or the ORM's fetch join or batch fetching.
11. **What do `SQLState` and the error code tell you?** The SQLSTATE is a standard 5-character class and subclass (`23505` unique violation, `40001` serialization failure). The error code is vendor-specific. Use them to decide between retrying, reporting a conflict, or failing.
12. **What happens if you don't close a `Connection`?** With a pool, it's never returned, and after enough leaks every request waits and times out. Without a pool, the database's connection slots fill up. Always use try-with-resources.

The answer to question 7 in five lines, run through the teaching driver:

```java
import java.sql.*;                                                               // JDBC

public class NullableInt {                                                       // interview answer 7
    static Integer nullableInt(ResultSet rs, String col) throws SQLException { int v = rs.getInt(col); return rs.wasNull() ? null : v; } // NULL-safe read
    public static void main(String[] args) throws Exception {                    // try it on NULL and 0
        try (Connection c = DriverManager.getConnection("jdbc:minisqlite::memory:"); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT NULL AS a, 0 AS b")) { // one row
            rs.next(); System.out.println("a = " + nullableInt(rs, "a") + ", b = " + nullableInt(rs, "b")); // null vs 0
        }
    }
}
```

```text
a = null, b = 0
```

## 18. Scenario-based questions
> **In one line:** production symptoms that trace back to a JDBC rule from this note.
>
> **Picture:** a mechanic diagnosing a car from the noise it makes.

1. **"After a few hours, every request fails with `Connection is not available, request timed out after 30000ms`."** A connection leak: some code path doesn't close its connection (often an early `return` or an exception before `close()`). Use try-with-resources everywhere and turn on Hikari's `leakDetectionThreshold` to find the borrowing stack trace.
2. **"A customer's surname O'Neil crashes the search page."** String-concatenated SQL. Switch to `PreparedStatement`, which also closes the injection hole.
3. **"The nightly import of 2 million rows takes 3 hours."** Autocommit plus single inserts. Batch them inside transactions of a few thousand rows, enable batch rewriting, or use `COPY`.
4. **"The orders page makes 501 queries."** N+1: a loop loads each order's customer. Fetch them with a join or one `IN (…)` query.
5. **"Users see 'temperature 0°' for sensors that never reported."** `getInt` on a NULL column. Use `wasNull()` / `getObject`, and show "no reading".
6. **"Occasionally a transfer debits one account but not the other."** No transaction (autocommit) or no rollback in the `catch`. Use the commit/rollback template, or `@Transactional` that is actually applied (not a self-call).
7. **"After a deploy, `could not serialize access` errors appear under load."** Expected under Repeatable Read/Serializable. Wrap the unit of work in a retry helper keyed on SQLSTATE `40001` (outside the transaction), with a cap and backoff.
8. **"The service exhausts the database's connection limit when scaled to 20 instances."** Each instance's pool of 50 makes 1,000 connections. Shrink the pools (about 10 each) or put PgBouncer in front.
9. **"An export of 5 million rows runs out of memory on PostgreSQL even though we set `setFetchSize(1000)`."** The connection was in autocommit mode, so the PostgreSQL driver ignored the fetch size and buffered everything. Turn autocommit off for the export (and use a forward-only result set).
10. **"`executeBatch` for 10,000 inserts is barely faster than single inserts on MySQL."** Connector/J sends them one by one unless `rewriteBatchedStatements=true` is in the URL. Add it (PostgreSQL's equivalent is `reWriteBatchedInserts=true`).
11. **"`getGeneratedKeys()` returns an empty result after an insert."** The statement wasn't prepared with `Statement.RETURN_GENERATED_KEYS`. Pass it (or the key column names) to `prepareStatement`.
12. **"Order timestamps shift by 5½ hours between the reporting job and the API."** One JVM runs in UTC and one in IST, and both use `getTimestamp`. Store `timestamptz`, read `OffsetDateTime`/`Instant`, and convert to IST only for display.
13. **"A stuck report query held a pooled connection for 20 minutes and the API ran out of connections."** No statement timeout. Set `setQueryTimeout`, a database-side `statement_timeout` for the reporting user, and keep reports on their own pool.

## 19. Practice tasks
> **In one line:** the practice set has 10 Java programs on the teaching driver, from a parameterised query to a transactional checkout, batch loading, injection-safe search, optimistic retries, N+1 removal and a retry helper, each checked against Python versions on random databases.
>
> **Picture:** a driving test route that covers every manoeuvre you practised.

Work through [day-05-practice-problems.md](day-05-practice-problems.md). Extra warm-ups from this note:
1. Change `FirstQuery` to read a nullable column (`city`) and print "unknown" for NULL.
2. Rewrite `TransferDemo` so that it locks the two accounts in name order (Day 4) and add a retry around it with the `inTransaction` helper from section 10.
3. Make `PoolDemo`'s pool open connections lazily, up to a maximum, instead of all at the start.
4. Extend the logging proxy to warn when the same SQL is executed more than 5 times in one request (an N+1 detector).
5. Read [jdbc-lab/MiniSqlite.java](jdbc-lab/MiniSqlite.java) and add support for `getObject(int, Class)` (JDBC 4.2).

## 20. Quick revision
> **In one line:** get a connection (from a pool), use a `PreparedStatement` with `?`, close everything with try-with-resources, check row counts and NULLs, wrap multi-step writes in commit/rollback, batch bulk work, avoid N+1, and retry the whole transaction on `40001`.
>
> **Picture:** the universal adapter: same plug every time, a different driver for each wall socket.

- **Five steps:** connect → prepare → bind → execute → read and close (try-with-resources).
- **Driver discovery:** `META-INF/services/java.sql.Driver`; "No suitable driver" means a missing jar or a wrong URL.
- **PreparedStatement:** `?` placeholders, 1-based `setXxx`; values never become SQL text, so no injection; identifiers come from allow-lists.
- **Reading:** `while (rs.next())`; read by label; `getInt` turns NULL into 0, so check `wasNull()` or use `getObject`.
- **Writing:** `executeUpdate()` returns the row count, so check it; keys via `RETURN_GENERATED_KEYS` / `RETURNING`.
- **Transactions:** `setAutoCommit(false)` → `commit()` / `rollback()` in `catch` → restore autocommit in `finally`; `setSavepoint` / `rollback(sp)`.
- **Bulk:** one transaction + `addBatch`/`executeBatch` (here 345–575 ms in autocommit vs 23–28 ms in one transaction for 1,000 rows).
- **Concurrency:** `WHERE version = ?` + row count; retry the whole unit on `40001`/`40P01`, with a cap and backoff.
- **Pools:** `DataSource` (HikariCP); small pools; `close()` returns the connection; leaks exhaust the pool.
- **DAO:** row mapper + generic query helper; records as row objects; no queries inside loops (N+1).
- **Above JDBC:** JdbcTemplate/JdbcClient, JPA/Hibernate, jOOQ, MyBatis all run on JDBC.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** no wrong claims were found in Day 5; the audit adds the driver-level corners (fetch size, batching flags, generated keys, time zones) and a round-trip model that explains why batching matters.
>
> **Picture:** carrying shopping from the car: one bag per trip, all bags in one trip, or a trolley; the bags weigh the same, the walking doesn't.

**More corners:**
- **Fetch size in PostgreSQL** only streams rows when autocommit is off and the result set is `TYPE_FORWARD_ONLY`; otherwise the driver still loads everything into memory. MySQL Connector/J streams only with `setFetchSize(Integer.MIN_VALUE)` or `useCursorFetch=true`.
- **Batching flags:** `addBatch`/`executeBatch` still sends one `INSERT` per row unless the driver rewrites them: `reWriteBatchedInserts=true` (PostgreSQL JDBC) or `rewriteBatchedStatements=true` (MySQL Connector/J) turn them into multi-row inserts.
- **Generated keys:** ask for them with `prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)` (or a column-name array); otherwise `getGeneratedKeys()` is empty.
- **NULL numbers:** `rs.getInt("qty")` returns 0 for NULL; check `rs.wasNull()` right after, or use `rs.getObject("qty", Integer.class)`.
- **Time zones:** `java.sql.Timestamp` is converted using the JVM's default zone; prefer `rs.getObject(col, OffsetDateTime.class)` / `LocalDateTime.class` (JDBC 4.2) and store instants in `timestamptz`.
- **`setQueryTimeout(seconds)`** asks the driver to cancel a slow statement; without it a hung query holds the connection until the socket times out.
- **Closing order:** try-with-resources closes in reverse order of opening (`ResultSet`, then `PreparedStatement`, then `Connection`), and returning a pooled connection resets autocommit only if the pool is configured to.

**Internals, run on JDK 21:** a model of network round trips and commits for inserting 1,000 rows, assuming 0.5 ms per round trip on a local network and 2 ms per commit (one fsync). It's arithmetic, not a benchmark, but it shows the shape every real measurement shows.

```java
public class RoundTrips {                                                       // why batching and one transaction matter
    public static void main(String[] args) {                                    // entry point
        int rows = 1000; double rtt = 0.5, fsync = 2.0;                         // rows to insert, ms per round trip, ms per commit
        String[][] ways = {                                                     // name, round trips, commits
            {"autocommit, one INSERT each", "" + rows, "" + rows},              // every row is its own transaction
            {"one transaction, one INSERT each", "" + (rows + 1), "1"},         // plus the COMMIT round trip
            {"one transaction, batches of 100", "" + (rows / 100 + 1), "1"},    // executeBatch sends 100 at once
            {"batches + driver rewrite", "" + (rows / 100 + 1), "1"}};          // same trips, fewer statements to parse
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Way | Round trips | Commits (fsync) | Estimated ms |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        for (String[] w : ways) {                                               // each strategy
            int trips = Integer.parseInt(w[1]), commits = Integer.parseInt(w[2]); // parse the counts
            double ms = trips * rtt + commits * fsync;                          // simple cost model
            System.out.println("| " + w[0] + " | " + trips + " | " + commits + " | " + String.format("%.1f", ms) + " |"); // one row
        }
        System.out.println("speed-up first vs third: " + String.format("%.0fx", (rows * rtt + rows * fsync) / ((rows / 100 + 1) * rtt + fsync))); // headline number
    }
}
```

```text
== DR1
| Way | Round trips | Commits (fsync) | Estimated ms |
|---|---|---|---|
| autocommit, one INSERT each | 1000 | 1000 | 2500.0 |
| one transaction, one INSERT each | 1001 | 1 | 502.5 |
| one transaction, batches of 100 | 11 | 1 | 7.5 |
| batches + driver rewrite | 11 | 1 | 7.5 |
speed-up first vs third: 333x
```

**Dry run 4: inserting 1,000 rows four ways** (copied from the output above)

| Way | Round trips | Commits (fsync) | Estimated ms |
|---|---|---|---|
| autocommit, one INSERT each | 1000 | 1000 | 2500.0 |
| one transaction, one INSERT each | 1001 | 1 | 502.5 |
| one transaction, batches of 100 | 11 | 1 | 7.5 |
| batches + driver rewrite | 11 | 1 | 7.5 |

Reading it: the commit (a disk flush) dominates autocommit inserts, so wrapping them in one transaction is the first big win; batching then removes most round trips. The model can't show the last row's benefit (the driver rewrite cuts server-side parsing and per-statement overhead), which in real measurements is often another 2–5×.

**Dry run 5: reading a nullable column**

| Column value | `rs.getInt("qty")` | `rs.wasNull()` right after | `rs.getObject("qty", Integer.class)` |
|---|---|---|---|
| 3 | 3 | false | 3 |
| NULL | 0 | true | null |
