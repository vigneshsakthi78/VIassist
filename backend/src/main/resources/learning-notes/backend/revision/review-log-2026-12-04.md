# Backend Review Log: 4 Dec 2026

What was written, how it was verified, and what was fixed while building each backend note.

## Setup
> **In one line:** no database server or JDBC driver exists on this box, so SQL is verified with Python's built-in SQLite and every output in the notes is pasted from a real run.
>
> **Picture:** a flight simulator: not the real plane, but every switch behaves like it, and the differences are written on a card.

- **What's available:** JDK 21.0.13 (with the `java.sql` module), Python 3.13.5 with `sqlite3` (SQLite 3.46.1). `psql` 17 is installed but only the client: there's no PostgreSQL server. There's no `sqlite3` command-line tool, no H2, Derby, HSQLDB or sqlite-jdbc jar, and no Maven repository. Nothing was downloaded or installed.
- **Verification tools** (in `scratch/backend/`, outside this folder):
  - `check.py` runs every SQL block on a fresh copy of the practice database, runs every Java and Python program, and compares each result with the output pasted under it. It also checks "In one line"/"Picture" on every section, a comment on every Java and SQL line, balanced fences and table shapes.
  - `fill.py` pastes real outputs into placeholders.
  - `rdb.py` generates random shop databases for brute-force checks.

### Backend Day 1: SQL basics (note + practice set)
- **New note: [day-01-sql-basics.md](../day-01-sql-basics.md)** (1,130 lines, 20 sections, 4 dry-run tables). It has 27 SQL blocks, all run with their outputs checked, plus 3 Python programs and 1 Java program, all run:
  - a sqlite3 runner;
  - a 60-line mini query engine (filter with three-valued logic, hash grouping, aggregates that skip NULL, HAVING, NULL-first sorting) that agreed with SQLite on 500 of 500 random queries over tables with NULLs and duplicates;
  - a 1-million-row timing run;
  - the GROUP BY/HAVING query as a Java stream pipeline (same answer as SQL).
