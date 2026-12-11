# Backend Day 28: Database migrations and zero-downtime schema changes (Flyway versioned and repeatable migrations, the schema history table and checksums, version ordering, validate and out-of-order, Spring Boot integration, expand/contract for renames and NOT NULL columns, batched keyset backfills, lock queues and lock_timeout, CREATE INDEX CONCURRENTLY, rolling deploys and rollbacks)

**Goal:**
- Change a production database schema **while the app keeps serving traffic**, with old and new versions of the app running at the same time during a rolling deploy.
- Know what Flyway does on startup (find migrations, order them, compare checksums, apply the pending ones, record them) and why editing an applied migration fails the next deploy.
- Plan dangerous changes (rename, NOT NULL, type change, big backfill, new index) as small safe steps: **expand, migrate data, contract**.

**How this was verified, honestly:**
- **Flyway, Spring Boot and a database server are not used on this machine; nothing was installed or downloaded.** SQL and config are marked `-- not run` / `# not run`. Flyway's behaviour (file naming, CRC32 checksums, `flyway_schema_history`, `validateOnMigrate`, `outOfOrder`, repeatable migrations) and PostgreSQL lock behaviour are described as I know them from their docs, not re-read online today; details vary by version and database.
- What *was* run with JDK 21 (21.0.13) on 5 Dec 2026, with real outputs pasted: a mini migration tool that parses names, orders versions numerically, checksums files with `java.util.zip.CRC32`, validates and applies; a compatibility table of three app versions against each expand/contract step; a real fair read-write lock showing how an `ALTER` waiting behind a long query blocks every query after it, with and without a lock timeout; and backfill batch arithmetic.
- Builds on [Day 4](day-04-transactions-and-isolation.md) (locks, isolation), [Day 14](day-14-jpa-and-transactions.md) (never `ddl-auto=update` in production) and [Day 21](day-21-docker-deploy.md) (rolling deploys).

---

## 1. Simple explanation
> **In one line:** a migration is a numbered, never-edited script that changes the schema; "zero downtime" means every step works with the app version before it and after it.
>
> **Picture:** renovating a restaurant while it stays open: you build the new counter next to the old one, move the staff over, and only then remove the old counter.

- The database schema lives in **version control** as an ordered list of scripts: `V1__create_users.sql`, `V2__add_email.sql`, ...
- On startup (or in a deploy job) the tool runs the scripts the database hasn't seen yet, in order, and writes each one into a **history table**.
- During a rolling deploy, **old pods and new pods run together** for minutes. A schema change that breaks the old pods (a rename, a new NOT NULL column) causes errors until the rollout ends; and a rollback is then impossible.
- So big changes are split: **expand** (add things, nothing breaks), **migrate** (copy data, switch reads), **contract** (remove the old things, once nothing uses them).

## 2. Key definitions
> **In one line:** the words used in every migration discussion.
>
> **Picture:** labels on the renovation plan.

| Term | Meaning |
|---|---|
| Migration | A script that changes schema or data, applied once. |
| Versioned migration | `V<version>__<description>.sql`; runs once, in version order. |
| Repeatable migration | `R__<description>.sql`; runs again whenever its content changes (views, functions). |
| Schema history table | `flyway_schema_history`: one row per applied migration with version, checksum, time, success. |
| Checksum | A CRC32 of the script; a change after it ran fails validation. |
| Validate | Compare files with the history before migrating: changed, missing or unexpected scripts are errors. |
| Out of order | Applying a lower version that arrived after a higher one already ran. |
| Baseline | Telling the tool "everything up to version X already exists" for an existing database. |
| Expand / contract | Add new structure first, remove old structure last, with data moves in between. |
| Backfill | Filling a new column for existing rows. |
| Keyset batch | A batch selected by `id > last AND id <= last + n`, not by `OFFSET`. |
| Lock queue | Waiting lock requests in arrival order; a waiting exclusive lock blocks later requests too (PostgreSQL). |
| `lock_timeout` | How long a statement may wait for a lock before failing. |
| `CREATE INDEX CONCURRENTLY` | Builds an index without blocking writes (PostgreSQL), slower, can't run in a transaction. |
| Rolling deploy | Replacing pods a few at a time, so old and new versions overlap. |

