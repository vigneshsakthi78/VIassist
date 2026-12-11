# Roadmap coverage map: "Advanced Java Full Stack Developer" (+ Angular Module 14)

> **In one line:** I checked every topic in your roadmap against the notes you already have, and listed what is still missing as ready-to-write lesson days.
>
> **Picture:** a syllabus with a tick, a half-tick or a cross next to each line, and the page number where the tick comes from.

Audit date: 9 Dec 2026 (IST). Read-only audit: no lesson file, INDEX, README or log was changed. Evidence was checked by opening the files (section headings plus the text around each match), not just by finding the word once.

**Status words**
- **Covered**: a dedicated day or a full section with real explanation (and usually run code).
- **Partly**: mentioned, or a short paragraph, or only the general idea without the specific tool the roadmap names.
- **Missing**: nothing useful yet.

Paths are relative to `/home/box/learning-notes/`. `§5` means section 5 of that file. `day-33` means the file starting `day-33-` in that folder.

## Summary

| Module | Rows | Covered | Partly | Missing |
|---|---|---|---|---|
| Stack | 10 | 8 | 1 | 1 |
| M1 JVM internals and memory | 15 | 9 | 6 | 0 |
| M2 Multithreading and concurrency | 21 | 16 | 4 | 1 |
| M3 Language internals | 18 | 17 | 0 | 1 |
| M4 SQL and database internals | 24 | 20 | 3 | 1 |
| M5 JDBC and connection management | 12 | 8 | 3 | 1 |
| M6 Spring Framework internals | 18 | 14 | 4 | 0 |
| M7 Spring Boot and REST | 21 | 18 | 2 | 1 |
| M8 Hibernate and Spring Data JPA | 20 | 11 | 2 | 7 |
| M9 Spring Security | 18 | 14 | 4 | 0 |
| M10 Microservices | 18 | 11 | 3 | 4 |
| M11 Distributed systems (the part you pasted) | 7 | 7 | 0 | 0 |
| Redis and Docker (stack check) | 4 | 4 | 0 | 0 |
| React + TypeScript frontend | 10 | 8 | 2 | 0 |
| M14a TypeScript advanced (Angular module, topic 1) | 12 | 10 | 0 | 2 |
| M14b Angular (topics 2 to 15) | 14 | 0 | 5 | 9 |
| **Total** | **242** | **175** | **39** | **28** |

**The short story**
- **Java, JVM, concurrency, SQL, Spring core, Security and distributed systems are in good shape.** Most rows are covered by a full day with real JDK 21 runs.
- **Hibernate is the weakest backend module:** 7 missing topics (second-level cache, Criteria API, Specifications, custom repositories, inheritance mapping, composite keys, auditing).
- **Spring Cloud is missing:** Eureka, Spring Cloud Gateway, Config Server and OpenFeign have no lesson. DDD and bounded contexts are also missing.
- **Angular has no lessons at all.** Your 6-month plan puts Angular first for Java + Angular roles, so this is the biggest gap. TypeScript is mostly ready (Frontend Day 6).
- **PostgreSQL is only partly covered.** The SQL days ran on SQLite, and MySQL/PostgreSQL behaviour is written "from memory" in dialect sections. There's no PostgreSQL-specific day.

---

## Stack

| Topic | Status | Where |
|---|---|---|
| Java 21+ | Covered | java-dsa/day-52 (modern Java), backend/day-54 (records, sealed, patterns), backend/day-90 (virtual threads) |
| Spring Boot 3.x | Covered | backend/day-09 to day-24 (IoC, MVC, config, validation, JPA, security, testing, Actuator). Note: Spring isn't installed on the box, so the Spring code there is "shown, not run" and some is written for Spring Boot 4 (mostly the same as 3.x) |
| React + TypeScript | Covered | frontend-for-backend-devs/day-06 to day-12 |
| PostgreSQL | Partly | dialect sections in backend/day-01 §14, day-03 §14, day-04 §14; sql-problem-bank. Everything ran on SQLite. No PostgreSQL day (EXPLAIN ANALYZE output, VACUUM, partitioning, replication) |
| Kafka | Covered | backend/day-25, dev-essentials/day-16 (real broker), backend/day-20 §10–13 |
| Redis | Covered | backend/day-27, system-design/day-49 |
| Docker | Covered | cloud-devops/day-04, day-05, backend/day-21 |
| Kubernetes | Covered | dev-essentials/day-01, day-02, cloud-devops/day-06, day-07 |
| AWS | Covered | dev-essentials/day-03, cloud-devops/day-09, day-10 |
| Angular | Missing | only two passing mentions (dev-essentials/day-12, day-19) |

## M1: JVM internals and memory management

