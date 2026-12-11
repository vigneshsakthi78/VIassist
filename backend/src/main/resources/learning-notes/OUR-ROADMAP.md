# OUR ROADMAP: Vicky's 6-month Java + Angular full stack plan

> **In one line:** your 6-month plan, week by week, built from the notes we already wrote plus the gap days (R1–R31) still to write. Nothing we prepared was removed.
>
> **Picture:** a train timetable. Every station (lesson) has a platform (a week), and the extra stations that aren't on your official route are still on the map, under "Extra tracks".

_Generated 2026-12-09 15:22 IST by `python3 scratch/build_our_roadmap.py` (run it from `/home/box/learning-notes`). Re-run it any time: done/planned updates itself from the files on disk._

## Status at a glance

- **Files placed: 1295 of 1295 markdown files** (lessons, practice sets, revision kits and track indexes). Nothing was dropped.
- **Lesson files placed: 608 of 608** (not counting practice, revision and INDEX files).
- **Plan items: 292 done, 0 planned.**
- **Gap days from the roadmap audit (R-days): 31 of 31 written, 0 planned.** R1–R15 are the backend gaps; R16–R29 are Angular; R30 is optional React; R31 is the capstone.
- ✅ done = the file exists, so open it. ⏳ planned = an R-day from [roadmap-coverage.md](roadmap-coverage.md) that isn't written yet.

## How to use this roadmap

