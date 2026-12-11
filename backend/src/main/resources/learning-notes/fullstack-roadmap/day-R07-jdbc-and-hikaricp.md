# Day R07 — JDBC and HikariCP in Depth (stored procedures, timeouts, pool internals, "Connection is not available")

> **Who this is for:** a Java developer who has used `JdbcTemplate` / JPA for years but has never looked under the pool.
> **Goal for today:** call stored procedures from plain JDBC, know which of the three timeouts fired by looking at the error, understand how HikariCP hands out connections, read its metrics, and fix a "Connection is not available, request timed out" incident step by step.
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026 using JDK 21.0.13, a real **PostgreSQL 17.12** server (the Debian package unpacked into /tmp, port 55432), **pgjdbc 42.7.8**, **HikariCP 6.3.3** and **Micrometer 1.15.12**, all from Maven Central. Anything marked **(from memory, not run on the box)** was not run, so check it yourself before you rely on it. The `application.yml` snippets and the Oracle/MySQL notes are from memory.

---

## 0. The big picture in one minute

**One line:** your code borrows a *connection* (a TCP socket to the database plus a session on the server), sends SQL over it, and gives it back. JDBC is the API you use; HikariCP is the pool that keeps the sockets open between borrows.

**Analogy.** Think of a taxi stand at Chennai Central. Making a new connection is like phoning for a new taxi: slow (TCP handshake, TLS, login, session setup; often 5–50 ms, sometimes far more). A pool is a stand that always has *N* taxis waiting. Passengers (threads) take a taxi, ride, and **must come back to the stand**. If all taxis are out, the next passenger waits in a queue. If they wait longer than `connectionTimeout`, they give up: that is the famous `Connection is not available, request timed out after 30000ms`.

```
 Thread ──getConnection()──► HikariDataSource ──► HikariPool ──► ConcurrentBag ──► PoolEntry ──► PgConnection ──TCP──► postgres backend process
          ◄─ HikariProxyConnection (a wrapper) ─┘
 Thread ──close()──► the proxy does NOT close the socket; it returns the PoolEntry to the bag
```

**New terms**
- **Connection**: one open session with the database. In PostgreSQL every connection is one OS process on the server (a *backend*). That is why 500 connections are expensive.
- **DataSource**: the standard JDBC factory interface (`javax.sql.DataSource`) with `getConnection()`. `HikariDataSource` is one.
- **Proxy connection**: the object Hikari gives you. Calling `close()` on it returns the connection to the pool instead of closing the socket.
- **Pool size**: how many real connections the pool may hold (`maximumPoolSize`, default 10).

---

## 1. JDBC refresher — the five objects and their lifetimes

**One line:** `DriverManager/DataSource → Connection → Statement / PreparedStatement / CallableStatement → ResultSet`, each closed in reverse order (try-with-resources does this for you).

| Object | What it is | Lives for | Close it? |
|---|---|---|---|
| `Connection` | session + socket | a unit of work (borrowed from the pool) | yes: returns it to the pool |
| `Statement` | sends plain SQL text | one or more executions | yes |
| `PreparedStatement` | SQL with `?` placeholders, values sent separately (no SQL injection; the server can reuse the plan) | many executions | yes |
| `CallableStatement` | a `PreparedStatement` for procedures/functions with OUT parameters | many executions | yes |
| `ResultSet` | a cursor over rows | until read or closed | yes |

**Gotcha: closing order.** Closing a `Connection` closes its statements and result sets, *but* a pooled proxy connection only does that because Hikari tracks open statements and closes them on `close()`. Still use try-with-resources for each object. It is free and stops cursor leaks on the server.

**Auto-commit.** A new JDBC connection is in auto-commit mode: each statement is its own transaction. `setAutoCommit(false)` → you call `commit()`/`rollback()`. Spring's `@Transactional` does exactly this on the borrowed connection. Hikari **resets** auto-commit, isolation, read-only, catalog and schema when the connection comes back, *if you changed them* (it keeps "dirty bits" so it only resets what changed).

---

## 2. CallableStatement — calling functions and procedures

**One line:** `prepareCall("{call name(?, ?, ?)}")`, set the IN values, `registerOutParameter` for each OUT, `execute()`, then read OUT values with `getXxx(index)`.

**Analogy:** a stored procedure is a recipe kept *in the database's kitchen*. You send only the order slip (name + inputs), and the kitchen sends back the dish (OUT values or rows).

**PostgreSQL has two kinds:**
- **FUNCTION**: returns a value, a row (OUT params) or a set of rows. Called inside SQL (`SELECT fn(...)`) or with `{call fn(?,?,?)}`. A function **cannot** `COMMIT` inside.
- **PROCEDURE** (PG 11+): called with `CALL`, may `COMMIT`/`ROLLBACK` inside, returns data only through `INOUT` parameters (OUT for procedures arrived in PG 14).

