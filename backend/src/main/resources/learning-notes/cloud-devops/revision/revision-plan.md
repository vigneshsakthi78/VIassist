# Cloud and DevOps Revision Plan

**Goal:** turn fourteen days of notes into knowledge you can use under pressure: a 14-day revision schedule that re-reads each block, re-runs the practice sets, takes the four quizzes and four mocks, and keeps coming back to whatever you got wrong. About 60 to 90 minutes a day.

## 1. What you have
> **In one line:** fourteen notes with practice sets, plus a revision kit: quizzes, mocks, a master sheet, a scenario bank, flashcards and weak spots.
>
> **Picture:** a full toolbox: the plan only says which tool to pick up each day.

| Tool | What it's for | Size |
|---|---|---|
| [Day notes and practice sets](../INDEX.md) | learning and exact practice | 14 notes, 14 practice sets |
| [Quiz 1](quiz-01.md), [Quiz 2](quiz-02.md), [Quiz 3](quiz-03.md), [Quiz 4](quiz-04.md) | checking one block at a time | 26 questions each |
| [Mock 1](mock-01.md), [Mock 2](mock-02.md), [Mock 3](mock-03.md), [Mock 4](mock-04.md) | 60-minute interview rehearsals on new problems | 6 rounds each |
| [Master sheet](cloud-devops-master-sheet.md) | the whole track on a few pages | one block per day plus numbers, commands, decisions |
| [Scenario bank](cloud-devops-scenarios.md) | answering situations out loud | 210 scenarios |
| [Flashcards](flashcards.md) | daily recall | 210 cards |
| [Weak spots](weak-spots.md) | the easily confused ideas | 58 entries, growing with your misses |

## 2. The daily routine
> **In one line:** every session has the same four parts: recall, re-learn, practise, and record the misses.
>
> **Picture:** a gym routine: warm-up, main lift, accessory work, and a note in the logbook.

1. **Warm-up (10 minutes):** 15 flashcards from earlier days, answered aloud before turning them over. Missed cards go into tomorrow's set.
2. **Main block (30 to 45 minutes):** the day's reading or quiz or mock from the table below. Read the quick revision first, then only the sections you can't explain.
3. **Practice (20 minutes):** redo two Part C problems from the day's practice set without looking, run your version with JDK 21, and compare with the solution's output; or answer ten scenarios from the bank aloud.
4. **Log (5 minutes):** add every miss to [weak-spots.md](weak-spots.md) (rule, picture, example) or as a new flashcard, and tick the day below.

## 3. The 14-day schedule
> **In one line:** four blocks of reading with a quiz at the end of each, then mocks, then a final sweep of everything you got wrong.
>
> **Picture:** a route with a checkpoint after each leg and a lap of honour at the end.

