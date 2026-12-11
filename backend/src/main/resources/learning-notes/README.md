# Learning Notes: Master Map

**Goal:** one page that shows every track in `learning-notes`, what each covers, how many files it has, where to start, and the order to study them in. Each track has its own `INDEX.md` with the full day-by-day list; this page links them together into one path from first program to production engineer.

## 1. The nine tracks at a glance
> **In one line:** nine tracks, 522 day notes with 517 practice sets, and a revision kit for each of the first eight, built to be studied in order: Java, then backend, then system design, then AI engineering, then cloud and DevOps, then low-level design, plus a 10-day Python bridge for AI work, a 12-day frontend bridge for full-stack work, and a growing dev-essentials track of working skills.
>
> **Picture:** a six-floor building: each floor stands on the one below, and every floor has a staircase (the index) and a gym (the revision kit).

| Phase | Track | Index | Day notes | Practice sets | Revision files | Other files | Markdown files | Lines |
|---|---|---|---|---|---|---|---|---|
| 1 | Java DSA + core Java | [java-dsa/INDEX.md](java-dsa/INDEX.md) | 53 | 53 | 21 | 1 extra note in `internals/`; 25 files in `problem-bank/` (176 problems in 22 patterns) | 154 | 155,056 |
| 2 | Backend engineering | [backend/INDEX.md](backend/INDEX.md) | 135 | 135 | 14 | 5 lab files (`jdbc-lab/`, `rest-lab/`, `shop.sql`); 17 files in [`sql-problem-bank/`](backend/sql-problem-bank/INDEX.md) (96 SQL problems in 12 patterns) | 302 | 242,531 |
| 3 | System design | [system-design/INDEX.md](system-design/INDEX.md) | 132 | 132 | 13 | none | 278 | 164,762 |
| 4 | AI engineering | [ai-engineering/INDEX.md](ai-engineering/INDEX.md) | 14 | 14 | 13 | none | 42 | 19,556 |
| 5 | Cloud and DevOps | [cloud-devops/INDEX.md](cloud-devops/INDEX.md) | 14 | 14 | 13 | none | 42 | 21,612 |
| 6 | Low-level design (machine coding) | [low-level-design/INDEX.md](low-level-design/INDEX.md) | 132 | 127 | 13 | none (Days 1–5 are concept days without a separate practice set) | 273 | 155,145 |
| 7 | Python for Java developers (bridge) | [python-for-java-devs/INDEX.md](python-for-java-devs/INDEX.md) | 10 | 10 | 7 | none (74 practice problems, each checked against brute force with 3 planted bugs; all 10 notes deepened with CPython internals, dry runs and 20+ scenarios) | 28 | 23,025 |
| 8 | Frontend for backend developers (bridge) | [frontend-for-backend-devs/INDEX.md](frontend-for-backend-devs/INDEX.md) | 12 | 12 | 7 | none (75 JavaScript practice problems checked against brute force, 240 planted bugs all caught) | 32 | 25,314 |
| 9 | Dev essentials (working skills) | [dev-essentials/INDEX.md](dev-essentials/INDEX.md) | 20 | 20 | 0 | none | 41 | 29,176 |
| | **Total** | | **522** | **517** | **101** | 48 | **1192** | **836,177** |

Counts were taken on 2026-12-05 by listing each track folder: "Markdown files" includes the track's `INDEX.md`; "Lines" counts every Markdown file in the track. The `scratch/` folder is the working area used to build and verify the notes (checkers, generators, backups) and is not part of any track. The [portfolio projects](projects/INDEX.md) and the [interview kit](interview-kit/INDEX.md) are counted separately in section 7; with them the whole collection is 491 Markdown files and 381,961 lines, and with the [grand revision](grand-revision/INDEX.md) layer in section 8 (20 Markdown files, 28,760 lines, plus one CSV tracker) it is 511 Markdown files and 410,721 lines (this README not included). The Python track was added on 2026-12-05; its Python blocks run on python3 with the standard library only, and its Java equivalents were compiled with JDK 21; later the same day all ten Python notes were deepened (backups kept, every note grew) with CPython internals shown as small equivalent programs with Big-O, three dry runs each built from real program output, more corners and 20 or more scenarios per note. The frontend track was also added on 2026-12-05; its JavaScript (and type-stripped TypeScript) blocks run on node v24.22.1 with no npm packages, React, Vite and other npm tools are shown but marked "not run", and its Java equivalents were compiled with JDK 21.