### The real demo (real output)

```sql
CREATE TABLE voyage_cost(voyage int, item text, amount numeric);
INSERT INTO voyage_cost VALUES (7,'fuel',1200.50),(7,'port',300),(8,'fuel',99);

CREATE FUNCTION fn_voyage_total(p_voyage int, OUT total numeric, OUT items int) AS $$
  SELECT coalesce(sum(amount),0), count(*)::int FROM voyage_cost WHERE voyage = p_voyage $$ LANGUAGE sql;

CREATE PROCEDURE sp_add_cost(p_voyage int, p_amount numeric, INOUT new_total numeric) AS $$
BEGIN
  INSERT INTO voyage_cost VALUES (p_voyage, 'misc', p_amount);
  SELECT sum(amount) INTO new_total FROM voyage_cost WHERE voyage = p_voyage;
END $$ LANGUAGE plpgsql;
```

```java
try (CallableStatement cs = c.prepareCall("{call fn_voyage_total(?, ?, ?)}")) {
  cs.setInt(1, 7);
  cs.registerOutParameter(2, Types.NUMERIC);
  cs.registerOutParameter(3, Types.INTEGER);
  cs.execute();
  System.out.println("total=" + cs.getBigDecimal(2) + " items=" + cs.getInt(3));
}
try (CallableStatement cs = c.prepareCall("CALL sp_add_cost(?, ?, ?)")) {
  cs.setInt(1, 7); cs.setBigDecimal(2, new BigDecimal("49.50"));
  cs.setNull(3, Types.NUMERIC);                 // INOUT: you must send something in
  cs.registerOutParameter(3, Types.NUMERIC);
  cs.execute();
  System.out.println("new_total=" + cs.getBigDecimal(3));
}
try (PreparedStatement ps = c.prepareStatement("SELECT * FROM fn_voyage_total(?)")) { ... r.getBigDecimal("total") ... }
```

**Real output:**
```
fn_voyage_total(7): total=1500.50 items=2
sp_add_cost(7, 49.50): new_total=1550.00 autocommit=true
SELECT * FROM fn_voyage_total(8): total=99 items=1
```

**Dry run of `sp_add_cost(7, 49.50)`:** rows for voyage 7 are 1200.50 + 300 = 1500.50 → INSERT 'misc' 49.50 → sum = 1550.00 → that value goes into `new_total` → the driver reads it back as OUT parameter 3.

**`{call ...}` vs `CALL ...`.** `{call ...}` is the JDBC *escape syntax*, which the driver rewrites. In pgjdbc 42.x, `{call fn(...)}` becomes `select * from fn(...) as result`, so it works for **functions**. For a **procedure**, write the native `CALL proc(...)` (this is what the demo did and it worked). pgjdbc also has an `escapeSyntaxCallMode` setting (`select` / `callIfNoReturn` / `call`) that changes this rewrite (from memory, not run on the box).

**Returning many rows** from a function: use `RETURNS TABLE(...)` or `SETOF` and simply `SELECT * FROM fn(?)` with a `PreparedStatement`, which is easier than a refcursor. With a `refcursor` you must have auto-commit **off**, because the cursor dies at the end of the transaction (from memory, not run on the box).

**Spring:** `SimpleJdbcCall` or `jdbcTemplate.call(...)`. JPA has `@Procedure` / `StoredProcedureQuery` (from memory, not run on the box).

**Oracle / MySQL differences (from memory, not run on the box):** in Oracle, `{call pkg.proc(?, ?)}` with `OracleTypes.CURSOR` OUT for result sets is common. In MySQL, procedures can return result sets directly, so you loop with `getMoreResults()`.

---

## 3. The three timeouts — which one fired?

**One line:** there are three different "clocks" that can stop a slow query. Each fails with a different error, and only one of them kills the connection.

**Analogy:** you ordered food.
1. **`setQueryTimeout`**: *you* get tired and phone the restaurant to say "cancel my order". You keep your phone line (the connection).
2. **`statement_timeout`**: the *restaurant's own rule* ("we never cook longer than 1.5 s"). It cancels the order itself. Your line is fine.
3. **`socketTimeout`**: you hang up the phone because nobody has said anything for 2 s. The order may still be cooking, but **your line is gone** (the connection is closed).

