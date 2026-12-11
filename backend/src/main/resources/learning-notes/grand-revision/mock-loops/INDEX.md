# Mock interview loops

Six full-day loops, each with six rounds written as dialogue, model answers and a scoring rubric per round, from fresher to SDE-2. Every Java solution with a `main` and every SQL query was run by the checker and the outputs shown are real; Spring code is marked "not run". Back to the [grand revision index](../INDEX.md).

## The six loops
> **In one line:** one row per loop; difficulty rises from Day 1 to Day 6.
>
> **Picture:** six steps of a staircase, each a little higher.

| Day | Level | Company style | DSA | LLD | System design | Spring and backend | SQL | Behavioral | Lines |
|---|---|---|---|---|---|---|---|---|---|
| [1](day-1-fresher-campus.md) | Fresher | campus drive (services or product company) | brackets with a stack, two-sum | library system | URL shortener basics | DI, layers, DTOs, status codes | GROUP BY, LEFT JOIN, NOT IN trap | introduction, bug story, disagreement | 523 |
| [2](day-2-junior-startup.md) | Fresher to junior | product startup | longest unique substring, merge intervals | vending machine state machine | rate limiter | validation, ProblemDetail, 409 | HAVING, NULL groups, anti-join | learning fast, a mistake, ambiguity | 481 |
| [3](day-3-sde1-ecommerce.md) | SDE-1 | e-commerce | top-k heap, LRU cache | cart pricing rules | catalog and search | N+1, proxies, @Transactional | window functions | ownership, deadline, feedback | 472 |
| [4](day-4-sde1-fintech.md) | SDE-1 to SDE-2 | fintech | islands BFS, course order | expense sharing | payment system | idempotency keys, @Version, isolation | self-join, DENSE_RANK, percent of total | disagreement, incident, pressure | 488 |
| [5](day-5-sde2-saas.md) | SDE-2 | B2B SaaS | Dijkstra, window maximum | thread-safe rate limiter library | notification system | timeouts, retries, circuit breaker, @Async | query plans, index order, LAG | influence, mentoring, trade-offs | 454 |
| [6](day-6-sde2-bigtech.md) | SDE-2 (hardest) | large technology company | running median, meeting rooms | job scheduler (machine coding) | news feed | outbox, idempotent consumer, ordering, shutdown | recursive CTE, gaps and islands | cross-team conflict, failure, motivation (bar raiser) | 462 |

## How to run a mock day
> **In one line:** treat it like the real thing: timed, out loud, and scored.
>
> **Picture:** a dress rehearsal with the full costume.

1. Block a day (or two evenings). Set a timer for each round.
2. Hide the "You" lines (fold the page or scroll slowly), answer out loud, write code in an editor without autocomplete.
3. Compare with the model answer, then score each rubric signal 1, 3 or 5 honestly.
4. Fill in the scorecard at the end of the day; write down the single weakest signal.
5. Before the next mock day, revise that signal using the linked notes and the [master flashcards](../master-flashcards.md).
6. Repeat a loop after two weeks; the scores should rise.

## Levels at a glance
> **In one line:** what changes between fresher and SDE-2 expectations.
>
> **Picture:** the same football match, refereed more strictly at each level.

| Signal | Fresher | SDE-1 | SDE-2 |
|---|---|---|---|
| DSA | one easy problem plus a follow-up, with hints allowed | two medium problems | two medium-to-hard problems, clean and fast |
| LLD | classes and responsibilities | patterns and extensibility | concurrency, testability, durability |
| System design | the parts and one trade-off | a domain design with numbers | large scale, failure modes, depth under probing |
| Backend | layers, DI, HTTP | JPA, transactions, proxies | resilience, messaging, operations |
| SQL | joins and grouping | window functions | plans, indexes, recursive queries |
| Behavioral | a clear story | ownership | influence across teams, mentoring, judgement |
