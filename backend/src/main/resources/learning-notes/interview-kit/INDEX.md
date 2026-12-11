# Java Backend Interview Kit

**Goal:** a playbook for moving from production support to a Java backend developer role: how to introduce yourself, tell your experience story safely, answer behavioral questions, handle coding rounds, think aloud, negotiate, plan the switch, write the resume, and revise the 100 most common Java and Spring questions.

**Back to:** [README](../README.md) · **Portfolio projects:** [Projects](../projects/INDEX.md)

**Honesty rule for the whole kit:** every [bracketed] placeholder is for a true detail of yours. Model answers are patterns to adapt, not scripts to recite, and never stories to invent.

---

## 1. The files
> **In one line:** eleven playbook pages in the order you will need them.
>
> **Picture:** chapters of a field guide for the job hunt.

| # | File | What it gives you | Runnable code |
|---|---|---|---|
| 1 | [Introducing yourself](01-introduce-yourself.md) | Present, Past, Future, Fit structure; 30-second, 90-second and 2-minute versions | none |
| 2 | [Your experience story](02-experience-story.md) | MACK-DMS / WildFly support work in general, confidential-safe terms; three STAR stories; 12 likely questions | none |
| 3 | [Behavioral STAR bank](03-star-behavioral-bank.md) | 20 questions with model answers; a story-to-question map | none |
| 4 | [Coding round approach](04-coding-round-approach.md) | the seven-step method; a worked problem | sliding window verified against brute force on 20,000 random strings |
| 5 | [Thinking aloud](05-thinking-aloud.md) | phrases per stage; transcript; design and debugging narration | none |
| 6 | [Negotiation](06-negotiation.md) | India-focused offer terms, scripts, counter offers | offer comparison calculator (example figures) |
| 7 | [90-day job-switch plan](07-90-day-job-switch-plan.md) | week-by-week plan linking notes, projects and applications | none |
| 8 | [Resume checklist](08-resume-checklist.md) | section checklist, bullet rewrites, keywords, skeleton | none |
| 9 | [Top 100 rapid-fire](09-top-100-rapid-fire.md) | 150 questions (100 Java and Spring, plus 50 on SQL, system design, Docker and Kubernetes, AI), each with a one-liner, a 2-to-3-line explanation, a gotcha and a link | none |
| 10 | [Mock coding round](10-mock-coding-round.md) | a full 45-minute coding round as a dialogue, with feedback notes | meeting rooms and LRU cache, each verified against a reference |
| 11 | [Mock backend round](11-mock-backend-round.md) | a full Spring and backend round with feedback after every answer and a scorecard | JDK proxy demo of the @Transactional self-invocation trap |

## 2. How the kit connects to the tracks
> **In one line:** each page points into the notes and projects for depth.
>
> **Picture:** signposts from the playbook back to the textbooks.

| Need | Go to |
|---|---|
| DSA practice | [Java DSA problem bank](../java-dsa/problem-bank/INDEX.md) and [mock interviews](../java-dsa/revision/mock-interview-1.md) |
| SQL rounds | [SQL problem bank](../backend/sql-problem-bank/INDEX.md) |
| Spring depth | [Backend index](../backend/INDEX.md) and [Spring Boot scenarios](../backend/revision/spring-boot-scenarios.md) |
| System design rounds | [System design index](../system-design/INDEX.md) |
| LLD rounds | [Low-level design index](../low-level-design/INDEX.md) |
| AI questions | [AI engineering index](../ai-engineering/INDEX.md) |
| DevOps questions | [Cloud and DevOps index](../cloud-devops/INDEX.md) |
| Something to show | [Portfolio projects](../projects/INDEX.md) |

## 3. Interview-week checklist
> **In one line:** what to do in the seven days before an interview.
>
> **Picture:** packing for a trip with a list, not from memory.

| When | Do |
|---|---|
| 7 days before | research the company and product; tailor the resume; pick 3 project details to highlight |
| 5 days before | two timed DSA problems a day out loud; one system design from the tracks |
| 3 days before | rehearse the introduction and 6 STAR stories; prepare 3 questions to ask them |
| 2 days before | rapid-fire misses list; re-read your project READMEs |
| 1 day before | light revision only; test camera, mic and internet; sleep early |
| On the day | arrive or join 10 minutes early; water, pen and paper; resume open |
| After | thank-you note within a day; write down every question asked; update weak spots |

## 4. Questions to ask the interviewer
> **In one line:** good questions show interest and help you judge the job.
>
> **Picture:** you are interviewing them too.

