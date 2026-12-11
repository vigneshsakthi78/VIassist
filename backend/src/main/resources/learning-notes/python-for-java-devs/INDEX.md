# Python for Java Developers: Index

A 10-day bridge track for a Java developer who needs Python for AI work in 2030. Every Python idea sits next to its Java equivalent; every runnable Python block was executed with python3 (standard library only) and its real output pasted; every Java equivalent was compiled with JDK 21. Read it after [AI engineering](../ai-engineering/INDEX.md), or alongside it.

## How to use this folder
> **In one line:** one note and one practice set per day, then the revision folder.
>
> **Picture:** a phrasebook for a country whose language shares half its words with yours.

- **Order:** Days 1 to 5 are the language (do them in order); Days 6 to 8 are the tooling a team expects; Days 9 and 10 are the AI-service stack (async, FastAPI, numpy, pandas).
- **Running code:** copy a Python block into a file and run `python3 file.py`; nothing needs installing. Third-party tools (pip, venv, mypy, pytest, FastAPI, pydantic, httpx, uvicorn, numpy, pandas) and process pools are shown in blocks marked `# not run`, each paired with a pure-Python simulation that does run.
- **Shell:** commands that would touch anything outside `learning-notes` are shown in bash blocks starting `# not run:`; none were executed.
- **Verification:** a checker re-runs every runnable block and compares its output; practice solutions were compared with brute force on the examples plus 400 random inputs each with 0 mismatches, and three planted bugs (mutants) per problem were all caught (wrong answer, crash or 2-second timeout).
- **Facts:** read from official documentation without saving copies: Python docs and python.org downloads, the Python Packaging User Guide, FastAPI docs, the NumPy manual and pandas docs (3.1.2), on 2026-12-05.

## Day notes and practice sets
> **In one line:** 10 notes, 10 practice sets, 74 problems and 222 mutants.
>
> **Picture:** ten rungs of a ladder, each with a test bolted to it.

| Day | Lesson note | Practice set | Lines (note + practice) |
|---|---|---|---|
| 1 | [Syntax and types compared with Java](day-01-syntax-and-types.md) | [7 problems, 21 mutants](day-01-practice-problems.md) | 1,121 + 688 |
| 2 | [Collections: list, dict, set, tuple, internals and Big-O](day-02-collections.md) | [8 problems, 24 mutants](day-02-practice-problems.md) | 1,155 + 826 |
| 3 | [Functions, *args and **kwargs, lambdas, comprehensions](day-03-functions-and-comprehensions.md) | [8 problems, 24 mutants](day-03-practice-problems.md) | 1,147 + 792 |
| 4 | [OOP, dataclasses and dunder methods](day-04-oop-dataclasses-dunders.md) | [7 problems, 21 mutants](day-04-practice-problems.md) | 1,272 + 796 |
| 5 | [Errors, files and context managers](day-05-errors-files-context-managers.md) | [7 problems, 21 mutants](day-05-practice-problems.md) | 1,186 + 800 |
| 6 | [Modules, venv, pip and pyproject.toml (shown, not run)](day-06-modules-venv-pip-pyproject.md) | [7 problems, 21 mutants](day-06-practice-problems.md) | 1,010 + 811 |
| 7 | [Iterators, generators and decorators](day-07-iterators-generators-decorators.md) | [8 problems, 24 mutants](day-07-practice-problems.md) | 1,191 + 802 |
| 8 | [Type hints and testing (unittest runs, pytest shown)](day-08-typing-and-testing.md) | [7 problems, 21 mutants](day-08-practice-problems.md) | 1,141 + 819 |
| 9 | [Async basics and FastAPI concepts (FastAPI not run)](day-09-async-and-fastapi.md) | [7 problems, 21 mutants](day-09-practice-problems.md) | 1,279 + 754 |
| 10 | [numpy and pandas concepts for AI (not run) with pure-Python versions](day-10-numpy-pandas-for-ai.md) | [8 problems, 24 mutants](day-10-practice-problems.md) | 1,293 + 841 |

## Revision folder
> **In one line:** cards for recall, traps for safety, quizzes and a mock for proof.
>
> **Picture:** the gym after the lessons.

| File | What it is | Lines |
|---|---|---|
| [Revision plan](revision/revision-plan.md) | 10-day cycle, 3-day crash plan, daily 20-minute habit | 67 |
| [Flashcards](revision/flashcards.md) | 150 cards, 15 per day | 1,134 |
| [Weak spots](revision/weak-spots.md) | 14 Java-to-Python traps with runnable demos | 487 |
| [Quiz 1](revision/quiz-01.md) | Days 1 to 5, 26 questions | 518 |
| [Quiz 2](revision/quiz-02.md) | Days 6 to 10, 26 questions | 536 |
| [Mock interview](revision/mock-01.md) | a full Python AI backend round, written as a dialogue, with feedback notes | 284 |
| [Master sheet](revision/master-sheet.md) | every Java idea beside its Python equivalent, by day | 196 |

## Study plan
> **In one line:** ten days of learning, then ten of revision.
>
> **Picture:** a two-week sprint with a retro.

1. Each day: read the note top to bottom, running every block yourself.
2. Then solve the practice set: try each problem before opening its solution, and run the brute-force check.
3. After Day 5 take quiz 1; after Day 10 take quiz 2 and the mock.
4. Follow the [revision plan](revision/revision-plan.md) for the next ten days.

## Every corner checklist
> **In one line:** tick these before calling the track done.
>
> **Picture:** a pre-flight checklist.

| Corner | Where |
|---|---|
| int division, rounding, truthiness, None | Day 1 |
| list, dict, set, tuple costs; deque, heapq, Counter | Day 2 |
| defaults, *args, closures, comprehensions | Day 3 |
| dataclasses, dunders, properties, Protocol | Day 4 |
| exceptions, with, files, csv, json | Day 5 |
| imports, venv, pip, pyproject | Day 6 |
| generators, itertools, decorators | Day 7 |
| type hints, unittest, mock, pytest | Day 8 |
| asyncio, TaskGroup, semaphores, FastAPI | Day 9 |
| broadcasting, cosine search, softmax, groupby, merge, NaN | Day 10 |

**Size:** 10 notes, 10 practice sets, 7 revision files and this index: 28 Markdown files. The 27 files listed above total 22,946 lines (count taken 2026-12-05).

Back to the [master map](../README.md).