## 3. Flyway: what happens on startup
> **In one line:** find files, sort them by version, validate against the history table, apply the pending ones inside transactions, record each.
>
> **Picture:** a checklist taped to the kitchen door: each task done is ticked with the date, and nobody may rewrite a ticked task.

```yaml
# not run: application.yml (Spring Boot with spring-boot-starter-flyway on Boot 4, as I know it)
spring:
  flyway:
    locations: classpath:db/migration      # src/main/resources/db/migration/V1__create_users.sql ...
    validate-on-migrate: true              # the default: refuse to run if history and files disagree
    out-of-order: false                    # the default
    baseline-on-migrate: false             # set true only once, for an existing database
  jpa:
    hibernate:
      ddl-auto: validate                   # Hibernate checks the schema matches the entities; never 'update'
```

The real Flyway is a library with many options; the program below is a **mini version of its core rules**, so the behaviour is visible:

```java
import java.nio.charset.StandardCharsets;                                       // getBytes
import java.util.*;                                                             // TreeMap, ArrayList
import java.util.zip.CRC32;                                                     // the checksum Flyway uses, as I know it
import java.util.regex.*;                                                       // Pattern

public class MiniFlyway {                                                       // the core of a versioned migration tool, without a database
    record Mig(String type, String version, String desc, String file, long checksum) {}
    record Applied(int rank, String version, String desc, long checksum, boolean ok) {}
    static final Pattern NAME = Pattern.compile("(V|R)(?:(\\d+(?:[._]\\d+)*))?__(.+)\\.sql");
    static long crc(String s) { CRC32 c = new CRC32(); for (String line : s.split("\n")) c.update(line.strip().getBytes(StandardCharsets.UTF_8)); return c.getValue(); } // line endings and edge spaces ignored
    static int cmpVersion(String a, String b) {                                 // 1.10 > 1.9: compare number by number, not as text
        String[] x = a.split("[._]"), y = b.split("[._]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) { long p = i < x.length ? Long.parseLong(x[i]) : 0, q = i < y.length ? Long.parseLong(y[i]) : 0; if (p != q) return Long.compare(p, q); }
        return 0;
    }
    static List<Mig> scan(Map<String, String> files) {
        List<Mig> out = new ArrayList<>();
        for (var e : files.entrySet()) {
            Matcher m = NAME.matcher(e.getKey());
            if (!m.matches() || (m.group(1).equals("V") && m.group(2) == null)) { System.out.println("  ignored (bad name): " + e.getKey()); continue; }
            out.add(new Mig(m.group(1), m.group(2), m.group(3).replace('_', ' '), e.getKey(), crc(e.getValue())));
        }
        out.sort((p, q) -> p.type().equals(q.type()) ? (p.type().equals("V") ? cmpVersion(p.version(), q.version()) : p.desc().compareTo(q.desc())) : p.type().equals("V") ? -1 : 1);
        return out;
    }
    static List<Applied> history = new ArrayList<>();
    static void migrate(Map<String, String> files, boolean outOfOrder) {
        List<Mig> all = scan(files); Map<String, Applied> done = new HashMap<>(); String maxApplied = "0";
        for (Applied a : history) if (a.version() != null) { done.put(a.version(), a); if (cmpVersion(a.version(), maxApplied) > 0) maxApplied = a.version(); }
        for (Mig m : all) if (m.type().equals("V") && done.containsKey(m.version()) && done.get(m.version()).checksum() != m.checksum()) { // validate first, change nothing on error
            System.out.println("  VALIDATE FAILED: " + m.file() + " was changed after it ran (checksum " + done.get(m.version()).checksum() + " -> " + m.checksum() + ")"); return; }
        Set<String> onDisk = new HashSet<>(); for (Mig m : all) if (m.version() != null) onDisk.add(m.version());
        for (Applied a : history) if (a.version() != null && !onDisk.contains(a.version())) System.out.println("  warning: V" + a.version() + " ran but its file is missing");
        for (Mig m : all) {
            if (m.type().equals("V")) {
                if (done.containsKey(m.version())) continue;
                if (cmpVersion(m.version(), maxApplied) < 0 && !outOfOrder) { System.out.println("  VALIDATE FAILED: V" + m.version() + " is older than applied V" + maxApplied + " (set outOfOrder to run it)"); return; }
                apply(m.version(), m.desc(), m.checksum());
            } else {                                                            // repeatable: run again whenever its checksum changes
                Applied last = null; for (Applied a : history) if (a.version() == null && a.desc().equals(m.desc())) last = a;
                if (last == null || last.checksum() != m.checksum()) apply(null, m.desc(), m.checksum());
            }
        }
    }
    static void apply(String v, String d, long ck) { history.add(new Applied(history.size() + 1, v, d, ck, true)); System.out.println("  applied " + (v == null ? "R" : "V" + v) + " " + d); }
    public static void main(String[] a) {
        Map<String, String> files = new TreeMap<>(Map.of(
            "V1__create_users.sql", "CREATE TABLE users(id BIGINT PRIMARY KEY, name TEXT);",
            "V1.9__add_email.sql", "ALTER TABLE users ADD COLUMN email TEXT;",
            "V1.10__index_email.sql", "CREATE INDEX CONCURRENTLY users_email ON users(email);",
            "R__users_view.sql", "CREATE OR REPLACE VIEW active_users AS SELECT * FROM users;",
            "v2-add-phone.sql", "ALTER TABLE users ADD COLUMN phone TEXT;"));
        System.out.println("run 1 (empty database):"); migrate(files, false);
        System.out.println("run 2 (nothing changed):"); migrate(files, false);
        files.put("R__users_view.sql", "CREATE OR REPLACE VIEW active_users AS SELECT id, name FROM users;");
        System.out.println("run 3 (the view changed):"); migrate(files, false);
        files.put("V1.9__add_email.sql", "ALTER TABLE users ADD COLUMN email VARCHAR(320);");
        System.out.println("run 4 (someone edited V1.9 after it ran):"); migrate(files, false);
        files.put("V1.9__add_email.sql", "ALTER TABLE users ADD COLUMN email TEXT;");
        files.put("V1.5__add_status.sql", "ALTER TABLE users ADD COLUMN status TEXT;");  // merged late from another branch
        System.out.println("run 5 (a lower version arrived late):"); migrate(files, false);
        System.out.println("run 6 (same, outOfOrder = true):"); migrate(files, true);
        System.out.println("history: "); history.forEach(h -> System.out.println("  " + h.rank() + " " + (h.version() == null ? "R" : "V" + h.version()) + " " + h.desc() + " checksum=" + h.checksum()));
        System.out.println("text order of 1.10 and 1.9: " + ("1.10".compareTo("1.9") < 0 ? "1.10 first (wrong)" : "1.9 first") + "; numeric order: " + (cmpVersion("1.10", "1.9") > 0 ? "1.9 first (right)" : "?"));
    }
}
```