- What would I work on in the first three months?
- How do changes get to production here: reviews, CI, deployment frequency?
- How does the team handle production incidents and on-call?
- What does success look like in this role after a year?
- What is the hardest technical problem the team is facing now?
- How do developers learn and grow here (mentoring, reviews, budget)?

## 5. Scenarios across the whole process
> **In one line:** thirteen situations and which page helps.
>
> **Picture:** a quick index for the moment you need it.

| # | Situation | Use |
|---|---|---|
| 1 | Recruiter call tomorrow | [Introducing yourself](01-introduce-yourself.md) 30-second version, [Negotiation](06-negotiation.md) section 4 |
| 2 | Asked about your current job details | [Your experience story](02-experience-story.md) section 2 |
| 3 | Behavioral round with a manager | [STAR bank](03-star-behavioral-bank.md) |
| 4 | Live coding round | [Coding round approach](04-coding-round-approach.md), [Thinking aloud](05-thinking-aloud.md) |
| 5 | Online assessment link received | [Coding round approach](04-coding-round-approach.md) section 6 |
| 6 | System design round | [System design index](../system-design/INDEX.md) and [Thinking aloud](05-thinking-aloud.md) section 4 |
| 7 | Offer received | [Negotiation](06-negotiation.md) |
| 8 | Starting the job search | [90-day plan](07-90-day-job-switch-plan.md) |
| 9 | No replies to applications | [Resume checklist](08-resume-checklist.md) |
| 10 | Last hour before an interview | [Top 100 rapid-fire](09-top-100-rapid-fire.md) misses list |
| 11 | Asked to present a project | [Projects](../projects/INDEX.md) section 6 and each guide's interview section |
| 12 | Rejected after the final round | ask for feedback; update weak spots; continue the [90-day plan](07-90-day-job-switch-plan.md) |
| 13 | Asked "why development, after support?" | [Your experience story](02-experience-story.md) section 5 |

## 6. A two-week interview sprint using the kit
> **In one line:** when an interview is booked, follow this day-by-day plan.
>
> **Picture:** a training camp before the big match.

| Day | Kit page | Task |
|---|---|---|
| 1 | [Introducing yourself](01-introduce-yourself.md) | record the 90-second version, score with the rubric |
| 2 | [Your experience story](02-experience-story.md) | rehearse the five-minute deep dive |
| 3 | [STAR bank](03-star-behavioral-bank.md) | Q1 to Q10 out loud; compare with the weak answers |
| 4 | [STAR bank](03-star-behavioral-bank.md) | Q11 to Q20 and the probes |
| 5 | [Coding round approach](04-coding-round-approach.md) | worked examples 1 to 3 from a blank file |
| 6 | [Thinking aloud](05-thinking-aloud.md) | two recorded problems; self-review checklist |
| 7 | [Mock coding round](10-mock-coding-round.md) | full mock with a friend |
| 8 | [Top 100 rapid-fire](09-top-100-rapid-fire.md) | questions 1 to 58 with gotchas |
| 9 | [Top 100 rapid-fire](09-top-100-rapid-fire.md) | questions 59 to 100 |
| 10 | [Top 100 rapid-fire](09-top-100-rapid-fire.md) | questions 101 to 150 |
| 11 | [Mock backend round](11-mock-backend-round.md) | full mock with a friend |
| 12 | [Projects](../projects/INDEX.md) | rehearse one project's STAR story and 15 follow-ups |
| 13 | [Resume checklist](08-resume-checklist.md) | prepare answers for every resume line |
| 14 | rest | light flashcards only; sleep early |

## 7. Self-assessment before applying
> **In one line:** rate yourself 1 to 4 on each area; anything below 3 gets a week of focus.
>
> **Picture:** a fuel gauge for each tank before a long drive.

| Area | Evidence of a 3 or 4 | If below 3, go to |
|---|---|---|
| Introduction | under 90 seconds, scores 8+ on the rubric | [Introducing yourself](01-introduce-yourself.md) |
| Stories | 6 real STAR stories ready, probes answered | [STAR bank](03-star-behavioral-bank.md) |
| DSA | solves most medium problems in 35 minutes out loud | [Java DSA problem bank](../java-dsa/problem-bank/INDEX.md) |
| SQL | window functions, anti-joins, NULL traps without notes | [SQL problem bank](../backend/sql-problem-bank/INDEX.md) |
| Spring and JPA | rapid-fire 59 to 81 with gotchas | [Top 100 rapid-fire](09-top-100-rapid-fire.md) |
| System design | one classic design in 40 minutes with estimates | [System design index](../system-design/INDEX.md) |
| Projects | one project explained in 2 minutes, 15 follow-ups ready | [Projects](../projects/INDEX.md) |