## 2. Suggested study order
> **In one line:** follow the phases in order; inside each track, follow its index; revise each track before starting the next, and keep old flashcards in rotation.
>
> **Picture:** a climbing route with fixed anchors: clip into each one before moving up.

| Step | Track | What you'll be able to do afterwards | Rough time |
|---|---|---|---|
| 1 | [Java DSA + core Java](java-dsa/INDEX.md) | write correct, efficient Java; solve interview-style data-structure and algorithm problems; know collections, streams, concurrency basics, the JVM and testing | 53 study days plus its 30-day revision plan |
| 2 | [Backend engineering](backend/INDEX.md) | design SQL schemas and queries, use JDBC and JPA, build and test Spring Boot REST services with security, caching, messaging and Docker | 135 study days plus its 15-day revision plan |
| 3 | [System design](system-design/INDEX.md) | plan a whole system out loud: estimates, scaling, caching, databases, consistency, queues, rate limiting, APIs, reliability, ten classic designs | 132 study days plus its 10-day revision plan |
| 4 | [AI engineering](ai-engineering/INDEX.md) | build LLM features from Java: prompting, APIs, embeddings, RAG, Spring AI, tools and agents, MCP, guardrails, AI system design | 14 study days plus its revision plan |
| 5 | [Cloud and DevOps](cloud-devops/INDEX.md) | ship and run a Spring Boot service: Linux, Git, networking, Docker, Kubernetes, CI/CD, AWS, serverless, Terraform, observability, cost, security, reliability, an end-to-end deployment | 14 study days plus its 14-day revision plan |
| 6 | [Low-level design](low-level-design/INDEX.md) | turn a one-line problem into classes, a class diagram, APIs and tested Java in under an hour: SOLID, patterns, UML, concurrency, and fifteen classic machine-coding problems from parking lot to a Redis-like store | 132 study days plus its 10-day revision plan |
| 6b | [Python for Java developers](python-for-java-devs/INDEX.md) | read and write the Python that AI teams use: syntax and collections next to Java, functions, classes, errors and files, packaging, generators and decorators, typing and tests, asyncio and FastAPI ideas, numpy and pandas ideas with pure-Python versions | 10 study days plus its 10-day revision plan; can be done any time after the Java track, best before or alongside AI engineering |
| 6c | [Frontend for backend developers](frontend-for-backend-devs/INDEX.md) | build and debug the browser side of your own services: how the browser renders, accessible HTML, CSS layout, JavaScript and async traps for Java developers, TypeScript, React and hooks, forms and routing, calling Spring Boot safely (CORS, token storage, CSRF, errors), the npm and Vite toolchain and frontend tests, and a React UI for the URL shortener project | 12 study days plus its 12-day revision plan; best after backend, before or alongside the portfolio projects |
| 6d | [Dev essentials](dev-essentials/INDEX.md) | do the everyday work around the code: run a Spring Boot service on Kubernetes and AWS, ship it with CI/CD and Terraform, call LLM APIs and use AI coding tools well, use Git and SQL like a senior, work with gRPC, GraphQL, WebFlux, MongoDB, Kafka, Cassandra and Elasticsearch, secure and debug services, review code, and run a job hunt | 20 study days so far (25 planned); any time after the backend track |
| 7 | [Portfolio projects](projects/INDEX.md) and [interview kit](interview-kit/INDEX.md) | build three resume projects that combine all six tracks, then prepare, interview and negotiate for a Java backend role | 9 to 13 weeks of evenings alongside revision ([90-day plan](interview-kit/07-90-day-job-switch-plan.md)) |
| 8 | [Grand revision](grand-revision/INDEX.md) | keep every track fresh at once and rehearse real loops: one de-duplicated master deck of all flashcards with a spaced-repetition schedule and printable tracker, six full mock interview days from fresher to SDE-2, and one-page quick-glance sheets per track | about 14 weeks of daily card sessions (67 sessions plus reviews), with a mock day every two weeks |

Why this order: backend work needs fluent Java; system design needs to know what a database, a cache and a service really do; AI engineering and cloud work both sit on top of a Spring Boot service and a system-design vocabulary. If you already work as a Java developer, a faster route is: skim the Java track's quizzes to find gaps, then start at backend.

## 3. How every track works
> **In one line:** the same loop everywhere: learn a day's note, practise with its set, revise with flashcards and weak spots, then test yourself with quizzes and mocks.
>
> **Picture:** a language course: lesson, exercises, vocabulary cards, then a speaking test.