Real output (JDK 21):

```text
run 1 (empty database):
  ignored (bad name): v2-add-phone.sql
  applied V1 create users
  applied V1.9 add email
  applied V1.10 index email
  applied R users view
run 2 (nothing changed):
  ignored (bad name): v2-add-phone.sql
run 3 (the view changed):
  ignored (bad name): v2-add-phone.sql
  applied R users view
run 4 (someone edited V1.9 after it ran):
  ignored (bad name): v2-add-phone.sql
  VALIDATE FAILED: V1.9__add_email.sql was changed after it ran (checksum 273465196 -> 1989109733)
run 5 (a lower version arrived late):
  ignored (bad name): v2-add-phone.sql
  VALIDATE FAILED: V1.5 is older than applied V1.10 (set outOfOrder to run it)
run 6 (same, outOfOrder = true):
  ignored (bad name): v2-add-phone.sql
  applied V1.5 add status
history: 
  1 V1 create users checksum=2388684143
  2 V1.9 add email checksum=273465196
  3 V1.10 index email checksum=666118441
  4 R users view checksum=1408936907
  5 R users view checksum=3406663885
  6 V1.5 add status checksum=3120191888
text order of 1.10 and 1.9: 1.10 first (wrong); numeric order: 1.9 first (right)
```

What it shows:
- A file with a bad name (`v2-add-phone.sql`) is **ignored silently** in this mini tool (real Flyway can be configured to fail on it, as I know it). Check names in code review or CI.
- **Versions sort as numbers part by part:** 1.9 runs before 1.10. Dry run of `cmpVersion("1.10", "1.9")`: split into [1, 10] and [1, 9]; first parts 1 = 1; second parts 10 > 9, so 1.10 is later. As text, "1.10" < "1.9" because the character `1` is smaller than `9`.
- **Repeatable** `R__users_view.sql` ran again when its text changed (run 3); unchanged repeatables are skipped.
- **Editing an applied migration** (run 4) fails validation and applies nothing: the database already has the old version of that change. Fix with a **new** migration; `flyway repair` (realigning checksums) is for real accidents only.
- **A lower version that arrives late** (V1.5 merged after V1.10 ran, run 5) is refused unless `outOfOrder` is on (run 6). Teams with many branches either enable it or use timestamps as versions (`V20261205_2351__...`).
- The checksum ignores line endings and edge spaces in this mini version, so a Windows checkout doesn't change it.