| Clock | Where it is set | Who enforces it | Error | Connection after |
|---|---|---|---|---|
| `Statement.setQueryTimeout(seconds)` | Java, per statement (Spring: `@Transactional(timeout=…)`, `JdbcTemplate.setQueryTimeout`) | the driver starts a timer and sends a **cancel request** over a *new* socket | `57014` `canceling statement due to user request` | usable |
| `statement_timeout` (ms) | server setting: `SET`, role/database default, or `options=-c statement_timeout=…` in the URL | the PostgreSQL backend itself | `57014` `canceling statement due to statement timeout` | usable |
| `socketTimeout` (seconds) | pgjdbc URL property | Java socket read (`SO_TIMEOUT`) | `08006` `An I/O error occurred while sending to the backend.` | **closed** |

### Real output (each runs `SELECT pg_sleep(5)`)
```
 1005 ms  setQueryTimeout(1): SQLState 57014 ERROR: canceling statement due to user request
        connection still usable: true
 1500 ms  statement_timeout=1500ms: SQLState 57014 ERROR: canceling statement due to statement timeout
        connection still usable: true
 2010 ms  socketTimeout=2: SQLState 08006 An I/O error occurred while sending to the backend.
        connection closed: true
```

**How to tell them apart in a log:** look at the SQLState first (`57014` vs `08006`), then at the message text ("user request" vs "statement timeout").

**Which wins when several are set?** The one with the smallest time, as long as it is shorter than the query. This is practice problem P2, checked on 45 real combinations.

**Gotchas**
- `socketTimeout` is a **safety net** for a dead network or a hung server, not a query timeout. If it fires, the backend on the server **may still be running your query** (and holding locks) until it notices the socket is gone. Set it well above your longest legitimate query.
- `setQueryTimeout(0)` means "no timeout". The unit is **seconds**, not ms.
- `57014` cancel inside a transaction: the transaction is now **aborted**. Every further statement fails with `25P02 current transaction is aborted` until you `rollback()` (from memory, not run on the box).
- Hikari does not use any of these to time a borrow. `connectionTimeout` is a pool setting (Section 5) and has nothing to do with SQL.
- `connectTimeout` / `loginTimeout` (pgjdbc, seconds) limit only opening the TCP connection and logging in.

---

## 4. Batching and streaming — two performance switches you must know

**One line:** send many rows in one round trip (`addBatch`), and read big results in chunks (`setFetchSize` with auto-commit off), or your heap fills up.

### 4.1 Batch inserts (real output)
```java
c.setAutoCommit(false);
try (PreparedStatement ps = c.prepareStatement("INSERT INTO b VALUES (?, ?)")) {
  for (int i = 0; i < 20000; i++) { ps.setInt(1, i); ps.setString(2, "row" + i); ps.addBatch();
    if (i % 1000 == 999) ps.executeBatch(); }       // flush every 1000 rows
}
c.commit();
```
```
20,000 inserts, batches of 1000, default             : best of 3 = 72 ms
20,000 inserts, batches of 1000, reWriteBatchedInserts: best of 3 = 27 ms
```
`reWriteBatchedInserts=true` (URL property) makes pgjdbc rewrite the batch into multi-row `INSERT ... VALUES (..),(..),...`, so about 2.7× faster here on localhost. Over a real network the gap is usually bigger. The timings come from one machine and are noisy. Only the direction is the lesson.

### 4.2 Streaming a big result (real output)
By default pgjdbc **reads the whole result set into memory** before `executeQuery()` returns. With `setFetchSize(n)` **and auto-commit off**, it uses a server-side portal and fetches *n* rows at a time.

300,000 rows × ~200 bytes each, JVM started with `-Xmx48m`:
```
fetchSize=1000, autocommit off: rows=300000 heap growth while reading ~12 MB
Exception in thread "main" java.lang.OutOfMemoryError: Java heap space      ← same query, default fetch
```
**Gotcha:** `setFetchSize` is **silently ignored when auto-commit is on**. In Spring, run the streaming read inside `@Transactional(readOnly = true)` and set `JdbcTemplate.setFetchSize(…)` or the JPA hint `org.hibernate.fetchSize` (Spring parts from memory, not run on the box).

---

## 5. HikariCP internals — how a borrow really works

**One line:** Hikari keeps every connection in a `ConcurrentBag`. A borrow tries (1) your thread's own recently used list, (2) a scan of the shared list with a CAS, (3) waiting on a hand-off queue until the timeout. A return gives the connection to a waiter if there is one, otherwise marks it NOT_IN_USE.

### 5.1 The pieces
| Class | Job |
|---|---|
| `HikariDataSource` | the `DataSource` you inject; creates the pool lazily or at start |
| `HikariPool` | owns the bag, the *housekeeper* thread, the add/close executors, metrics |
| `ConcurrentBag<PoolEntry>` | the lock-free container (details below) |
| `PoolEntry` | one real connection + its state + `lastAccessed` + its max-lifetime task |
| `ProxyConnection` / `HikariProxyConnection` | the wrapper you get; `close()` = return it to the pool |
| `ProxyLeakTask` | the timer that logs "Apparent connection leak detected" |