1. **Go week by week, top to bottom.** Each week has its main lessons, then a "DSA this week" block. The order inside a week is the order to read in.
2. **Every lesson has a practice file.** Do it the same day or the next day. That is where the CP-style problems are.
3. **Planned (⏳) items** are the gaps found when your pasted roadmap was checked against the notes. Until one is written, read the closest done lesson in that week and the topic list in [roadmap-coverage.md](roadmap-coverage.md).
4. **Nothing extra was removed.** Topics we prepared that are not in your pasted roadmap are placed in the week where they fit, or listed under [Extra tracks beyond the roadmap (kept)](#extra-tracks-beyond-the-roadmap-kept).
5. **One week of slack per month is normal.** If a week runs long, push the next one rather than skipping. A week here is about 6 study days.
6. **Your pasted roadmap was cut off** in Module 11 at "Transactional Outbox, Inbox P...". Anything after that point (the rest of Module 11, and Modules 12–13 if they exist) is **pending your full paste**. Month 3 Week 12 covers Module 11 only up to the cut. The Angular Module 14 and the 6-month plan you sent are fully included.
7. **Angular comes first, React is kept.** Your plan says to prioritise Angular for Java + Angular roles. The React lessons (Frontend Days 7–12) were not removed. They sit in Week 18 as the alternative, and R30 stays optional.

## Daily routine (about 2 hours on a work day)

| Block | Time | What |
|---|---|---|
| DSA | 30–40 min | One problem from this week's DSA day or its problem-bank file. Say the pattern aloud, write Java, give the dry run and the Big-O. |
| Lesson | 45–60 min | The next lesson in this week's list. Read the one-line summary and the picture first, then the body, then run or trace the code. |
| Revision | 15–20 min | Flashcards plus yesterday's weak spots ([spaced repetition schedule](grand-revision/spaced-repetition-schedule.md), [master flashcards](grand-revision/master-flashcards.md)). |
| Weekend | 2–3 h | The week's practice files, one HLD or LLD case from the Extra tracks, and one mock (the revision kits below). Tick your [progress tracker](grand-revision/progress-tracker.md). |

## The 6-month plan at a glance

| Month | Main focus (your plan) | Weeks |
|---|---|---|
| 1 | Advanced Java + JVM + Concurrency | 1–4 |
| 2 | SQL + Spring internals + Spring Boot | 5–8 |
| 3 | Hibernate + Security + Microservices | 9–12 |
| 4 | Angular + TypeScript + RxJS | 13–16 |
| 5 | Angular advanced + Kafka + System design | 17–20 |
| 6 | Docker + AWS + Enterprise project | 21–24 |
| All | DSA and interview questions in parallel | every week |

## Month 1: Advanced Java, JVM and concurrency

Roadmap Modules 1–3.


### Week 1: JVM internals and memory (Module 1)

- ✅ done: [Java DSA 49: jvm memory gc](java-dsa/day-49-jvm-memory-gc.md) · [practice](java-dsa/day-49-practice-problems.md)
- ✅ done: [Backend 33: jvm memory garbage collection](backend/day-33-jvm-memory-garbage-collection.md) · [practice](backend/day-33-practice-problems.md)
- ✅ done: [Fullstack Roadmap R1: class loading end to end](fullstack-roadmap/day-R01-class-loading-end-to-end.md) · [practice](fullstack-roadmap/day-R01-practice.md)
- ✅ done: [Fullstack Roadmap R2: inside hotspot jit](fullstack-roadmap/day-R02-inside-hotspot-jit.md) · [practice](fullstack-roadmap/day-R02-practice.md)
- ✅ done: [Backend 58: diagnosing a running jvm](backend/day-58-diagnosing-a-running-jvm.md) · [practice](backend/day-58-practice-problems.md)
- ✅ done: [Backend 55: packaging and running java](backend/day-55-packaging-and-running-java.md) · [practice](backend/day-55-practice-problems.md)
- ✅ done: [Backend 60: graceful shutdown and jvm lifecycle](backend/day-60-graceful-shutdown-and-jvm-lifecycle.md) · [practice](backend/day-60-practice-problems.md)
- ✅ done: [LLD 92: mark sweep and mark compact garbage collector](low-level-design/day-92-mark-sweep-and-mark-compact-garbage-collector.md) · [practice](low-level-design/day-92-practice-problems.md)
- ✅ done: [Dev Essentials 20: linux shell debugging for java developers](dev-essentials/day-20-linux-shell-debugging-for-java-developers.md) · [practice](dev-essentials/day-20-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 12: big o notation](java-dsa/day-12-big-o-notation.md) · [practice](java-dsa/day-12-practice-problems.md)
- ✅ done: [Java DSA 13: array problem patterns](java-dsa/day-13-array-problem-patterns.md) · [practice](java-dsa/day-13-practice-problems.md)
- ✅ done: [Java DSA problem-bank 4: prefix sums](java-dsa/problem-bank/04-prefix-sums.md)

### Week 2: Concurrency foundations (Module 2, part 1)

- ✅ done: [Java DSA 48: concurrency basics](java-dsa/day-48-concurrency-basics.md) · [practice](java-dsa/day-48-practice-problems.md)
- ✅ done: [Backend 34: java memory model concurrency](backend/day-34-java-memory-model-concurrency.md) · [practice](backend/day-34-practice-problems.md)
- ✅ done: [Backend 68: locks and synchronizers](backend/day-68-locks-and-synchronizers.md) · [practice](backend/day-68-practice-problems.md)
- ✅ done: [Backend 69: lock free programming cas and atomics](backend/day-69-lock-free-programming-cas-and-atomics.md) · [practice](backend/day-69-practice-problems.md)
- ✅ done: [Backend 70: thread local state and request context](backend/day-70-thread-local-state-and-request-context.md) · [practice](backend/day-70-practice-problems.md)
- ✅ done: [Backend 52: completablefuture async composition](backend/day-52-completablefuture-async-composition.md) · [practice](backend/day-52-practice-problems.md)
- ✅ done: [Backend 67: parallel streams and fork join](backend/day-67-parallel-streams-and-fork-join.md) · [practice](backend/day-67-practice-problems.md)
- ✅ done: [Backend 26: performance pools virtual threads](backend/day-26-performance-pools-virtual-threads.md) · [practice](backend/day-26-practice-problems.md)
- ✅ done: [Backend 59: backpressure and bounded queues](backend/day-59-backpressure-and-bounded-queues.md) · [practice](backend/day-59-practice-problems.md)
- ✅ done: [Backend 61: timers and scheduled work](backend/day-61-timers-and-scheduled-work.md) · [practice](backend/day-61-practice-problems.md)
- ✅ done: [LLD 5: concurrency in lld](low-level-design/day-05-concurrency-in-lld.md)
- ✅ done: [Fullstack Roadmap R3: concurrency leftovers](fullstack-roadmap/day-R03-concurrency-leftovers.md) · [practice](fullstack-roadmap/day-R03-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 14: two pointers](java-dsa/day-14-two-pointers.md) · [practice](java-dsa/day-14-practice-problems.md)
- ✅ done: [Java DSA problem-bank 2: two pointers](java-dsa/problem-bank/02-two-pointers.md)
- ✅ done: [Java DSA 15: sliding window](java-dsa/day-15-sliding-window.md) · [practice](java-dsa/day-15-practice-problems.md)
- ✅ done: [Java DSA problem-bank 3: sliding window](java-dsa/problem-bank/03-sliding-window.md)

### Week 3: Concurrency internals: how the JDK classes work inside (Module 2, part 2)

- ✅ done: [Backend 79: how concurrenthashmap works inside](backend/day-79-how-concurrenthashmap-works-inside.md) · [practice](backend/day-79-practice-problems.md)
- ✅ done: [Backend 82: how arrayblockingqueue linkedblockingqueue synchronousqueue work inside](backend/day-82-how-arrayblockingqueue-linkedblockingqueue-synchronousqueue-work-inside.md) · [practice](backend/day-82-practice-problems.md)
- ✅ done: [Backend 83: how threadpoolexecutor works inside](backend/day-83-how-threadpoolexecutor-works-inside.md) · [practice](backend/day-83-practice-problems.md)
- ✅ done: [Backend 84: how copyonwritearraylist and concurrentskiplistmap work inside](backend/day-84-how-copyonwritearraylist-and-concurrentskiplistmap-work-inside.md) · [practice](backend/day-84-practice-problems.md)
- ✅ done: [Backend 85: how abstractqueuedsynchronizer works inside](backend/day-85-how-abstractqueuedsynchronizer-works-inside.md) · [practice](backend/day-85-practice-problems.md)
- ✅ done: [Backend 86: how longadder and longaccumulator work inside](backend/day-86-how-longadder-and-longaccumulator-work-inside.md) · [practice](backend/day-86-practice-problems.md)
- ✅ done: [Backend 87: how completablefuture works inside](backend/day-87-how-completablefuture-works-inside.md) · [practice](backend/day-87-practice-problems.md)
- ✅ done: [Backend 88: how forkjoinpool works inside](backend/day-88-how-forkjoinpool-works-inside.md) · [practice](backend/day-88-practice-problems.md)
- ✅ done: [Backend 90: how virtual threads work inside](backend/day-90-how-virtual-threads-work-inside.md) · [practice](backend/day-90-practice-problems.md)
- ✅ done: [Backend 91: how readwritelock and stampedlock work inside](backend/day-91-how-readwritelock-and-stampedlock-work-inside.md) · [practice](backend/day-91-practice-problems.md)
- ✅ done: [Backend 92: how threadlocal works inside](backend/day-92-how-threadlocal-works-inside.md) · [practice](backend/day-92-practice-problems.md)
- ✅ done: [Backend 96: how concurrentlinkedqueue works inside](backend/day-96-how-concurrentlinkedqueue-works-inside.md) · [practice](backend/day-96-practice-problems.md)
- ✅ done: [Backend 97: how priorityblockingqueue and delayqueue work inside](backend/day-97-how-priorityblockingqueue-and-delayqueue-work-inside.md) · [practice](backend/day-97-practice-problems.md)
- ✅ done: [Backend 99: how cyclicbarrier and phaser work inside](backend/day-99-how-cyclicbarrier-and-phaser-work-inside.md) · [practice](backend/day-99-practice-problems.md)
- ✅ done: [LLD 54: thread pool executor](low-level-design/day-54-thread-pool-executor.md) · [practice](low-level-design/day-54-practice-problems.md)
- ✅ done: [LLD 90: ring buffer like the lmax disruptor](low-level-design/day-90-ring-buffer-like-the-lmax-disruptor.md) · [practice](low-level-design/day-90-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 16: hashing hashmap hashset](java-dsa/day-16-hashing-hashmap-hashset.md) · [practice](java-dsa/day-16-practice-problems.md)
- ✅ done: [Java DSA problem-bank 1: arrays and hashing](java-dsa/problem-bank/01-arrays-and-hashing.md)
- ✅ done: [Java DSA 17: stacks and queues](java-dsa/day-17-stacks-and-queues.md) · [practice](java-dsa/day-17-practice-problems.md)
- ✅ done: [Java DSA problem-bank 5: stack and monotonic stack](java-dsa/problem-bank/05-stack-and-monotonic-stack.md)

### Week 4: Language internals (Module 3)

- ✅ done: [Java DSA 42: exceptions](java-dsa/day-42-exceptions.md) · [practice](java-dsa/day-42-practice-problems.md)
- ✅ done: [Java DSA 43: generics](java-dsa/day-43-generics.md) · [practice](java-dsa/day-43-practice-problems.md)
- ✅ done: [Java DSA 44: collections framework](java-dsa/day-44-collections-framework.md) · [practice](java-dsa/day-44-practice-problems.md)
- ✅ done: [Java DSA 45: lambdas functional interfaces](java-dsa/day-45-lambdas-functional-interfaces.md) · [practice](java-dsa/day-45-practice-problems.md)
- ✅ done: [Java DSA 46: streams api](java-dsa/day-46-streams-api.md) · [practice](java-dsa/day-46-practice-problems.md)
- ✅ done: [Java DSA 47: optional immutability records](java-dsa/day-47-optional-immutability-records.md) · [practice](java-dsa/day-47-practice-problems.md)
- ✅ done: [Java DSA 50: java io nio](java-dsa/day-50-java-io-nio.md) · [practice](java-dsa/day-50-practice-problems.md)
- ✅ done: [Java DSA 51: solid design patterns](java-dsa/day-51-solid-design-patterns.md) · [practice](java-dsa/day-51-practice-problems.md)
- ✅ done: [Java DSA 52: modern java](java-dsa/day-52-modern-java.md) · [practice](java-dsa/day-52-practice-problems.md)
- ✅ done: [Java DSA 53: unit testing junit5](java-dsa/day-53-unit-testing-junit5.md) · [practice](java-dsa/day-53-practice-problems.md)
- ✅ done: [Backend 50: generics reflection annotations](backend/day-50-generics-reflection-annotations.md) · [practice](backend/day-50-practice-problems.md)
- ✅ done: [Backend 51: collections and streams](backend/day-51-collections-and-streams.md) · [practice](backend/day-51-practice-problems.md)
- ✅ done: [Backend 53: exceptions and error handling](backend/day-53-exceptions-and-error-handling.md) · [practice](backend/day-53-practice-problems.md)
- ✅ done: [Backend 54: records sealed types pattern matching](backend/day-54-records-sealed-types-pattern-matching.md) · [practice](backend/day-54-practice-problems.md)
- ✅ done: [Backend 56: strings in depth](backend/day-56-strings-in-depth.md) · [practice](backend/day-56-practice-problems.md)
- ✅ done: [Backend 35: serialization formats compression](backend/day-35-serialization-formats-compression.md) · [practice](backend/day-35-practice-problems.md)
- ✅ done: [Backend 40: java io nio](backend/day-40-java-io-nio.md) · [practice](backend/day-40-practice-problems.md)
- ✅ done: [Backend 76: how hashmap works inside](backend/day-76-how-hashmap-works-inside.md) · [practice](backend/day-76-practice-problems.md)
- ✅ done: [Backend 77: how arraylist arraydeque priorityqueue work inside](backend/day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md) · [practice](backend/day-77-practice-problems.md)
- ✅ done: [Backend 78: how treemap works inside](backend/day-78-how-treemap-works-inside.md) · [practice](backend/day-78-practice-problems.md)
- ✅ done: [Backend 80: how linkedhashmap works inside](backend/day-80-how-linkedhashmap-works-inside.md) · [practice](backend/day-80-practice-problems.md)
- ✅ done: [Backend 81: how enumset enummap identityhashmap weakhashmap work inside](backend/day-81-how-enumset-enummap-identityhashmap-weakhashmap-work-inside.md) · [practice](backend/day-81-practice-problems.md)
- ✅ done: [Backend 89: how java streams work inside](backend/day-89-how-java-streams-work-inside.md) · [practice](backend/day-89-practice-problems.md)
- ✅ done: [Backend 93: how string and stringbuilder work inside](backend/day-93-how-string-and-stringbuilder-work-inside.md) · [practice](backend/day-93-practice-problems.md)
- ✅ done: [Backend 95: how list of set of map of work inside](backend/day-95-how-list-of-set-of-map-of-work-inside.md) · [practice](backend/day-95-practice-problems.md)
- ✅ done: [Backend 98: how autoboxing and the integer cache work inside](backend/day-98-how-autoboxing-and-the-integer-cache-work-inside.md) · [practice](backend/day-98-practice-problems.md)
- ✅ done: [Fullstack Roadmap R4: annotation processing](fullstack-roadmap/day-R04-annotation-processing.md) · [practice](fullstack-roadmap/day-R04-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 18: recursion](java-dsa/day-18-recursion.md) · [practice](java-dsa/day-18-practice-problems.md)
- ✅ done: [Java DSA 19: sorting](java-dsa/day-19-sorting.md) · [practice](java-dsa/day-19-practice-problems.md)

## Month 2: SQL, Spring internals and Spring Boot

Roadmap Modules 4–7.


### Week 5: SQL and database internals (Module 4)

- ✅ done: [Backend 1: sql basics](backend/day-01-sql-basics.md) · [practice](backend/day-01-practice-problems.md)
- ✅ done: [Backend 2: joins and subqueries](backend/day-02-joins-and-subqueries.md) · [practice](backend/day-02-practice-problems.md)
- ✅ done: [Backend 3: indexes and btrees](backend/day-03-indexes-and-btrees.md) · [practice](backend/day-03-practice-problems.md)
- ✅ done: [Backend 4: transactions and isolation](backend/day-04-transactions-and-isolation.md) · [practice](backend/day-04-practice-problems.md)
- ✅ done: [Dev Essentials 10: sql tuning with explain](dev-essentials/day-10-sql-tuning-with-explain.md) · [practice](dev-essentials/day-10-practice-problems.md)
- ✅ done: [Dev Essentials 11: sql window functions and advanced queries](dev-essentials/day-11-sql-window-functions-and-advanced-queries.md) · [practice](dev-essentials/day-11-practice-problems.md)
- ✅ done: [Fullstack Roadmap R5: postgresql for mysql developers](fullstack-roadmap/day-R05-postgresql-for-mysql-developers.md) · [practice](fullstack-roadmap/day-R05-practice.md)
- ✅ done: [Fullstack Roadmap R6: schema design](fullstack-roadmap/day-R06-schema-design.md) · [practice](fullstack-roadmap/day-R06-practice.md)
- ✅ done: [Backend sql-problem-bank 1: filtering and sorting](backend/sql-problem-bank/01-filtering-and-sorting.md)
- ✅ done: [Backend sql-problem-bank 2: aggregation group by having](backend/sql-problem-bank/02-aggregation-group-by-having.md)
- ✅ done: [Backend sql-problem-bank 3: joins](backend/sql-problem-bank/03-joins.md)
- ✅ done: [Backend sql-problem-bank 4: subqueries and exists](backend/sql-problem-bank/04-subqueries-and-exists.md)
- ✅ done: [Backend sql-problem-bank 5: ctes and recursive ctes](backend/sql-problem-bank/05-ctes-and-recursive-ctes.md)
- ✅ done: [Backend sql-problem-bank 6: window functions](backend/sql-problem-bank/06-window-functions.md)
- ✅ done: [Backend sql-problem-bank 7: null handling and case](backend/sql-problem-bank/07-null-handling-and-case.md)
- ✅ done: [Backend sql-problem-bank 8: date and time](backend/sql-problem-bank/08-date-and-time.md)
- ✅ done: [Backend sql-problem-bank 9: set operations](backend/sql-problem-bank/09-set-operations.md)
- ✅ done: [Backend sql-problem-bank 10: gaps and islands](backend/sql-problem-bank/10-gaps-and-islands.md)
- ✅ done: [Backend sql-problem-bank 11: data modification and upserts](backend/sql-problem-bank/11-data-modification-and-upserts.md)
- ✅ done: [Backend sql-problem-bank 12: query performance](backend/sql-problem-bank/12-query-performance.md)
- ✅ done: [LLD 55: b plus tree index](low-level-design/day-55-b-plus-tree-index.md) · [practice](low-level-design/day-55-practice-problems.md)
- ✅ done: [LLD 51: mvcc key value store](low-level-design/day-51-mvcc-key-value-store.md) · [practice](low-level-design/day-51-practice-problems.md)
- ✅ done: [LLD 52: write ahead log](low-level-design/day-52-write-ahead-log.md) · [practice](low-level-design/day-52-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 20: binary search](java-dsa/day-20-binary-search.md) · [practice](java-dsa/day-20-practice-problems.md)
- ✅ done: [Java DSA problem-bank 6: binary search](java-dsa/problem-bank/06-binary-search.md)
- ✅ done: [Java DSA 21: linked lists](java-dsa/day-21-linked-lists.md) · [practice](java-dsa/day-21-practice-problems.md)
- ✅ done: [Java DSA problem-bank 7: linked list](java-dsa/problem-bank/07-linked-list.md)

### Week 6: JDBC, connection pools and the web underneath (Module 5)

- ✅ done: [Backend 5: jdbc](backend/day-05-jdbc.md) · [practice](backend/day-05-practice-problems.md)
- ✅ done: [Fullstack Roadmap R7: jdbc and hikaricp](fullstack-roadmap/day-R07-jdbc-and-hikaricp.md) · [practice](fullstack-roadmap/day-R07-practice.md)
- ✅ done: [LLD 41: connection pool](low-level-design/day-41-connection-pool.md) · [practice](low-level-design/day-41-practice-problems.md)
- ✅ done: [Backend 6: how the web works](backend/day-06-how-the-web-works.md) · [practice](backend/day-06-practice-problems.md)
- ✅ done: [Backend 7: mini rest api](backend/day-07-mini-rest-api.md) · [practice](backend/day-07-practice-problems.md)
- ✅ done: [Backend 8: maven gradle basics](backend/day-08-maven-gradle-basics.md) · [practice](backend/day-08-practice-problems.md)
- ✅ done: [Backend 41: java httpclient timeouts retries](backend/day-41-java-httpclient-timeouts-retries.md) · [practice](backend/day-41-practice-problems.md)
- ✅ done: [Backend 57: tcp sockets in java](backend/day-57-tcp-sockets-in-java.md) · [practice](backend/day-57-practice-problems.md)
- ✅ done: [Cloud/DevOps 3: networking for developers](cloud-devops/day-03-networking-for-developers.md) · [practice](cloud-devops/day-03-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 22: trees basics](java-dsa/day-22-trees-basics.md) · [practice](java-dsa/day-22-practice-problems.md)
- ✅ done: [Java DSA problem-bank 8: trees](java-dsa/problem-bank/08-trees.md)
- ✅ done: [Java DSA 23: binary search tree](java-dsa/day-23-binary-search-tree.md) · [practice](java-dsa/day-23-practice-problems.md)
- ✅ done: [Java DSA problem-bank 9: bst](java-dsa/problem-bank/09-bst.md)

### Week 7: Spring Framework internals (Module 6)

- ✅ done: [Backend 9: spring boot ioc di](backend/day-09-spring-boot-ioc-di.md) · [practice](backend/day-09-practice-problems.md)
- ✅ done: [Backend 10: spring mvc flow](backend/day-10-spring-mvc-flow.md) · [practice](backend/day-10-practice-problems.md)
- ✅ done: [Backend 12: beans and proxies](backend/day-12-beans-and-proxies.md) · [practice](backend/day-12-practice-problems.md)
- ✅ done: [LLD 113: dependency injection container](low-level-design/day-113-dependency-injection-container.md) · [practice](low-level-design/day-113-practice-problems.md)
- ✅ done: [Fullstack Roadmap R8: spring aop and spel](fullstack-roadmap/day-R08-spring-aop-and-spel.md) · [practice](fullstack-roadmap/day-R08-practice.md)
- ✅ done: [Backend 11: spring boot config](backend/day-11-spring-boot-config.md) · [practice](backend/day-11-practice-problems.md)
- ✅ done: [Fullstack Roadmap R9: custom spring boot starter](fullstack-roadmap/day-R09-custom-spring-boot-starter.md) · [practice](fullstack-roadmap/day-R09-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 24: heaps priority queue](java-dsa/day-24-heaps-priority-queue.md) · [practice](java-dsa/day-24-practice-problems.md)
- ✅ done: [Java DSA problem-bank 10: heaps and top k](java-dsa/problem-bank/10-heaps-and-top-k.md)

### Week 8: Spring Boot and REST APIs (Module 7)

- ✅ done: [Backend 13: validation and errors](backend/day-13-validation-and-errors.md) · [practice](backend/day-13-practice-problems.md)
- ✅ done: [Backend 32: api design in depth](backend/day-32-api-design-in-depth.md) · [practice](backend/day-32-practice-problems.md)
- ✅ done: [Fullstack Roadmap R10: jackson and openapi](fullstack-roadmap/day-R10-jackson-and-openapi.md) · [practice](fullstack-roadmap/day-R10-practice.md)
- ✅ done: [Backend 17: testing](backend/day-17-testing.md) · [practice](backend/day-17-practice-problems.md)
- ✅ done: [Backend 18: actuator logging](backend/day-18-actuator-logging.md) · [practice](backend/day-18-practice-problems.md)
- ✅ done: [Backend 19: caching scheduling async events](backend/day-19-caching-scheduling-async-events.md) · [practice](backend/day-19-practice-problems.md)
- ✅ done: [Backend 46: file uploads downloads](backend/day-46-file-uploads-downloads.md) · [practice](backend/day-46-practice-problems.md)
- ✅ done: [Backend 28: database migrations zero downtime](backend/day-28-database-migrations-zero-downtime.md) · [practice](backend/day-28-practice-problems.md)
- ✅ done: [Backend 62: feature flags and dynamic configuration](backend/day-62-feature-flags-and-dynamic-configuration.md) · [practice](backend/day-62-practice-problems.md)
- ✅ done: [Backend 37: dates times time zones](backend/day-37-dates-times-time-zones.md) · [practice](backend/day-37-practice-problems.md)
- ✅ done: [Backend 42: money bigdecimal rounding](backend/day-42-money-bigdecimal-rounding.md) · [practice](backend/day-42-practice-problems.md)
- ✅ done: [Dev Essentials 12: grpc and protobuf](dev-essentials/day-12-grpc-and-protobuf.md) · [practice](dev-essentials/day-12-practice-problems.md)
- ✅ done: [Dev Essentials 13: graphql](dev-essentials/day-13-graphql.md) · [practice](dev-essentials/day-13-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 25: graphs basics](java-dsa/day-25-graphs-basics.md) · [practice](java-dsa/day-25-practice-problems.md)
- ✅ done: [Java DSA problem-bank 14: graphs bfs dfs](java-dsa/problem-bank/14-graphs-bfs-dfs.md)
- ✅ done: [Java DSA problem-bank 22: matrix](java-dsa/problem-bank/22-matrix.md)

## Month 3: Hibernate, Security and microservices

Roadmap Modules 8–11 (Module 11 only up to where your paste stopped).


### Week 9: Hibernate and Spring Data JPA (Module 8)

- ✅ done: [Backend 14: jpa and transactions](backend/day-14-jpa-and-transactions.md) · [practice](backend/day-14-practice-problems.md)
- ✅ done: [Backend 23: spring data jpa deep dive](backend/day-23-spring-data-jpa-deep-dive.md) · [practice](backend/day-23-practice-problems.md)
- ✅ done: [Fullstack Roadmap R11: hibernate mapping in depth](fullstack-roadmap/day-R11-hibernate-mapping-in-depth.md) · [practice](fullstack-roadmap/day-R11-practice.md)
- ✅ done: [Fullstack Roadmap R12: dynamic queries and jpa caching](fullstack-roadmap/day-R12-dynamic-queries-and-jpa-caching.md) · [practice](fullstack-roadmap/day-R12-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 26: topological sort](java-dsa/day-26-topological-sort.md) · [practice](java-dsa/day-26-practice-problems.md)
- ✅ done: [Java DSA problem-bank 15: topological sort](java-dsa/problem-bank/15-topological-sort.md)

### Week 10: Spring Security (Module 9)

- ✅ done: [Backend 16: security](backend/day-16-security.md) · [practice](backend/day-16-practice-problems.md)
- ✅ done: [Backend 24: oauth2 resource server jwt](backend/day-24-oauth2-resource-server-jwt.md) · [practice](backend/day-24-practice-problems.md)
- ✅ done: [Fullstack Roadmap R13: spring security leftovers](fullstack-roadmap/day-R13-spring-security-leftovers.md) · [practice](fullstack-roadmap/day-R13-practice.md)
- ✅ done: [Backend 43: applied cryptography](backend/day-43-applied-cryptography.md) · [practice](backend/day-43-practice-problems.md)
- ✅ done: [Dev Essentials 19: owasp top 10 for java developers](dev-essentials/day-19-owasp-top-10-for-java-developers.md) · [practice](dev-essentials/day-19-practice-problems.md)
- ✅ done: [HLD 77: authentication identity service](system-design/day-77-authentication-identity-service.md) · [practice](system-design/day-77-practice-problems.md)
- ✅ done: [HLD 95: fine grained authorization service](system-design/day-95-fine-grained-authorization-service.md) · [practice](system-design/day-95-practice-problems.md)
- ✅ done: [HLD 78: secrets management service](system-design/day-78-secrets-management-service.md) · [practice](system-design/day-78-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 27: shortest paths](java-dsa/day-27-shortest-paths.md) · [practice](java-dsa/day-27-practice-problems.md)
- ✅ done: [Java DSA problem-bank 17: shortest paths](java-dsa/problem-bank/17-shortest-paths.md)

### Week 11: Microservices (Module 10)

- ✅ done: [Backend 20: microservices messaging](backend/day-20-microservices-messaging.md) · [practice](backend/day-20-practice-problems.md)
- ✅ done: **R14: Spring Cloud in practice**: [lesson](fullstack-roadmap/day-R14-spring-cloud-in-practice.md) · [practice](fullstack-roadmap/day-R14-practice.md)
- ✅ done: [Fullstack Roadmap R15: ddd bounded contexts](fullstack-roadmap/day-R15-ddd-bounded-contexts.md) · [practice](fullstack-roadmap/day-R15-practice.md)
- ✅ done: [Backend 29: resilience patterns](backend/day-29-resilience-patterns.md) · [practice](backend/day-29-practice-problems.md)
- ✅ done: [LLD 43: circuit breaker](low-level-design/day-43-circuit-breaker.md) · [practice](low-level-design/day-43-practice-problems.md)
- ✅ done: [Backend 30: observability slos tracing](backend/day-30-observability-slos-tracing.md) · [practice](backend/day-30-practice-problems.md)
- ✅ done: [HLD 44: distributed tracing system](system-design/day-44-distributed-tracing-system.md) · [practice](system-design/day-44-practice-problems.md)
- ✅ done: [HLD 52: centralised logging system](system-design/day-52-centralised-logging-system.md) · [practice](system-design/day-52-practice-problems.md)
- ✅ done: [HLD 63: service discovery and health checking](system-design/day-63-service-discovery-and-health-checking.md) · [practice](system-design/day-63-practice-problems.md)
- ✅ done: [Backend 47: multi tenancy tenant isolation](backend/day-47-multi-tenancy-tenant-isolation.md) · [practice](backend/day-47-practice-problems.md)
- ✅ done: [Backend 48: webhooks](backend/day-48-webhooks.md) · [practice](backend/day-48-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 28: dp intro](java-dsa/day-28-dp-intro.md) · [practice](java-dsa/day-28-practice-problems.md)
- ✅ done: [Java DSA problem-bank 18: dp 1d](java-dsa/problem-bank/18-dp-1d.md)

### Week 12: Distributed systems and patterns (Module 11, visible part)

- ✅ done: [HLD 5: cap pacelc consistency](system-design/day-05-cap-pacelc-consistency.md) · [practice](system-design/day-05-practice-problems.md)
- ✅ done: [Backend 31: event sourcing cqrs](backend/day-31-event-sourcing-cqrs.md) · [practice](backend/day-31-practice-problems.md)
- ✅ done: [LLD 69: saga orchestrator compensation](low-level-design/day-69-saga-orchestrator-compensation.md) · [practice](low-level-design/day-69-practice-problems.md)
- ✅ done: [LLD 62: two phase commit coordinator](low-level-design/day-62-two-phase-commit-coordinator.md) · [practice](low-level-design/day-62-practice-problems.md)
- ✅ done: [HLD 59: change data capture pipeline](system-design/day-59-change-data-capture-pipeline.md) · [practice](system-design/day-59-practice-problems.md)
- ✅ done: [LLD 46: idempotency keys](low-level-design/day-46-idempotency-keys.md) · [practice](low-level-design/day-46-practice-problems.md)
- ✅ done: [Backend 66: unique ids uuid snowflake sequences](backend/day-66-unique-ids-uuid-snowflake-sequences.md) · [practice](backend/day-66-practice-problems.md)
- ✅ done: [LLD 48: unique id generator](low-level-design/day-48-unique-id-generator.md) · [practice](low-level-design/day-48-practice-problems.md)
- ✅ done: [HLD 32: unique id generator](system-design/day-32-unique-id-generator.md) · [practice](system-design/day-32-practice-problems.md)
- ✅ done: [Backend 22: master sheet production scenarios](backend/day-22-master-sheet-production-scenarios.md) · [practice](backend/day-22-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 29: dp 2d](java-dsa/day-29-dp-2d.md) · [practice](java-dsa/day-29-practice-problems.md)
- ✅ done: [Java DSA problem-bank 19: dp 2d](java-dsa/problem-bank/19-dp-2d.md)

## Month 4: Angular, TypeScript and RxJS

Module 14, topics 1–8. Angular is the priority frontend for Java + Angular roles.


### Week 13: Browser, JavaScript and TypeScript, then Angular foundations

- ✅ done: [Frontend 1: how the browser works](frontend-for-backend-devs/day-01-how-the-browser-works.md) · [practice](frontend-for-backend-devs/day-01-practice-problems.md)
- ✅ done: [Frontend 2: html and accessibility](frontend-for-backend-devs/day-02-html-and-accessibility.md) · [practice](frontend-for-backend-devs/day-02-practice-problems.md)
- ✅ done: [Frontend 3: css layout](frontend-for-backend-devs/day-03-css-layout.md) · [practice](frontend-for-backend-devs/day-03-practice-problems.md)
- ✅ done: [Frontend 4: javascript core](frontend-for-backend-devs/day-04-javascript-core.md) · [practice](frontend-for-backend-devs/day-04-practice-problems.md)
- ✅ done: [Frontend 5: async javascript](frontend-for-backend-devs/day-05-async-javascript.md) · [practice](frontend-for-backend-devs/day-05-practice-problems.md)
- ✅ done: [Frontend 6: typescript](frontend-for-backend-devs/day-06-typescript.md) · [practice](frontend-for-backend-devs/day-06-practice-problems.md)
- ✅ done: [Fullstack Roadmap R16: typescript gaps and angular foundations](fullstack-roadmap/day-R16-typescript-gaps-and-angular-foundations.md) · [practice](fullstack-roadmap/day-R16-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 30: greedy](java-dsa/day-30-greedy.md) · [practice](java-dsa/day-30-practice-problems.md)
- ✅ done: [Java DSA problem-bank 12: greedy](java-dsa/problem-bank/12-greedy.md)

### Week 14: Components, change detection, signals and DI (topics 2–4)

- ✅ done: [Fullstack Roadmap R17: components in depth](fullstack-roadmap/day-R17-components-in-depth.md) · [practice](fullstack-roadmap/day-R17-practice.md)
- ✅ done: [Fullstack Roadmap R18: change detection and signals](fullstack-roadmap/day-R18-change-detection-and-signals.md) · [practice](fullstack-roadmap/day-R18-practice.md)
- ✅ done: [Fullstack Roadmap R19: angular dependency injection](fullstack-roadmap/day-R19-angular-dependency-injection.md) · [practice](fullstack-roadmap/day-R19-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 31: backtracking](java-dsa/day-31-backtracking.md) · [practice](java-dsa/day-31-practice-problems.md)
- ✅ done: [Java DSA problem-bank 13: backtracking](java-dsa/problem-bank/13-backtracking.md)

### Week 15: RxJS, very important (topic 5)

- ✅ done: [Dev Essentials 14: spring webflux and reactive programming](dev-essentials/day-14-spring-webflux-and-reactive-programming.md) · [practice](dev-essentials/day-14-practice-problems.md)
- ✅ done: [Fullstack Roadmap R20: rxjs core](fullstack-roadmap/day-R20-rxjs-core.md) · [practice](fullstack-roadmap/day-R20-practice.md)
- ✅ done: [Fullstack Roadmap R21: rxjs higher order and real apps](fullstack-roadmap/day-R21-rxjs-higher-order-and-real-apps.md) · [practice](fullstack-roadmap/day-R21-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 32: tries](java-dsa/day-32-tries.md) · [practice](java-dsa/day-32-practice-problems.md)
- ✅ done: [Java DSA problem-bank 20: tries](java-dsa/problem-bank/20-tries.md)

### Week 16: Router, forms and HttpClient with Spring Boot (topics 6–8)

- ✅ done: [Fullstack Roadmap R22: angular router](fullstack-roadmap/day-R22-angular-router.md) · [practice](fullstack-roadmap/day-R22-practice.md)
- ✅ done: [Fullstack Roadmap R23: angular forms](fullstack-roadmap/day-R23-angular-forms.md) · [practice](fullstack-roadmap/day-R23-practice.md)
- ✅ done: [Fullstack Roadmap R24: httpclient with spring boot](fullstack-roadmap/day-R24-httpclient-with-spring-boot.md) · [practice](fullstack-roadmap/day-R24-practice.md)
- ✅ done: [Frontend 10: calling spring boot](frontend-for-backend-devs/day-10-calling-spring-boot.md) · [practice](frontend-for-backend-devs/day-10-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 33: union find](java-dsa/day-33-union-find.md) · [practice](java-dsa/day-33-practice-problems.md)
- ✅ done: [Java DSA problem-bank 16: union find](java-dsa/problem-bank/16-union-find.md)

## Month 5: Angular advanced, Kafka and system design

Module 14 topics 9–15, plus Kafka and system design.


### Week 17: Angular state, Material UI, architecture and security (topics 9–12)

- ✅ done: [Fullstack Roadmap R25: state management](fullstack-roadmap/day-R25-state-management.md) · [practice](fullstack-roadmap/day-R25-practice.md)
- ✅ done: [Fullstack Roadmap R26: material ui and tailwind](fullstack-roadmap/day-R26-material-ui-and-tailwind.md) · [practice](fullstack-roadmap/day-R26-practice.md)
- ✅ done: [Fullstack Roadmap R27: angular architecture and security](fullstack-roadmap/day-R27-angular-architecture-and-security.md) · [practice](fullstack-roadmap/day-R27-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 34: segment fenwick](java-dsa/day-34-segment-fenwick.md) · [practice](java-dsa/day-34-practice-problems.md)

### Week 18: Angular performance, testing and advanced topics (13–15); React kept as the alternative

- ✅ done: [Fullstack Roadmap R28: angular performance and testing](fullstack-roadmap/day-R28-angular-performance-and-testing.md) · [practice](fullstack-roadmap/day-R28-practice.md)
- ✅ done: [Fullstack Roadmap R29: angular advanced](fullstack-roadmap/day-R29-angular-advanced.md) · [practice](fullstack-roadmap/day-R29-practice.md)
- ✅ done: [Frontend 7: react fundamentals](frontend-for-backend-devs/day-07-react-fundamentals.md) · [practice](frontend-for-backend-devs/day-07-practice-problems.md)
- ✅ done: [Frontend 8: react hooks](frontend-for-backend-devs/day-08-react-hooks.md) · [practice](frontend-for-backend-devs/day-08-practice-problems.md)
- ✅ done: [Frontend 9: forms routing state](frontend-for-backend-devs/day-09-forms-routing-state.md) · [practice](frontend-for-backend-devs/day-09-practice-problems.md)
- ✅ done: [Frontend 11: testing and build tools](frontend-for-backend-devs/day-11-testing-and-build-tools.md) · [practice](frontend-for-backend-devs/day-11-practice-problems.md)
- ✅ done: [Frontend 12: full stack mini project](frontend-for-backend-devs/day-12-full-stack-mini-project.md) · [practice](frontend-for-backend-devs/day-12-practice-problems.md)
- ✅ done: [Fullstack Roadmap R30: react performance and architecture](fullstack-roadmap/day-R30-react-performance-and-architecture.md) · [practice](fullstack-roadmap/day-R30-practice.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 35: bit manipulation](java-dsa/day-35-bit-manipulation.md) · [practice](java-dsa/day-35-practice-problems.md)
- ✅ done: [Java DSA problem-bank 21: bit manipulation](java-dsa/problem-bank/21-bit-manipulation.md)

### Week 19: Kafka, Redis and messaging

- ✅ done: [Backend 25: kafka in depth](backend/day-25-kafka-in-depth.md) · [practice](backend/day-25-practice-problems.md)
- ✅ done: [Dev Essentials 16: kafka hands on](dev-essentials/day-16-kafka-hands-on.md) · [practice](dev-essentials/day-16-practice-problems.md)
- ✅ done: [HLD 6: message queues event driven](system-design/day-06-message-queues-event-driven.md) · [practice](system-design/day-06-practice-problems.md)
- ✅ done: [HLD 29: distributed message queue](system-design/day-29-distributed-message-queue.md) · [practice](system-design/day-29-practice-problems.md)
- ✅ done: [LLD 17: pub sub message queue](low-level-design/day-17-pub-sub-message-queue.md) · [practice](low-level-design/day-17-practice-problems.md)
- ✅ done: [Backend 27: redis in depth](backend/day-27-redis-in-depth.md) · [practice](backend/day-27-practice-problems.md)
- ✅ done: [HLD 3: caching](system-design/day-03-caching.md) · [practice](system-design/day-03-practice-problems.md)
- ✅ done: [HLD 49: distributed cache](system-design/day-49-distributed-cache.md) · [practice](system-design/day-49-practice-problems.md)
- ✅ done: [Backend 45: real time push](backend/day-45-real-time-push.md) · [practice](backend/day-45-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 36: string algorithms](java-dsa/day-36-string-algorithms.md) · [practice](java-dsa/day-36-practice-problems.md)

### Week 20: System design core: how to do the HLD and LLD rounds

- ✅ done: [HLD 1: interview approach and estimation](system-design/day-01-interview-approach-and-estimation.md) · [practice](system-design/day-01-practice-problems.md)
- ✅ done: [HLD 2: scalability basics](system-design/day-02-scalability-basics.md) · [practice](system-design/day-02-practice-problems.md)
- ✅ done: [HLD 4: databases at scale](system-design/day-04-databases-at-scale.md) · [practice](system-design/day-04-practice-problems.md)
- ✅ done: [HLD 7: rate limiting](system-design/day-07-rate-limiting.md) · [practice](system-design/day-07-practice-problems.md)
- ✅ done: [HLD 8: api design gateway auth](system-design/day-08-api-design-gateway-auth.md) · [practice](system-design/day-08-practice-problems.md)
- ✅ done: [HLD 9: observability reliability](system-design/day-09-observability-reliability.md) · [practice](system-design/day-09-practice-problems.md)
- ✅ done: [LLD 1: approach an lld round](low-level-design/day-01-approach-an-lld-round.md)
- ✅ done: [LLD 2: oop solid in lld](low-level-design/day-02-oop-solid-in-lld.md)
- ✅ done: [LLD 3: design patterns for lld](low-level-design/day-03-design-patterns-for-lld.md)
- ✅ done: [LLD 4: uml and relationships](low-level-design/day-04-uml-and-relationships.md)
- ✅ done: [HLD 10: url shortener](system-design/day-10-url-shortener.md) · [practice](system-design/day-10-practice-problems.md)
- ✅ done: [HLD 11: rate limiter service](system-design/day-11-rate-limiter-service.md) · [practice](system-design/day-11-practice-problems.md)
- ✅ done: [HLD 12: chat app](system-design/day-12-chat-app.md) · [practice](system-design/day-12-practice-problems.md)
- ✅ done: [HLD 13: news feed](system-design/day-13-news-feed.md) · [practice](system-design/day-13-practice-problems.md)
- ✅ done: [HLD 14: notification system](system-design/day-14-notification-system.md) · [practice](system-design/day-14-practice-problems.md)
- ✅ done: [Dev Essentials 15: mongodb](dev-essentials/day-15-mongodb.md) · [practice](dev-essentials/day-15-practice-problems.md)
- ✅ done: [Dev Essentials 17: cassandra](dev-essentials/day-17-cassandra.md) · [practice](dev-essentials/day-17-practice-problems.md)
- ✅ done: [Dev Essentials 18: elasticsearch as a working tool](dev-essentials/day-18-elasticsearch-as-a-working-tool.md) · [practice](dev-essentials/day-18-practice-problems.md)
- ✅ done: [Backend 36: full text search](backend/day-36-full-text-search.md) · [practice](backend/day-36-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 37: advanced graphs](java-dsa/day-37-advanced-graphs.md) · [practice](java-dsa/day-37-practice-problems.md)

## Month 6: Docker, AWS and the enterprise capstone

Deployment, cloud, then one project you can tell as an interview story.


### Week 21: Linux, Git and Docker

- ✅ done: [Cloud/DevOps 1: linux essentials](cloud-devops/day-01-linux-essentials.md) · [practice](cloud-devops/day-01-practice-problems.md)
- ✅ done: [Cloud/DevOps 2: git deep dive](cloud-devops/day-02-git-deep-dive.md) · [practice](cloud-devops/day-02-practice-problems.md)
- ✅ done: [Dev Essentials 9: git in daily use](dev-essentials/day-09-git-in-daily-use.md) · [practice](dev-essentials/day-09-practice-problems.md)
- ✅ done: [Cloud/DevOps 4: docker fundamentals](cloud-devops/day-04-docker-fundamentals.md) · [practice](cloud-devops/day-04-practice-problems.md)
- ✅ done: [Cloud/DevOps 5: docker compose and security](cloud-devops/day-05-docker-compose-and-security.md) · [practice](cloud-devops/day-05-practice-problems.md)
- ✅ done: [Backend 21: docker deploy](backend/day-21-docker-deploy.md) · [practice](backend/day-21-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 38: monotonic stack deque](java-dsa/day-38-monotonic-stack-deque.md) · [practice](java-dsa/day-38-practice-problems.md)

### Week 22: Kubernetes and CI/CD

- ✅ done: [Cloud/DevOps 6: kubernetes core](cloud-devops/day-06-kubernetes-core.md) · [practice](cloud-devops/day-06-practice-problems.md)
- ✅ done: [Cloud/DevOps 7: kubernetes in production](cloud-devops/day-07-kubernetes-in-production.md) · [practice](cloud-devops/day-07-practice-problems.md)
- ✅ done: [Dev Essentials 1: kubernetes basics for java developers](dev-essentials/day-01-kubernetes-basics-for-java-developers.md) · [practice](dev-essentials/day-01-practice-problems.md)
- ✅ done: [Dev Essentials 2: kubernetes for spring boot apps](dev-essentials/day-02-kubernetes-for-spring-boot-apps.md) · [practice](dev-essentials/day-02-practice-problems.md)
- ✅ done: [Cloud/DevOps 8: ci cd](cloud-devops/day-08-ci-cd.md) · [practice](cloud-devops/day-08-practice-problems.md)
- ✅ done: [Dev Essentials 4: ci cd pipelines github actions and jenkins](dev-essentials/day-04-ci-cd-pipelines-github-actions-and-jenkins.md) · [practice](dev-essentials/day-04-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 39: intervals sweep line](java-dsa/day-39-intervals-sweep-line.md) · [practice](java-dsa/day-39-practice-problems.md)
- ✅ done: [Java DSA problem-bank 11: intervals](java-dsa/problem-bank/11-intervals.md)

### Week 23: AWS, Terraform, observability, cost and reliability

- ✅ done: [Cloud/DevOps 9: aws cloud fundamentals](cloud-devops/day-09-aws-cloud-fundamentals.md) · [practice](cloud-devops/day-09-practice-problems.md)
- ✅ done: [Dev Essentials 3: aws essentials for backend developers](dev-essentials/day-03-aws-essentials-for-backend-developers.md) · [practice](dev-essentials/day-03-practice-problems.md)
- ✅ done: [Cloud/DevOps 10: serverless and managed services](cloud-devops/day-10-serverless-and-managed-services.md) · [practice](cloud-devops/day-10-practice-problems.md)
- ✅ done: [Cloud/DevOps 11: infrastructure as code](cloud-devops/day-11-infrastructure-as-code.md) · [practice](cloud-devops/day-11-practice-problems.md)
- ✅ done: [Dev Essentials 5: terraform and infrastructure as code](dev-essentials/day-05-terraform-and-infrastructure-as-code.md) · [practice](dev-essentials/day-05-practice-problems.md)
- ✅ done: [Cloud/DevOps 12: observability](cloud-devops/day-12-observability.md) · [practice](cloud-devops/day-12-practice-problems.md)
- ✅ done: [Cloud/DevOps 13: cost security reliability](cloud-devops/day-13-cost-security-reliability.md) · [practice](cloud-devops/day-13-practice-problems.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 40: advanced dp](java-dsa/day-40-advanced-dp.md) · [practice](java-dsa/day-40-practice-problems.md)

### Week 24: Enterprise capstone and interview readiness

- ✅ done: [Cloud/DevOps 14: spring boot end to end](cloud-devops/day-14-spring-boot-end-to-end.md) · [practice](cloud-devops/day-14-practice-problems.md)
- ✅ done: [Project 1: url shortener](projects/01-url-shortener.md)
- ✅ done: [Project 2: ecommerce microservices](projects/02-ecommerce-microservices.md)
- ✅ done: [Project 3: ai doc assistant](projects/03-ai-doc-assistant.md)
- ✅ done: [Fullstack Roadmap R31: capstone enterprise project](fullstack-roadmap/day-R31-capstone-enterprise-project.md) · [practice](fullstack-roadmap/day-R31-practice.md)
- ✅ done: [Interview kit 1: introduce yourself](interview-kit/01-introduce-yourself.md)
- ✅ done: [Interview kit 2: experience story](interview-kit/02-experience-story.md)
- ✅ done: [Interview kit 3: star behavioral bank](interview-kit/03-star-behavioral-bank.md)
- ✅ done: [Interview kit 4: coding round approach](interview-kit/04-coding-round-approach.md)
- ✅ done: [Interview kit 5: thinking aloud](interview-kit/05-thinking-aloud.md)
- ✅ done: [Interview kit 6: negotiation](interview-kit/06-negotiation.md)
- ✅ done: [Interview kit 7: 90 day job switch plan](interview-kit/07-90-day-job-switch-plan.md)
- ✅ done: [Interview kit 8: resume checklist](interview-kit/08-resume-checklist.md)
- ✅ done: [Interview kit 9: top 100 rapid fire](interview-kit/09-top-100-rapid-fire.md)
- ✅ done: [Interview kit 10: mock coding round](interview-kit/10-mock-coding-round.md)
- ✅ done: [Interview kit 11: mock backend round](interview-kit/11-mock-backend-round.md)

**DSA this week (parallel):**
- ✅ done: [Java DSA 41: math for interviews](java-dsa/day-41-math-for-interviews.md) · [practice](java-dsa/day-41-practice-problems.md)

## Revision kits and mocks (use every weekend)

These are kept from every track. Use the quiz and mock for a track in the weekend after you finish that track's weeks.

- **ai-engineering/revision**: [ai engineering master sheet](ai-engineering/revision/ai-engineering-master-sheet.md) · [ai engineering scenarios](ai-engineering/revision/ai-engineering-scenarios.md) · [flashcards](ai-engineering/revision/flashcards.md) · [mock 01](ai-engineering/revision/mock-01.md) · [mock 02](ai-engineering/revision/mock-02.md) · [mock 03](ai-engineering/revision/mock-03.md) · [mock 04](ai-engineering/revision/mock-04.md) · [quiz 01](ai-engineering/revision/quiz-01.md) · [quiz 02](ai-engineering/revision/quiz-02.md) · [quiz 03](ai-engineering/revision/quiz-03.md) · [quiz 04](ai-engineering/revision/quiz-04.md) · [revision plan](ai-engineering/revision/revision-plan.md) · [weak spots](ai-engineering/revision/weak-spots.md)
- **backend/revision**: [flashcards](backend/revision/flashcards.md) · [mock 01](backend/revision/mock-01.md) · [mock 02](backend/revision/mock-02.md) · [mock 03](backend/revision/mock-03.md) · [mock 04](backend/revision/mock-04.md) · [quiz 01](backend/revision/quiz-01.md) · [quiz 02](backend/revision/quiz-02.md) · [quiz 03](backend/revision/quiz-03.md) · [quiz 04](backend/revision/quiz-04.md) · [review log 2026 12 04](backend/revision/review-log-2026-12-04.md) · [revision plan 15 days](backend/revision/revision-plan-15-days.md) · [spring boot master revision](backend/revision/spring-boot-master-revision.md) · [spring boot scenarios](backend/revision/spring-boot-scenarios.md) · [weak spots](backend/revision/weak-spots.md)
- **cloud-devops/revision**: [cloud devops master sheet](cloud-devops/revision/cloud-devops-master-sheet.md) · [cloud devops scenarios](cloud-devops/revision/cloud-devops-scenarios.md) · [flashcards](cloud-devops/revision/flashcards.md) · [mock 01](cloud-devops/revision/mock-01.md) · [mock 02](cloud-devops/revision/mock-02.md) · [mock 03](cloud-devops/revision/mock-03.md) · [mock 04](cloud-devops/revision/mock-04.md) · [quiz 01](cloud-devops/revision/quiz-01.md) · [quiz 02](cloud-devops/revision/quiz-02.md) · [quiz 03](cloud-devops/revision/quiz-03.md) · [quiz 04](cloud-devops/revision/quiz-04.md) · [revision plan](cloud-devops/revision/revision-plan.md) · [weak spots](cloud-devops/revision/weak-spots.md)
- **frontend-for-backend-devs/revision**: [flashcards](frontend-for-backend-devs/revision/flashcards.md) · [master sheet](frontend-for-backend-devs/revision/master-sheet.md) · [mock 01](frontend-for-backend-devs/revision/mock-01.md) · [quiz 01](frontend-for-backend-devs/revision/quiz-01.md) · [quiz 02](frontend-for-backend-devs/revision/quiz-02.md) · [revision plan](frontend-for-backend-devs/revision/revision-plan.md) · [weak spots](frontend-for-backend-devs/revision/weak-spots.md)
- **grand-revision**: [master flashcards](grand-revision/master-flashcards.md) · [progress tracker](grand-revision/progress-tracker.md) · [spaced repetition schedule](grand-revision/spaced-repetition-schedule.md)
- **grand-revision/mock-loops**: [fresher campus](grand-revision/mock-loops/day-1-fresher-campus.md) · [junior startup](grand-revision/mock-loops/day-2-junior-startup.md) · [sde1 ecommerce](grand-revision/mock-loops/day-3-sde1-ecommerce.md) · [sde1 fintech](grand-revision/mock-loops/day-4-sde1-fintech.md) · [sde2 saas](grand-revision/mock-loops/day-5-sde2-saas.md) · [sde2 bigtech](grand-revision/mock-loops/day-6-sde2-bigtech.md)
- **grand-revision/quick-glance**: [java dsa](grand-revision/quick-glance/01-java-dsa.md) · [backend](grand-revision/quick-glance/02-backend.md) · [system design](grand-revision/quick-glance/03-system-design.md) · [ai engineering](grand-revision/quick-glance/04-ai-engineering.md) · [cloud devops](grand-revision/quick-glance/05-cloud-devops.md) · [low level design](grand-revision/quick-glance/06-low-level-design.md) · [python for java devs](grand-revision/quick-glance/07-python-for-java-devs.md) · [frontend for backend devs](grand-revision/quick-glance/08-frontend-for-backend-devs.md)
- **java-dsa/revision**: [day revision plan](java-dsa/revision/30-day-revision-plan.md) · [flashcards](java-dsa/revision/flashcards.md) · [master revision](java-dsa/revision/master-revision.md) · [mock interview 1](java-dsa/revision/mock-interview-1.md) · [mock interview 2](java-dsa/revision/mock-interview-2.md) · [mock interview 3](java-dsa/revision/mock-interview-3.md) · [mock interview 4](java-dsa/revision/mock-interview-4.md) · [mock interview 5](java-dsa/revision/mock-interview-5.md) · [mock interview 6](java-dsa/revision/mock-interview-6.md) · [patterns cheatsheet](java-dsa/revision/patterns-cheatsheet.md) · [quiz 2026 12 02](java-dsa/revision/quiz-2026-12-02.md) · [quiz 2026 12 02b](java-dsa/revision/quiz-2026-12-02b.md) · [quiz 2026 12 02c](java-dsa/revision/quiz-2026-12-02c.md) · [quiz 2026 12 03](java-dsa/revision/quiz-2026-12-03.md) · [quiz 2026 12 04](java-dsa/revision/quiz-2026-12-04.md) · [quiz 2026 12 04b](java-dsa/revision/quiz-2026-12-04b.md) · [quiz 2026 12 04c](java-dsa/revision/quiz-2026-12-04c.md) · [quiz 2026 12 04d](java-dsa/revision/quiz-2026-12-04d.md) · [quiz 2026 12 04e](java-dsa/revision/quiz-2026-12-04e.md) · [quiz 2026 12 09](java-dsa/revision/quiz-2026-12-09.md) · [review log 2026 12 04](java-dsa/revision/review-log-2026-12-04.md) · [weak spots](java-dsa/revision/weak-spots.md)
- **low-level-design/revision**: [flashcards](low-level-design/revision/flashcards.md) · [lld master sheet](low-level-design/revision/lld-master-sheet.md) · [lld scenarios](low-level-design/revision/lld-scenarios.md) · [mock 01](low-level-design/revision/mock-01.md) · [mock 02](low-level-design/revision/mock-02.md) · [mock 03](low-level-design/revision/mock-03.md) · [mock 04](low-level-design/revision/mock-04.md) · [quiz 01](low-level-design/revision/quiz-01.md) · [quiz 02](low-level-design/revision/quiz-02.md) · [quiz 03](low-level-design/revision/quiz-03.md) · [quiz 04](low-level-design/revision/quiz-04.md) · [revision plan](low-level-design/revision/revision-plan.md) · [weak spots](low-level-design/revision/weak-spots.md)
- **python-for-java-devs/revision**: [flashcards](python-for-java-devs/revision/flashcards.md) · [master sheet](python-for-java-devs/revision/master-sheet.md) · [mock 01](python-for-java-devs/revision/mock-01.md) · [quiz 01](python-for-java-devs/revision/quiz-01.md) · [quiz 02](python-for-java-devs/revision/quiz-02.md) · [revision plan](python-for-java-devs/revision/revision-plan.md) · [weak spots](python-for-java-devs/revision/weak-spots.md)
- **system-design/revision**: [flashcards](system-design/revision/flashcards.md) · [mock 01](system-design/revision/mock-01.md) · [mock 02](system-design/revision/mock-02.md) · [mock 03](system-design/revision/mock-03.md) · [mock 04](system-design/revision/mock-04.md) · [quiz 01](system-design/revision/quiz-01.md) · [quiz 02](system-design/revision/quiz-02.md) · [quiz 03](system-design/revision/quiz-03.md) · [quiz 04](system-design/revision/quiz-04.md) · [system design master sheet](system-design/revision/system-design-master-sheet.md) · [system design revision plan 10 days](system-design/revision/system-design-revision-plan-10-days.md) · [system design scenarios](system-design/revision/system-design-scenarios.md) · [weak spots](system-design/revision/weak-spots.md)

## Extra tracks beyond the roadmap (kept)

Everything here was already prepared but isn't in your pasted roadmap, or didn't fit one week. **Nothing was removed.** Work through these alongside the weeks: HLD and LLD cases at weekends, JDK internals with your daily revision, and AI and Python after Month 6 or whenever a project needs them.

### Root notes

The roadmap audit: every topic of your pasted roadmap, ticked against these notes, with the R-day gap list.

- [roadmap coverage](roadmap-coverage.md)

### ai-engineering

AI engineering for Java developers (beyond the roadmap, kept). Good for Month 6 or after.

- [AI Eng 1: what ai ml llms are](ai-engineering/day-01-what-ai-ml-llms-are.md) · [practice](ai-engineering/day-01-practice-problems.md)
- [AI Eng 2: how llms generate text](ai-engineering/day-02-how-llms-generate-text.md) · [practice](ai-engineering/day-02-practice-problems.md)
- [AI Eng 3: prompt engineering](ai-engineering/day-03-prompt-engineering.md) · [practice](ai-engineering/day-03-practice-problems.md)
- [AI Eng 4: calling llm apis from java](ai-engineering/day-04-calling-llm-apis-from-java.md) · [practice](ai-engineering/day-04-practice-problems.md)
- [AI Eng 5: embeddings and similarity](ai-engineering/day-05-embeddings-and-similarity.md) · [practice](ai-engineering/day-05-practice-problems.md)
- [AI Eng 6: vector databases and ann](ai-engineering/day-06-vector-databases-and-ann.md) · [practice](ai-engineering/day-06-practice-problems.md)
- [AI Eng 7: rag end to end](ai-engineering/day-07-rag-end-to-end.md) · [practice](ai-engineering/day-07-practice-problems.md)
- [AI Eng 8: rag quality](ai-engineering/day-08-rag-quality.md) · [practice](ai-engineering/day-08-practice-problems.md)
- [AI Eng 9: spring ai concepts](ai-engineering/day-09-spring-ai-concepts.md) · [practice](ai-engineering/day-09-practice-problems.md)
- [AI Eng 10: tool calling and agents](ai-engineering/day-10-tool-calling-and-agents.md) · [practice](ai-engineering/day-10-practice-problems.md)
- [AI Eng 11: mcp basics](ai-engineering/day-11-mcp-basics.md) · [practice](ai-engineering/day-11-practice-problems.md)
- [AI Eng 12: guardrails security production](ai-engineering/day-12-guardrails-security-production.md) · [practice](ai-engineering/day-12-practice-problems.md)
- [AI Eng 13: fine tuning vs rag vs prompting](ai-engineering/day-13-fine-tuning-vs-rag-vs-prompting.md) · [practice](ai-engineering/day-13-practice-problems.md)
- [AI Eng 14: ai feature system design](ai-engineering/day-14-ai-feature-system-design.md) · [practice](ai-engineering/day-14-practice-problems.md)

### backend

More backend topics and the "how it works inside" JDK library (Days 71–75 and 100–135). They fit Month 1 or 2 best. Read one with your daily revision, or when the topic comes up at work.

- [Backend 100: how timsort works inside](backend/day-100-how-timsort-works-inside.md) · [practice](backend/day-100-practice-problems.md)
- [Backend 101: how bitset works inside](backend/day-101-how-bitset-works-inside.md) · [practice](backend/day-101-practice-problems.md)
- [Backend 102: how base64 works inside](backend/day-102-how-base64-works-inside.md) · [practice](backend/day-102-practice-problems.md)
- [Backend 103: how integer parseint and tostring work inside](backend/day-103-how-integer-parseint-and-tostring-work-inside.md) · [practice](backend/day-103-practice-problems.md)
- [Backend 104: how localdate works inside](backend/day-104-how-localdate-works-inside.md) · [practice](backend/day-104-practice-problems.md)
- [Backend 105: how crc32 and crc32c work inside](backend/day-105-how-crc32-and-crc32c-work-inside.md) · [practice](backend/day-105-practice-problems.md)
- [Backend 106: how sha 256 and hmac work inside](backend/day-106-how-sha-256-and-hmac-work-inside.md) · [practice](backend/day-106-practice-problems.md)
- [Backend 107: how arrays sort dual pivot quicksort works inside](backend/day-107-how-arrays-sort-dual-pivot-quicksort-works-inside.md) · [practice](backend/day-107-practice-problems.md)
- [Backend 108: how double tostring and parsedouble work inside](backend/day-108-how-double-tostring-and-parsedouble-work-inside.md) · [practice](backend/day-108-practice-problems.md)
- [Backend 109: how deflater and inflater work inside](backend/day-109-how-deflater-and-inflater-work-inside.md) · [practice](backend/day-109-practice-problems.md)
- [Backend 110: how zipoutputstream and zipfile work inside](backend/day-110-how-zipoutputstream-and-zipfile-work-inside.md) · [practice](backend/day-110-practice-problems.md)
- [Backend 111: how java net uri works inside](backend/day-111-how-java-net-uri-works-inside.md) · [practice](backend/day-111-practice-problems.md)
- [Backend 112: how java util properties works inside](backend/day-112-how-java-util-properties-works-inside.md) · [practice](backend/day-112-practice-problems.md)
- [Backend 113: how string format and formatter work inside](backend/day-113-how-string-format-and-formatter-work-inside.md) · [practice](backend/day-113-practice-problems.md)
- [Backend 114: how string split and stringtokenizer work inside](backend/day-114-how-string-split-and-stringtokenizer-work-inside.md) · [practice](backend/day-114-practice-problems.md)
- [Backend 115: how java util scanner works inside](backend/day-115-how-java-util-scanner-works-inside.md) · [practice](backend/day-115-practice-problems.md)
- [Backend 116: how bufferedreader and inputstreamreader work inside](backend/day-116-how-bufferedreader-and-inputstreamreader-work-inside.md) · [practice](backend/day-116-practice-problems.md)
- [Backend 117: how arrays binarysearch and collections binarysearch work inside](backend/day-117-how-arrays-binarysearch-and-collections-binarysearch-work-inside.md) · [practice](backend/day-117-practice-problems.md)
- [Backend 118: how system arraycopy arrays copyof and clone work inside](backend/day-118-how-system-arraycopy-arrays-copyof-and-clone-work-inside.md) · [practice](backend/day-118-practice-problems.md)
- [Backend 119: how java util random works inside](backend/day-119-how-java-util-random-works-inside.md) · [practice](backend/day-119-practice-problems.md)
- [Backend 120: how arrays equals mismatch compare and hashcode work inside](backend/day-120-how-arrays-equals-mismatch-compare-and-hashcode-work-inside.md) · [practice](backend/day-120-practice-problems.md)
- [Backend 121: how math addexact multiplyexact floordiv and floormod work inside](backend/day-121-how-math-addexact-multiplyexact-floordiv-and-floormod-work-inside.md) · [practice](backend/day-121-practice-problems.md)
- [Backend 122: how java time duration works inside](backend/day-122-how-java-time-duration-works-inside.md) · [practice](backend/day-122-practice-problems.md)
- [Backend 123: how java time period works inside](backend/day-123-how-java-time-period-works-inside.md) · [practice](backend/day-123-practice-problems.md)
- [Backend 124: how a java switch works inside](backend/day-124-how-a-java-switch-works-inside.md) · [practice](backend/day-124-practice-problems.md)
- [Backend 125: how integer bitcount and the bit methods work inside](backend/day-125-how-integer-bitcount-and-the-bit-methods-work-inside.md) · [practice](backend/day-125-practice-problems.md)
- [Backend 126: how java util hexformat works inside](backend/day-126-how-java-util-hexformat-works-inside.md) · [practice](backend/day-126-practice-problems.md)
- [Backend 127: how collections reverse rotate and the list algorithms work inside](backend/day-127-how-collections-reverse-rotate-and-the-list-algorithms-work-inside.md) · [practice](backend/day-127-practice-problems.md)
- [Backend 128: how stringjoiner and string join work inside](backend/day-128-how-stringjoiner-and-string-join-work-inside.md) · [practice](backend/day-128-practice-problems.md)
- [Backend 129: how linkedlist works inside](backend/day-129-how-linkedlist-works-inside.md) · [practice](backend/day-129-practice-problems.md)
- [Backend 130: how java util uuid works inside](backend/day-130-how-java-util-uuid-works-inside.md) · [practice](backend/day-130-practice-problems.md)
- [Backend 131: how hashtable works inside](backend/day-131-how-hashtable-works-inside.md) · [practice](backend/day-131-practice-problems.md)
- [Backend 132: how character gettype isletter and the unicode tables work inside](backend/day-132-how-character-gettype-isletter-and-the-unicode-tables-work-inside.md) · [practice](backend/day-132-practice-problems.md)
- [Backend 133: how zoneid and zonerules work inside](backend/day-133-how-zoneid-and-zonerules-work-inside.md) · [practice](backend/day-133-practice-problems.md)
- [Backend 134: how java text normalizer works inside](backend/day-134-how-java-text-normalizer-works-inside.md) · [practice](backend/day-134-practice-problems.md)
- [Backend 135: how java text messageformat and choiceformat work inside](backend/day-135-how-java-text-messageformat-and-choiceformat-work-inside.md) · [practice](backend/day-135-practice-problems.md)
- [Backend 15: practice](backend/day-15-practice-problems.md) · [Backend 15: practice](backend/day-15-rest-best-practices.md)
- [Backend 38: regular expressions](backend/day-38-regular-expressions.md) · [practice](backend/day-38-practice-problems.md)
- [Backend 39: text encodings unicode utf8](backend/day-39-text-encodings-unicode-utf8.md) · [practice](backend/day-39-practice-problems.md)
- [Backend 44: batch processing](backend/day-44-batch-processing.md) · [practice](backend/day-44-practice-problems.md)
- [Backend 49: probabilistic data structures](backend/day-49-probabilistic-data-structures.md) · [practice](backend/day-49-practice-problems.md)
- [Backend 63: benchmarking and load testing](backend/day-63-benchmarking-and-load-testing.md) · [practice](backend/day-63-practice-problems.md)
- [Backend 64: processing data larger than memory](backend/day-64-processing-data-larger-than-memory.md) · [practice](backend/day-64-practice-problems.md)
- [Backend 65: in process caching eviction and stampedes](backend/day-65-in-process-caching-eviction-and-stampedes.md) · [practice](backend/day-65-practice-problems.md)
- [Backend 71: bits and binary data](backend/day-71-bits-and-binary-data.md) · [practice](backend/day-71-practice-problems.md)
- [Backend 72: floating point in java](backend/day-72-floating-point-in-java.md) · [practice](backend/day-72-practice-problems.md)
- [Backend 73: random numbers in java](backend/day-73-random-numbers-in-java.md) · [practice](backend/day-73-practice-problems.md)
- [Backend 74: sorting and comparators](backend/day-74-sorting-and-comparators.md) · [practice](backend/day-74-practice-problems.md)
- [Backend 75: how regex engines work](backend/day-75-how-regex-engines-work.md) · [practice](backend/day-75-practice-problems.md)
- [Backend 94: how biginteger and bigdecimal work inside](backend/day-94-how-biginteger-and-bigdecimal-work-inside.md) · [practice](backend/day-94-practice-problems.md)

### backend/sql-problem-bank

SQL problem bank extras: schedule, patterns, flashcards and weak spots.

- [flashcards](backend/sql-problem-bank/flashcards.md)
- [pattern recognition](backend/sql-problem-bank/pattern-recognition.md)
- [three week schedule](backend/sql-problem-bank/three-week-schedule.md)
- [weak spots](backend/sql-problem-bank/weak-spots.md)

### dev-essentials

Dev Essentials topics not placed in a week above (Days 6–8 are AI tools and LLM APIs for Java developers; any day written after this build also lands here until it is given a week).

- [Dev Essentials 6: llm apis for java developers](dev-essentials/day-06-llm-apis-for-java-developers.md) · [practice](dev-essentials/day-06-practice-problems.md)
- [Dev Essentials 7: rag and embeddings with spring ai](dev-essentials/day-07-rag-and-embeddings-with-spring-ai.md) · [practice](dev-essentials/day-07-practice-problems.md)
- [Dev Essentials 8: working effectively with ai coding tools](dev-essentials/day-08-working-effectively-with-ai-coding-tools.md) · [practice](dev-essentials/day-08-practice-problems.md)

### fullstack-roadmap

Fullstack roadmap track index.

- [INDEX backend](fullstack-roadmap/INDEX-backend.md)

### java-dsa

Java DSA basics (Days 1–11) are a warm-up if you want a refresher. The rest is the parallel DSA track and its problem bank.

- [Java DSA 1: what is a program](java-dsa/day-01-what-is-a-program.md) · [practice](java-dsa/day-01-practice-problems.md)
- [Java DSA 2: variables and data types](java-dsa/day-02-variables-and-data-types.md) · [practice](java-dsa/day-02-practice-problems.md)
- [Java DSA 3: operators](java-dsa/day-03-operators.md) · [practice](java-dsa/day-03-practice-problems.md)
- [Java DSA 4: input and output](java-dsa/day-04-input-and-output.md) · [practice](java-dsa/day-04-practice-problems.md)
- [Java DSA 5: if else and switch](java-dsa/day-05-if-else-and-switch.md) · [practice](java-dsa/day-05-practice-problems.md)
- [Java DSA 6: loops](java-dsa/day-06-loops.md) · [practice](java-dsa/day-06-practice-problems.md)
- [Java DSA 7: methods](java-dsa/day-07-methods.md) · [practice](java-dsa/day-07-practice-problems.md)
- [Java DSA 8: arrays basics](java-dsa/day-08-arrays-basics.md) · [practice](java-dsa/day-08-practice-problems.md)
- [Java DSA 9: strings in depth](java-dsa/day-09-strings-in-depth.md) · [practice](java-dsa/day-09-practice-problems.md)
- [Java DSA 10: classes and objects](java-dsa/day-10-classes-and-objects.md) · [practice](java-dsa/day-10-practice-problems.md)
- [Java DSA 11: oop pillars](java-dsa/day-11-oop-pillars.md) · [practice](java-dsa/day-11-practice-problems.md)

### java-dsa/internals

Extra internals note.

- [split contains indexof](java-dsa/internals/split-contains-indexof.md)

### java-dsa/problem-bank

Problem bank extras: pattern recognition and the six-week schedule.

- [pattern recognition](java-dsa/problem-bank/pattern-recognition.md)
- [six week schedule](java-dsa/problem-bank/six-week-schedule.md)

### low-level-design

LLD case studies (machine-coding rounds) and from-scratch builds of real systems. Pace: one case a week from Month 3, two a week in Month 6.

- [LLD 6: parking lot](low-level-design/day-06-parking-lot.md) · [practice](low-level-design/day-06-practice-problems.md)
- [LLD 7: elevator system](low-level-design/day-07-elevator-system.md) · [practice](low-level-design/day-07-practice-problems.md)
- [LLD 8: splitwise](low-level-design/day-08-splitwise.md) · [practice](low-level-design/day-08-practice-problems.md)
- [LLD 9: bookmyshow seat booking](low-level-design/day-09-bookmyshow-seat-booking.md) · [practice](low-level-design/day-09-practice-problems.md)
- [LLD 10: lru lfu cache](low-level-design/day-10-lru-lfu-cache.md) · [practice](low-level-design/day-10-practice-problems.md)
- [LLD 100: json parser and serializer recursive descent](low-level-design/day-100-json-parser-and-serializer-recursive-descent.md) · [practice](low-level-design/day-100-practice-problems.md)
- [LLD 101: cron expression parser and next fire time](low-level-design/day-101-cron-expression-parser-and-next-fire-time.md) · [practice](low-level-design/day-101-practice-problems.md)
- [LLD 102: mini git object store](low-level-design/day-102-mini-git-object-store.md) · [practice](low-level-design/day-102-practice-problems.md)
- [LLD 103: event sourced bank account](low-level-design/day-103-event-sourced-bank-account.md) · [practice](low-level-design/day-103-practice-problems.md)
- [LLD 104: mqtt broker core topic trie qos1 sessions](low-level-design/day-104-mqtt-broker-core-topic-trie-qos1-sessions.md) · [practice](low-level-design/day-104-practice-problems.md)
- [LLD 105: fair scheduler deficit round robin and wfq](low-level-design/day-105-fair-scheduler-deficit-round-robin-and-wfq.md) · [practice](low-level-design/day-105-practice-problems.md)
- [LLD 106: collaborative editor with operational transformation](low-level-design/day-106-collaborative-editor-with-operational-transformation.md) · [practice](low-level-design/day-106-practice-problems.md)
- [LLD 107: collaborative editor on an rga sequence crdt](low-level-design/day-107-collaborative-editor-on-an-rga-sequence-crdt.md) · [practice](low-level-design/day-107-practice-problems.md)
- [LLD 108: spell checker on a bk tree](low-level-design/day-108-spell-checker-on-a-bk-tree.md) · [practice](low-level-design/day-108-practice-problems.md)
- [LLD 109: booking conflicts on an interval tree](low-level-design/day-109-booking-conflicts-on-an-interval-tree.md) · [practice](low-level-design/day-109-practice-problems.md)
- [LLD 11: rate limiter](low-level-design/day-11-rate-limiter.md) · [practice](low-level-design/day-11-practice-problems.md)
- [LLD 110: load balancer backend picker with maglev hashing](low-level-design/day-110-load-balancer-backend-picker-with-maglev-hashing.md) · [practice](low-level-design/day-110-practice-problems.md)
- [LLD 111: ip routing table with longest prefix match](low-level-design/day-111-ip-routing-table-with-longest-prefix-match.md) · [practice](low-level-design/day-111-practice-problems.md)
- [LLD 112: package resolver with semver ranges](low-level-design/day-112-package-resolver-with-semver-ranges.md) · [practice](low-level-design/day-112-practice-problems.md)
- [LLD 114: template engine like mustache](low-level-design/day-114-template-engine-like-mustache.md) · [practice](low-level-design/day-114-practice-problems.md)
- [LLD 115: expression calculator with a pratt parser](low-level-design/day-115-expression-calculator-with-a-pratt-parser.md) · [practice](low-level-design/day-115-practice-problems.md)
- [LLD 116: csv reader and writer per rfc 4180](low-level-design/day-116-csv-reader-and-writer-per-rfc-4180.md) · [practice](low-level-design/day-116-practice-problems.md)
- [LLD 117: uri reference resolver and normaliser per rfc 3986](low-level-design/day-117-uri-reference-resolver-and-normaliser-per-rfc-3986.md) · [practice](low-level-design/day-117-practice-problems.md)
- [LLD 118: base64 base32 base16 codec per rfc 4648](low-level-design/day-118-base64-base32-base16-codec-per-rfc-4648.md) · [practice](low-level-design/day-118-practice-problems.md)
- [LLD 119: block sorting compressor bwt mtf and zero runs](low-level-design/day-119-block-sorting-compressor-bwt-mtf-and-zero-runs.md) · [practice](low-level-design/day-119-practice-problems.md)
- [LLD 12: vending machine](low-level-design/day-12-vending-machine.md) · [practice](low-level-design/day-12-practice-problems.md)
- [LLD 120: lzw compressor with variable width codes](low-level-design/day-120-lzw-compressor-with-variable-width-codes.md) · [practice](low-level-design/day-120-practice-problems.md)
- [LLD 121: arithmetic coder with an adaptive model](low-level-design/day-121-arithmetic-coder-with-an-adaptive-model.md) · [practice](low-level-design/day-121-practice-problems.md)
- [LLD 122: hamming secded error correcting memory](low-level-design/day-122-hamming-secded-error-correcting-memory.md) · [practice](low-level-design/day-122-practice-problems.md)
- [LLD 123: check digit validation library](low-level-design/day-123-check-digit-validation-library.md) · [practice](low-level-design/day-123-practice-problems.md)
- [LLD 124: fuzzy name matching soundex jaro winkler](low-level-design/day-124-fuzzy-name-matching-soundex-jaro-winkler.md) · [practice](low-level-design/day-124-practice-problems.md)
- [LLD 125: amount in words indian and international scales](low-level-design/day-125-amount-in-words-indian-and-international-scales.md) · [practice](low-level-design/day-125-practice-problems.md)
- [LLD 126: merchant qr payload tlv parser and builder with crc](low-level-design/day-126-merchant-qr-payload-tlv-parser-and-builder-with-crc.md) · [practice](low-level-design/day-126-practice-problems.md)
- [LLD 127: units of measure converter with exact fractions](low-level-design/day-127-units-of-measure-converter-with-exact-fractions.md) · [practice](low-level-design/day-127-practice-problems.md)
- [LLD 128: punycode and internationalised domain names](low-level-design/day-128-punycode-and-internationalised-domain-names.md) · [practice](low-level-design/day-128-practice-problems.md)
- [LLD 129: paragraph formatter greedy and minimum raggedness line breaking](low-level-design/day-129-paragraph-formatter-greedy-and-minimum-raggedness-line-breaking.md) · [practice](low-level-design/day-129-practice-problems.md)
- [LLD 13: library management](low-level-design/day-13-library-management.md) · [practice](low-level-design/day-13-practice-problems.md)
- [LLD 130: gitignore matcher with negation anchoring and double star](low-level-design/day-130-gitignore-matcher-with-negation-anchoring-and-double-star.md) · [practice](low-level-design/day-130-practice-problems.md)
- [LLD 131: json patch engine with json pointer](low-level-design/day-131-json-patch-engine-with-json-pointer.md) · [practice](low-level-design/day-131-practice-problems.md)
- [LLD 132: command line parser with shell quoting and getopt options](low-level-design/day-132-command-line-parser-with-shell-quoting-and-getopt-options.md) · [practice](low-level-design/day-132-practice-problems.md)
- [LLD 14: snake and ladder](low-level-design/day-14-snake-and-ladder.md) · [practice](low-level-design/day-14-practice-problems.md)
- [LLD 15: tic tac toe and chess moves](low-level-design/day-15-tic-tac-toe-and-chess-moves.md) · [practice](low-level-design/day-15-practice-problems.md)
- [LLD 16: logger framework](low-level-design/day-16-logger-framework.md) · [practice](low-level-design/day-16-practice-problems.md)
- [LLD 18: atm](low-level-design/day-18-atm.md) · [practice](low-level-design/day-18-practice-problems.md)
- [LLD 19: food delivery order flow](low-level-design/day-19-food-delivery-order-flow.md) · [practice](low-level-design/day-19-practice-problems.md)
- [LLD 20: kv store with ttl](low-level-design/day-20-kv-store-with-ttl.md) · [practice](low-level-design/day-20-practice-problems.md)
- [LLD 21: digital wallet](low-level-design/day-21-digital-wallet.md) · [practice](low-level-design/day-21-practice-problems.md)
- [LLD 22: meeting room scheduler](low-level-design/day-22-meeting-room-scheduler.md) · [practice](low-level-design/day-22-practice-problems.md)
- [LLD 23: coupon discount engine](low-level-design/day-23-coupon-discount-engine.md) · [practice](low-level-design/day-23-practice-problems.md)
- [LLD 24: text editor undo redo](low-level-design/day-24-text-editor-undo-redo.md) · [practice](low-level-design/day-24-practice-problems.md)
- [LLD 25: online auction system](low-level-design/day-25-online-auction-system.md) · [practice](low-level-design/day-25-practice-problems.md)
- [LLD 26: job scheduler](low-level-design/day-26-job-scheduler.md) · [practice](low-level-design/day-26-practice-problems.md)
- [LLD 27: spreadsheet engine](low-level-design/day-27-spreadsheet-engine.md) · [practice](low-level-design/day-27-practice-problems.md)
- [LLD 28: order matching engine](low-level-design/day-28-order-matching-engine.md) · [practice](low-level-design/day-28-practice-problems.md)
- [LLD 29: in memory file system](low-level-design/day-29-in-memory-file-system.md) · [practice](low-level-design/day-29-practice-problems.md)
- [LLD 30: notification service](low-level-design/day-30-notification-service.md) · [practice](low-level-design/day-30-practice-problems.md)
- [LLD 31: hotel reservation system](low-level-design/day-31-hotel-reservation-system.md) · [practice](low-level-design/day-31-practice-problems.md)
- [LLD 32: ride hailing app](low-level-design/day-32-ride-hailing-app.md) · [practice](low-level-design/day-32-practice-problems.md)
- [LLD 33: inventory order fulfilment](low-level-design/day-33-inventory-order-fulfilment.md) · [practice](low-level-design/day-33-practice-problems.md)
- [LLD 34: qa site stack overflow](low-level-design/day-34-qa-site-stack-overflow.md) · [practice](low-level-design/day-34-practice-problems.md)
- [LLD 35: car rental system](low-level-design/day-35-car-rental-system.md) · [practice](low-level-design/day-35-practice-problems.md)
- [LLD 36: cricket scoreboard](low-level-design/day-36-cricket-scoreboard.md) · [practice](low-level-design/day-36-practice-problems.md)
- [LLD 37: parcel locker system](low-level-design/day-37-parcel-locker-system.md) · [practice](low-level-design/day-37-practice-problems.md)
- [LLD 38: traffic signal controller](low-level-design/day-38-traffic-signal-controller.md) · [practice](low-level-design/day-38-practice-problems.md)
- [LLD 39: calendar recurring events](low-level-design/day-39-calendar-recurring-events.md) · [practice](low-level-design/day-39-practice-problems.md)
- [LLD 40: issue tracker workflow](low-level-design/day-40-issue-tracker-workflow.md) · [practice](low-level-design/day-40-practice-problems.md)
- [LLD 42: leaderboard](low-level-design/day-42-leaderboard.md) · [practice](low-level-design/day-42-practice-problems.md)
- [LLD 44: feature flag service](low-level-design/day-44-feature-flag-service.md) · [practice](low-level-design/day-44-practice-problems.md)
- [LLD 45: search autocomplete trie](low-level-design/day-45-search-autocomplete-trie.md) · [practice](low-level-design/day-45-practice-problems.md)
- [LLD 47: task dependency executor](low-level-design/day-47-task-dependency-executor.md) · [practice](low-level-design/day-47-practice-problems.md)
- [LLD 49: consistent hash ring](low-level-design/day-49-consistent-hash-ring.md) · [practice](low-level-design/day-49-practice-problems.md)
- [LLD 50: lease lock with fencing tokens](low-level-design/day-50-lease-lock-with-fencing-tokens.md) · [practice](low-level-design/day-50-practice-problems.md)
- [LLD 53: lsm tree key value store](low-level-design/day-53-lsm-tree-key-value-store.md) · [practice](low-level-design/day-53-practice-problems.md)
- [LLD 56: buffer pool manager](low-level-design/day-56-buffer-pool-manager.md) · [practice](low-level-design/day-56-practice-problems.md)
- [LLD 57: lock manager](low-level-design/day-57-lock-manager.md) · [practice](low-level-design/day-57-practice-problems.md)
- [LLD 58: query executor](low-level-design/day-58-query-executor.md) · [practice](low-level-design/day-58-practice-problems.md)
- [LLD 59: cost based query optimizer](low-level-design/day-59-cost-based-query-optimizer.md) · [practice](low-level-design/day-59-practice-problems.md)
- [LLD 60: aries crash recovery](low-level-design/day-60-aries-crash-recovery.md) · [practice](low-level-design/day-60-practice-problems.md)
- [LLD 61: raft log replication](low-level-design/day-61-raft-log-replication.md) · [practice](low-level-design/day-61-practice-problems.md)
- [LLD 63: timer service hierarchical timing wheel](low-level-design/day-63-timer-service-hierarchical-timing-wheel.md) · [practice](low-level-design/day-63-practice-problems.md)
- [LLD 64: sorted set skip list](low-level-design/day-64-sorted-set-skip-list.md) · [practice](low-level-design/day-64-practice-problems.md)
- [LLD 65: merkle tree anti entropy](low-level-design/day-65-merkle-tree-anti-entropy.md) · [practice](low-level-design/day-65-practice-problems.md)
- [LLD 66: crdt counters registers and sets](low-level-design/day-66-crdt-counters-registers-and-sets.md) · [practice](low-level-design/day-66-practice-problems.md)
- [LLD 67: extendible hash index](low-level-design/day-67-extendible-hash-index.md) · [practice](low-level-design/day-67-practice-problems.md)
- [LLD 68: swim membership and failure detection](low-level-design/day-68-swim-membership-and-failure-detection.md) · [practice](low-level-design/day-68-practice-problems.md)
- [LLD 70: chandy lamport distributed snapshot](low-level-design/day-70-chandy-lamport-distributed-snapshot.md) · [practice](low-level-design/day-70-practice-problems.md)
- [LLD 71: dotted version vectors versioned kv store](low-level-design/day-71-dotted-version-vectors-versioned-kv-store.md) · [practice](low-level-design/day-71-practice-problems.md)
- [LLD 72: chain replication with craq](low-level-design/day-72-chain-replication-with-craq.md) · [practice](low-level-design/day-72-practice-problems.md)
- [LLD 73: single decree paxos](low-level-design/day-73-single-decree-paxos.md) · [practice](low-level-design/day-73-practice-problems.md)
- [LLD 74: bloom filter and counting bloom filter](low-level-design/day-74-bloom-filter-and-counting-bloom-filter.md) · [practice](low-level-design/day-74-practice-problems.md)
- [LLD 75: hyperloglog cardinality estimator](low-level-design/day-75-hyperloglog-cardinality-estimator.md) · [practice](low-level-design/day-75-practice-problems.md)
- [LLD 76: count min sketch and heavy hitters](low-level-design/day-76-count-min-sketch-and-heavy-hitters.md) · [practice](low-level-design/day-76-practice-problems.md)
- [LLD 77: cuckoo filter](low-level-design/day-77-cuckoo-filter.md) · [practice](low-level-design/day-77-practice-problems.md)
- [LLD 78: kll quantile sketch](low-level-design/day-78-kll-quantile-sketch.md) · [practice](low-level-design/day-78-practice-problems.md)
- [LLD 79: minhash lsh near duplicate detection](low-level-design/day-79-minhash-lsh-near-duplicate-detection.md) · [practice](low-level-design/day-79-practice-problems.md)
- [LLD 80: reservoir sampling stream sampler](low-level-design/day-80-reservoir-sampling-stream-sampler.md) · [practice](low-level-design/day-80-practice-problems.md)
- [LLD 81: persistent hash map hamt](low-level-design/day-81-persistent-hash-map-hamt.md) · [practice](low-level-design/day-81-practice-problems.md)
- [LLD 82: roaring bitmap](low-level-design/day-82-roaring-bitmap.md) · [practice](low-level-design/day-82-practice-problems.md)
- [LLD 83: rope text buffer](low-level-design/day-83-rope-text-buffer.md) · [practice](low-level-design/day-83-practice-problems.md)
- [LLD 84: adaptive replacement cache arc](low-level-design/day-84-adaptive-replacement-cache-arc.md) · [practice](low-level-design/day-84-practice-problems.md)
- [LLD 85: w tinylfu cache admission](low-level-design/day-85-w-tinylfu-cache-admission.md) · [practice](low-level-design/day-85-practice-problems.md)
- [LLD 86: sieve cache eviction](low-level-design/day-86-sieve-cache-eviction.md) · [practice](low-level-design/day-86-practice-problems.md)
- [LLD 87: bitcask log structured hash table](low-level-design/day-87-bitcask-log-structured-hash-table.md) · [practice](low-level-design/day-87-practice-problems.md)
- [LLD 88: http router on a radix tree](low-level-design/day-88-http-router-on-a-radix-tree.md) · [practice](low-level-design/day-88-practice-problems.md)
- [LLD 89: keyword filter on aho corasick](low-level-design/day-89-keyword-filter-on-aho-corasick.md) · [practice](low-level-design/day-89-practice-problems.md)
- [LLD 91: buddy memory allocator](low-level-design/day-91-buddy-memory-allocator.md) · [practice](low-level-design/day-91-practice-problems.md)
- [LLD 93: regex engine on a thompson nfa](low-level-design/day-93-regex-engine-on-a-thompson-nfa.md) · [practice](low-level-design/day-93-practice-problems.md)
- [LLD 94: diff engine on myers algorithm](low-level-design/day-94-diff-engine-on-myers-algorithm.md) · [practice](low-level-design/day-94-practice-problems.md)
- [LLD 95: quadtree spatial index](low-level-design/day-95-quadtree-spatial-index.md) · [practice](low-level-design/day-95-practice-problems.md)
- [LLD 96: huffman compressor with canonical codes](low-level-design/day-96-huffman-compressor-with-canonical-codes.md) · [practice](low-level-design/day-96-practice-problems.md)
- [LLD 97: lz77 compressor with hash chains](low-level-design/day-97-lz77-compressor-with-hash-chains.md) · [practice](low-level-design/day-97-practice-problems.md)
- [LLD 98: rsync delta sync with rolling checksum](low-level-design/day-98-rsync-delta-sync-with-rolling-checksum.md) · [practice](low-level-design/day-98-practice-problems.md)
- [LLD 99: inverted index with compressed postings and bm25](low-level-design/day-99-inverted-index-with-compressed-postings-and-bm25.md) · [practice](low-level-design/day-99-practice-problems.md)

### python-for-java-devs

Python for Java developers (beyond the roadmap, kept).

- [Python 1: syntax and types](python-for-java-devs/day-01-syntax-and-types.md) · [practice](python-for-java-devs/day-01-practice-problems.md)
- [Python 2: collections](python-for-java-devs/day-02-collections.md) · [practice](python-for-java-devs/day-02-practice-problems.md)
- [Python 3: functions and comprehensions](python-for-java-devs/day-03-functions-and-comprehensions.md) · [practice](python-for-java-devs/day-03-practice-problems.md)
- [Python 4: oop dataclasses dunders](python-for-java-devs/day-04-oop-dataclasses-dunders.md) · [practice](python-for-java-devs/day-04-practice-problems.md)
- [Python 5: errors files context managers](python-for-java-devs/day-05-errors-files-context-managers.md) · [practice](python-for-java-devs/day-05-practice-problems.md)
- [Python 6: modules venv pip pyproject](python-for-java-devs/day-06-modules-venv-pip-pyproject.md) · [practice](python-for-java-devs/day-06-practice-problems.md)
- [Python 7: iterators generators decorators](python-for-java-devs/day-07-iterators-generators-decorators.md) · [practice](python-for-java-devs/day-07-practice-problems.md)
- [Python 8: typing and testing](python-for-java-devs/day-08-typing-and-testing.md) · [practice](python-for-java-devs/day-08-practice-problems.md)
- [Python 9: async and fastapi](python-for-java-devs/day-09-async-and-fastapi.md) · [practice](python-for-java-devs/day-09-practice-problems.md)
- [Python 10: numpy pandas for ai](python-for-java-devs/day-10-numpy-pandas-for-ai.md) · [practice](python-for-java-devs/day-10-practice-problems.md)

### system-design

HLD case studies. Pace: one a week from Month 3, two a week in Month 5–6. The Indian-context cases (Days 110–132) are good stories for Chennai interviews.

- [HLD 100: payment reconciliation system](system-design/day-100-payment-reconciliation-system.md) · [practice](system-design/day-100-practice-problems.md)
- [HLD 101: code search service](system-design/day-101-code-search-service.md) · [practice](system-design/day-101-practice-problems.md)
- [HLD 102: offline first sync service](system-design/day-102-offline-first-sync-service.md) · [practice](system-design/day-102-practice-problems.md)
- [HLD 103: iot fleet and ota firmware updates](system-design/day-103-iot-fleet-and-ota-firmware-updates.md) · [practice](system-design/day-103-practice-problems.md)
- [HLD 104: product reviews and ratings](system-design/day-104-product-reviews-and-ratings.md) · [practice](system-design/day-104-practice-problems.md)
- [HLD 105: multi tenant saas cells and shuffle sharding](system-design/day-105-multi-tenant-saas-cells-and-shuffle-sharding.md) · [practice](system-design/day-105-practice-problems.md)
- [HLD 106: distributed build system with remote cache](system-design/day-106-distributed-build-system-with-remote-cache.md) · [practice](system-design/day-106-practice-problems.md)
- [HLD 107: crash and error reporting service](system-design/day-107-crash-and-error-reporting-service.md) · [practice](system-design/day-107-practice-problems.md)
- [HLD 108: malicious url blocklist service](system-design/day-108-malicious-url-blocklist-service.md) · [practice](system-design/day-108-practice-problems.md)
- [HLD 109: live tv voting system](system-design/day-109-live-tv-voting-system.md) · [practice](system-design/day-109-practice-problems.md)
- [HLD 110: train seat reservation with rac and waitlist](system-design/day-110-train-seat-reservation-with-rac-and-waitlist.md) · [practice](system-design/day-110-practice-problems.md)
- [HLD 111: live cricket score service](system-design/day-111-live-cricket-score-service.md) · [practice](system-design/day-111-practice-problems.md)
- [HLD 112: 24 hour stories service](system-design/day-112-24-hour-stories-service.md) · [practice](system-design/day-112-practice-problems.md)
- [HLD 113: online presence and last seen](system-design/day-113-online-presence-and-last-seen.md) · [practice](system-design/day-113-practice-problems.md)
- [HLD 114: dark store stock and checkout holds](system-design/day-114-dark-store-stock-and-checkout-holds.md) · [practice](system-design/day-114-practice-problems.md)
- [HLD 115: metro smart card fares with offline gates](system-design/day-115-metro-smart-card-fares-with-offline-gates.md) · [practice](system-design/day-115-practice-problems.md)
- [HLD 116: ev charging network with site power sharing](system-design/day-116-ev-charging-network-with-site-power-sharing.md) · [practice](system-design/day-116-practice-problems.md)
- [HLD 117: doctor appointments and live clinic queue](system-design/day-117-doctor-appointments-and-live-clinic-queue.md) · [practice](system-design/day-117-practice-problems.md)
- [HLD 118: subscription renewals and failed payment retries](system-design/day-118-subscription-renewals-and-failed-payment-retries.md) · [practice](system-design/day-118-practice-problems.md)
- [HLD 119: loyalty points with expiring lots](system-design/day-119-loyalty-points-with-expiring-lots.md) · [practice](system-design/day-119-practice-problems.md)
- [HLD 120: daily streaks with time zones and freezes](system-design/day-120-daily-streaks-with-time-zones-and-freezes.md) · [practice](system-design/day-120-practice-problems.md)
- [HLD 121: smart meter billing with time of use rates](system-design/day-121-smart-meter-billing-with-time-of-use-rates.md) · [practice](system-design/day-121-practice-problems.md)
- [HLD 122: fastag toll collection with offline plazas](system-design/day-122-fastag-toll-collection-with-offline-plazas.md) · [practice](system-design/day-122-practice-problems.md)
- [HLD 123: college seat allocation with rounds](system-design/day-123-college-seat-allocation-with-rounds.md) · [practice](system-design/day-123-practice-problems.md)
- [HLD 124: cheque clearing with image truncation and net settlement](system-design/day-124-cheque-clearing-with-image-truncation-and-net-settlement.md) · [practice](system-design/day-124-practice-problems.md)
- [HLD 125: blood bank network with expiry and compatibility](system-design/day-125-blood-bank-network-with-expiry-and-compatibility.md) · [practice](system-design/day-125-practice-problems.md)
- [HLD 126: ambulance dispatch with triage and nearest free unit](system-design/day-126-ambulance-dispatch-with-triage-and-nearest-free-unit.md) · [practice](system-design/day-126-practice-problems.md)
- [HLD 127: cashless health insurance pre authorisation](system-design/day-127-cashless-health-insurance-pre-authorisation.md) · [practice](system-design/day-127-practice-problems.md)
- [HLD 128: cash on delivery cash management for riders](system-design/day-128-cash-on-delivery-cash-management-for-riders.md) · [practice](system-design/day-128-practice-problems.md)
- [HLD 129: lpg cylinder booking and doorstep delivery](system-design/day-129-lpg-cylinder-booking-and-doorstep-delivery.md) · [practice](system-design/day-129-practice-problems.md)
- [HLD 130: timed darshan slot booking at a crowded temple](system-design/day-130-timed-darshan-slot-booking-at-a-crowded-temple.md) · [practice](system-design/day-130-practice-problems.md)
- [HLD 131: mutual fund orders and sips with nav cut off times](system-design/day-131-mutual-fund-orders-and-sips-with-nav-cut-off-times.md) · [practice](system-design/day-131-practice-problems.md)
- [HLD 132: ration shop entitlements with fingerprint checks and portability](system-design/day-132-ration-shop-entitlements-with-fingerprint-checks-and-portability.md) · [practice](system-design/day-132-practice-problems.md)
- [HLD 15: file storage](system-design/day-15-file-storage.md) · [practice](system-design/day-15-practice-problems.md)
- [HLD 16: ride sharing](system-design/day-16-ride-sharing.md) · [practice](system-design/day-16-practice-problems.md)
- [HLD 17: payment system](system-design/day-17-payment-system.md) · [practice](system-design/day-17-practice-problems.md)
- [HLD 18: search autocomplete](system-design/day-18-search-autocomplete.md) · [practice](system-design/day-18-practice-problems.md)
- [HLD 19: distributed job scheduler](system-design/day-19-distributed-job-scheduler.md) · [practice](system-design/day-19-practice-problems.md)
- [HLD 20: video streaming platform](system-design/day-20-video-streaming-platform.md) · [practice](system-design/day-20-practice-problems.md)
- [HLD 21: collaborative editing google docs](system-design/day-21-collaborative-editing-google-docs.md) · [practice](system-design/day-21-practice-problems.md)
- [HLD 22: leaderboard and trending top k](system-design/day-22-leaderboard-and-trending-top-k.md) · [practice](system-design/day-22-practice-problems.md)
- [HLD 23: web crawler](system-design/day-23-web-crawler.md) · [practice](system-design/day-23-practice-problems.md)
- [HLD 24: distributed key value store](system-design/day-24-distributed-key-value-store.md) · [practice](system-design/day-24-practice-problems.md)
- [HLD 25: proximity service](system-design/day-25-proximity-service.md) · [practice](system-design/day-25-practice-problems.md)
- [HLD 26: ad click aggregation](system-design/day-26-ad-click-aggregation.md) · [practice](system-design/day-26-practice-problems.md)
- [HLD 27: ticket booking](system-design/day-27-ticket-booking.md) · [practice](system-design/day-27-practice-problems.md)
- [HLD 28: metrics monitoring](system-design/day-28-metrics-monitoring.md) · [practice](system-design/day-28-practice-problems.md)
- [HLD 30: stock exchange](system-design/day-30-stock-exchange.md) · [practice](system-design/day-30-practice-problems.md)
- [HLD 31: maps navigation](system-design/day-31-maps-navigation.md) · [practice](system-design/day-31-practice-problems.md)
- [HLD 33: content delivery network](system-design/day-33-content-delivery-network.md) · [practice](system-design/day-33-practice-problems.md)
- [HLD 34: email service](system-design/day-34-email-service.md) · [practice](system-design/day-34-practice-problems.md)
- [HLD 35: social graph people you may know](system-design/day-35-social-graph-people-you-may-know.md) · [practice](system-design/day-35-practice-problems.md)
- [HLD 36: online code judge](system-design/day-36-online-code-judge.md) · [practice](system-design/day-36-practice-problems.md)
- [HLD 37: feature flags remote config](system-design/day-37-feature-flags-remote-config.md) · [practice](system-design/day-37-practice-problems.md)
- [HLD 38: distributed lock leader election](system-design/day-38-distributed-lock-leader-election.md) · [practice](system-design/day-38-practice-problems.md)
- [HLD 39: live comments reactions](system-design/day-39-live-comments-reactions.md) · [practice](system-design/day-39-practice-problems.md)
- [HLD 40: webhook delivery service](system-design/day-40-webhook-delivery-service.md) · [practice](system-design/day-40-practice-problems.md)
- [HLD 41: online auction system](system-design/day-41-online-auction-system.md) · [practice](system-design/day-41-practice-problems.md)
- [HLD 42: hotel reservation system](system-design/day-42-hotel-reservation-system.md) · [practice](system-design/day-42-practice-problems.md)
- [HLD 43: food delivery platform](system-design/day-43-food-delivery-platform.md) · [practice](system-design/day-43-practice-problems.md)
- [HLD 45: calendar system](system-design/day-45-calendar-system.md) · [practice](system-design/day-45-practice-problems.md)
- [HLD 46: game matchmaking](system-design/day-46-game-matchmaking.md) · [practice](system-design/day-46-practice-problems.md)
- [HLD 47: like and view counters](system-design/day-47-like-and-view-counters.md) · [practice](system-design/day-47-practice-problems.md)
- [HLD 48: full text search engine](system-design/day-48-full-text-search-engine.md) · [practice](system-design/day-48-practice-problems.md)
- [HLD 50: flash sale](system-design/day-50-flash-sale.md) · [practice](system-design/day-50-practice-problems.md)
- [HLD 51: load balancer](system-design/day-51-load-balancer.md) · [practice](system-design/day-51-practice-problems.md)
- [HLD 53: workflow orchestration engine](system-design/day-53-workflow-orchestration-engine.md) · [practice](system-design/day-53-practice-problems.md)
- [HLD 54: cluster scheduler](system-design/day-54-cluster-scheduler.md) · [practice](system-design/day-54-practice-problems.md)
- [HLD 55: recommendation system](system-design/day-55-recommendation-system.md) · [practice](system-design/day-55-practice-problems.md)
- [HLD 56: experimentation ab testing platform](system-design/day-56-experimentation-ab-testing-platform.md) · [practice](system-design/day-56-practice-problems.md)
- [HLD 57: real time fraud detection system](system-design/day-57-real-time-fraud-detection-system.md) · [practice](system-design/day-57-practice-problems.md)
- [HLD 58: key management service](system-design/day-58-key-management-service.md) · [practice](system-design/day-58-practice-problems.md)
- [HLD 60: multiplayer game server](system-design/day-60-multiplayer-game-server.md) · [practice](system-design/day-60-practice-problems.md)
- [HLD 61: object storage service](system-design/day-61-object-storage-service.md) · [practice](system-design/day-61-practice-problems.md)
- [HLD 62: serverless function platform](system-design/day-62-serverless-function-platform.md) · [practice](system-design/day-62-practice-problems.md)
- [HLD 64: social news voting and ranking](system-design/day-64-social-news-voting-and-ranking.md) · [practice](system-design/day-64-practice-problems.md)
- [HLD 65: real time bidding ad exchange](system-design/day-65-real-time-bidding-ad-exchange.md) · [practice](system-design/day-65-practice-problems.md)
- [HLD 66: vector search service](system-design/day-66-vector-search-service.md) · [practice](system-design/day-66-practice-problems.md)
- [HLD 67: multi region active active](system-design/day-67-multi-region-active-active.md) · [practice](system-design/day-67-practice-problems.md)
- [HLD 68: continuous deployment progressive rollouts](system-design/day-68-continuous-deployment-progressive-rollouts.md) · [practice](system-design/day-68-practice-problems.md)
- [HLD 69: distributed batch processing engine](system-design/day-69-distributed-batch-processing-engine.md) · [practice](system-design/day-69-practice-problems.md)
- [HLD 70: real time stream processing engine](system-design/day-70-real-time-stream-processing-engine.md) · [practice](system-design/day-70-practice-problems.md)
- [HLD 71: distributed file system](system-design/day-71-distributed-file-system.md) · [practice](system-design/day-71-practice-problems.md)
- [HLD 72: columnar analytics database](system-design/day-72-columnar-analytics-database.md) · [practice](system-design/day-72-practice-problems.md)
- [HLD 73: distributed sql database](system-design/day-73-distributed-sql-database.md) · [practice](system-design/day-73-practice-problems.md)
- [HLD 74: time series database](system-design/day-74-time-series-database.md) · [practice](system-design/day-74-practice-problems.md)
- [HLD 75: container image registry](system-design/day-75-container-image-registry.md) · [practice](system-design/day-75-practice-problems.md)
- [HLD 76: dns service](system-design/day-76-dns-service.md) · [practice](system-design/day-76-practice-problems.md)
- [HLD 79: content moderation system](system-design/day-79-content-moderation-system.md) · [practice](system-design/day-79-practice-problems.md)
- [HLD 80: usage metering and billing system](system-design/day-80-usage-metering-and-billing-system.md) · [practice](system-design/day-80-practice-problems.md)
- [HLD 81: photo sharing service](system-design/day-81-photo-sharing-service.md) · [practice](system-design/day-81-practice-problems.md)
- [HLD 82: music streaming service](system-design/day-82-music-streaming-service.md) · [practice](system-design/day-82-practice-problems.md)
- [HLD 83: video conferencing service](system-design/day-83-video-conferencing-service.md) · [practice](system-design/day-83-practice-problems.md)
- [HLD 84: package tracking service](system-design/day-84-package-tracking-service.md) · [practice](system-design/day-84-practice-problems.md)
- [HLD 85: price tracker and price drop alerts](system-design/day-85-price-tracker-and-price-drop-alerts.md) · [practice](system-design/day-85-practice-problems.md)
- [HLD 86: uptime monitoring and status pages](system-design/day-86-uptime-monitoring-and-status-pages.md) · [practice](system-design/day-86-practice-problems.md)
- [HLD 87: nearby friends live location sharing](system-design/day-87-nearby-friends-live-location-sharing.md) · [practice](system-design/day-87-practice-problems.md)
- [HLD 88: digital wallet balance transfers](system-design/day-88-digital-wallet-balance-transfers.md) · [practice](system-design/day-88-practice-problems.md)
- [HLD 89: coupons and promotions engine](system-design/day-89-coupons-and-promotions-engine.md) · [practice](system-design/day-89-practice-problems.md)
- [HLD 90: virtual waiting room](system-design/day-90-virtual-waiting-room.md) · [practice](system-design/day-90-practice-problems.md)
- [HLD 91: web and product analytics](system-design/day-91-web-and-product-analytics.md) · [practice](system-design/day-91-practice-problems.md)
- [HLD 92: shopping cart and checkout](system-design/day-92-shopping-cart-and-checkout.md) · [practice](system-design/day-92-practice-problems.md)
- [HLD 93: phone verification and otp service](system-design/day-93-phone-verification-and-otp-service.md) · [practice](system-design/day-93-practice-problems.md)
- [HLD 94: dating app swipes and matches](system-design/day-94-dating-app-swipes-and-matches.md) · [practice](system-design/day-94-practice-problems.md)
- [HLD 96: live video streaming platform](system-design/day-96-live-video-streaming-platform.md) · [practice](system-design/day-96-practice-problems.md)
- [HLD 97: ml feature store](system-design/day-97-ml-feature-store.md) · [practice](system-design/day-97-practice-problems.md)
- [HLD 98: database backup and point in time recovery](system-design/day-98-database-backup-and-point-in-time-recovery.md) · [practice](system-design/day-98-practice-problems.md)
- [HLD 99: right to erasure data deletion service](system-design/day-99-right-to-erasure-data-deletion-service.md) · [practice](system-design/day-99-practice-problems.md)

## Track front pages

Each track's own INDEX lists every day with its topics.

- [learning-notes /README.md](README.md)
- [ai-engineering /INDEX.md](ai-engineering/INDEX.md)
- [backend /INDEX.md](backend/INDEX.md)
- [backend/sql-problem-bank /INDEX.md](backend/sql-problem-bank/INDEX.md)
- [cloud-devops /INDEX.md](cloud-devops/INDEX.md)
- [dev-essentials /INDEX.md](dev-essentials/INDEX.md)
- [frontend-for-backend-devs /INDEX.md](frontend-for-backend-devs/INDEX.md)
- [fullstack-roadmap /INDEX.md](fullstack-roadmap/INDEX.md)
- [grand-revision /INDEX.md](grand-revision/INDEX.md)
- [grand-revision/mock-loops /INDEX.md](grand-revision/mock-loops/INDEX.md)
- [grand-revision/quick-glance /INDEX.md](grand-revision/quick-glance/INDEX.md)
- [interview-kit /INDEX.md](interview-kit/INDEX.md)
- [java-dsa /INDEX.md](java-dsa/INDEX.md)
- [java-dsa/problem-bank /INDEX.md](java-dsa/problem-bank/INDEX.md)
- [low-level-design /INDEX.md](low-level-design/INDEX.md)
- [projects /INDEX.md](projects/INDEX.md)
- [python-for-java-devs /INDEX.md](python-for-java-devs/INDEX.md)
- [system-design /INDEX.md](system-design/INDEX.md)

_1295 of 1295 markdown files placed · 608 of 608 lesson files placed · 292 done / 0 planned._