- **Practice DB: [shop.sql](../shop.sql)**: 5 tables, 56 rows, with deliberate traps; it passed SQLite's foreign-key check.
- **Timing:** loading 1,000,000 rows took about 1.4 s and the grouped query about 0.25 s (three runs, Python 3.13 and SQLite 3.46.1).
- **New practice set: [day-01-practice-problems.md](../day-01-practice-problems.md)** (10 problems). Every solution matched a Python version written without SQL on the practice database, on 300 random shop databases per problem and on one larger random database.
- **Checked claims with real runs:**
  - SQLite allows a SELECT alias in WHERE (PostgreSQL and MySQL don't);
  - in WHERE, a real column wins over a SELECT alias of the same name;
  - `ROUND` rounds halves away from zero (2.5 → 3, −2.5 → −3);
  - `FILTER (WHERE …)` and `NULLS LAST` work in SQLite 3.46;
  - `NULL IS NULL` prints 1 (SQLite has no boolean type);
  - a bare column next to a lone MAX comes from the max row in SQLite.
- **Fixed while writing:**
  - The integer-division example never truncated (all prices were whole rupees), so I added a `5 / 2` column.
  - The paging example called `OFFSET 1` "page 2"; it now uses `OFFSET 2`.
  - The logical-order table wrongly grouped MySQL with SQLite on aliases in WHERE.
  - A dry run had a pointless `COUNT(*) >= 1`.
  - A muddled sentence about Oracle's `||` was rewritten.
  - The timing sentence was replaced with measured numbers.
- **Trackers:** INDEX row 1; flashcards 0 → 22; weak spots #1–6.

### Backend Day 2: Joins and subqueries (note + practice set)
- **New note: [day-02-joins-and-subqueries.md](../day-02-joins-and-subqueries.md)** (1,008 lines, 20 sections, 3 dry-run tables). It has 24 SQL blocks, all run with their outputs checked (including FULL/RIGHT joins, recursive CTEs, INTERSECT/EXCEPT and window functions on SQLite 3.46), plus:
  - a Python program with nested-loop, hash and sort-merge joins. They agreed with each other and with SQLite on 500 of 500 random cases (NULL and duplicate keys, empty tables, plus a LEFT JOIN variant). On a 2,000 × 2,000 join they counted 4,000,000 vs 2,000 vs 1,000 key operations.
  - a Java hash join (same counts as the SQL LEFT JOIN);
  - three EXPLAIN QUERY PLANs (an index nested loop, an automatic index with a Bloom filter, a correlated anti-join);
  - a 1M-row timing run.
- **Timing (three runs):** the 1M-order join and group took about 0.6 s. A LEFT JOIN probe took about 1.4 s without an index (SQLite rebuilds an automatic index each time) and about 0.002 s with one.
- **New practice set: [day-02-practice-problems.md](../day-02-practice-problems.md)** (10 problems). Every solution matched a Python version written without SQL on the practice database, on 300 random databases per problem (which include orders without lines and multiple top bosses) and on one larger random database.
- **Checked claims with real runs:** `NOT IN` over the orders' customer ids returns no rows because of the guest order; SQLite takes the first row of a multi-row scalar subquery (PostgreSQL raises an error); `PARTITION BY` keeps the NULL category while a join to `MAX` drops it.
- **Fixed while writing:**
  - The fan-out text claimed order 2's totals were right "by luck"; its single payment was actually doubled (399,600), and the text now says so.
  - The semi-join example used December, where Asha has only one order, so the "a JOIN would repeat her" point didn't show. It now uses August.
  - One customer-spend average was miscalculated (now 19,252,800 / 7 ≈ 2,750,400).
  - Section 12 promised three versions but showed two.
  - Two CTE closing lines lacked comments.
  - The timing sentence was replaced with measured numbers.
  - A weak-spot example compared a row count with a customer count.
- **Trackers:** INDEX row 2; flashcards 22 → 43; weak spots #7–10.

### Backend Day 3: Indexes and how a B-tree works inside (note + practice set)
- **New note: [day-03-indexes-and-btrees.md](../day-03-indexes-and-btrees.md)** (841 lines, 20 sections, 3 dry-run tables). It has 10 SQL blocks, all run with their plans and outputs checked, plus:
  - 4 Python programs: write cost of 0 to 3 indexes; statistics and ANALYZE on skewed data; keyset vs OFFSET on 1M rows; SQLite's real pages via dbstat on a 1M-row table.
  - a Java B+tree (insert with leaf and inner splits, lookup, range scan through linked leaves). It equalled `TreeMap` on 200,000 random operations. With 100 keys per page, 1M keys gave height 4, leaves 50 % full for sequential inserts and 70 % for random ones.
- **Measured facts:**
  - **Statistics:** without them, SQLite used the status index for both values. After ANALYZE (`sqlite_stat1` = `200000 100000`, no STAT4) it scanned for both, including the 0.1 % value. A partial index brought the index search back for the rare value, which was more than 5× faster.
  - **Pagination:** OFFSET 900,000 took about 5.7 ms vs keyset about 0.006 ms (three runs).
  - **Real pages:** dbstat showed 3 levels for both the 1M-row table and its index. The index has a 10-entry root, 12 inner pages and 2,763 leaves of about 360 entries.
- **New practice set: [day-03-practice-problems.md](../day-03-practice-problems.md)** (10 problems).
  - **Problems 1–8:** each solution matched a Python version written without SQL on the practice database and on 300 random databases. The expected plan step (SEARCH/COVERING, no table SCAN or TEMP B-TREE) appeared on every database, also after ANALYZE, and did not appear without the index.
  - **Problem 9:** checked against a real packed build of pages for every size below 5,000.
  - **Problem 10:** a Python split simulation, cross-checked against the Java B+tree.
  - **Full-scale timing:** 1M orders, best of 3 runs. Indexed point lookups went from about 26 ms to 0.008 ms. Queries returning 20k–100k rows were only 3–5× faster, because producing the rows dominates; the file says so.
- **Fixed while writing:**
  - The plan text for composite-index queries was corrected to `SCAN … USING COVERING INDEX`.
  - BETWEEN prints as `>? AND <?`.
  - The write-cost program now prints one comparison line, with measured size factors.
  - An invented OFFSET timing (13 ms) was replaced with the measured 5.7 ms.
  - The "4 levels at 100 million entries" estimate was corrected to about 20 million (250 × 250 × 360).
  - Practice 10's first explanation said 56 % fill and miscounted the splits; the simulation gives 67 % and 11 splits (9 leaf + 2 inner), and the text now says so.
  - A double semicolon in generated solution blocks was caught by the checker.
- **Trackers:** INDEX row 3; flashcards 43 → 65; weak spots #11–14.

### Backend Day 3 follow-up
- Checked that both Day 3 files pass the checker (note 841 lines with 3 dry runs; practice set 610 lines).
- The quick revision said a leaf split "copies the middle key up"; it now says "the first key of the right half", matching the dry runs and the Java code.

### Backend Day 4: Transactions, ACID and isolation levels (note + practice set)
- **New note: [day-04-transactions-and-isolation.md](../day-04-transactions-and-isolation.md)** (898 lines, 20 sections, 3 dry-run tables). It has 6 SQL blocks run on the shop database (plus 1 PostgreSQL/MySQL block marked not run), 7 Python programs and 1 Java program, all run with their outputs checked.
- **Real behaviour shown with two SQLite connections on a temp file:**
  - no dirty reads;
  - in rollback-journal mode, an open reader blocks a commit (`SQLITE_BUSY`);
  - WAL snapshots stay stable inside a transaction;
  - a second `BEGIN IMMEDIATE` is refused;
  - a stale snapshot that tries to write gets `SQLITE_BUSY_SNAPSHOT`;
  - a write-skew schedule ends safely after one retry.
- **Durability:** a child process killed before COMMIT left a hot journal and its row vanished on reopen; a child killed after COMMIT kept its row.
- **Lost update:** two connections reproduced it (stock 9 instead of 8). The atomic update, the optimistic version check (1 retry) and the `BEGIN IMMEDIATE` lock all gave 8.
- **MVCC engine (Python, RC and SI modes):** every read and final state matched an independent replay on 3,000 random schedules per mode, with 317 SI aborts. It also replays the three dry runs.
- **Wait-for graph:** the DFS deadlock check agreed with a brute-force cycle search on 3,000 random graphs.
- **Java:** 8 threads × 50,000 naive read-then-write purchases lost about 317,000–321,000 of 400,000 sales (three runs); the `compareAndSet` version and the `synchronized` version both ended at exactly 0.
- **New practice set: [day-04-practice-problems.md](../day-04-practice-problems.md)** (10 problems).
  - **Problems 1–5 (SQL scripts):** each matched a Python version written without SQL on the practice database, 300 random databases and one larger one.
  - **Problems 6–8 (schedules):** each schedule, plus 6,000 random schedules per problem, matched an independent replay that also computes the aborts.
  - **Problem 9 (lock simulator):** on 3,000 random plans, sorted locking never deadlocked and every reported cycle was genuine.
  - **Problem 10 (real threads):** booked = min(seats, buyers) on 16 runs.
- **Fixed while writing:**
  - The savepoint example used a wrong unit price for the mouse; it now uses the list price.
  - The SI lost-update demo ends at 9; the text now explains that B was aborted and retries to 8.
  - "Usually hundreds of thousands" lost sales was replaced with the measured 317,000–321,000.
  - The practice verifier initially failed because the random database loader left an implicit transaction open; it now commits first.
  - One SQL line lacked a comment.
- **Trackers:** INDEX row 4; flashcards 65 → 87; weak spots #15–18.

### Backend Day 5: JDBC (note + practice set + teaching driver)
- **No real JDBC driver exists on this machine** (JDK 21 has `java.sql`, but there are no driver jars, no Maven cache and nothing was downloaded). So I wrote a small teaching driver, **[jdbc-lab/MiniSqlite.java](../jdbc-lab/MiniSqlite.java)** (290 lines, every line commented).
  - It implements the standard `Driver`, `Connection`, `Statement`, `PreparedStatement` and `ResultSet` interfaces with dynamic proxies, and sends SQL to a `python3` SQLite helper process.
  - It's registered through `META-INF/services/java.sql.Driver`, the same way real driver jars are.
  - It maps errors to real SQLStates: 23000 for constraints, 40001 (`SQLTransientException`) for a locked database.
  - Its self-test passes: autocommit, lazy BEGIN, rollback on close, generated keys, batches, savepoints, NULL getters, `busy_timeout`.
  - The note says plainly that this is a teaching driver; the programs use only `java.sql` interfaces.
- **New note: [day-05-jdbc.md](../day-05-jdbc.md)** (869 lines, 20 sections, 3 dry-run tables, 11 Java programs, all compiled and run with their outputs pasted).
  - Measured on this machine:
    - 1,000 inserts took 345–575 ms in autocommit, 23–28 ms in one transaction, and a batch inside a transaction was also more than 10× faster than autocommit;
    - pooled connections were more than 10× faster than opening one per request.
  - The programs print comparisons rather than raw timings, so the outputs stay true on other machines.
- **New practice set: [day-05-practice-problems.md](../day-05-practice-problems.md)** (777 lines, 10 Java problems).
  - All ten `solve` methods ran through a Java harness on a fresh practice database, on random shop databases (200 per problem; 40 for problems 8 and 10, which open extra connections and wait on locks) and on one larger database.
  - Every result matched an independent Python version.
  - Each solution's own `main` was run separately, and the learner commands were tested in a temporary copy of the folder.
- **Fixed while writing:**
  - Draft timings for batching and pooling were replaced with measured ones.
  - The TransferDemo output columns were realigned.
  - One Java line in practice problem 10 lacked a comment.
  - The driver lacked the two-argument `getObject(col, Integer.class)` that the notes recommend, so I added it. Afterwards the self-test, the Day 5 note and the practice set all passed again, and I updated the note's sentence about it.
- **Trackers:**
  - INDEX row 5 plus a "Java from Day 5" how-to-run line;
  - flashcards 87 → 109;
  - weak spots #19–22 (`getInt` on NULL, `setAutoCommit(true)` committing half a transaction, `= ?` with a bound null, `ORDER BY ?`), each with a Java program that was run.

### Backend Quiz 1 and Mock Interview 1 (Days 1–5)
- **New: [quiz-01.md](quiz-01.md)** (774 lines, 38 questions).
  - Part A (12 SQL predictions) and the plan checks in C8 and D4 were run on the practice database; the outputs inside the answers are pasted from the runs.
  - Part B (4 Java programs on the teaching driver) was compiled and run, and `QuizB1` was also run with the learner commands in a temporary copy of `backend/`.
  - C7's B+tree height comes from a Python calculation printed in the answer.
  - There's a score sheet per day pointing at what to redo.
- **New: [mock-01.md](mock-01.md)** (445 lines, six rounds).
  - The three live-SQL model answers (top spender per city with ties, revenue for all 12 months with zeros, Electronics but never Stationery) matched Python versions written without SQL on the practice database, 300 random databases and one larger one.
  - The index-design round shows real plans for no index, the wrong column order and the right one.
  - The concurrency round's guarded UPDATE and idempotent insert were run.
  - The code-review round's fixed `placeOrder` was run on the practice data, and from a copy of `backend/` with the learner commands.
- **Fixed while writing:**
  - A1's column headers showed the SQL comment, so I gave the columns aliases.
  - A7 said Asha has 6 order lines; she has 5.
  - A12 said NULL shows as empty; it shows `NULL`.
  - C8 now shows the three real plans, and (2) says it's a full table scan, as the plan shows.
  - The mock's `status IN (…)` follow-up claimed a sort-free plan, but the real plan uses a temp B-tree, so the text was corrected.
  - Comment-less closing parentheses in the CTEs now have comments.
- **Checker:** `check.py` and `fill.py` now treat a `<details><summary>…</summary>` line between a block and its output like a blank line, so quiz answers can stay hidden and still be checked. Backups are in `scratch/jt/bak`, and the Day 4 practice set still passes.
- **Trackers:** the INDEX Revision section links both files; the Day 5 practice set's "Next" line points to them.

### Backend Day 6: How the web works (note + practice set)
- **New note: [day-06-how-the-web-works.md](../day-06-how-the-web-works.md)** (1,166 lines, 20 sections, 3 dry-run tables, 12 Java programs and 1 Python cross-check, all run).
  - Every server is the JDK's `com.sun.net.httpserver.HttpServer` (or a raw `ServerSocket`), bound to 127.0.0.1 on an OS-chosen port and stopped in a `finally` block inside the same program, so no server process outlives its run.
  - Clients are `java.net.http.HttpClient` or raw sockets.
  - Outputs leave out headers that change (`Date`), and timings are printed as comparisons.
- **Checked facts:**
  - `HttpClient` doesn't follow redirects by default.
  - A handler that throws makes the JDK server drop the connection (the client gets `IOException: HTTP/1.1 header parser received no bytes`).
  - The JDK server rewrites header names (`Content-type`).
  - Java's `CookieManager` sends the old RFC 2965 cookie format when `Max-Age` is set.
  - The hand-built HS256 JWT signature equals the one computed with Python's `hmac`.
  - 20 requests of 100 ms each took 2,081–2,101 ms on the default executor, 507 ms on 4 threads and 109–112 ms on virtual threads (three runs).
- **New practice set: [day-06-practice-problems.md](../day-06-practice-problems.md)** (10 Java problems). Each `run` matched an independent Python version on 500 random inputs per problem. Problems 8–10's `main` methods use a real localhost server; problem 10 uses a fake clock so the output is repeatable.
- **Fixed while writing:**
  - The raw-response example claimed 27 bytes; the body is 29.
  - The cookie demo first failed (the jar's RFC 2965 format wasn't parsed); the parser now accepts both formats, and the note explains the quirk.
  - I had written the executor timings into the draft before measuring; they were replaced with the measured numbers.
  - Problem 1's sample declared `Content-Length` 18 for a 20-byte body.
  - The verifier dropped empty answers when splitting lines.
  - The Python reference for problem 1 now decodes a cut multi-byte character the way Java does.
- **Trackers:**
  - INDEX row 6;
  - flashcards 109 → 130, and the 5 older day headings got their "In one line" and "Picture" lines;
  - weak spots #23–26.
  - I appended the flashcards before taking a backup. Nothing was lost (it was an append), and I saved a reconstructed pre-Day-6 copy in `scratch/jt/bak`.

### Backend Day 7: A mini REST API in plain Java (lab + note + practice set)
- **New lab: [rest-lab/TasksApi.java](../rest-lab/TasksApi.java)** (366 lines, every line commented) and **[rest-lab/TasksApiTest.java](../rest-lab/TasksApiTest.java)** (25 tests on the hand-made harness; all pass, about 1.4 s).
  - JSON parser and writer, an immutable `Task` record, an in-memory repository with a version check, a service with validation, a controller with problem+json errors.
  - The server binds to 127.0.0.1, uses virtual threads and is started and stopped inside each test, so no process outlives a run.
- **New note: [day-07-mini-rest-api.md](../day-07-mini-rest-api.md)** (1,065 lines, 20 sections, 3 dry-run tables, 10 Java programs run against the real lab file). `check.py` now compiles `rest-lab/TasksApi.java` alongside any note program that uses it.
- **Independent checks** (scripts in `scratch/backend/d07/`):
  - **JSON vs Python's `json`:** 15,000 random documents (3 seeds × 5,000, about a quarter deliberately broken), all agreed.
  - **Round trip in Java:** 20,000 random values survived write → parse.
  - **Model-based check:** a Python model of every rule vs the real server on 900 random sequences, 20,696 requests; status, `ETag`, `Location`, `Allow` and bodies all matched.
  - **Mutants:** four planted bugs, all caught (one only after the random generator was improved).
- **Found and fixed:**
  - **HEAD returned 405** (and the JDK logged a warning). HEAD is now GET without the body, with the right `Content-Length`, and OPTIONS answers 204 + `Allow`; 2 tests were added.
  - **Every response with a body took ~45 ms** on localhost: Nagle's algorithm plus delayed ACK. Measured 46–51 ms per request vs ~3 ms for bodyless 304s. `start()` now sets `sun.net.httpserver.nodelay=true`, which brings it down to ~3 ms; the note shows a demo with child JVMs.
  - **PATCH `{"title":null}` reported two errors for one field.** Validation now says only `cannot be removed`.
  - **My Python model misread `after=+2`:** `+` is a space in query strings, so Java's 400 was right.
  - **The JSON comparison first showed 2 false differences:** `getBytes` turns lone surrogates into `?`/U+FFFD, so the harness now compares char codes.
  - **A demo cut an emoji in half when shortening a line;** it now cuts by code points.
- **New practice set: [day-07-practice-problems.md](../day-07-practice-problems.md)** (10 Java problems, no server needed).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - Three planted bugs (P07, P08, P10) were each caught by the verifier.
  - Fixed while writing: P03's tab separator clashed with a tab inside a generated title, so the format now uses `|`.
- **Trackers** (backed up first this time): INDEX row 7 and a `rest-lab` how-to line; flashcards 130 → 150; weak spots #27–30.

### Backend Day 8: Maven, Gradle and project structure (note + practice set)
- **New note: [day-08-maven-gradle-basics.md](../day-08-maven-gradle-basics.md)** (936 lines, 20 sections, 3 dry-run tables, 8 Java programs).
  - Maven and Gradle are **not installed and were not downloaded**. POM and Gradle snippets are marked "not run"; their rules (version ordering, conflict resolution, lifecycles, task graphs, up-to-date checks) are simulated in plain Java.
  - The real parts were run with JDK 21's own tools: `javac` and `jar` through `ToolProvider`, `java -jar` in child JVMs, reproducible jars with `--date` (same SHA-256 twice), and the classpath failures (`NoSuchMethodError`, shadowing, nested jars).
  - Every program creates its own temp folder and deletes it in `finally`.
- **Found and fixed:**
  - **The version comparator's padding broke its own rules.** `1.0-final` came out older than `1.0.0.0-release`, and `1.0rc1` newer than `1.0-rc1`, although the note says these are equal. The model now treats a digit/letter change as a `-` and drops trailing `0`/release items in each group (Maven's normalize step). The note's output, Dry run 1 and the text were updated, and P02/P03 use the same model.
  - "60-line build tool" was really 50 lines (the whole file), now stated correctly; "Gradle defaults to UTF-8" was replaced by the accurate JEP 400 statement (JDK 18+ defaults to UTF-8).
  - A probe folder left in `/tmp` was removed.
