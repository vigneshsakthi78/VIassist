# Backend Day 4: Transactions, ACID and Isolation Levels

**Goal:** group several statements so they succeed or fail together, explain what each letter of ACID guarantees and how databases deliver it, name the concurrency anomalies (dirty read, non-repeatable read, phantom, lost update, write skew) and which isolation level prevents which, and fix the classic "two requests at once" bugs with atomic updates, row locks or optimistic version checks.

Everything shown was actually run:
- **SQL:** every query runs on the practice shop database ([shop.sql](shop.sql)) with Python's built-in `sqlite3` (SQLite 3.46.1).
- **Concurrency:** two real connections on a temporary database file, so the locking and snapshot behaviour you see is SQLite's own.
- **Durability:** shown by killing a process in the middle of a transaction.
- **Section 13:** a small MVCC engine in Python, checked on thousands of random schedules against a brute-force replay, and a Java program in which threads lose updates until a version check stops them.
- **PostgreSQL and MySQL:** their behaviour is explained, not run, because no database server is installed here.

---

## 1. Simple explanation
> **In one line:** a transaction is a group of statements that the database treats as one unit: either all of them take effect, or none do. While it runs, other users see either none of its changes or all of them.
>
> **Picture:** a bank transfer done by one clerk behind a curtain: money leaves account A and arrives in account B. Nobody outside ever sees the moment when it has left A but not yet reached B, and if the clerk faints halfway, everything is put back as it was.

Without transactions, a transfer is two separate updates. If the server crashes between them, the money vanishes. If two transfers run at the same moment, each can overwrite the other's work.

Transactions give four promises, remembered as **ACID**:
1. **Atomicity:** all or nothing. A failure halfway undoes the completed part.
2. **Consistency:** a transaction takes the database from one valid state to another. Constraints (`CHECK`, `UNIQUE`, `FOREIGN KEY`, `NOT NULL`) reject any change that would break the rules.
3. **Isolation:** concurrent transactions don't see each other's half-done work. How strictly this holds is the **isolation level**.
4. **Durability:** once `COMMIT` returns, the change survives a crash or power cut, because it's on disk in a log.

Most of this note is about the **I**. Atomicity and durability are all-or-nothing features of the engine. Isolation is a dial that trades correctness against concurrency, and most real bugs live there.

## 2. Key definitions
> **In one line:** a dozen words describe transactions: begin, commit, rollback, autocommit, savepoint, the five anomalies, the four standard isolation levels, locks and MVCC.
>
> **Picture:** the vocabulary of air traffic control: short, exact words, because two planes on one runway is the whole problem.

| Term | Meaning |
|---|---|
| `BEGIN` / `START TRANSACTION` | open a transaction explicitly |
| `COMMIT` | make all its changes permanent and visible to others |
| `ROLLBACK` | undo all its changes |
| Autocommit | each statement is its own transaction when you didn't `BEGIN` (the default in most databases and drivers) |
| `SAVEPOINT` | a named point inside a transaction you can roll back to without abandoning the whole transaction |
| Dirty read | reading another transaction's **uncommitted** change |
| Non-repeatable read | reading the same row twice in one transaction and getting different values, because someone committed in between |
| Phantom | re-running the same `WHERE` query and getting new or missing **rows** |
| Lost update | two transactions read a value, both write a new value computed from it, and one write silently overwrites the other |
| Write skew | two transactions read overlapping data, then write **different** rows, and together they break a rule that each one checked |
| Isolation level | Read Uncommitted, Read Committed, Repeatable Read, Serializable: which anomalies are allowed |
| Lock | a marker that makes other transactions wait (shared for reading, exclusive for writing) |
| MVCC | multi-version concurrency control: writers create new row versions and readers see a consistent **snapshot**, so readers and writers don't block each other |
| Deadlock | two transactions each wait for a lock the other holds; the database aborts one of them |

## 3. Transactions in SQL: BEGIN, COMMIT, ROLLBACK
> **In one line:** wrap related statements in `BEGIN … COMMIT`; `ROLLBACK` throws all of them away; without `BEGIN`, each statement commits on its own.
>
> **Picture:** writing in pencil until you sign at the bottom: `COMMIT` is the signature, `ROLLBACK` is the eraser.

Let's raise all Electronics prices by 10 %, look at the result inside the transaction, change our mind and roll back:

```sql
BEGIN;                                                                         -- open a transaction
UPDATE products SET price_cents = price_cents * 11 / 10 WHERE category = 'Electronics'; -- 10% more (integer cents)
SELECT name, price_cents FROM products WHERE category = 'Electronics' ORDER BY id; -- this transaction sees its own change
ROLLBACK;                                                                      -- throw the change away
SELECT name, price_cents FROM products WHERE category = 'Electronics' ORDER BY id; -- back to the original prices
```

```text
name      price_cents
--------  -----------
Laptop    6050000
Mouse     54890
Keyboard  164890
Monitor   1650000

name      price_cents
--------  -----------
Laptop    5500000
Mouse     49900
Keyboard  149900
Monitor   1500000
```

The same, this time keeping the change, shows that `COMMIT` makes it permanent:

```sql
BEGIN;                                                              -- open a transaction
UPDATE products SET price_cents = 109900 WHERE name = 'Mouse';      -- a single price change
COMMIT;                                                             -- sign: now permanent and visible to everyone
SELECT name, price_cents FROM products WHERE name = 'Mouse';        -- the committed value
```

```text
name   price_cents
-----  -----------
Mouse  109900
```

Things to know about how statements are grouped:
- **Autocommit is the default** in SQLite, PostgreSQL, MySQL and SQL Server consoles and in JDBC (`connection.getAutoCommit()` is `true`), so every statement commits on its own unless you `BEGIN` (or, in JDBC, call `setAutoCommit(false)`, which is Day 5). Oracle's SQL\*Plus is the odd one out: it opens a transaction implicitly and waits for you to `COMMIT`.
- **Python's `sqlite3` module** used to open transactions for you before `INSERT`/`UPDATE`/`DELETE` and needed `con.commit()`; forgetting it loses the changes when the connection closes. Python 3.12+ adds `autocommit=True/False` for explicit control. This note uses `isolation_level=None` (plain autocommit) and writes `BEGIN` itself, so nothing is hidden.
- **A transaction is per connection.** Two connections are two independent sessions, even in one program. That's how section 9 simulates two users.
- **DDL inside transactions:** in PostgreSQL and SQLite `CREATE TABLE`/`ALTER TABLE` can be rolled back; in MySQL and Oracle each DDL statement commits implicitly, including any open transaction.

## 4. Atomicity: all or nothing, and savepoints
> **In one line:** if any statement in a transaction fails, the application rolls back and **none** of the earlier statements stay applied; a savepoint lets you undo just the last part and continue.
>
> **Picture:** a set of dominoes glued to one board: you can't knock over half of them; lift the board and they all come back.

A transfer of 150 from Asha (balance 100) to Ravi. The second update succeeds, but the first breaks the rule `balance >= 0`, so the whole transfer must be undone. The program shows what happens with and without a transaction:

```python
import sqlite3                                                       # the database driver

def setup():                                                         # a fresh bank with two accounts
    con = sqlite3.connect(":memory:", isolation_level=None)          # autocommit unless we BEGIN
    con.execute("CREATE TABLE accounts (name TEXT PRIMARY KEY, balance INTEGER NOT NULL CHECK (balance >= 0))")  # the rule
    con.execute("INSERT INTO accounts VALUES ('Asha', 100), ('Ravi', 50)")  # starting balances, total 150
    return con                                                       # ready

def balances(con): return con.execute("SELECT name, balance FROM accounts ORDER BY name").fetchall()  # current state

def transfer(con, src, dst, amount, use_txn):                        # move money, optionally inside a transaction
    try:                                                             # any failure jumps to except
        if use_txn: con.execute("BEGIN")                             # one unit of work
        con.execute("UPDATE accounts SET balance = balance + ? WHERE name = ?", (amount, dst))  # credit first (succeeds)
        con.execute("UPDATE accounts SET balance = balance - ? WHERE name = ?", (amount, src))  # debit (may break the CHECK)
        if use_txn: con.execute("COMMIT")                            # both worked: keep both
        return "ok"                                                  # success
    except sqlite3.IntegrityError as e:                              # the CHECK rejected the debit
        if use_txn: con.execute("ROLLBACK")                          # undo the credit too
        return f"failed: {e}"                                        # report

for use_txn in (False, True):                                        # without, then with a transaction
    con = setup()                                                    # fresh data each time
    result = transfer(con, "Asha", "Ravi", 150, use_txn)             # Asha only has 100
    print("transaction" if use_txn else "autocommit ", "|", result, "|", balances(con), "| total", sum(b for _, b in balances(con)))  # money conserved?
```

```text
autocommit  | failed: CHECK constraint failed: balance >= 0 | [('Asha', 100), ('Ravi', 200)] | total 300
transaction | failed: CHECK constraint failed: balance >= 0 | [('Asha', 100), ('Ravi', 50)] | total 150
```

Without a transaction the credit stayed and money appeared from nowhere: the total went from 150 to 300. With a transaction the rollback removed the credit too.

**Who does the rollback?** When a statement fails, most databases undo only **that statement**: SQLite, MySQL and Oracle keep the transaction open with the earlier statements still pending. The application must then `ROLLBACK`, or at least not `COMMIT`. PostgreSQL is stricter: after any error the whole transaction is "aborted" and refuses every command except `ROLLBACK` (or `ROLLBACK TO SAVEPOINT`). This is why code wraps transactions in `try { …; commit } catch { rollback }` (Day 5 shows the JDBC version).

