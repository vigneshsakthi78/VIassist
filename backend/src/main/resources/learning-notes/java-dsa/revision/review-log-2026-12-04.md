# Review log: Days 21 to 35 (4 Dec 2026, away session)

What I checked, file by file, and what I fixed.

## How the check was done
> **In one line:** the steps used to check every note and practice set.
>
> **Picture:** a mechanic going through a checklist before a long trip.

- **Practice sets (Days 21–35, 181 problems):** a script pulled every sample input/output and the full solution for each problem, compiled the solution with JDK 21, ran it on every sample and compared the output line by line. **Result: 181 of 181 match.** No wrong sample outputs found.
- **Lesson notes (Days 21–35):** every Java block with a `main` method was compiled and run (66 programs, plus the 5 new "simple code" programs added today). **All compile and run without errors.**
- **Format checks:** code fences balanced in every day file and revision file; every note has its "How it works inside", "Scenario-based questions", interview Q&A, common mistakes and quick revision sections; each note ends with its "Next:" line (nothing cut off).
- **Links:** two links in `day-35-practice-problems.md` pointed at files that didn't exist yet (`revision/mock-interview-1.md`, `revision/patterns-cheatsheet.md`). Both files are now written, so the links work.

## Fixes made
> **In one line:** the mistakes that were found and corrected.
>
> **Picture:** a list of repairs on a garage receipt.

| File | Fix |
|---|---|
| `day-29-dp-2d.md` | "How it works inside" had prose only. Added runnable simple code for `new int[r][c]`, `Math.min`, `charAt`, `StringBuilder.insert(0, …)`, with output and a complexity table. |
| `day-32-tries.md` | Added runnable simple code for `ch - 'a'`, `toCharArray`, `StringBuilder.append` / `setLength`, with a complexity table. |
| `day-33-union-find.md` | Added runnable simple code for `Arrays.setAll`, `Integer.compare` (and why `a - b` overflows), and name → id with `computeIfAbsent` behaviour. |
| `day-34-segment-fenwick.md` | Added runnable simple code for `Integer.lowestOneBit`, `numberOfTrailingZeros`, `Arrays.copyOfRange`, plus a printed Fenwick walk 13 → 12 → 8. |
| `day-35-bit-manipulation.md` | Added runnable simple code for `Integer.bitCount`, `numberOfLeadingZeros`, `toBinaryString` and a mini `BitSet`. |
| Days 26, 28, 29, 30, 31, 32 | Scenario sections had 5 questions; added a 6th work-style scenario to each (migration order, exponential pricing recursion, "did you mean?", greedy change in a new currency, 9-hour test matrix, blocked-word filter). |
| Days 33, 34, 35 | Scenario sections had 4 questions; added 2 each (live friend groups, recursive `find` overflow; leaderboard ranks, segment tree sized 2n; flag 35 in an `int`, signed-byte checksum). |

| `revision/flashcards.md` | The header said "Total cards: 344" but the file had 550 cards. Corrected (now 572 with the Day 36 and mock-interview cards). |
| `day-35-practice-problems.md`, `day-35-bit-manipulation.md` | "Next: Day 36 … not written yet" now links to the new Day 36 note. |

## Nothing needed fixing
> **In one line:** the files that passed every check unchanged.
>
> **Picture:** a school report with no red marks.

- Days 21–25 and 27: notes and practice sets complete; 6–8 scenario questions each; internals sections already include simple equivalent code.

## Sharpening after the review (same session)
> **In one line:** extra improvements made right after the review.
>
> **Picture:** polishing a bike after it passed its check.

| File | Change |
|---|---|
| `day-01-what-is-a-program.md` | Scenario questions 8 → 10 (default heap size on a server or container, stack-trace line numbers from a stale build). |
| `day-14` to `day-20` notes | Scenario questions raised to 8 each (two-pointer palindrome without copies, driver/rider matching, in-place dedupe tail; streaming fraud window, funnel minimum window, hourly latency average; unbounded failed-login map, `HashSet<int[]>` trap; Back/Forward with two stacks, retry at the front of a deque; cyclic menu recursion, 2²⁵ subsets; deterministic tie-breakers, top 10 without a full sort; keyframe floor search, rate-limit binary search). |
| New files | `day-36-string-algorithms.md`, `day-36-practice-problems.md`, `revision/mock-interview-1.md`, `revision/mock-interview-2.md`, `revision/patterns-cheatsheet.md`, `revision/quiz-2026-12-04b.md`. |
| Verification | Day 36 practice: 12/12 solutions match their samples, each cross-checked on 30 random cases against brute force, big inputs timed. Mock interviews: 20/20 model answers match all 37 samples, fuzz-tested against brute force. Day 36 note: all 5 programs compile and run. |

## Away session 3 (4 Dec 2026, from 10:37 AM IST)
> **In one line:** what was done in the third away session.
>
> **Picture:** a diary page for one morning's work.


### Day 37 note check
- `day-37-advanced-graphs.md`: all 13 sections present (simple explanation → quick revision), code fences balanced, 6 scenario questions, "How it works inside" has runnable simple code (`Day37Inside`). All 4 Java programs (`FloydWarshall`, `Bridges`, `Kosaraju`, `Day37Inside`) compiled and ran on JDK 21 with the outputs shown in the note.
- **Fix:** the closing "Next:" line pointed at "Day 38 (planned), intervals". The plan changed (Day 38 = monotonic stack and deque, Day 39 = intervals), so it now links to `day-38-monotonic-stack-deque.md`.

### Day 37 practice set (new)
- `day-37-practice-problems.md`: 12 problems (Floyd–Warshall ×5, bridges, cut points, pieces-after-failure, Kosaraju ×3, 2-SAT).
- Every solution compiled on JDK 21, matched every sample, and was cross-checked on **200 random small cases each** against a brute-force Python version (route printing and 2-SAT use a checker that validates any correct answer). 0 failures.
- Large-input check: a 10⁵-vertex chain and a random 10⁵ / 2 × 10⁵ graph ran in under 0.2 s each for Problems 6 to 11, with no `StackOverflowError` (iterative DFS in 6, 9–12; big-stack thread in 7–8).

### Day 38: monotonic stack and deque (new)
- `day-38-monotonic-stack-deque.md`: 15 sections in the Day 36 layout, 8 scenario questions, 9 interview Q&A. All 4 programs (`NextGreater`, `Histogram`, `SlidingMax`, `Day38Inside`) compiled and ran on JDK 21; outputs pasted are the real ones. Measured: brute-force next greater 766 ms vs stack 13 ms on 10⁵ falling numbers; `ArrayDeque<Integer>` 376 ms vs `int[]` stack 47 ms for 10⁷ push/pop. The histogram code is also cross-checked against an O(n²) brute force on 1000 random histograms inside the program itself.
- `day-38-practice-problems.md`: 12 problems, each compiled, matched every sample, and cross-checked on 200 random cases against a brute-force Python version. 0 failures. Timed on 10⁶-element inputs (and a 2000 × 2000 grid for Problem 7): all under 0.3 s.

### Day 39: intervals and sweep line (new)
- `day-39-intervals-sweep-line.md`: 15 sections, 8 scenario questions, 9 interview Q&A. All 5 programs (`Intervals`, `MeetingRooms`, `DiffArray`, `Calendar`, `Day39Inside`) compiled and ran on JDK 21 with the outputs shown. Measured: rooms by heap 517 ms vs sweep 204 ms on 10⁶ meetings; 5,000 half-array range updates naive 1.9 s vs difference array 8 ms (34 s vs 16 ms with 10⁵ updates; the runnable version uses 5,000 so it finishes on OneCompiler).
- `day-39-practice-problems.md`: 12 problems, each compiled, matched every sample, and cross-checked on 200 random cases against a brute-force Python version (unit-cell or compressed-cell coverage, all-pairs overlap, subset search for Problem 10). 0 failures. Problems 3, 5, 6, 12 timed on 10⁶ intervals: 0.6 to 0.8 s.
- **Tooling fix (scratch only):** my first brute force for Problem 3 expanded a sample interval of length 10⁹ into unit cells and ran the box out of memory; rewritten with coordinate compression.

### Day 40: advanced DP patterns (new)
- `day-40-advanced-dp.md`: 14 sections, 8 scenario questions, 9 interview Q&A. All 5 programs (`LIS`, `MatrixChain`, `Elevator`, `TreeDP`, `Day40Inside`) compiled and ran on JDK 21 with the outputs shown. `Elevator` cross-checks itself against a brute force over all orders on 300 random cases. Measured: O(n²) LIS 13.8 s vs O(n log n) 19 ms at n = 10⁵ (runnable version uses 30,000: 1.4 s vs 2 ms).
- `day-40-practice-problems.md`: 12 problems, each compiled, matched every sample, and cross-checked on 200 random cases against a brute-force Python version (all subsequences, all permutations of cuts / balloons / boarding orders, all assignments, all subsets of employees, BFS from every node). 0 failures. Timed at full limits (n = 10⁶ for LIS and the party tree, n = 300/400 for interval DP, n = 20 for bitmask DP, a 2 × 10⁵ chain for rerooting): all under 0.35 s.