## 4. Who runs migrations, and when
> **In one line:** run them once per deploy, before the new code needs them, with a lock so two pods don't race.
>
> **Picture:** one manager unlocks the kitchen before the shift; the cooks don't all try at once.

| Option | Good | Bad |
|---|---|---|
| App startup (Spring Boot default) | simple; schema always matches the code | slow migrations delay startup and readiness probes; every pod tries (Flyway takes a database lock, so one runs and the others wait) |
| A separate job before the rollout (Kubernetes Job, CI step) | clear logs, can run long, one runner | the job must finish before pods start; needs its own credentials |

Rule: the **migration user** may change the schema; the **app user** may only read and write data.

## 5. Expand / contract: a column rename without downtime
> **In one line:** never rename or drop in one step; add the new column, write both, backfill, switch reads, stop writing the old one, then drop it, each in a separate release.
>
> **Picture:** building the new counter next to the old one before removing the old one.

Three app versions: **v1** uses `name`; **v2** writes both `name` and `full_name` and reads `full_name` (falling back to `name` with `COALESCE` while the backfill runs); **v3** uses only `full_name`. The table shows which app versions survive each schema state:

```java
import java.util.*;                                                             // LinkedHashMap, Set

public class ExpandContract {                                                   // renaming users.name to full_name while old and new pods both run
    record App(String name, Set<String> reads, Set<String> writes, Set<String> insertsWithout) {} // insertsWithout: columns its INSERTs leave out
    static String works(App app, Set<String> cols, Set<String> notNullNoDefault) {
        for (String c : app.reads()) if (!cols.contains(c)) return "FAIL (reads missing " + c + ")";
        for (String c : app.writes()) if (!cols.contains(c)) return "FAIL (writes missing " + c + ")";
        for (String c : app.insertsWithout()) if (cols.contains(c) && notNullNoDefault.contains(c)) return "FAIL (insert misses NOT NULL " + c + ")";
        return "ok";
    }
    public static void main(String[] a) {
        App v1 = new App("v1", Set.of("name"), Set.of("name"), Set.of("full_name"));
        App v2 = new App("v2", Set.of("full_name"), Set.of("name", "full_name"), Set.of());   // writes both, reads the new one (after the backfill)
        App v3 = new App("v3", Set.of("full_name"), Set.of("full_name"), Set.of("name"));
        Map<String, Object[]> steps = new LinkedHashMap<>();
        steps.put("0. start",                         new Object[]{Set.of("id", "name"), Set.of("name")});
        steps.put("BAD: RENAME name TO full_name",    new Object[]{Set.of("id", "full_name"), Set.of("full_name")});
        steps.put("BAD: ADD full_name NOT NULL",      new Object[]{Set.of("id", "name", "full_name"), Set.of("name", "full_name")});
        steps.put("1. expand: ADD full_name (null)",  new Object[]{Set.of("id", "name", "full_name"), Set.of("name")});
        steps.put("2. backfill; name made nullable",  new Object[]{Set.of("id", "name", "full_name"), Set.of()});
        steps.put("3. (v1 gone) full_name NOT NULL",  new Object[]{Set.of("id", "name", "full_name"), Set.of("full_name")});
        steps.put("4. (v2 gone) contract: DROP name", new Object[]{Set.of("id", "full_name"), Set.of("full_name")});
        System.out.printf("%-34s %-42s %-36s %s%n", "schema step", "v1 (old pods)", "v2 (writes both)", "v3 (new only)");
        for (var e : steps.entrySet()) {
            @SuppressWarnings("unchecked") Set<String> cols = (Set<String>) e.getValue()[0]; @SuppressWarnings("unchecked") Set<String> nn = (Set<String>) e.getValue()[1];
            System.out.printf("%-34s %-42s %-36s %s%n", e.getKey(), works(v1, cols, nn), works(v2, cols, nn), works(v3, cols, nn));
        }
    }
}
```