- **Day notes:** every section starts with "In one line" and "Picture"; notes include runnable examples (Java, and SQL or shell where they fit), common mistakes, a checklist, interview questions, scenario questions and a quick revision.
- **Practice sets:** numbers exercises, design exercises with model answers and Java problems with solutions; in the later tracks the solutions were checked against independent versions on random inputs.
- **Revision kit:** flashcards and weak spots grow with every day; each track adds quizzes, mock interviews, a master sheet or revision summary, scenario questions and a revision plan.
- **Verification:** runnable examples were executed and their real output pasted; facts about real products were read from official documentation (named in each note with the date); commands that would touch real systems are shown but marked as not run.

## 4. Where to find each track's revision kit
> **In one line:** start with each track's revision plan, then quizzes, then mocks; the master sheet is for the night before an interview.
>
> **Picture:** a shelf of workbooks, one per subject, each with the answers at the back.

| Track | Revision plan | Quizzes | Mocks | Summary and scenarios | Cards and weak spots |
|---|---|---|---|---|---|
| Java DSA | [30-day plan](java-dsa/revision/30-day-revision-plan.md) | 9 dated quizzes in [revision/](java-dsa/revision/) | 6 mock interviews | [master revision](java-dsa/revision/master-revision.md), [patterns cheat sheet](java-dsa/revision/patterns-cheatsheet.md), [problem bank](java-dsa/problem-bank/INDEX.md) (176 problems, [6-week schedule](java-dsa/problem-bank/six-week-schedule.md)) | [flashcards](java-dsa/revision/flashcards.md), [weak spots](java-dsa/revision/weak-spots.md) |
| Backend | [15-day plan](backend/revision/revision-plan-15-days.md) | [1](backend/revision/quiz-01.md), [2](backend/revision/quiz-02.md), [3](backend/revision/quiz-03.md), [4](backend/revision/quiz-04.md) | [1](backend/revision/mock-01.md), [2](backend/revision/mock-02.md), [3](backend/revision/mock-03.md), [4](backend/revision/mock-04.md) | [master revision](backend/revision/spring-boot-master-revision.md), [scenarios](backend/revision/spring-boot-scenarios.md), [SQL problem bank](backend/sql-problem-bank/INDEX.md) (96 problems, [3-week schedule](backend/sql-problem-bank/three-week-schedule.md)) | [flashcards](backend/revision/flashcards.md), [weak spots](backend/revision/weak-spots.md) |
| System design | [10-day plan](system-design/revision/system-design-revision-plan-10-days.md) | [1](system-design/revision/quiz-01.md), [2](system-design/revision/quiz-02.md), [3](system-design/revision/quiz-03.md), [4](system-design/revision/quiz-04.md) | [1](system-design/revision/mock-01.md), [2](system-design/revision/mock-02.md), [3](system-design/revision/mock-03.md), [4](system-design/revision/mock-04.md) | [master sheet](system-design/revision/system-design-master-sheet.md), [scenarios](system-design/revision/system-design-scenarios.md) | [flashcards](system-design/revision/flashcards.md), [weak spots](system-design/revision/weak-spots.md) |
| AI engineering | [plan](ai-engineering/revision/revision-plan.md) | [1](ai-engineering/revision/quiz-01.md), [2](ai-engineering/revision/quiz-02.md), [3](ai-engineering/revision/quiz-03.md), [4](ai-engineering/revision/quiz-04.md) | [1](ai-engineering/revision/mock-01.md), [2](ai-engineering/revision/mock-02.md), [3](ai-engineering/revision/mock-03.md), [4](ai-engineering/revision/mock-04.md) | [master sheet](ai-engineering/revision/ai-engineering-master-sheet.md), [scenarios](ai-engineering/revision/ai-engineering-scenarios.md) | [flashcards](ai-engineering/revision/flashcards.md), [weak spots](ai-engineering/revision/weak-spots.md) |
| Cloud and DevOps | [14-day plan](cloud-devops/revision/revision-plan.md) | [1](cloud-devops/revision/quiz-01.md), [2](cloud-devops/revision/quiz-02.md), [3](cloud-devops/revision/quiz-03.md), [4](cloud-devops/revision/quiz-04.md) | [1](cloud-devops/revision/mock-01.md), [2](cloud-devops/revision/mock-02.md), [3](cloud-devops/revision/mock-03.md), [4](cloud-devops/revision/mock-04.md) | [master sheet](cloud-devops/revision/cloud-devops-master-sheet.md), [scenarios](cloud-devops/revision/cloud-devops-scenarios.md) | [flashcards](cloud-devops/revision/flashcards.md), [weak spots](cloud-devops/revision/weak-spots.md) |
| Python for Java developers | [10-day plan](python-for-java-devs/revision/revision-plan.md) | [1](python-for-java-devs/revision/quiz-01.md), [2](python-for-java-devs/revision/quiz-02.md) | [1](python-for-java-devs/revision/mock-01.md) | [master sheet](python-for-java-devs/revision/master-sheet.md) | [flashcards](python-for-java-devs/revision/flashcards.md), [weak spots](python-for-java-devs/revision/weak-spots.md) |
| Frontend for backend developers | [12-day plan](frontend-for-backend-devs/revision/revision-plan.md) | [1](frontend-for-backend-devs/revision/quiz-01.md), [2](frontend-for-backend-devs/revision/quiz-02.md) | [1](frontend-for-backend-devs/revision/mock-01.md) | [master sheet](frontend-for-backend-devs/revision/master-sheet.md) | [flashcards](frontend-for-backend-devs/revision/flashcards.md), [weak spots](frontend-for-backend-devs/revision/weak-spots.md) |
| Low-level design | [10-day plan](low-level-design/revision/revision-plan.md) | [1](low-level-design/revision/quiz-01.md), [2](low-level-design/revision/quiz-02.md), [3](low-level-design/revision/quiz-03.md), [4](low-level-design/revision/quiz-04.md) | [1](low-level-design/revision/mock-01.md), [2](low-level-design/revision/mock-02.md), [3](low-level-design/revision/mock-03.md), [4](low-level-design/revision/mock-04.md) | [master sheet](low-level-design/revision/lld-master-sheet.md), [scenarios](low-level-design/revision/lld-scenarios.md) | [flashcards](low-level-design/revision/flashcards.md), [weak spots](low-level-design/revision/weak-spots.md) |

