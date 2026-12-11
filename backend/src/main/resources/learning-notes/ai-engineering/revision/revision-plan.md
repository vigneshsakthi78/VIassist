# AI Engineering 7-Day Revision Plan (Days 1–14)

**Goal:** revise the whole AI engineering track in 7 sessions of 60 to 90 minutes, so that by the last day you can take every quiz and mock closed-book and answer any scenario from evidence. The plan reuses what already exists: the day notes and their practice sets (each has Part A numbers exercises A1–A3, Part B design exercises B1–B2 and Part C Java simulations C1–C4), the [quizzes](quiz-01.md), the [mocks](mock-01.md), the [master sheet](ai-engineering-master-sheet.md), the [scenario bank](ai-engineering-scenarios.md) (106 scenarios, areas A–L), the [flashcards](flashcards.md) and the [weak spots](weak-spots.md).

## 1. How each session works
> **In one line:** every session has the same five steps: re-test earlier misses, reread one summary, solve practice problems by hand, answer scenarios out loud, and write down today's misses.
>
> **Picture:** a gym routine: warm-up, the main lift, accessory work, a cool-down, and a notebook so next week starts where this one ended.

| Step | Time | What to do |
|---|---|---|
| 1. Re-test | 10 min | redo the misses scheduled for today (Section 3), closed-book |
| 2. Summary | 10 min | read the day notes' quick revision and the matching master sheet section, then say the points out loud |
| 3. Practice | 30–40 min | one Part A exercise and two Part C simulations per day note, by hand first, then run the solution |
| 4. Scenarios | 10–15 min | the listed scenario areas: cover the answer and say the investigation order |
| 5. Write misses | 5 min | each miss becomes a flashcard or a weak spot, dated today |

**Rule:** if you get stuck for more than 10 minutes, read the day note's section, close it, and try again; never copy a solution.

## 2. The 7 days
> **In one line:** two or three day notes per session, a quiz every second session, mocks from day 4 on, and day 7 kept light for re-tests.
>
> **Picture:** a training plan before a race: build up steadily, then taper.

| Day | Topics (AI engineering days) | Practice | Scenarios | Test |
|---|---|---|---|---|
| 1 | [1](../day-01-what-ai-ml-llms-are.md) LLM basics, [2](../day-02-how-llms-generate-text.md) generation | [P1](../day-01-practice-problems.md), [P2](../day-02-practice-problems.md) | A | none |
| 2 | [3](../day-03-prompt-engineering.md) prompts, [4](../day-04-calling-llm-apis-from-java.md) API calls | [P3](../day-03-practice-problems.md), [P4](../day-04-practice-problems.md) | B, C | [Quiz 1](quiz-01.md) |
| 3 | [5](../day-05-embeddings-and-similarity.md) embeddings, [6](../day-06-vector-databases-and-ann.md) vector search | [P5](../day-05-practice-problems.md), [P6](../day-06-practice-problems.md) | D | none |
| 4 | [7](../day-07-rag-end-to-end.md) RAG, [8](../day-08-rag-quality.md) RAG quality | [P7](../day-07-practice-problems.md), [P8](../day-08-practice-problems.md) | E, F | [Quiz 2](quiz-02.md), [Mock 2](mock-02.md) |
| 5 | [9](../day-09-spring-ai-concepts.md) Spring AI, [10](../day-10-tool-calling-and-agents.md) tools, [11](../day-11-mcp-basics.md) MCP | [P9](../day-09-practice-problems.md), [P10](../day-10-practice-problems.md), [P11](../day-11-practice-problems.md) | G, H, I | [Quiz 3](quiz-03.md), [Mock 4](mock-04.md) |
| 6 | [12](../day-12-guardrails-security-production.md) guardrails, [13](../day-13-fine-tuning-vs-rag-vs-prompting.md) choosing a lever | [P12](../day-12-practice-problems.md), [P13](../day-13-practice-problems.md) | J, K | [Mock 1](mock-01.md), [Mock 3](mock-03.md) |
| 7 | [14](../day-14-ai-feature-system-design.md) system design, then the [master sheet](ai-engineering-master-sheet.md) end to end | [P14](../day-14-practice-problems.md) | L | [Quiz 4](quiz-04.md) |

Day 5 has three day notes; if it runs long, move [P11](../day-11-practice-problems.md) to day 7.

## 3. How it works inside: when to re-test a miss
> **In one line:** a miss is re-tested 1 and 3 days after you make it inside the plan, and once more a week after the plan ends; it's retired after three clean answers in a row.
>
> **Picture:** watering a new plant: every day at first, then every few days, then once a week, until its roots hold on their own.