| Topic | Status | Where |
|---|---|---|
| JVM architecture (source → javac → bytecode → JVM → engine) | Covered | java-dsa/day-01 (pipeline table), java-dsa/day-49 §3 (memory map) |
| ClassLoaders: Bootstrap / Platform / Application, parent delegation, custom loader | Partly | backend/day-55 §3 shows two URLClassLoaders, the bootstrap loader and ServiceLoader. The three-level hierarchy, the delegation algorithm and writing a custom `findClass` aren't explained |
| Class loading lifecycle: loading, linking (verify, prepare, resolve), initialization | Partly | initialization covered (java-dsa/day-51 "class initialisation is lazy and locked", java-dsa/day-10). Loading and linking steps are missing |
| Runtime data areas: heap, Java stack, PC register, native method stack, metaspace | Partly | heap, stack, metaspace, code cache: java-dsa/day-49 §3, backend/day-33 §3, §8. PC register and native method stack: one passing line only |
| Object creation, allocation, TLAB | Covered | java-dsa/day-10 (allocation steps, TLAB), java-dsa/day-49 §4, §11 |
| Escape analysis, stack allocation, scalar replacement | Partly | one paragraph each in java-dsa/day-10 §17b and java-dsa/day-49 §3. Not demonstrated |
| JIT vs interpreter, HotSpot | Partly | java-dsa/day-01 (what the JIT is), backend/day-63 §4 (JIT effects on benchmarks). No tiered C1/C2, inlining, deoptimization or `-XX:+PrintCompilation` |
| GCs: Serial, Parallel, G1, ZGC, generational ZGC | Covered | backend/day-33 §5 (all five run side by side with real pause numbers), java-dsa/day-49 §6 |
| Stop-the-world, safepoints, GC roots | Covered | java-dsa/day-49 §5, backend/day-33 §5 |
| Mark-sweep, mark-compact | Covered | low-level-design/day-92 (built and run) |
| Memory leak detection, heap dump analysis | Covered | java-dsa/day-49 §8, §10, backend/day-33 §6, backend/day-58 §3 |
| GC logs and tuning | Covered | java-dsa/day-49 §10, backend/day-33 §5, §9 (tuning part is "as I know it, not run") |
| Java Flight Recorder | Covered | backend/day-58 §4 (JFR on a live service) |
| Java Mission Control | Partly | named once in backend/day-58. JMC is a desktop app, so a lesson can only show screenshots or the `jfr` CLI instead |
| Practicals: OOM test, static-collection leak, heap dump, comparing GC logs | Covered | java-dsa/day-49 §11, §16b, backend/day-33 §5–6, backend/day-58 §3 |

## M2: Multithreading and concurrency

| Topic | Status | Where |
|---|---|---|
| Process vs thread, thread lifecycle | Covered | java-dsa/day-48 §2–3, backend/day-58 §3 (thread states in dumps) |
| Thread scheduling (time slicing, priorities) | Partly | one line in java-dsa/day-48 |
| Thread safety, race conditions, critical sections | Covered | java-dsa/day-48 §4, backend/day-34 §4 |
| synchronized, intrinsic locks, monitors | Covered | java-dsa/day-48 §5, backend/day-34 §7 |
| volatile, Java Memory Model, happens-before | Covered | backend/day-34 §3, §5, §6, java-dsa/day-48 §6 |
| AtomicInteger/AtomicLong, CAS | Covered | backend/day-69, backend/day-86, java-dsa/day-48 §7 |
| ReentrantLock, ReadWriteLock, StampedLock | Covered | backend/day-68, backend/day-91, backend/day-85 (AQS) |
| CountDownLatch, CyclicBarrier, Semaphore | Covered | backend/day-68, backend/day-85, backend/day-99 |
| Exchanger | Missing | no mention anywhere |
| ThreadLocal | Covered | backend/day-70, backend/day-92 |
| ExecutorService, ThreadPoolExecutor | Covered | backend/day-83, java-dsa/day-48 §8, low-level-design/day-54 |
| ForkJoinPool, parallel streams | Covered | backend/day-67, backend/day-88 |
| CompletableFuture | Covered | backend/day-52, backend/day-87, backend/day-34 §10 |
| ConcurrentHashMap internals | Covered | backend/day-79, java-dsa/day-48 §9 |
| BlockingQueue | Covered | backend/day-82, backend/day-97, backend/day-59 |
| Deadlock (find and fix) | Covered | backend/day-34 §8, backend/day-58 §3, low-level-design/day-57 |
| Livelock, starvation | Partly | starvation in backend/day-52 §5 and backend/day-91. Livelock is only named in backend/day-34 |
| Virtual threads | Covered | backend/day-90, backend/day-26 §5 |
| Structured concurrency | Partly | short notes in java-dsa/day-52 and backend/day-90 (a preview API in JDK 21) |
| Exercises: thread-safe singleton, producer-consumer, fixed pool, parallel calls, platform vs virtual | Covered | java-dsa/day-51 (singleton), backend/day-82 and low-level-design/day-05 (producer-consumer), low-level-design/day-54 (pool), backend/day-34 §10 and day-52 §4 (parallel calls), backend/day-90 |
| Exercises: 10,000 API calls, concurrent file-processing app | Partly | ideas spread over backend/day-52, day-59, day-64 and day-90, with no single worked answer |

## M3: Advanced Java language and internals

| Topic | Status | Where |
|---|---|---|
| Reflection API | Covered | backend/day-50 §3, §7 |
| Custom annotations (with a reflection validator) | Covered | backend/day-50 §5 |
| Annotation processing (compile time, AbstractProcessor) | Missing | one passing mention only |
| Dynamic proxies, JDK proxy vs CGLIB | Covered | backend/day-12 §8–9, backend/day-50 §6 |
| Generics and type erasure | Covered | java-dsa/day-43, backend/day-50 §3–4 |
| Functional interfaces, lambda internals (invokedynamic) | Covered | java-dsa/day-45 |
| Stream internals, Spliterator, lazy evaluation, intermediate vs terminal | Covered | backend/day-89, java-dsa/day-46, backend/day-67 |
| Optional and functional style | Covered | java-dsa/day-47 |
| Records, sealed classes, pattern matching | Covered | backend/day-54, java-dsa/day-52 |
| Java modules (JPMS) | Covered | backend/day-55 §4 |
| Serialization and custom serialization | Covered | backend/day-35 |
| Immutable objects, defensive copying | Covered | java-dsa/day-47, java-dsa/day-10 |
| equals() and hashCode() contracts | Covered | java-dsa/day-10, java-dsa/day-16, backend/day-120 |
| Comparable vs Comparator | Covered | backend/day-74, java-dsa/day-44 |
| HashMap internals | Covered | backend/day-76 |
| WeakHashMap | Covered | backend/day-81 |
| SoftReference and WeakReference | Covered | java-dsa/day-49 §7, backend/day-33 §7 |
| Exercises: custom immutable class, custom functional interface, Stream vs loop benchmark, generic repository | Covered | java-dsa/day-47, java-dsa/day-45, backend/day-89 (timed loop vs streams). Small gap: the generic repository exercise isn't written out (goes in R4) |