- **New practice set: [day-08-practice-problems.md](../day-08-practice-problems.md)** (825 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - Seven planted bugs (P02, P03, P05, P06, P07, P09, P10) were each caught.
  - Three random generators were rebalanced after counting answer types: P01 was 88% invalid input, P07 picked goals missing from the graph 45% of the time, and P02 rarely produced tricky versions (now a 30% pool of `1.0-RC1`, `1.0rc1`, `1-rc-1`, `1.0-final`, `1.0-ga` and similar).
- **Trackers** (backed up first): INDEX row 8, flashcards 150 → 170, weak spots #31–34 (version strings as text, nearest vs highest, `provided` at runtime, `java -jar` ignoring `-cp`), each with a program run for real.

### Backend Day 9: Spring Boot concepts, IoC and DI (note + practice set)
- **New note: [day-09-spring-boot-ioc-di.md](../day-09-spring-boot-ioc-di.md)** (1,238 lines, 20 sections, 3 dry-run tables, 11 Java programs run, 9 Spring snippets marked "not run").
  - **Spring isn't installed and nothing was downloaded.** Snippets that import `org.springframework` start with `// not run: Spring isn't installed`. `check.py` and `refill.py` now skip such blocks for running but still check that every line has a comment.
  - The container is built in plain Java with our own annotations and reflection: constructor injection, scopes and providers, `@Primary`/`@Named`/`List<T>`, cycle detection, `@Bean` methods with a hand-written stand-in for the CGLIB subclass, lifecycle callbacks with a JDK-proxy post-processor, layered properties, and auto-configuration conditions (with real `Class.forName` classpath checks).
  - **Section 14** writes a small app as real source files, compiles it with `javac`, and component-scans the class-file folder by package. It shows `com.shopping` being missed, `@Primary`/`@Named`/`@Value` injection, and `@PreDestroy` running in reverse order. The temp folder is deleted in `finally`.
  - Checked against current docs: Spring Boot 4.0 (on Spring Framework 7) came out on 20 Nov 2025, so the note names both Boot 3 and Boot 4 where they differ (Jackson 3, `JsonMapper`, `JsonMapperBuilderCustomizer`).
- **Found and fixed while writing:**
  - The auto-configuration demo first created a `jdbcTemplate` without any `DataSource`, which real Boot wouldn't do. It now has `@ConditionalOnBean(dataSource)` and a second start where our own `dataSource` lets it match.
  - The same demo used `Set.of`, whose iteration order changes between JVM runs, so the printed bean list could change. It now uses lists, and two check runs gave identical output.
  - Text blocks can't carry a comment on their opening line (Java allows nothing after `"""`), so the generated sources use `String.join("\n", ...)` with one commented line each.
  - Corrected two claims: Spring's debug log isn't indented like ours (only the order matches), and "Day 4's concurrency notes" didn't exist in this folder, so the line now cites the Java Memory Model's `final`-field guarantee.
- **New practice set: [day-09-practice-problems.md](../day-09-practice-problems.md)** (764 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - Seven planted bugs (P02, P03, P05, P06, P08, P09, P10) were each caught.
  - Two generators were rebalanced after counting answer types: P03 mostly produced `none`, and P06 rarely produced the `SHOP_TAX_RATE` trap (now about a quarter of cases).
- **Trackers** (backed up first): INDEX row 9, flashcards 170 → 190, weak spots #35–38 (self-invocation, `SHOP_TAX_RATE`, prototype in a singleton, sibling packages not scanned), each with a program run for real.


### Backend Day 10: the Spring MVC request flow (note + practice set)
- **New note: [day-10-spring-mvc-flow.md](../day-10-spring-mvc-flow.md)** (1,191 lines, 20 sections, 3 dry-run tables, 8 Java programs run, 6 Spring snippets marked "not run").
  - Each stage of `DispatcherServlet` is its own plain-Java program: handler mapping, argument resolvers, message converters with `Accept` negotiation, validation, exception resolution, and filters vs interceptors.
  - **Section 11** combines them into one mini Spring MVC (our own annotations, reflection, a strict JSON reader, problem+json errors) served by the JDK's `HttpServer`. It binds **127.0.0.1 on a port chosen by the OS**, runs on virtual threads, and is **stopped in `finally`** inside the same program, so no process outlives a run and nothing had to be killed. Its 15 requests produce every status from section 4's table. The last request is sent to `dispatch` directly after the server stopped (the `MockMvc` idea).
  - **Section 12** forces the stateful-controller race with latches (Asha is told her order was confirmed for Ravi), then measures 10,000 blocking requests on 200 platform threads vs virtual threads. The output prints only lower or upper bounds, so it stays stable between runs.
  - Checked against current docs: Boot 4's `@WebMvcTest` lives in `spring-boot-webmvc-test` (`org.springframework.boot.webmvc.test.autoconfigure`); `@MockitoBean` replaces `@MockBean`; `RestTestClient` is new; graceful shutdown has been the default since Boot 3.4; Boot 4 dropped Undertow.
- **Found and fixed while writing:**
  - The interceptor demo passed the exception to `afterCompletion` even after an `@ExceptionHandler` had resolved it. Spring's `DispatcherServlet` passes `null` in that case. The demo now has both a resolved failure (`boom`) and an unresolved one (`crash`) that travels out through the filter, and the text and comparison table were corrected.
  - A negotiation example used `application/json;q=0` together with `*/*`, which depends on subtle precedence rules, and its comment contradicted the printed result. It was replaced with an unambiguous example.
  - The mini MVC's 404 advice built its body with `Map.of`, whose field order isn't fixed between runs. It now uses an ordered map.
- **New practice set: [day-10-practice-problems.md](../day-10-practice-problems.md)** (926 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - Seven planted bugs (P01, P02, P04, P05, P07, P08, P10) were each caught.
  - Generators were rebalanced after counting answer types: P01 was 57% 404 with almost no ties; P04 rarely reached `@ResponseStatus`; P08 was 27% "missing parameter".
- **Trackers** (backed up first): INDEX row 10, flashcards 190 → 210, weak spots #39–42 (optional primitive parameters, filter after-code without `finally`, trailing slashes since Spring 6, a catch-all handler hiding Spring's 400/405/415), each with a program run for real.

### Backend Day 11: Spring Boot project anatomy and configuration (note + practice set)
- **New note: [day-11-spring-boot-config.md](../day-11-spring-boot-config.md)** (1,291 lines, 20 sections, 3 dry runs). It opens the Spring Boot track that was requested ("add complete every corner of spring boot").
  - 8 programs were run with JDK 21 and their real output pasted. 5 Spring snippets are marked as not run, because Spring isn't installed and nothing was downloaded.
  - The fat-jar program builds a real Boot-style jar with `javax.tools`, launches it as a child process with `java -jar`, shows that `-cp` fails, and deletes its temp folder in `finally`.
  - Checked against the Boot 4 docs: starter names (`spring-boot-starter-webmvc`, a test starter per technology), the 15 configuration sources, the four file levels, location groups, profile rules and `Duration`/`DataSize` formats.
- **Found and fixed while writing:**
  - The startup-event order was wrong: the web server's initialized event comes before `ContextRefreshedEvent`.
  - The Boot 4 starter names were corrected.
  - A continuation line in ConfigOrder had no comment.
- **New practice set: [day-11-practice-problems.md](../day-11-practice-problems.md)** (890 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - Nine changes were planted. One (in P07) turned out to be equivalent to the original and was replaced. All 8 real bugs were caught.
  - Generators were rebalanced: P04 now asks about the target key 70% of the time; P06 was 58% "invalid"; P10 rarely had two profiles with `;` groups, so a loop-order bug slipped through until the inputs were made harder. `1h30m` was added to P05's inputs.
  - P10's `main` reproduces both orderings given in the Spring Boot docs.
- **Trackers** (backed up first): INDEX row 11, flashcards 210 → 230, weak spots #43–46 (a bare number in a `Duration` is milliseconds, `SHOP_TAX_RATE` vs `SHOP_TAXRATE`, a list replaced by one higher-source entry, misspelled keys silently ignored), each with a program run for real.

### Backend Day 12: beans, scopes, lifecycle and proxies (note + practice set)
- **New note: [day-12-beans-and-proxies.md](../day-12-beans-and-proxies.md)** (1,490 lines, 20 sections, 3 dry runs).
  - 11 programs were run with JDK 21 and their real output pasted; 8 Spring snippets are marked as not run.
  - The section 9 program generates a CGLIB-style subclass's source from reflection, compiles it with `javax.tools`, loads and calls it, and deletes its temp folder in `finally`.
  - Rules were checked against Spring Framework's source on GitHub (read 4 Dec 2026): `DefaultListableBeanFactory.determineAutowireCandidate` (primary → non-fallback → parameter name → `@Priority`; the name match moved before `@Priority` in 6.2), `DefaultSingletonBeanRegistry` (three caches), `AbstractAutowireCapableBeanFactory.initializeBean` (callback order), `DisposableBeanAdapter` (destroy-method inference) and `QualifierAnnotationAutowireCandidateResolver` (bean-name fallback for qualifiers).
- **Found and fixed while writing:**
  - A paragraph said `@PostConstruct` runs after proxies exist; it runs before them. It was rewritten.
  - The mini context first crashed when an auto-configured bean was needed before its turn; it now creates dependencies on demand, as Spring does.
  - The circular-dependency demo gained case 7, so the claim "asking for the constructor side first fails" is run, not just stated.
  - A production scenario's wording about `@Fallback` was muddled and was rewritten.
- **New practice set: [day-12-practice-problems.md](../day-12-practice-problems.md)** (915 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - 13 bugs were planted. Two were equivalent changes and were replaced. All 11 real bugs were caught, at least one per problem.
  - P02's generator was rebalanced (25% "no bean" answers and almost no priority ties).
- **Trackers** (backed up first): INDEX row 12, flashcards 230 → 250, weak spots #47–50 (self-invocation, a `final` method on a CGLIB proxy, a prototype in a singleton, `@Primary` beating a parameter name), each with a program run for real.

### Backend Day 13: validation and global exception handling (note + practice set)
- **New note: [day-13-validation-and-errors.md](../day-13-validation-and-errors.md)** (1,237 lines, 20 sections, 3 dry runs).
  - 9 programs were run with JDK 21 and their real output pasted; 8 Spring snippets are marked as not run.
  - Section 11 runs a complete validating API on the JDK's HTTP server bound to 127.0.0.1 with an OS-chosen port, sends nine requests with `HttpClient`, and stops the server and its executor in `finally`. Nothing was left listening.
  - Rules were checked against the Spring Framework 7 reference pages "Validation" and "Error Responses" (read 4 Dec 2026) and Hibernate Validator's documented constraint semantics and default messages.
- **Found and fixed while writing:**
  - The problem-JSON program built its `errors` items with `Map.of`, whose iteration order is randomised per JVM run, so the checker's second run disagreed with the pasted output. It now uses a `LinkedHashMap`, and "error bodies built with `Map.of`" was added to the common mistakes.
  - The 500 example first printed a `NullPointerException` message containing `<local4>`, which depends on how `javac` is run; the bug now comes from a map lookup, so the message is the same everywhere.
  - Two claims were corrected: `@MockitoBean` comes from Spring Framework 6.2 (not Boot 3.4), and class-level `@Validated` on a controller makes validation go through AOP (it doesn't "run twice").
  - The header quoted the not-run marker wrongly; it now matches the snippets.
- **New practice set: [day-13-practice-problems.md](../day-13-practice-problems.md)** (898 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem.
  - 13 bugs were planted, at least one per problem; all 13 were caught and none behaved like the original.
  - P09's generator was rebalanced so successful orders (201) and stock conflicts (409) appear often, not just 400s.
  - Building the file ran every `main` and caught a P03 example with a missing `|`.
- **Trackers** (backed up first): INDEX row 13, flashcards 250 → 270, weak spots #51–54 (null passes most constraints, no `@Valid` on a list, the Default-group trap, the first advice by `@Order` wins), each with a program run for real.

### Backend Day 14: JPA, Hibernate and transactions (note + practice set)
- **New note: [day-14-jpa-and-transactions.md](../day-14-jpa-and-transactions.md)** (1,245 lines, 20 sections, 3 dry runs).
  - 6 programs were run with JDK 21 and their real output pasted; 4 Spring/JPA snippets are marked as not run.
  - The programs run against real SQLite through the teaching JDBC driver: a mini `EntityManager` (states, first-level cache, dirty checking), a real unique-constraint failure caused by flush order, the N+1 problem counted query by query (11 / 1 / 4 / 2 queries) with a `LazyInitializationException`, all seven propagations as eight scenarios on a temporary database file (deleted in `finally`), a lost update vs a version conflict with retry, and derived queries turned into JPQL behind a JDK proxy.
  - Rollback and propagation rules were checked against the Spring Framework 7 reference "Declarative Transaction Management" and "Transaction Propagation" pages (read 4 Dec 2026).
- **Found and fixed while writing:**
  - Propagation scenario 1 printed a rollback for a checked exception: the simulation closed the connection (which rolls back) instead of committing when no rule matched. It now commits, releases savepoints correctly, and decides "participating" as `rollback && existing transaction && not suspended`.
  - The N+1 batch-fetching example counted one query twice and hid it with `queries--`; the duplicate was removed.
  - The derived-query program numbered `Between` parameters wrongly, printed an invalid `like ?2%`, and described `exists`/`delete` loosely; all three now match Spring Data's documented output.
- **New practice set: [day-14-practice-problems.md](../day-14-practice-problems.md)** (1,039 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem, and again on 3,000.
  - 17 bugs were planted, at least one per problem; all 17 were caught.
  - Checking the answer mix found a real gap in P01: re-persisting a removed entity after its DELETE was flushed crashed the Python version and was silently ignored by the Java one; both now schedule a new INSERT, the task says so, and `main` shows both cases.
  - P07 and P10 generators were rebalanced so version conflicts (about 1 in 3) and `LazyInitializationException` (about 1 in 5) appear often.
  - P08 now reports the deeper failure for a broken nested path (`No property 'zip' found for type 'Customer'`), matching the note, and handles `findFirstByOrderBy...` with no predicate (building the file ran every `main` and caught the crash).
- **Trackers** (backed up first): INDEX row 14, flashcards 270 → 290, weak spots #55–58 (a checked exception commits, a caught inner `REQUIRED` failure still rolls back, delete-then-insert with the same unique key, EAGER `@ManyToOne` N+1), each with a program run for real (two of them on real SQLite).

### Backend Day 15: REST API best practices (note + practice set)
- **New note: [day-15-rest-best-practices.md](../day-15-rest-best-practices.md)** (1,168 lines, 20 sections, 3 dry runs).
  - 10 programs were run with JDK 21 and their real output pasted; 4 Spring/springdoc/MapStruct snippets and the configuration files are marked as not run.
  - Offset vs keyset pagination ran on real SQLite through the teaching driver (an insert repeats a row, a delete hides one, `EXPLAIN QUERY PLAN` shows SCAN vs SEARCH). The ETag/`If-Match` API ran on the JDK's HTTP server bound to 127.0.0.1 with an OS-chosen port and was stopped in `finally`; nothing was left listening.
  - Checked against the Spring Framework 7 reference ("API Versioning", "Mapping Requests: API Version", "HTTP Caching"), the Spring Boot 4 reference and its properties appendix (every `spring.mvc.apiversion.*` and `spring.data.web.pageable.*` property used was confirmed there), Spring Data Commons' "Web support" (`Pageable` defaults, unvalidated `Sort`, `PagedModel`), and springdoc's documentation (3.x for Boot 4), all read 4 Dec 2026.
- **Found and fixed while writing:**
  - The 412 body in the ETag server put the quoted ETag inside a JSON string unescaped (invalid JSON); it now reports the version number.
  - The claim that "Spring Boot" turns off `FAIL_ON_UNKNOWN_PROPERTIES` was narrowed to Spring's Jackson setup for `@RequestBody`.
  - The token-bucket explanation miscounted the refill after the pause; it now gives the real arithmetic (0.6 + 3.4 = 4, capped at 3).
- **New practice set: [day-15-practice-problems.md](../day-15-practice-problems.md)** (961 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem, and again on 3,000.
  - 19 bugs were planted, at least one per problem. One (PUT on a missing resource returning 200) was missed at first because the generator almost never produced that case; the generator was fixed and the bug was then caught: 19/19.
  - The answer-mix check led to rebalancing P01 (202 was rare), P06 (invalid versions dominated; `NotAcceptableApiVersionException` and "no handler" were rare) and P08 (cost-above-capacity was too common).
- **Trackers** (backed up first): INDEX row 15, flashcards 290 → 310, weak spots #59–62 (offset paging repeats rows, a copy-non-null PATCH can't clear, `?sort=` isn't validated, JSON numbers for money and 64-bit ids), each with a program run for real.

### Backend Day 16: Spring Security (note + practice set)
- **New note: [day-16-security.md](../day-16-security.md)** (1,157 lines, 20 sections, 2 dry runs).
  - 11 programs were run with JDK 21 and their real output pasted; 7 Spring snippets are marked as not run.
  - Real cryptography from the JDK: PBKDF2 password hashing, an HMAC-SHA256 JWT (its signature was cross-checked with Python's `hmac`), and RFC 6238 TOTP codes, which matched all five of the RFC's published test vectors. SQL injection ran against real SQLite through the teaching driver.
  - Checked against the Spring Security 7 reference (architecture, password storage, CSRF, multi-factor authentication with `@EnableMultiFactorAuthentication` and `FactorGrantedAuthority`), the Spring Boot 4 properties appendix (every `spring.security.oauth2.resourceserver.jwt.*` property used was confirmed there) and the Boot 4 testing reference (`@WebMvcTest` now lives in `org.springframework.boot.webmvc.test.autoconfigure`, `@DataJpaTest` in `spring-boot-data-jpa-test`), all read 4 Dec 2026.
- **Found and fixed while writing:** the filter-chain demo printed request headers from a `Map.of`, whose iteration order changes between runs, so the pasted output could not be reproduced reliably; it now prints them sorted.
- **New practice set: [day-16-practice-problems.md](../day-16-practice-problems.md)** (981 lines, 10 Java problems).
  - Each `run` matched an independent Python version (using Python's own `hashlib` and `hmac`) on 500 random inputs per problem, and again on 3,000.
  - 23 bugs were planted, at least two per problem. Two were missed at first: case-only origin differences (P06) and whitespace-only authority pieces (P09) were never generated. Both generators were fixed and the bugs were then caught: 23/23.
  - The answer-mix check led to rebalancing P01 ("no chain" dominated), P06 (successful preflights were rare), P09 ("allow" was about 2%) and P10 (the IP limit almost never triggered).
- **Trackers** (backed up first): INDEX row 16, flashcards 310 → 330, weak spots #63–66 (`hasRole` adds `ROLE_`, a JWT is readable by anyone, CSRF ignores GET, `@PreAuthorize` skipped on self-invocation with a real JDK dynamic proxy), each with a program run for real.

### Backend Day 17: Testing Spring Boot (note + practice set)
- **Checked first:** `day-17-testing.md` was complete (not cut off): 1,151 lines, 20 sections ending with the Next link, identical to its assembled draft.
- **Note: [day-17-testing.md](../day-17-testing.md)** (1,151 lines, 20 sections, 2 dry runs).
  - 10 programs were run with JDK 21 and their real output pasted; 6 Spring, JUnit and Testcontainers snippets are marked as not run.
  - Real machinery instead of descriptions: a JUnit-style runner using reflection, a Mockito-style mock on `java.lang.reflect.Proxy`, an HTTP handler tested in-process and over a real server bound to 127.0.0.1 on a free port (stopped in `finally`), and per-test rollback on real SQLite, including a deferred foreign key that fails only at commit.
  - Checked against the Spring Boot 4 testing reference (starter contents, `@WebMvcTest` scan list and its new package, `@DataJpaTest` rollback, Testcontainers `@ServiceConnection`), the Spring Framework testing reference (context cache key, default size 32, LRU) and the JUnit user guide, read 4 Dec 2026.
- **Found and fixed while writing:** the flaky-test demo printed a result that depended on today's date; it now prints the instant where the answer flips. An LRU dry-run table was added so the note has two dry runs. A claim about context "pausing" that couldn't be confirmed was reworded.
- **New practice set: [day-17-practice-problems.md](../day-17-practice-problems.md)** (836 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem, and again on 3,000.
  - 20 bugs were planted, two per problem, and all 20 were caught in the end. One planted change was really an equivalent mutant (P05's equivalence window narrowed to K±1 behaves identically) and was replaced. One was missed at first: `/` instead of `Math.floorDiv` in P08, because negative local times were never generated. Epoch-zero inputs were added and it was then caught.
  - The answer-mix check showed "polluted by a combination" in only 2 of 2,000 P10 answers; a chained-polluter case was added to the generator (now 244 such answers per 2,000 inputs). The P09 example was changed to the null token `NIL`, because `N/A` would be split on `/` into two tokens.
- **Trackers** (backed up first): INDEX row 17, flashcards 330 → 350, weak spots #67–70 (a rolled-back JPA test that never flushes, `@Transactional` not covering a real HTTP server's thread, each `@MockitoBean` set starting a new context, mocks silently returning defaults for mismatched arguments), each with a program run for real.

### Backend Day 18: Actuator, logging and metrics (note + practice set)
- **New note: [day-18-actuator-logging.md](../day-18-actuator-logging.md)** (1,210 lines, 20 sections, 3 dry runs).
  - 11 programs were run with JDK 21 and their real output pasted; the Spring, Micrometer and SLF4J snippets are marked as not run.
  - Real machinery: a miniature actuator and a two-service trace propagation demo on real HTTP servers bound to 127.0.0.1 on free ports (stopped in `finally`), real size-based log rotation in a temporary folder (deleted afterwards), and an MDC on real thread pools showing both the leak and the lost id.
  - Checked against the Spring Boot 4 reference (endpoints, access and exposure, health groups and probes, info contributors, metrics, observability, tracing, loggers, logging), read 4 Dec 2026; the default health status order (DOWN, OUT_OF_SERVICE, UP, UNKNOWN) was confirmed in Spring Boot's source. The JSON log lines were validated with Python's `json.loads`.
- **Found and fixed while writing:** the histogram dry run first claimed p99 ≤ 1,000 ms; the real bucket counts (1,972 of 2,000 at 1,000 ms) put it at ≤ 2,500 ms, so the table was corrected and a note on bucket precision added. The program count in the header (10 → 11) and the line sizes in the rotation dry run (41 or 42 bytes) were corrected. The default access of `heapdump` is described carefully, because the reference only says it isn't unrestricted.
- **New practice set: [day-18-practice-problems.md](../day-18-practice-problems.md)** (787 lines, 10 Java problems).
  - Each `run` matched an independent Python version on 500 random inputs per problem, and again on 3,000. P08 and P09 print decimals with integer arithmetic so Java and Python can't round differently.
  - 20 bugs were planted, two per problem; all 20 were caught on the first run.
  - The answer-mix check showed 96% of P07 samples containing unmatched paths; half the samples now use only paths built from the templates.
- **Trackers** (backed up first): INDEX row 18, flashcards 350 → 370, weak spots #71–74 (a database in the liveness probe causing a restart storm, `"failed: " + e` losing the stack trace and cause, averaging p99s, unbounded metric tags), each with a program run for real.


### Spring Boot scenarios (backend revision)
- Every Spring note (backend days 9–18) now has 12 real-world scenarios; 39 scenarios added before "Practice tasks" (scratch script `scen/add_note_scenarios.py`, which refuses to run twice). Days 19–22 will be written with 12 or more from the start.
- New `revision/spring-boot-scenarios.md`: 109 scenarios in 15 areas (A–O) plus a symptom lookup (P). Each scenario has six parts: situation, clues, investigate, root cause, fix (with code) and prevent. A script confirmed that every scenario has all six and every `##` section has "In one line" and "Picture".
- `check.py`: 0 problems. 52 Java snippets marked `// not run` (Spring isn't installed here), all commented line by line. 4 PostgreSQL snippets marked `-- not run` because they use PostgreSQL syntax that the SQLite shop database rejects (the first check failed on `ALTER TABLE ... ALTER COLUMN`).
- Facts checked against Spring sources: `JsonMapperBuilderCustomizer` lives in `org.springframework.boot.jackson.autoconfigure`. Spring Kafka 4 uses `JacksonJsonDeserializer`; `JsonDeserializer` is deprecated for removal.
- Fixed: the title count (113 changed to 109), and the symptom-table references (the circular reference is A5; ignored proxy annotations are B4).

### Backend Day 19: Caching, scheduling, async and events
- `day-19-caching-scheduling-async-events.md`: 22 sections, 1,426 lines, 13 scenario questions, 12 programs run with JDK 21, 5 dry-run tables, 6 Spring snippets marked `// not run`. `check.py`: 0 problems.
- Facts checked on 4 Dec 2026, in the Spring Boot 4.2 reference (Caching; Task Execution and Scheduling; the application-properties appendix) and the Spring Framework 7.1 reference (Cache Abstraction; Scheduling; Events; Transaction-bound Events):
  - cache provider order;
  - default key rules;
  - `sync`;
  - Boot's executor and scheduler defaults: 8 core threads, an unbounded queue, `task-` thread names, 1 scheduler thread, `propagate-context` false.
- Facts checked in Spring's source:
  - `CronTrigger` computes the next time from the last completion, so missed slots are skipped;
  - `CronExpression` ANDs all fields and supports the macros;
  - transactional listeners handle all after-phases in `afterCompletion`, and exceptions there are only logged;
  - since Spring 6.1, `@Transactional` on such a listener must be `REQUIRES_NEW` or `NOT_SUPPORTED`.
- Fixes made while writing:
  - the lock-table demo first showed `lock_until` as already released while the job was still running, so unlocks are now applied at the job's end time;
  - the event demo could print the async listener before the publisher's line, so it now uses a gate for stable output;
  - the transaction demo grouped AFTER_COMMIT before AFTER_COMPLETION, so it now uses one pass in registration order, as Spring does;
  - "about 64" Friday-13th-style runs a year became about 63.
- The cron engine's output matched an independent Python brute force. The stampede output was stable over 5 runs.
- `day-19-practice-problems.md`: 10 problems, each matched a Python version on 500 and 3,000 random inputs, and the answer mix was checked. 20 planted bugs: 18 were caught on the first run. The 2 misses led to real fixes: P02 now stores real nulls, and P04's useless `maxwait` became `totalwait`. After that, both were caught.
- Trackers: INDEX row 19, flashcards up to 390 (`cards19.txt`), weak spots #75–78 (unbounded queue ignores `max-size`, cached nulls and condition vs unless, fixed-rate catch-up vs cron skipping, transactional listener without a transaction).

### Backend Day 20: Microservices and messaging
- `day-20-microservices-messaging.md`: 22 sections, 1,452 lines, 14 scenario questions, 12 Java programs run with JDK 21, plus 1 Python cross-check and 1 SQLite outbox script, 6 dry-run tables, 5 Spring/Kafka snippets marked `// not run`. `check.py`: 0 problems.
- Facts checked on 4 Dec 2026:
  - Spring Framework 7.1 reference (Resilience Features): `@Retryable` defaults (any exception, 3 retries, 1 s), `includes`/`excludes` matching causes, retry outside `@Transactional`, `@ConcurrencyLimit`, `@EnableResilientMethods`;
  - Spring Boot 4.2 reference: `spring.http.clients.*`, `spring.http.serviceclient.<group>.*`, `@ImportHttpServices`, Kafka auto-configuration and the auto-associated `CommonErrorHandler`;
  - Spring for Apache Kafka reference: `DefaultErrorHandler` default `FixedBackOff(0, 9)`, `<topic>-dlt` on the same partition, fatal exceptions not retried, `AckMode.BATCH`;
  - Resilience4j CircuitBreaker defaults;
  - Kafka's source: `partitionForKey = toPositive(murmur2(key)) % n`, little-endian blocks.
- Verification: the Java `murmur2` matched an independent Python version, and the Python version matched all six values in Kafka's own `UtilsTest`. The two-service demo runs real HTTP servers on 127.0.0.1 with random ports, and they are stopped at the end.
- Fixes made while writing:
  - the circuit breaker's outcome list was written for every call instead of only permitted calls;
  - the jitter comparison was too weak (a 200 ms window), so it now uses a 1 s backoff;
  - in the consumer-group lag example, p2's log end was below the processed offset;
  - the deadline example's third case didn't actually skip a hop.
- `day-20-practice-problems.md`: 10 problems, each matched a Python version on 500 and 3,000 random inputs; the answer mix was checked (P01's late case was at 2.9%, so the generator was changed). Of 20 planted bugs, 17 were caught at once. The 3 misses could never change any output (a redundant window clear, and two P08 changes that are the same because commits always land on batch multiples), so they were replaced with real bugs, which were caught. P08's fifth example comment was wrong ("crash right after a batch commit repeats nothing"); it is now a crash on the first record of a new batch.
- Scenario bank: 6 new scenarios (L9 fallback hid an outage, L10 waiting concurrency limit, L11 saga refund lost, M9 partitions cap parallelism, M10 ordering after adding partitions, M11 default handler drops records), 6 new lookup rows; 115 scenarios in total.
- Trackers: INDEX row 20, flashcards up to 410 (`cards20.txt`), weak spots #79–82 (a timeout doesn't stop the server's work, maxRetries vs attempts and amplification, adding partitions moves keys, the default error handler drops records).

### Backend Day 21: Docker and deployment
- `day-21-docker-deploy.md`: 22 sections, 1,106 lines, 14 scenario questions, 10 Java programs run with JDK 21, 2 SQL blocks (expand/contract) run on SQLite, 5 dry-run tables; Dockerfile, Kubernetes YAML and Spring snippets are shown and marked as not run (no Docker, Kubernetes or Spring on this machine). `check.py`: 0 problems.
- Facts checked on 4 Dec 2026:
  - Spring Boot reference: layered jar layers and `-Djarmode=tools … extract --layers`, the reference Dockerfile, buildpacks (`spring-boot:build-image`, `bootBuildImage`), graceful shutdown (on by default, `spring.lifecycle.timeout-per-shutdown-phase` 30 s, `server.shutdown=immediate`), liveness/readiness groups and `add-additional-paths` (`/livez`, `/readyz`), relaxed binding for environment variables, `configtree:` imports;
  - Kubernetes documentation: probes and the startup probe, preStop `sleep` (1.32+), the 30 s default grace period followed by SIGKILL, Deployment `maxSurge`/`maxUnavailable`, PodDisruptionBudgets.
- Measured with JDK 21 in child JVMs: the default `MaxRAMPercentage` of 25% (512 MB → 128 MB, 1 GB → 256 MB, 2 GB → 512 MB heap); 1 CPU → Serial GC, 2 CPUs → G1. `MaxRAM` doesn't change the server-class check, which the note says.
- Fixes made while writing:
  - the layer-cache demo mixed up the build cache and registry deduplication, so they are now separate;
  - the signals demo hit "Stream closed" after `destroy()`, so its output now goes to a temp log file;
  - a text block was replaced by commented `String.join` lines (the checker needs a comment on every line);
  - two scenarios were replaced (one duplicated a startup failure, one assumed a Flyway default that is already `*:future`); an enum rollback scenario was added instead.
- `day-21-practice-problems.md`: 10 problems, each matched a Python version on 500 and 3,000 random inputs; the answer mix was checked (P04's generator was widened, and P06's zero-delay case was at 4.3%, so its generator was changed). Of 12 planted bugs, 11 were caught at once. The miss in P04 could never change any output, so it was replaced by two real bugs, and both were caught. One example in P07 was mislabelled "expand, then contract" while it actually shows a contract one release too early; it's now labelled correctly, and a correct three-release example was added.
- Scenario bank: 8 new scenarios in area N (N8 shell-form entrypoint, N9 25% heap and Serial GC, N10 grace period too short, N11 rename breaks old pods, N12 secret in a layer, N13 `latest` tag, N14 enum value breaks rollback, N15 node drain without a PDB) and 8 new lookup rows; 123 scenarios in total.
- Trackers: INDEX row 21, flashcards up to 430 (`cards21.txt`), weak spots #83–86 (shell-form entrypoint, the 25% default heap measured in real JVMs, liveness on the database, a deleted secret still in a layer).

### Backend Day 22: Master sheet and production scenarios
- `day-22-master-sheet-production-scenarios.md`: 22 sections, 877 lines, 14 scenario questions, 5 Java programs run with JDK 21 (`LittlesLaw`, `Percentiles`, `Cascade`, `BurnRate`, `RetryStorm`), 2 SQL blocks run on SQLite (a query plan before and after an index; a duplicate-charge reconciliation ending in a unique-constraint error), 3 dry-run tables, 1 Spring snippet and 2 YAML blocks marked as not run. `check.py`: 0 problems.
- The master sheet (six tables) and the defaults table only repeat rules and values already verified in Days 1 to 21; each row links to its day. One row was corrected while writing: the Day 5 batching numbers now quote the measured ranges (23–28 ms vs 345–575 ms) instead of rounded values.
- Facts checked on 4 Dec 2026: Google's SRE Workbook, "Alerting on SLOs" (burn rate 14.4 for 2% in 1 hour, 6 for 5% in 6 hours, 1 for 10% in 3 days; a short window of 1/12 of the long one; the 15%-for-10-minutes example), which `BurnRate` reproduces minute by minute.
- Verification: `Cascade` and the two non-random `RetryStorm` policies were cross-checked with independent Python versions (same counts, 42.1 s / 25,400 requests and 124.8 s / 26,400 requests).
- Fixes made while writing:
  - the "pool demand" column was capped at 100%, which hid the 125% overload, so the cap was removed;
  - the cascade model's catalog requests had 20 ms of work, and with perfectly even arrivals they kept one thread to themselves, hiding the cascade; with 30 ms the cascade shows (382 of 400 catalog requests rejected without a timeout);
  - the text said checkout got 25 requests/s (it is 50), and the combined average was "about 30 ms" (it is 50 ms); both corrected, and a note added that 0.59% slow requests hide above p99;
  - the retry storm's peak column always showed the initial burst, so it now measures only after the restart.
- `day-22-practice-problems.md`: 10 problems, each matched a Python version on 500 and 3,000 random inputs; the answer mix was checked (P10's ties were at 3.9%, so its generator was biased towards the table's signals). All 10 planted bugs were caught on the first run.
- Scenario bank: 7 new scenarios (F7 virtual threads exhaust the pool, G8 fan-out tail, G9 queueing near saturation, J8 synchronised cache expiry, O7 averaged p99s, O8 slow-burn leak without a page, O9 noisy single-window alerts) and 7 new lookup rows; 130 scenarios in total.
- Trackers: INDEX row 22, flashcards up to 450 (`cards22.txt`), weak spots #87–90 (averaged p99s, lockstep retries, a bigger pool doesn't add throughput, p99 hides problems under 1%).

### Quiz 2 and Mock interview 2 (Days 6–10), written 11:20 PM IST
- `quiz-02.md`: 579 lines, 30 questions (Part A: 9 Java output predictions, Part B: 14 short answers, Part C: 7 bugs) with a score sheet per day (Day 6: 7, Day 7: 5, Day 8: 4, Day 9: 7, Day 10: 7). The 9 Part A programs were run with JDK 21; their answers are the real output. Spring snippets are marked as not run. `check.py`: 0 problems.
- Fix made while writing: A8's explanation of the trailing-slash 404 now blames the extra empty path segment.
- `mock-02.md`: 275 lines in six rounds (warm-up, reading raw HTTP, live coding a DI container, API design, a Spring code review, six production scenarios), plus a scorecard and "after the mock". `MiniContainer` (by-type resolution, singletons, cycle path, ambiguity) and `SingletonStateLeak` were run with JDK 21. The Round 2 claim that the body is 31 bytes, not 41, was checked with Python. `check.py`: 0 problems.

### Correction: `SHOP_TAX_RATE` does reach `shop.tax-rate` (legacy name), found about 11:30 PM IST while writing Quiz 3
- **What was wrong:** Days 9 and 11, both practice sets, weak spots #36 and #44 and two flashcards said that `SHOP_TAX_RATE` is ignored for `shop.tax-rate` because it maps to `shop.tax.rate`.
- **What's true:** Spring Boot's `SystemEnvironmentPropertyMapper` tries two names for a property: the documented one (dots → `_`, dashes removed, `SHOP_TAXRATE`) and then a legacy one (dashes → `_`, `SHOP_TAX_RATE`). Its own test asserts `foo.the-bar` → `FOO_THEBAR`, `FOO_THE_BAR`. This was checked in the 2.7.x, 3.3.x and current (main) sources on 4 Dec 2026. So `SHOP_TAX_RATE` works when `SHOP_TAXRATE` isn't set, loses when it is, and on its own is also the name of `shop.tax.rate`.
- **Fixed** (every file backed up first):
  - `day-09-spring-boot-ioc-di.md`: the relaxed-binding paragraph, the `Props` program (it now tries both names; output regenerated with JDK 21), "what to notice" and the common-mistakes row;
  - `day-11-spring-boot-config.md`: the relaxed-names bullet, the common-mistakes row, interview answer 8, and scenario 7, now about `export PAYMENT_API-KEY=...`, which bash rejects as "not a valid identifier" (checked on this machine);
  - `day-09-practice-problems.md` P06 (returns `(hides LEGACY)` or `(legacy name)`): verified on 500 and 3,000 inputs, with a new planted bug (legacy name tried first) caught, and the answer mix rebalanced so "hides" is 6.6%;
  - `day-11-practice-problems.md` P04 (the legacy env name ranks just below the documented one) and P07 (`binds (legacy name)`): verified on 500 and 3,000 inputs, with two new planted bugs caught, and generators rebalanced so each new outcome is at least 5.7%;
  - weak spots #36 ("A forgotten `SHOP_TAXRATE` silently beats your `SHOP_TAX_RATE`") and #44 ("`SHOP_TAX_RATE` is ambiguous"), with new programs run with JDK 21;
  - flashcards in Day 9 and Day 11 sections (and `cards09.txt`/`cards11.txt`).
- Not changed: the Day 9 and Day 11 drafts in `scratch/backend/d09` and `d11` are the older text; the published notes are the source of truth.
- **Second part of the same correction (lower-case names):** Spring Boot's own test `getConfigurationPropertyWhenSystemEnvironmentPropertySourceShouldSupportLegacyProperty` binds the lower-case variable `test_value_lower` to `test.value-lower`, so "lower-case variable names don't bind" was wrong too. Fixed:
  - `day-21-practice-problems.md` P01: a variable now matches a property's documented or legacy name, ignoring case. Verified on 500 and 3,000 inputs; two new planted bugs (a case-sensitive lookup, no legacy name) were caught; the mix is lower case 7.3%, legacy 5.2%, ambiguous 5.5%. The intro records the late fix.
  - `day-21-docker-deploy.md`: the env-var rule paragraph now mentions the legacy name and lower-case names.
  - The Day 22 master-sheet relaxed-binding row and flashcard 426 (and `cards21.txt`).
  - A dash where a dot belongs (`SPRING_DATASOURCE-URL`) still never binds (different number of name elements), and Day 21 scenario 12 stays as it was.

### Quiz 3 and Mock interview 3 (Days 11–16), written 11:20 to 11:38 PM IST
- `quiz-03.md`: 788 lines, 31 questions (Part A: 13 output predictions, 11 Java programs run with JDK 21 and 2 SQL blocks run on SQLite; Part B: 12 short answers; Part C: 6 bugs) with a score sheet per day. `check.py`: 0 problems.
- Facts checked against sources while writing:
  - Spring Framework's `determineAutowireCandidate` (primary, then unique non-fallback, then name, then `@Priority`), matching Day 12;
  - Hibernate Validator's `AbstractEmailValidator`, which accepts `""`, so A5's `@Email` row shows ✓ for `""`, matching Day 13;
  - Spring Boot's env-var mapper, which led to the relaxed-binding correction above.
- Wording softened: A13 no longer claims Spring Security detects a too-early `requestMatchers("/**")`; it only states the documented `anyRequest()` ordering check.
- `mock-03.md`: 286 lines in six rounds plus a scorecard and "after the mock". `TxProxyDemo` (a JDK dynamic proxy with REQUIRED/REQUIRES_NEW, the default rollback rules, rollback-only with an unexpected-rollback error, and self-invocation) was run with JDK 21, and its output is in the file. `check.py`: 0 problems.

### Quiz 4 and Mock interview 4 (Days 17–22), written 11:38 to 11:43 PM IST
- `quiz-04.md`: 684 lines, 30 questions (Part A: 12 output predictions, all run with JDK 21, with A7 on the JDK's real `ThreadPoolExecutor`; Part B: 12 short answers; Part C: 6 bugs in code, YAML, a Dockerfile and an alert rule) with a score sheet per day. `check.py`: 0 problems.
- Wording fixes while writing:
  - A11's "small Deployments" now says "fewer than 4 replicas";
  - C3 now describes Spring Kafka's default `AckMode.BATCH` commit precisely;
  - A5 notes that Prometheus extrapolates `increase()` at the window edges.
- `mock-04.md`: 213 lines in six rounds plus a scorecard and "after the mock". `TokenBucket` was run with JDK 21 (a burst, a refill, capped after an idle minute, and 8 racing threads that get exactly 5 tokens). Round 2's Little's-law numbers (50/s × 55 ms ≈ 2.75 busy connections, × 210 ms ≈ 10.5) were computed in Python. One fix while writing: Round 2 used the p99 time held, but Little's law needs the mean, so the metric was relabelled.

### Spring Boot master revision page and 15-day revision plan, written 11:43 to 11:48 PM IST
- `spring-boot-master-revision.md`: 418 lines, 20 `##` sections, each with "In one line" and "Picture". `RequestJourney` (filters → dispatcher → interceptor → validation → transaction proxy → repository, plus the advice path) and `DefaultLimits` (200/s pool ceiling, 1000/s thread ceiling, 256 MiB default heap, 43.2-minute error budget, a 35 s drain against a 30 s grace period) were run with JDK 21. There's a dry-run table for the invalid request, and 12 scenarios. Every rule comes from a verified day note, including the 4 Dec relaxed-binding correction. `check.py`: 0 problems.
- `revision-plan-15-days.md`: 122 lines. `ReviewSchedule` was run with JDK 21 (first version printed duplicate entries on day 15 when re-test dates were capped; fixed with a set). Checked that every practice range it cites exists (all 22 practice sets have 10 problems) and that its scenario ids exist in the bank (A7, B7, C7, D7, E9, F7, G9, H7, I8, J8, K8, L11, M11, N15, O9 = 130). `check.py`: 0 problems.
- Links in all new revision pages (quizzes 2–4, mocks 2–4, master page, plan) were checked: every relative `.md` link resolves.
