# Backend Day 22: Master sheet and production scenarios (every Spring Boot topic from Days 1 to 21 on a few pages, the defaults you must know, Little's law, percentiles, cascading failures, error budgets, retry storms, and end-to-end production incidents)

**Goal:**
- Have **one place to revise everything** from the backend phase before an interview: one rule and one trap per topic, with a link back to the day that explains it.
- Know the **defaults** that cause most production surprises (pool sizes, timeouts, retries, shutdown, heap) without looking them up.
- Learn the **few formulas and patterns that explain most incidents**: Little's law, percentiles, how one slow dependency takes down a whole service, error budgets and retry storms.
- Practise **end-to-end incidents** that cross several days' material, and answer scenario questions the way a senior engineer does: evidence first, mitigate, fix, prevent.

**How this was verified, honestly:**
- **Spring Boot, Maven, Gradle, Docker and Kubernetes are not installed on this machine, and nothing was downloaded.** Spring snippets are shown for reference only (they start with `// not run`).
- Every default and rule in the master sheet comes from an earlier note, where it was checked against the official reference (the day is linked in each row). Nothing new is claimed without a source.
- What *was* run with JDK 21: Little's law and pool sizing on a simulated server, percentiles from a skewed latency sample, a cascading failure with and without timeouts, an error-budget burn-rate calculation, a retry storm with and without jitter, and a slow query found with SQLite's query plan. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** the first half of this note squeezes Days 1 to 21 into tables you can re-read in half an hour; the second half shows how real incidents mix several of those topics at once, and how to reason about them.
>
> **Picture:** a pilot's checklist and an accident report binder: the checklist reminds you of every switch, and the reports show what happens when two small things go wrong together.

Twenty-one days covered a lot: SQL and transactions, the web, Spring's container, MVC, configuration, proxies, validation, JPA, REST design, security, testing, observability, caching and async work, microservices, messaging and deployment. In interviews and at work, these don't show up one at a time. A real incident is usually a **chain**:
- a slow query (Day 3) holds a connection (Day 5) inside a transaction that also calls another service (Days 14 and 20);
- the pool runs out, request threads pile up (Day 10), the health check fails (Day 18), Kubernetes restarts the pods (Day 21), and the restarted pods get hit by every client's retries at once (Day 20).

To handle chains like that you need two things: **the rules of each piece** (the master sheet, sections 4 to 10) and **a way of thinking about load and failure** (sections 11 to 15: queues, percentiles, timeouts, error budgets, retries). Section 16 walks through five full incidents, and section 20 has scenario questions to practise on.

## 2. Key definitions
> **In one line:** the words used in incident reviews, on-call dashboards and senior-level interviews.
>
> **Picture:** the vocabulary card a new on-call engineer gets on day one.

| Term | Meaning in plain words |
|---|---|
| Throughput | Requests handled per second (RPS). |
| Latency | How long one request takes. Report it as percentiles, not an average. |
| p50 / p95 / p99 | The latency that 50% / 95% / 99% of requests are faster than. p99 is what your unluckiest users feel. |
| Concurrency | How many requests are in progress at the same moment. |
| Little's law | `concurrency = throughput × latency`, for any stable system: 200 RPS at 0.05 s means 10 requests in flight. |
| Saturation | A resource is fully used (all threads busy, pool empty); extra work queues up and latency climbs fast. |
| SLI / SLO | Service level indicator (what you measure, e.g. the share of requests under 300 ms) / objective (the target, e.g. 99.9% over 30 days). |
| Error budget | What the SLO allows to fail: 99.9% leaves 0.1%, about 43 minutes of full outage in 30 days. |
| Burn rate | How fast you spend the error budget: rate 1 uses it up exactly at the end of the window, rate 14.4 in about two days. |
| Cascading failure | One component's failure spreads: a slow dependency fills the callers' threads, and the callers fail too. |
| Retry storm | Many clients retrying at once multiply the load on a struggling system and stop it from recovering. |
| Mitigation | Stop the damage now (roll back, scale out, switch a flag, shed load), before you fully understand the cause. |
| Root cause | The reason it could happen at all, usually a missing safeguard rather than one bad line. |
| Postmortem | A blameless write-up: timeline, impact, causes, what went well, and actions with owners. |
| MTTD / MTTR | Mean time to detect / to recover. Good alerts shrink the first; good rollbacks and runbooks shrink the second. |

## 3. How to use this sheet, and the incident method
> **In one line:** revise with the tables (cover the right column and say the rule out loud), and in any incident or scenario question follow the same five steps: scope, evidence, mitigate, fix, prevent.
>
> **Picture:** a doctor in casualty: check what's wrong and how bad, stabilise the patient, then find the cause, then advise how to avoid coming back.

**Revising with the master sheet (sections 4 to 10):**
1. Cover the "Rule" column, read the topic, and say the rule out loud. Then do the same with "Trap".
2. Any row you can't explain in two sentences: open the linked day and reread its "In one line" and its common mistakes.
3. Add whatever trips you up to the [weak spots](revision/weak-spots.md).