## M4: Advanced SQL and database internals

| Topic | Status | Where |
|---|---|---|
| Joins, self join | Covered | backend/day-02 §3–7 |
| Correlated subqueries | Covered | backend/day-02 §9, sql-problem-bank/04 |
| CTE, recursive CTE | Covered | backend/day-02 §10, sql-problem-bank/05 |
| Window functions: ROW_NUMBER, RANK, DENSE_RANK, LAG, LEAD, PARTITION BY | Covered | dev-essentials/day-11, sql-problem-bank/06 |
| EXPLAIN and EXPLAIN ANALYZE | Covered | dev-essentials/day-10 (SQLite run, MySQL from memory). PostgreSQL output is in R5 |
| Index scan vs sequential scan | Covered | backend/day-03 §3, §7, dev-essentials/day-10 |
| B-tree and B+ tree | Covered | backend/day-03 §12–13, low-level-design/day-55 |
| Composite and covering indexes | Covered | backend/day-03 §5–6, dev-essentials/day-10 §5 |
| Partial and expression indexes | Covered | backend/day-03 (both run on SQLite) |
| Selectivity, statistics, cost estimation | Covered | backend/day-03 §10, low-level-design/day-59 (cost-based optimizer) |
| ACID | Covered | backend/day-04 §3–6 |
| MVCC | Covered | backend/day-04 §13, low-level-design/day-51 |
| Isolation levels, dirty / non-repeatable / phantom reads | Covered | backend/day-04 §7–9 |
| Optimistic and pessimistic locking, DB deadlocks | Covered | backend/day-04 §10–12, backend/day-23 §8–9 |
| WAL (write-ahead logging) | Covered | low-level-design/day-52, low-level-design/day-60, backend/day-04 §6 |
| Replication | Partly | system-design/day-04 (concepts). No PostgreSQL streaming replication or replica lag hands-on |
| Partitioning | Partly | system-design/day-04 (concepts). No PostgreSQL declarative partitioning |
| Sharding | Covered | system-design/day-04 |
| Connection pooling | Covered | backend/day-26 §6, low-level-design/day-41 |
| Backup and recovery | Covered | system-design/day-98 (backup and point-in-time recovery) |
| Normalization and denormalization (1NF to BCNF) | Missing | no lesson |
| Query pipeline: parser, rewriter, planner, optimizer, executor, buffer cache | Covered | dev-essentials/day-10 §2, backend/day-01 §13, low-level-design/day-56 (buffer pool), day-58 (executor), day-59 (optimizer) |
| Exercises: second-highest salary without LIMIT, duplicates, top 3 per department, pagination for millions of rows (keyset), isolation simulation | Covered | backend/day-01, sql-problem-bank/04, sql-problem-bank/02, backend/day-02 §12, backend/day-03 §11, backend/day-32 §4, backend/day-04 §9 |
| PostgreSQL specifically (VACUUM, bloat, pg_stat_statements, EXPLAIN (ANALYZE, BUFFERS), bitmap scans) | Partly | only in dialect sections |

## M5: Advanced JDBC and connection management

| Topic | Status | Where |
|---|---|---|
| JDBC architecture, DriverManager internals, connection lifecycle | Covered | backend/day-05 §4, §13 |
| PreparedStatement internals (vs Statement) | Covered | backend/day-05 §5, §13 |
| CallableStatement (stored procedures) | Missing | no lesson |
| ResultSet processing | Covered | backend/day-05 §6 |
| Batch updates, JDBC transactions, auto-commit | Covered | backend/day-05 §8–9 |
| Savepoints | Covered | backend/day-04 §4, backend/day-05 |
| HikariCP architecture (ConcurrentBag, housekeeper, maxLifetime) | Partly | backend/day-26 §6 covers how to use it. low-level-design/day-41 builds a pool. Hikari's own internals are only touched on |
| Connection leaks, pool sizing, connection timeout | Covered | backend/day-26 §6–7, backend/day-22 §11 |
| Statement / query timeout | Partly | short mentions in backend/day-05 and backend/day-22 |
| Pool exhaustion: "Connection is not available, request timed out" | Covered | backend/day-22 (incident sheet), backend/day-26 §6, backend/day-14 practice P9 |
| Fetch size | Covered | backend/day-05 |
| Exercise: configure HikariCP and monitor pool metrics | Partly | metrics are named but no Micrometer/Actuator walk-through |

## M6: Advanced Spring Framework internals

| Topic | Status | Where |
|---|---|---|
| IoC container, BeanFactory vs ApplicationContext | Covered | backend/day-12 §12, backend/day-09 §14 |
| BeanDefinition | Covered | backend/day-12, backend/day-09 §14 |
| Bean lifecycle | Covered | backend/day-12 §4, backend/day-09 §11 |
| BeanPostProcessor, BeanFactoryPostProcessor | Covered | backend/day-12 §12 |
| DI internals, constructor vs setter injection | Covered | backend/day-09 §5–6 |
| Circular dependencies | Covered | backend/day-12 §7 (three singleton caches), backend/day-09 §9 |
| Bean scopes, lazy initialization | Covered | backend/day-12 §5, §13, backend/day-09 §7 |
| Application events | Covered | backend/day-19 §14–15 |
| Conditional bean registration | Covered | backend/day-09 §13 |
| AOP with JDK and CGLIB proxies | Covered | backend/day-12 §8–9 |
| Pointcut, advice, @Around, @Aspect | Partly | the proxy mechanics are covered, but there's no `@Aspect` / pointcut-expression lesson |
| Proxy-based AOP limits, self-invocation | Covered | backend/day-12 §10 |
| @Transactional internals | Covered | backend/day-14 §9–10 |
| SpEL | Partly | a few `#{...}` examples in backend/day-11 and backend/day-19 (cache keys) |
| Spring profiles | Covered | backend/day-11 §7 |
| Custom Spring Boot starter | Partly | backend/day-09 §13 explains starters but doesn't build one |
| How @Autowired works, multiple beans of the same type | Covered | backend/day-12 §6, backend/day-09 §8 |
| Exercise: custom logging annotation with around advice | Partly | custom annotations are in backend/day-50, but not as an aspect |