**Savepoints** undo part of a transaction. Here an order and its first line are kept, but an extra line is undone:

```sql
BEGIN;                                                                       -- one checkout
INSERT INTO orders VALUES (13, 2, '2025-12-04', 'paid');                     -- the order header
INSERT INTO order_items VALUES (13, 2, 1, 49900);                            -- first line: one mouse at list price
SAVEPOINT extra_line;                                                        -- remember this point
INSERT INTO order_items VALUES (13, 7, 50, 2000);                            -- 50 pens: the customer changes their mind
ROLLBACK TO extra_line;                                                      -- undo only work after the savepoint
COMMIT;                                                                      -- keep the header and the first line
SELECT o.id, oi.product_id, oi.qty FROM orders o JOIN order_items oi ON oi.order_id = o.id WHERE o.id = 13; -- what was kept
```

```text
id  product_id  qty
--  ----------  ---
13  2           1
```

`ROLLBACK TO` keeps the savepoint itself (you can roll back to it again); `RELEASE extra_line` forgets it. Frameworks use savepoints for "nested transactions": Spring's `PROPAGATION_NESTED` is a savepoint.

## 5. Consistency: the database enforces the rules you declare
> **In one line:** "consistent" means every declared rule (`NOT NULL`, `CHECK`, `UNIQUE`, `PRIMARY KEY`, `FOREIGN KEY`) holds after every committed transaction; rules you only keep in application code are not protected by ACID.
>
> **Picture:** a vending machine that refuses a bent coin: it doesn't matter how politely you insert it.

The C in ACID is partly the database's job (constraints) and partly yours (a transfer must debit and credit the same amount; no constraint can know that). The database's part only works if the constraints exist and are switched on. SQLite has a famous trap: **foreign keys are not enforced unless you turn them on per connection**:

```sql
INSERT INTO orders VALUES (14, 99, '2025-12-04', 'paid');           -- customer 99 doesn't exist
SELECT id, customer_id FROM orders WHERE id = 14;                    -- accepted: foreign keys are off by default in SQLite
```

```text
id  customer_id
--  -----------
14  99
```

```sql
PRAGMA foreign_keys = ON;                                            -- enforce REFERENCES on this connection
INSERT INTO orders VALUES (14, 99, '2025-12-04', 'paid');           -- the same bad row
```

```text
Error: FOREIGN KEY constraint failed
```