### 5.2 `ConcurrentBag`, explained with simple code
Each `PoolEntry` has an `AtomicInteger state`: `NOT_IN_USE (0)`, `IN_USE (1)`, `REMOVED (-1)`, `RESERVED (-2)`.

Data structures:
- `sharedList`: a `CopyOnWriteArrayList<PoolEntry>` holding *all* connections. It is cheap to read and rarely written (only when connections are added or removed).
- `threadList`: a `ThreadLocal<List<Object>>` holding the entries *this thread* returned recently, so a thread usually gets "its" connection back with no contention. Hikari's own `FastList` is used here; weak references are an option.
- `waiters`: an `AtomicInteger` counting threads currently waiting.
- `handoffQueue`: a `SynchronousQueue<PoolEntry>` (fair). It has no capacity: a put meets a take directly, like passing a baton hand to hand.

Simplified borrow and return (my own equivalent code that keeps the idea, **not** the real source):
```java
T borrow(long timeoutMs) throws InterruptedException {
  List<Object> mine = threadList.get();
  for (int i = mine.size() - 1; i >= 0; i--) {                 // 1. newest first from my own list
    T e = (T) mine.remove(i);
    if (e.state.compareAndSet(NOT_IN_USE, IN_USE)) return e;
  }
  int waiting = waiters.incrementAndGet();
  try {
    for (T e : sharedList)                                      // 2. scan everyone's connections
      if (e.state.compareAndSet(NOT_IN_USE, IN_USE)) {
        if (waiting > 1) listener.addBagItem(waiting - 1);      //    others are waiting too → ask the pool to add a connection
        return e;
      }
    listener.addBagItem(waiting);                               // none free → ask the pool to create one (if below max)
    long deadline = System.nanoTime() + MILLISECONDS.toNanos(timeoutMs);
    do {                                                        // 3. wait for a hand-off
      T e = handoffQueue.poll(deadline - System.nanoTime(), NANOSECONDS);
      if (e == null || e.state.compareAndSet(NOT_IN_USE, IN_USE)) return e;   // null = timed out
    } while (deadline - System.nanoTime() > 10_000);
    return null;
  } finally { waiters.decrementAndGet(); }
}

void requite(T e) {                                             // "give back"
  e.state.lazySet(NOT_IN_USE);
  for (int i = 0; waiters.get() > 0; i++) {
    if (e.state.get() != NOT_IN_USE || handoffQueue.offer(e)) return;   // someone took it, or I handed it over
    if ((i & 0xff) == 0xff) parkNanos(MICROSECONDS.toNanos(10)); else Thread.yield();
  }
  List<Object> mine = threadList.get();
  if (mine.size() < 50) mine.add(e);                            // remember it for next time on this thread
}
```
**Complexity:**
- Borrow is O(1) when the thread-local hit works, and O(N) for the shared scan, where N = pool size, which is small.
- Waiting costs no CPU: the thread is parked inside `SynchronousQueue.poll`.
- Return is O(1) plus the hand-off loop while waiters exist.

**Why "steal" works:** the thread-local list holds *references*, but ownership is decided only by the CAS on `state`. Another thread can steal an entry from the shared list. When you later find it in your thread-local list, the CAS fails and you skip it. Nothing is locked.

**Fairness:** waiters are served by `SynchronousQueue` in fair (FIFO) mode. But a thread that arrives *while* a connection is free can grab it in step 1 or 2 before an older waiter gets the hand-off. So the order is "mostly FIFO". In the practice harness, events are 150 ms or more apart, so the FIFO model matched the real pool 296 / 296 times.

### 5.3 Dry run (real output from the demo, pool size 2, `connectionTimeout=1000`)
```
after start: total=2 idle=2 active=0
holding 2:   total=2 idle=0 active=2
 1005 ms  third getConnection(): SQLTransientConnectionException: mack-pool - Connection is not available, request timed out after 1000ms (total=2, active=2, idle=0, waiting=0)
  494 ms  waiter got a connection after c1.close()
```
Step by step:
1. Start: 2 entries in `sharedList`, both NOT_IN_USE (`minimumIdle=2`).
2. `c1`, `c2` borrowed by CAS → active=2.
3. Third borrow: my thread-local list is empty, the scan finds nothing free, `addBagItem` does nothing because the pool is at max, so it waits on the hand-off queue for 1000 ms → `null` → Hikari throws `SQLTransientConnectionException`. (The message says `waiting=0` even though this thread had just been waiting. My reading is that the count is taken after this thread stopped waiting, but I did not check that in the source.)
4. A new waiter starts. 400 ms later `c1.close()` → `requite` sees `waiters > 0` → `handoffQueue.offer(e)` succeeds → the waiter returns. The measured 494 ms = 400 ms sleep + thread start + scheduling noise.