## M7: Advanced Spring Boot and REST API

| Topic | Status | Where |
|---|---|---|
| Auto-configuration, AutoConfiguration.imports, @Conditional | Covered | backend/day-09 §13, backend/day-12 |
| Custom auto-configuration | Partly | explained, not built (same gap as the custom starter) |
| Spring Boot startup lifecycle | Covered | backend/day-11 §4, §13 |
| Externalized config, @ConfigurationProperties, profiles and Environment | Covered | backend/day-11 §5–11 |
| REST principles, constraints, HTTP methods, status codes | Covered | backend/day-06, backend/day-07, backend/day-32 §3 |
| Idempotency (idempotent payment API) | Covered | backend/day-32 §5, low-level-design/day-46, system-design/day-17 |
| API versioning | Covered | backend/day-32 §8 |
| Pagination and sorting, cursor-based | Covered | backend/day-32 §4, backend/day-03 §11 |
| Global exception handling | Covered | backend/day-13 §9–10, backend/day-10 §9 |
| DTO and entity separation | Covered | backend/day-14, backend/day-10, backend/day-07 |
| Bean Validation, custom validators | Covered | backend/day-13 §4–7 |
| Jackson serialization, custom ObjectMapper | Partly | a few mentions in backend/day-09 and backend/day-10 §7 (message converters). No Jackson day |
| Content negotiation | Covered | backend/day-10 §7 |
| Multipart and large file uploads | Covered | backend/day-46 (100 MB upload on a 64 MB heap, resumable uploads) |
| OpenAPI / Swagger | Missing | only named in passing |
| Rate limiting | Covered | system-design/day-07, system-design/day-11, low-level-design/day-11 |
| API gateway | Covered | system-design/day-08 |
| Graceful shutdown | Covered | backend/day-60, backend/day-21 §7 |
| Actuator, custom health indicator, liveness and readiness | Covered | backend/day-18 (custom `HealthIndicator`), backend/day-21 §10 |
| PUT vs PATCH | Covered | backend/day-07, backend/day-32 practice P9 (merge patch) |
| Backward-compatible APIs | Covered | backend/day-32 §8, backend/day-28 (expand/contract) |

## M8: Advanced Hibernate and Spring Data JPA

| Topic | Status | Where |
|---|---|---|
| JPA spec, Hibernate architecture (SessionFactory, Session, ActionQueue) | Partly | backend/day-14 §3–4 explains the persistence context. The architecture layers aren't drawn |
| Persistence context, entity lifecycle | Covered | backend/day-14 §4, backend/day-14 practice P1 |
| First-level cache | Covered | backend/day-14 §4 |
| Second-level cache, query cache | Missing | no lesson |
| Dirty checking, flush vs commit, write-behind | Covered | backend/day-14 §4–5 |
| Entity proxy, lazy vs eager, LazyInitializationException | Covered | backend/day-14 §6 |
| N+1, fetch join, EntityGraph, batch fetching | Covered | backend/day-14 §7–8, backend/day-23 §4–6 (queries counted on a real database) |
| JDBC batching | Covered | backend/day-14, backend/day-05 §9 |
| JPQL | Covered | backend/day-14 §13 |
| Criteria API | Missing | no lesson |
| Native SQL, @Query, projections | Covered | backend/day-23 §7 |
| Specification API | Missing | no lesson |
| Custom repository (fragments, Impl class) | Missing | no lesson |
| Optimistic / pessimistic locking, @Version | Covered | backend/day-14 §11, backend/day-23 §8–10 |
| Cascade types, orphanRemoval | Partly | backend/day-14 practice P12 only |
| Inheritance mapping (SINGLE_TABLE, JOINED, TABLE_PER_CLASS) | Missing | no lesson |
| Composite primary keys (@EmbeddedId, @IdClass) | Missing | no lesson |
| Entity auditing (@CreatedDate, Envers) | Missing | no lesson |
| Transaction boundaries, Open Session in View | Covered | backend/day-14 §12, backend/day-23 §11 |
| Hibernate performance tuning | Covered | backend/day-23, dev-essentials/day-10 §10 |

## M9: Advanced Spring Security