Real output (JDK 21):

```text
schema step                        v1 (old pods)                              v2 (writes both)                     v3 (new only)
0. start                           ok                                         FAIL (reads missing full_name)       FAIL (reads missing full_name)
BAD: RENAME name TO full_name      FAIL (reads missing name)                  FAIL (writes missing name)           ok
BAD: ADD full_name NOT NULL        FAIL (insert misses NOT NULL full_name)    ok                                   FAIL (insert misses NOT NULL name)
1. expand: ADD full_name (null)    ok                                         ok                                   FAIL (insert misses NOT NULL name)
2. backfill; name made nullable    ok                                         ok                                   ok
3. (v1 gone) full_name NOT NULL    FAIL (insert misses NOT NULL full_name)    ok                                   ok
4. (v2 gone) contract: DROP name   FAIL (reads missing name)                  FAIL (writes missing name)           ok
```

What it shows:
- **One-step rename:** v1 pods break the moment it runs, during the whole rollout, and you can't roll back to v1.
- **Adding a NOT NULL column without a default** breaks every insert of the old version.
- **The safe path** keeps at least two neighbouring versions working at every step: `ADD full_name` (nullable) → deploy v2 → backfill → make `name` nullable → deploy v3 → when no v1 is left, `full_name NOT NULL` → when no v2 is left, `DROP name`.
- Each arrow is a separate deploy, sometimes days apart. Write the plan in the ticket.

```sql
-- not run: PostgreSQL, one migration per release
-- V10__add_full_name.sql            (release 1: expand)
ALTER TABLE users ADD COLUMN full_name TEXT;            -- nullable, no default: instant in PostgreSQL
-- V11__users_name_nullable.sql      (release 2, after the backfill job)
ALTER TABLE users ALTER COLUMN name DROP NOT NULL;
-- V12__full_name_not_null.sql       (release 3, no v1 pods left)
ALTER TABLE users ADD CONSTRAINT full_name_nn CHECK (full_name IS NOT NULL) NOT VALID;  -- quick: checks only new rows
ALTER TABLE users VALIDATE CONSTRAINT full_name_nn;                                     -- scans, but lets writes continue
-- V13__drop_name.sql                (release 4: contract)
ALTER TABLE users DROP COLUMN name;
```

## 6. Backfills in batches
> **In one line:** update millions of rows in small keyset batches with pauses, never in one statement.
>
> **Picture:** moving a library's books shelf by shelf, letting readers through between shelves.

```java
public class Backfill {                                                         // one huge UPDATE vs keyset batches: how long are other writers blocked?
    public static void main(String[] a) {
        long rows = 10_000_000, usPerRow = 20;                                  // 20 µs per row updated (as an assumption)
        System.out.printf("one UPDATE of %,d rows: holds row locks for %.0f s; a user editing their profile waits up to that long, and the replica lags by about as much%n", rows, rows * usPerRow / 1e6);
        for (long batch : new long[]{100_000, 10_000, 1_000}) {
            long batches = (rows + batch - 1) / batch; double lockS = batch * usPerRow / 1e6, pauseS = 0.05;
            double total = batches * (lockS + pauseS);
            System.out.printf("batches of %,7d: %,6d transactions, each holds locks %.2f s; with a 50 ms pause total %.0f min%n", batch, batches, lockS, total / 60);
        }
        System.out.println("keyset loop (not OFFSET): UPDATE users SET full_name = name WHERE id > :last AND id <= :last + :batch AND full_name IS NULL");
    }
}
```

Real output (JDK 21):

```text
one UPDATE of 10,000,000 rows: holds row locks for 200 s; a user editing their profile waits up to that long, and the replica lags by about as much
batches of 100,000:    100 transactions, each holds locks 2.00 s; with a 50 ms pause total 3 min
batches of  10,000:  1,000 transactions, each holds locks 0.20 s; with a 50 ms pause total 4 min
batches of   1,000: 10,000 transactions, each holds locks 0.02 s; with a 50 ms pause total 12 min
keyset loop (not OFFSET): UPDATE users SET full_name = name WHERE id > :last AND id <= :last + :batch AND full_name IS NULL
```

