# Backend 15-Day Revision Plan (Days 1–22, with the Spring Boot track in focus)

**Goal:** revise the whole backend track in 15 sessions of 60 to 90 minutes, so that by the last day you can take every quiz and mock closed-book and answer any scenario from evidence. The plan reuses what already exists: the day notes, practice sets, [quizzes](quiz-01.md), [mocks](mock-01.md), the [Spring Boot master page](spring-boot-master-revision.md), the [scenario bank](spring-boot-scenarios.md) (130 scenarios, areas A–O), [flashcards](flashcards.md) and [weak spots](weak-spots.md) (90 entries).

## 1. How each session works
> **In one line:** every session has the same five steps: re-test yesterday's misses, reread one summary, solve practice problems by hand, answer scenarios out loud, and write down today's misses.
>
> **Picture:** a gym routine: warm-up, the main lift, accessory work, a cool-down, and a notebook so next week starts where this one ended.

| Step | Time | What to do |
|---|---|---|
| 1. Re-test | 10 min | redo the misses scheduled for today (section 3), closed-book |
| 2. Reread | 15 min | the day notes' "Quick revision" and "Every-corner checklist", then the matching section of the master page |
| 3. Practice | 30–40 min | the practice problems listed for the day: write the code by hand first, then run the solution file |
| 4. Scenarios | 10–15 min | the listed scenario-bank areas: say evidence → cause → fix → prevention out loud, then compare |
| 5. Log | 5 min | write each miss as a flashcard or a weak spot, and schedule it (section 3) |

Rules: no peeking before answering; a miss counts even if you were "almost right"; on quiz and mock days, score yourself with the sheet in the file.

## 2. The 15 days
> **In one line:** days 1–4 cover data, days 5–7 the web and Spring's core, days 8–11 the Spring Boot core, days 12–14 production, and day 15 is a final full mock and review.
>
> **Picture:** climbing a hill in stages: each camp is a little higher, and you look back over the whole path from the top.

| Day | Topics (backend days) | Practice | Scenarios | Test |
|---|---|---|---|---|
| 1 | SQL basics, joins and subqueries (1, 2) | Day 1 P01–P05, Day 2 P01–P05 | — | flashcards for Days 1–2 |
| 2 | Indexes and B-trees, transactions and isolation (3, 4) | Day 3 P01–P05, Day 4 P01–P05 | F1–F3 | weak spots for Days 3–4 |
| 3 | JDBC (5) | Day 5 P01–P10 | F4–F7 | [Quiz 1](quiz-01.md) |
| 4 | Review of Days 1–5 | redo every Quiz 1 miss | — | [Mock 1](mock-01.md) |
| 5 | How the web works, a REST API by hand (6, 7) | Day 6 P01–P05, Day 7 P01–P05 | D1–D3 | flashcards for Days 6–7 |
| 6 | Maven and Gradle, IoC and DI (8, 9) | Day 8 P01–P05, Day 9 P01–P10 | A1–A7, B1–B4 | master page sections 3, 5 |
| 7 | The MVC request flow (10) | Day 10 P01–P10 | D4–D7 | [Quiz 2](quiz-02.md), then [Mock 2](mock-02.md) |
| 8 | Boot configuration, beans and proxies (11, 12) | Day 11 P01–P07, Day 12 P01–P05 | B5–B7, C1–C7 | master page section 4 |
| 9 | Validation and errors, JPA and transactions (13, 14) | Day 13 P01–P05, Day 14 P01–P10 | E1–E9 | master page sections 6, 7 |
| 10 | REST best practices (15) | Day 15 P01–P10 | D1–D7 (again, faster) | master page section 8 |
| 11 | Security (16) | Day 16 P01–P10 | I1–I8 | [Quiz 3](quiz-03.md), then [Mock 3](mock-03.md) |
| 12 | Testing, actuator and logging (17, 18) | Day 17 P01–P05, Day 18 P01–P05 | N1–N8, O1–O9 | master page sections 10, 11 |
| 13 | Caching, async, scheduling, events, microservices, Kafka (19, 20) | Day 19 P01–P05, Day 20 P01–P05 | J1–J8, K1–K8, L1–L11, M1–M11 | master page sections 12, 13 |
| 14 | Docker and deployment, the production master sheet (21, 22) | Day 21 P01–P10, Day 22 P01–P10 | G1–G9, H1–H7, N9–N15 | [Quiz 4](quiz-04.md) |
| 15 | Final review | redo the three problems you found hardest | the P lookup table of the bank: name the scenario for each symptom | [Mock 4](mock-04.md), then the whole master page |

On a busy day, do only steps 1 and 4 (re-test and scenarios): 25 minutes keeps the chain unbroken.