## 5. How the tracks connect
> **In one line:** later tracks reuse earlier ones on purpose, so a weak spot in a later track often points back to an earlier day.
>
> **Picture:** threads woven through several pieces of cloth: pull one and you feel it in the others.

| Idea | First met | Used again in |
|---|---|---|
| Big-O and data structures | Java DSA | system design (indexes, caches), AI engineering (vector search) |
| Concurrency and the JVM | Java DSA Days 48–49 | backend (thread pools), cloud (heap in containers, graceful shutdown) |
| SQL, indexes and transactions | backend Days 1–4 | system design (databases at scale), cloud (RDS, expand-and-contract migrations) |
| Spring Boot configuration, Actuator, Docker | backend Days 11, 18, 21 | cloud Days 4, 7, 12 and 14 |
| Caching, queues, rate limiting | system design Days 3, 6, 7 | AI engineering (caching answers, rate limits), cloud (SQS, API Gateway throttling) |
| Reliability and observability | system design Day 9 | AI engineering Day 12, cloud Days 12 and 13 |
| Estimation | system design Day 1 | every practice set's numbers exercises and every mock's Round 2 |
| Object design, SOLID and patterns | Java DSA (OOP basics), backend (Spring beans) | low-level design Days 1–5 and every LLD problem |
| Locks, compare-and-set and idempotency | Java DSA concurrency days | low-level design Day 5, then parking lot, BookMyShow, ATM, food delivery and the key-value store |
| REST contracts, CORS, JWT and problem details | backend Days 13, 15 and 16; project 01 | frontend Days 10 and 12 (the browser side of the same API) |

## 6. A weekly rhythm once all tracks are done
> **In one line:** keep everything warm with a small, fixed weekly routine instead of cramming before interviews.
>
> **Picture:** watering a whole garden a little each week instead of flooding one bed a month.

| Day | Activity |
|---|---|
| Monday | 20 flashcards across all tracks (the reviews due in the [master deck schedule](grand-revision/spaced-repetition-schedule.md)); one Java DSA practice problem |
| Tuesday | one backend scenario and one system design scenario, aloud |
| Wednesday | one system design mock round (requirements and estimates) |
| Thursday | one AI engineering and one cloud scenario, aloud; 10 Python flashcards; 10 frontend flashcards |
| Friday | one weak spot from each track, aloud; one LLD problem redesigned from memory in 30 minutes |
| Weekend | one full mock from any track, timed, every other week, or one [full mock loop day](grand-revision/mock-loops/INDEX.md) with all six rounds |