### 5.4 The housekeeper and the lifetime settings
The housekeeper is a scheduled thread that runs every 30 s by default (`housekeepingPeriodMs`, a system property). It does three things:
- It closes idle connections beyond `minimumIdle` that have been idle for more than `idleTimeout`.
- It tops the pool back up to `minimumIdle` (`fillPool`).
- It detects clock jumps and logs "Thread starvation or clock leap detected".

Each connection also has its own **maxLifetime** task. It is scheduled at creation with up to 2.5 % random variance, so connections don't all die together. When it fires on an idle connection, Hikari closes it (and adds a new one if below `minimumIdle`). If the connection is in use, it is marked evicted and closed when it comes back.

| Setting | Default | Meaning | Advice |
|---|---|---|---|
| `maximumPoolSize` | 10 | hard cap on connections | small! see 5.6 |
| `minimumIdle` | = max | keep this many idle | leave equal to max (a fixed-size pool) |
| `connectionTimeout` | 30000 ms | how long `getConnection()` waits | 250 ms minimum; fail fast in APIs, e.g. 2–5 s |
| `idleTimeout` | 600000 ms | close extra idle connections | only used when minIdle < max |
| `maxLifetime` | 1800000 ms | retire a connection after this age | a few seconds/minutes **shorter** than any DB/firewall/proxy idle kill |
| `keepaliveTime` | 120000 ms (since Hikari 5.0, from memory) | ping idle connections | keep it lower than the firewall's idle cut |
| `validationTimeout` | 5000 ms | max time for `isValid()` | must be < `connectionTimeout` |
| `leakDetectionThreshold` | 0 (off) | log a WARN if held longer | e.g. 2× your slowest normal transaction |
| `autoCommit` | true | default for borrowed connections | Spring sets it per transaction anyway |

Defaults are from the HikariCP README (from memory, not run on the box), except the behaviour shown in the real outputs.

### 5.5 Validation on borrow and the 500 ms bypass window
Before returning an entry, Hikari checks whether it was used in the last **500 ms** (`aliveBypassWindowMs`, a system property). If yes, it trusts the entry. If not, it calls `Connection.isValid(validationTimeout)`, or your `connectionTestQuery` if you set one, which is not needed for JDBC4 drivers. A dead connection is closed and the borrow **loops to the next entry, within the same `connectionTimeout`**.

**Real output.** We killed every pooled backend with `pg_terminate_backend`, waited 700 ms (more than 500), then borrowed:
```
terminated backends: 2
[main] WARN com.zaxxer.hikari.pool.PoolBase - mack-pool - Failed to validate connection org.postgresql.jdbc.PgConnection@55ca8de8 (This connection has been closed.). Possibly consider using a shorter maxLifetime value.
[main] WARN com.zaxxer.hikari.pool.PoolBase - mack-pool - Failed to validate connection org.postgresql.jdbc.PgConnection@7d68ef40 (This connection has been closed.). Possibly consider using a shorter maxLifetime value.
after kill, borrow + SELECT 1 = 1 (Hikari replaced the dead connection)
```
So your code never saw the broken connections. Two WARNs = two dead entries skipped; then a new one was created. If you see this WARN in production regularly, something (a firewall, a DB idle timeout, pgbouncer, an AWS NLB at 350 s) is killing idle connections, and `maxLifetime`/`keepaliveTime` are longer than that kill time.

**Gotcha:** if the connection dies *while you are using it* (inside the 500 ms window or during a query), validation cannot save you. You get `08006`/`08003` in your code. Your retry logic must handle that.

### 5.6 How big should the pool be?
The usual starting formula is from the PostgreSQL wiki, quoted in Hikari's "About Pool Sizing" (from memory, not run on the box):
`connections ≈ (core_count × 2) + effective_spindle_count`. For a 4-core DB server with an SSD that is about 9–10.

**Why small wins:** the database can only *run* about as many queries as it has cores. Extra connections just queue inside the database, with context switches, lock contention and memory per backend (PostgreSQL: one process each). Queuing in the pool is cheaper and visible (`pending` metric).

**Many app instances:** total = instances × pool size must stay under the DB's `max_connections` (PG default 100) minus admin slots. 10 pods × 20 = 200 → `FATAL: sorry, too many clients already`. Use pgbouncer (transaction mode) when you need many app instances.