| Day | Main block | Practice | Done |
|---|---|---|---|
| 1 | Re-read Days [1](../day-01-linux-essentials.md) and [2](../day-02-git-deep-dive.md) (quick revision, then weak sections) | Day 1 and 2 practice sets: one Part C each | |
| 2 | Re-read Days [3](../day-03-networking-for-developers.md) and [4](../day-04-docker-fundamentals.md) | Day 3 and 4 practice sets: one Part C each; scenarios S029 to S056 (pick ten) | |
| 3 | [Quiz 1](quiz-01.md), then fix every miss | scenarios from your weakest of Days 1–4 | |
| 4 | Re-read Days [5](../day-05-docker-compose-and-security.md) and [6](../day-06-kubernetes-core.md) | Day 5 and 6 practice sets | |
| 5 | Re-read Days [7](../day-07-kubernetes-in-production.md) and [8](../day-08-ci-cd.md) | Day 7 and 8 practice sets; scenarios S085 to S112 (pick ten) | |
| 6 | [Quiz 2](quiz-02.md), then fix every miss | scenarios from your weakest of Days 5–8 | |
| 7 | Re-read Days [9](../day-09-aws-cloud-fundamentals.md), [10](../day-10-serverless-and-managed-services.md) and [11](../day-11-infrastructure-as-code.md) | one Part C from each practice set | |
| 8 | [Quiz 3](quiz-03.md), then fix every miss | scenarios S113 to S154 (pick ten) | |
| 9 | Re-read Days [12](../day-12-observability.md), [13](../day-13-cost-security-reliability.md) and [14](../day-14-spring-boot-end-to-end.md) | one Part C from each practice set | |
| 10 | [Quiz 4](quiz-04.md), then fix every miss | scenarios S155 to S196 (pick ten) | |
| 11 | [Mock 1](mock-01.md) (VMs to Kubernetes), timed | cross-day scenarios S197 to S210 | |
| 12 | [Mock 2](mock-02.md) (slow checkout), timed | redo the Day 7 and Day 14 practice Part A numbers | |
| 13 | [Mock 3](mock-03.md) (multi-Region DR) and [Mock 4](mock-04.md) (serverless pipeline), timed | weak spots: every entry, aloud | |
| 14 | [Master sheet](cloud-devops-master-sheet.md) end to end; retake the quiz you scored lowest on | 20 random scenarios; final flashcard sweep | |

If a quiz score is below 16, insert a repeat day for that block before moving on; if a mock round scores 0, redo that round the next day before the next mock.

## 4. Spaced repetition for flashcards
> **In one line:** see a card again after 1, 3, 7 and 14 days if you got it right, and tomorrow if you didn't.
>
> **Picture:** watering plants: often when they're new, less often once they've rooted.

| Result | Next time you see the card |
|---|---|
| Wrong | tomorrow |
| Right once | in 3 days |
| Right twice | in 7 days |
| Right three times | in 14 days, then monthly |

Keep a simple tally next to each card heading in your own copy, or a three-box system (today, this week, later) on paper.

## 5. How to use the weak spots
> **In one line:** a weak spot is a pair of ideas you mix up; you fix it by saying the rule, the picture and the example from memory.
>
> **Picture:** the corrections page at the back of a language learner's notebook.

- Read three weak-spot entries a day, covering the example, and say it before uncovering it.
- When a quiz or scenario answer goes wrong, find the matching entry; if none exists, write one in the same format (`## N. ⚠️ title`, the one-line rule, the picture, an example with a link to the note).
- Before an interview, read every entry once; they are the questions you are most likely to get wrong.

## 6. The day before an interview
> **In one line:** no new material: the master sheet, the weak spots, one mock round aloud, and sleep.
>
> **Picture:** an athlete's last light jog before race day.

1. Read the [master sheet](cloud-devops-master-sheet.md) (30 minutes).
2. Read every [weak spot](weak-spots.md) aloud (20 minutes).
3. Do Round 2 (requirements and estimates) of one mock aloud, timed (10 minutes).
4. Answer ten random scenarios aloud (15 minutes).
5. Prepare two stories from your own experience: one incident you handled and one deployment or pipeline you improved, each told as situation, actions, numbers, result.

## 7. Track progress
> **In one line:** write down scores so you can see whether the plan is working and where to go back.
>
> **Picture:** a training log with a line for every session.

| Check | First score | Retake score |
|---|---|---|
| Quiz 1 (Days 1–4) | | |
| Quiz 2 (Days 5–8) | | |
| Quiz 3 (Days 9–11) | | |
| Quiz 4 (Days 12–14) | | |
| Mock 1 (of 12) | | |
| Mock 2 (of 12) | | |
| Mock 3 (of 12) | | |
| Mock 4 (of 12) | | |
| Scenarios right (of 210) | | |

Ready means: every quiz at 22 or more, every mock at 10 or more, and at least 170 of the 210 scenarios right.

---

**Next:** start with Day 1 of the schedule above, or go back to the [track index](../INDEX.md) and the [learning-notes map](../../README.md).