| Topic | Status | Where |
|---|---|---|
| Filter architecture: DelegatingFilterProxy, FilterChainProxy, SecurityFilterChain | Covered | backend/day-16 §4 |
| AuthenticationManager, AuthenticationProvider, authN and authZ flows | Covered | backend/day-16 §5, §7 |
| SecurityContextHolder, SecurityContext persistence | Covered | backend/day-16, backend/day-70 (ThreadLocal context) |
| UserDetailsService, PasswordEncoder, BCrypt and Argon2 | Covered | backend/day-16 §6, dev-essentials/day-19 §4 |
| JWT architecture, signature and claims | Covered | backend/day-24 §4–6, backend/day-16 §8 (JWT built by hand) |
| Access and refresh tokens, rotation, revocation | Covered | backend/day-24 §10, backend/day-24 practice P11 (jti deny-list) |
| Secure refresh-token storage | Covered | frontend-for-backend-devs/day-10 §8–9, backend/day-24 |
| OAuth 2.0, OIDC, authorization code + PKCE, client credentials, resource server | Covered | backend/day-24 §3, §8–9, backend/day-16 §9 |
| Method-level security | Covered | backend/day-16 §7 |
| RBAC vs ABAC | Partly | roles in backend/day-16; ABAC appears in system-design/day-95, not compared side by side |
| CSRF, CORS | Covered | backend/day-16 §10, frontend-for-backend-devs/day-10 §1–6, §10 |
| XSS, SQL injection prevention | Covered | dev-essentials/day-19 §3, §5, backend/day-05 §5 |
| Session fixation | Partly | one line in backend/day-16 and dev-essentials/day-19 |
| Secure cookie configuration | Covered | backend/day-16, frontend-for-backend-devs/day-10 §6 |
| Brute-force protection | Covered | backend/day-16 practice P8 and P10 (lockout, throttling) |
| Security testing | Covered | backend/day-16 §13 |
| Exercise: custom authentication filter (OncePerRequestFilter) | Partly | named once, not written |
| Exercise: OAuth2 login (client side) | Partly | the notes cover the resource-server side. `oauth2Login` isn't shown |

## M10: Microservices architecture

| Topic | Status | Where |
|---|---|---|
| Monolith vs microservices, design principles | Covered | backend/day-20 §16, system-design/day-02 |
| Domain-Driven Design, bounded context | Missing | no lesson |
| Database per service | Covered | backend/day-20 §16, projects/02 |
| Service discovery: Eureka, client-side vs server-side | Partly | system-design/day-63 (discovery and health checks in general). Eureka is only named |
| API gateway (the idea) | Covered | system-design/day-08, projects/02 |
| Spring Cloud Gateway | Missing | one mention |
| Config Server | Missing | no lesson |
| OpenFeign | Missing | no lesson |
| Load balancing | Covered | system-design/day-51, low-level-design/day-110 |
| Synchronous vs asynchronous communication | Covered | backend/day-20 §3–4, §10 |
| Resilience4j: circuit breaker, retry, timeout, bulkhead, rate limiter, fallback | Covered | backend/day-29 (patterns built and run, Resilience4j config "not run"), backend/day-20 §5–8 |
| Distributed tracing | Covered | backend/day-30 §5–6, system-design/day-44 |
| Centralized logging | Covered | system-design/day-52, backend/day-30 §7 |
| Service mesh | Partly | system-design/day-63 (sidecars) |
| Kubernetes service discovery | Covered | cloud-devops/day-06, dev-essentials/day-01 |
| Cascading failures | Covered | backend/day-22 §13, backend/day-29 |
| Data consistency between services | Covered | backend/day-20 §14–15 (sagas, outbox) |
| Exercise: three independent services, end to end | Partly | backend/day-20 §4 runs two real services. projects/02 is a design only |

## M11: Distributed systems and design patterns (the visible part of your paste)

| Topic | Status | Where |
|---|---|---|
| Distributed system fundamentals | Covered | system-design/day-02, system-design/day-05 |
| CAP, PACELC | Covered | system-design/day-05 |
| Consistency models, strong vs eventual | Covered | system-design/day-05, low-level-design/day-66 (CRDTs) |
| Distributed transactions, two-phase commit | Covered | low-level-design/day-62 (2PC coordinator built), system-design/day-73 |
| Saga, choreography vs orchestration | Covered | backend/day-20 §14, low-level-design/day-69 (saga orchestrator) |
| Transactional outbox | Covered | backend/day-20 §15, backend/day-19 §16, system-design/day-59 (CDC) |
| Inbox pattern | Covered | backend/day-20 §15 |

Your paste was cut off after "Inbox P...". If the rest of Module 11, or Modules 12 and 13, also list topics, send them and I'll add them here.

## Redis and Docker (stack check)

| Topic | Status | Where |
|---|---|---|
| Redis data types, TTL, eviction, cache-aside, stampedes | Covered | backend/day-27 §3–8, backend/day-65 |
| Redis locks, persistence, replication, Sentinel, Cluster | Covered | backend/day-27 §9–10, low-level-design/day-50 (fencing tokens) |
| Docker images, layers, Dockerfile, Compose, security | Covered | cloud-devops/day-04, day-05, backend/day-21 §4–5 |
| JVM in containers, probes, rolling deploys | Covered | backend/day-21 §8–14, dev-essentials/day-02 |

## React + TypeScript frontend

| Topic | Status | Where |
|---|---|---|
| Components, JSX, props, state, reconciliation | Covered | frontend-for-backend-devs/day-07 |
| Hooks (useState, useEffect, useRef, useMemo, useCallback, useReducer, useContext, custom hooks) | Covered | frontend-for-backend-devs/day-08 |
| State management (where state lives, global store, context + reducer, server vs client state, optimistic updates) | Covered | frontend-for-backend-devs/day-09 §10–15. Libraries such as Redux Toolkit and TanStack Query are only touched on |
| Routing (params, nested routes, protected routes) | Covered | frontend-for-backend-devs/day-09 §6–9, §16 |
| Forms and validation | Covered | frontend-for-backend-devs/day-09 §1–5 |
| Calling Spring Boot (CORS, cookies, tokens, errors, pagination) | Covered | frontend-for-backend-devs/day-10 |
| Performance (memo, code splitting with React.lazy and Suspense, list virtualization, Profiler) | Partly | memo in day-08 §9, tree shaking and hashes in day-11 §9–10, Web Vitals in day-01 §15. No lazy/Suspense, virtualization or Profiler |
| Testing (Vitest, Testing Library, mocks, E2E) | Covered | frontend-for-backend-devs/day-11 §15–19 |
| Scalable architecture (feature folders, shared UI kit, monorepo) | Partly | project layout in frontend-for-backend-devs/day-12 §2 only |
| TypeScript | Covered | frontend-for-backend-devs/day-06 (see M14a) |