**Deadlock trap:** if one request needs **2 connections at the same time** (e.g. `REQUIRES_NEW` inside a transaction, or a second DataSource call while the first is held), then with pool size P and P concurrent requests, everyone holds one and waits for a second, forever, until `connectionTimeout`. Hikari's rule: `pool ≥ threads × (connections needed per request − 1) + 1`.

---

## 6. Metrics — reading the pool's health

**One line:** with Micrometer (Spring Boot does it automatically with Actuator), Hikari publishes gauges for counts and timers for acquire/usage/creation.

**Real output** (pool of 2, after the dry run above plus a 2.3 s hold):
```
metric hikaricp.connections = 2.0          total
metric hikaricp.connections.active = 0.0
metric hikaricp.connections.idle = 2.0
metric hikaricp.connections.pending = 0.0  threads waiting right now
metric hikaricp.connections.max = 2.0
metric hikaricp.connections.timeout = 1.0  counter: borrows that failed with "not available"
metric hikaricp.connections.acquire count=4 max(ms)=1001     time spent inside getConnection()
metric hikaricp.connections.usage count=3 max(ms)>2000=true  time between borrow and close()
```
(Also `hikaricp.connections.creation` and `.min`. Every metric has the tag `pool=<poolName>`.)

**Notes on the real numbers:**
- **acquire count = 4**: 2 quick borrows, 1 that timed out (about 1001 ms), and the waiter. The timed-out borrow is recorded in acquire too.
- **usage count = 3**: the timed-out borrow never got a connection, so it has no usage.

**How to read them in an incident:**
| You see | It means |
|---|---|
| `pending > 0` for a long time, `active = max` | the pool is saturated: either connections are held too long or there are too few |
| `usage` p99 high | slow queries **or** code holding a connection while doing something else (HTTP calls inside `@Transactional`) |
| `acquire` p99 high but `usage` fine | not enough connections for the traffic, or slow connection creation |
| `timeout` counter rising | users are getting errors right now |
| `creation` high / frequent | connections are being killed and re-created (maxLifetime, firewall, DB restarts) |

In Spring Boot: `/actuator/metrics/hikaricp.connections.pending?tag=pool:HikariPool-1`. Set `spring.datasource.hikari.pool-name` so the tag is meaningful (from memory, not run on the box).

---

## 7. Leak detection

**One line:** `leakDetectionThreshold=2000` → if a connection stays borrowed longer than 2 s, Hikari logs a WARN with the **stack trace of the borrow**, so you see who forgot to close it.

**Real output** (held for about 2.7 s):
```
[mack-pool:housekeeper] WARN com.zaxxer.hikari.pool.ProxyLeakTask - Connection leak detection triggered for org.postgresql.jdbc.PgConnection@55ca8de8 on thread main, stack trace follows
java.lang.Exception: Apparent connection leak detected
    at Demo.main(...)       ← the line that called getConnection()
```
**How it works:** at borrow, Hikari schedules a `ProxyLeakTask` for `threshold` ms. `close()` cancels it. If the connection is returned later, Hikari logs "Previously reported leaked connection ... was returned to the pool (unleaked)".

**Gotcha:** this is a *detector*, not a fixer. The connection is **not** taken back. A slow but legitimate batch triggers it too, so choose a threshold larger than your longest normal hold. The minimum allowed value is 2000 ms; smaller non-zero values are disabled with a warning (from memory, not run on the box).

---

## 8. Spring Boot 3.x configuration (from memory, not run on the box)

```yaml
spring:
  datasource:
    url: jdbc:postgresql://db:5432/mack?reWriteBatchedInserts=true&socketTimeout=60&connectTimeout=5
    username: mack
    password: ${DB_PASSWORD}
    hikari:
      pool-name: mack-pool
      maximum-pool-size: 10
      minimum-idle: 10
      connection-timeout: 3000      # fail fast instead of 30 s threads piling up
      max-lifetime: 1500000         # 25 min, below any 30 min network idle cut
      keepalive-time: 120000
      leak-detection-threshold: 20000
      data-source-properties:
        ApplicationName: mack-api   # shows up in pg_stat_activity.application_name
```
- Boot picks Hikari automatically when it is on the classpath (`spring-boot-starter-jdbc` / `-data-jpa`).
- `spring.datasource.hikari.*` binds onto `HikariDataSource` through `@ConfigurationProperties`. That is R09's relaxed binding, so `connection-timeout` = `connectionTimeout`.
- For a statement timeout per transaction: `@Transactional(timeout = 5)` → Spring calls `setQueryTimeout` with the **remaining** transaction time on each statement.
- A server-side default per role: `ALTER ROLE mack SET statement_timeout = '30s';`.