What it shows:
- One 10-million-row `UPDATE` holds row locks for minutes: users editing their own rows wait, the transaction log grows, and replicas fall behind by about the same time.
- Batches of ~10,000 hold locks for a fraction of a second each; the pause gives replicas and other writers room. Smaller batches are gentler but slower overall: pick a size from measurement.
- **Keyset, not `OFFSET`:** `OFFSET 5,000,000` scans 5 million rows to skip them; `id > :last` uses the index. `AND full_name IS NULL` makes the job **restartable** (rows already done are skipped).
- Run backfills as a job (not inside a migration that holds one transaction open for an hour).

## 7. Locks: why an ALTER can stop all traffic
> **In one line:** an `ALTER TABLE` needs an exclusive lock for an instant, but while it waits behind a long query, every new query on that table waits behind it.
>
> **Picture:** a lorry waiting to cross a narrow bridge blocks every car behind it, even cars that could have passed the cyclist on the bridge.

Real run with Java's fair `ReentrantReadWriteLock` standing in for the table lock: a 2-second report query holds a shared lock, the ALTER asks for the exclusive lock, and 200 normal 1 ms queries arrive meanwhile:

```java
import java.util.concurrent.*;                                                  // Executors, CountDownLatch
import java.util.concurrent.atomic.*;                                           // AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class LockQueue {                                                        // why ALTER TABLE behind a long query stops all traffic (a fair lock queue, like PostgreSQL's)
    public static void main(String[] a) throws Exception {
        for (long timeoutMs : new long[]{-1, 300}) {
            ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);     // fair: a waiting writer blocks readers that come after it
            AtomicLong worstWaitMs = new AtomicLong(), served = new AtomicLong(); long t0 = System.nanoTime();
            ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor();
            ex.submit(() -> { lock.readLock().lock(); try { Thread.sleep(2_000); } finally { lock.readLock().unlock(); } return null; }); // a 2 s report query
            Thread.sleep(100);
            Future<String> alter = ex.submit(() -> {                            // the migration needs the exclusive lock for a moment
                if (timeoutMs < 0) { lock.writeLock().lock(); }
                else if (!lock.writeLock().tryLock(timeoutMs, TimeUnit.MILLISECONDS)) return "ALTER gave up after " + timeoutMs + " ms (lock_timeout); retry later";
                try { Thread.sleep(50); return "ALTER done at " + (System.nanoTime() - t0) / 1_000_000 + " ms"; } finally { lock.writeLock().unlock(); }
            });
            Thread.sleep(50);
            CountDownLatch done = new CountDownLatch(200);
            for (int i = 0; i < 200; i++) {                                     // normal 1 ms queries keep arriving, 200 over ~1 s
                ex.submit(() -> { long s = System.nanoTime(); lock.readLock().lock(); try { served.incrementAndGet(); } finally { lock.readLock().unlock(); }
                    worstWaitMs.accumulateAndGet((System.nanoTime() - s) / 1_000_000, Math::max); done.countDown(); return null; });
                Thread.sleep(5);
            }
            done.await(); String r = alter.get(); ex.shutdown(); ex.awaitTermination(5, TimeUnit.SECONDS);
            System.out.printf("%-26s %s; worst wait of a 1 ms query: %,d ms%n", timeoutMs < 0 ? "no lock_timeout:" : "lock_timeout = " + timeoutMs + " ms:", r, worstWaitMs.get());
        }
    }
}
```

Real output (JDK 21):

```text
no lock_timeout:           ALTER done at 2063 ms; worst wait of a 1 ms query: 1,903 ms
lock_timeout = 300 ms:     ALTER gave up after 300 ms (lock_timeout); retry later; worst wait of a 1 ms query: 250 ms
```

What it shows:
- Without a timeout, normal queries waited **almost 2 seconds**: the ALTER itself takes 50 ms, but it waited for the report, and everyone queued behind it. On a busy table that's an outage (and connection pools fill up, Day 26).
- With a lock timeout of 300 ms the ALTER **gives up**, traffic resumes, and the migration is retried later.