## M14a: TypeScript advanced (Angular module, topic 1)

| Topic | Status | Where |
|---|---|---|
| Type inference | Covered | frontend-for-backend-devs/day-06 §2 |
| Interfaces vs type aliases, structural typing | Covered | frontend-for-backend-devs/day-06 §3 |
| Union types | Covered | frontend-for-backend-devs/day-06 §4 |
| Intersection types | Missing | not explained |
| Generics and constraints (`K extends keyof T`) | Covered | frontend-for-backend-devs/day-06 §7–8 |
| Utility types: Partial, Pick, Omit, Record, Readonly, Required | Covered | frontend-for-backend-devs/day-06 §9 |
| Conditional, mapped, template literal types | Covered | frontend-for-backend-devs/day-06 §14 |
| Type guards, narrowing, discriminated unions | Covered | frontend-for-backend-devs/day-06 §5, §10 |
| Enums vs unions | Covered | frontend-for-backend-devs/day-06 §4 |
| Decorators (what `@Component` really is) | Missing | not explained |
| Modules (ES modules vs CommonJS) | Covered | frontend-for-backend-devs/day-11 §6–7 |
| Strict mode, async/await, Promise internals, event loop | Covered | frontend-for-backend-devs/day-06 §11, §15, frontend-for-backend-devs/day-05 (event loop, microtasks, Promise.all, AbortController) |

## M14b: Angular (topics 2 to 15)

Only general web lessons touch these. There's no Angular code anywhere in the notes.

| Topic | Status | Where |
|---|---|---|
| 2. Fundamentals: architecture, CLI, standalone vs NgModules, templates and binding, directives, pipes, lifecycle hooks, view encapsulation, content projection, template refs, dynamic components, inputs/outputs, signal inputs/outputs | Missing | none |
| 3. Change detection: Default vs OnPush, Zone.js, zoneless, signals (signal, computed, effect), RxJS vs signals, @defer, @if/@for/@switch with track | Missing | none |
| 4. Angular DI: injector hierarchy, EnvironmentInjector/ElementInjector, providedIn root, InjectionToken, useClass/useValue/useFactory/useExisting, multi providers, optional injection, circular dependencies | Missing | none. The Spring DI lessons (backend/day-09, backend/day-12, low-level-design/day-113) give a useful comparison |
| 5. RxJS: Observable/Observer/Subscription, Subjects, cold vs hot, operators (switchMap, mergeMap, concatMap, exhaustMap, debounceTime, combineLatest, forkJoin, shareReplay ...), higher-order observables, unsubscribe, takeUntilDestroyed, async pipe, leaks, signals interop | Missing | none for RxJS itself. Project Reactor in dev-essentials/day-14 teaches the same ideas (laziness, flatMap vs concatMap, backpressure), so it's a good bridge |
| 6. Router: params, query params, child routes, lazy loading, preloading, guards (CanActivate, CanActivateChild, CanDeactivate, CanMatch, functional guards), resolvers, navigation events, role-based routing | Missing | none. The routing ideas carry over from React (frontend-for-backend-devs/day-09 §6–9) |
| 7. Forms: template-driven vs reactive, FormControl/FormGroup/FormArray/FormBuilder, sync/async/cross-field validators, dynamic and nested forms, ControlValueAccessor, typed forms | Missing | none |
| 8. HttpClient: functional interceptors, auth/JWT, error handling, retry, cancellation, timeout, progress, caching, Spring Boot integration | Missing | none for Angular. The Spring side is ready (frontend-for-backend-devs/day-10, backend/day-16, backend/day-24) |
| 9. State: services, signals, NgRx (store, actions, reducers, selectors, effects, entity), ComponentStore, SignalStore, server vs client state, optimistic updates, cache invalidation | Missing | none for Angular. General ideas in frontend-for-backend-devs/day-09 §10–15 |
| 10. Angular Material and UI: tables, sorting, pagination, dialog, forms, theming, responsive design, ARIA, Flexbox/Grid, Tailwind | Partly | Flexbox, Grid, responsive and ARIA covered in frontend-for-backend-devs/day-02, day-03. Material, theming and Tailwind missing |
| 11. Architecture: feature-based structure, smart vs presentational, facade, clean architecture, Nx monorepo, micro frontends and Module Federation, multi-tenant | Missing | none. Backend multi-tenancy (backend/day-47) is unrelated to the frontend version |
| 12. Security: DomSanitizer, JWT, refresh tokens, guards, OAuth2/OIDC, CSRF, CORS, CSP, cookies, browser storage | Partly | JWT, refresh, CSRF, CORS, CSP, cookies and storage covered in general (frontend-for-backend-devs/day-01 §13, day-10, dev-essentials/day-19, backend/day-16 §11). DomSanitizer, route guards and OIDC in an SPA missing |
| 13. Performance: OnPush, track, lazy loading, code splitting, tree shaking, AOT vs JIT, @defer, virtual scrolling, Lighthouse, DevTools, Web Vitals | Partly | tree shaking and bundling in frontend-for-backend-devs/day-11 §8–10, DevTools and Web Vitals in day-01 §15. Everything Angular-specific missing |
| 14. Testing: TestBed, ComponentFixture, mocks, HTTP/router/forms testing, marble testing, Jest/Vitest, Playwright/Cypress | Partly | Vitest, mocks and E2E in general in frontend-for-backend-devs/day-11 §15–19. TestBed, HttpTestingController and marble tests missing |
| 15. Advanced: SSR/SSG, hydration (incremental too), PWA and service workers, WebSockets/SSE, i18n, Ivy compiler, CLI builders and schematics | Partly | WebSockets and SSE covered on the server side (backend/day-45). The rest is missing |