---

## 9. Incident playbook — "Connection is not available, request timed out after 30000ms"

**One line:** the pool is fine. Your threads are holding connections too long or there are too many of them. Find **who holds** connections, not who waits.

**Analogy:** the taxi stand is empty because passengers are keeping taxis for shopping trips, not because the stand is broken.

**Read the message itself:** `(total=10, active=10, idle=0, waiting=37)`.
- `active == total == max` → saturated (normal case).
- `total < max` → Hikari *cannot create* connections. Look for the creation error earlier in the log: DB down, wrong password, `too many clients`.

**Steps:**
1. **Metrics:** `pending`, `active`, and `usage` p99 over time. When did `usage` jump?
2. **DB side** (PostgreSQL):
   ```sql
   SELECT pid, application_name, state, now()-xact_start AS xact_age, now()-query_start AS q_age, wait_event_type, wait_event, left(query,80)
   FROM pg_stat_activity WHERE datname = current_database() ORDER BY xact_start;
   ```
   - `idle in transaction` with a big `xact_age` → code holding a transaction open while doing something else.
   - `active` + `wait_event_type = Lock` → blocked on a lock (find the blocker with `pg_blocking_pids(pid)`).
   - Many `active` with long `q_age` → slow queries (check `pg_stat_statements`, R05).
3. **App side:** take a thread dump (`jcmd <pid> Thread.print`). Threads waiting inside `ConcurrentBag.borrow → SynchronousQueue.poll` are the waiters. Look at what the *other* threads (holding connections) are doing: HTTP calls, `Thread.sleep`, a locked `synchronized`, a socket read on the DB.
4. **Turn on `leakDetectionThreshold`** temporarily to get the borrow stack traces.
5. **Fixes** (in order of how often they are right):
   - Move remote calls and file I/O out of `@Transactional`.
   - Fix the slow query or index.
   - Fix the leak (a missing `close()`, a `ResultSet` stream not closed).
   - Avoid needing 2 connections per request.
   - Lower `connectionTimeout` so failures are fast and visible.
   - Only then raise the pool size, and check the DB's `max_connections` first.

**Scenario: "It happens every night at 2 AM after a quiet evening, then fixes itself."** Idle connections were cut by a firewall. Every borrow validates a dead connection; validation itself can hang until `validationTimeout` (5 s) per dead connection. Fix: `keepaliveTime` and `maxLifetime` below the firewall idle time.

---

## 10. Gotchas (quick list)

1. `setQueryTimeout` is in **seconds**; `statement_timeout` is in **ms** by default; pgjdbc `socketTimeout` is in **seconds**; Hikari's settings are in **ms**.
2. `socketTimeout` closes the connection, and the server may keep running the query.
3. `setFetchSize` is ignored with auto-commit on (real OOM shown above).
4. `{call}` escape syntax is for functions in pgjdbc; use native `CALL` for procedures.
5. Hikari `close()` = return. Never cache a `Connection` in a field.
6. A connection broken while in use is **your** problem; validation only happens at borrow, and only if idle > 500 ms.
7. `maxLifetime` longer than the network/DB idle kill → "Failed to validate connection ... consider using a shorter maxLifetime value" WARNs.
8. A pool of 100 is not "safer". It moves the queue into the database.
9. Two connections per request plus a small pool → a pool deadlock until `connectionTimeout`.
10. A `57014` cancel inside a transaction aborts the transaction; you must roll back.

---

## 11. Interview questions and answers

**Q1. What does `close()` do on a pooled connection?** It returns the `PoolEntry` to the `ConcurrentBag`. Hikari rolls back uncommitted work if auto-commit was off (from memory, not run on the box), resets the "dirty" properties (auto-commit, isolation, read-only, catalog, schema, network timeout), closes the statements you left open, and then either hands the connection to a waiter or marks it NOT_IN_USE. The socket stays open.

**Q2. Why is HikariCP fast?** Several reasons:
- The lock-free `ConcurrentBag`: thread-local reuse, CAS on an int state, and a `SynchronousQueue` hand-off.
- `FastList` instead of `ArrayList` for tracking statements (no range check, removal scans from the end).
- Bytecode-generated proxies (Javassist at build time).
- Small, simple code paths.

**Q3. `connectionTimeout` vs `socketTimeout` vs `setQueryTimeout`?**
- `connectionTimeout`: how long to wait to *borrow* from the pool (Hikari).
- `setQueryTimeout`: the client asks the server to cancel a statement (57014, the connection is kept).
- `socketTimeout`: the driver gives up reading from the socket (08006, the connection is closed).
- Also `statement_timeout`: the server cancels on its own (57014, the connection is kept).

