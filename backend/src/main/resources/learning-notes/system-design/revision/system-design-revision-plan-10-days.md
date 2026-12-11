# System Design 10-Day Revision Plan (Days 1–19)

**Goal:** revise the whole system design track in 10 sessions of 60 to 90 minutes, so that by the last day you can take every quiz and mock closed-book and answer any scenario from evidence. The plan reuses what already exists: the day notes and their practice sets (each has Part A estimates A1–A3, Part B designs B1–B2 and Part C Java simulations C1–C5), the [quizzes](quiz-01.md), the [mocks](mock-01.md), the [master sheet](system-design-master-sheet.md), the [scenario bank](system-design-scenarios.md) (113 scenarios, areas A–K), the [flashcards](flashcards.md) and the [weak spots](weak-spots.md).

## 1. How each session works
> **In one line:** every session has the same five steps: re-test earlier misses, reread one summary, solve practice problems by hand, answer scenarios out loud, and write down today's misses.
>
> **Picture:** a gym routine: warm-up, the main lift, accessory work, a cool-down, and a notebook so next week starts where this one ended.

| Step | Time | What to do |
|---|---|---|
| 1. Re-test | 10 min | redo the misses scheduled for today (section 3), closed-book |
| 2. Reread | 15 min | the day notes' "Quick revision" and checklist, then the matching section of the master sheet |
| 3. Practice | 30–40 min | the practice problems listed for the day: estimates and designs on paper first, then the Java simulations |
| 4. Scenarios | 10–15 min | the listed scenario-bank entries: say evidence → cause → fix → prevention out loud, then compare |
| 5. Log | 5 min | write each miss as a flashcard or a weak spot, and schedule it (section 3) |

Rules: no peeking before answering; a miss counts even if you were "almost right"; on quiz and mock days, score yourself with the sheet in the file and keep to the time plan.

## 2. The 10 days
> **In one line:** days 1–4 cover the concepts, days 5–9 the classic designs and mocks, and day 10 is a final review of everything still open.
>
> **Picture:** climbing a hill in stages: each camp is a little higher, and you look back over the whole path from the top.

| Day | Topics (system design days) | Practice | Scenarios | Test |
|---|---|---|---|---|
| 1 | Method and estimation, scaling, caching ([1](../day-01-interview-approach-and-estimation.md), [2](../day-02-scalability-basics.md), [3](../day-03-caching.md)) | A1–A3 of Days 1–3; C1–C2 of Days 2–3 | A1–A8, B1–B9, C1–C5 | master sheet sections 2–4 |
| 2 | Databases at scale, consistency ([4](../day-04-databases-at-scale.md), [5](../day-05-cap-pacelc-consistency.md)) | A1–A3, B1, C1–C3 of Days 4–5 | C6–C10, D1–D10, E1–E9 | [Quiz 1](quiz-01.md) |
| 3 | Queues and events, rate limiting ([6](../day-06-message-queues-event-driven.md), [7](../day-07-rate-limiting.md)) | A1–A3, B1, C1–C3 of Days 6–7 | F1–F10, G1–G4 | flashcards for Days 6–7 |
| 4 | APIs and gateways, observability and reliability ([8](../day-08-api-design-gateway-auth.md), [9](../day-09-observability-reliability.md)) | A1–A3, B1, C1–C3 of Days 8–9 | G5–G9, H1–H10 | [Quiz 2](quiz-02.md) |
| 5 | URL shortener, rate limiter service, chat ([10](../day-10-url-shortener.md), [11](../day-11-rate-limiter-service.md), [12](../day-12-chat-app.md)) | B1 and C1–C3 of Days 10–12 | I1–I10 | draw each design from memory in 10 min |
| 6 | News feed, notifications ([13](../day-13-news-feed.md), [14](../day-14-notification-system.md)) | B1–B2 and C1–C3 of Days 13–14 | I11–I15 | [Quiz 3](quiz-03.md), then [Mock 1](mock-01.md) (crawler) |
| 7 | File storage, ride sharing ([15](../day-15-file-storage.md), [16](../day-16-ride-sharing.md)) | B1 and C1–C3 of Days 15–16 | J1–J7 | [Mock 2](mock-02.md) (video) |
| 8 | Payments, search autocomplete ([17](../day-17-payment-system.md), [18](../day-18-search-autocomplete.md)) | B1 and C1–C3 of Days 17–18 | J8–J13 | [Mock 3](mock-03.md) (tickets) |
| 9 | Job scheduler, the master sheet ([19](../day-19-distributed-job-scheduler.md)) | B1 and C1–C5 of Day 19 | J14–J15, K1–K8 | [Quiz 4](quiz-04.md), then [Mock 4](mock-04.md) (monitoring) |
| 10 | Final review | every open weak spot; redo the lowest-scoring mock | 10 random scenarios, one from each area A–J | the whole [master sheet](system-design-master-sheet.md) out loud |