---

## Gap list as ready-to-write days (proposed new track `fullstack-roadmap/`, days R1, R2, ...)

This follows your 6-month plan, one phase per month. Each day is one lesson file plus a practice file (about 12 problems), in the same style and with the same checks as the other tracks. Where a tool isn't on the box (Spring, PostgreSQL, Angular), the day would try to install it first, so the code is really run, as was done for Kafka, MongoDB and Cassandra.

Suggested files: `fullstack-roadmap/INDEX.md`, `fullstack-roadmap/day-R01-<slug>.md`, `fullstack-roadmap/day-R01-practice-problems.md`, and so on.

### Phase M1 (month 1): Java, JVM, concurrency
| Day | Title | Topics (status it fixes) |
|---|---|---|
| R1 | Class loading end to end | Bootstrap, Platform and Application loaders. Parent delegation step by step. A custom ClassLoader (`findClass`/`defineClass`). Loading → linking (verify, prepare, resolve) → initialization with `-Xlog:class+load`. Classloader leaks in redeploys (WildFly). All five runtime areas, including the PC register and native method stack. Your JVM architecture diagram, drawn and explained. (fixes 4 Partly in M1) |
| R2 | Inside HotSpot: interpreter, JIT and escape analysis | Tiered C1/C2, code cache, inlining, deoptimization, `-XX:+PrintCompilation`. Escape analysis and scalar replacement measured with allocation counters, with `-XX:-DoEscapeAnalysis` as the control. Reading a JFR file the way JMC shows it, with `jfr print`/`jfr summary`. (fixes 3 Partly in M1) |
| R3 | Concurrency leftovers and two big exercises | Exchanger. Livelock and starvation demos. Thread scheduling and priorities. Structured concurrency (`StructuredTaskScope`, a JDK 21 preview). Making 10,000 API calls with bounded concurrency, comparing a pool, virtual threads plus a semaphore, and CompletableFuture. A concurrent file-processing app. (fixes 1 Missing, 3 Partly in M2) |
| R4 | Compile-time Java: annotation processing | `AbstractProcessor` generating code, how Lombok and MapStruct use it, plus the generic repository exercise. (fixes 1 Missing in M3) |

### Phase M2 (month 2): SQL, Spring internals, Spring Boot
| Day | Title | Topics |
|---|---|---|
| R5 | PostgreSQL for a MySQL developer | `EXPLAIN (ANALYZE, BUFFERS)`, seq vs index vs bitmap scans, partial and expression indexes in PostgreSQL, statistics, pg_stat_statements, MVCC bloat and VACUUM, PostgreSQL's isolation levels. (fixes Postgres Partly in Stack and M4) |
| R6 | Schema design: normalization, partitioning, replication | 1NF to BCNF with worked tables, when to denormalize, declarative partitioning, streaming replication and replica lag, read-your-writes. (fixes 1 Missing, 2 Partly in M4) |
| R7 | JDBC and HikariCP leftovers | CallableStatement and stored procedures, query vs statement vs socket timeouts, HikariCP internals (ConcurrentBag, housekeeper, maxLifetime), pool metrics through Micrometer/Actuator, a step-by-step diagnosis of "Connection is not available". (fixes 1 Missing, 3 Partly in M5) |
| R8 | Spring AOP for real, plus SpEL | `@Aspect`, pointcut expressions, the five advice types, an `@Around` logging annotation, aspect ordering, what proxies can't advise, SpEL in `@Value`, `@Cacheable` and `@PreAuthorize`. (fixes 3 Partly in M6) |
| R9 | Build your own Spring Boot starter | A custom auto-configuration, `AutoConfiguration.imports`, `@ConditionalOn*`, `@ConfigurationProperties` metadata, testing with `ApplicationContextRunner`. (fixes 1 Partly in M6, 1 Partly in M7) |
| R10 | Jackson and OpenAPI | ObjectMapper customisation, java.time, unknown fields, polymorphic types, views and mix-ins, springdoc OpenAPI and Swagger UI, contract-first vs code-first. (fixes 1 Missing, 1 Partly in M7) |

### Phase M3 (month 3): Hibernate, Security, microservices
| Day | Title | Topics |
|---|---|---|
| R11 | Hibernate mapping in depth | Architecture (SessionFactory, Session, ActionQueue), cascade types and orphanRemoval, inheritance mapping (three strategies with the SQL each one produces), composite keys, auditing (Spring Data auditing and Envers). (fixes 5 Missing/Partly in M8) |
| R12 | Dynamic queries and caching in JPA | Criteria API, Specifications, custom repository fragments, second-level and query cache (with what goes wrong). (fixes 4 Missing in M8) |
| R13 | Spring Security leftovers | A custom authentication filter (`OncePerRequestFilter`), OAuth2 login on the client side, session fixation, RBAC vs ABAC side by side, security integration tests. (fixes 4 Partly in M9) |
| R14 | Spring Cloud in practice | Eureka (client- vs server-side discovery), Spring Cloud Gateway routes and filters, Config Server, OpenFeign with Resilience4j, Kubernetes-native discovery as the alternative, service mesh basics. (fixes 3 Missing, 2 Partly in M10) |
| R15 | DDD and bounded contexts, plus the three-service exercise | Aggregates, entities and value objects, context maps, splitting a monolith, three services end to end. (fixes 1 Missing, 1 Partly in M10) |