### Revision files (same session)
- `revision/mock-interview-3.md` (new): 10 problems from Days 21 to 40 that are **not** in any practice set, with time budgets, model answers, "why it works", common mistakes and follow-ups. Every model answer compiled, matched every sample, and was cross-checked on 200 random cases against a brute-force Python version; the large ones were timed at full size (all under 0.3 s).
- `revision/flashcards.md`: 77 new cards (Day 37: 17, Day 38: 16, Day 39: 16, Day 40: 19, Mock Interview 3: 9). Header recounted from the file: **649 cards** (was 572).
- `revision/weak-spots.md`: items 124 to 135 (Days 37 to 40) and the footer updated.
- `revision/quiz-2026-12-04c.md` (new): quiz 7, 12 tracing questions + 2 scenarios; every printed answer comes from running the code on JDK 21, and the graph answers (bridges, cut points, SCC count, fewest new edges) were checked with the Day 37 brute-force functions.
- `revision/patterns-cheatsheet.md`: 12 new signal rows for Days 37 to 40, and 3 new traps.
- `INDEX.md`: rows for Days 37 to 40 (Day 37 was missing), plus links to Mock Interview 3 and quiz 7.

### Sharpening older notes (same session)
| File | Change |
|---|---|
| Days 22 to 37 notes | Scenario sections raised to **8 questions each** (were 6 or 7), so every note from Day 14 on now has 8. New topics: tree serialisation with null markers, subtree counts in one pass; percentiles vs `TreeMap` (no rank); reminder scheduling with heaps and timing wheels, O(n) heapify; symlink cycles in folder walks; fewest semesters (Kahn by layers), partial spreadsheet recompute; time-dependent Dijkstra, k alternative routes; combinations vs permutations loop order, sparse memo for n = 10⁹; Hirschberg LCS, two-trade stock DP; gas-station loop, cooldown scheduler; Sudoku with bitmasks and fewest-candidates-first, IP restoration; path-segment router tries, keypad search; accounts merge, offline deletions by reversing time; hotel queries by segment-tree descent, 2D Fenwick heatmap; XOR odd-one-out, Gray code; Aho–Corasick filter, cryptographic hash vs `hashCode`; Robbins' one-way streets, 2-SAT vs SAT for flag rules. |
| `day-01-what-is-a-program.md` | The "Next:" line sat in the middle of the file (before the appended `println` internals section); moved to the end and turned into a link to Day 2. |
- Checked: the sparse-memo formula for scenario 8 of Day 28 matches an exact table for every n ≤ 3,000, and uses 242 states for n = 10⁹.

### Sharpening: runnable internals for Days 2, 3, 6 (same session)
- **Audit:** every `public class` program in all 40 day notes was compiled and run (scratch/runblocks.py). All pass. The Day 4 programs read stdin and pass when given input. Days 2, 3 and 6 had **no** runnable program: their "How it works inside" code was method snippets only, which broke the rule that each internals section has runnable equivalent code.
- **Fix:** added a "Run it yourself" program to each of them, with a comment on every line and the real output pasted in:
  - `Day2Inside` (day-02 §14b): `valueOf` cache, `parseInt` with range check, `toString`, `addExact`. Checked against the JDK on 10⁶ random ints plus 9 edge strings, 0 mismatches. Shows two `floor(x + 0.5)` rounding failures (0.49999999999999994, and values above 2⁵²).
  - `Day3Inside` (day-03 §16b): `floorMod`, `abs`, `toBinaryString` (10⁶ random checks each), and fast power checked against `BigInteger` exactly, 0 mismatches. New finding written into the note: `Math.pow(9, 17)` is off by 1 and `Math.pow(3, 39)` by 11, because a double holds only 53 bits.
  - `Day6Inside` (day-06 §15b): the for-each rewrite, fail-fast removal (second-to-last is quiet, the last one throws, with the reason), `Iterator.remove`, and `startsWith`/`repeat` (200,000 random cases, 0 mismatches). Measured `remove(i)` at 326 ms vs `removeIf` at 8 ms on 200,000 items.