## 7. Portfolio projects and interview kit
> **In one line:** three step-by-step capstone builds that tie the six tracks together, and a playbook for turning them into a Java backend job.
>
> **Picture:** the building's roof garden and its front door: what you show visitors, and how you walk out to the world.

| Folder | Index | Contents | Runnable programs | Markdown files | Lines |
|---|---|---|---|---|---|
| Portfolio projects | [projects/INDEX.md](projects/INDEX.md) | [URL shortener](projects/01-url-shortener.md) (Spring Boot, PostgreSQL, Redis, rate limiting, Docker, CI); [e-commerce microservices](projects/02-ecommerce-microservices.md) (Kafka, outbox, saga, Resilience4j, JWT, observability, Kubernetes); [AI documentation assistant](projects/03-ai-doc-assistant.md) (Spring AI, pgvector, hybrid search, guardrails, evaluation) | 16 Java simulations (JWT signature matches the RFC 7515 A.1 test vector) and 2 SQLite examples | 4 | 4,561 |
| Interview kit | [interview-kit/INDEX.md](interview-kit/INDEX.md) | introduction, experience story (support work in confidential-safe terms), 20-question STAR bank with a good versus weak answer and follow-up probes for every question, coding-round approach with worked examples, thinking aloud, negotiation, 90-day job-switch plan, resume checklist, 150 rapid-fire questions (100 Java and Spring plus 50 on SQL, system design, Docker and Kubernetes, and AI), each with a 2-to-3-line explanation and a gotcha, and two written mock transcripts ([coding round](interview-kit/10-mock-coding-round.md), [Spring backend round](interview-kit/11-mock-backend-round.md)) with feedback notes | 8 Java programs and 1 Python program, each run and its output pasted | 12 | 4,806 |
| | **Total** | | 24 Java, 1 Python, 2 SQL | **16** | **9,367** |

Each project guide has the same twelve sections: words, requirements, a mermaid architecture diagram, data model, API contract, milestones split into steps (goal, code, how to test, common errors and fixes, links to the Day notes that teach it), testing strategy, deployment, a README template, an interview section (STAR story, trade-offs, 15 follow-up questions with answers), 14 scenarios and a checklist. Code that needs Spring, databases, Kafka, Docker, Kubernetes or a model API is marked "not run"; the pure-Java core of each project was run on JDK 21 and its real output pasted. Counts taken 2026-12-05.

## 8. Grand revision
> **In one line:** one place to revise all eight tracks together: a master flashcard deck with a spaced-repetition plan, six full mock interview days, and one-page sheets for the night before.
>
> **Picture:** the final rehearsal before opening night, with the whole cast on stage at once.

| Part | Link | Contents |
|---|---|---|
| Master deck | [master-flashcards.md](grand-revision/master-flashcards.md) | 2,928 cards merged from every track's flashcards and the SQL problem bank (2,959 before merging 31 repeated questions, keeping every different answer), each tagged with track, day and review session, in study-path order |
| Schedule and tracker | [schedule](grand-revision/spaced-repetition-schedule.md), [printable tracker](grand-revision/progress-tracker.md), [CSV](grand-revision/progress-tracker.csv) | 67 sessions of about 40 to 60 cards, each reviewed 1, 3, 7, 14 and 30 days after learning; a 97-day plan with checkbox columns |
| Mock loops | [mock-loops/INDEX.md](grand-revision/mock-loops/INDEX.md) | 6 loop days (fresher campus, junior startup, SDE-1 e-commerce, SDE-1 fintech, SDE-2 SaaS, SDE-2 large tech), each with DSA, LLD, system design, Spring and backend, SQL and behavioral rounds as dialogue with model answers, a rubric per round and a scorecard; 24 Java programs, 18 SQL blocks and 6 Python estimation blocks run with real output |
| Quick glance | [quick-glance/INDEX.md](grand-revision/quick-glance/INDEX.md) | 8 one-page sheets, one per track, for the night before an interview |

Counts taken 2026-12-05. Java was compiled and run with JDK 21, SQL ran on the practice shop database in SQLite, Python on python3 with the standard library; Spring code is marked "not run".

---

**Start here:** [Java DSA + core Java](java-dsa/INDEX.md), or jump to the track you need from the table in section 1. When you are ready to build and apply, go to the [portfolio projects](projects/INDEX.md) and the [interview kit](interview-kit/INDEX.md); to keep everything fresh and rehearse full loops, use the [grand revision](grand-revision/INDEX.md).