### Phase M4 (month 4): Angular, TypeScript, RxJS (your priority for Java + Angular roles)
| Day | Title | Topics |
|---|---|---|
| R16 | TypeScript gaps and Angular foundations | Intersection types, decorators, then Angular architecture, CLI, standalone vs NgModules, templates and the four kinds of data binding. (fixes 2 Missing in M14a, starts topic 2) |
| R17 | Angular components in depth | Built-in and custom directives, built-in and custom pipes, lifecycle hooks, view encapsulation, content projection, template refs, dynamic components, inputs/outputs and signal inputs/outputs. (topic 2) |
| R18 | Change detection and signals | Default vs OnPush, Zone.js, zoneless, `signal`/`computed`/`effect`, `@if`/`@for`/`@switch` with track, `@defer`. (topic 3) |
| R19 | Angular dependency injection | Injector hierarchy, EnvironmentInjector vs ElementInjector, providedIn root, InjectionToken, the four `use*` providers, multi providers, optional injection, circular dependencies, compared with Spring DI. (topic 4) |
| R20 | RxJS 1: the core | Observable, Observer, Subscription, the four Subjects, cold vs hot, map/filter/tap/debounceTime/distinctUntilChanged/catchError/retry, mapped to the Reactor you already know. (topic 5) |
| R21 | RxJS 2: higher-order and real apps | switchMap vs mergeMap vs concatMap vs exhaustMap, forkJoin/combineLatest/zip/withLatestFrom, shareReplay, unsubscribe strategies, takeUntilDestroyed, async pipe, leak hunting, signals interop, marble tests. (topic 5) |
| R22 | Angular Router | Params and query params, child routes, lazy loading and preloading, functional guards (CanActivate, CanActivateChild, CanDeactivate, CanMatch), resolvers, navigation events, role-based routing. (topic 6) |
| R23 | Angular Forms | Template-driven vs reactive, typed forms, FormControl/FormGroup/FormArray/FormBuilder, sync/async/cross-field validators, dynamic nested forms, ControlValueAccessor. (topic 7) |
| R24 | HttpClient with Spring Boot | Functional interceptors, JWT attach and single refresh, error mapping (ProblemDetail), retry, timeout, cancellation, upload/download progress, caching, CORS/CSRF against a Spring backend. (topic 8) |

### Phase M5 (month 5): Angular advanced, Kafka, system design
Kafka and system design are already covered in depth (backend/day-25, dev-essentials/day-16, 131 system-design days), so this month needs revision there rather than new days.
| Day | Title | Topics |
|---|---|---|
| R25 | State management in Angular | Services plus signals, NgRx (store, actions, reducers, selectors, effects, entity), ComponentStore, SignalStore, server vs client state, optimistic updates, cache invalidation. (topic 9) |
| R26 | Angular Material and UI | Table with sort and paginator, dialog, form fields, theming, responsive layouts, ARIA, Tailwind. (topic 10) |
| R27 | Angular architecture and security | Feature-based structure, smart vs presentational, facade, clean architecture, Nx monorepo, micro frontends and Module Federation, multi-tenant UI, DomSanitizer, CSP, guards with OIDC. (topics 11 and 12) |
| R28 | Angular performance and testing | OnPush and track, lazy loading, bundle budgets, AOT vs JIT, virtual scrolling, Lighthouse and Web Vitals, TestBed, ComponentFixture, HttpTestingController, router and forms tests, Jest/Vitest, Playwright. (topics 13 and 14) |
| R29 | Angular advanced | SSR/SSG, hydration (including incremental), PWA and service workers, WebSockets/SSE from Angular, i18n, the Ivy compiler, CLI builders and schematics. (topic 15) |
| R30 (optional) | React performance and architecture | React.lazy and Suspense, list virtualization, Profiler, feature folders and a shared UI kit. Do this only if you also target React roles. (fixes 2 Partly in React) |

### Phase M6 (month 6): Docker, AWS, project
Docker, Kubernetes and AWS are covered (cloud-devops, dev-essentials days 1 to 5). One new day ties everything together:
| Day | Title | Topics |
|---|---|---|
| R31 | Capstone: Spring Boot + Angular + PostgreSQL + Kafka + Redis on Docker, Kubernetes and AWS | Builds on projects/02 (e-commerce microservices): an Angular front end, a gateway, three services, the outbox to Kafka, a Redis cache, Compose locally, then Kubernetes and AWS, CI/CD, and how to tell it as an interview story. |

**Size of the plan:** 30 core days (R1–R29 and R31), plus R30 if you also want React. That's about one new day every 4 to 5 days across 6 months, leaving room for revision and your daily lessons.

## Notes and surprises
- **Angular is a full gap:** zero lessons, even though it's your first priority. Your TypeScript (Frontend Day 6), async JavaScript (Day 5) and Reactor (Dev Essentials Day 14) lessons make a good base for it.
- **Spring wasn't installed on the box** when the Spring/Hibernate/Security days were written. Those days explain the internals by rebuilding them in plain Java (a mini container, hand-built proxies, a JWT built by hand) and mark the real Spring code as "not run". Some examples say Spring Boot 4, while your roadmap says 3.x. The ideas are the same, but versions differ in places, such as `@Fallback` beans.
- **All SQL ran on SQLite.** MySQL and PostgreSQL behaviour is from memory in the dialect sections, which is why PostgreSQL shows as Partly.
- **The JVM GC coverage is stronger than the roadmap asks:** all five collectors were run on the same test with real pause numbers (backend/day-33 §5). The class-loader hierarchy, which comes up in many interviews, is thin by comparison.
- **The backend track has no Day 15.** The files go from day-14 to day-16. That's harmless, but worth knowing when you search.
- **Your paste was cut off** in Module 11 at "Inbox P...". Modules 12 and 13, if they exist, weren't checked.