- PostgreSQL, MySQL (InnoDB), Oracle and SQL Server always enforce foreign keys; only SQLite needs the pragma (and MySQL's old MyISAM engine ignores them).
- **Deferred constraints:** PostgreSQL and SQLite can postpone a foreign-key check to `COMMIT` (`DEFERRABLE INITIALLY DEFERRED`), so you can insert a child before its parent inside one transaction. MySQL can't.
- **Rules across rows** ("at least one doctor on call", "total stock never negative across warehouses") can't be written as a simple `CHECK`. They need either `SERIALIZABLE` isolation or explicit locking, which is exactly the write-skew problem in section 11.

## 6. Durability: COMMIT means it survived
> **In one line:** before `COMMIT` returns, the database forces its log to disk (`fsync`), so a crash one millisecond later loses nothing committed, and anything uncommitted is undone when the database next opens.
>
> **Picture:** a shop that writes every sale in a bound ledger before handing over the goods: if the till catches fire, the ledger shows exactly what was sold.

The program starts a child Python process that writes to a database file and then **kills itself without warning** (`os._exit`, no clean shutdown), once before committing and once after:

```python
import os, sqlite3, subprocess, sys, tempfile                       # processes, database, temp folder

folder = tempfile.mkdtemp()                                         # a throw-away folder
db = os.path.join(folder, "bank.db")                                # a real file, not :memory:
con = sqlite3.connect(db, isolation_level=None)                     # parent's connection
con.execute("CREATE TABLE ledger (id INTEGER PRIMARY KEY, note TEXT)")  # one table
con.close()                                                         # release the file

child = """
import os, sqlite3, sys                                             # child process code
con = sqlite3.connect(sys.argv[1], isolation_level=None)            # open the same file
con.execute('BEGIN')                                                # start a transaction
con.execute('INSERT INTO ledger (note) VALUES (?)', (sys.argv[2],)) # write a row
if sys.argv[3] == 'commit': con.execute('COMMIT')                   # maybe commit
os._exit(1)                                                         # crash: no cleanup, no close
"""
for mode in ("no-commit", "commit"):                                # crash before, then after COMMIT
    subprocess.run([sys.executable, "-c", child, db, f"written with {mode}", mode])  # run and crash
    leftover = os.path.exists(db + "-journal")                      # an unfinished transaction leaves a "hot" journal
    con = sqlite3.connect(db, isolation_level=None)                 # reopen: SQLite recovers automatically
    print(f"{mode:9} | hot journal left behind: {leftover!s:5} | rows after reopen: {con.execute('SELECT note FROM ledger').fetchall()}")  # what survived
    con.close()                                                     # release
print("synchronous =", sqlite3.connect(db).execute("PRAGMA synchronous").fetchone()[0], "(2 = FULL: fsync at every commit)")  # the durability setting
for f in os.listdir(folder): os.remove(os.path.join(folder, f))     # clean up the files
os.rmdir(folder)                                                    # and the folder
```

```text
no-commit | hot journal left behind: True  | rows after reopen: []
commit    | hot journal left behind: False | rows after reopen: [('written with commit',)]
synchronous = 2 (2 = FULL: fsync at every commit)
```

What happened inside:
- In SQLite's default **rollback-journal** mode, the original pages are copied to `bank.db-journal` before they're changed. The crash left that journal behind ("hot"), so the next open copied the old pages back: the uncommitted row disappeared. That's atomicity after a crash.
- `COMMIT` fsyncs the changes and then deletes the journal; deleting it is the commit point. The committed row survived the crash.
- In **WAL mode** (`PRAGMA journal_mode = WAL`), changes are appended to `bank.db-wal` instead, and a commit is a commit record in that file. PostgreSQL (the WAL), MySQL InnoDB (the redo log) and Oracle (the redo log) use the same write-ahead idea: **log first, data pages later**.
- Durability can be traded for speed: SQLite `PRAGMA synchronous = OFF`, PostgreSQL `synchronous_commit = off`, MySQL `innodb_flush_log_at_trx_commit = 2`. A crash can then lose the last few commits, but never corrupts the database. It's fine for caches and dangerous for payments.
- Durability on one machine doesn't survive the disk dying; that's what replication and backups are for.

## 7. Isolation: the five anomalies
> **In one line:** when transactions overlap, five things can go wrong: reading uncommitted data (dirty read), a row changing under you (non-repeatable read), rows appearing (phantom), one write overwriting another (lost update), and two valid decisions combining into an invalid state (write skew).
>
> **Picture:** two people editing the same shared shopping list on paper, taking turns with the pen at random moments.

Each anomaly in one line, with T1 and T2 as two concurrent transactions:

| Anomaly | What T1 sees or does | Example |
|---|---|---|
| Dirty read | reads T2's change **before T2 commits**; T2 then rolls back | a report shows a payment that never happened |
| Non-repeatable read | reads row X twice and gets two values, because T2 updated and committed X in between | the price checked at the start of checkout differs from the price charged |
| Phantom | runs the same `WHERE` twice and gets a different **set** of rows, because T2 inserted or deleted rows | "count of orders today" changes inside one report |
| Lost update | T1 and T2 both read stock = 10, both write 9; one sale disappears | two buyers, one item decremented |
| Write skew | T1 and T2 both check "2 doctors on call", each takes a **different** doctor off call; 0 remain | an invariant across rows is broken with no row written twice |

**Dry run 1: non-repeatable read vs a snapshot.** The Laptop costs 5,500,000. T1 reads the price twice; T2 changes it in between.

| Time | T1 (checkout) | T2 (admin) | T1 reads under Read Committed | T1 reads under Repeatable Read / snapshot |
|---|---|---|---|---|
| 1 | `BEGIN`; read Laptop price | | 5,500,000 | 5,500,000 (snapshot taken now) |
| 2 | | `BEGIN`; set price 6,000,000 | | |
| 3 | read price again | | 5,500,000 (T2 hasn't committed: no dirty read) | 5,500,000 |
| 4 | | `COMMIT` | | |
| 5 | read price again | | **6,000,000** (latest committed: non-repeatable) | 5,500,000 (still its snapshot) |
| 6 | `COMMIT` | | two different values in one transaction | one consistent value |

Under Read Committed each **statement** sees the latest committed data; under Repeatable Read (PostgreSQL) or snapshot isolation, the whole **transaction** sees the database as of its first read. Section 13's MVCC engine replays exactly this schedule.

## 8. The four isolation levels and what they really prevent
> **In one line:** the SQL standard defines four levels by which anomalies they forbid; real databases implement them differently, so learn both the standard table and your database's actual behaviour.
>
> **Picture:** four grades of soundproofing between hotel rooms: the cheapest lets you hear everything, the best makes each room feel like the only one in the building.

**What the SQL standard says** (✅ = prevented, ❌ = can happen):

| Level | Dirty read | Non-repeatable read | Phantom |
|---|---|---|---|
| Read Uncommitted | ❌ | ❌ | ❌ |
| Read Committed | ✅ | ❌ | ❌ |
| Repeatable Read | ✅ | ✅ | ❌ |
| Serializable | ✅ | ✅ | ✅ |

**What real databases do:**

| Database | Default level | Lost update at the default | Write skew at the default | Notes |
|---|---|---|---|---|
| PostgreSQL | Read Committed | possible (read-then-write in app code) | possible | Repeatable Read is snapshot isolation: no phantoms, and a concurrent update raises "could not serialize access", so no lost updates. Serializable (SSI) also stops write skew by aborting a transaction. Read Uncommitted behaves as Read Committed. |
| MySQL InnoDB | Repeatable Read | possible for plain `SELECT` then `UPDATE` (the plain read is a snapshot, the update uses the latest row) | possible | `SELECT … FOR UPDATE` / `FOR SHARE` and next-key (gap) locks stop phantoms for locking reads. Serializable (with autocommit off; an autocommit SELECT stays a non-locking snapshot read) turns plain SELECTs into `FOR SHARE`. |
| Oracle | Read Committed | possible | possible | Only Read Committed and Serializable (snapshot isolation, which still allows write skew). |
| SQL Server | Read Committed (locking) | possible | possible | Optional `READ_COMMITTED_SNAPSHOT` and `SNAPSHOT` levels use row versions. |
| SQLite | Serializable | not possible across transactions (one writer at a time) | not possible | Transactions are serialized by a database-wide write lock; WAL gives readers snapshots. |

Two practical rules come out of this table:
1. **The default level of every big server database allows lost updates and write skew** when the application reads a value and then writes based on it. Section 10 shows the fixes.
2. **Higher isolation can fail with an error instead of waiting:** PostgreSQL Repeatable Read and Serializable raise serialization failures (SQLSTATE `40001`), and the application must **retry the whole transaction**. Code that uses these levels needs a retry loop.

How to set the level: `SET TRANSACTION ISOLATION LEVEL REPEATABLE READ` (PostgreSQL, MySQL, SQL Server; first statement of the transaction), `BEGIN ISOLATION LEVEL SERIALIZABLE` (PostgreSQL), or in JDBC `connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE)`.

## 9. Watching isolation happen: two connections in SQLite
> **In one line:** with two real connections to one database file you can watch the rules: no dirty reads, a reader in rollback-journal mode blocks a writer's commit, WAL mode gives each reader a stable snapshot, and only one writer at a time is allowed.
>
> **Picture:** two people at two terminals of the same library catalogue: one is re-shelving books while the other searches.

```python
import os, sqlite3, tempfile                                             # files, database, temp folder

folder = tempfile.mkdtemp(); path = os.path.join(folder, "shop.db")      # a real database file
def connect(): return sqlite3.connect(path, isolation_level=None, timeout=0)  # explicit BEGIN; fail fast instead of waiting
def price(c): return c.execute("SELECT price_cents FROM products WHERE id = 1").fetchone()[0]  # read the laptop price
def attempt(fn):                                                         # run fn, report an error instead of crashing
    try: fn(); return "ok"                                               # worked
    except sqlite3.OperationalError as e: return f"{e} ({e.sqlite_errorname})"  # e.g. database is locked

a, b = connect(), connect()                                              # two sessions = two users
a.execute("CREATE TABLE products (id INTEGER PRIMARY KEY, price_cents INTEGER)")  # tiny table
a.execute("INSERT INTO products VALUES (1, 5500000)")                    # the laptop

print("1. rollback-journal mode (the default):", a.execute("PRAGMA journal_mode").fetchone()[0])  # 'delete'
a.execute("BEGIN"); a.execute("UPDATE products SET price_cents = 6000000 WHERE id = 1")  # A changes, not committed
print("   B reads during A's uncommitted change:", price(b))             # no dirty read: old value
print("   A commits:", attempt(lambda: a.execute("COMMIT")))             # nobody is reading: ok
b.execute("BEGIN"); print("   B starts a transaction and reads:", price(b))  # B now holds a read (shared) lock
a.execute("BEGIN"); a.execute("UPDATE products SET price_cents = 6500000 WHERE id = 1")  # A changes again
print("   A commits while B's read transaction is open:", attempt(lambda: a.execute("COMMIT")))  # blocked by B's lock
b.execute("COMMIT"); print("   after B finishes, A commits:", attempt(lambda: a.execute("COMMIT")), "| price", price(b))  # now fine

print("2. WAL mode:", a.execute("PRAGMA journal_mode = WAL").fetchone()[0])  # write-ahead log: readers get snapshots
b.execute("BEGIN"); print("   B starts and reads:", price(b))          # B's snapshot is taken at its first read
a.execute("UPDATE products SET price_cents = 7000000 WHERE id = 1")      # A commits a change (autocommit)
print("   B reads again inside the same transaction:", price(b))       # repeatable: still the snapshot
b.execute("COMMIT"); print("   B in a new transaction:", price(b))     # a new snapshot sees A's change

print("3. one writer at a time:")                                         # SQLite's database-wide write lock
a.execute("BEGIN IMMEDIATE")                                             # A takes the write lock up front
print("   B tries BEGIN IMMEDIATE:", attempt(lambda: b.execute("BEGIN IMMEDIATE")))  # refused
a.execute("COMMIT")                                                      # A done
b.execute("BEGIN"); price(b)                                             # B reads: snapshot taken
a.execute("UPDATE products SET price_cents = 7500000 WHERE id = 1")      # A commits after B's snapshot
print("   B (stale snapshot) tries to write:", attempt(lambda: b.execute("UPDATE products SET price_cents = 1 WHERE id = 1")))  # must restart
b.execute("ROLLBACK")                                                    # B gives up; would retry from the start
a.close(); b.close()                                                     # release the file
for f in os.listdir(folder): os.remove(os.path.join(folder, f))          # clean up
os.rmdir(folder)                                                         # remove the folder
```

```text
1. rollback-journal mode (the default): delete
   B reads during A's uncommitted change: 5500000
   A commits: ok
   B starts a transaction and reads: 6000000
   A commits while B's read transaction is open: database is locked (SQLITE_BUSY)
   after B finishes, A commits: ok | price 6500000
2. WAL mode: wal
   B starts and reads: 6500000
   B reads again inside the same transaction: 6500000
   B in a new transaction: 7000000
3. one writer at a time:
   B tries BEGIN IMMEDIATE: database is locked (SQLITE_BUSY)
   B (stale snapshot) tries to write: database is locked (SQLITE_BUSY_SNAPSHOT)
```

Reading the output:
- **No dirty reads, ever.** SQLite has no Read Uncommitted between connections; you'd have to opt in with shared-cache mode and `PRAGMA read_uncommitted`.
- **Rollback-journal mode uses locks:** an open read transaction holds a shared lock, and a writer can't commit until all readers finish. With `timeout=0` it fails at once; the default 5-second timeout would make it wait and retry.
- **WAL mode is MVCC-like:** B kept seeing the price as of its first read (a snapshot) while A committed. Readers and the writer don't block each other; that's why almost every production SQLite uses WAL.
- **One writer at a time** gives SQLite its Serializable guarantee. A transaction whose snapshot is older than the latest commit can't start writing (`SQLITE_BUSY_SNAPSHOT`); it must roll back and start again. That's the same "retry the whole transaction" rule as PostgreSQL's serialization failures.

## 10. The lost update and its four fixes
> **In one line:** "read a value, compute in the application, write it back" loses updates when two requests interleave; fix it with an atomic `UPDATE … SET x = x - 1`, a pessimistic lock (`SELECT … FOR UPDATE`), an optimistic version check, or Serializable isolation with retry.
>
> **Picture:** two cashiers both looking at the same chalkboard that says "10 left", each selling one, and each writing "9".

**Dry run 2: the lost update** (stock starts at 10; both requests buy one):

| Time | Request A | Request B | Stock in the database |
|---|---|---|---|
| 1 | `SELECT stock` → 10 | | 10 |
| 2 | | `SELECT stock` → 10 | 10 |
| 3 | compute 10 − 1 = 9; `UPDATE SET stock = 9` | | 9 |
| 4 | | compute 10 − 1 = 9; `UPDATE SET stock = 9` | **9, but should be 8** |

Neither request failed and no error was logged; one sale just vanished from the stock count. Read Committed doesn't help, because both reads were of committed data. The program replays this schedule with two real connections and then applies each fix:

```python
import sqlite3                                                           # the database driver
import os, tempfile                                                      # a shared file for two connections

path = os.path.join(tempfile.mkdtemp(), "stock.db")                      # real file so both connections share it
def connect(): return sqlite3.connect(path, isolation_level=None, timeout=0)  # explicit transactions
a, b = connect(), connect()                                              # request A and request B
a.execute("PRAGMA journal_mode = WAL")                                   # readers don't block the writer
a.execute("CREATE TABLE stock (id INTEGER PRIMARY KEY, qty INTEGER NOT NULL, version INTEGER NOT NULL)")  # one product
def reset(): a.execute("DELETE FROM stock"); a.execute("INSERT INTO stock VALUES (1, 10, 0)")  # 10 in stock, version 0
def qty(): return a.execute("SELECT qty FROM stock WHERE id = 1").fetchone()[0]  # current stock
def read(c): return c.execute("SELECT qty, version FROM stock WHERE id = 1").fetchone()  # (qty, version)

reset()                                                                  # 0. the bug: read, compute, write back
qa, _ = read(a); qb, _ = read(b)                                         # both read 10
a.execute("UPDATE stock SET qty = ? WHERE id = 1", (qa - 1,))            # A writes 9
b.execute("UPDATE stock SET qty = ? WHERE id = 1", (qb - 1,))            # B writes 9: A's sale is lost
print("read-modify-write:   stock", qty(), "(expected 8)")               # 9

reset()                                                                  # 1. atomic update: the database does the arithmetic
for c in (a, b): c.execute("UPDATE stock SET qty = qty - 1 WHERE id = 1 AND qty >= 1")  # each sees the latest row
print("atomic UPDATE:       stock", qty())                               # 8

reset()                                                                  # 2. optimistic locking: write only if nobody changed it
(qa, va), (qb, vb) = read(a), read(b)                                    # both read (10, version 0)
ra = a.execute("UPDATE stock SET qty = ?, version = version + 1 WHERE id = 1 AND version = ?", (qa - 1, va)).rowcount  # A wins: 1 row
rb = b.execute("UPDATE stock SET qty = ?, version = version + 1 WHERE id = 1 AND version = ?", (qb - 1, vb)).rowcount  # B: version moved on, 0 rows
retries = 0                                                              # count B's retries
while rb == 0:                                                           # conflict detected: re-read and try again
    retries += 1; qb, vb = read(b)                                       # fresh (9, version 1)
    rb = b.execute("UPDATE stock SET qty = ?, version = version + 1 WHERE id = 1 AND version = ?", (qb - 1, vb)).rowcount  # now succeeds
print("optimistic version:  stock", qty(), "| A rows", ra, "| B retries", retries)  # 8, one retry

reset()                                                                  # 3. pessimistic: take the write lock before reading
a.execute("BEGIN IMMEDIATE"); qa, _ = read(a)                            # like SELECT ... FOR UPDATE: A holds the lock
try: b.execute("BEGIN IMMEDIATE"); blocked = False                       # B can't even start its read-for-update
except sqlite3.OperationalError: blocked = True                          # with a timeout it would wait instead
a.execute("UPDATE stock SET qty = ? WHERE id = 1", (qa - 1,)); a.execute("COMMIT")  # A finishes
b.execute("BEGIN IMMEDIATE"); qb, _ = read(b)                            # now B reads the new value, 9
b.execute("UPDATE stock SET qty = ? WHERE id = 1", (qb - 1,)); b.execute("COMMIT")  # writes 8
print("lock before reading: stock", qty(), "| B had to wait:", blocked)  # 8
a.close(); b.close()                                                     # release the file
for f in os.listdir(os.path.dirname(path)): os.remove(os.path.join(os.path.dirname(path), f))  # clean up
os.rmdir(os.path.dirname(path))                                          # remove the folder
```

```text
read-modify-write:   stock 9 (expected 8)
atomic UPDATE:       stock 8
optimistic version:  stock 8 | A rows 1 | B retries 1
lock before reading: stock 8 | B had to wait: True
```

Which fix to use:

| Fix | How | Good for | Watch out |
|---|---|---|---|
| Atomic update | `UPDATE … SET qty = qty - 1 WHERE id = ? AND qty >= 1`, then check the affected row count | counters, stock, balances | the rule must fit in one statement's `WHERE` |
| Pessimistic lock | `SELECT … FOR UPDATE` inside a transaction, then update (PostgreSQL, MySQL, Oracle); `BEGIN IMMEDIATE` in SQLite | complex logic between read and write, high contention | others wait; keep transactions short; deadlock risk |
| Optimistic version | `version` column; `UPDATE … WHERE id = ? AND version = ?`; 0 rows means retry | web forms, long "think time", low contention (JPA `@Version`) | needs a retry or a "someone else changed this" message |
| Serializable + retry | `SERIALIZABLE` (or PostgreSQL Repeatable Read) and retry on SQLSTATE `40001` | many rules at once | retries under contention; every transaction needs the loop |

## 11. Write skew: when each transaction is right and together they're wrong
> **In one line:** two transactions read the same rows, each decides a change is safe, and each writes a **different** row, so no row conflict is detected; only Serializable isolation (or locking the rows you read) prevents it.
>
> **Picture:** two doctors on call, each checking "the other one is still on call" and both going home.

**Dry run 3: write skew under snapshot isolation (PostgreSQL Repeatable Read, Oracle Serializable)**. The rule is "at least one doctor on call"; Alice and Bob are both on call:

| Time | T1 (Alice) | T2 (Bob) | Doctors on call |
|---|---|---|---|
| 1 | `SELECT COUNT(*) … on_call` → 2 | | Alice, Bob |
| 2 | | `SELECT COUNT(*) … on_call` → 2 (same snapshot data) | Alice, Bob |
| 3 | 2 ≥ 2, so `UPDATE … SET on_call = 0 WHERE name = 'Alice'` | | Bob (T1 uncommitted) |
| 4 | | 2 ≥ 2, so `UPDATE … SET on_call = 0 WHERE name = 'Bob'` | |
| 5 | `COMMIT` ✅ | `COMMIT` ✅ under snapshot isolation; ❌ under PostgreSQL `SERIALIZABLE` ("could not serialize access") | **nobody** under snapshot isolation |

They updated different rows, so "first updater wins" never triggers. PostgreSQL's Serializable (SSI) tracks which rows each transaction **read** and aborts one transaction of a dangerous pair. Other fixes: `SELECT … FOR UPDATE` on the rows you counted (both transactions lock the same rows, so the second waits and then sees the new count), or turn the rule into a constraint on a single row (a `duty_roster` row whose count is updated atomically).

SQLite runs the same schedule safely, because the second writer's snapshot is stale:

```python
import os, sqlite3, tempfile                                              # files, database, temp folder

path = os.path.join(tempfile.mkdtemp(), "oncall.db")                      # shared database file
def connect(): return sqlite3.connect(path, isolation_level=None, timeout=0)  # explicit transactions, fail fast
t1, t2 = connect(), connect()                                             # Alice's and Bob's sessions
t1.execute("PRAGMA journal_mode = WAL")                                   # snapshots for readers
t1.execute("CREATE TABLE doctors (name TEXT PRIMARY KEY, on_call INTEGER)")  # who's on call
t1.execute("INSERT INTO doctors VALUES ('Alice', 1), ('Bob', 1)")         # both on call
count = "SELECT COUNT(*) FROM doctors WHERE on_call = 1"                  # the rule check

def go_home(c, name):                                                     # one doctor's whole transaction, with retry
    for attempt in range(1, 4):                                           # retry a few times on conflict
        try:                                                              # one attempt
            c.execute("BEGIN")                                            # deferred: snapshot at the first read
            n = c.execute(count).fetchone()[0]                            # how many are on call now?
            if n < 2: c.execute("ROLLBACK"); return f"{name}: stays (only {n} on call), attempt {attempt}"  # rule says no
            yield f"{name}: sees {n} on call, decides to leave"           # pause here so the other doctor can interleave
            c.execute("UPDATE doctors SET on_call = 0 WHERE name = ?", (name,))  # leave
            c.execute("COMMIT"); return f"{name}: went home, attempt {attempt}"  # done
        except sqlite3.OperationalError as e:                             # stale snapshot or lock: start again
            c.execute("ROLLBACK"); yield f"{name}: {e.sqlite_errorname}, retrying"  # report and loop

def run(gen):                                                             # drive a generator to its return value
    try:                                                                  # step until StopIteration
        while True: print("  ", next(gen))                                # print every pause message
    except StopIteration as done: print("  ", done.value)                 # the final result

alice, bob = go_home(t1, "Alice"), go_home(t2, "Bob")                     # two transactions
print("  ", next(alice)); print("  ", next(bob))                          # both read the count (2) before either writes
run(alice)                                                                # Alice writes and commits
run(bob)                                                                  # Bob's write hits a stale snapshot, retries, sees 1
print("on call at the end:", t1.execute("SELECT name FROM doctors WHERE on_call = 1").fetchall())  # the rule held
t1.close(); t2.close()                                                    # release the file
for f in os.listdir(os.path.dirname(path)): os.remove(os.path.join(os.path.dirname(path), f))  # clean up
os.rmdir(os.path.dirname(path))                                           # remove the folder
```

```text
   Alice: sees 2 on call, decides to leave
   Bob: sees 2 on call, decides to leave
   Alice: went home, attempt 1
   Bob: SQLITE_BUSY_SNAPSHOT, retrying
   Bob: stays (only 1 on call), attempt 2
on call at the end: [('Bob',)]
```

## 12. Locks, SELECT FOR UPDATE and deadlocks
> **In one line:** server databases lock individual rows when you write (and when you ask with `FOR UPDATE`); two transactions that lock the same rows in opposite orders deadlock, the database kills one, and the application retries; the cure is locking in a consistent order and keeping transactions short.
>
> **Picture:** two cars meeting on a one-lane bridge from opposite ends: someone has to reverse.

**Row locks in PostgreSQL and MySQL** (shown, not run here):

```sql
-- not run: PostgreSQL / MySQL syntax
BEGIN;                                                            -- start the transaction
SELECT qty FROM stock WHERE id = 1 FOR UPDATE;                    -- lock the row: other FOR UPDATE / UPDATE on it wait
UPDATE stock SET qty = qty - 1 WHERE id = 1;                      -- safe: nobody else can change it meanwhile
COMMIT;                                                           -- locks are released at the end of the transaction
SELECT id FROM jobs WHERE status = 'new' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED; -- job queue: skip rows others hold
SELECT qty FROM stock WHERE id = 1 FOR UPDATE NOWAIT;             -- fail at once instead of waiting
```

- Plain `SELECT` takes **no** row locks in PostgreSQL, MySQL InnoDB or Oracle (MVCC readers never block writers). Only `FOR UPDATE`/`FOR SHARE` and writes lock.
- **Locks last until `COMMIT` or `ROLLBACK`**, so a transaction that calls a slow external API while holding a lock makes everyone else wait. Do the slow work outside the transaction.
- `SKIP LOCKED` (PostgreSQL 9.5+, MySQL 8+, Oracle) turns a table into a safe work queue: each worker grabs a different row.
- MySQL's Repeatable Read also takes **gap locks** on ranges for locking reads, to stop phantoms. This surprises people with unexpected waits on inserts.

**A deadlock, step by step** (a transfer A→B and a transfer B→A at the same moment):

| Time | T1: transfer Asha → Ravi | T2: transfer Ravi → Asha | Locks held |
|---|---|---|---|
| 1 | `UPDATE … WHERE name = 'Asha'` (locks Asha) | | T1: Asha |
| 2 | | `UPDATE … WHERE name = 'Ravi'` (locks Ravi) | T1: Asha; T2: Ravi |
| 3 | `UPDATE … WHERE name = 'Ravi'`: **waits for T2** | | |
| 4 | | `UPDATE … WHERE name = 'Asha'`: **waits for T1**, a cycle | |
| 5 | | the database detects the cycle and aborts T2 ("deadlock detected", SQLSTATE `40P01` in PostgreSQL, error 1213 in MySQL) | T1: Asha, Ravi |
| 6 | T1 continues and commits | T2's application retries the whole transfer | |

The fixes: **always lock rows in the same order** (for example, update the smaller account id first, whichever direction the money goes), keep transactions short, and retry on deadlock errors. Section 13 includes a wait-for graph check like the one a database runs.

SQLite has no row locks (it locks the whole database), so it can't wait in a cycle. Instead it refuses: if two deferred transactions both read and then both try to write, the second writer and the first committer both get `SQLITE_BUSY`, and one of them must roll back. With `BEGIN IMMEDIATE` (take the write lock at the start), that situation can't arise; this is the SQLite version of "lock in a consistent order".

## 13. How it works inside: MVCC, first-committer-wins, and wait-for graphs
> **In one line:** an MVCC database never overwrites a row in place. Each write adds a new **version** stamped with its commit time; a reader picks the newest version committed before its snapshot (Read Committed: before each statement; snapshot isolation: before the transaction began). Snapshot isolation refuses to commit a transaction whose written rows changed after its snapshot, which stops lost updates but not write skew.
>
> **Picture:** a wiki page history: editors add new revisions instead of erasing, each reader is shown the revision that was current when they opened the page, and an editor who saves over a newer revision gets "edit conflict".

**13.1 A small MVCC engine, checked against a brute-force replay.** The engine keeps, for every key, a list of committed versions `(commit_time, value)`. It supports two modes:
- `RC` (Read Committed): each read sees the latest committed version at the moment of the read.
- `SI` (snapshot isolation, PostgreSQL's Repeatable Read): each read sees the versions committed before the transaction started, and commit fails if another transaction committed a newer version of any key this one wrote.

The checker generates 3,000 random schedules per mode and compares every single read with an independent replay of the event log. Then it replays the three dry runs:

```python
import random                                                            # random schedules

class Abort(Exception): pass                                             # a serialization failure

class MVCC:                                                              # a multi-version key-value store
    def __init__(self, init):                                            # init: starting values
        self.clock = 0                                                   # logical time, +1 per commit
        self.versions = {k: [(0, v)] for k, v in init.items()}           # key -> [(commit_time, value), ...]
    def begin(self, mode): return {"mode": mode, "snap": self.clock, "writes": {}}  # snapshot = time at BEGIN
    def read(self, t, k):                                                # what transaction t sees for key k
        if k in t["writes"]: return t["writes"][k]                       # your own uncommitted write first
        when = t["snap"] if t["mode"] == "SI" else self.clock            # SI: as of BEGIN; RC: as of now
        return max(v for v in self.versions[k] if v[0] <= when)[1]       # newest version committed by then
    def write(self, t, k, v): t["writes"][k] = v                         # buffered until commit (no dirty reads)
    def commit(self, t):                                                 # make t's writes visible
        if t["mode"] == "SI":                                            # first-committer-wins check
            for k in t["writes"]:                                        # every key t wrote
                if self.versions[k][-1][0] > t["snap"]: raise Abort(k)   # someone committed k after our snapshot
        self.clock += 1                                                  # the commit time
        for k, v in t["writes"].items(): self.versions[k].append((self.clock, v))  # new versions, old ones kept

def brute(log, init, mode):                                              # independent replay: expected value of every read
    committed, out, begun, mine = [dict(init)], [], {}, {}               # committed[i] = state after the i-th commit
    for ev in log:                                                       # walk the events in order
        kind, tx = ev[0], ev[1]                                          # event type and transaction
        if kind == "begin": begun[tx] = len(committed) - 1; mine[tx] = {}  # remember how many commits had happened
        elif kind == "write": mine[tx][ev[2]] = ev[3]                    # own writes overlay
        elif kind == "read":                                             # compute what the read must return
            base = committed[begun[tx]] if mode == "SI" else committed[-1]  # snapshot vs latest
            out.append(mine[tx].get(ev[2], base[ev[2]]))                 # own write wins
        elif kind == "commit":                                           # a successful commit
            state = dict(committed[-1]); state.update(mine[tx]); committed.append(state)  # apply its writes
    return out, committed[-1]                                            # all reads, final state

def random_schedule(engine, mode, rnd):                                  # interleave 3 transactions at random
    keys = ["x", "y", "z"]; txs = {}; log = []; reads = []               # setup
    for step in range(rnd.randint(4, 25)):                               # a random number of steps
        name = rnd.choice("ABC")                                         # pick a transaction
        if name not in txs: txs[name] = engine.begin(mode); log.append(("begin", name)); continue  # start it
        t = txs[name]                                                    # its state
        if t is None: continue                                           # already finished
        act = rnd.random()                                               # what to do
        if act < 0.4: k = rnd.choice(keys); reads.append(engine.read(t, k)); log.append(("read", name, k))  # read
        elif act < 0.8: k = rnd.choice(keys); v = rnd.randint(1, 99); engine.write(t, k, v); log.append(("write", name, k, v))  # write
        else:                                                            # try to commit
            try: engine.commit(t); log.append(("commit", name))          # success
            except Abort: log.append(("abort", name))                    # serialization failure
            txs[name] = None                                             # finished either way
    return log, reads                                                    # events and observed reads

for mode in ("RC", "SI"):                                                # check both modes
    rnd, ok, aborts = random.Random(7), True, 0                          # repeatable
    for _ in range(3000):                                                # many random schedules
        init = {"x": 0, "y": 0, "z": 0}; e = MVCC(init)                  # fresh store
        log, reads = random_schedule(e, mode, rnd)                       # run one schedule
        exp_reads, exp_final = brute(log, init, mode)                    # independent expectation
        final = {k: vs[-1][1] for k, vs in e.versions.items()}           # engine's final committed values
        ok &= reads == exp_reads and final == exp_final                  # every read and the final state must match
        aborts += sum(ev[0] == "abort" for ev in log)                    # how often SI refused a commit
    print(f"{mode}: 3000 random schedules, every read and final state matches the replay: {ok}; aborted commits: {aborts}")  # result

def demo(mode, title, steps, init):                                      # replay a dry-run schedule
    e, t, seen = MVCC(init), {}, []                                      # engine, transactions, what happened
    for who, op, *arg in steps:                                          # each step: (txn, operation, args)
        if op == "begin": t[who] = e.begin(mode)                         # start
        elif op == "read": seen.append(f"{who} reads {arg[0]}={e.read(t[who], arg[0])}")  # observe
        elif op == "write": e.write(t[who], arg[0], arg[1](e.read(t[who], arg[0])) if callable(arg[1]) else arg[1])  # value or function of the old one
        elif op == "commit":                                             # try to commit
            try: e.commit(t[who]); seen.append(f"{who} commits")         # success
            except Abort: seen.append(f"{who} ABORTED")                  # first-committer-wins
    final = {k: vs[-1][1] for k, vs in e.versions.items()}               # committed result
    print(f"{mode} {title}: {'; '.join(seen)} -> {final}")               # one line per demo

dry1 = [("T1", "begin"), ("T1", "read", "price"), ("T2", "begin"), ("T2", "write", "price", 6000000),
        ("T1", "read", "price"), ("T2", "commit"), ("T1", "read", "price"), ("T1", "commit")]  # Dry run 1
lost = [("A", "begin"), ("B", "begin"), ("A", "write", "stock", lambda s: s - 1), ("B", "write", "stock", lambda s: s - 1),
        ("A", "commit"), ("B", "commit")]                                # Dry run 2 (read-modify-write)
skew = [("T1", "begin"), ("T2", "begin"), ("T1", "read", "bob"), ("T2", "read", "alice"),
        ("T1", "write", "alice", 0), ("T2", "write", "bob", 0), ("T1", "commit"), ("T2", "commit")]  # Dry run 3
for mode in ("RC", "SI"): demo(mode, "dry run 1", dry1, {"price": 5500000})  # non-repeatable read only in RC
for mode in ("RC", "SI"): demo(mode, "lost update", lost, {"stock": 10})     # RC loses a sale; SI aborts B
demo("SI", "write skew", skew, {"alice": 1, "bob": 1})                       # both commit: nobody on call
```

```text
RC: 3000 random schedules, every read and final state matches the replay: True; aborted commits: 0
SI: 3000 random schedules, every read and final state matches the replay: True; aborted commits: 317
RC dry run 1: T1 reads price=5500000; T1 reads price=5500000; T2 commits; T1 reads price=6000000; T1 commits -> {'price': 6000000}
SI dry run 1: T1 reads price=5500000; T1 reads price=5500000; T2 commits; T1 reads price=5500000; T1 commits -> {'price': 6000000}
RC lost update: A commits; B commits -> {'stock': 9}
SI lost update: A commits; B ABORTED -> {'stock': 9}
SI write skew: T1 reads bob=1; T2 reads alice=1; T1 commits; T2 commits -> {'alice': 0, 'bob': 0}
```

What the engine shows:
- **Versions instead of overwrites** are why readers never block writers: the old version is still there for anyone whose snapshot needs it. PostgreSQL stores versions in the table itself (each row version has `xmin`/`xmax` transaction ids; `VACUUM` removes versions no snapshot can see any more). MySQL InnoDB and Oracle keep the newest version in place and rebuild older ones from **undo logs**.
- **Buffered writes** give "no dirty reads" for free: nobody can see a write before its commit.
- **First-committer-wins** stops the lost update: B's commit is refused because `stock` changed after B's snapshot. PostgreSQL actually detects this at B's `UPDATE` (first-updater-wins: B waits for A's row lock, then fails with "could not serialize access due to concurrent update"), but the outcome is the same. The demo's final stock is 9 because B's sale hasn't happened yet: B's application retries the whole transaction, reads 9 and writes 8.
- **Write skew passes** under SI because T1 and T2 wrote different keys. Detecting it requires tracking reads as well (PostgreSQL's SSI) or real serial execution (SQLite's single writer).

**13.2 Deadlock detection with a wait-for graph.** A database records "transaction X waits for a lock held by Y" as an edge X → Y. A cycle is a deadlock, and the database aborts one transaction in the cycle (the "victim"). PostgreSQL runs this check after waiting `deadlock_timeout` (1 s by default); InnoDB checks on every lock wait.

```python
import itertools, random                                                 # brute-force permutations, random graphs

def has_cycle(edges):                                                    # DFS with three colours: the database's check
    graph = {}                                                           # node -> list of nodes it waits for
    for a, b in edges: graph.setdefault(a, []).append(b)                 # build adjacency lists
    colour = {}                                                          # missing = white, 1 = on the stack, 2 = done
    def dfs(n):                                                          # True if a cycle is reachable from n
        colour[n] = 1                                                    # n is on the current path
        for m in graph.get(n, []):                                       # every transaction n waits for
            if colour.get(m) == 1 or (m not in colour and dfs(m)): return True  # back edge = cycle
        colour[n] = 2; return False                                      # fully explored, no cycle through n
    return any(n not in colour and dfs(n) for n in list(graph))          # try every start

def brute_cycle(edges):                                                  # slow but obvious: is there a closed walk?
    nodes = sorted({x for e in edges for x in e}); es = set(edges)       # all transactions and edges
    for r in range(1, len(nodes) + 1):                                   # cycle length
        for perm in itertools.permutations(nodes, r):                    # every ordered selection of r nodes
            if all((perm[i], perm[(i + 1) % r]) in es for i in range(r)): return True  # closes into a loop
    return False                                                         # no cycle of any length

rnd = random.Random(3); ok = True                                        # repeatable
for _ in range(3000):                                                    # random wait-for graphs
    n = rnd.randint(1, 6)                                                # up to 6 transactions
    edges = [(rnd.randrange(n), rnd.randrange(n)) for _ in range(rnd.randint(0, 8))]  # random waits
    edges = [(a, b) for a, b in edges if a != b]                         # nobody waits for itself
    ok &= has_cycle(edges) == brute_cycle(edges)                         # both methods must agree
print("3000 random wait-for graphs, DFS == brute force:", ok)            # verification
print("transfer deadlock T1->T2, T2->T1:", has_cycle([("T1", "T2"), ("T2", "T1")]))  # the section 12 timeline
print("same-order locking T1->T2 only:", has_cycle([("T1", "T2")]))      # T1 just waits; no deadlock
```

```text
3000 random wait-for graphs, DFS == brute force: True
transfer deadlock T1->T2, T2->T1: True
same-order locking T1->T2 only: False
```

**13.3 Lost updates in Java, and the optimistic fix.** The same race happens in any shared memory, not just databases. Eight threads each "buy" 50,000 items from a stock of 400,000. The naive version reads, then writes. The optimistic version keeps an immutable `(qty, version)` row and swaps it in only if nobody else got there first (`compareAndSet`, the in-memory twin of `UPDATE … WHERE version = ?`). The pessimistic version locks first (`synchronized`, the twin of `SELECT … FOR UPDATE`):

```java
import java.util.concurrent.atomic.AtomicReference;                          // compare-and-set on a reference

public class LostUpdateDemo {                                                // three ways to update shared stock
    record Row(long qty, long version) {}                                    // an immutable "row" with a version column

    static long naiveQty = 400_000;                                          // plain field: read-modify-write races
    static final AtomicReference<Row> optimistic = new AtomicReference<>(new Row(400_000, 0)); // versioned row
    static long lockedQty = 400_000;                                         // guarded by the class lock
    static long retries = 0;                                                 // optimistic conflicts (approximate, racy on purpose: only a hint)

    static void naiveBuy() { long q = naiveQty; Thread.yield(); naiveQty = q - 1; } // read, pause, write back: lost updates
    static void optimisticBuy() {                                            // UPDATE ... WHERE version = ?
        while (true) {                                                       // retry loop
            Row old = optimistic.get();                                      // read qty and version
            Row next = new Row(old.qty() - 1, old.version() + 1);            // compute the new row
            if (optimistic.compareAndSet(old, next)) return;                 // succeeds only if unchanged since the read
            retries++;                                                       // someone else won: re-read and retry
        }
    }
    static synchronized void lockedBuy() { lockedQty = lockedQty - 1; }      // SELECT ... FOR UPDATE style: one at a time

    static void run(Runnable buy) throws InterruptedException {              // 8 threads x 50,000 purchases
        Thread[] ts = new Thread[8];                                         // the "requests"
        for (int i = 0; i < ts.length; i++) {                                // start each thread
            ts[i] = new Thread(() -> { for (int j = 0; j < 50_000; j++) buy.run(); }); // each buys 50,000 times
            ts[i].start();                                                   // go
        }
        for (Thread t : ts) t.join();                                        // wait for all
    }

    public static void main(String[] args) throws InterruptedException {     // compare the three
        run(LostUpdateDemo::naiveBuy);                                       // racy version
        run(LostUpdateDemo::optimisticBuy);                                  // version check + retry
        run(LostUpdateDemo::lockedBuy);                                      // lock before read
        System.out.println("expected stock after 400,000 purchases: 0");     // 8 x 50,000 sold
        System.out.println("naive read-then-write lost updates: " + (naiveQty > 0)); // leftover stock = lost sales
        System.out.println("optimistic stock: " + optimistic.get().qty() + ", version: " + optimistic.get().version() + ", had conflicts: " + (retries > 0)); // exact
        System.out.println("locked stock: " + lockedQty);                    // exact
    }
}
```

```text
expected stock after 400,000 purchases: 0
naive read-then-write lost updates: true
optimistic stock: 0, version: 400000, had conflicts: true
locked stock: 0
```

The naive version's leftover stock (different on every run; about 317,000 to 321,000 of the 400,000 over three runs on this 8-core box) is the number of sales that were overwritten. The optimistic version had to retry many times, but every purchase counted, and its version equals the number of successful updates. That's exactly how JPA's `@Version` and the `WHERE version = ?` update behave, at database scale.

## 14. Dialect differences for transactions
> **In one line:** every database has BEGIN/COMMIT/ROLLBACK and savepoints; they differ in the default isolation level, whether DDL is transactional, how errors affect the open transaction, and which locking clauses exist.
>
> **Picture:** the same traffic rules in different countries: everyone stops at red, but some drive on the left.

| Topic | SQLite | PostgreSQL | MySQL (InnoDB) | Oracle |
|---|---|---|---|---|
| Start | `BEGIN [DEFERRED / IMMEDIATE / EXCLUSIVE]` | `BEGIN` / `START TRANSACTION` | `START TRANSACTION` / `BEGIN` | implicit with the first DML statement |
| Default isolation | Serializable | Read Committed | Repeatable Read | Read Committed |
| Levels offered | Serializable (Read Uncommitted only with shared cache) | RC, RR (snapshot), Serializable (SSI); RU = RC | RU, RC, RR, Serializable | RC, Serializable (snapshot), read-only |
| Error inside a transaction | that statement is undone; the transaction stays open | the whole transaction is aborted until `ROLLBACK` | that statement is undone (a deadlock rolls back the whole transaction) | that statement is undone |
| DDL in a transaction | transactional | transactional | implicit commit | implicit commit |
| Row locking | none (database-level lock) | `FOR UPDATE / NO KEY UPDATE / SHARE / KEY SHARE`, `NOWAIT`, `SKIP LOCKED` | `FOR UPDATE / FOR SHARE`, `NOWAIT`, `SKIP LOCKED`, gap locks | `FOR UPDATE [NOWAIT / WAIT n / SKIP LOCKED]` |
| Waiting for locks | `busy_timeout` (`timeout=` in Python), else `SQLITE_BUSY` | waits; `lock_timeout`; deadlock detection after `deadlock_timeout` | `innodb_lock_wait_timeout` (50 s); immediate deadlock detection | waits; deadlock detection (ORA-00060) |
| Serialization failure | `SQLITE_BUSY_SNAPSHOT` | SQLSTATE `40001` | deadlock 1213 / lock wait timeout 1205 | ORA-08177 |
| Durability knob | `PRAGMA synchronous` | `synchronous_commit` | `innodb_flush_log_at_trx_commit` | `COMMIT WRITE NOWAIT` |

## 15. Common mistakes
> **In one line:** transaction bugs are missing transactions (half-done work), transactions that are too long (locks held during slow calls), and read-then-write code that trusts the default isolation level.
>
> **Picture:** a cashier who opens the till, goes for lunch, and comes back to a queue round the block.

1. **No transaction around a multi-step change** (order + lines + stock): a crash or error leaves half of it.
2. **Read, compute in code, write back** under Read Committed: lost updates. Use an atomic update, `FOR UPDATE`, or a version check.
3. **Not checking the affected row count** after `UPDATE … WHERE qty >= 1` or `WHERE version = ?`: 0 rows means "sold out" or "conflict", not success.
4. **Calling external services inside a transaction** (payment gateway, email, HTTP): locks and connections are held for seconds, and the email can't be rolled back. Commit first; use an outbox table for side effects.
5. **Catching an exception and committing anyway.** In PostgreSQL the commit fails; in others, the half-done work is committed.
6. **Forgetting to commit** with drivers in manual-commit mode (Python `sqlite3` legacy mode, JDBC with `setAutoCommit(false)`): the work silently disappears on close.
7. **Using Serializable or Repeatable Read without a retry loop:** serialization failures become user-facing 500 errors.
8. **Inconsistent lock order** (A→B in one code path, B→A in another): deadlocks under load.
9. **Assuming `SELECT COUNT(*)` then `INSERT` enforces a limit** ("max 5 seats"): two transactions both see 4 and both insert. Use a constraint, a locked counter row, or Serializable.
10. **SQLite: foreign keys off** because `PRAGMA foreign_keys = ON` wasn't run on the connection.
11. **SQLite: default rollback-journal mode with concurrent readers and writers:** "database is locked" errors. Use WAL and a busy timeout.
12. **Retrying only the failed statement** after a deadlock or serialization failure: the whole transaction must be re-run from its first read.

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** for every piece of code that writes, ask what happens if it fails halfway, if two copies run at once, and if the machine dies right after it returns.
>
> **Picture:** a lift inspection: check the brakes (rollback), the doors (isolation) and the emergency power (durability).

- [ ] **Boundaries:** which statements must succeed or fail together, and are they in one transaction on one connection?
- [ ] **Failure path:** on any exception, is there a `ROLLBACK` (or a framework that does it), and no commit?
- [ ] **Read-then-write:** does any value read inside the transaction decide what is written? Then: an atomic update, `FOR UPDATE`, a version column, or Serializable.
- [ ] **Row counts:** is the affected row count of every guarded `UPDATE` checked?
- [ ] **Invariants across rows** (limits, at least one, no overlap): what stops write skew?
- [ ] **Isolation level:** what is the database's default, and does this code rely on more?
- [ ] **Retries:** are deadlocks and serialization failures retried by re-running the whole transaction, with a limit and backoff?
- [ ] **Idempotency:** if the client retries after a timeout, could the work happen twice? (idempotency key + unique constraint)
- [ ] **Length:** are slow calls (HTTP, file I/O, user input) kept outside the transaction?
- [ ] **Lock order:** do all code paths lock rows in the same order?
- [ ] **Durability settings:** is `synchronous` (or equivalent) relaxed anywhere money or orders are stored?
- [ ] **SQLite specifics:** WAL on, busy timeout set, `foreign_keys = ON`, `BEGIN IMMEDIATE` for read-then-write.

## 17. Interview questions with answers
> **In one line:** the transaction questions every backend interview asks, answered in two or three sentences.
>
> **Picture:** flashcards on the train: say the answer out loud before you flip.

1. **What is ACID?** Atomicity (all or nothing), Consistency (constraints hold after every transaction), Isolation (concurrent transactions don't see each other's partial work), Durability (committed changes survive crashes, because the log is flushed before `COMMIT` returns).
2. **How do databases implement atomicity and durability?** With a write-ahead log: changes are logged (redo or undo information) and flushed at commit; after a crash, recovery replays committed work and undoes uncommitted work. SQLite's rollback journal saves the original pages instead.
3. **Name the isolation levels and the anomalies each allows.** Read Uncommitted allows dirty reads; Read Committed allows non-repeatable reads and phantoms; Repeatable Read allows phantoms (in the standard); Serializable allows none. Lost updates and write skew are also possible below Serializable in most implementations.
4. **Default isolation level of PostgreSQL, MySQL and Oracle?** PostgreSQL and Oracle: Read Committed. MySQL InnoDB: Repeatable Read.
5. **What is a lost update and how do you prevent it?** Two transactions read the same value and both write a value computed from it, so one overwrites the other. Prevent it with an atomic `UPDATE x = x - 1`, `SELECT … FOR UPDATE`, optimistic locking with a version column, or Serializable with retries.
6. **Optimistic vs pessimistic locking?** Pessimistic locks the row before reading (`FOR UPDATE`), so others wait; it's best under high contention. Optimistic reads freely and updates `WHERE version = ?`, retrying when 0 rows change; it's best when conflicts are rare and transactions span user think time.
7. **What is write skew? Give an example.** Two transactions read overlapping data and write different rows, together violating a rule, such as two doctors both going off call. Snapshot isolation allows it; Serializable (PostgreSQL SSI) or locking the rows read prevents it.
8. **What is MVCC?** Writers create new row versions instead of overwriting; each reader sees the versions committed before its snapshot. Readers never block writers and vice versa; old versions are cleaned up later (PostgreSQL `VACUUM`, InnoDB purge of undo logs).
9. **What is a deadlock and how do you avoid it?** Two transactions each wait for a lock the other holds. The database detects the cycle and aborts one. Avoid it by locking in a consistent order, keeping transactions short, and retrying the victim.
10. **Repeatable Read in PostgreSQL vs MySQL?** PostgreSQL's is snapshot isolation: no phantoms, and a concurrent update of the same row aborts the second writer. MySQL's plain reads use a snapshot, but `UPDATE` and locking reads see the latest committed row and use gap locks, so a plain read followed by an update can still lose an update.
11. **Why must Serializable code retry?** The database guarantees serializability by aborting transactions that would break it (SQLSTATE `40001`), so the application re-runs the whole transaction.
12. **What is a savepoint?** A named point inside a transaction: `ROLLBACK TO` undoes the work after it while keeping earlier work and the transaction open. It's used for nested transactions and for recovering from an expected error in PostgreSQL.

The atomic, guarded update from question 5, checking the affected row count (`changes()` in SQLite, `executeUpdate()`'s return value in JDBC):

```sql
ALTER TABLE products ADD COLUMN stock INTEGER NOT NULL DEFAULT 5;      -- every product starts with 5 units
UPDATE products SET stock = stock - 3 WHERE id = 2 AND stock >= 3;      -- buy 3 mice: guard and change in one statement
SELECT changes() AS rows_changed;                                       -- 1: the sale happened
UPDATE products SET stock = stock - 3 WHERE id = 2 AND stock >= 3;      -- buy 3 more: only 2 left
SELECT changes() AS rows_changed;                                       -- 0: refused, tell the customer "sold out"
SELECT name, stock FROM products WHERE id = 2;                          -- never negative
```

```text
rows_changed
------------
1

rows_changed
------------
0

name   stock
-----  -----
Mouse  2
```

## 18. Scenario-based questions
> **In one line:** production symptoms that trace back to a transaction rule from this note.
>
> **Picture:** a detective reading the clues backwards from the broken window.

1. **"We sold 12 tickets for a 10-seat event during a flash sale."** Read-then-write on the seat count under Read Committed. Use `UPDATE events SET sold = sold + 1 WHERE id = ? AND sold < capacity` and check the row count, or lock the event row with `FOR UPDATE`.
2. **"Customers occasionally get charged but have no order."** The payment call and the order insert aren't atomic, and the order insert failed after charging. Insert the order as `pending` in a transaction, charge with an idempotency key, then mark it paid. Reconcile pending orders with a job.
3. **"After deploying, the logs fill with `deadlock detected` on transfers."** Opposite lock order between A→B and B→A transfers. Update the lower account id first, and retry deadlock victims.
4. **"The API returns 500 with `could not serialize access` since we switched to Repeatable Read."** Serialization failures need a retry loop around the whole transaction (with a cap and backoff).
5. **"Everything hangs whenever the nightly report runs."** A long transaction holds locks (or, in PostgreSQL, keeps old versions alive and bloats tables). Run the report on a replica or in a read-only snapshot, and keep write transactions short.
6. **"Two admins edited the same product; the second save silently erased the first one's changes."** Lost update across a long think time. Add a `version` column and reject stale saves ("this product was changed by someone else").
7. **"The SQLite-backed desktop app shows 'database is locked'."** The rollback journal plus a long reader, or no busy timeout. Switch to WAL, set a busy timeout, use `BEGIN IMMEDIATE` for writes.
8. **"Two doctors both went off call although the app checks that one stays."** Write skew. Use Serializable with retry, lock the on-call rows with `FOR UPDATE` before counting, or keep a single counter row updated atomically with a `CHECK (on_call_count >= 1)`.
9. **"We set MySQL to SERIALIZABLE, but a plain report query still didn't block while a writer held locks."** The report runs with autocommit on, so each `SELECT` is its own read-only snapshot read. Turn autocommit off (`@Transactional` does) if you need the shared locks.
10. **"After moving to PostgreSQL REPEATABLE READ, users see 'could not serialize access' errors under load."** That's snapshot isolation refusing a lost update. Catch SQLSTATE `40001` and retry the whole transaction a few times with backoff; Spring can do it with a retry around the `@Transactional` method (never inside it).
11. **"A migration script failed halfway on MySQL and left two new tables behind; on PostgreSQL the same failure left nothing."** MySQL commits DDL implicitly; PostgreSQL rolled back the whole transaction. Make MySQL migrations idempotent (`IF NOT EXISTS`) and small.
12. **"The database disk grows every day though row counts are flat."** A session has been idle in a transaction for days (`pg_stat_activity.state = 'idle in transaction'`), so vacuum can't remove dead versions. Set `idle_in_transaction_session_timeout` and find the leaking code path.
13. **"Two batch jobs deadlock every night at 02:00."** They update the same rows in different orders. Sort the keys and lock in one order (or use `SELECT ... FOR UPDATE ORDER BY id`), and retry the victim.

## 19. Practice tasks
> **In one line:** the practice set has 10 problems: transactional SQL checked against Python brute forces, schedule questions answered with the MVCC engine, and deadlock questions checked with a wait-for graph.
>
> **Picture:** a flight simulator: crash the plane as often as you like, then fly it properly.

Work through [day-04-practice-problems.md](day-04-practice-problems.md). Extra warm-ups from this note:
1. Re-run section 9's program with `timeout=2` instead of `0` and explain why A's blocked commit now succeeds or fails.
2. In the section 10 program, add a fifth approach: deferred `BEGIN`, read, then write (no `IMMEDIATE`) in WAL mode, and predict the error before running it.
3. Add a "Read Uncommitted" mode to the MVCC engine (reads see other transactions' buffered writes) and replay Dry run 1 with T2 rolling back.
4. Make the Java demo's optimistic version count its retries exactly with an `AtomicLong`.
5. Write the transfer of section 4 so that it locks the two accounts in id order, and explain why that prevents the deadlock in section 12.

## 20. Quick revision
> **In one line:** a transaction is all-or-nothing, isolated and durable; the defaults (Read Committed, Repeatable Read in MySQL) still allow lost updates and write skew; fix them with atomic updates, locks, version checks or Serializable with retry.
>
> **Picture:** the clerk behind the curtain: nobody sees the half-moved money, and the ledger survives the fire.

- **Syntax:** `BEGIN; …; COMMIT;` / `ROLLBACK;` / `SAVEPOINT s; ROLLBACK TO s; RELEASE s;`. Autocommit is the default.
- **A:** all or nothing; an error means `ROLLBACK` (PostgreSQL forces it). **C:** declared constraints always hold (SQLite needs `PRAGMA foreign_keys = ON`). **D:** log flushed at commit; uncommitted work undone after a crash.
- **Anomalies:** dirty read, non-repeatable read, phantom, lost update, write skew.
- **Levels:** RU < RC < RR < Serializable. Defaults: PostgreSQL and Oracle RC, MySQL RR, SQLite Serializable.
- **Snapshot isolation** (PostgreSQL RR): a stable view, no lost updates (second writer aborts), but write skew is possible.
- **Lost update fixes:** `SET x = x - 1 WHERE x >= 1` + check row count; `FOR UPDATE`; `WHERE version = ?`; Serializable + retry.
- **Write skew fixes:** Serializable (SSI), `FOR UPDATE` on the rows read, or a single counter row with a constraint.
- **Deadlock:** a cycle in the wait-for graph; the database aborts one; lock in a consistent order; retry.
- **MVCC:** versions + snapshots; readers don't block writers; `VACUUM`/undo purge cleans up.
- **SQLite:** one writer; WAL for snapshots; `SQLITE_BUSY` / `BUSY_SNAPSHOT` mean roll back and retry; `BEGIN IMMEDIATE` for read-then-write.
- **Keep transactions short;** no network calls inside; retry the whole transaction, not one statement.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit added the autocommit condition to MySQL's Serializable rule and shows how MVCC decides which row version a snapshot can see.
>
> **Picture:** a museum where every repaint of a painting is kept on file with a "painted on" and "painted over on" date, and each visitor holds a ticket stamped with the moment they walked in.

**Fixed in this audit:** the isolation table said MySQL Serializable turns plain `SELECT`s into `FOR SHARE`. The MySQL 8.4 manual adds a condition: only **when autocommit is off**. With autocommit on, each `SELECT` is its own read-only transaction and stays a non-locking snapshot read.

**More corners:**
- **PostgreSQL `READ UNCOMMITTED` behaves as `READ COMMITTED`**: it never shows dirty reads. Oracle offers only Read Committed and Serializable (plus read-only).
- **PostgreSQL Repeatable Read is snapshot isolation**: if you update a row another transaction changed and committed after your snapshot, you get `ERROR: could not serialize access due to concurrent update` (SQLSTATE `40001`). Your code must retry the whole transaction.
- **Deadlock detection timing:** PostgreSQL checks for deadlocks after `deadlock_timeout` (1 s by default) of waiting; InnoDB detects them immediately by default (`innodb_deadlock_detect=ON`) and rolls back the smaller transaction.
- **DDL and transactions:** PostgreSQL can roll back `CREATE TABLE`/`ALTER TABLE` inside a transaction; MySQL and Oracle commit implicitly before and after most DDL.
- **Savepoints:** `SAVEPOINT s; ... ROLLBACK TO s;` undoes part of a transaction; in PostgreSQL a failed statement aborts the whole transaction unless you rolled back to a savepoint.
- **Long transactions are expensive in MVCC:** an open snapshot keeps old row versions alive (PostgreSQL can't vacuum them, InnoDB's undo log grows), so a forgotten `BEGIN` in a console slows everyone.

**Internals, run on JDK 21:** a tiny PostgreSQL-style MVCC. Each row version carries `xmin` (the transaction that created it) and `xmax` (the one that replaced it). A snapshot records which transactions had committed when it was taken; a version is visible if its creator is in the snapshot and its replacer isn't.

```java
import java.util.*;                                                             // List, Set

public class MvccVisibility {                                                   // which row version does each snapshot see?
    record Version(String value, int xmin, Integer xmax) {}                     // one physical row version
    static boolean visible(Version v, Set<Integer> committedAtSnapshot) {       // PostgreSQL-style rule, simplified
        boolean created = committedAtSnapshot.contains(v.xmin());               // creator committed before the snapshot
        boolean deleted = v.xmax() != null && committedAtSnapshot.contains(v.xmax()); // replacer committed before the snapshot
        return created && !deleted;                                             // visible if created and not yet replaced
    }
    public static void main(String[] args) {                                    // entry point
        List<Version> row = List.of(new Version("balance=500", 100, 105),       // written by tx 100, replaced by tx 105
                                    new Version("balance=300", 105, 110),       // written by tx 105, replaced by tx 110
                                    new Version("balance=900", 110, null));     // written by tx 110 (still in progress)
        Map<String, Set<Integer>> snapshots = new LinkedHashMap<>();            // reader -> committed transactions it can see
        snapshots.put("reader A (before 105 commits)", Set.of(100));            // only tx 100 committed
        snapshots.put("reader B (after 105 commits)", Set.of(100, 105));        // 105 committed, 110 not yet
        snapshots.put("reader C (after 110 commits)", Set.of(100, 105, 110));   // everything committed
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Reader | balance=500 (100..105) | balance=300 (105..110) | balance=900 (110..) | Sees |"); // header
        System.out.println("|---|---|---|---|---|");                           // separator
        for (var e : snapshots.entrySet()) {                                    // each reader
            StringBuilder sb = new StringBuilder("| " + e.getKey() + " |");     // first cell
            String sees = "nothing";                                            // default
            for (Version v : row) {                                             // check every version
                boolean ok = visible(v, e.getValue());                          // apply the rule
                sb.append(ok ? " visible |" : " hidden |");                     // one cell per version
                if (ok) sees = v.value();                                       // exactly one version is visible
            }
            System.out.println(sb + " " + sees + " |");                         // print the row
        }
        System.out.println("versions kept until no snapshot needs them: " + row.size()); // why long transactions cause bloat
    }
}
```

```text
== DR1
| Reader | balance=500 (100..105) | balance=300 (105..110) | balance=900 (110..) | Sees |
|---|---|---|---|---|
| reader A (before 105 commits) | visible | hidden | hidden | balance=500 |
| reader B (after 105 commits) | hidden | visible | hidden | balance=300 |
| reader C (after 110 commits) | hidden | hidden | visible | balance=900 |
versions kept until no snapshot needs them: 3
```

**Dry run 4: three snapshots, one row, three versions** (copied from the output above)

| Reader | balance=500 (100..105) | balance=300 (105..110) | balance=900 (110..) | Sees |
|---|---|---|---|---|
| reader A (before 105 commits) | visible | hidden | hidden | balance=500 |
| reader B (after 105 commits) | hidden | visible | hidden | balance=300 |
| reader C (after 110 commits) | hidden | hidden | visible | balance=900 |

Reading it: no reader ever waits, and each sees exactly one version, the one that was current when its snapshot was taken. Reader A still sees 500 even after transaction 105 commits, as long as A keeps its snapshot (Repeatable Read keeps one snapshot for the whole transaction; Read Committed takes a new one per statement). The old versions stay on disk until no snapshot can see them, which is what `VACUUM` (PostgreSQL) or purge (InnoDB) cleans up.

**Dry run 5: lost update under PostgreSQL Repeatable Read**

| Time | Tx 1 (Repeatable Read) | Tx 2 | Result |
|---|---|---|---|
| t1 | `BEGIN`; reads stock = 5 | | snapshot taken |
| t2 | | `UPDATE ... SET stock = 4`; `COMMIT` | new version committed |
| t3 | `UPDATE ... SET stock = stock - 1` | | `40001 could not serialize access` |
| t4 | `ROLLBACK`, retry from `BEGIN` | | retry reads 4, writes 3 |