```sql
-- not run: PostgreSQL, at the top of risky migrations
SET lock_timeout = '2s';               -- give up instead of blocking everyone
SET statement_timeout = '15min';
CREATE INDEX CONCURRENTLY idx_users_email ON users(email);  -- doesn't block writes; can't run inside a transaction
```

Flyway runs each migration in a transaction by default; a `CONCURRENTLY` statement must be in its own migration with transactions turned off for it (Flyway detects some of these cases or offers a per-script setting, as I know it). If a concurrent index build fails, it leaves an **invalid** index that must be dropped and rebuilt.

Which changes are risky (PostgreSQL, as I know it; check your version):

| Change | Risk |
|---|---|
| `ADD COLUMN` nullable, or with a constant default (PG 11+) | quick, metadata only |
| `ADD COLUMN ... NOT NULL` without default | fails if rows exist; breaks old inserts |
| `ALTER COLUMN TYPE` (most changes) | rewrites the table under an exclusive lock |
| `CREATE INDEX` (not concurrently) | blocks writes for the whole build |
| `ADD FOREIGN KEY` | scans; use `NOT VALID` then `VALIDATE CONSTRAINT` |
| `RENAME COLUMN` / `DROP COLUMN` | quick, but breaks running code that uses the old name |

## 8. Rollbacks
> **In one line:** with expand/contract, rolling back the **code** is always safe; rolling back the **schema** is rarely needed and often impossible.
>
> **Picture:** if the new counter has a problem, staff walk back to the old counter, which is still there.

- Each step keeps the previous app version working, so a bad release is fixed by redeploying the previous image; the schema stays.
- "Down" migrations (Flyway's undo is a paid feature, as I know it; Liquibase has rollbacks) can lose data written since (a dropped column's values are gone). Prefer **roll forward**: a new migration that fixes the problem.
- Destructive steps (contract) go last and only after a waiting period, so there is always a way back.

## 9. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `java.util.zip.CRC32.update(bytes)` | runs a table-driven CRC-32 (polynomial 0xEDB88320, reflected) over the bytes; `getValue()` returns the 32-bit result as a long | the bit loop `crc = (crc >>> 1) ^ (0xEDB88320 & -(crc & 1))` per bit, starting from `0xFFFFFFFF` and inverting at the end | O(bytes) |
| `Pattern.compile(...).matcher(s).matches()` | compiles the regex once into a node graph; `matches` must consume the whole string | a hand-written parser for `V<digits>(.<digits>)*__<desc>.sql` | O(length) for this pattern |
| `String.split("[._]")` | regex split on `.` or `_` | a loop with `indexOf` | O(length) |
| `ReentrantReadWriteLock(true)` | fair mode: a thread asking for the read lock queues if a writer is already waiting | a FIFO queue of waiters with shared/exclusive modes | O(1) per lock |
| `writeLock().tryLock(t, unit)` | waits at most t, then returns false | `lock_timeout` | - |
| `AtomicLong.accumulateAndGet(x, Math::max)` | a CAS loop: read, compute max, compare-and-set, retry | `synchronized { v = max(v, x) }` | O(1) expected |

## 10. Common mistakes
> **In one line:** the ways schema changes cause outages.
>
> **Picture:** the renovation accident log.

1. **Editing a migration that already ran.** Validation fails on every environment that ran it; write a new one.
2. **`ddl-auto=update` in production.** Unreviewed changes, never drops or renames safely.
3. **Renaming or dropping in the same release as the code change.** Old pods break during the rollout.
4. **NOT NULL without a default** on a table with rows or with old code inserting.
5. **One giant backfill transaction.** Locks, replica lag, a huge transaction log.
6. **No `lock_timeout`.** One long query plus an ALTER = every query blocked.
7. **`CREATE INDEX` without `CONCURRENTLY`** on a busy table.
8. **Versions as text** (1.10 before 1.9), or two branches both adding V7.
9. **Long migrations at app startup** that make readiness probes fail and pods restart mid-migration.
10. **Testing migrations only on an empty database.** Test on a production-sized copy: time and locks matter.

## 11. Every-corner checklist
> **In one line:** questions to ask before merging a migration.
>
> **Picture:** the inspector's clipboard.