**Q4. How do you choose pool size?** Start from (cores × 2) + spindles on the **DB** server. Measure `pending` and `acquire` under load. Remember instances × pool ≤ `max_connections`. Prefer smaller pools plus fixing hold times.

**Q5. What is `maxLifetime` and why should it be shorter than the DB's timeouts?** It retires each connection after that age (with random variance). If something on the network kills connections at time X and maxLifetime > X, you get dead connections in the pool, so validation failures and latency.

**Q6. How does leak detection work?** A timer is scheduled per borrow and cancelled on `close()`. If it fires, it logs a WARN with the borrow's stack trace. It doesn't reclaim the connection.

**Q7. Calling a PostgreSQL procedure with an OUT value from JDBC?** `prepareCall("CALL p(?, ?, ?)")`, set the IN values, `setNull` + `registerOutParameter` for the INOUT, `execute()`, `getXxx(3)`.

**Q8. Why does my 2 M row export OOM with JDBC?** pgjdbc buffers the whole result unless auto-commit is off and fetchSize > 0. Or use `COPY ... TO STDOUT` through `CopyManager`.

**Q9. Batch inserts are slow on PostgreSQL even with `addBatch`. Why?** Each statement is still sent separately. Add `reWriteBatchedInserts=true` (real: 72 → 27 ms for 20 k rows), batch 500–1000 rows, and use auto-commit off. For bulk loads use `COPY`.

**Q10. Pool exhausted but DB CPU is idle. What is happening?** Connections are being held while not running SQL: `idle in transaction` in `pg_stat_activity`. Typical cause: an HTTP call or a long computation inside `@Transactional`.

---

## 12. Scenario questions

1. **The API p99 jumps to exactly 30 s during peak, with errors "request timed out after 30000ms (total=10, active=10, idle=0, waiting=120)".** Saturated pool. Check `usage` p99 and look for `idle in transaction`. Short term: lower `connectionTimeout` to about 3 s so threads fail fast instead of piling up, and add a bulkhead. Real fix: shorten hold time.
2. **After a DB failover, the app errors for 10 minutes.** The pool still has connections to the old primary (or DNS was cached). The JVM caches DNS (`networkaddress.cache.ttl`). Each borrow validates (fails, retries); in-use connections throw `08006`. Use a short `maxLifetime`, a JVM DNS TTL of about 30 s, and the `targetServerType=primary` URL option with several hosts (pgjdbc multi-host; from memory, not run on the box).
3. **A nightly report times out at 60 s with 08006, and DBAs see the query still running for 5 more minutes.** `socketTimeout=60` fired, so the server kept working. Use `statement_timeout` (server cancels and frees locks) or `setQueryTimeout`, and keep `socketTimeout` as a larger safety net.
4. **A `REQUIRES_NEW` audit log inside every request hangs under load with a pool of 10 and 10+ concurrent requests.** The pool deadlock from 5.6. Make the audit asynchronous or use the same transaction, or size the pool ≥ threads + 1, or use a separate pool for audit.
5. **"Failed to validate connection ... consider using a shorter maxLifetime" every morning.** An idle firewall cut overnight. Set `keepaliveTime` < cut, `maxLifetime` < cut.

---

## 13. Revision summary

- JDBC: Connection → Statement/PreparedStatement/CallableStatement → ResultSet. Close all with try-with-resources.
- `CallableStatement`: `registerOutParameter` + `getXxx(i)`. pgjdbc `{call}` = functions; native `CALL` for procedures (INOUT).
- Timeouts: `setQueryTimeout` (s, 57014 user request, connection kept), `statement_timeout` (ms, 57014 statement timeout, connection kept), `socketTimeout` (s, 08006, connection closed). The smallest one fires.
- `reWriteBatchedInserts=true` for batches; `setFetchSize` only with auto-commit off.
- Hikari `ConcurrentBag`: thread-local list → shared CopyOnWriteArrayList scan with CAS → wait on a SynchronousQueue hand-off until `connectionTimeout`. Return: hand off to a waiter, else NOT_IN_USE.
- Housekeeper: idle retirement and fill. Per connection: `maxLifetime` with variance. Validation at borrow if idle > 500 ms.
- Metrics: `active`, `idle`, `pending`, `timeout`, `acquire`, `usage`, `creation`.
- Leak detection logs the borrow stack trace; it does not fix the leak.
- "Connection is not available": find who **holds** connections (`pg_stat_activity`, thread dump, `usage` metric), not who waits. Raise the pool size last.

Practice: [day-R07-practice.md](day-R07-practice.md).