**Short on time?** Do steps 1, 2 and 4 only (about 40 minutes) and move the practice problems to the weekend. Never skip the quiz and mock days: they show what to revise.

## 3. How it works inside: when to re-test a miss
> **In one line:** a miss is re-tested 1, 3 and 7 days after you make it, and it is retired after three clean answers in a row; anything scheduled past day 10 goes into the final day.
>
> **Picture:** watering a new plant: every day at first, then every few days, then once a week, until its roots hold on their own.

This program prints the re-test calendar for misses made on the quiz and mock days, so you know in advance which days will be heavier:

```java
import java.util.*;                                                             // maps and sets

public class ReviewSchedule10 {                                                 // spaced re-tests inside a 10-day plan
    public static void main(String[] args) {                                    // entry point
        Map<Integer, String> tests = new LinkedHashMap<>();                     // plan day -> what is taken that day
        tests.put(2, "Quiz 1"); tests.put(4, "Quiz 2"); tests.put(6, "Quiz 3 + Mock 1"); // concepts and first designs
        tests.put(7, "Mock 2"); tests.put(8, "Mock 3"); tests.put(9, "Quiz 4 + Mock 4"); // designs and mocks
        int[] gaps = {1, 3, 7};                                                 // re-test after 1, 3 and 7 days
        Map<Integer, Set<String>> calendar = new TreeMap<>();                   // day -> re-tests due (no duplicates)
        for (var t : tests.entrySet())                                          // each test day
            for (int g : gaps) calendar.computeIfAbsent(Math.min(10, t.getKey() + g), d -> new LinkedHashSet<>()).add(t.getValue() + " misses"); // capped at day 10
        calendar.forEach((day, due) -> System.out.println("day " + day + ": re-test " + String.join(", ", due))); // print the calendar
    }                                                                           // end main
}                                                                               // end class
```

```text
day 3: re-test Quiz 1 misses
day 5: re-test Quiz 1 misses, Quiz 2 misses
day 7: re-test Quiz 2 misses, Quiz 3 + Mock 1 misses
day 8: re-test Mock 2 misses
day 9: re-test Quiz 1 misses, Quiz 3 + Mock 1 misses, Mock 3 misses
day 10: re-test Quiz 2 misses, Quiz 3 + Mock 1 misses, Mock 2 misses, Mock 3 misses, Quiz 4 + Mock 4 misses
```

Days 9 and 10 are the heaviest, which is why day 10 has no new topic.

## 4. Tracking progress
> **In one line:** keep one line per session with the date, the scores and the misses, so you can see the trend and the topics that keep coming back.
>
> **Picture:** a training log on the fridge door: dates, weights, and a circle around the bad days.

Copy this table into your own notes and fill one row per session:

| Plan day | Date | Quiz / mock score | Scenarios right | New misses | Misses retired |
|---|---|---|---|---|---|
| 1 | | — | / 22 | | |
| 2 | | Quiz 1: / 34 | / 24 | | |
| … | | | | | |

**Targets:** each quiz 28+ of 34; each mock 10+ of 12; scenarios answered with evidence first 9 times in 10; weak spots shrinking after day 6.

## 5. Every-corner checklist for the plan
> **In one line:** before day 10 ends, every box below should be ticked.
>
> **Picture:** the final walk-through before handing back the keys of a rented flat.

- [ ] All four quizzes taken closed-book, misses logged?
- [ ] All four mocks taken against the clock, scorecards filled?
- [ ] Each of the ten classic designs drawn from memory in 10 minutes?
- [ ] At least 60 of the 113 scenarios answered out loud?
- [ ] The numbers in master sheet section 3 recited without looking?
- [ ] Every weak spot re-tested at least twice?
- [ ] Each pattern in master sheet section 6 explained with two examples?
- [ ] One mock redone a second time with a higher score?

## 6. Quick revision
> **In one line:** the whole plan in eight lines.
>
> **Picture:** the sticky note on the laptop lid.

- 10 sessions, 60–90 minutes, five steps each: re-test, reread, practise, scenarios, log.
- Days 1–4 concepts; days 5–9 designs and mocks; day 10 review.
- Quizzes on days 2, 4, 6, 9; mocks on days 6, 7, 8, 9.
- Re-test misses after 1, 3 and 7 days; retire after three clean answers.
- Scenarios: evidence → cause → fix → prevent, out loud, two minutes each.
- Draw each design from memory before reading its note.
- Log every miss the same day.
- Day 10: weak spots, the lowest mock again, and the master sheet out loud.