## 3. How it works inside: when to re-test a miss
> **In one line:** a miss is re-tested 1, 3 and 7 days after you make it, and it's retired after three clean answers in a row; anything scheduled past day 15 goes into the final day.
>
> **Picture:** watering a new plant: every day at first, then every few days, then once a week, until its roots hold on their own.

This program prints the re-test calendar for misses made on the quiz and mock days, so you know in advance which days will be heavier:

```java
import java.util.*;                                                             // maps and lists

public class ReviewSchedule {                                                   // spaced re-tests inside a 15-day plan
    public static void main(String[] args) {                                    // entry point
        Map<Integer, String> tests = new LinkedHashMap<>();                      // plan day -> what is taken that day
        tests.put(3, "Quiz 1"); tests.put(4, "Mock 1"); tests.put(7, "Quiz 2 + Mock 2"); // data and web
        tests.put(11, "Quiz 3 + Mock 3"); tests.put(14, "Quiz 4");             // Spring Boot core and production
        int[] gaps = {1, 3, 7};                                                 // re-test after 1, 3 and 7 days
        Map<Integer, Set<String>> calendar = new TreeMap<>();                    // day -> re-tests due (no duplicates)
        for (var t : tests.entrySet())                                          // each test day
            for (int g : gaps) calendar.computeIfAbsent(Math.min(15, t.getKey() + g), d -> new LinkedHashSet<>()).add(t.getValue() + " misses"); // capped at day 15
        calendar.forEach((day, due) -> System.out.println("day " + day + ": re-test " + String.join(", ", due))); // print the calendar
    }                                                                           // end main
}                                                                               // end class
```

```text
day 4: re-test Quiz 1 misses
day 5: re-test Mock 1 misses
day 6: re-test Quiz 1 misses
day 7: re-test Mock 1 misses
day 8: re-test Quiz 2 + Mock 2 misses
day 10: re-test Quiz 1 misses, Quiz 2 + Mock 2 misses
day 11: re-test Mock 1 misses
day 12: re-test Quiz 3 + Mock 3 misses
day 14: re-test Quiz 2 + Mock 2 misses, Quiz 3 + Mock 3 misses
day 15: re-test Quiz 3 + Mock 3 misses, Quiz 4 misses
```

Day 15 collects everything still open, which is why it's a review day and not a new-topic day.

## 4. Tracking progress
> **In one line:** keep one line per session with the score, the misses and the next re-test, so progress (and the weak areas) are visible at a glance.
>
> **Picture:** a runner's training log: the numbers matter less than the trend.

Copy this table into your own notes and fill one row per session:

| Plan day | Date | Practice solved / attempted | Quiz or mock score | Misses (flashcard or weak-spot numbers) | Re-test on |
|---|---|---|---|---|---|
| 1 | | / | — | | |
| 3 | | / | Quiz 1: … / 38 | | |
| 7 | | / | Quiz 2: … / 30, Mock 2: … / 12 | | |
| 11 | | / | Quiz 3: … / 31, Mock 3: … / 12 | | |
| 14 | | / | Quiz 4: … / 30 | | |
| 15 | | / | Mock 4: … / 12 | | |

**Ready for interviews when:** every quiz is at or above its "ready" line, every mock scores 10+, and you can answer any 10 random scenarios from the bank in under two minutes each.

## 5. Every-corner checklist for the plan
> **In one line:** a few habits decide whether a revision plan works; check them at the end of each week.
>
> **Picture:** checking the tyres and oil every weekend rather than waiting for a warning light.

- [ ] Answers are written or spoken **before** opening the solution, every time.
- [ ] Every miss became a flashcard or a weak spot with a re-test date.
- [ ] Code is retyped by hand at least once per day, and run with `java File.java`.
- [ ] Scenarios are answered in the order evidence → cause → fix → prevention.
- [ ] Quizzes and mocks are taken closed-book, timed, and scored with their sheets.
- [ ] A skipped day is made up by doubling steps 1 and 4 the next day, not by skipping re-tests.

## 6. Quick revision
> **In one line:** five steps a day, re-test misses at +1, +3 and +7 days, a quiz every three or four days, and a mock after each quiz.
>
> **Picture:** a timetable pinned above the desk: no decisions to make each morning, just the next row.

- Same five steps every session: re-test, reread, practice, scenarios, log.
- Data on days 1–4, web and Spring core on days 5–7, Spring Boot core on days 8–11, production on days 12–14, a final review on day 15.
- Misses: re-test after 1, 3 and 7 days; retire after three clean answers.
- Use the [master page](spring-boot-master-revision.md) as the daily summary and the [scenario bank](spring-boot-scenarios.md) for speaking practice.