- **Flashcards:** 5 cards added (#650–654). Header total is now 654.

## Away session 4 (4 Dec 2026, from 11:15 AM IST): re-check of the Days 1–20 practice sets
> **In one line:** what was re-checked in the Days 1 to 20 practice sets.
>
> **Picture:** a second proofreading of homework already marked.

**Method:** for every problem, the solution was pulled out of the markdown, compiled on JDK 21, and run on each published sample. The comparison was strict: leading spaces count, and only trailing spaces are ignored. Each problem with input was then run on **200 random cases**, compared with a separate Python brute force (an obviously correct slow version). The brute force also had to reproduce the published sample. The tools are kept in `scratch/old/` (`extract.py`, `samp.py`, `rnd.py`, `dNN/brute.py`).

| Day | Samples | Random (200 each) | Fixes |
|---|---|---|---|
| 1 | 12/12 | P11, P12 (P1–P10 take no input, so the sample is the whole test) | — |
| 2 | 12/12 | 12/12 | — |
| 3 | 12/12 | 12/12 | — |
| 4 | 12/12 | 12/12 | **P8:** the sample output's first line had lost its 3 leading spaces (`   1   2   3   4`). **P10:** the statement said "lines containing ` ERROR `", so an INFO line whose message mentions ERROR was counted as an error. The statement now counts the **level field**, the solution reads the third word with `StringTokenizer`, and a "why" note was added. |
| 5 | 12/12 | 12/12 | — |
| 6 | 12/12 | 12/12 | **P8:** the sample pyramid's first line had lost its leading spaces. **P12:** the solution tested `line.contains(" ERROR")`, which also matched `ERRORS` and messages that mention ERROR. The statement now says the second word decides, the solution splits the line, and a "bug fixed" note was added. |
| 7 | 12/12 | 12/12 | — |
| 8 | 12/12 | 12/12 | — |
| 9 | 12/12 | 12/12 | — |
| 10 | 12/12 | 12/12 | **P10:** the statement never listed the exact messages (`returned <id>`, `error: no book <id>`, re-ADD behaviour). A message table was added. |
| 11 | 12/12 | 11/11 (P4 is predict-the-output, no input) | **P6:** the range of `p` was missing. Added 0 ≤ p ≤ 100 and why `amount * p` fits in a long. |
| 12 | 12/12 | 12/12 | **P5:** the tie rule (smallest `j`, then smallest `i`) is now stated. |
| 13 | 12/12 | 12/12 | **P3, P6:** the "first best run" and "earliest pair" tie rules are now stated exactly. Checked with small value ranges that create many ties. |
| 14–17 | 48/48 | 48/48 | — |
| 18 | 12/12 | 12/12 | **P11:** "alphabetical order of number lists" was ambiguous for coins ≥ 10, so it now says numeric order (`2 5` before `10`). Deep-recursion worst cases (n = 1000, n = 5000, a 1000×1000 grid, n = 3000, a 100×100 all-land map and a snake map) pass with the **default** JVM stack. |
| 19–20 | 24/24 | 24/24 | — |

- **Totals:** 240/240 samples and 237 problems × 200 random cases. After the fixes there were 0 mismatches.
- **Speed spot checks at full limits**, all under 0.25 s: Day 12 P9–P11 (sieve to 10⁷, 10⁶-size inputs), Day 13 P12 (1000×1000 grid + 2×10⁵ queries), Day 14 P11, Day 15 P10/P12, Day 16 P8, Day 17 P12, Day 19 P9/P10 (sorted, reverse-sorted and all-equal 2×10⁵), Day 20 P10/P11.

### Days 1–13: scenarios and runnable "How it works inside" programs
- **Scenarios:** every note from Day 1 to Day 13 already has 10 work-style scenario questions, at least the 8 asked for. Nothing to add.
- **Runnable internals:** Days 2, 3 and 6 got programs earlier today. The other ten notes had only snippets in their "How it works inside" section, so each now has a **"Run it yourself"** program: a comment on every line, real output pasted in, a "New words" line, and a "What the output teaches" list. Each one checks its home-made versions against the real JDK on random inputs, with 0 mismatches.

| Note | Program | What it checks or shows |
|---|---|---|
| Day 1 | `Day1Inside` | A toy `println` (lock, buffer, `null` rule) gives byte-identical output to the real `PrintStream`. Also shows the char vs int overloads, left-to-right `+`, array `toString`, and autoflush cost. |
| Day 4 | `Day4Inside` | A toy `readLine` (handles `\n`, `\r\n` and a lone `\r`) and toy tokenizer match the JDK on 2,000 random texts. Also: Scanner accepts `1,000`, `trim` vs `strip` on `\u2003`, `StringBuilder` growth 16→34→70→142→286, and printf widths. |
| Day 5 | `Day5Inside` | A String switch built the way the compiler builds it (`"Aa"`/`"BB"` hash collision), plus `equals` and ASCII upper-casing on 100,000 words. Also: the Turkish `TİTLE` trap, enum fall-through, and a switch on null (NPE vs `case null`). |
| Day 7 | `Day7Inside` | A StackOverflowError, pass-by-value (reassign vs mutate vs bump), overloads chosen by declared type, empty varargs, `String.join` on 50,000 lists, and the `Math` rounding traps. |
| Day 8 | `Day8Inside` | `toString`, `binarySearch` (fair with duplicates), `copyOf` and `equals` on 20,000 arrays. Also: default values, the bounds message, `==` vs `Arrays.equals`, `deepToString`, and ArrayList growth 10→15→22→33→49→73. |
| Day 9 | `Day9Inside` | `hashCode`, `compareTo` and `indexOf` on 100,000 strings. Also: pool vs `new` vs compile-time join vs run-time join vs `intern`, the `"polygenelubricants"` MIN_VALUE hash, and `+=` vs StringBuilder. |
| Day 10 | `Day10Inside` | The order of static block, field, instance block and constructor. Also: equals without hashCode letting a duplicate in, a mutable key getting lost in a HashSet, what records generate, and `Objects.hash` on 100,000 inputs. |
| Day 11 | `Day11Inside` | A hand-made vtable, a constructor calling an overridden method (`label=null`), fields and statics not being virtual, ClassCastException, the default-method diamond, and `List.of` rules. |
| Day 12 | `Day12Inside` | A circular-array deque and a binary heap match ArrayDeque and PriorityQueue on 200,000 random operations. Also times hidden O(n) costs: `list.contains`, `remove(0)`, `LinkedList.get(i)`. |
| Day 13 | `Day13Inside` | Three-reversal rotate vs `Collections.rotate`, and Kadane vs brute force, on 20,000 arrays. Also: the start-at-0 Kadane bug, int prefix overflow, the XOR missing ID, and row vs column traversal. |

### Day 41: math for interviews (note + practice set)
- **Note:** [day-41-math-for-interviews.md](../day-41-math-for-interviews.md) (507 lines, 15 sections). Each section opens with an "In one line" summary and a picture. It has dry-run tables (gcd(252, 105), the sieve for n = 30, (5 − 8) mod 7, 3¹³ mod 1000) and an every-corner checklist. Its four programs (`Gcd`, `Sieve`, `ModMath`, `Day41Inside`) were compiled and re-run on JDK 21 at 12:16 PM IST. `Day41Inside` checks the home-made gcd, modPow and modInverse against `BigInteger` on 100,000 random inputs: 0 mismatches.
- **Practice set:** [day-41-practice-problems.md](../day-41-practice-problems.md) (815 lines, 12 problems from ⭐ to ⭐⭐⭐: aspect ratio, LCM with an overflow guard, primes in ranges, the SPF factoriser, divisor count and sum, modPow, the Fermat inverse, nCr tables, the segmented sieve, the extended-Euclid inverse, the N-th magical number, Fibonacci 10¹⁸ by matrix power).
  - 23/23 samples match.
  - 12 × 200 random cases against Python brute forces: 0 mismatches. P11 and P12 use a second independent method (whole LCM periods, fast doubling) for the huge inputs.
  - Every full-limit input runs in 0.29 s or less. Large outputs were checked separately: P3 against a Python sieve to 10⁷, P4 by multiplying the factors back, P10 by checking a·x ≡ 1, and P9's 10¹²-window count (36,400) against Miller–Rabin.
  - The markdown was rebuilt and its solutions extracted and re-run on the samples (0 mismatches).

## Away session 5 (4 Dec 2026, from 12:16 PM IST): "every corner, very easy" pass
> **In one line:** the pass that added edge cases and simpler wording everywhere.
>
> **Picture:** sanding every corner of a table so nobody gets hurt.

Each note gets four things where they were missing. The tool is `scratch/steer/steer.py`, with one spec per day in `scratch/steer/sNN.py`, and the original notes are backed up in `scratch/steer/bak/`.
1. An **"In one line"** summary and a **"Picture"** analogy under **every** `##` heading.
2. **New words** added to the note's definitions table, or a new "New words" table after section 1.
3. Step-by-step **dry-run tables** for the key algorithms.
4. An **"Every-corner checklist"** at the end of the Common mistakes section: null and empty inputs, overflow, off-by-one, duplicates, negatives, stability, recursion depth, and Java-specific gotchas.

Every Java fact in a checklist was first run on JDK 21 in a throwaway program, so the checklists quote real output (for example `b += 300` on a byte gives 54, `Math.round(-2.5)` is −2, and the comparator `(u, v) -> v - u` mis-sorts `Integer.MIN_VALUE`).

| Day | Lines before → after | Dry-run tables added | Checklist highlights |
|---|---|---|---|
| 1 | 316 → 413 | the javac → JVM pipeline; `"Sum: " + 1 + 2` | empty `args`, `println(null)`, printf exceptions, the `\u000a`-in-a-comment trick, exit codes |
| 2 | 554 → 663 | an int overflow step by step; narrowing casts | hidden casts in `+=`, NaN and −0.0, `Double.MIN_VALUE`, the Long cache, `parseInt(" 5")`, float precision |
| 3 | 394 → 518 | `k = k++ + ++k`; `1 + 2 + "3" + 4 + 5`; short-circuit | floorDiv/floorMod, `MIN_VALUE / -1`, shift masking, ternary type rules, evaluation order |
| 4 | 421 → 533 | the nextInt/nextLine buffer; BufferedReader + StringTokenizer | EOF and nulls, the infinite bad-token loop, `\r`, `split` traps, locale, printf rounding, flush |
| 5 | 419 → 534 | fall-through; the grade ladder | null in `if`/`switch`, allowed switch types, dominated patterns, boundaries |
| 6 | 407 → 530 | for-loop rounds; a labelled break/continue | zero rounds, byte/MAX_VALUE counters, `i * i` overflow, removing while looping, `remove(int)` vs `remove(Object)` |
| 7 | 527 → 648 | the `fact(4)` call stack; overload phases | `return` in finally, null and varargs, recursion depth, `Math` rounding traps |
| 8 | 525 → 634 | in-place reverse; binarySearch's insertion point | empty/null arrays, comparator overflow, `Arrays.asList`, 2D shallow copies, `int a[], b` |
| 9 | 535 → 648 | palindrome two pointers; compareTo | null rules, `substring` bounds, regex in `replaceAll`, the Turkish locale, emoji length |
| 10 | 542 → 665 | object creation order; equals without hashCode | shadowing, a "constructor" with void, statics through `null`, records only shallowly immutable |
| 11 | 542 → 638 | what is and isn't polymorphic | override rules (access, checked exceptions), downcasts, the diamond, generics vs arrays |
| 12 | 509 → 635 | halving steps; amortised doubling; an n-to-approach speed guide | O(n + m), recursion space, output size, String costs |
| 13 | 444 → 568 | prefix build; Kadane; the write pointer | all-negative Kadane, `k %= n`, counting offsets, stability of the write pointer |
| 14 | 311 → 411 | a pair sum on a sorted array; container with most water | sorting loses indexes, 3Sum overflow (4 × 10⁹), skipping duplicates, merging in place from the back |
| 15 | 270 → 378 | a fixed window; the longest substring without repeats; the deque maximum | k > n, negatives break shrinking, zeros, character-set size, "exactly K" with K = 0 |
| 16 | 365 → 465 | Two Sum with a map; subarray sum = K with prefix counts | null keys per map type, `getOrDefault` with a null value, `int[]` keys, `"Aa"`/`"BB"` collisions, LRU in 3 lines |
| 17 | 322 → 419 | bracket matching; the next greater element | `peek` returns null vs `pop` throws, printing order of Stack vs ArrayDeque vs PriorityQueue, `<` vs `<=` for ties, a min stack with duplicates |
| 18 | 294 → 390 | the naive fib call count (2,692,537 calls for n = 30); subset backtracking | inputs that skip the base case, depth limits, `fact(21)` and `fib(93)` overflow, `StackOverflowError` is not an Exception |
| 19 | 331 → 429 | a stable merge; a Lomuto partition | the five input shapes, stability for multi-key sorts, NaN and −0.0 order, nullsFirst, counting sort with negatives |
| 20 | 266 → 352 | lower/upper bound; isqrt with rounding up | empty array, out-of-range targets, negative midpoints, the meaning of −1 from `binarySearch`, LinkedList cost |
| 21 | 541 → 645 | reversing 1 → 2 → 3; Floyd's meeting point | the five list shapes, which middle, a cycle at the head, n = length, intersection with different lengths |
| 22 | 441 → 527 | level-order snapshots; the three DFS orders | empty and skewed trees, negative path sums, null in queues, an O(n) balanced check |
| 23 | 484 → 574 | insert then delete with the successor; children-only validation failing | duplicates policy, `floorKey`/`lowerKey` nulls, `firstKey` on an empty map, a ClassCastException on the first add |
| 24 | 459 → 544 | offer and poll with sift up/down | the empty heap, k = 0 or k ≥ n, `-x` with MIN_VALUE, a non-comparable first add, an even median in long |
| 25 | 451 → 542 | BFS with marking on enqueue; three-colour cycle detection | n = 1, m = 0, multigraph cycles, 1 × 1 grids and walls, CSR for huge graphs |
| 26 | 299 → 379 | Kahn's in-degree table | no edges, several sources, self-loops, unique-order test, reporting the cycle |
| 27 | 381 → 466 | Dijkstra with stale entries | source = target, INF overflow, zero vs negative edges, counting paths, the O(V²) dense variant |
| 28 | 354 → 453 | coin change {1, 3, 4}; house robber | n = 0, INF / 2, negatives, overflow after n = 45, memo markers, loop order |

- **Table check:** a new script (`scratch/steer/tables.py`) counts the cells in every markdown table row in all notes and practice sets. It found two old tables in Day 3 (the note's key definitions and the practice index) where `||` inside a code span split the cell. Both are now escaped as `\|\|`. All tables are consistent.
| 29 | 362 → 453 | the edit distance table horse → ros (3); 1D knapsack going down | empty strings and W = 0, blocked start cells, path-count overflow, reconstruction ties, 400 MB tables |
| 30 | 298 → 377 | activity selection, with both boundary rules | the touching boundary, nested and duplicate intervals, the gas-station −1 rule, cross-multiplying ratios |
| 31 | 319 → 397 | combination sum with break-pruning | empty input gives `[[]]`, duplicate skipping (subsets vs permutations), negatives breaking pruning, output size |
| 32 | 321 → 391 | insert car/cat/do and a prefix count | the empty string, characters outside a–z, duplicate words, delete, binary-trie widths |
| 33 | 325 → 399 | union by size with path compression | self-union, disconnected Kruskal, equal weights, non-integer labels, directed graphs need colours |
| 34 | 327 → 399 | Fenwick blocks, prefix and add | index base, reversed ranges, neutral elements, set vs add |
| 35 | 313 → 382 | Kernighan bit count; submask enumeration | zero, negatives and `>>>`, `1 << 31`, sign-extended bytes, bitmask size limits |
| 36 | 419 → 503 | the prefix function of aabaaab | the empty pattern, pattern longer than the text, overlapping matches, separators, hash safety |
| 37 | 376 → 449 | Floyd–Warshall with k outermost | parallel edges, negative cycles via `d[i][i]`, the root rule, memory limits |
| 38 | 400 → 487 | the largest rectangle with a sentinel | all-equal input, strict vs non-strict pops, circular arrays, k = 1 or n |
| 39 | 457 → 548 | meeting-room events; a difference array | zero-length intervals, touching ends, coordinates up to 10⁹, n + 1 sizing |
| 40 | 495 → 577 | LIS tails | duplicates (lower vs upper bound), bitmask limits, fill order per DP shape |
| 41 | 507 → 539 | (already had them) | one-liners added to the remaining reference sections |

- **Result:** all 41 notes now have an "In one line" + "Picture" under every `##` heading (checked by `scratch/steer/val.py`), an every-corner checklist, and at least one dry-run table. Tables are consistent in all files.
- **Programs re-run after the pass:** all 195 runnable `public class ... main` blocks in the 41 notes compile and run on JDK 21. The only non-zero exits are the 3 interactive Day 4 programs (`AddTwo`, `TrapDemo`, `SafeRead`), which wait for keyboard input. Fed suitable input, they work.
- **A mistake I made and fixed during the pass:** an early version of the cleanup step used a greedy regex that cut Day 1 down to 14 lines. Day 1 was rebuilt in full from the exact earlier reads of the file: the original "How it works inside" text, and the `Day1Inside` block re-inserted by `ins.py` with freshly run output. The headings sit at the same line numbers as before (206, 228). After that, the tool was made idempotent and now backs up every note before its first change (`scratch/steer/bak/`).

### Mock Interview 4 and the Day 41 additions (same session)
- **New file: [mock-interview-4.md](mock-interview-4.md)** (62 minutes, 10 problems, Days 1 to 41, math focus): adding fractions, a^b mod 1337 with a 2000-digit b, "divisible by any" up to 10¹⁸ with inclusion–exclusion, pairs and subarrays divisible by k with `Math.floorMod`, grid paths with nCr mod p, the largest common-factor group (SPF sieve + union-find), sliding window maximum, the n-th ugly number, trailing zeros of n! in any base. Model answers have a comment on every line, plus complexity, why it works, common mistakes and 3 follow-ups each.
- **Verified:** every answer compiled and ran on JDK 21 and matched all its samples. Each was cross-checked against a separate Python brute force on 200 random small cases (300 for problem 7), with 0 mismatches. The brute forces use different methods: `Fraction`, Python's `pow`, direct loops, `math.comb`, pairwise gcd + DSU, and enumerating every 2ⁱ3ʲ5ᵏ. Full-size inputs all ran in ≤ 0.29 s. The 10¹⁸ answers (problems 3 and 10), the 2000-digit exponent and the largest nCr were also checked against Python's exact integers. Overflow edge cases (2 × 10⁵ equal values → 19,999,900,000 pairs) and n = 0, the number 1, and a single element were checked by hand.
- **Fixed while writing:** one random-input generator printed n larger than the list it wrote. That was a test bug, not an answer bug, and it is fixed and re-run. I also corrected one follow-up claim: only 12,691 ugly numbers fit in a `long` (counted by enumeration), so the earlier guess "10⁴ to 10⁵" was replaced with that number.
- **Mock 3 title fix:** the title said 70 minutes, but its time budgets add up to 65. The title, the INDEX line and the build script now use the real total. Mock 3 now links to Mock 4 at the end.
- **Day 41 note, "every corner" gaps closed:** inclusion–exclusion and Legendre's formula were used in Mock 4 but missing from the note. Both are now subsections of section 7. Each has a one-liner, a picture, a new-word definition, a dry-run table (n = 30 with {2, 3, 5} → 22; zeros of 100! → 24), a runnable program and gotchas. Two complexity rows were added. All 6 programs in the note compile and run, and their printed values match Python. Day 41 is now 630 lines.
- **Trackers:** INDEX has the Day 41 row and the Mock 4 line. Flashcards went from 654 to **674** (11 Day 41 cards, 3 practice-set cards and 6 Mock 4 cards), and the header total was recomputed from the actual card count. Weak spots #136–140 cover negative `%`, `/` under a modulus, product overflow, Fermat with a non-prime modulus, and nCr table size. The cheatsheet has 9 new signal rows for Day 41 and a number-maths trap line.

## Away session 6 (4 Dec 2026, from 12:48 PM IST): Java interview topics after DSA (Days 42 to 48)
> **In one line:** the new Java interview notes for Days 42 to 48.
>
> **Picture:** adding a new shelf of books to the library.


### Day 42: exceptions (note + practice set)
- **New note: [day-42-exceptions.md](../day-42-exceptions.md)** (567 lines). It covers the family tree and checked vs unchecked, with a "does it compile?" dry-run table: unreachable catch, multi-catch with related types, override rules. It explains the exact try/catch/finally flow, with a dry run of why `return` fixes the value before finally, and the three finally traps. Try-with-resources gets the compiler's expansion, a "who wins" table and the null-resource rule. Then chaining and custom exceptions, using exceptions well, and internals: the real `javap` exception table, showing finally copied into 3 exit paths, and a runnable program that measures exception creation at stack depth 3 vs 1,000 vs no stack trace. It ends with a corner checklist, 12 Q&A, 8 scenarios and revision. All 3 programs compile and run on JDK 21, and their outputs are pasted from real runs.
- **New practice set: [day-42-practice-problems.md](../day-42-practice-problems.md)** (941 lines, 10 problems). Problems 3, 4 and 10 use **real nested try/catch/finally and try-with-resources** (built by recursion), so the JVM produces the answer, and a Python model of the rules checks it. Every problem passed its samples and 200 random cases (300 for problem 4). Full-size inputs ran in ≤ 0.16 s.
- **Caught by the cross-check:** my first Python model for problem 4 forgot that after an exception is caught, the **outer** levels return normally and their finally blocks still run. Java was right and the model was wrong. I fixed the model and the task text, and added a hint and a weak spot. The same rule now has a flashcard.
- **Trackers:** INDEX row 42; flashcards 674 → 689; weak spots #141–144; 4 cheatsheet rows plus a trap line.

### Day 43: generics (note + practice set)
- **New note: [day-43-generics.md](../day-43-generics.md)** (448 lines). It covers generic classes and methods; type inference, with a dry run of the real javac error "incompatible bounds: equality constraints: Integer, lower bounds: Long"; bounded types; invariance vs covariant arrays; a "does it compile?" table for wildcards; PECS and wildcard capture; erasure, with a table of what it forbids and the workarounds; bridge methods; heap pollution and `@SafeVarargs`. The internals section has the real `javap` `checkcast` and a runnable program that shows the bridge method, the erased bound, generic signatures read by reflection, a super type token, heap pollution failing at the read vs `checkedList` failing at the write, and `ArrayStoreException`. All non-runnable snippets were compiled together in a test file.
- **Facts I corrected before writing:**
  - My first dry run claimed `firstOrDefault(List.of(1, 2), 0L)` fails to compile. javac accepts it, because the nested `List.of` is inferred together with T. Only a variable typed `List<Integer>` fails. The note now shows both cases.
  - I verified the `java.sql.Timestamp` example for `Comparable<? super T>` with javac.
- **New practice set: [day-43-practice-problems.md](../day-43-practice-problems.md)** (10 problems). Problem 5's expected answers come from **compiling all 132 possible statements with javac 21**. The solution's 4 rules match all 132, checked exhaustively as well as on 200 random cases. All problems passed their samples and 200 random cases. Full-size inputs ran in ≤ 0.31 s, except problem 9 (50 BFS runs on 2 × 10⁵ edges), which took 1.07 s.
- **Trackers:** INDEX row 43; flashcards 689 → 701; weak spots #145–147; 3 cheatsheet rows plus a trap line.

### Day 44: the Collections Framework (note + practice set)
- **New note: [day-44-collections-framework.md](../day-44-collections-framework.md)** (561 lines, 18 sections). It covers the interface tree with the Java 21 sequenced collections, a comparison table, ArrayList vs LinkedList and the list traps, HashMap internals, the hash and tree families, ArrayDeque and PriorityQueue, the equals/hashCode contract, Comparable vs Comparator, fail-fast iterators, the `Collections`/`Arrays` helpers, a complexity table, 14 mistakes, a 14-row corner checklist, 13 Q&A and 8 scenarios. There are 5 dry-run tables: ArrayList growth, HashMap thresholds, bucket indexes, the lost mutated key, and the CME second-to-last quirk.
- **Verified against the JDK:**
  - **ArrayList and HashMap sizes:** a one-off reflection program (`--add-opens java.base/java.util`, run on JDK 21) confirmed the ArrayList capacities 10 → 15 → 22 → 33 → 49 → 73, the HashMap resizes at entries 13, 25 and 49, and that `new HashMap<>(100)` gives capacity 128.
  - **Bucket numbers:** checked in Python and by the runnable program.
  - **`List.of(1).contains(null)`:** it really throws an NPE.
  - **The runnable internals program** shows bucket order, CME vs the silent skip, the lost key, BigDecimal and case-insensitive TreeSet "duplicates", the PriorityQueue heap order, `Arrays.asList`, `subList` invalidation, and measured timings: 2000 `contains` calls took about 400 ms on an ArrayList vs 0.2 ms on a HashSet; 2000 `get(n/2)` calls took 0.1 ms on an ArrayList vs about 135 ms on a LinkedList, with n = 10⁵.
- **New practice set: [day-44-practice-problems.md](../day-44-practice-problems.md)** (10 problems).
  - **Problem 2:** the solution prints the real `HashMap`'s iteration order, which the Python model of hash spreading, masking and resizing reproduces exactly, including on a 10⁵-key input.
  - **Problem 3:** the solution runs the real buggy for-each/remove loop, and a Python model of `hasNext`/`next`/modCount predicts every CME and every silent skip.
  - **All problems:** samples plus 200 random cases each; full-size inputs ran in ≤ 0.27 s, and four large inputs also matched the brute force.
- **Trackers:** INDEX row 44; flashcards 701 → 715; weak spots #148–151; 4 cheatsheet rows plus a trap line.

### Day 45: lambdas and functional interfaces (note + practice set)
- **New note: [day-45-lambdas-functional-interfaces.md](../day-45-lambdas-functional-interfaces.md)** (464 lines, 16 sections, 4 dry-run tables). It covers lambda syntax, the `java.util.function` toolbox, the four kinds of method reference, capture and "effectively final", `this` in a lambda vs an anonymous class, composition, checked exceptions, and the internals: the real `javap` invokedynamic, the synthetic `lambda$` method, LambdaMetafactory and hidden classes. A runnable program shows non-capturing vs capturing instances, the null-receiver NPE at creation time, and a measured boxing cost (20M calls: 52 ms with `Function<Integer, Integer>` vs 5 ms with `IntUnaryOperator`).
- **Facts checked with javac/java 21 before writing:** `java.util.function` has 43 interfaces (counted with jimage); `Integer::toString` as a `Function<Integer, String>` is an "invalid method reference" (ambiguous); `var f = x -> x` gives "cannot infer type"; a lambda parameter can't shadow a local; a recursive `computeIfAbsent` on a HashMap throws CME.
- **Found while building the practice set:** an `andThen` chain built in a loop overflows the stack. On this box, 5,000 steps worked and 10,000 threw `StackOverflowError` (the same happened with 10⁴ chained `Consumer`s). I lowered the limits of problems 1 and 4 to 1,000, added a hint explaining why, and added a "Chain depth" corner (a paragraph plus a checklist row) to the note. I also added a weak spot, a flashcard and a cheatsheet trap line.
- **New practice set: [day-45-practice-problems.md](../day-45-practice-problems.md)** (798 lines, 10 problems). Every problem passed its samples and 200 random cases against an independent Python brute force. Problem 3's brute force emulates Java's 64-bit wrap and truncating division. Problem 6's uses a multi-pass stable sort. Problem 10's uses a different model (a list of all states plus a pointer). Full-size inputs ran in ≤ 0.38 s, except problem 1 (10⁸ lambda calls), which took 1.34 s.
- **Trackers:** INDEX row 45; flashcards 715 → 729; weak spots #152–154; 4 cheatsheet rows plus a trap line.

### Day 46: the Streams API (note + practice set)
- **New note: [day-46-streams-api.md](../day-46-streams-api.md)** (574 lines, 16 sections, 4 dry-run tables: `dropWhile` vs `filter`, `groupingBy` element by element, who prints what in a lazy pipeline, and parallel `reduce` with a fake identity). Every intermediate and terminal operation has the loop it replaces and its time and memory cost. The internals section explains the linked list of stages, sink chains, vertical execution, the `sorted` barrier and the pipeline flags. Two runnable programs: **StreamsInside** shows laziness, short-circuit, single use, the barrier, `count()` skipping `map` on a sized source, the stage classes, and measured times (loop 8 ms, IntStream 7 ms, boxed Stream 31 ms for 10⁷ elements). **ParallelTraps** shows lost updates (19,751 of 100,000 elements kept), `reduce(10, sum)` = 50 instead of 20, subtraction giving 0 instead of −36, unordered `forEach`, 8 threads including `main`, and parallel being slower for 1,000 elements but about 7× faster for 5 × 10⁷.
- **Facts checked with a JDK 21 test program before writing:** `toMap` duplicate-key and null-value exceptions; a null key in `groupingBy` throws NPE; `toList()` is unmodifiable and allows null; `partitioningBy` always has both keys; the empty-stream results; `Stream.of(int[])` has one element; and that passing a collector straight into `println` can fail to compile because the `println` overloads are ambiguous.
- **Caught by the cross-check (practice problem 6, "Trace the Lazy Pipeline"):** my first Python model of the stream got 6 of 200 random cases wrong. Each had two `sorted` stages. The JDK skips the second sort when the SORTED flag is already set, so elements pass straight through it. I fixed the model, added a hint, a weak spot and a flashcard, and corrected section 8 of the note. The model then matched 1,000 random cases plus a 10⁵-element, 10-stage input with an 881,138-line trace.
- **New practice set: [day-46-practice-problems.md](../day-46-practice-problems.md)** (699 lines, 10 problems). Every problem passed its samples and 200 random cases (1,000 for problem 6) against an independent Python brute force. Full-size inputs ran in ≤ 0.39 s, except problem 6's huge trace (0.77 s). Problems 1, 3, 6 and 10 also matched the brute force on full-size inputs.
- **Trackers:** INDEX row 46; flashcards 729 → 744; weak spots #155–158; 5 cheatsheet rows plus a trap line.

### Day 47: Optional, immutability and records (note + practice set)
- **New note: [day-47-optional-immutability-records.md](../day-47-optional-immutability-records.md)** (507 lines, 15 sections, 4 dry-run tables: an Optional chain on three inputs, a mutable-state leak without a defensive copy, view vs copy, and a compact constructor normalising an email). The internals section has the real `javap` of a record: a `final` class extending `java.lang.Record`, with `invokedynamic` + `ObjectMethods.bootstrap` for `equals`/`hashCode`/`toString`. A runnable program (**RecordsInside**) shows the reflection view, the generated methods and validation, shallow immutability vs a defensive copy, the array trap, view vs copy, the Optional traps, record patterns, and the `Integer` cache.
- **Facts checked with javac/java 21 before writing:** `Optional.of(null)` throws NPE; `map(s -> null)` gives empty; `Optional` is not `Serializable`; the javac errors for an instance field in a record, `extends` on a record, an unassigned field in a non-compact canonical constructor, and assigning a record field; `Map.of` duplicate keys give "duplicate key: a"; the `Range`/`Email`/`Course` snippets compile and run.
- **Fixed while writing:** I worded the Brian Goetz quote to match what he actually wrote, and attributed only rules 1 to 4 to *Effective Java* Item 17. The "leak" dry run's copy row now correctly shows `[a]`, because the copy is taken at construction.
- **New practice set: [day-47-practice-problems.md](../day-47-practice-problems.md)** (783 lines, 10 problems). Every problem passed its samples and 200 random cases against an independent Python brute force. The brute forces use deliberately different methods: problem 5 copies whole tuples per version, and problem 7 marks covered points. Problem 10 runs a **real `HashSet`** with mutated keys, and a Python model of "the cached hash is compared before `equals`" predicts every answer, including `"Aa"`/`"BB"` hash collisions. Full-size inputs ran in ≤ 0.29 s, and problems 3, 5 and 10 also matched the brute force on full-size inputs.
- **Trackers:** INDEX row 47; flashcards 744 → 760; weak spots #159–161; 5 cheatsheet rows plus a trap line.

### Day 48: concurrency basics (note + practice set)
- **New note: [day-48-concurrency-basics.md](../day-48-concurrency-basics.md)** (618 lines, 17 sections, 4 dry-run tables: lost update, deadlock timeline, CAS retry, concurrent `ConcurrentHashMap` puts). It covers threads and their states, atomicity/visibility/ordering and the happens-before rules, `synchronized`, `volatile` (with correct double-checked locking), atomics, ExecutorService (pool types, `ThreadPoolExecutor` rules, sizing, CompletableFuture), and ConcurrentHashMap internals step by step, compared with Java 7 segments. A runnable program (**ConcurrencyInside**, run 4 times with consistent results) shows:
  - **Lost updates:** a plain counter and a `volatile` counter both lost updates; `synchronized` and `AtomicInteger` were exact.
  - **A stale flag:** a non-volatile stop flag was never seen by a spinning thread.
  - **Thread states:** NEW, TIMED_WAITING, WAITING, BLOCKED and TERMINATED were all observed.
  - **Deadlock:** `ThreadMXBean` found 2 deadlocked threads.
  - **Executors:** an exception hidden in a Future; rejection after `shutdown`.
  - **Maps under 8 threads:** `ConcurrentHashMap` counted all 800,000 merges, while `HashMap` lost about 10,000.
- **Found while writing:** `for (Future<Integer> f : pool.invokeAll(List.of(() -> 1, ...)))` does not compile ("Future<Object> cannot be converted to Future<Integer>"), because the lambdas get no target type there. The program now uses a typed list, and the note and a flashcard explain why.
- **New practice set: [day-48-practice-problems.md](../day-48-practice-problems.md)** (776 lines, 10 problems). Problems 1 to 8 use **real threads** (pools, latches, atomics, nested locks, `wait`/`notifyAll`, `BlockingQueue`, Futures, CompletableFuture), yet their answers are deterministic. Every problem passed its samples and 200 random cases against a Python brute force.
- **Deadlock check for problem 4:** I tested a version with the naive lock order (`from` then `to`) on 16 threads sending money back and forth between two accounts. It really deadlocked (TimeoutException), while the ordered version finished in 0.14 s.
- **Timing:** full-size inputs ran in ≤ 0.5 s. I lowered the limits of problems 5 and 6 after measuring them: hand-offs between threads are slow (10⁵ round-robin words took 2.4 s, and 10⁶ items through a 16-slot queue took 3.4 s). Problems 1, 3, 4, 8 and 10 also matched the brute force (or an exact check) on full-size inputs.
- **Trackers:** INDEX row 48; flashcards 760 → 777; weak spots #162–165; 6 cheatsheet rows plus a trap line.

### Mock Interview 5 and quiz 8: Java core, Days 42 to 48 (same session)
- **New file: [mock-interview-5.md](mock-interview-5.md)** (778 lines). It is the first Java core mock and has two parts. **Part A** is 53 minutes of coding: 8 new problems (custom checked exceptions with a kept cause, generic `smallestK` with `Comparator<? super T>` and a size-k max-heap, a TreeMap calendar, a predicate rule engine built from a postfix rule, a nested `groupingBy` sales report, a `Comparable` version record with `Optional` parsing, a parallel digit histogram with `AtomicLongArray`, and a simulation of ThreadPoolExecutor's submit rules). **Part B** is 12 spoken "what happens if" questions. Each problem has a model answer (code commented on every line), complexity, why it works, common mistakes, follow-ups and a score table (44 points).
- **Verified:** every Part A solution passed its samples and 200 random cases against a separate Python brute force, with 0 bad. Problem 8's brute is a time-stepped simulation, not the event-heap solution, so a shared logic error is unlikely. I timed every problem at its full limits (2·10⁵ lines): all ran in ≤ 0.36 s. The large outputs of problems 1, 2, 5, 6 and 7 also matched the brute. All 12 Part B claims (finally overriding a return, reverse close order, heap pollution, a mutated HashSet key, `Arrays.asList` vs `List.of`, `andThen` vs `compose`, lazy `peek`, single-use streams, `orElse` vs `orElseGet`, record equality with arrays, an `AtomicInteger` from 4 threads) were run on JDK 21.
- **Found while writing:** Java's `split("\\.")` drops trailing empty strings, so `1.2.3.` parses as a valid version. This became part of problem 6's task, a sample and a weak spot (#169). The pool simulation needs core ≥ 1: with core = 0 the real executor starts a thread anyway, which the simplified rules don't model. The constraints now say so, and a follow-up question explains it.
- **New file: [quiz-2026-12-04d.md](quiz-2026-12-04d.md)** (147 lines). Quiz 8 has 17 questions: 15 tracing or "does it compile" questions and 2 scenarios. Every printed answer comes from a scratch program run on JDK 21. The three "does it compile" answers quote the real javac errors. Two surprises are now weak spots: removing the second-to-last element in a for-each throws no ConcurrentModificationException, and a bound method reference `ns::length` on null throws as soon as it is created.
- **Trackers:** INDEX links to both files; flashcards 777 → 794 (+10 mock, +7 quiz; I recounted the cards and the total matches); weak spots #166–169; 3 cheatsheet rows (postfix rules → predicates, multi-field ordering → Comparable record, ThreadPoolExecutor sizing) plus 3 trap notes. Day 48's practice set already links to the mock.

## Away session 7 (4 Dec 2026, from 2:03 PM IST): more Java topics (Days 49 to 53)
> **In one line:** the new Java notes for Days 49 to 53.
>
> **Picture:** another new shelf of books.


### Day 49: JVM memory and garbage collection (note + practice set)
- **New note: [day-49-jvm-memory-gc.md](../day-49-jvm-memory-gc.md)** (651 lines, 18 sections, 4 dry-run tables: where each value lives, objects through young GCs, a ThreadLocal leak on a pool, plus the measured size table). It covers the memory map, object layout, reachability and generations, Serial/Parallel/G1/ZGC, reference types, leak patterns, the OutOfMemoryError family, and reading GC logs, thread dumps and heap dumps with WildFly `standalone.conf` flags and `server.log` examples. The GC log and thread dump excerpts are real output captured on this box (JDK 21), not invented.
- **Two runnable programs** (output pasted from JDK 21): memory pools and collectors under `-Xmx64m`; object sizes measured through the in-process `gcClassHistogram` command (16/16/24/24/24/16/24/24 bytes, matching the table); 10 young GCs for 286 MB of garbage; an unreachable cycle and a weak reference collected while a soft one survived; a StackOverflowError at about 22,000 frames (4.2 million with a 64 MB thread stack); `Java heap space` and `Requested array size exceeds VM limit`; and a ThreadLocal leaking alice's value into the next request.
- **Checked while writing:** `java -XX:+PrintFlagsFinal` confirmed G1 as the default, a 4 GB default max heap (1/4 of 16 GB), 2 MB regions, a tenuring threshold of 15 and a 1 MB default stack. With `-Xmx40g` compressed oops switch off but compressed class pointers stay on, so I corrected a draft sentence that said the header grows to 16 bytes. Only 15 one-megabyte arrays fit in a 32 MB heap because each is humongous and takes two regions; the note explains it.
- **Fixed during verification:** on JDK 21 a direct-memory OOM says `Cannot reserve 262144 bytes of direct buffer memory (allocated: …, limit: …)`, not `Direct buffer memory` (checked with `-XX:MaxDirectMemorySize=1m`). The note's OOM table, practice problem 6, its brute force and a weak spot (#173) now cover both wordings.
- **New practice set: [day-49-practice-problems.md](../day-49-practice-problems.md)** (799 lines, 10 problems). Every solution passed its samples and 200 random cases against a Python brute force written a different way: the object-size brute places fields byte by byte, retained size uses iterative dominator sets, and reachability uses a fixed point. The object-size model was also checked against real JDK 21 class histograms for 13 layouts. Full-size inputs ran in ≤ 0.31 s (problem 4 in 0.78 s), including a 10⁶-node path for the iterative tree walk.
- **Trackers:** INDEX row 49; flashcards 794 → 817; weak spots #170–173; 4 cheatsheet rows plus a trap line.
- **Tooling:** `fill.py` now reads an optional `// JVMFLAGS:` comment so a note's program can run with flags such as `-Xmx32m` (backed up first).

### Day 50: Java I/O and NIO (note + practice set)
- **New note: [day-50-java-io-nio.md](../day-50-java-io-nio.md)** (506 lines, 17 sections, 4 dry-run tables: UTF-8 vs Latin-1 decoding, buffered reads of a 20-byte file, ByteBuffer states, and grouping log lines into entries). It covers streams and charsets, buffering internals, try-with-resources over decorator chains, the `Files` toolbox, NIO channels and buffers, reading big log files (tail, rotation, gzip, multi-line WildFly entries), and Data/Object/GZIP streams.
- **Checked before writing:** on JDK 21, `Files.readAllLines` and `Files.readString` throw `MalformedInputException` on a lone Latin-1 byte, `Files.lines` wraps it in `UncheckedIOException`, and `FileReader` replaces it with U+FFFD (65533). The default charset is UTF-8.
- **Runnable program** (output pasted from JDK 21): it writes a 38 MB, 404,000-line log to a temporary folder and measures unbuffered vs buffered `read()` (about 12× per byte), `readLine`, `Files.lines` and a memory-mapped scan. The mapped scan was slower here, and the note says so: mapping is not magic. The program also shows 400,000 entries vs 404,000 lines, the last 2 lines read from 204 bytes, strict vs lenient decoding, 0 bytes on disk before `close()`, ByteBuffer positions matching the dry run, and gzip at about 20:1. It deletes everything at the end. I worded the timing claims as ranges ("more than 10×"), because the timings change slightly from run to run.
- **New practice set: [day-50-practice-problems.md](../day-50-practice-problems.md)** (920 lines, 10 problems). Every solution passed its samples and 200 random cases against a Python brute force. Problems 2, 5 and 7 had 1,000 extra cases. The UTF-8 decoder is checked against Python's own decoder (`errors="replace"`), the path-traversal problem against `posixpath.normpath`, and the CSV parser against a regex tokenizer.
- **Bugs found by the checks and fixed:**
  - The ByteBuffer brute force showed unwritten bytes as `?`, while Java showed `\0`. A real heap buffer is zero-filled, so both now print `0`.
  - The CSV brute's regex backtracked and split a `""` pair to find a closing quote. It now uses a possessive quantifier, matching RFC 4180's left-to-right rule.
  - At full size, problem 9 looped once per 8 KB buffer (10¹² chars = hours). It now uses arithmetic. Problem 2's `String.format` per code point cost 1 s; manual hex formatting brought it to 0.4 s.
  - All full-size inputs now run in ≤ 0.6 s.
- **Trackers:** INDEX row 50; flashcards 817 → 838; weak spots #174–177; 5 cheatsheet rows plus a trap line.
- **Note on process hygiene:** while stopping the hung problem 9 timing run I used a broad `pkill -f Main` pattern. It was meant only for my own test JVM. From now on I'll stop processes by their exact PID.

### Day 51: SOLID and core design patterns (note + practice set)
- **New note: [day-51-solid-design-patterns.md](../day-51-solid-design-patterns.md)** (654 lines, 18 sections, 3 dry-run tables: Square vs Rectangle under LSP, double-checked locking without `volatile`, and a listener unsubscribing during notification). It covers SOLID, five singleton variants and how they break, factories, builders, Strategy, Observer, Decorator vs Proxy, patterns in the JDK and Spring, and when not to use a pattern.
- **Runnable program** (output pasted from JDK 21): the holder class is initialised only on the first `get()`; reflection creates a second plain singleton, but a guarded constructor and an enum stop it ("Cannot reflectively create enum objects"); serialization makes a new object unless `readResolve` or an enum is used; 64 racing calls run the DCL constructor once; decorator order logs 5 vs 2 calls; the builder rejects bad input; the Square gives 16 where 20 was expected; `Integer.valueOf(127)` is cached, 128 isn't.
- **Correction found by running it:** my first draft said a listener removing itself from an `ArrayList` always throws CME. With 3 listeners, removing the 2nd ends the loop quietly (`cursor == size`) and skips the 3rd; with 4 it throws. The dry run now uses 4 listeners, and the note, a flashcard and weak spot #180 explain the silent skip.
- **New practice set: [day-51-practice-problems.md](../day-51-practice-problems.md)** (1,049 lines, 10 problems). Every solution passed its samples and 300 random cases (plus a second run of 200) against Python brute forces. Problem 3's Java solution uses the real `ArrayList` and `CopyOnWriteArrayList` iterators, so the brute's hand model of the iterator was checked against the JDK. Problem 10's cache model was checked against the real `-XX:AutoBoxCacheMax=1000` flag. At full limits all solutions run in ≤ 0.32 s, except problem 9 (classloaders) at about 1.1 s.
- **Bugs found and fixed:** the LCOM4 brute sorted field names as `f0, f1…` and crashed on the sample's real names; it now uses declaration order. A hint in problem 8 described the wrong direction for the fix; it was rewritten.
- **Trackers:** INDEX row 51; flashcards 838 → 860; weak spots #178–181; 5 cheatsheet rows plus a trap line.

### Day 52: Modern Java 17–21 (note + practice set)
- **New note: [day-52-modern-java.md](../day-52-modern-java.md)** (677 lines, 19 sections, 6 dry-run tables: inferred types, fall-through vs arrows, text-block stripping, `instanceof` flow scoping, a pattern switch, and virtual threads on 2 carriers). It covers `var`, switch expressions, text blocks, records and sealed types, pattern matching for `instanceof` and `switch`, record patterns, virtual threads and pinning, and the small everyday additions.
- **Checked on JDK 21 before writing:**
  - an exhaustive enum switch throws `MatchException` when only the enum is recompiled with a new constant;
  - unnamed `_` patterns are rejected without `--enable-preview`;
  - `case null` works on String switches;
  - dominance and "does not cover all possible input values" errors appear as described;
  - pattern switches compile to `invokedynamic typeSwitch`;
  - `--release 17` rejects unconditional `instanceof` patterns;
  - jshell's `/vars` gives the exact intersection type of `List.of(1, "a")`.
- **Runnable program** (output pasted): all features, plus 10,000 virtual threads sleeping 100 ms in about 150 ms (200 platform threads need about 1 s for 2,000 tasks), and pinning: 64 sleeps inside `synchronized` took about 800 ms on 8 carriers vs about 100 ms with `ReentrantLock`. Text-block content lines in the program can't carry `//` comments (the comment would become part of the string), and the note says so.
- **Fixes while writing:** my first draft of the virtual-thread timeline had muddled rows at 11–13 ms; I redid it step by step. The first part 9 of the program printed a hard-coded `toString`; it now prints the real one.
- **New practice set: [day-52-practice-problems.md](../day-52-practice-problems.md)** (1,047 lines, 10 problems). Every solution passed its samples and 300 random cases against Python brute forces (problem 3 also 1,000). Extra checks against the real compiler and JVM:
  - P3's type rules against jshell on 236 expressions;
  - P4's dominance and exhaustiveness rules against javac on 1,500 generated switches;
  - P5's record-pattern null rules against the JVM on 900 cases;
  - P1, P8, P9 and P10 call the real JDK (`stripIndent`/`translateEscapes`, `LinkedHashMap.reversed()`, the six list factories, records).
- **What those checks found:**
  - javac treats `when true` as unguarded;
  - anything after `default` is dominated, even `case null`;
  - javac skips the exhaustiveness check in a file that already has other errors, so I checked in two passes;
  - one unusual shape, a sealed interface under a non-sealed one, behaved differently in javac than the rule as I modelled it, so I left it out of the tests and the problem says so.
- **Bugs found and fixed:** P9's brute treated `print` of an unset variable as NPE (Java prints `null`); a big-input generator for P4 referenced a nonexistent parent. At full limits all solutions run in ≤ 0.24 s. A one-off "failure" in P3 was the JVM's `hsperf` warning landing in stdout; the rerun of 1,000 cases was clean.
- **Trackers:** INDEX row 52; flashcards 860 → 882; weak spots #182–185; 4 cheatsheet rows plus a trap line.


### Day 53: Unit testing with JUnit 5 (note + practice set)
- **JUnit isn't installed on this box** (no jar, no `~/.m2`), and I didn't download it. The note shows real JUnit 5 syntax for reference (labelled as not run) and runs everything else with a hand-made harness: its own `@Test`/`@BeforeEach` annotations, a reflection-based runner with a new instance per test, and `eq`/`isTrue`/`arrEq`/`throwsEx` checks. A table maps each JUnit feature to its harness equivalent.
- **New note: [day-53-unit-testing-junit5.md](../day-53-unit-testing-junit5.md)** (820 lines, 20 sections, 3 dry-run tables: designing lowerBound tests, the lifecycle of a class with two tests, and a mutant against a typical vs a boundary test).
- **Two runnable programs** (output pasted):
  - the harness runs 7 tests on earlier DSA code (lowerBound, balanced brackets, merge intervals, an LRU cache), one deliberately wrong: 6 passed, 1 failed;
  - section 13 shows the exact lifecycle order (`@AfterEach` runs even after a failure), a seeded differential test that found the buggy closed-range search's smallest failing input `[2], x = 4` after 2,000 cases, hand-made mutation testing (one typical test killed 3 of 5 mutants, the boundary table 4 of 5, and the survivor is an equivalent mutant), a stub/mock/fixed-clock checkout, two tests that pass in one order and fail in the other through a static list, and a race that lost about 290,000 of 800,000 updates.
- **Fixes while writing:** the unrun JUnit example was missing the `org.junit.jupiter.params` imports for `@ParameterizedTest`/`@CsvSource`; added. Several Java lines had no comment (class headers, `try {`, method headers); all now have one. I also dropped a wrong day reference for `BigDecimal` (it is Day 2, not Day 43).
- **New practice set: [day-53-practice-problems.md](../day-53-practice-problems.md)** (1,079 lines, 10 problems). Every solution passed its samples and 300 random cases against Python brute forces. Extra checks:
  - problem 5's checker re-implements `java.util.Random` in Python; it matched the JDK on 98,000 draws, including bounds where the rejection loop matters (`2³⁰ + 1`, `1.5·10⁹`, `Integer.MAX_VALUE`);
  - full-size inputs for all 10 problems were also compared with the brute forces: all equal, and all solutions run in ≤ 0.25 s, except problem 5's no-failure worst case (13.6 million draws), which takes 0.54 s.
- **Fixed while building:** two hints described the samples wrongly (P7's `noMore` and P9's coverage numbers); I rewrote them from the real outputs. P9's sample 3 ends with an empty line that the markdown trims, so the solution now accepts a missing last line.
- **Limits:** P6's `@CsvSource` rules and P3's lifecycle rules follow the JUnit user guide. JUnit isn't here, so they were checked only against my own Python model, not against JUnit itself; problem 6 says so in a hint.
- **Trackers:** INDEX row 53; flashcards 882 → 904; weak spots #186–189; 4 cheatsheet rows plus a trap line.

### Mock Interview 6 and quiz 4 Dec (e): Days 49 to 53
- **New: [mock-interview-6.md](mock-interview-6.md)** (861 lines): 52 minutes of coding (8 new problems) + a 15-minute spoken round (12 questions). Problems: a leak alarm from GC logs (sliding-window minimum), strong vs weak references after a GC, a size-based rolling log appender, undo/redo with the Command pattern, an order state machine on an exhaustive enum switch, an expression simplifier with sealed types and record patterns, flaky vs broken tests from CI history, and a golden-file diff with LCS. None repeat a practice-set problem.
- **Verified:** every model answer passed its samples and 300 random cases against a separate Python version, and full-size inputs (up to 10⁶ records, a 3000 × 3000 diff) gave the same output as the Python version, all in ≤ 0.5 s. The simplifier's checker also confirms the simplified tree has the same value as the original for every x. The spoken round's printed results were run on JDK 21: a two-object cycle collected through a `WeakReference` check, default charset `UTF-8`, the three `ByteBuffer` states, `Cannot reflectively create enum objects`, `LocalDate.now(clock)` giving 2027-01-01 in Asia/Kolkata vs 2026-12-31 in UTC, and javac's "dominated by a preceding case label".
- **Fixed while building:** the first expression generator ignored its leaf budget (trees with up to 86 leaves, which could overflow `long`, and mostly folded to 0); it now builds trees with an exact leaf count (at most 18). Two model answers had clumsy one-liners (survivor printing, backup naming); I rewrote them as plain loops before building.
- **New: [quiz-2026-12-04e.md](quiz-2026-12-04e.md)** (152 lines, 17 questions with answers). All 14 code answers were checked on JDK 21, including `-Xmx64m` for the OOM question, a separate run proving an unclosed `BufferedWriter` leaves 0 bytes after the JVM exits, and javac for the two "does it compile" questions. Snippet comments only describe the code, so they don't give answers away; the text block's content lines and opening line can't carry comments, and the quiz says so.
- **Trackers:** INDEX Revision lines for both; flashcards 904 → 921; weak spots #190–192; 3 cheatsheet rows plus a trap line. My first weak-spot draft repeated two existing items (#39 StackOverflowError is not an Exception, #172 `-Xmx` equal to the container limit); I restored the backup and replaced them with two new ones (a fixed `Clock` still has a zone; `WeakHashMap` keys that never go away).

### Master revision guide and 30-day plan (Days 1 to 53)
- **New: [master-revision.md](master-revision.md)** (2,269 lines). It has one section per day (53), and each section has an "In one line" summary and a picture, plus:
  - a 3-bullet summary;
  - a must-know Java template with a comment on every line;
  - at least 3 top traps;
  - the top 3 interview questions with short answers;
  - links to the full note and its practice set.
  - It opens with "How to use this guide" and ends with an every-corner table (13 corner cases, each mapped to its days) and "The night before".
- **Verified:** a checker compiled each day's template on JDK 21 and checked the structure of every section (summary bullets, number of traps and questions, every link resolving, a comment on every Java line). Then 52 separate test programs (T02–T53; Day 1’s template only prints, so compiling it is the check) called the templates on known answers and corner cases, for example:
  - `power(1, Integer.MIN_VALUE)`;
  - KMP overlapping matches;
  - LRU eviction order;
  - `toMap` duplicate keys throwing;
  - 160,000 concurrent increments with none lost;
  - 10,000 virtual threads in under 5 s;
  - a fixed `Clock` giving "afternoon" in Asia/Kolkata for 09:00 UTC.
  All passed.
- **Fixed while building:** the Day 18 `power` template handled negative exponents in a confusing one-liner, so I replaced it with a `long` exponent (which also makes `-Integer.MIN_VALUE` safe). The Day 49 demo printed a check that was always true (a weak reference "may be cleared"), so I removed it. A Day 7 trap was reworded: widening beats varargs.
- **New: [30-day-revision-plan.md](30-day-revision-plan.md)** (110 lines). Four weekly tables, two final days and a 7-day short version. A script checked that all 53 notes and 53 practice sets appear exactly once, that all 6 mocks and 9 quizzes appear, and that all 143 links resolve.
- **Trackers:** two INDEX Revision lines. No new flashcards or weak spots, because these files summarise existing material.