**The incident method** (it's the same one the [scenario bank](revision/spring-boot-scenarios.md) uses, and it works in interviews too):

| Step | Question | What you actually do |
|---|---|---|
| 1. Scope | What exactly is broken, for whom, since when? | All endpoints or one? All pods or one? Started at a deploy, a traffic peak, a config change? |
| 2. Evidence | What do the signals say? | Dashboards (rate, errors, latency percentiles, saturation), then traces, then logs with the trace id, then thread or heap dumps. |
| 3. Mitigate | How do we stop the damage now? | Roll back the last change, scale out, turn off a feature flag, shed load, fail over. Don't debug while users suffer. |
| 4. Fix | What is the real cause, and what's the proper change? | Reproduce small, change one thing at a time, confirm with the same signal that showed the problem. |
| 5. Prevent | Why could this happen at all? | A test, an alert, a limit (timeout, pool size, queue bound), a review rule, a runbook. |

Two habits make a big difference:
- **"What changed?"** comes before any theory. Most incidents start within minutes of a deploy, a configuration change or a traffic change.
- **Look at saturation first** (threads, connections, CPU, memory, queue lengths): when a bounded resource is full, latency and errors follow, and the full resource tells you where to look.

---

## 4. Master sheet: databases and JDBC (Days 1 to 5)
> **In one line:** SQL runs in a fixed logical order, NULL is "unknown", indexes turn scans into seeks only for sargable conditions, transactions are all-or-nothing with isolation trade-offs, and JDBC code must bind values and close everything.
>
> **Picture:** the foundations of a house: invisible once the walls are up, and the cause of most cracks that appear later.

| Topic | Rule | Trap | Day |
|---|---|---|---|
| Query order | FROM → WHERE → GROUP BY → HAVING → SELECT → ORDER BY → LIMIT | an alias from SELECT used in WHERE works only in SQLite | [1](day-01-sql-basics.md) |
| NULL | only `IS NULL` tests for NULL; `COUNT(*)` counts rows, other aggregates skip NULL | `NOT IN (…, NULL)` returns no rows; use `NOT EXISTS` | [1](day-01-sql-basics.md), [2](day-02-joins-and-subqueries.md) |
| Paging order | no order without `ORDER BY`; end with a unique column | paging on a non-unique sort repeats and skips rows | [1](day-01-sql-basics.md) |
| LEFT JOIN | filters on the right table go in `ON`; count `right.key` | a `WHERE right.col = …` silently turns it into an inner join | [2](day-02-joins-and-subqueries.md) |
| Fan-out | two one-to-many joins multiply rows | `SUM` after the join double-counts; pre-aggregate each child | [2](day-02-joins-and-subqueries.md) |
| Top-N per group | `ROW_NUMBER() OVER (PARTITION BY … ORDER BY …)`, keep `rn = 1` | ties need a tie-breaker or `RANK` | [2](day-02-joins-and-subqueries.md) |
| Index use | B-tree serves `=`, ranges, `LIKE 'abc%'`, `ORDER BY`; check with `EXPLAIN` | functions, arithmetic or a leading `%` on the column force a scan | [3](day-03-indexes-and-btrees.md) |
| Composite index | `(a, b)` seeks on `a` or `a, b`, not `b` alone; equality first, range last | a range column first makes the next column useless for seeking | [3](day-03-indexes-and-btrees.md) |
| Deep paging | keyset `WHERE (created_at, id) < (?, ?)` | `OFFSET 100000` reads and throws away 100,000 rows | [3](day-03-indexes-and-btrees.md), [15](day-15-rest-best-practices.md) |
| Isolation | defaults: PostgreSQL and Oracle read committed, MySQL repeatable read, SQLite serializable | read-then-write under read committed loses updates | [4](day-04-transactions-and-isolation.md) |
| Lost update | `SET x = x - 1 WHERE x >= 1` + check the row count, or `@Version`, or `FOR UPDATE` | reading, changing in Java, writing back | [4](day-04-transactions-and-isolation.md) |
| Deadlock | lock rows in a consistent order; retry the whole transaction | retrying only the failed statement | [4](day-04-transactions-and-isolation.md) |
| Short transactions | no network calls inside a transaction | a slow remote call holds locks and a pooled connection | [4](day-04-transactions-and-isolation.md), [14](day-14-jpa-and-transactions.md) |
| PreparedStatement | values are bound, never concatenated; identifiers from allow-lists | `"… WHERE name = '" + input + "'"` is SQL injection | [5](day-05-jdbc.md) |
| Reading NULLs | `getInt` returns 0 for NULL: check `wasNull()` or use `getObject` | a missing value silently becomes 0 | [5](day-05-jdbc.md) |
| Batching | one transaction + `addBatch` (1,000 rows: 23–28 ms vs 345–575 ms in autocommit, measured on Day 5) | autocommit on every insert | [5](day-05-jdbc.md) |
| Pools | small pools, `close()` returns the connection, try-with-resources | a leaked connection; after `maximumPoolSize` leaks every request times out | [5](day-05-jdbc.md) |
| N+1 | one query for the list, then one per row | invisible in tests with 3 rows, fatal in production with 3,000 | [5](day-05-jdbc.md), [14](day-14-jpa-and-transactions.md) |

## 5. Master sheet: the web, REST and builds (Days 6, 7, 8, 10 and 15)
> **In one line:** HTTP is text with methods, status codes and headers; Spring MVC maps requests through filters, the dispatcher and converters; good REST is predictable URLs, honest status codes, paging and versioning; the build decides which jar versions actually run.
>
> **Picture:** a post office: the envelope format (HTTP), the sorting room (the dispatcher), the counter rules (REST) and the warehouse that stocks the parts (the build).

| Topic | Rule | Trap | Day |
|---|---|---|---|
| Safe and idempotent | GET, HEAD, OPTIONS are safe; PUT and DELETE are idempotent; POST and PATCH are neither | retrying a POST without an `Idempotency-Key` creates duplicates | [6](day-06-how-the-web-works.md), [15](day-15-rest-best-practices.md) |
| Status codes | 201 + `Location`, 204, 400, 401 vs 403, 404, 405 + `Allow`, 409, 412, 415, 422, 429, 5xx for server faults | 200 with an error body; 500 for a client mistake | [6](day-06-how-the-web-works.md), [13](day-13-validation-and-errors.md) |
| Conditional requests | `ETag` + `If-None-Match` → 304; `If-Match` → 412 stops lost updates | PUT without `If-Match`: the last writer silently wins | [7](day-07-mini-rest-api.md), [15](day-15-rest-best-practices.md) |
| CORS | a browser rule with an origin allow-list and an `OPTIONS` preflight | it isn't authentication; curl ignores it | [6](day-06-how-the-web-works.md), [16](day-16-security.md) |
| MVC flow | filters → `DispatcherServlet` → mapping → interceptors → argument resolution and validation → controller → converters | a filter runs before Spring MVC knows the handler | [10](day-10-spring-mvc-flow.md) |
| Mapping | literals beat `{vars}`; no path → 404; path but wrong method → 405 | a trailing slash doesn't match since Spring 6 | [10](day-10-spring-mvc-flow.md) |
| Content negotiation | the converter is chosen by `Accept` and `produces`; nothing fits → 406; unreadable body type → 415 | sending JSON without `Content-Type: application/json` | [10](day-10-spring-mvc-flow.md) |
| Controller threads | one controller instance serves every request; keep it stateless | a field that stores per-request data leaks between users | [10](day-10-spring-mvc-flow.md) |
| Thread limits | Tomcat 200 threads by default; virtual threads remove the thread limit | the database pool (10 by default) is still the real limit | [10](day-10-spring-mvc-flow.md) |
| DTOs | request DTOs stop mass assignment; response DTOs stop leaks and lazy loading | returning entities: hidden fields, N+1, `LazyInitializationException` | [15](day-15-rest-best-practices.md) |
| Paging | `page` 0-based, `size` 20 by default, capped; keyset for deep or live data | unbounded `size`; offset paging over changing data | [15](day-15-rest-best-practices.md) |
| Sorting | whitelist sort names → columns, add an `id` tie-breaker | passing `sort` straight through to the query | [15](day-15-rest-best-practices.md) |
| Versioning | additive changes by default; Spring 7 `@GetMapping(version = "1.1")` | renaming a field breaks every old client | [15](day-15-rest-best-practices.md) |
| Dependency conflicts | Maven: nearest wins; Gradle: highest wins; pin with BOMs | `NoSuchMethodError` at runtime: compiled against a newer version than the one running | [8](day-08-maven-gradle-basics.md) |
| Build safety | wrappers committed, versions pinned, checksums, reproducible builds | `-SNAPSHOT` dependencies in a release | [8](day-08-maven-gradle-basics.md) |

## 6. Master sheet: Spring's container, configuration and proxies (Days 9, 11 and 12)
> **In one line:** Spring creates and wires beans, configuration comes from an ordered list of sources, and most "magic" annotations work through proxies that only see calls coming from outside the bean.
>
> **Picture:** a theatre: the stage manager (the container) casts the actors (beans), the script comes from several drafts where the latest edit wins (configuration), and understudies (proxies) step in only when the call comes from the audience, not from backstage.

| Topic | Rule | Trap | Day |
|---|---|---|---|
| Scanning | `@Component` classes are found in the main class's package and below | a class in a sibling package is never registered | [9](day-09-spring-boot-ioc-di.md) |
| Injection | constructor injection with `final` fields; one constructor needs no `@Autowired` | field injection hides dependencies and makes tests awkward | [9](day-09-spring-boot-ioc-di.md) |
| Choosing a bean | type → qualifier → `@Primary` → non-`@Fallback` → parameter name | "required a single bean, but 2 were found" after adding a second implementation | [9](day-09-spring-boot-ioc-di.md), [12](day-12-beans-and-proxies.md) |
| Scopes | singleton by default, shared by all threads, so stateless | storing request data in a singleton field | [9](day-09-spring-boot-ioc-di.md), [12](day-12-beans-and-proxies.md) |
| Cycles | constructor cycles always fail; Boot forbids field cycles by default | "fixing" a cycle with `@Lazy` instead of redesigning | [9](day-09-spring-boot-ioc-di.md), [12](day-12-beans-and-proxies.md) |
| Auto-configuration | applies when its conditions pass and backs off when you define your own bean; `--debug` prints the report | your own `ObjectMapper` or `DataSource` silently replaces Boot's tuned one | [9](day-09-spring-boot-ioc-di.md), [12](day-12-beans-and-proxies.md) |
| Property order | command line > env vars > profile file > `application.properties`; `.properties` beats `.yml` in the same place | a forgotten environment variable overrides the file | [11](day-11-spring-boot-config.md) |
| Relaxed binding | `SPRING_DATASOURCE_URL` → `spring.datasource.url` | a dash in the variable name (`SPRING_DATASOURCE-URL`): it doesn't bind; `SHOP_TAX_RATE` for `shop.tax-rate` is only a legacy fallback that loses to `SHOP_TAXRATE` | [11](day-11-spring-boot-config.md), [21](day-21-docker-deploy.md) |
| Typed config | `@ConfigurationProperties` record + `@Validated`; `30s`, `10MB` | unknown keys (typos) are ignored silently | [11](day-11-spring-boot-config.md) |
| Profiles | `spring.profiles.active` replaces; `include` adds; the last profile wins | setting profiles inside a profile-specific document | [11](day-11-spring-boot-config.md) |
| YAML | flattened to dotted keys | unquoted `on`, `no` or `0123` change type | [11](day-11-spring-boot-config.md) |
| Proxies | CGLIB subclass by default; `@Transactional`, `@Cacheable`, `@Async`, `@PreAuthorize`, `@Retryable` all use them | self-invocation, `private` and `final` methods bypass the proxy silently | [12](day-12-beans-and-proxies.md) |
| Lifecycle | constructor → inject → `@PostConstruct` → proxy → use → `@PreDestroy` | calling a `@Transactional` method from `@PostConstruct` runs without the proxy | [12](day-12-beans-and-proxies.md) |
| `@Configuration` | full mode proxies `@Bean` method calls; prefer parameters with `proxyBeanMethods = false` | calling a `@Bean` method in lite mode creates a second instance | [12](day-12-beans-and-proxies.md) |
| Secrets | from the environment, `configtree:` mounts or a secret store | secrets committed in `application.yml` or baked into images | [11](day-11-spring-boot-config.md), [21](day-21-docker-deploy.md) |

## 7. Master sheet: validation, JPA and transactions, security (Days 13, 14 and 16)
> **In one line:** validate at the edge and answer with problem+json, keep transactions short and in the service layer with lazy fetching and DTOs, and let Spring Security's filter chain authenticate while you still check ownership of every object.
>
> **Picture:** a bank branch: the clerk checks the form is filled in properly (validation), the vault keeps every transfer all-or-nothing (transactions), and the guard checks ID at the door while the teller still checks it's your account (security).

| Topic | Rule | Trap | Day |
|---|---|---|---|
| Turning validation on | `spring-boot-starter-validation` + `@Valid @RequestBody` | annotations on the DTO with no `@Valid`: nothing is checked | [13](day-13-validation-and-errors.md) |
| Null and blank | only `@NotNull`, `@NotEmpty`, `@NotBlank` reject null; `@NotBlank` also rejects `""` and spaces | `@Size(min = 1)` and `@Email` both accept null | [13](day-13-validation-and-errors.md) |
| Nested objects | `@Valid` on the field or the type argument (`List<@Valid Line>`) | nested lines silently unchecked | [13](day-13-validation-and-errors.md) |
| Error format | RFC 9457 `ProblemDetail` from one `@RestControllerAdvice`; the closest exception type wins | stack traces or SQL in a 500 body | [13](day-13-validation-and-errors.md) |
| Entity states | managed entities are saved by dirty checking at flush; no `save()` needed | changing a detached entity and expecting an update | [14](day-14-jpa-and-transactions.md) |
| Fetching | make every association LAZY; fetch what a use case needs with a join fetch or an entity graph | `@ManyToOne` is EAGER by default; `open-in-view=true` hides N+1 | [14](day-14-jpa-and-transactions.md) |
| Rollback rules | unchecked exceptions roll back, checked ones commit | a caught exception never rolls back anything | [14](day-14-jpa-and-transactions.md) |
| Propagation | `REQUIRED` joins; `REQUIRES_NEW` suspends and takes a second connection | `REQUIRES_NEW` under load can exhaust the pool (each request holds two) | [14](day-14-jpa-and-transactions.md) |
| `UnexpectedRollbackException` | an inner `REQUIRED` failure marks the whole transaction rollback-only | catching the inner exception and expecting the outer to commit | [14](day-14-jpa-and-transactions.md) |
| Optimistic locking | `@Version` → `WHERE version = ?` → conflict → retry or 409 | no version column: lost updates under concurrency | [14](day-14-jpa-and-transactions.md) |
| Filter chain | `DelegatingFilterProxy` → `FilterChainProxy` → first matching `SecurityFilterChain` | a broad chain listed first catches requests meant for another chain | [16](day-16-security.md) |
| 401 vs 403 | 401 = not authenticated (entry point), 403 = authenticated but refused | CSRF failures show up as 403 on POST | [16](day-16-security.md) |
| Passwords | `DelegatingPasswordEncoder`, `{bcrypt}` strength 10 by default; tune to your hardware | fast hashes (MD5, SHA-256) or plain text | [16](day-16-security.md) |
| Authorisation rules | specific matchers first, `anyRequest()` last; `hasRole("X")` checks `ROLE_X` | `@PreAuthorize` on a self-called method is skipped (proxy) | [16](day-16-security.md) |
| Object ownership | check ownership on every read and write; 404 for others' records | `/orders/{id}` returns anyone's order (IDOR) | [16](day-16-security.md) |
| JWT | check the signature with an allowlisted algorithm, `exp`, `iss`, `aud`; short-lived plus refresh tokens | trusting the payload without the signature; tokens that never expire | [16](day-16-security.md) |
| CSRF | needed when cookies authenticate; never change state on GET | turning CSRF off for a cookie-based app | [16](day-16-security.md) |

## 8. Master sheet: testing, observability, caching and async work (Days 17, 18 and 19)
> **In one line:** test with the narrowest slice that proves the behaviour and real infrastructure where it matters, observe with health groups, structured logs with trace ids, metrics with percentiles and traces, and treat every cache, executor and scheduler as a bounded, proxied resource.
>
> **Picture:** a car's dashboard and service book: tests are the inspection before leaving the garage, observability is the dashboard while driving, and caches and executors are the engine parts that need limits so they don't overheat.

| Topic | Rule | Trap | Day |
|---|---|---|---|
| Test slices | `@WebMvcTest` + `MockMvcTester` + `@MockitoBean` for controllers; `@DataJpaTest` for repositories | `@SpringBootTest` for everything: slow, and context-cache misses | [17](day-17-testing.md) |
| Transactions in tests | `@DataJpaTest` rolls back each test, so call `flush()` to see constraint errors | a bug that only appears at commit is invisible | [17](day-17-testing.md) |
| Real infrastructure | Testcontainers + `@ServiceConnection` for the real database or broker | H2 hides PostgreSQL-specific SQL and locking behaviour | [17](day-17-testing.md) |
| Flaky tests | inject `Clock`, poll with Awaitility, seed randomness, unique data | `Thread.sleep` and shared static state | [17](day-17-testing.md) |
| Actuator exposure | only `health` is exposed over HTTP by default | exposing `env`, `heapdump` or `shutdown` publicly | [18](day-18-actuator-logging.md) |
| Health | worst status wins; DOWN → 503; liveness = the process only, readiness = can serve now | the database in liveness causes restart storms | [18](day-18-actuator-logging.md), [21](day-21-docker-deploy.md) |
| Logging | SLF4J + Logback, root INFO, `{}` placeholders, the exception as the last argument | string concatenation in logs; logging secrets | [18](day-18-actuator-logging.md) |
| MDC and trace ids | MDC is per thread: clear it in `finally`, copy it to other threads | trace ids missing in `@Async` and executor threads | [18](day-18-actuator-logging.md) |
| Metrics | bounded tags (URI templates, not raw URIs); histograms for percentiles | a user id as a tag explodes the number of time series | [18](day-18-actuator-logging.md) |
| Percentiles | averages hide tails; never average p99s across pods | "the average is 80 ms" while 1 user in 100 waits 3 s | [18](day-18-actuator-logging.md) |
| Tracing | W3C `traceparent`; 10% sampling by default; propagate through instrumented clients | creating your own `HttpClient` or executor breaks propagation | [18](day-18-actuator-logging.md) |
| Cache keys | one argument → itself, several → `SimpleKey`; the method name isn't part of the key | two methods sharing a cache name collide on the same key | [19](day-19-caching-scheduling-async-events.md) |
| Cache provider | Boot falls back to the Simple cache: an unbounded map with no expiry | a memory leak in production; use Caffeine with a size and TTL, or Redis | [19](day-19-caching-scheduling-async-events.md) |
| Cache correctness | evict on every write, TTL as a safety net, `sync = true` against stampedes | local caches per pod disagree after a write | [19](day-19-caching-scheduling-async-events.md) |
| `@Async` | Boot's executor: 8 core threads, unbounded queue; returns `void` or `CompletableFuture` | an unbounded queue grows until OOM; `void` methods lose exceptions | [19](day-19-caching-scheduling-async-events.md) |
| `@Scheduled` | one scheduler thread by default; runs on every pod | three pods send three emails; use ShedLock and idempotency | [19](day-19-caching-scheduling-async-events.md) |
| Transactional events | `@TransactionalEventListener` runs AFTER_COMMIT by default | must-happen side effects get lost on a crash; use an outbox | [19](day-19-caching-scheduling-async-events.md) |

## 9. Master sheet: microservices, messaging and deployment (Days 20 and 21)
> **In one line:** every remote call needs a deadline, careful retries, a breaker and a bulkhead; every message can arrive twice, late or out of order; and every deploy needs a small image, an honestly sized JVM, meaningful probes and a shutdown that finishes in-flight work.
>
> **Picture:** a fleet of delivery vans: each driver has a deadline and a plan B, parcels may be delivered twice so the recipient checks the tracking number, and vans are swapped one at a time without dropping any parcels.

| Topic | Rule | Trap | Day |
|---|---|---|---|
| Timeouts | a timeout on every call; inner timeouts shorter than outer ones; deadlines travel with the request | the callee keeps working after you time out | [20](day-20-microservices-messaging.md) |
| Retries | transient errors and idempotent calls only; capped exponential backoff with jitter; retry in one layer only | three layers of 3 retries = up to 64 attempts per request | [20](day-20-microservices-messaging.md) |
| `@Retryable` | Spring Framework 7: any exception, 3 retries, 1 s by default; keep it outside `@Transactional` | retrying inside a transaction repeats work in a doomed transaction | [20](day-20-microservices-messaging.md) |
| Circuit breaker | opens at the failure-rate threshold after the minimum number of calls; half-open trials decide | Resilience4j's default 100-call minimum never trips on low traffic | [20](day-20-microservices-messaging.md) |
| Bulkhead | cap concurrency per dependency (`@ConcurrencyLimit`, semaphore, bounded pool) | one slow dependency takes every request thread | [20](day-20-microservices-messaging.md) |
| Idempotency keys | claim atomically, store the response, replay it; 422 for a reused key with a different body | checking "seen before?" and inserting in two steps | [15](day-15-rest-best-practices.md), [20](day-20-microservices-messaging.md) |
| Kafka partitions | `partition = toPositive(murmur2(key)) % n`; order only within a partition | adding partitions moves keys and breaks per-key ordering for a while | [20](day-20-microservices-messaging.md) |
| Consumer groups | at most one consumer per partition in a group | more consumers than partitions sit idle | [20](day-20-microservices-messaging.md) |
| Delivery | commit after processing = at-least-once; make consumers idempotent | assuming "exactly once" for side effects outside Kafka | [20](day-20-microservices-messaging.md) |
| Error handling | `DefaultErrorHandler`: `FixedBackOff(0, 9)` (10 attempts), then the recoverer only logs | failed records silently dropped; configure a dead-letter topic | [20](day-20-microservices-messaging.md) |
| Outbox and sagas | write the event in the same transaction, relay it; compensate in reverse order | "save, then send" loses events on a crash | [20](day-20-microservices-messaging.md) |
| Images | layered jar, dependencies before code, JRE base, non-root, exec-form `ENTRYPOINT` | shell form swallows SIGTERM; a deleted secret still ships in a layer | [21](day-21-docker-deploy.md) |
| JVM in a container | heap is 25% of the limit by default; below 2 CPUs (or about 1792 MB) Serial GC | `OOMKilled` (137) means the whole process passed the limit, not the heap | [21](day-21-docker-deploy.md) |
| Probes | startup for slow starts, liveness = the app only, readiness = can serve now | liveness on the database restarts every pod during a database blip | [21](day-21-docker-deploy.md) |
| Shutdown | graceful by default (phase timeout 30 s); preStop sleep; grace period ≥ preStop + phase + margin | the default 30 s grace period cuts a 10 s preStop + 30 s phase | [21](day-21-docker-deploy.md) |
| Rollouts | `maxSurge`/`maxUnavailable` (25% each by default); readiness gates each step | a migration that breaks the previous version mid-rollout | [21](day-21-docker-deploy.md) |
| Releases | tag with the commit sha, promote the same digest, canary with metric gates | `latest` means different code on different nodes | [21](day-21-docker-deploy.md) |

## 10. The defaults you must know
> **In one line:** most production surprises are a default nobody chose: a pool of 10, a 30-second timeout, an unbounded queue, 25% heap, a 30-second grace period, ten silent retries.
>
> **Picture:** the factory settings of a new phone: fine for the shop display, and the first thing to check when it misbehaves at work.

Every value below was checked against the official reference in the linked day. If an interviewer asks "what's the default?", the more valuable follow-up is "and why it matters".

| Setting | Default | Why it matters | Day |
|---|---|---|---|
| Tomcat `server.tomcat.threads.max` | 200 | 200 requests at once; beyond that, requests queue | [10](day-10-spring-mvc-flow.md) |
| Tomcat `max-connections` / `accept-count` | 8192 / 100 | connections beyond these are refused | [10](day-10-spring-mvc-flow.md) |
| HikariCP `maximum-pool-size` | 10 | at most 10 requests use the database at once | [5](day-05-jdbc.md), [10](day-10-spring-mvc-flow.md) |
| HikariCP `connection-timeout` | 30 s | a request waits up to 30 s for a connection before failing | [5](day-05-jdbc.md) |
| `spring.jpa.open-in-view` | true (with a startup warning) | lazy loads in controllers and JSON; a connection held per request | [14](day-14-jpa-and-transactions.md) |
| `@ManyToOne` / `@OneToOne` fetch | EAGER | extra joins or queries nobody asked for | [14](day-14-jpa-and-transactions.md) |
| `@Transactional` propagation / rollback | `REQUIRED` / unchecked exceptions only | checked exceptions commit partial work | [14](day-14-jpa-and-transactions.md) |
| Spring Data paging | `page` 0, `size` 20, `max-page-size` 2000 | clients can ask for 2,000 rows per page unless you lower it | [15](day-15-rest-best-practices.md) |
| Root log level | INFO | DEBUG in production floods disks and costs money | [18](day-18-actuator-logging.md) |
| Actuator web exposure | `health` only | everything else must be exposed (and secured) on purpose | [18](day-18-actuator-logging.md) |
| Trace sampling | 10% | a single failing request may have no trace | [18](day-18-actuator-logging.md) |
| bcrypt strength | 10 | tune so one check costs real time on your hardware | [16](day-16-security.md) |
| Cache provider (nothing configured) | Simple: unbounded, no expiry, stores null | grows forever; stale data never expires | [19](day-19-caching-scheduling-async-events.md) |
| `@Async` executor | 8 core threads, unbounded queue | a slow consumer grows the queue until OOM | [19](day-19-caching-scheduling-async-events.md) |
| Scheduler threads | 1 | one slow job delays every other scheduled job | [19](day-19-caching-scheduling-async-events.md) |
| `@Retryable` (Spring Framework 7) | any exception, 3 retries, 1 s delay | retries non-transient errors unless you narrow `includes` | [20](day-20-microservices-messaging.md) |
| Resilience4j circuit breaker | 50% failures, window 100, minimum 100 calls, 60 s open | rarely trips on low-traffic dependencies | [20](day-20-microservices-messaging.md) |
| Spring Kafka `DefaultErrorHandler` | `FixedBackOff(0, 9)`: 10 attempts, no wait, then log | failed records are dropped after a log line | [20](day-20-microservices-messaging.md) |
| Kafka `auto.offset.reset` | latest | a brand-new consumer group skips existing messages | [20](day-20-microservices-messaging.md) |
| Graceful shutdown phase | on, 30 s (`spring.lifecycle.timeout-per-shutdown-phase`) | must fit inside the platform's grace period | [21](day-21-docker-deploy.md) |
| Kubernetes `terminationGracePeriodSeconds` | 30 s, then SIGKILL | preStop + shutdown longer than this get killed (137) | [21](day-21-docker-deploy.md) |
| JVM `MaxRAMPercentage` | 25% | a 1 GiB container gets a 256 MB heap | [21](day-21-docker-deploy.md) |
| JVM collector with < 2 CPUs or < ~1792 MB | Serial GC | long single-threaded pauses under load | [21](day-21-docker-deploy.md) |
| Deployment `maxSurge` / `maxUnavailable` | 25% / 25% | capacity can drop by a quarter during a rollout | [21](day-21-docker-deploy.md) |

---

## 11. How it works inside: Little's law and sizing pools
> **In one line:** the average number of requests in flight equals throughput times latency, so a pool of 10 connections with 50 ms queries serves at most 200 queries per second, and anything above that queues until requests time out.
>
> **Picture:** a car wash with 10 bays and a 5-minute wash: it can't wash more than 2 cars a minute, however long the queue on the street gets.

**Little's law:** for any stable system, `L = λ × W`: the average number of items inside (L) equals the arrival rate (λ) times the average time each spends inside (W). It needs no assumptions about the traffic pattern, which is why it's so useful:
- **Concurrency from metrics:** 300 requests per second at 0.2 s average latency means **60 requests in flight**. If Tomcat has 200 threads, you're at 30% of them.
- **Pool size from database time:** if each request spends 20 ms holding a connection and you serve 300 requests per second, on average **300 × 0.02 = 6 connections** are busy. A pool of 10 gives headroom; a pool of 100 only lets more queries fight inside the database.
- **The ceiling:** a pool of `k` connections with a hold time of `t` can't serve more than `k / t` per second. With the defaults (10 connections) and 50 ms per request, that's **200 per second**. Above that, the queue grows without limit, and every waiting request holds a Tomcat thread.

**Dry run: a pool of 2 connections, one request every 10 ms (100 per second), each holding a connection for 25 ms.** The pool's ceiling is 2 / 0.025 s = 80 per second, which is less than 100, so waits keep growing:

| Request | Arrives (ms) | First free connection at | Starts | Waits (ms) | Ends |
|---|---|---|---|---|---|
| 1 | 0 | 0 | 0 | 0 | 25 |
| 2 | 10 | 0 | 10 | 0 | 35 |
| 3 | 20 | 25 | 25 | 5 | 50 |
| 4 | 30 | 35 | 35 | 5 | 60 |
| 5 | 40 | 50 | 50 | 10 | 75 |
| 6 | 50 | 60 | 60 | 10 | 85 |

Every two requests the wait grows by 5 ms. After a minute it's seconds; after a few minutes requests hit the 30 s `connection-timeout` and fail. **Nothing is broken; there's just more work than capacity.** The fixes are to make each request hold the connection for less time (faster queries, no remote calls inside transactions), to add capacity where the database can take it, or to shed load early.

The program simulates a server whose requests each need a connection from a pool of 10 for 50 ms (first-come, first-served). It checks Little's law with no pool limit, then runs 60 seconds of traffic at three rates.

```java
import java.util.*;                                                             // PriorityQueue

public class LittlesLaw {                                                       // queues, pools and latency
    static String run(int rps, int pool, int holdMs, int seconds) {             // simulate a fixed arrival rate
        PriorityQueue<Long> free = new PriorityQueue<>();                       // when each connection becomes free (µs)
        for (int i = 0; i < pool; i++) free.add(0L);                            // all free at the start
        long gap = 1_000_000L / rps, n = (long) rps * seconds;                  // µs between arrivals, total requests
        long totalLatency = 0, maxWait = 0, busyTime = 0;                       // statistics
        for (long i = 0; i < n; i++) {                                          // each request in arrival order
            long arrive = i * gap;                                              // evenly spaced arrivals
            long start = Math.max(arrive, free.poll());                         // wait for the earliest free connection
            long end = start + holdMs * 1000L;                                  // hold it for the query time
            free.add(end);                                                      // the connection is busy until then
            totalLatency += end - arrive; maxWait = Math.max(maxWait, start - arrive); // waiting + working
            busyTime += holdMs * 1000L;                                         // connection time used
        }                                                                       // end requests
        double avgMs = totalLatency / (double) n / 1000;                        // average latency in ms
        double util = 100.0 * busyTime / (pool * (double) n * gap);             // % of pool capacity demanded (over 100 = overload)
        return String.format("%3d req/s: pool demand %5.1f%%, avg latency %8.1f ms, worst wait %6.1f s, in flight (L = λW) %6.1f", // summary
                rps, util, avgMs, maxWait / 1e6, rps * avgMs / 1000);           // Little's law from the measured W
    }                                                                           // end run

    public static void main(String[] args) {                                    // three experiments
        int[] counts = new int[2000];                                           // requests in flight per ms, no pool limit
        for (int a = 0; a < 1000; a += 5) for (int t = a; t < a + 50; t++) counts[t]++; // 200/s for 1 s, 50 ms each
        double sum = 0; for (int t = 200; t < 1000; t++) sum += counts[t];      // steady part only
        System.out.printf("no limit: 200/s x 0.050 s = %.1f expected, %.1f measured in flight%n", 200 * 0.05, sum / 800); // L = λW
        System.out.println("pool of 10, 50 ms per request, 60 s of traffic:");  // ceiling = 10 / 0.05 = 200/s
        for (int rps : new int[]{150, 200, 250}) System.out.println(run(rps, 10, 50, 60)); // under, at and over the ceiling
        System.out.println("same 250 req/s, queries tuned to 30 ms:");          // shorter hold time
        System.out.println(run(250, 10, 30, 60));                               // the queue disappears
    }                                                                           // end main
}                                                                               // end class
```

```text
no limit: 200/s x 0.050 s = 10.0 expected, 10.0 measured in flight
pool of 10, 50 ms per request, 60 s of traffic:
150 req/s: pool demand  75.0%, avg latency     50.0 ms, worst wait    0.0 s, in flight (L = λW)    7.5
200 req/s: pool demand 100.0%, avg latency     50.0 ms, worst wait    0.0 s, in flight (L = λW)   10.0
250 req/s: pool demand 125.0%, avg latency   7545.0 ms, worst wait   15.0 s, in flight (L = λW) 1886.3
same 250 req/s, queries tuned to 30 ms:
250 req/s: pool demand  75.0%, avg latency     30.0 ms, worst wait    0.0 s, in flight (L = λW)    7.5
```

What the output shows:
- With no limit, the measured number in flight matches `λ × W` exactly.
- At 150 and 200 requests per second, latency stays at the query time (200 is exactly the ceiling: 100% demand, no queue only because arrivals are perfectly even; real traffic is bursty, so plan for well under 100%). At **250**, 125% of the ceiling, the worst wait reaches about **15 seconds** after one minute and keeps growing: nothing failed, the queue simply never drains.
- Making the query faster (30 ms) fixes it without any new hardware: the ceiling becomes 10 / 0.03 ≈ 333 per second.
- The last column applies Little's law to the measured latency: at 250 per second about 1,900 requests are in flight, far more than Tomcat's 200 threads. On a real server the extra requests would wait in Tomcat's queues instead, and clients would time out and retry.

## 12. How it works inside: percentiles, tails and fan-out
> **In one line:** an average hides the slow requests, p99 shows what the unluckiest 1% feel, p99s can't be averaged across pods, and a page that calls ten services is slow whenever any one of them is.
>
> **Picture:** a bus that's "on average" 3 minutes late: most days it's on time, but once a week it's 40 minutes late, and that's the day you miss the interview.

How a percentile is computed (the *nearest-rank* method): sort the values; the p-th percentile is the value at position `⌈p/100 × n⌉` (counting from 1).

**Dry run with 10 latencies (ms): 12, 15, 18, 20, 22, 25, 30, 40, 90, 1500:**

| Statistic | Position | Value | What it says |
|---|---|---|---|
| Average | sum 1772 / 10 | 177.2 ms | nobody actually waited 177 ms |
| p50 (median) | ⌈0.5 × 10⌉ = 5 | 22 ms | a typical request |
| p90 | ⌈0.9 × 10⌉ = 9 | 90 ms | 1 in 10 is slower than this |
| p99 | ⌈0.99 × 10⌉ = 10 | 1500 ms | the slow tail |

Three facts follow, and the program shows all three on a bigger sample:
1. **The average is pulled by the tail** but describes nobody.
2. **You can't average percentiles.** The p99 of all traffic is not the average of each pod's p99, because the pods serve different amounts of traffic. Combine histograms (`histogram_quantile` over summed buckets, Day 18) instead.
3. **Fan-out makes the tail common.** If a page calls 10 services in parallel and each is slow for 1% of calls, the page is slow whenever *any* of them is: `1 − 0.99¹⁰ ≈ 9.6%` of page loads.

```java
import java.util.*;                                                             // lists and sorting

public class Percentiles {                                                      // what averages hide
    static long pct(List<Long> sorted, double p) {                              // nearest-rank percentile
        int rank = (int) Math.ceil(p / 100 * sorted.size());                    // 1-based position
        return sorted.get(Math.max(rank, 1) - 1);                               // the value at that position
    }                                                                           // end pct

    static List<Long> sample(int n, int slowEvery, long slowMs, long base) {    // deterministic latencies
        List<Long> out = new ArrayList<>();                                     // one value per request
        for (int i = 0; i < n; i++) out.add(i % slowEvery == 0 ? slowMs : base + (i * 37 % 41)); // a few slow, the rest vary a little
        Collections.sort(out); return out;                                      // sorted for percentiles
    }                                                                           // end sample

    static String describe(String name, List<Long> s) {                         // summary line
        double avg = s.stream().mapToLong(Long::longValue).average().orElse(0); // the mean
        return String.format("%-9s n=%5d avg=%6.1f p50=%4d p95=%4d p99=%4d max=%4d", name, s.size(), avg, // statistics
                pct(s, 50), pct(s, 95), pct(s, 99), s.get(s.size() - 1));       // percentiles and max
    }                                                                           // end describe

    public static void main(String[] args) {                                    // three lessons
        List<Long> a = sample(9000, 1000, 1200, 20);                            // pod A: busy and fast (9 slow calls)
        List<Long> b = sample(1000, 20, 1500, 40);                              // pod B: quiet, slow node (50 slow calls)
        List<Long> all = new ArrayList<>(a); all.addAll(b); Collections.sort(all); // the real combined traffic
        System.out.println(describe("pod A", a));                               // looks great
        System.out.println(describe("pod B", b));                               // looks bad
        System.out.println(describe("combined", all));                          // what users feel
        System.out.printf("average of the two p99s = %d ms, true p99 = %d ms%n", (pct(a, 99) + pct(b, 99)) / 2, pct(all, 99)); // wrong vs right
        for (int fan : new int[]{1, 5, 10, 50})                                 // calls per page
            System.out.printf("page calling %2d services (each slow 1%%): %4.1f%% of pages hit a slow call%n", fan, 100 * (1 - Math.pow(0.99, fan))); // tail at scale
    }                                                                           // end main
}                                                                               // end class
```

```text
pod A     n= 9000 avg=  41.2 p50=  40 p95=  58 p99=  60 max=1200
pod B     n= 1000 avg= 132.1 p50=  61 p95=  80 p99=1500 max=1500
combined  n=10000 avg=  50.3 p50=  42 p95=  62 p99=  79 max=1500
average of the two p99s = 780 ms, true p99 = 79 ms
page calling  1 services (each slow 1%):  1.0% of pages hit a slow call
page calling  5 services (each slow 1%):  4.9% of pages hit a slow call
page calling 10 services (each slow 1%):  9.6% of pages hit a slow call
page calling 50 services (each slow 1%): 39.5% of pages hit a slow call
```

What to take from it:
- Pod A's p99 is fast and pod B's is slow; their average (somewhere in the middle) is neither the truth nor useful. The combined p99 is what an SLO should use.
- The combined average (about 50 ms) says nothing about the requests that take over a second. Even the true p99 (79 ms) misses them here: only 59 of 10,000 requests (0.59%) are slow, so they hide above p99. Watch p99.9 and the maximum too, or count requests over an SLO threshold.
- With fan-out, a 1% tail per service becomes a 10% tail per page at 10 calls and 40% at 50 calls. That's why services that are called in fan-out need tight p99s, timeouts and sometimes hedged requests.

## 13. How it works inside: a cascading failure, and how timeouts and bulkheads stop it
> **In one line:** when a dependency becomes slow, every call to it holds a request thread for as long as it waits, so without a timeout the threads run out and even endpoints that never call the dependency start failing; a timeout limits the damage and a bulkhead confines it.
>
> **Picture:** one slow checkout lane at a supermarket where every trolley that enters can't leave: soon every lane is full of trolleys waiting for that one cashier, and people who only want a newspaper can't get in.

Day 20 explained timeouts, circuit breakers and bulkheads one by one. The program shows why they matter *together*. Service A has **20 request threads** and two endpoints, each getting 50 requests per second:
- `/catalog`: 30 ms of local work; it never calls anything else.
- `/checkout`: calls service B, which normally answers in 50 ms. **At t = 2 s, B becomes slow (5 s per call)** and stays slow.

A request that finds no free thread is rejected (503). Three versions of service A are compared over 10 seconds:
1. **No timeout** on the call to B.
2. **A 300 ms timeout:** a call to B gives up after 300 ms and `/checkout` returns an error.
3. **The timeout plus a bulkhead of 5:** at most 5 calls to B at once; extra `/checkout` requests get an immediate fallback ("try again later") without waiting.

```java
import java.util.*;                                                             // lists

public class Cascade {                                                          // one slow dependency, three designs
    static String run(String label, long timeoutMs, int bulkhead) {             // simulate 10 s of traffic
        long[] busyUntil = new long[20];                                        // when each request thread is free again
        List<Long> bCalls = new ArrayList<>();                                  // end times of calls to B in progress
        int catOk = 0, catRejected = 0, coOk = 0, coTimeout = 0, coFallback = 0, coRejected = 0; // counters after B slows down
        for (long t = 0; t < 10_000; t += 10) {                                 // a request every 10 ms, alternating endpoints
            boolean checkout = (t / 10) % 2 == 0;                               // even slots: /checkout, odd slots: /catalog
            final long now = t;                                                 // for the lambda
            bCalls.removeIf(end -> end <= now);                                 // finished calls leave the bulkhead
            int thread = -1;                                                    // find a free request thread
            for (int i = 0; i < busyUntil.length; i++) if (busyUntil[i] <= t) { thread = i; break; } // first free one
            boolean counted = t >= 2000;                                        // only count after B becomes slow
            if (thread < 0) {                                                   // no thread: Tomcat-style rejection
                if (counted) { if (checkout) coRejected++; else catRejected++; } // 503
                continue;                                                       // next request
            }                                                                   // end rejection
            if (!checkout) { busyUntil[thread] = t + 30; if (counted) catOk++; continue; } // 30 ms of local work only
            if (bulkhead > 0 && bCalls.size() >= bulkhead) { if (counted) coFallback++; continue; } // instant fallback, thread freed at once
            long bLatency = t < 2000 ? 50 : 5000;                               // B's response time
            long held = Math.min(bLatency, timeoutMs);                          // how long the thread waits
            busyUntil[thread] = t + held; bCalls.add(t + held);                 // thread and bulkhead slot both busy
            if (counted) { if (bLatency <= timeoutMs) coOk++; else coTimeout++; } // success or a fast failure
        }                                                                       // end time
        return String.format("%-22s catalog ok %3d, rejected %3d | checkout ok %3d, timeout %3d, fallback %3d, rejected %3d", // summary
                label, catOk, catRejected, coOk, coTimeout, coFallback, coRejected); // after t = 2 s
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare the three designs
        System.out.println("after B slows down (t = 2..10 s; 400 requests per endpoint):"); // header
        System.out.println(run("no timeout", Long.MAX_VALUE, 0));               // threads pile up behind B
        System.out.println(run("timeout 300 ms", 300, 0));                      // threads held 300 ms each
        System.out.println(run("timeout + bulkhead 5", 300, 5));                // at most 5 threads on B
    }                                                                           // end main
}                                                                               // end class
```

```text
after B slows down (t = 2..10 s; 400 requests per endpoint):
no timeout             catalog ok  18, rejected 382 | checkout ok  40, timeout   0, fallback   0, rejected 360
timeout 300 ms         catalog ok 400, rejected   0 | checkout ok   0, timeout 400, fallback   0, rejected   0
timeout + bulkhead 5   catalog ok 400, rejected   0 | checkout ok   0, timeout 135, fallback 265, rejected   0
```

How to read it:
- **No timeout:** `/catalog` never calls B, yet 382 of its 400 requests are rejected. Within half a second all 20 threads are waiting for B (5 s each), so the failure **cascaded** from B to the whole of A. Only 40 checkouts succeed, each after 5 seconds. A's own callers now see A as down, and so on up the chain.
- **Timeout only:** each `/checkout` thread is held for 300 ms instead of 5 s. By Little's law that's 50 per second × 0.3 s = 15 threads, plus 50 × 0.03 = 1.5 for `/catalog`: 16.5 of 20, so here everything still gets a thread. But only about 3 threads are spare: a 25% traffic bump, or a slightly longer timeout, and `/catalog` starts losing requests again. Every checkout also fails, after making its users wait 300 ms.
- **Timeout + bulkhead:** at most 5 threads ever wait for B. Most checkouts get an instant fallback, and **`/catalog` is safe however much checkout traffic arrives**. A circuit breaker (Day 20) goes one step further and stops calling B at all for a while, which also gives B room to recover.
- The numbers were cross-checked with an independent Python version of the same model.

## 14. How it works inside: SLOs, error budgets and burn-rate alerts
> **In one line:** an SLO of 99.9% leaves a budget of 0.1% failures per 30 days, the burn rate says how fast an incident is spending it, and alerting on fast burn over both a long and a short window pages you for real problems and stays quiet for blips.
>
> **Picture:** a monthly data allowance on a phone: you don't panic about one big download, but if you're using a day's allowance every hour, you need to act now.

The numbers, for an SLO of **99.9% of requests succeed over 30 days**:
- **Error budget** = 0.1% of requests. At 1,000,000 requests per day that's 30,000 failed requests per 30 days, or about **43 minutes** of total outage.
- **Burn rate** = (current error rate) / (budget rate). An error rate of 0.1% is burn rate 1: the budget lasts exactly 30 days. An error rate of 5% is burn rate 50: the budget is gone in 30 days / 50 ≈ **14.4 hours**.
- **Alerting on burn rate** (from Google's SRE Workbook, "Alerting on SLOs", read on 4 Dec 2026): **page** when 2% of the budget is spent in 1 hour (burn rate **14.4**) or 5% in 6 hours (burn rate **6**); **open a ticket** when 10% is spent in 3 days (burn rate **1**). Each long window also gets a **short window of 1/12 its length** (5 minutes for 1 hour), and both must be over the threshold, so the alert stops soon after the errors stop.

**Dry run: what one incident costs** (1,000,000 requests a day, SLO 99.9%, budget 30,000 failures):

| Incident | Error rate | Burn rate | Duration | Failed requests | Budget used |
|---|---|---|---|---|---|
| Bad deploy, rolled back | 5% | 50 | 20 min | 1,000,000 / 1440 × 20 × 0.05 ≈ 694 | 2.3% |
| Full outage | 100% | 1000 | 10 min | ≈ 6,944 | 23.1% |
| Slow leak of errors | 0.3% | 3 | 3 days | 3,000,000 × 0.003 = 9,000 | 30% |

The quiet 0.3% leak costs more than the dramatic 20-minute bad deploy, and only a slow-burn ticket alert catches it.

The program replays the SRE Workbook's own example, **15% errors for 10 minutes**, minute by minute, and evaluates the 1-hour/5-minute page at burn rate 14.4.

```java
public class BurnRate {                                                         // multiwindow, multi-burn-rate alerting
    static double avg(double[] err, int end, int window) {                      // average error rate over the last `window` minutes
        double sum = 0; int n = 0;                                              // running totals
        for (int m = Math.max(0, end - window + 1); m <= end; m++) { sum += err[m]; n++; } // minutes in the window
        return sum / window;                                                    // missing history counts as 0 errors
    }                                                                           // end avg

    public static void main(String[] args) {                                    // the workbook's example
        double slo = 0.999, budget = 1 - slo, threshold = 14.4 * budget;        // page when both windows exceed 1.44% errors
        double[] err = new double[120];                                         // per-minute error rates for 2 hours
        for (int m = 10; m < 20; m++) err[m] = 0.15;                            // 15% errors from minute 10 to 19
        Integer longOn = null, longOff = null, shortOff = null, pageOn = null, pageOff = null; // first minutes of each change
        for (int m = 0; m < 120; m++) {                                         // evaluate every minute
            boolean longHot = avg(err, m, 60) > threshold, shortHot = avg(err, m, 5) > threshold; // the two windows
            if (longHot && longOn == null) longOn = m;                          // 1-hour window crosses
            if (!longHot && longOn != null && longOff == null) longOff = m;     // 1-hour window drops back
            if (!shortHot && m > 10 && shortOff == null) shortOff = m;          // 5-minute window drops back
            boolean page = longHot && shortHot;                                 // both must agree
            if (page && pageOn == null) pageOn = m;                             // alert starts
            if (!page && pageOn != null && pageOff == null) pageOff = m;        // alert stops
        }                                                                       // end minutes
        System.out.printf("threshold: error rate > %.2f%% (burn rate 14.4 x budget %.1f%%)%n", threshold * 100, budget * 100); // 1.44%
        System.out.println("errors: 15% from minute 10 to minute 19");          // the incident
        System.out.println("1-hour window over threshold from minute " + longOn + " until minute " + longOff); // long window alone
        System.out.println("5-minute window back under threshold at minute " + shortOff); // short window recovers fast
        System.out.println("page fires at minute " + pageOn + " and stops at minute " + pageOff); // what the on-call engineer sees
        double spent = 10 * 0.15 / (30 * 24 * 60 * budget) * 100;               // failed share of a 30-day budget
        System.out.printf("budget spent by the incident: %.2f%% of 30 days%n", spent); // cost
    }                                                                           // end main
}                                                                               // end class
```

```text
threshold: error rate > 1.44% (burn rate 14.4 x budget 0.1%)
errors: 15% from minute 10 to minute 19
1-hour window over threshold from minute 15 until minute 74
5-minute window back under threshold at minute 24
page fires at minute 15 and stops at minute 24
budget spent by the incident: 3.47% of 30 days
```

This matches the Workbook's description: the long window crosses the threshold about 5 minutes after the errors start (here in the 6th minute of errors, because 15% × 6/60 = 1.5% is the first average above 1.44%), and on its own it would keep the alert firing for almost an hour after the errors stopped (until minute 74). With the 5-minute window added, the page stops 5 minutes after the errors end. The 10-minute incident cost 3.47% of the month's budget: 10 minutes × 15% = 1.5 "full-outage minutes" out of 43.2.

## 15. How it works inside: retry storms and why jitter matters
> **In one line:** when a service comes back after an outage, clients that retry on a fixed schedule all return at the same moment and knock it over again; exponential backoff with random jitter spreads them out so the service can recover.
>
> **Picture:** a shop that reopens after a power cut: if everyone who was turned away comes back at exactly 10:00, the door jams again; if they drift back over the next half hour, everyone gets served.

The model: **1,000 clients** each make one request at t = 0. The server is **down for the first 5 seconds**, then serves at most **50 requests per 100 ms** (500 per second). Requests beyond capacity get a fast 503. Overload also costs work: when more than twice the capacity arrives in a tick, the server only completes half of its normal 50 (time is wasted rejecting and timing out). Each failed client retries:
- **Fixed 1 s:** retry exactly 1 s later.
- **Exponential:** wait 100 ms × 2^attempt, capped at 3.2 s, the same for everyone.
- **Exponential + full jitter:** wait a random time between 0 and that value (seeded, so the run is repeatable).

```java
import java.util.*;                                                             // lists and Random

public class RetryStorm {                                                       // recovery after an outage
    static String run(String mode) {                                            // simulate 1,000 clients
        int clients = 1000, cap = 50, downTicks = 50;                           // 100 ms ticks; down for 5 s
        Random rnd = new Random(42);                                            // repeatable jitter
        List<List<Integer>> due = new ArrayList<>();                            // per tick: clients sending a request
        for (int t = 0; t < 2000; t++) due.add(new ArrayList<>());              // 200 s of ticks
        int[] attempts = new int[clients];                                      // attempts made per client
        for (int c = 0; c < clients; c++) due.get(0).add(c);                    // everyone tries at t = 0
        int done = 0, sent = 0, peak = 0, lastTick = -1;                        // results
        for (int t = 0; t < 2000 && done < clients; t++) {                      // each tick
            List<Integer> now = due.get(t); sent += now.size(); if (t >= downTicks) peak = Math.max(peak, now.size()); // load this tick, peak after recovery
            int capacity = t < downTicks ? 0 : now.size() > 2 * cap ? cap / 2 : cap; // down, overloaded, or normal
            for (int i = 0; i < now.size(); i++) {                              // in arrival order
                int c = now.get(i);                                             // this client
                if (i < capacity) { done++; lastTick = t; continue; }           // served
                attempts[c]++;                                                  // failed: plan a retry
                int delay = switch (mode) {                                     // ticks to wait
                    case "fixed 1 s" -> 10;                                     // everyone in lockstep
                    case "exponential" -> Math.min(32, 1 << Math.min(attempts[c] - 1, 5)); // 1, 2, 4 ... 32 ticks
                    default -> 1 + rnd.nextInt(Math.min(32, 1 << Math.min(attempts[c] - 1, 5))); // random in [1, cap]
                };                                                              // end switch
                if (t + delay < 2000) due.get(t + delay).add(c);                // schedule the retry
            }                                                                   // end clients
        }                                                                       // end ticks
        return String.format("%-28s all served after %5.1f s, %5d requests sent, peak after restart %4d per 100 ms", // summary
                mode, (lastTick + 1) / 10.0, sent, peak);                       // recovery time and amplification
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare retry policies
        System.out.println("1,000 clients, server down for 5 s, then 50 per 100 ms (half when overloaded):"); // setup
        for (String m : List.of("fixed 1 s", "exponential", "exponential + full jitter")) System.out.println(run(m)); // three policies
        System.out.println("ideal (no overload, perfect spreading):  all served after   7.0 s");   // 5 s down + 1,000 / 500 per s
    }                                                                           // end main
}                                                                               // end class
```

```text
1,000 clients, server down for 5 s, then 50 per 100 ms (half when overloaded):
fixed 1 s                    all served after  42.1 s, 25400 requests sent, peak after restart 1000 per 100 ms
exponential                  all served after 124.8 s, 26400 requests sent, peak after restart 1000 per 100 ms
exponential + full jitter    all served after   8.7 s,  8544 requests sent, peak after restart   61 per 100 ms
ideal (no overload, perfect spreading):  all served after   7.0 s
```

How to read it:
- **Fixed 1 s:** when the server comes back, all 1,000 clients arrive in the same 100 ms. That's far over capacity, so the server only completes 25. The other 975 return together one second later, and the same thing happens again. It takes 42 seconds and 25,400 requests (25 times the real work) to serve everyone.
- **Exponential without jitter is even worse here (125 s):** everyone still moves in lockstep, and the waits grow, so each overloaded wave is followed by a long idle gap. Backoff alone reduces load on the server, but without randomness it doesn't break up the herd.
- **Exponential with full jitter:** clients spread out, at most 61 arrive in any 100 ms after the restart, and everyone is served in 8.7 s, close to the ideal 7.0 s, with far fewer requests.
- The real-world versions of this are a whole fleet reconnecting after a deploy, cache entries that all expire at the same second (Day 19's stampede), and cron jobs scheduled on the hour on every pod. The cures are the same: jitter, a retry budget (at most a few retries, and only for transient errors), a circuit breaker on the client side, and a server that sheds load cheaply.
- The two non-random policies were cross-checked with an independent Python version (42.1 s and 25,400 requests; 124.8 s and 26,400). The jittered run uses Java's seeded `Random`, so it is reproducible here but not across languages.

---

## 16. Production incidents, end to end
> **In one line:** five realistic incidents, each a chain across several days' material, told the way a postmortem is written: what people saw, what the signals said, the chain of causes, how it was mitigated, the proper fix, and what prevents it next time.
>
> **Picture:** an accident investigator's binder: no single broken part, but a sequence of small gaps that lined up on one bad day.

Times are examples in IST. Each incident ends with the days to reread.

### Incident 1: the sale-day checkout that took 8 seconds
- **What people saw:** 10:02 a sale starts. 10:06 checkout p99 goes from 300 ms to 8 s; at 10:09 errors appear: "Connection is not available, request timed out after 30000ms".
- **Signals:** Hikari `active` connections pinned at 10 of 10 and `pending` in the hundreds; database CPU at 90%; traces show `GET /orders/recent` spending 1.2 s in one SQL statement; that endpoint was added in yesterday's release (a "your recent orders" widget on the checkout page).
- **The chain:**
  1. The new query filters on `customer_id` and sorts by `created_at`, with no index for it, so every call **scans the whole orders table** (Day 3).
  2. Each call holds a pooled connection for 1.2 s instead of a few ms. By Little's law, 40 calls a second × 1.2 s = 48 connections needed; the pool has 10 (Day 5, and section 11 above).
  3. Checkout's own short queries now wait for connections too, up to the 30 s `connection-timeout`, and Tomcat threads pile up behind them (Day 10).
  4. Someone scales the service from 4 to 12 pods. The database now gets 3 times as many concurrent scans and gets slower for everyone.
- **Mitigate:** 10:14 turn off the widget with its feature flag (the right first step, rather than debugging live); scale back to 4 pods; p99 recovers within a minute.
- **Fix:** an index that serves the filter and the sort, checked with the query plan below; the widget's query moved to a read replica; a 2 s statement timeout for that endpoint.
- **Prevent:** an `EXPLAIN` check in review for every new query; a load test of new endpoints with production-like data volumes; alerts on Hikari pending connections and on database CPU; a runbook line: "don't scale out the app when the database is the bottleneck".

```sql
-- db: empty
CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER NOT NULL, created_at TEXT NOT NULL, total_cents INTEGER NOT NULL); -- the hot table
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 20000) -- 20,000 orders
INSERT INTO orders SELECT i, i % 2000, printf('2026-11-%02d %02d:00', 1 + i % 30, i % 24), 100 + i % 900 FROM n; -- 2,000 customers, 10 orders each
EXPLAIN QUERY PLAN SELECT id, total_cents FROM orders WHERE customer_id = 42 ORDER BY created_at DESC, id DESC LIMIT 5; -- the new widget's query
CREATE INDEX idx_orders_customer_created ON orders (customer_id, created_at); -- equality column first, sort column second
EXPLAIN QUERY PLAN SELECT id, total_cents FROM orders WHERE customer_id = 42 ORDER BY created_at DESC, id DESC LIMIT 5; -- the same query again
SELECT id, created_at, total_cents FROM orders WHERE customer_id = 42 ORDER BY created_at DESC, id DESC LIMIT 3; -- the answer itself
```

```text
id  parent  notused  detail
--  ------  -------  ----------------------------
4   0       0        SCAN orders
19  0       0        USE TEMP B-TREE FOR ORDER BY

id  parent  notused  detail
--  ------  -------  ---------------------------------------------------------------------
5   0       0        SEARCH orders USING INDEX idx_orders_customer_created (customer_id=?)

id     created_at        total_cents
-----  ----------------  -----------
16042  2026-11-23 10:00  842
10042  2026-11-23 10:00  242
4042   2026-11-23 10:00  542
```

Before the index: `SCAN orders` plus a temporary B-tree to sort, for every call. After: `SEARCH … USING INDEX` and no sort step, because the index already holds each customer's orders in `created_at` order (and SQLite's index entries end with the row id, which serves the `id` tie-breaker). Reread: [Day 3](day-03-indexes-and-btrees.md), [Day 5](day-05-jdbc.md), [Day 10](day-10-spring-mvc-flow.md), [Day 18](day-18-actuator-logging.md).

### Incident 2: customers charged twice
- **What people saw:** support tickets: "I was charged twice for one order". Finance finds 212 duplicate charges over two days.
- **Signals:** in the payments table, pairs of `CAPTURE` rows for the same order a few seconds apart; traces for those orders show a payment call that timed out after 2 s on the client, then a retry that succeeded; the payment provider's dashboard shows **both** calls succeeded.
- **The chain:**
  1. The payment provider got slow (p99 about 2.5 s) during a busy hour.
  2. The order service's client had a 2 s timeout and `@Retryable` with the default settings: any exception, 3 retries (Day 20). A timeout only means "I stopped waiting", not "it didn't happen".
  3. The capture call had no idempotency key, so the provider treated the retry as a new payment (Days 15 and 20).
  4. The payments table had no unique rule on `(order_id, kind)`, so the second row was stored without complaint (Day 4).
- **Mitigate:** turn off retries for the capture call; run a reconciliation query (below) and refund the duplicates; tell support what to say.
- **Fix:** send an `Idempotency-Key` (the order id plus the attempt purpose) on every capture; a unique constraint so the database refuses a second capture; retry only on errors that are known to be safe; the client timeout raised above the provider's p99, with a deadline for the whole checkout.
- **Prevent:** a test that simulates "timeout after the provider succeeded"; a daily reconciliation job against the provider's report, with an alert on any mismatch.

```sql
-- db: empty
CREATE TABLE payments (id INTEGER PRIMARY KEY, order_id INTEGER NOT NULL, kind TEXT NOT NULL, amount_cents INTEGER NOT NULL, created_at TEXT NOT NULL); -- no uniqueness yet
INSERT INTO payments (order_id, kind, amount_cents, created_at) VALUES -- what the retries left behind
(501, 'CAPTURE', 2599, '10:15:01'), (501, 'CAPTURE', 2599, '10:15:04'), (502, 'CAPTURE', 990, '10:15:09'),
(503, 'CAPTURE', 4500, '10:16:00'), (503, 'CAPTURE', 4500, '10:16:03'), (503, 'CAPTURE', 4500, '10:16:07'), (503, 'REFUND', 4500, '11:00:00');
SELECT order_id, COUNT(*) AS captures, SUM(amount_cents) - MIN(amount_cents) AS overcharged_cents -- reconciliation: who paid more than once
FROM payments WHERE kind = 'CAPTURE' GROUP BY order_id HAVING COUNT(*) > 1 ORDER BY order_id; -- only duplicated orders
DELETE FROM payments WHERE kind = 'CAPTURE' AND id NOT IN (SELECT MIN(id) FROM payments WHERE kind = 'CAPTURE' GROUP BY order_id); -- after refunding: keep the first capture per order
CREATE UNIQUE INDEX uq_payments_order_kind ON payments (order_id, kind); -- from now on the database refuses duplicates
INSERT INTO payments (order_id, kind, amount_cents, created_at) VALUES (501, 'CAPTURE', 2599, '12:00:00'); -- a retry without an idempotency key
```

```text
order_id  captures  overcharged_cents
--------  --------  -----------------
501       2         2599
503       3         9000

Error: UNIQUE constraint failed: payments.order_id, payments.kind
```

The query counts captures only: order 503 has already had one refund of 4,500, so 4,500 of its 9,000 is still owed. The last statement fails, which is the point: even if every other safeguard is missed, the database refuses a second capture for the same order, and the error becomes a clear 409 instead of a silent double charge. (In a real system the duplicate rows would be kept and marked as refunded for the audit trail, not deleted; the `DELETE` here just makes the demo's unique index possible.) Reread: [Day 4](day-04-transactions-and-isolation.md), [Day 15](day-15-rest-best-practices.md), [Day 20](day-20-microservices-messaging.md).

### Incident 3: pods `OOMKilled` every few hours after "adding caching"
- **What people saw:** after a release that added `@Cacheable` to product lookups, pods restart every 3 to 5 hours with exit code 137; no `OutOfMemoryError` in the logs.
- **Signals:** `kubectl describe pod` says `OOMKilled`; the JVM's heap-after-GC metric climbs steadily until the restart (a sawtooth with a rising floor); the container limit is 1 GiB and the JVM runs with `-Xmx1g`, added weeks ago "to fix an OutOfMemoryError".
- **The chain:**
  1. `@EnableCaching` with no cache library on the classpath, so Boot used the **Simple cache: an unbounded map with no expiry** (Day 19). Product lookups by search term create millions of distinct keys.
  2. Weeks earlier the default heap (25% of the limit, 256 MB) had caused a Java `OutOfMemoryError`, and someone "fixed" it with `-Xmx1g`, the **whole** container limit (Day 21).
  3. Heap (up to 1 GiB) plus metaspace, thread stacks, code cache and buffers is more than 1 GiB, so the kernel kills the process before Java ever reports anything.
- **Mitigate:** restart pods on a schedule (buys time); temporarily disable the new cache with a property.
- **Fix:** Caffeine with `maximumSize` and `expireAfterWrite` (or Redis with a TTL); cache by product id, not by free-text search; `-XX:MaxRAMPercentage=70` instead of `-Xmx`; cache metrics (size, hit rate, evictions) on the dashboard.
- **Prevent:** a review rule that every cache must declare a size and a TTL; an alert on heap-after-GC growth; a soak test (several hours under load) before releases that add caches or queues.

```yaml
# not run here: the fixed cache and JVM settings
spring:
  cache:
    cache-names: products
    caffeine:
      spec: maximumSize=50000,expireAfterWrite=10m     # bounded and self-cleaning
# container: JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70"  (no -Xmx equal to the limit)
```

Reread: [Day 18](day-18-actuator-logging.md), [Day 19](day-19-caching-scheduling-async-events.md), [Day 21](day-21-docker-deploy.md), and weak spot 84.

### Incident 4: the nightly job that emailed every customer three times
- **What people saw:** 05:30 IST, customers receive the "your invoice is ready" email three times. The next night, after a hurried fix, nobody gets it at all.
- **Signals:** the job's log line appears on all three pods at the same second; after the fix, the job log shows "skipped: lock held"; the lock table has a row from the night before that never expired.
- **The chain:**
  1. `@Scheduled(cron = "0 0 0 * * *")` runs on **every pod** (Day 19). Three pods, three runs. It was written as midnight, but the server runs in UTC, so it fired at 05:30 IST.
  2. The emails were sent from inside the database transaction that marks invoices as sent, so a run that failed halfway had already sent some emails before rolling back (Days 4 and 19).
  3. The hurried fix added a home-made lock row with no expiry. A pod restarted while holding it, and the lock was never released.
- **Mitigate:** delete the stuck lock row by hand; send the missing invoices with a one-off run.
- **Fix:** ShedLock (or a similar cluster lock) with `lockAtMostFor`, so a dead holder's lock expires; `zone = "Asia/Kolkata"` on the cron; the email is written to an outbox table in the same transaction and sent by a relay that is idempotent per invoice (Day 20).
- **Prevent:** a test with two scheduler instances; an alert when the job hasn't succeeded for 25 hours; a dashboard counter of emails sent per run.

```java
// not run: one run per cluster, in the right time zone, with an expiring lock
@Scheduled(cron = "0 0 0 * * *", zone = "Asia/Kolkata")                         // midnight in India, not in UTC
@SchedulerLock(name = "invoiceEmails", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M") // ShedLock: one pod runs it; lock expires
public void sendInvoices() {                                                    // public method on a bean, called by the scheduler
    invoiceService.queueInvoiceEmails();                                        // writes outbox rows in one transaction
}                                                                               // the relay sends each email at most once per invoice id
```

Reread: [Day 4](day-04-transactions-and-isolation.md), [Day 19](day-19-caching-scheduling-async-events.md), [Day 20](day-20-microservices-messaging.md).

### Incident 5: the recommendation service that took the whole shop down
- **What people saw:** 19:40 the home page, search and checkout all fail with 503s. The recommendation service (a "nice to have" on the product page) had a slow database at the time.
- **Signals:** Tomcat busy threads at 200 of 200 on every shop pod; thread dumps show almost every thread waiting in a socket read to the recommendation service; then pods start restarting: liveness probe failures; each restarted pod falls over again within a minute of becoming ready.
- **The chain:**
  1. The `RestClient` for recommendations had **no read timeout** (Day 20). Each call waited as long as the slow service took, holding a request thread (section 13's cascade).
  2. All 200 Tomcat threads filled up, so even endpoints that never call recommendations got no thread (Day 10).
  3. The liveness probe used `/actuator/health`, which included a custom health indicator for the recommendation service, so liveness failed and **Kubernetes restarted healthy pods** (Days 18 and 21).
  4. Restarted pods came back to a backlog of client retries, all arriving at once (section 15's retry storm), and fell over again.
- **Mitigate:** turn off recommendations with a feature flag (the product page shows a static list), and the shop recovers in two minutes.
- **Fix:** connect and read timeouts on every client (`spring.http.serviceclient.recommendations.read-timeout`); a bulkhead (`@ConcurrencyLimit`) and a circuit breaker with a fallback for recommendations; liveness on `/actuator/health/liveness` only, and the recommendation indicator removed from readiness too (losing it shouldn't take pods out of rotation); jittered client retries.
- **Prevent:** a chaos test in staging that makes each dependency slow (not just down) and checks the rest of the shop keeps working; a review rule: "every client has a timeout, every optional dependency has a fallback".

```yaml
# not run here: the settings that would have contained it
spring:
  http:
    serviceclient:
      recommendations:
        connect-timeout: 500ms
        read-timeout: 800ms            # recommendations are optional: fail fast
management:
  endpoint:
    health:
      group:
        readiness:
          include: readinessState,db   # only what this app needs to serve; not optional dependencies
# Kubernetes: livenessProbe -> /actuator/health/liveness, readinessProbe -> /actuator/health/readiness
```

Reread: [Day 10](day-10-spring-mvc-flow.md), [Day 18](day-18-actuator-logging.md), [Day 20](day-20-microservices-messaging.md), [Day 21](day-21-docker-deploy.md), and sections 13 and 15 above.

---

## 17. Common mistakes in production thinking
> **In one line:** most bad incident responses come from acting before looking, fixing symptoms with bigger numbers, and forgetting that every limit and default is a choice.
>
> **Picture:** turning up the radio to drown out a strange engine noise.

| Mistake | Why it hurts | Better |
|---|---|---|
| Debugging live while users suffer | the outage lasts as long as the investigation | mitigate first (roll back, flag off, shed load), then investigate |
| Scaling the app when the database is the bottleneck | more pods = more connections and more load on the slow part | find the saturated resource first; reduce work per request |
| A bigger pool, a bigger heap, a longer timeout | hides the cause and moves the failure somewhere worse | measure hold times, heap after GC, latency percentiles; fix the cause |
| Watching averages | hides the slow 1% that users complain about | p95, p99, p99.9 and counts over an SLO threshold |
| Averaging p99s across pods | the result is neither the truth nor a bound | aggregate histograms, then take the percentile |
| Retrying everything, everywhere | multiplies load exactly when the system is weakest | one layer, transient errors only, backoff with jitter, a retry budget |
| No timeout on a "fast" dependency | the day it gets slow, it takes your threads with it | a timeout on every call, a bulkhead for optional dependencies |
| Liveness that checks other systems | restarts healthy pods during someone else's outage | liveness = this process only |
| "It worked in staging" | staging has 1% of the data and none of the traffic | production-like data volumes, load and soak tests |
| Blaming a person in the postmortem | people hide mistakes next time | blameless: which safeguard was missing, and who adds it |

## 18. Every-corner checklist
> **In one line:** before a release or a design review, walk through every layer and ask whether it has a limit, a timeout, a test, a metric and an owner.
>
> **Picture:** a pilot's walk-around: tyres, flaps, lights, fuel, every time, even on a sunny day.

- [ ] **Queries:** every new query checked with `EXPLAIN` on production-like data; no N+1 (query count per request tested); paging capped and keyset where data is deep or live.
- [ ] **Transactions:** in the service layer, short, no remote calls inside; rollback rules understood for checked exceptions; `REQUIRES_NEW` used knowingly.
- [ ] **Concurrency:** lost updates prevented (`@Version`, conditional updates); unique constraints back every "must be unique" rule; idempotency keys on retried writes.
- [ ] **Pools and threads:** Hikari size from Little's law and the database's connection limit; Tomcat threads vs pool; `@Async` executor with a bounded queue; scheduler pool sized.
- [ ] **Remote calls:** connect and read timeouts; deadlines propagated; retries only for transient errors, in one layer, with jitter; circuit breaker and bulkhead for each dependency; fallbacks that tell the truth.
- [ ] **Messaging:** consumers idempotent; dead-letter topic configured; partitions sized for the parallelism you need; keys chosen for the ordering you need; outbox for events that must not be lost.
- [ ] **Caching:** every cache has a size and a TTL; eviction on writes; stampede protection for hot keys; shared cache when pods must agree.
- [ ] **Security:** authentication on every endpoint except a deliberate list; ownership checks on every object; secrets outside Git and images; actuator endpoints secured.
- [ ] **Errors:** problem+json with safe messages; full details logged once with the trace id; specific 4xx codes; 5xx vague.
- [ ] **Observability:** RED metrics per endpoint (rate, errors, duration as histograms); USE for pools and queues; trace ids in logs; dashboards and SLO burn-rate alerts that page on fast burn and ticket on slow burn.
- [ ] **Deployment:** layered image, exec-form entrypoint, non-root; heap via `MaxRAMPercentage`; startup, liveness and readiness probes meaning the right thing; graceful shutdown inside the grace period; migrations compatible with the previous version.
- [ ] **Release:** commit-sha tags; canary or rolling with metric gates; rollback tested; feature flags for risky features.
- [ ] **Tests:** slices for each layer, Testcontainers for the database and broker, a load test for new hot paths, a chaos test for slow dependencies.
- [ ] **People:** a runbook for each alert; an owner for each service; postmortems with tracked actions.

## 19. Interview questions with answers
> **In one line:** the cross-cutting questions senior interviewers ask to see whether you can connect topics, with answers that lead with the reasoning.
>
> **Picture:** the final round, where the questions stop being about one annotation and start being about systems.

1. **Your API's p99 doubled after a deploy. What do you do?** Scope it (all endpoints or one; all pods or one), compare the release diff, and look at traces of slow requests to see where the time goes. If users are hurt, roll back first. Typical causes: a new query without an index, an N+1 introduced by a new field in a response DTO, a new remote call, or a changed pool or timeout setting.
2. **How do you size a database connection pool?** With Little's law: connections busy = requests per second × time each request holds a connection. Add headroom for bursts, and check the total across all pods against the database's connection limit. Small pools with short hold times beat big pools; a bigger pool usually just moves the queue into the database.
3. **What is a cascading failure and how do you prevent it?** One slow or failing component consumes its callers' resources (threads, connections) until they fail too. Prevent it with timeouts on every call, bulkheads so one dependency can't take all threads, circuit breakers that stop calling a failing dependency, load shedding, and liveness probes that don't depend on other systems.
4. **Why is the average latency a bad metric?** It's pulled up by a few slow requests and describes nobody. Use percentiles (p50 for typical, p99 for the tail), computed from histograms, and remember that fan-out turns per-service tails into common page-level slowness.
5. **What is an error budget?** The share of failures the SLO allows: 99.9% over 30 days leaves 0.1%, about 43 minutes of total outage. If you have budget, you can ship faster; if it's spent, you slow down and fix reliability. Alert on burn rate (how fast it's being spent), not on single errors.
6. **How do you make a payment endpoint safe to retry?** An idempotency key from the client, claimed atomically on the server with the stored response replayed for repeats; a unique constraint in the database as the last line of defence; retries only on transient errors; and reconciliation against the provider.
7. **A consumer processes some Kafka messages twice. Is that a bug?** Not in Kafka: at-least-once delivery is the normal guarantee when you commit after processing. Make the consumer idempotent (an inbox table keyed by message id, or naturally idempotent writes), and use the outbox pattern on the producing side.
8. **Your pods are `OOMKilled` but there's no `OutOfMemoryError`. Why?** The kernel killed the process for passing the container's memory limit. Heap is only part of it; metaspace, thread stacks, code cache and direct buffers count too. Use `MaxRAMPercentage` (about 70%) instead of an `-Xmx` equal to the limit, and look for unbounded caches or queues.
9. **What should liveness and readiness probes check?** Liveness: only whether this process is broken beyond repair (restart helps). Readiness: whether it can serve right now (warming up, overloaded, a required dependency down). Never put optional or external dependencies in liveness.
10. **How do you deploy a database change with zero downtime?** Expand and contract: add new structures in a way the old version ignores, deploy code that uses them (writing both if needed), backfill, and remove the old structures only when no running or rollback version needs them.
11. **What's a retry storm and how do you avoid one?** Many clients retrying at the same moment overload a recovering service. Use exponential backoff with jitter, cap retries (a retry budget), retry in one layer only, and let circuit breakers stop calls to a failing service.
12. **Walk me through a postmortem.** Timeline with times, impact (users, money, duration), detection (how we found out and how long it took), the chain of causes (what allowed it, not who), what went well, and actions with owners and dates. Blameless, because the goal is the next safeguard.
13. **How would you find a slow query in production?** Traces show which span is slow; the database's slow-query log or statistics view shows the statement; `EXPLAIN` (or `EXPLAIN ANALYZE` where it's safe) shows scans and sorts; then check the index against the filter and sort columns, and the row estimates against reality.
14. **Feature flags: why do incident responders love them?** They turn a risky deploy into a switch: you can turn off the new code path in seconds without a rollback, and roll out to a percentage of users first. Remove old flags so they don't pile up.

## 20. Scenario-based questions
> **In one line:** cross-cutting incidents to talk through out loud; each answer names the evidence, the likely chain, the mitigation and the proper fix.
>
> **Picture:** the simulator sessions where two warning lights come on at once.

1. **Latency jumps every day at 09:00 for five minutes, then recovers.** Clue: a cache warm-up after a nightly restart, or many cache entries expiring at once (a TTL set at the same time every night), plus the morning traffic peak. Fix: jitter the TTLs, refresh ahead of expiry, `sync = true` for hot keys, and stop the nightly restart if it isn't needed. Prevent: a cache hit-rate panel next to latency.
2. **After moving to virtual threads, requests started failing with "Connection is not available".** Clue: before, Tomcat's 200 threads limited concurrency; now thousands of requests reach the 10-connection pool at once and wait out the 30 s timeout. Fix: a concurrency limit in front of the database work (a semaphore or `@ConcurrencyLimit`), shorter hold times, a pool sized from Little's law. Prevent: load test the switch; watch pending connections.
3. **One pod out of six has a p99 three times the others.** Clue: that pod's node is noisy (CPU steal), or the pod has a cold cache or a different JVM setting. Fix: compare JVM flags and node metrics; drain the node; make sure load balancing isn't sticky. Prevent: alert on per-pod outliers, not only on the fleet average.
4. **Orders are created twice when users double-click "Pay".** Clue: two POSTs a few hundred ms apart with the same body. Fix: an idempotency key generated when the form is shown, a unique constraint on the business key, and the button disabled after the first click (only as a convenience). Prevent: a test that sends the same request twice concurrently.
5. **A Kafka consumer group's lag grows all afternoon, but CPU is low.** Clue: the consumers spend their time waiting on a slow downstream call per record; or a poison record is being retried on one partition. Fix: look at lag per partition (one stuck partition = poison record → dead-letter topic); otherwise add a timeout to the downstream call, process in parallel per key, or add partitions and consumers. Prevent: alert on lag per partition.
6. **After a security fix, every request takes 400 ms longer.** Clue: password hashing (bcrypt) on every request, because the API uses HTTP Basic instead of tokens or sessions. Fix: authenticate once and use a session or short-lived token; tune the bcrypt cost. Prevent: a latency check in CI for auth paths.
7. **The service is fine, but the dashboards show nothing for 20 minutes during an incident.** Clue: metrics are scraped from the same overloaded pods, or log shipping fell behind. Fix: keep the management port and scraping lightweight; alert on missing data (absence alerts). Prevent: test the observability path during load tests.
8. **A rollback didn't fix the errors.** Clue: the bad release wrote data or messages the old version can't read (a new enum value, a new event field), or the problem was a config or infrastructure change, not code. Fix: roll forward with a fix, or make the old version tolerant; check what else changed at the same time. Prevent: "read before write" for new values; record config changes with deploys.
9. **A batch import slows the whole site every night.** Clue: the import runs in one huge transaction on the primary database, holding locks and a connection for minutes, and evicts hot data from the database cache. Fix: batch commits of a few thousand rows, run it against a quiet window or a replica where possible, rate-limit it. Prevent: separate pools (bulkhead) for batch and web traffic.
10. **Users see each other's names in the header.** Clue: request data stored in a field of a singleton bean, or a cache keyed without the user id, or an `@Async` task reusing a `ThreadLocal` from another request. Fix: keep beans stateless; include the user in cache keys; clear `ThreadLocal`s and MDC in `finally`. Treat it as a security incident. Prevent: a concurrent test with two users.
11. **Error rate is 0.3% all week; nobody is paged; the SLO is 99.9%.** Clue: a burn rate of 3, too slow for the paging alerts but spending the month's budget in 10 days. Fix: the slow-burn ticket alert (10% of budget in 3 days) should catch it; find the failing endpoint by error count per route. Prevent: review SLO burn weekly.
12. **A new endpoint passed all tests but brought down the database in production.** Clue: tests ran with 50 rows in H2; production has 40 million rows in PostgreSQL, and the query scans and sorts. Fix: index for the filter and sort, keyset paging, a statement timeout. Prevent: Testcontainers with PostgreSQL, a seeded large dataset for performance tests, `EXPLAIN` in review.
13. **Every deploy causes a short spike of 401s.** Clue: new pods start serving before they have fetched the identity provider's signing keys, or the readiness probe passes before warm-up finishes. Fix: warm up (fetch keys, load caches) before reporting ready; readiness reflects warm-up. Prevent: a smoke test against each new pod before it gets traffic.
14. **An outage in a minor service caused a full outage elsewhere, and after it recovered, it went down again twice.** Clue: no timeouts or bulkheads (the cascade), and synchronized client retries hitting it on recovery (the retry storm), plus liveness restarts. Fix: timeouts, bulkheads, circuit breakers, jittered backoff, liveness on the process only. Prevent: a chaos test with a slow dependency, not only a dead one.

## 21. Practice tasks
> **In one line:** change the programs to see each law and pattern for yourself, then take the practice set, the quizzes and the mock interviews.
>
> **Picture:** a flight simulator where you can turn the weather up as far as you like.

1. In section 11's `LittlesLaw`, add random (Poisson-like) arrivals at 190 requests per second with the pool ceiling at 200. How bad do the waits get even below 100%? (Queues form well before full utilisation when traffic is bursty.)
2. Extend `Percentiles` to merge histograms: put each pod's latencies in fixed buckets (10, 25, 50, 100, 250, 500, 1000, 2500 ms), add the bucket counts, and estimate the combined p99 from the merged buckets. Compare with the exact value.
3. In `Cascade`, add a circuit breaker: after 10 timeouts in a row, skip calls to B for 2 seconds, then let one trial call through. How many checkout threads are busy now?
4. In `BurnRate`, add the 6-hour/30-minute page at burn rate 6 and the 3-day/6-hour ticket at burn rate 1. Feed it a steady 0.3% error rate for 4 days. Which alert fires, and when?
5. In `RetryStorm`, add a retry budget: each client gives up after 4 attempts. How many clients never get served under each policy?
6. Write a postmortem for one of the five incidents in section 16 with a timeline, impact numbers, detection time and five actions with owners.
7. Take the [Day 22 practice set](day-22-practice-problems.md): 10 problems built on Little's law, percentiles, burn rates, retries, pools and incident triage, each checked against an independent Python version.
8. Revise with the [scenario bank](revision/spring-boot-scenarios.md): read only the situation, talk for 90 seconds, then compare.

## 22. Quick revision
> **In one line:** the half-page you reread on the morning of an interview.
>
> **Picture:** the sticky note on the monitor.

- **Method:** scope → evidence (metrics → traces → logs → dumps) → mitigate (roll back, flag off, shed load) → fix → prevent. "What changed?" first; saturation first.
- **Little's law:** in flight = rate × time. Pool ceiling = connections / hold time (10 / 50 ms = 200 per second). Above the ceiling, queues grow without limit.
- **Percentiles:** nearest rank `⌈p × n⌉`; averages lie; don't average p99s; fan-out of n calls turns a 1% tail into `1 − 0.99ⁿ`.
- **Cascades:** a slow dependency holds threads; timeouts limit the hold, bulkheads confine it, breakers stop it; liveness must not include dependencies.
- **SLOs:** 99.9% over 30 days ≈ 43 minutes; burn rate = error rate / budget; page at 14.4 (1 h + 5 min) and 6 (6 h + 30 min), ticket at 1 (3 days).
- **Retries:** transient only, one layer, exponential backoff with full jitter, a retry budget; fixed or unjittered schedules march in lockstep.
- **Defaults to remember:** Tomcat 200 threads; Hikari 10 connections, 30 s wait; open-in-view on; `@ManyToOne` EAGER; Simple cache unbounded; `@Async` queue unbounded; 1 scheduler thread; `@Retryable` 3 retries; Kafka error handler 10 attempts then log; graceful shutdown 30 s; grace period 30 s; heap 25%; Serial GC below 2 CPUs.
- **Incidents to tell:** a missing index exhausting the pool; double charges from timeouts plus retries without idempotency; `OOMKilled` from an unbounded cache plus `-Xmx` = limit; a job on every pod in the wrong time zone; an optional dependency without a timeout taking the whole shop down.

---

**Next:** [Day 22 practice problems](day-22-practice-problems.md), then [Quiz 2 (Days 6 to 10)](revision/quiz-02.md) and [Mock interview 2 (Days 6 to 10)](revision/mock-02.md).

## 23. Audit additions (5 Dec 2026): what the audit changed, and why queues explode near 100%
> **In one line:** the backend audit fixed eight claims across Days 1–18 (none in this master sheet's defaults table, which all re-checked correct) and adds the queueing curve that explains why systems fall over well before 100% busy.
>
> **Picture:** a single toll booth: at half load cars barely wait; at 95% load the queue stretches for kilometres, though the booth is only a little busier.

**Fixes made across the track (5 Dec 2026, checked against official docs):**

| Day | Was | Now |
|---|---|---|
| 1 | MySQL 5.7+ rejects bare grouped columns | 5.7.5+ (when `ONLY_FULL_GROUP_BY` became default) |
| 3 | Oracle treats NULLs in multi-column unique keys like PostgreSQL | Oracle rejects partially-null duplicates; only all-NULL keys are exempt |
| 4 | MySQL Serializable turns plain SELECTs into `FOR SHARE` | only with autocommit off |
| 8 | Gradle (2012) | Gradle 1.0 in 2012 (first releases 2008) |
| 9 | `@Value("shop.tax-rate")` reads the setting | that's the toy container; Spring needs `${shop.tax-rate}` |
| 14 | proxies only intercept public calls | Spring 6.0+ class-based proxies also advise protected and package-private methods |
| 16 | `SameSite=Lax` is the default in modern browsers | only some browsers (Chromium), with a two-minute POST exception |
| 18 | an unknown custom status aggregates to UNKNOWN | it's ignored: UNKNOWN alone, UP next to UP indicators |

**Internals, run on JDK 21:** for a single server with random arrivals and random service times (the M/M/1 model), the average time in the system is `S / (1 − ρ)`, where `S` is the service time and `ρ` the utilisation. Real servers have many threads and less random traffic, but the shape of the curve is the same.

```java
public class QueueCurve {                                                       // M/M/1: response time vs utilisation
    public static void main(String[] args) {                                    // entry point
        double s = 50;                                                          // service time in ms
        double[] rho = {0.5, 0.7, 0.8, 0.9, 0.95, 0.99};                        // utilisation levels
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Utilisation | Avg time in system (ms) | Avg waiting (ms) | Avg requests in system (L = ρ / (1 − ρ)) |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        for (double r : rho) {                                                  // each level
            double t = s / (1 - r);                                             // response time
            double l = r / (1 - r);                                             // Little's law: L = λW = ρ / (1 − ρ)
            System.out.println("| " + Math.round(r * 100) + "% | " + Math.round(t) + " | " + Math.round(t - s) + " | " + String.format("%.1f", l) + " |"); // one row
        }
    }
}
```

```text
== DR1
| Utilisation | Avg time in system (ms) | Avg waiting (ms) | Avg requests in system (L = ρ / (1 − ρ)) |
|---|---|---|---|
| 50% | 100 | 50 | 1.0 |
| 70% | 167 | 117 | 2.3 |
| 80% | 250 | 200 | 4.0 |
| 90% | 500 | 450 | 9.0 |
| 95% | 1000 | 950 | 19.0 |
| 99% | 5000 | 4950 | 99.0 |
```

**Dry run 4: a 50 ms service at rising utilisation** (copied from the output above)

| Utilisation | Avg time in system (ms) | Avg waiting (ms) | Avg requests in system (L = ρ / (1 − ρ)) |
|---|---|---|---|
| 50% | 100 | 50 | 1.0 |
| 70% | 167 | 117 | 2.3 |
| 80% | 250 | 200 | 4.0 |
| 90% | 500 | 450 | 9.0 |
| 95% | 1000 | 950 | 19.0 |
| 99% | 5000 | 4950 | 99.0 |

Reading it: going from 50% to 90% busy multiplies the response time by 5, and from 90% to 99% by another 10. That's why capacity plans target 60–70% at peak, why a "small" 10% traffic increase can turn a healthy service into a timing-out one, and why shedding load (429s) or adding capacity beats raising timeouts.

**More scenarios:**
15. **A service at 85% CPU on a normal day falls over during a 10% traffic bump.** Near saturation, waits grow as `1 / (1 − ρ)`: from 85% to 94% busy more than doubles response times, timeouts trigger retries, and the retries push utilisation over 100%. Plan for 60–70% at peak, add load shedding and retry budgets.
16. **An interviewer asks: "browsers default cookies to SameSite=Lax now, so CSRF tokens are obsolete, right?"** No. The default isn't universal. Chromium-based browsers treat a cookie without `SameSite` as Lax (with a two-minute POST allowance); others don't. Set the attribute explicitly and keep CSRF tokens for cookie sessions.