- Does the **previous** app version still work after this migration? Does the **next** one work before it?
- Does it take an exclusive lock? For how long? Is `lock_timeout` set?
- How many rows does it touch? Is the data change batched, restartable and run as a job?
- Is a new index built concurrently, in its own non-transactional migration?
- Are new NOT NULL constraints added as `NOT VALID` then validated?
- Is the file name valid and the version unique across branches?
- What is the rollback plan (roll the code back; is the schema still compatible)?
- Was it timed on a production-sized copy?

## 12. Interview questions with answers
> **In one line:** short answers that show you've done this in production.
>
> **Picture:** the whiteboard round.

1. **How does Flyway know what to run?** It compares migration files with `flyway_schema_history` and runs the pending versions in numeric order, recording each with a checksum.
2. **Why did deploy fail with "checksum mismatch"?** Someone edited an applied migration. Revert the edit and add a new migration; `repair` only for genuine accidents.
3. **Versioned vs repeatable?** Versioned run once in order; repeatable run after them whenever their content changes (views, functions).
4. **How do you rename a column with zero downtime?** Expand/contract: add, dual-write, backfill, switch reads, stop old writes, drop: across several releases.
5. **How do you add a NOT NULL column?** Add nullable (or with a default), backfill, then add the constraint (`NOT VALID` + `VALIDATE`), after old code is gone.
6. **How do you backfill 100 million rows?** Keyset batches of a few thousand with pauses, idempotent (`WHERE new IS NULL`), as a job, watching replica lag.
7. **Why can a tiny ALTER cause an outage?** It waits for an exclusive lock behind a long transaction, and everything queues behind it; use `lock_timeout` and retry.
8. **How do you add an index on a busy table?** `CREATE INDEX CONCURRENTLY` (PostgreSQL) or online DDL (MySQL `ALGORITHM=INPLACE, LOCK=NONE`, as I know it).
9. **Where should migrations run?** At startup for small, fast ones (with Flyway's lock); as a separate job before rollout for slow ones.
10. **How do you roll back?** Roll the code back (expand/contract keeps the schema compatible); roll the schema forward with a fix.
11. **Two branches both created V7.** Conflict at merge; renumber one, or use timestamp versions; `outOfOrder` if a lower one must still run.
12. **How do you test migrations?** Run them in CI on a real database (Testcontainers) from empty and from a production-like snapshot, and time them.

## 13. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **During a rollout, old pods throw "column name does not exist".** The release renamed the column in one step. Roll forward by re-adding the old column (or a view), then do expand/contract properly.
2. **A 2-second migration caused a 3-minute outage.** The ALTER queued behind a nightly report query. Set `lock_timeout`, run migrations outside report hours, retry on timeout.
3. **Startup takes 10 minutes and Kubernetes keeps restarting the pod.** An index build in a startup migration. Move it to a job and build concurrently.
4. **The replica lagged 40 minutes and reads showed old data.** A one-statement backfill. Batch it with pauses and watch lag between batches.
5. **Production fails validation but staging passed.** A developer edited V23 after it ran on staging and re-ran staging from scratch. Revert V23 to the original and add V24.
6. **A concurrent index build failed at 80% and queries got slower.** An invalid index is left behind and still updated on writes. Drop it and rebuild.
7. **Two pods ran the same data migration twice.** It was in app code at startup, not in Flyway. Put it under the migration lock or make it idempotent.
8. **The team wants to change `amount` from INT to BIGINT on a 2-billion-row table.** A type change rewrites the table. Add `amount_big`, dual-write, backfill in batches, switch, drop: expand/contract again.

## 14. Practice tasks
> **In one line:** the 12-problem set is [day-28-practice-problems.md](day-28-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Parsing and ordering migration names, validating checksums, pending migrations with baseline and out-of-order, repeatable migrations, app/schema compatibility, keyset batch plans, a lock queue with `lock_timeout`, backfill time and replica lag, rollback to a tag, reconciling a dual write, a migration safety linter, and retrying a lock-timeout migration with backoff.

## 15. Quick revision
> **In one line:** migrations on one card.
>
> **Picture:** the sticky note on the monitor.

- Migrations are numbered, reviewed, never edited after they run; Flyway validates checksums and applies pending ones in numeric order.
- Every step must work with the app version before and after it: expand → migrate → contract, across releases.
- Backfill in keyset batches, idempotent, as a job; watch replica lag.
- Set `lock_timeout`; build indexes concurrently; add constraints `NOT VALID` then validate.
- Roll code back, roll schema forward.
