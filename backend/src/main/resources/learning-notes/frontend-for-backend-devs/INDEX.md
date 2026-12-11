# Frontend for Backend Developers: Index

A 12-day frontend track for a Java backend developer who has to own the browser side too, the way a 2030 full-stack developer does. Every frontend idea sits next to its Java or Spring equivalent; every runnable JavaScript block was executed with node v24.22.1 (TypeScript blocks through Node's type stripping, which removes types without checking them) and its real output pasted; every Java equivalent was compiled with JDK 21. Day 12 builds the frontend half of [Project 01: URL shortener](../projects/01-url-shortener.md).

## How to use this folder
> **In one line:** one note and one practice set per day, then the revision folder.
>
> **Picture:** a phrasebook for a neighbouring country you will now visit every day.

- **Order:** Days 1 to 3 are the browser platform (HTML, accessibility, CSS); Days 4 to 6 are the language (JavaScript, async, TypeScript); Days 7 to 9 are React; Days 10 to 12 connect it to Spring Boot, the toolchain and the project.
- **Running code:** copy a `js` block into a file and run `node file.js` (a `ts` block: `node file.ts`); nothing needs installing. HTML, CSS, JSX and TSX blocks need a browser or React and are marked "not run"; React behaviour is shown with small plain-JavaScript models of its rules that do run.
- **Not installed, so shown only:** npm packages (React, Vite, Vitest, ESLint, Prettier, Testing Library, MSW, Playwright, TypeScript's type checker) and Spring jars. Their code is marked "not run"; shell commands that would download or touch anything outside `learning-notes` are in bash blocks starting `# not run:`, and none were executed.
- **Verification:** a checker re-runs every runnable block and compares its output; network examples use only tiny servers on 127.0.0.1 started and closed inside the same script; each practice solution was compared with a brute-force version on its examples plus 400 seeded random inputs with 0 mismatches, and 240 planted bugs (mutants) were all caught (wrong answer, crash or timeout).
- **Facts:** read from official documentation without saving copies: MDN Web Docs, the WHATWG HTML Living Standard, W3C WCAG 2.2 and "Using ARIA", react.dev, the React Router docs, the TypeScript Handbook, Node.js docs, npm docs and the node-semver README, Vite docs, the Spring Framework, Spring Boot and Spring Security reference docs, and RFC 7519 (JWT), on 2026-12-05. Each note lists the exact pages it used.

## Day notes and practice sets
> **In one line:** 12 notes, 12 practice sets, 75 problems and 240 mutants.
>
> **Picture:** twelve rungs of a ladder, each with a test bolted to it.

| Day | Lesson note | Practice set | Lines (note + practice) |
|---|---|---|---|
| 1 | [How the Browser Works (HTML, CSS, DOM, Rendering, the Request Lifecycle)](day-01-how-the-browser-works.md) | [7 problems, 21 mutants](day-01-practice-problems.md) | 796 + 1,029 |
| 2 | [HTML and Accessibility Essentials](day-02-html-and-accessibility.md) | [6 problems, 18 mutants](day-02-practice-problems.md) | 635 + 837 |
| 3 | [CSS Layout (Box Model, Flexbox, Grid, Responsive Design)](day-03-css-layout.md) | [7 problems, 21 mutants](day-03-practice-problems.md) | 658 + 932 |
| 4 | [JavaScript Core for Java Developers (Types, Equality Traps, Scope, Closures, this)](day-04-javascript-core.md) | [7 problems, 21 mutants](day-04-practice-problems.md) | 738 + 929 |
| 5 | [Asynchronous JavaScript (Event Loop, Promises, async/await, fetch)](day-05-async-javascript.md) | [6 problems, 19 mutants](day-05-practice-problems.md) | 815 + 937 |
| 6 | [TypeScript for Java Developers (Types, Interfaces, Generics, Narrowing)](day-06-typescript.md) | [6 problems, 19 mutants](day-06-practice-problems.md) | 772 + 947 |
| 7 | [React Fundamentals (Components, Props, State, Rendering)](day-07-react-fundamentals.md) | [6 problems, 18 mutants](day-07-practice-problems.md) | 1,112 + 1,056 |
| 8 | [React Hooks (useState, useEffect, useRef, useMemo, useReducer, useContext, Custom Hooks, Common Bugs)](day-08-react-hooks.md) | [6 problems, 21 mutants](day-08-practice-problems.md) | 1,468 + 1,182 |
| 9 | [Forms, Routing and State Management](day-09-forms-routing-state.md) | [6 problems, 21 mutants](day-09-practice-problems.md) | 943 + 951 |
| 10 | [Calling a Spring Boot API (CORS, JWT Storage Trade-offs, CSRF, Error Handling)](day-10-calling-spring-boot.md) | [6 problems, 19 mutants](day-10-practice-problems.md) | 839 + 931 |
| 11 | [Testing and Build Tools (npm, Vite, Linting, Vitest; Shown, Not Run)](day-11-testing-and-build-tools.md) | [6 problems, 19 mutants](day-11-practice-problems.md) | 956 + 926 |
| 12 | [A Full-Stack Mini Project (a React UI for the URL Shortener)](day-12-full-stack-mini-project.md) | [6 problems, 23 mutants](day-12-practice-problems.md) | 899 + 942 |

## Revision folder
> **In one line:** cards for recall, traps for safety, quizzes and a mock for proof.
>
> **Picture:** the gym after the lessons.

| File | What it is | Lines |
|---|---|---|
| [Revision plan](revision/revision-plan.md) | 12-day cycle, 3-day crash plan, daily 20-minute habit | 70 |
| [Flashcards](revision/flashcards.md) | 144 cards, 12 per day | 1,106 |
| [Weak spots](revision/weak-spots.md) | 14 Java-to-frontend traps with runnable demos | 460 |
| [Quiz 1](revision/quiz-01.md) | Days 1 to 6, 26 questions | 513 |
| [Quiz 2](revision/quiz-02.md) | Days 7 to 12, 26 questions | 513 |
| [Mock interview](revision/mock-01.md) | a full-stack round as a dialogue, with feedback notes and a live-coding task | 165 |
| [Master sheet](revision/master-sheet.md) | every Java idea beside its frontend equivalent, by day | 173 |

## Study plan
> **In one line:** twelve days of learning, then twelve of revision.
>
> **Picture:** a two-sprint plan with a retro.

1. Each day: read the note top to bottom, running every runnable block yourself.
2. Then solve the practice set: try each problem before opening its solution, and run the brute-force check.
3. After Day 6 take quiz 1; after Day 12 take quiz 2 and the mock.
4. Follow the [revision plan](revision/revision-plan.md) for the next twelve days.
5. Then build the frontend half of the URL shortener for real, following the Day 12 milestones F1 to F8.

## Every corner checklist
> **In one line:** tick these before calling the track done.
>
> **Picture:** a pre-flight checklist.

| Corner | Where |
|---|---|
| request lifecycle, DOM, critical rendering path, defer | Day 1 |
| semantic elements, labels, keyboard, ARIA rules | Day 2 |
| box model, cascade, flexbox, grid, media queries | Day 3 |
| types, equality, scope, closures, this, numbers | Day 4 |
| event loop, promises, async and await, fetch, abort | Day 5 |
| structural types, unions, narrowing, generics, unknown | Day 6 |
| components, props, state, keys, immutability | Day 7 |
| effects, cleanup, refs, memo, custom hooks, stale closures | Day 8 |
| forms, validation, routing, query strings, state placement | Day 9 |
| CORS, cookies, JWT, CSRF, error mapping, pagination | Day 10 |
| npm, semver, lockfile, bundling, env files, lint, tests | Day 11 |
| the URL shortener UI, one-jar packaging, caching, CI | Day 12 |

**Size:** 12 notes, 12 practice sets, 7 revision files and this index: 32 Markdown files. The 31 files listed above total 25,230 lines (count taken 2026-12-05).

Back to the [master map](../README.md).
