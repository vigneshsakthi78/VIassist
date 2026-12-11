# Portfolio Capstone Projects

**Goal:** three step-by-step build guides that tie all six tracks together into projects you can put on a resume, demo, and explain in interviews.

**How the guides are written:** every step has a goal, the code, how to test it, common errors and fixes, and links to the Day notes that teach it. The pure-Java core logic of each project is in runnable JDK 21 programs whose output was produced and checked on 2026-12-05. Code that needs Spring, databases, Kafka, Docker, Kubernetes or a model API is marked **not run**: you run it on your own machine.

**Back to:** [README](../README.md) · **Interview prep:** [Interview kit](../interview-kit/INDEX.md)

---

## 1. The three projects
> **In one line:** one service, one distributed system, one AI feature.
>
> **Picture:** three rooms in a portfolio house: the workshop, the factory and the library.

| # | Project | What you build | Main skills shown | Runnable programs | Suggested time |
|---|---|---|---|---|---|
| A | [URL shortener service](01-url-shortener.md) | Spring Boot + PostgreSQL + Redis + rate limiting + Docker + CI | REST design, caching, rate limiting, testing, containers, pipelines | 6 (Base62, code scrambler, URL validator, cache-aside, token bucket, click counter) | 2 to 3 weeks of evenings |
| B | [E-commerce order system](02-ecommerce-microservices.md) | catalog, order, payment, notification microservices with Kafka | outbox, idempotency, sagas, Resilience4j, JWT, tracing, Kubernetes | 5 (state machine, outbox vs dual write, circuit breaker, JWT HS256, saga) | 4 to 6 weeks |
| C | [AI documentation assistant](03-ai-doc-assistant.md) | RAG with Spring AI and pgvector, guardrails and evaluation | chunking, hybrid search, prompt design, guardrails, evaluation in CI | 5 (chunker, top-K with tenant filter, RRF hybrid, guardrails, RAG metrics) | 3 to 4 weeks |

## 2. Which tracks each project uses
> **In one line:** every track feeds at least two projects.
>
> **Picture:** a map with roads from each track to the projects that use it.

| Track | Project A | Project B | Project C |
|---|---|---|---|
| [Java and DSA](../java-dsa/INDEX.md) | hashing, concurrency (LongAdder), JUnit 5 | enums and switch expressions, records, testing | heaps (top-K), collections, testing |
| [Backend](../backend/INDEX.md) | Days 1, 3, 8 to 19, 21 | Days 4, 12 to 20 | Days 3, 15, 16, 17 |
| [System design](../system-design/INDEX.md) | Days 1, 2, 3, 7, 10, 11 | Days 5, 6, 8, 9, 14, 17 | Day 7 (rate limits); design thinking from Day 1 |
| [AI engineering](../ai-engineering/INDEX.md) | input validation ideas from Day 12 | not needed | Days 2 to 14 |
| [Cloud and DevOps](../cloud-devops/INDEX.md) | Days 2, 4, 5, 6, 7, 8, 9, 10, 11, 12 | Days 5 to 8, 11 to 14 | Days 4, 5, 7, 8, 12, 13 |
| [Low-level design](../low-level-design/INDEX.md) | Day 10 (LRU), Day 11 (rate limiter) | Day 3 (patterns), Day 17 (pub-sub), Day 19 (order flow) | not needed |

## 3. Suggested order
> **In one line:** A first, then B, then C, or C second if you are aiming at AI-flavoured roles.
>
> **Picture:** learn to build one shop, then a mall, then a librarian who works in it.

1. **Project A** builds the habits every later project reuses: layered Spring Boot code, Flyway, Testcontainers, Docker Compose, CI.
2. **Project B** reuses all of that four times and adds the distributed-systems problems interviewers like most.
3. **Project C** reuses A's rate limiting and B's security and observability, and adds the AI-specific skills.
4. If time is short: do A fully, then the M3 to M6 milestones of B (order, outbox, Kafka, saga) and the M2 to M7 milestones of C.

## 4. How to work through a guide
> **In one line:** read the step, open the linked Day note if anything is new, build, test, commit.
>
> **Picture:** a recipe card next to the cookbook chapter that explains the technique.

1. Create a Git repository per project on day one; commit after every step with a message like "M3.2 entity and repository".
2. Run the runnable programs in the guide first (save as `ClassName.java`, run `java ClassName.java`) so you understand the core logic before Spring wraps it.
3. For each step, do "How to test it" before moving on.
4. When you hit an error, check the step's error table first, then the linked Day note.
5. Keep a `NOTES.md` in the repo with decisions and numbers; it becomes the README "Design decisions" and "Results" sections.
6. At the end, rehearse the STAR story and the 15 follow-up questions out loud (see [Interview kit](../interview-kit/INDEX.md)).

## 5. What every guide contains
> **In one line:** the same twelve sections, so you always know where to look.
>
> **Picture:** identical floor plans in three different houses.

| Section | What it gives you |
|---|---|
| 1 Words | vocabulary for the project |
| 2 Requirements | functional, non-functional, out of scope, estimates |
| 3 Architecture | mermaid diagram, hot paths, why each choice |
| 4 Data model | tables, keys, indexes, events or vectors |
| 5 API contract | endpoints, status codes, errors |
| 6 Milestones and steps | goal, code, test, errors and fixes, links to Day notes |
| 7 Testing strategy | what to test at which level |
| 8 Deployment | local to cloud, rollouts, secrets |
| 9 README template | copy-paste README for the repo |
| 10 Interview | STAR story, trade-offs, 15 follow-up questions |
| 11 Scenarios | 14 things that go wrong and what to do |
| 12 Checklist | what to verify before calling it done |

## 6. Scenarios: choosing what to show
> **In one line:** twelve situations and which project or part to lead with.
>
> **Picture:** picking the right photo from your portfolio for each audience.

| # | Situation | Lead with | Why |
|---|---|---|---|
| 1 | Java backend role at a product company | Project B | distributed systems depth |
| 2 | Junior or first backend role | Project A | clean, complete, easy to demo |
| 3 | Role mentioning Kafka | Project B, outbox and idempotent consumers | the exact problems Kafka users face |
| 4 | Role mentioning AI or LLMs | Project C | shows responsible LLM engineering |
| 5 | Fintech or payments | Project B saga and idempotency | no double charges, compensation |
| 6 | Interviewer asks "your most complex project" | Project B | many moving parts, clear invariants |
| 7 | Interviewer asks about caching | Project A, M5 | cache-aside, invalidation, stampede |
| 8 | Interviewer asks about security | Project B M9 or Project C M6 | JWT details or prompt-injection defence |
| 9 | DevOps-heavy role | Project A M9 to M10 and Project B M11 | Docker, CI, Kubernetes |
| 10 | Take-home with 48 hours | reuse Project A skeleton | layout, tests and Docker already solved |
| 11 | Only 5 minutes to present | one diagram and one hard problem from B | depth beats breadth |
| 12 | Asked "what would you do differently?" | each guide's Q15 | shows reflection |
| 13 | Support-to-developer switch story | Project C plus your support experience | docs and runbooks are your daily world; see the interview kit |