This program prints the re-test calendar for misses made on the test days, so you know in advance which days will be heavier:

```java
import java.util.*;                                                             // maps and sets

public class ReviewSchedule7 {                                                  // spaced re-tests inside a 7-day plan
    public static void main(String[] args) {                                    // entry point
        Map<Integer, String> tests = new LinkedHashMap<>();                     // plan day -> what is taken that day
        tests.put(2, "Quiz 1"); tests.put(4, "Quiz 2 + Mock 2");                // first half
        tests.put(5, "Quiz 3 + Mock 4"); tests.put(6, "Mocks 1 and 3"); tests.put(7, "Quiz 4"); // second half
        int[] gaps = {1, 3};                                                    // re-test after 1 and 3 days
        Map<Integer, Set<String>> calendar = new TreeMap<>();                   // day -> re-tests due (no duplicates)
        for (var t : tests.entrySet())                                          // each test day
            for (int g : gaps) {                                                // each gap
                int day = t.getKey() + g;                                       // due day
                int slot = day <= 7 ? day : 14;                                 // past the plan -> the week-after session
                calendar.computeIfAbsent(slot, d -> new LinkedHashSet<>()).add(t.getValue() + " misses"); // add
            }                                                                   // end gaps
        calendar.forEach((day, due) -> System.out.println((day == 14 ? "week after (day 14)" : "day " + day) + ": re-test " + String.join(", ", due))); // print the calendar
    }                                                                           // end main
}                                                                               // end class
```

```text
day 3: re-test Quiz 1 misses
day 5: re-test Quiz 1 misses, Quiz 2 + Mock 2 misses
day 6: re-test Quiz 3 + Mock 4 misses
day 7: re-test Quiz 2 + Mock 2 misses, Mocks 1 and 3 misses
week after (day 14): re-test Quiz 3 + Mock 4 misses, Mocks 1 and 3 misses, Quiz 4 misses
```

Day 7 already has re-tests, so it has only one new topic. Everything that falls past day 7 is done in one session a week after the plan, together with the 7-day re-test of every miss still open.

## 4. Tracking progress
> **In one line:** one row per day with scores and misses, so you can see which area needs another pass.
>
> **Picture:** a training log on the fridge.

| Day | Practice solved (of planned) | Scenarios answered well | Quiz or mock score | New misses | Misses retired |
|---|---|---|---|---|---|
| 1 | … / … | … / 8 | none | … | … |
| 2 | … / … | … / 20 | Quiz 1: … | … | … |
| 3 | … / … | … / 10 | none | … | … |
| 4 | … / … | … / 18 | Quiz 2: …, Mock 2: … / 12 | … | … |
| 5 | … / … | … / 26 | Quiz 3: …, Mock 4: … / 12 | … | … |
| 6 | … / … | … / 16 | Mock 1: … / 12, Mock 3: … / 12 | … | … |
| 7 | … / … | … / 8 | Quiz 4: … | … | … |

**Ready for interviews when:** every quiz scores 22 of 26 or more (its top band), every mock scores 10–12, and no miss is older than a week.

## 5. Every-corner checklist for the plan
> **In one line:** the small things that make a plan work or quietly fail.
>
> **Picture:** packing a bag the night before a trip.

1. **Missed a day?** Don't double up; shift the rest by one day and keep the re-tests on their dates.
2. **A day took over 90 minutes?** Stop after the scenarios; move the leftover practice to day 7.
3. **A quiz score is low?** Redo that quiz's weakest part after rereading the day notes, then retake it at the week-after session.
4. **Running a simulation?** Use JDK 21 only, no libraries or network: `java File.java` runs a single-file program.
5. **Prices and model names changed?** The practice uses stated example prices; check the provider's current page before quoting one in an interview.
6. **Flashcards growing too big?** Retire a card after three clean answers in a row.
7. **The week after:** retake one quiz and one mock closed-book; if both score in the top band, move to maintenance (one scenario area a day).

## 6. Quick revision
> **In one line:** the whole plan in six lines.
>
> **Picture:** the sticky note on the fridge.

- 7 sessions of 60–90 minutes; two or three day notes each.
- Each session: re-test, summary, practice, scenarios, write misses.
- Quizzes on days 2, 4, 5 and 7; mocks on days 4, 5 and 6.
- Misses are re-tested after 1 and 3 days, then a week after the plan.
- Retire a miss after three clean answers.
- Ready when every quiz and mock is in its top band.

---

**Next:** start with day 1: [Day 1 notes](../day-01-what-ai-ml-llms-are.md). Back to the [track index](../INDEX.md).
