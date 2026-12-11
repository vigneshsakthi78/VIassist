# Mock Interview 6: 52 minutes coding + 15 minutes talking, Java in production (Days 49 to 53)

**What this is:** a sixth practice interview, about Java **as it runs on real servers**: memory and garbage collection, files and logs, design patterns, modern Java 17–21 and testing. Interviews for backend roles often mix a short coding task with "what happens in production when…" questions, so this mock has both. None of the problems appear in the Day 49 to 53 practice sets. Model answers are at the bottom, behind spoiler dots.

**How to run it:** set a 52-minute timer for Part A and follow the time budgets. For each problem, **say your design out loud first** (which types, which data structure, which pattern or Java feature) and only then code. Run the samples and add one edge case of your own. Then do Part B with the answers covered: say each answer out loud in 60 to 90 seconds, as you would to an interviewer.

## Part A: coding
> **In one line:** the coding problems: read each task, plan out loud, then write the code before you peek.
>
> **Picture:** a timed practice match before the real game.


| # | Problem | Main idea | Day to revisit | Level | Time |
|---|---------|-----------|----------------|-------|------|
| 1 | Leak Alarm From GC Logs: the Rising Floor | the "floor" = minimum heap-after-GC over the last w collections, kept with a monotonic deque | [49](../day-49-jvm-memory-gc.md) | ⭐⭐ | 6 min |
| 2 | What Does a GC Leave Behind? Strong vs Weak References | mark from the roots along **strong** edges only; weak references to unmarked objects are cleared | [49](../day-49-jvm-memory-gc.md) | ⭐⭐ | 6 min |
| 3 | A Size-Based Rolling Log Appender | a deque of file sizes: rotate = drop the oldest backup, shift names, start a new empty file | [50](../day-50-java-io-nio.md) | ⭐⭐ | 6 min |
| 4 | Undo and Redo With the Command Pattern | each edit is a Command object with `execute` and `undo`; two stacks; a new edit clears redo | [51](../day-51-solid-design-patterns.md) | ⭐⭐ | 6 min |
| 5 | An Order State Machine on an Exhaustive Enum Switch | `enum State` + a nested `switch` without `default` at the top level, so a new state can't be forgotten | [51](../day-51-solid-design-patterns.md), [52](../day-52-modern-java.md) | ⭐ | 5 min |
| 6 | Simplify an Expression Tree With Sealed Types and Record Patterns | `sealed interface Expr permits Num, X, Add, Mul` + records; bottom-up rewriting with pattern `switch` | [52](../day-52-modern-java.md) | ⭐⭐⭐ | 9 min |
| 7 | Read CI History: Flaky, Broken or Fixed? | group results per test and per commit; both outcomes on one commit = flaky; otherwise read the per-commit pattern | [53](../day-53-unit-testing-junit5.md) | ⭐⭐ | 6 min |
| 8 | Golden-File Test: a Minimal Line Diff | LCS table over lines, then walk it to print `-`, `+` and unchanged lines | [53](../day-53-unit-testing-junit5.md), [50](../day-50-java-io-nio.md) | ⭐⭐⭐ | 8 min |

All inputs come on standard input; print answers to standard output.

---

### Problem 1: Leak Alarm From GC Logs: the Rising Floor ⭐⭐ (6 min)
**Task:** A WildFly server logs, for every garbage collection, the time and the heap used **after** the GC (in MB). A single high value means nothing (the GC may simply not have run for a while), but if even the **lowest** after-GC value of the last `w` collections is above `p%` of the maximum heap `M`, live data keeps growing: a leak or an undersized heap. For each GC from the `w`-th on, compute that floor; print the first time it exceeds `p%` of `M` (strictly), or, if it never does, the highest floor seen.

**Input:** `n w M p`, then n lines `time afterMB` in increasing time.

**Output:** `ALERT at t = T: floor F MB > p% of M MB` or `OK: highest floor F MB` (`OK: highest floor n/a (fewer than w GCs)` if n < w).

**Sample input 1**
```
6 3 200 50
10 80
20 95
30 90
40 110
50 120
60 105
```
**Sample output 1**
```
ALERT at t = 60: floor 105 MB > 50% of 200 MB
```
**Sample input 2**
```
4 2 100 90
5 40
9 85
12 30
20 60
```
**Sample output 2**
```
OK: highest floor 40 MB
```
**Constraints:** 1 ≤ w ≤ n ≤ 10⁶; 1 ≤ M ≤ 10⁶; 1 ≤ p ≤ 100; 0 ≤ afterMB ≤ M.

---

### Problem 2: What Does a GC Leave Behind? Strong vs Weak References ⭐⭐ (6 min)
**Task:** Objects `1..n` reference each other with strong (`S a b`: object a holds a normal field pointing to b) or weak references (`W a b`: a holds a `WeakReference` to b). A GC marks everything reachable from the roots through strong references only; everything else is collected, cycles included. Print the survivors, the collected objects (both ascending), and how many weak references held by **surviving** objects now point to a collected object (their `get()` returns `null`; a `WeakHashMap` would drop those entries).

**Input:** `n m`, m lines `S|W a b`, then `r` and the r root ids on one line (empty if r = 0).

**Output:** `survive: …`, `collected: …` (`none` if empty), `cleared weak references: C`.

**Sample input 1**
```
5 5
S 1 2
S 2 3
S 4 5
S 5 4
W 1 4
1
1
```
**Sample output 1**
```
survive: 1 2 3
collected: 4 5
cleared weak references: 1
```
**Sample input 2**
```
3 2
W 1 2
S 2 3
1
1
```
**Sample output 2**
```
survive: 1
collected: 2 3
cleared weak references: 1
```
**Constraints:** 1 ≤ n ≤ 10⁶; 0 ≤ m ≤ 10⁶; references may repeat or point to themselves.

---

### Problem 3: A Size-Based Rolling Log Appender ⭐⭐ (6 min)
**Task:** A logger writes records to `app.log` with a size limit `S` and `K` backups (like a size-rotating file handler). Before writing a record of `x` bytes: if `app.log` is **not empty** and `size + x > S`, rotate: delete `app.log.K` if it exists (its bytes are lost), rename `app.log.i` to `app.log.(i+1)` from the highest down, rename `app.log` to `app.log.1`, and start an empty `app.log`. Then append the record (a record larger than `S` still goes into the empty file). With `K = 0` a rotation simply deletes the current file. Print the final files with their sizes, the number of rotations and the bytes deleted.

**Input:** `S K n`, then n record sizes on one line.

**Output:** `app.log SIZE`, then `app.log.i SIZE` for each existing backup, then `rotations R, bytes deleted D`.

**Sample input 1**
```
10 2 6
4 4 3 7 12 2
```
**Sample output 1**
```
app.log 2
app.log.1 12
app.log.2 10
rotations 3, bytes deleted 8
```
**Sample input 2**
```
5 0 3
3 3 9
```
**Sample output 2**
```
app.log 9
rotations 2, bytes deleted 6
```
**Constraints:** 1 ≤ S ≤ 10⁹; 0 ≤ K ≤ 10⁵; 1 ≤ n ≤ 10⁶; 1 ≤ x ≤ 10⁹.

---

### Problem 4: Undo and Redo With the Command Pattern ⭐⭐ (6 min)
**Task:** Build a tiny editor. Commands: `type s` appends `s`; `delete k` removes the last `k` characters (or all if fewer); `undo` reverts the latest not-yet-undone command; `redo` re-applies the latest undone command. A new `type` or `delete` clears the redo history. If there is nothing to undo or redo, print `i: nothing to undo` / `i: nothing to redo` (i is the 1-based operation number) and continue. Finally print the text and the sizes of the two stacks.

**Input:** `n`, then n operations.

**Output:** The "nothing to …" lines in order, then `text "T" undo U redo R`.

**Sample input 1**
```
7
type hello
type _world
delete 3
undo
undo
redo
type !
```
**Sample output 1**
```
text "hello_world!" undo 3 redo 0
```
**Sample input 2**
```
3
undo
delete 5
redo
```
**Sample output 2**
```
1: nothing to undo
3: nothing to redo
text "" undo 1 redo 0
```
**Constraints:** 1 ≤ n ≤ 2·10⁵; total typed characters ≤ 10⁶; 0 ≤ k ≤ 10⁶; typed strings have no spaces.

---

### Problem 5: An Order State Machine on an Exhaustive Enum Switch ⭐ (5 min)
**Task:** Orders start in `NEW`. Legal transitions: `NEW --pay--> PAID`, `NEW --cancel--> CANCELLED`, `PAID --ship--> SHIPPED`, `PAID --cancel--> CANCELLED`, `PAID --refund--> REFUNDED`, `SHIPPED --deliver--> DELIVERED`, `DELIVERED --refund--> REFUNDED`. `CANCELLED` and `REFUNDED` are final. Apply the events in order; an illegal event is rejected (print `i: id cannot event when STATE`) and leaves the state unchanged. Finally print every order mentioned, sorted by id, with its state.

**Input:** `n`, then n lines `orderId event` (event in lowercase).

**Output:** The rejection lines, then one line `id STATE` per order.

**Sample input 1**
```
7
A1 pay
A1 ship
A2 ship
A1 refund
A1 deliver
A1 refund
A2 cancel
```
**Sample output 1**
```
3: A2 cannot ship when NEW
4: A1 cannot refund when SHIPPED
A1 REFUNDED
A2 CANCELLED
```
**Sample input 2**
```
2
B7 cancel
B7 pay
```
**Sample output 2**
```
2: B7 cannot pay when CANCELLED
B7 CANCELLED
```
**Constraints:** 1 ≤ n ≤ 2·10⁵.

---

### Problem 6: Simplify an Expression Tree With Sealed Types and Record Patterns ⭐⭐⭐ (9 min)
**Task:** An expression is written in prefix form with spaces: `( + a b )`, `( * a b )`, `x`, or a non-negative integer. Simplify it bottom-up (children first): if both children are numbers, fold them into one number; `0 + e` and `e + 0` become `e`; `0 * e` and `e * 0` become `0`; `1 * e` and `e * 1` become `e`. Print the simplified expression (format `(+ a b)`, without spaces inside the parentheses), the node counts before and after, and its value at each given `x`.

**Input:** The expression on one line, `q`, then q values of x.

**Output:** `simplified: …`, `nodes A -> B`, then q lines `x = X: V`.

**Sample input 1**
```
( + ( * 1 x ) ( * ( + 2 3 ) ( + x 0 ) ) )
2
0 4
```
**Sample output 1**
```
simplified: (+ x (* 5 x))
nodes 11 -> 5
x = 0: 0
x = 4: 24
```
**Sample input 2**
```
( * ( + x 1 ) ( + 0 0 ) )
1
7
```
**Sample output 2**
```
simplified: 0
nodes 7 -> 1
x = 7: 0
```
**Constraints:** At most 18 leaves; numbers 0..9; −9 ≤ x ≤ 9, so every value fits in a `long`.

---

### Problem 7: Read CI History: Flaky, Broken or Fixed? ⭐⭐ (6 min)
**Task:** CI results arrive in time order as `commit test P|F`; commits are ordered by first appearance. For each test (sorted by name): if some commit has **both** a pass and a fail, it is `FLAKY` (same code, different result); print the number of result changes in its run sequence. Otherwise take its one result per commit in commit order: all `P` → healthy (not printed); all `F` → `always failing`; `P…PF…F` → `broken by` the first failing commit; `F…FP…P` → `fixed by` the first passing commit; anything else → `unstable across commits` with its number of flips. Then print a summary.

**Input:** `n`, then n lines `commit test P|F`.

**Output:** One line per non-healthy test, then `flaky F, tests T, commits C`.

**Sample input 1**
```
9
c1 LruTest P
c1 ParserTest P
c2 LruTest P
c2 ParserTest F
c2 ParserTest F
c3 LruTest F
c3 LruTest P
c3 ParserTest F
c3 BfsTest F
```
**Sample output 1**
```
BfsTest: always failing
LruTest: FLAKY (2 flips in 4 runs)
ParserTest: broken by c2
flaky 1, tests 3, commits 3
```
**Sample input 2**
```
6
c1 T P
c2 T F
c3 T P
c4 U F
c5 U P
c5 U P
```
**Sample output 2**
```
T: unstable across commits (2 flips)
U: fixed by c5
flaky 0, tests 2, commits 5
```
**Constraints:** 1 ≤ n ≤ 2·10⁵.

---

### Problem 8: Golden-File Test: a Minimal Line Diff ⭐⭐⭐ (8 min)
**Task:** A snapshot ("golden file") test compares a program's output with a stored expected file, ignoring trailing whitespace on each line. If they are equal, print `MATCH: output equals the golden file`. Otherwise print a minimal diff: compute the longest common subsequence of lines, then walk both files from the top: equal current lines are printed with two spaces; otherwise, if removing the golden line keeps the LCS as long as adding the actual line would (`dp[i+1][j] >= dp[i][j+1]`), print `- golden line`, else `+ actual line`. Print the counts first.

**Input:** `n m`, then n golden lines, then m actual lines.

**Output:** `MATCH: …`, or `DIFF: R removed, A added` followed by the diff lines.

**Sample input 1**
```
4 4
GET /a 200
GET /b 200
GET /c 404
done
GET /a 200
GET /b 500
GET /c 404
done
```
**Sample output 1**
```
DIFF: 1 removed, 1 added
  GET /a 200
- GET /b 200
+ GET /b 500
  GET /c 404
  done
```
**Sample input 2**
```
2 2
ok
done
ok  
done
```
**Sample output 2**
```
MATCH: output equals the golden file
```
**Constraints:** 0 ≤ n, m ≤ 3000; lines ≤ 100 characters.

---

## Part B: spoken round (about 15 minutes)
> **In one line:** questions to answer out loud, the way an interviewer would ask them.
>
> **Picture:** a chat across the table with the interviewer.


Cover the answers. Say each one out loud, then compare. Every "what does it print" answer below was checked by running it on JDK 21.

1. ([49](../day-49-jvm-memory-gc.md)) A service runs with `-Xmx2g` in a container with a 2 GiB memory limit and gets killed with exit code 137, with no `OutOfMemoryError` in the log. What happened?
2. ([49](../day-49-jvm-memory-gc.md)) Two objects reference each other and nothing else references them. Can the garbage collector free them?
3. ([49](../day-49-jvm-memory-gc.md)) Name three different `OutOfMemoryError` messages and what each one points to.
4. ([50](../day-50-java-io-nio.md)) On JDK 21, what charset does `new FileReader(file)` use if you don't pass one? Why did this cause bugs before?
5. ([50](../day-50-java-io-nio.md)) A `ByteBuffer.allocate(8)` gets 3 bytes put into it. What are position and limit after `flip()`, and after one `get()` followed by `compact()`?
6. ([50](../day-50-java-io-nio.md)) Why should `Files.lines(path)` be used in try-with-resources, when a `List` from `Files.readAllLines` needn't be?
7. ([51](../day-51-solid-design-patterns.md)) Why is an enum often called the best way to write a singleton in Java?
8. ([51](../day-51-solid-design-patterns.md)) In double-checked locking, why must the field be `volatile`?
9. ([52](../day-52-modern-java.md)) Does `switch (o) { case CharSequence cs -> 1; case String s -> 2; default -> 3; }` compile?
10. ([52](../day-52-modern-java.md)) Why shouldn't you put virtual threads in a pool, and what is pinning?
11. ([53](../day-53-unit-testing-junit5.md)) A test checks an invoice date with `LocalDate.now(clock)` where the clock is fixed at `2026-12-31T20:00:00Z`. What date does it see with zone `Asia/Kolkata`, and why does that matter?
12. ([53](../day-53-unit-testing-junit5.md)) A test passes when run alone but fails when the whole suite runs. How do you find the cause?

---

## Model answers
> **In one line:** full answers for every problem and question; open them only after your own try.
>
> **Picture:** the answer pages at the back of a puzzle book.


Scroll down only after the timer has finished.

.
.
.
.
.

### Part A

#### Answer 1: Leak Alarm From GC Logs: the Rising Floor
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // ArrayDeque, StringTokenizer

public class Main {                                                  // the class must be called Main
    public static void main(String[] args) throws IOException {      // leak alarm: sliding-window minimum of after-GC heap
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        StringTokenizer st = new StringTokenizer(in.readLine());     // "n w M p"
        int n = Integer.parseInt(st.nextToken()), w = Integer.parseInt(st.nextToken()); // events and window size
        long maxHeap = Long.parseLong(st.nextToken()), pct = Long.parseLong(st.nextToken()); // heap size and threshold
        long[] t = new long[n], after = new long[n];                 // time and heap after each GC
        ArrayDeque<Integer> dq = new ArrayDeque<>();                 // indexes with increasing after-values (monotonic deque, Day 15)
        long best = -1;                                              // highest floor seen so far
        for (int i = 0; i < n; i++) {                                // events in time order
            st = new StringTokenizer(in.readLine());                 // "time afterMB"
            t[i] = Long.parseLong(st.nextToken()); after[i] = Long.parseLong(st.nextToken()); // read
            while (!dq.isEmpty() && after[dq.peekLast()] >= after[i]) dq.pollLast(); // larger values can never be a minimum again
            dq.addLast(i);                                           // the new value
            if (dq.peekFirst() <= i - w) dq.pollFirst();             // drop the index that left the window
            if (i < w - 1) continue;                                 // the first window isn't full yet
            long floor = after[dq.peekFirst()];                      // the lowest after-GC value in the last w GCs
            if (floor * 100 > pct * maxHeap) {                       // integer comparison: floor > p% of max
                System.out.println("ALERT at t = " + t[i] + ": floor " + floor + " MB > " + pct + "% of " + maxHeap + " MB"); // first alert
                return;                                              // stop at the first alert
            }
            best = Math.max(best, floor);                            // remember the highest floor
        }
        System.out.println("OK: highest floor " + (best < 0 ? "n/a (fewer than w GCs)" : best + " MB")); // no alert
    }
}
```
- O(n) time (each index enters and leaves the deque once), O(w) space.
- **Why it works:** The minimum over a sliding window is the classic monotonic-deque problem (Day 15): keep indexes whose values increase from front to back; the front is the window minimum.
- Comparing `floor * 100 > p * M` in integers avoids floating-point rounding at the threshold.
- Using the floor, not the latest value, filters out the saw-tooth pattern of a healthy heap (Day 49).
- **Common mistakes:** Alerting on the heap **before** GC (always high); recomputing the minimum of each window from scratch (O(n·w)); using `>=` instead of `>`; forgetting that the first full window ends at index w − 1.

**Follow-up questions the interviewer may ask:**
1. How would you also estimate when the heap will be full? (Fit a line through the floors and extrapolate.)
2. Which GC log lines give the after-GC value for G1? (`Pause Young … 512M->180M(1024M)`: the number after the arrow.)
3. What would you check next if the alarm fires? (A heap dump and a class histogram diff, Day 49.)

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 2: What Does a GC Leave Behind? Strong vs Weak References
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // lists and deque

public class Main {                                                  // the class must be called Main
    public static void main(String[] args) throws IOException {      // which objects survive a GC, which weak references are cleared
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        StringTokenizer st = new StringTokenizer(in.readLine());     // "n m"
        int n = Integer.parseInt(st.nextToken()), m = Integer.parseInt(st.nextToken()); // objects and references
        List<List<Integer>> strong = new ArrayList<>();              // strong edges only: weak ones don't keep objects alive
        for (int i = 0; i <= n; i++) strong.add(new ArrayList<>());  // 1-based
        int[][] weak = new int[m][]; int wc = 0;                     // weak references (holder, target)
        for (int i = 0; i < m; i++) {                                // each reference
            st = new StringTokenizer(in.readLine());                 // "S|W from to"
            char kind = st.nextToken().charAt(0); int a = Integer.parseInt(st.nextToken()), b = Integer.parseInt(st.nextToken()); // fields
            if (kind == 'S') strong.get(a).add(b); else weak[wc++] = new int[] {a, b}; // split by kind
        }
        int r = Integer.parseInt(in.readLine().trim());              // number of GC roots
        boolean[] alive = new boolean[n + 1];                        // marked objects
        ArrayDeque<Integer> stack = new ArrayDeque<>();              // DFS stack (no recursion, Day 49)
        String rootLine = in.readLine();                             // the roots (may be empty)
        st = new StringTokenizer(rootLine == null ? "" : rootLine);  // tolerate a missing line
        for (int i = 0; i < r; i++) { int x = Integer.parseInt(st.nextToken()); if (!alive[x]) { alive[x] = true; stack.push(x); } } // mark roots
        while (!stack.isEmpty())                                     // mark phase
            for (int v : strong.get(stack.pop())) if (!alive[v]) { alive[v] = true; stack.push(v); } // follow strong edges only
        StringJoiner sv = new StringJoiner(" "), dead = new StringJoiner(" "); // survivors and collected, space-separated
        for (int i = 1; i <= n; i++) (alive[i] ? sv : dead).add(String.valueOf(i)); // sweep: everything unmarked is garbage
        int cleared = 0;                                             // weak references held by survivors whose target was collected
        for (int i = 0; i < wc; i++) if (alive[weak[i][0]] && !alive[weak[i][1]]) cleared++; // get() would now return null
        System.out.println("survive: " + (sv.length() == 0 ? "none" : sv)); // survivors
        System.out.println("collected: " + (dead.length() == 0 ? "none" : dead)); // garbage, cycles included
        System.out.println("cleared weak references: " + cleared);  // what a WeakHashMap would drop
    }
}
```
- O(n + m).
- **Why it works:** Java's GC is reachability-based, so the 4 ⇄ 5 cycle in sample 1 is collected even though each object is referenced (reference counting would leak it).
- Weak references are ignored while marking; that's exactly what makes them useful for caches and listeners.
- An explicit stack instead of recursion survives a million-object chain without StackOverflowError (Day 49).
- **Common mistakes:** Following weak edges during marking; counting cleared references held by objects that are themselves collected; recursive DFS on a long chain; thinking cycles are never collected.

**Follow-up questions the interviewer may ask:**
1. What is the difference between weak, soft and phantom references?
2. Why can a `WeakHashMap` still leak if the value references its own key?
3. Why shouldn't `System.gc()` be part of a production design? (It requests a full GC, and is only a hint.)

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 3: A Size-Based Rolling Log Appender
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // ArrayDeque

public class Main {                                                  // the class must be called Main
    public static void main(String[] args) throws IOException {      // a size-based rolling file appender
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        StringTokenizer st = new StringTokenizer(in.readLine());     // "S K n"
        long maxSize = Long.parseLong(st.nextToken()); int keep = Integer.parseInt(st.nextToken()), n = Integer.parseInt(st.nextToken()); // limits
        ArrayDeque<Long> files = new ArrayDeque<>();                 // front = app.log, then app.log.1, app.log.2, ...
        files.addFirst(0L);                                          // an empty app.log
        long lost = 0; int rotations = 0;                            // counters
        st = new StringTokenizer(in.readLine());                     // record sizes
        for (int i = 0; i < n; i++) {                                // each log record
            long rec = Long.parseLong(st.nextToken());               // its size in bytes
            if (files.peekFirst() > 0 && files.peekFirst() + rec > maxSize) { // it wouldn't fit: rotate first
                rotations++;                                         // count it
                if (files.size() > keep) lost += files.pollLast();   // the oldest backup (app.log.K) is deleted
                files.addFirst(0L);                                  // renames shift every file by one; a new empty app.log
            }
            files.addFirst(files.pollFirst() + rec);                 // append to app.log (a too-big record goes into an empty file anyway)
        }
        StringBuilder sb = new StringBuilder(); int idx = 0;         // output
        for (long size : files) {                                    // current file first, then backups
            sb.append(idx == 0 ? "app.log" : "app.log." + idx).append(' ').append(size).append('\n'); // name and size
            idx++;                                                   // next backup number
        }
        sb.append("rotations ").append(rotations).append(", bytes deleted ").append(lost).append('\n'); // summary
        System.out.print(sb);                                        // print once
    }
}
```
- O(n) with a deque (each rotation is O(1)).
- **Why it works:** Renaming every backup on each rotation is O(K) on disk but O(1) in the model: pushing a new front onto a deque shifts every index by one for free.
- The "not empty" check makes oversized records land in their own file instead of rotating forever.
- This is why `server.log.1` is always the newest backup and why the oldest logs vanish silently (Day 50).
- **Common mistakes:** Rotating after writing instead of before; rotating an empty file for an oversized record; deleting `app.log.(K+1)` (off by one); forgetting the `K = 0` case.

**Follow-up questions the interviewer may ask:**
1. How would you add time-based rotation (a new file every day) on top?
2. What happens to a process that keeps the old file open after rotation on Linux? (It keeps writing to the renamed file; `tail -F` follows names, Day 50.)
3. How would you make rotation safe with several processes writing the same file?

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 4: Undo and Redo With the Command Pattern
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // ArrayDeque

public class Main {                                                  // the class must be called Main
    interface Command { void execute(StringBuilder doc); void undo(StringBuilder doc); } // the Command pattern

    record Type(String text) implements Command {                    // appends text
        public void execute(StringBuilder doc) { doc.append(text); } // do
        public void undo(StringBuilder doc) { doc.setLength(doc.length() - text.length()); } // undo: cut it off again
    }

    static final class Delete implements Command {                   // deletes the last k characters
        private final int k; private String removed = "";           // remembers what it removed, for undo
        Delete(int k) { this.k = k; }                                // k may be larger than the text
        public void execute(StringBuilder doc) { int c = Math.min(k, doc.length()); removed = doc.substring(doc.length() - c); doc.setLength(doc.length() - c); } // do
        public void undo(StringBuilder doc) { doc.append(removed); } // undo: put it back
    }

    public static void main(String[] args) throws IOException {      // an editor with undo and redo stacks
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        int n = Integer.parseInt(in.readLine().trim());              // number of operations
        StringBuilder doc = new StringBuilder(), out = new StringBuilder(); // the document and the output
        ArrayDeque<Command> undo = new ArrayDeque<>(), redo = new ArrayDeque<>(); // two stacks (Day 17)
        for (int i = 1; i <= n; i++) {                               // each operation
            String[] p = in.readLine().trim().split(" ");            // "type s", "delete k", "undo", "redo"
            switch (p[0]) {                                          // a switch on strings with arrow labels
                case "type", "delete" -> {                           // a new command
                    Command c = p[0].equals("type") ? new Type(p[1]) : new Delete(Integer.parseInt(p[1])); // build it
                    c.execute(doc); undo.push(c); redo.clear();      // a new edit makes the redo history invalid
                }
                case "undo" -> {                                     // step back
                    if (undo.isEmpty()) { out.append(i).append(": nothing to undo\n"); continue; } // report and go on
                    Command c = undo.pop(); c.undo(doc); redo.push(c); // move it to the redo stack
                }
                default -> {                                         // redo: step forward again
                    if (redo.isEmpty()) { out.append(i).append(": nothing to redo\n"); continue; } // report and go on
                    Command c = redo.pop(); c.execute(doc); undo.push(c); // re-execute
                }
            }
        }
        out.append("text \"").append(doc).append("\" undo ").append(undo.size()).append(" redo ").append(redo.size()).append('\n'); // final state
        System.out.print(out);                                       // print once
    }
}
```
- O(total characters) overall.
- **Why it works:** A `Delete` command must remember **what** it removed, otherwise its undo can't restore it; storing it at execute time makes undo exact.
- Redo re-executes the same command object, so behaviour stays in one place (open/closed: adding a new command type touches nothing else).
- Clearing redo on a new edit is the rule every editor follows; without it, redo would apply a change to a text it was never meant for.
- **Common mistakes:** Storing whole copies of the text per step (O(n²) memory); a `Delete` that recomputes what to restore on undo; forgetting to clear redo; deleting more characters than exist.

**Follow-up questions the interviewer may ask:**
1. How would you merge consecutive `type` commands into one undo step?
2. How does the Command pattern help with a job queue or a transaction log?
3. How would you limit the undo history to the last 100 steps? (A bounded deque.)

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 5: An Order State Machine on an Exhaustive Enum Switch
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // TreeMap

public class Main {                                                  // the class must be called Main
    enum State { NEW, PAID, SHIPPED, DELIVERED, CANCELLED, REFUNDED } // every state an order can be in
    enum Event { PAY, SHIP, DELIVER, CANCEL, REFUND }                // every event

    static Optional<State> next(State s, Event e) {                  // the whole state machine in one exhaustive switch
        return Optional.ofNullable(switch (s) {                      // no default: a new state won't compile until handled
            case NEW -> switch (e) { case PAY -> State.PAID; case CANCEL -> State.CANCELLED; default -> null; }; // unpaid order
            case PAID -> switch (e) { case SHIP -> State.SHIPPED; case CANCEL -> State.CANCELLED; case REFUND -> State.REFUNDED; default -> null; }; // paid order
            case SHIPPED -> e == Event.DELIVER ? State.DELIVERED : null; // on its way
            case DELIVERED -> e == Event.REFUND ? State.REFUNDED : null; // returns are refunds
            case CANCELLED, REFUNDED -> null;                        // final states accept nothing
        });
    }

    public static void main(String[] args) throws IOException {      // applies events to orders and reports illegal ones
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        int n = Integer.parseInt(in.readLine().trim());              // number of events
        TreeMap<String, State> orders = new TreeMap<>();             // order id -> state, sorted for the report
        StringBuilder sb = new StringBuilder();                      // output
        for (int i = 1; i <= n; i++) {                               // each event
            String[] p = in.readLine().trim().split(" ");            // "orderId event"
            State cur = orders.computeIfAbsent(p[0], k -> State.NEW); // a new order starts as NEW
            Event e = Event.valueOf(p[1].toUpperCase());             // "pay" -> PAY
            Optional<State> nx = next(cur, e);                       // ask the state machine
            if (nx.isPresent()) orders.put(p[0], nx.get());          // legal: move on
            else sb.append(i).append(": ").append(p[0]).append(" cannot ").append(p[1]).append(" when ").append(cur).append('\n'); // illegal: reject, state unchanged
        }
        orders.forEach((id, s) -> sb.append(id).append(' ').append(s).append('\n')); // final states
        System.out.print(sb);                                        // print once
    }
}
```
- O(n log orders).
- **Why it works:** The outer `switch (state)` is a switch expression over an enum without `default`: add a new state (say `ON_HOLD`) and the compiler rejects the method until you decide its transitions (Day 52).
- `Optional<State>` makes "no transition" explicit instead of a magic `null` leaking out of the method.
- Keeping all transitions in one place is the State pattern's main benefit, without a class per state (Day 51).
- **Common mistakes:** Updating the state before checking legality; a `default -> null` on the outer switch that hides new states; comparing enum names as strings everywhere; forgetting orders that only had illegal events.

**Follow-up questions the interviewer may ask:**
1. When would you switch to the full State pattern (one class per state)?
2. How would you persist the state and make transitions safe under concurrent requests? (Optimistic locking with a version column.)
3. How would you test this? (A parameterized test over every state × event pair, Day 53.)

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 6: Simplify an Expression Tree With Sealed Types and Record Patterns
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // StringTokenizer

public class Main {                                                  // the class must be called Main
    sealed interface Expr permits Num, X, Add, Mul { }               // a closed set of node types
    record Num(long v) implements Expr { }                           // a constant
    record X() implements Expr { }                                   // the variable x
    record Add(Expr l, Expr r) implements Expr { }                   // l + r
    record Mul(Expr l, Expr r) implements Expr { }                   // l * r

    static String[] tok; static int pos;                             // tokens and the parser position
    static Expr parse() {                                            // prefix form: ( op a b ) | x | number
        String t = tok[pos++];                                       // next token
        if (t.equals("(")) {                                         // a compound expression
            String op = tok[pos++]; Expr a = parse(), b = parse(); pos++; // operator, two children, then ")"
            return op.equals("+") ? new Add(a, b) : new Mul(a, b);   // build the node
        }
        return t.equals("x") ? new X() : new Num(Long.parseLong(t)); // a leaf
    }

    static Expr simplify(Expr e) {                                   // bottom-up: children first, then the rules
        return switch (e) {                                          // exhaustive over the sealed type, no default
            case Num n -> n;                                         // already simple
            case X x -> x;                                           // already simple
            case Add(Expr l, Expr r) -> add(simplify(l), simplify(r)); // simplify children, then combine
            case Mul(Expr l, Expr r) -> mul(simplify(l), simplify(r)); // same for products
        };
    }
    static Expr add(Expr a, Expr b) {                                // rules for +
        if (a instanceof Num(long x) && b instanceof Num(long y)) return new Num(x + y); // constant folding
        if (a instanceof Num(long x) && x == 0) return b;            // 0 + e = e
        if (b instanceof Num(long y) && y == 0) return a;            // e + 0 = e
        return new Add(a, b);                                        // nothing to do
    }
    static Expr mul(Expr a, Expr b) {                                // rules for *
        if (a instanceof Num(long x) && b instanceof Num(long y)) return new Num(x * y); // constant folding
        if (a instanceof Num(long x) && x == 0 || b instanceof Num(long y) && y == 0) return new Num(0); // 0 * e = 0
        if (a instanceof Num(long x) && x == 1) return b;            // 1 * e = e
        if (b instanceof Num(long y) && y == 1) return a;            // e * 1 = e
        return new Mul(a, b);                                        // nothing to do
    }
    static String show(Expr e) {                                     // back to prefix form
        return switch (e) {                                          // record patterns deconstruct the nodes
            case Num(long v) -> Long.toString(v);                    // a number
            case X x -> "x";                                         // the variable
            case Add(Expr l, Expr r) -> "(+ " + show(l) + " " + show(r) + ")"; // a sum
            case Mul(Expr l, Expr r) -> "(* " + show(l) + " " + show(r) + ")"; // a product
        };
    }
    static long eval(Expr e, long x) {                               // evaluate at a value of x
        return switch (e) {                                          // same shape again
            case Num(long v) -> v;                                   // constant
            case X ignored -> x;                                     // variable
            case Add(Expr l, Expr r) -> eval(l, x) + eval(r, x);     // sum
            case Mul(Expr l, Expr r) -> eval(l, x) * eval(r, x);     // product
        };
    }
    static int size(Expr e) {                                        // number of nodes
        return switch (e) { case Add(Expr l, Expr r) -> 1 + size(l) + size(r); case Mul(Expr l, Expr r) -> 1 + size(l) + size(r); default -> 1; }; // leaves count 1
    }

    public static void main(String[] args) throws IOException {      // simplify, then evaluate
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        tok = in.readLine().trim().split("\\s+"); pos = 0;           // the expression's tokens
        Expr e = parse(), s = simplify(e);                           // original and simplified trees
        int q = Integer.parseInt(in.readLine().trim());              // number of x values
        StringTokenizer st = new StringTokenizer(in.readLine());     // the values
        StringBuilder sb = new StringBuilder("simplified: ").append(show(s)).append('\n'); // first line
        sb.append("nodes ").append(size(e)).append(" -> ").append(size(s)).append('\n'); // how much smaller
        for (int i = 0; i < q; i++) { long x = Long.parseLong(st.nextToken()); sb.append("x = ").append(x).append(": ").append(eval(s, x)).append('\n'); } // values
        System.out.print(sb);                                        // print once
    }
}
```
- O(size) to simplify and O(size) per evaluation.
- **Why it works:** Each rule is one line with record patterns (`a instanceof Num(long v) && v == 0`), and `simplify`, `show` and `eval` are exhaustive switches over the sealed type: adding a `Neg` node would make all three fail to compile until handled.
- Simplifying the children first lets rules cascade: `(* 1 x)` becomes `x`, which then meets other rules higher up.
- The checker verifies that the simplified tree gives the same value as the original for every x: the rewrite is a refactoring, so its test is "same behaviour".
- **Common mistakes:** Simplifying top-down only (misses cascades); folding `0 * e` only when `e` is a number; a `default` branch in the switches; printing with extra spaces.

**Follow-up questions the interviewer may ask:**
1. Add `Neg` and the rule `--e = e`: what does the compiler tell you?
2. How would you simplify `x + x` into `2 * x`, and why is a canonical order helpful?
3. How would you property-test the simplifier? (Random trees, compare values at random x, Day 53.)

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 7: Read CI History: Flaky, Broken or Fixed?
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // maps and lists

public class Main {                                                  // the class must be called Main
    public static void main(String[] args) throws IOException {      // classify tests from CI history
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        int n = Integer.parseInt(in.readLine().trim());              // number of results
        List<String> commits = new ArrayList<>(); Set<String> seenCommit = new HashSet<>(); // commits in first-seen order
        TreeMap<String, StringBuilder> runs = new TreeMap<>();       // test -> results in time order, tests sorted by name
        Map<String, LinkedHashMap<String, String>> perCommit = new HashMap<>(); // test -> commit -> results seen ("P", "F" or both)
        for (int i = 0; i < n; i++) {                                // each result
            String[] p = in.readLine().trim().split(" ");            // "commit test P|F"
            if (seenCommit.add(p[0])) commits.add(p[0]);             // a new commit
            runs.computeIfAbsent(p[1], k -> new StringBuilder()).append(p[2]); // the run sequence
            perCommit.computeIfAbsent(p[1], k -> new LinkedHashMap<>()).merge(p[0], p[2], (a, b) -> a.contains(b) ? a : a + b); // results per commit
        }
        StringBuilder sb = new StringBuilder(); int flaky = 0;       // output and counter
        for (var entry : runs.entrySet()) {                          // tests in name order
            String test = entry.getKey(), seq = entry.getValue().toString(); // name and runs
            int flips = 0; for (int i = 1; i < seq.length(); i++) if (seq.charAt(i) != seq.charAt(i - 1)) flips++; // result changes
            var pc = perCommit.get(test);                            // results by commit, in first-seen order of this test
            if (pc.values().stream().anyMatch(v -> v.length() == 2)) { // pass AND fail on the same commit: same code, different result
                flaky++; sb.append(test).append(": FLAKY (").append(flips).append(" flips in ").append(seq.length()).append(" runs)\n"); continue; // report
            }
            List<String> cs = new ArrayList<>(); StringBuilder byCommit = new StringBuilder(); // one result per commit, in commit order
            for (String c : commits) if (pc.containsKey(c)) { cs.add(c); byCommit.append(pc.get(c)); } // collect
            String s = byCommit.toString();                          // e.g. "PPFF"
            if (!s.contains("F")) continue;                          // healthy: nothing to report
            if (!s.contains("P")) sb.append(test).append(": always failing\n"); // never passed
            else if (s.matches("P+F+")) sb.append(test).append(": broken by ").append(cs.get(s.indexOf('F'))).append('\n'); // a commit broke it
            else if (s.matches("F+P+")) sb.append(test).append(": fixed by ").append(cs.get(s.indexOf('P'))).append('\n'); // a commit fixed it
            else sb.append(test).append(": unstable across commits (").append(flips).append(" flips)\n"); // changes back and forth
        }
        sb.append("flaky ").append(flaky).append(", tests ").append(runs.size()).append(", commits ").append(commits.size()).append('\n'); // summary
        System.out.print(sb);                                        // print once
    }
}
```
- O(n log tests).
- **Why it works:** "Both outcomes on the same commit" is the only certain sign of flakiness: the code didn't change, so the test (or its environment) is non-deterministic.
- A clean P→F switch points at the commit to look at first; that's what `git bisect` would confirm.
- Commit order comes from the CI history, not from sorting names: `c10` must come after `c9`.
- **Common mistakes:** Sorting commits alphabetically; calling a test flaky because it failed once on another commit; counting flips per commit instead of across the run sequence; printing healthy tests.

**Follow-up questions the interviewer may ask:**
1. How would you quarantine flaky tests without hiding real failures?
2. What are the usual root causes of flakiness? (Order, time, randomness, sleeps, races, external services.)
3. How would you rerun failures automatically, and why should a rerun pass still be reported?

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

#### Answer 8: Golden-File Test: a Minimal Line Diff
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                                  // ArrayList

public class Main {                                                  // the class must be called Main
    public static void main(String[] args) throws IOException {      // golden-file test: minimal line diff via LCS (Days 28-29)
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); // fast input
        StringTokenizer st = new StringTokenizer(in.readLine());     // "n m"
        int n = Integer.parseInt(st.nextToken()), m = Integer.parseInt(st.nextToken()); // golden and actual line counts
        String[] a = new String[n], b = new String[m];               // the two files
        for (int i = 0; i < n; i++) a[i] = in.readLine().stripTrailing(); // golden lines; trailing spaces are ignored
        for (int j = 0; j < m; j++) b[j] = in.readLine().stripTrailing(); // actual lines
        int[][] dp = new int[n + 1][m + 1];                          // dp[i][j] = LCS of a[i..] and b[j..]
        for (int i = n - 1; i >= 0; i--)                             // fill from the end
            for (int j = m - 1; j >= 0; j--)                         // so dp[i][j] can use i+1 and j+1
                dp[i][j] = a[i].equals(b[j]) ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]); // match, or skip one side
        StringBuilder diff = new StringBuilder(); int removed = 0, added = 0, i = 0, j = 0; // walk the table forwards
        while (i < n || j < m) {                                     // until both files are used up
            if (i < n && j < m && a[i].equals(b[j])) { diff.append("  ").append(a[i]).append('\n'); i++; j++; } // unchanged line
            else if (j == m || (i < n && dp[i + 1][j] >= dp[i][j + 1])) { diff.append("- ").append(a[i]).append('\n'); i++; removed++; } // prefer removals on ties
            else { diff.append("+ ").append(b[j]).append('\n'); j++; added++; } // an added line
        }
        if (removed + added == 0) System.out.println("MATCH: output equals the golden file"); // the test passes
        else System.out.print("DIFF: " + removed + " removed, " + added + " added\n" + diff); // the failure message
    }
}
```
- O(n·m) time and space.
- **Why it works:** A diff with the fewest changes keeps exactly the LCS lines unchanged; the table answers "how many lines can still match from here" for every pair of positions (Days 28–29).
- The tie rule (prefer `-` before `+`) makes the output deterministic, which a golden-file test itself needs.
- Ignoring trailing whitespace avoids failures from editors and Windows line endings; the line counts give a quick summary in CI logs.
- **Common mistakes:** Comparing line by line by index (one inserted line makes everything differ); building the table forwards but walking it as if built backwards; forgetting to strip trailing spaces; recursion without memoisation.

**Follow-up questions the interviewer may ask:**
1. How would you reduce memory for 100,000-line files? (Hirschberg, or Myers' O(ND) diff, used by git.)
2. How do you update a golden file safely when the change is intended?
3. What are the risks of snapshot tests? (They pass whatever was recorded; reviewers must read the diff.)

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a separate Python version, and at the largest input size (same output as the Python version, all under 0.5 s).

---

### Part B

**B1.** Exit code 137 is 128 + 9: the kernel's OOM killer sent **SIGKILL** because the whole **process** went over the container limit. `-Xmx` limits only the Java heap; the JVM also needs metaspace, thread stacks (about 1 MB each by default), the code cache, GC structures and direct buffers. The JVM never saw a heap problem, so there's no `OutOfMemoryError`. Fix: leave head-room (for example `-XX:MaxRAMPercentage=75` instead of a fixed `-Xmx` equal to the limit), and check thread count and direct memory.

**B2.** **Yes.** Java's collectors trace reachability from the GC roots (stack variables, static fields, JNI handles, …); an unreachable cycle is garbage no matter how many references it has inside. Reference counting would leak it, Java doesn't use that. In the check, a two-node cycle watched through a `WeakReference` was gone after `System.gc()` (`cycle collected: true`). `System.gc()` itself is only a hint and triggers a full GC, so it doesn't belong in production code.

**B3.** `Java heap space`: live objects don't fit in the heap (a leak, or the heap is too small: take a heap dump). `Metaspace`: too much class metadata, typically a classloader leak after many redeployments on an application server. `unable to create native thread`: the OS refused another thread (too many threads, or a process/container limit), not a heap problem. Also `GC overhead limit exceeded` (the GC runs almost all the time and frees almost nothing) and `Direct buffer memory`.

**B4.** **UTF-8**: since JDK 18 (JEP 400) the default charset is UTF-8 everywhere (the check printed `UTF-8`). Before that it depended on the operating system's locale (often windows-1252 on Windows), so the same code read accented text correctly on Linux and garbled it on Windows. The `Files` methods (`readString`, `newBufferedReader`, `lines`) already defaulted to UTF-8. Best practice is still to pass the charset explicitly.

**B5.** After the puts: position **3**, limit **8**. `flip()` makes it readable: position **0**, limit **3**. After one `get()`, `compact()` moves the 2 unread bytes to the start and switches back to writing: position **2**, limit **8** (all three states printed by the check). Forgetting `flip()` is the classic bug: you then "read" from position 3 to 8, i.e. garbage or nothing.

**B6.** `Files.lines` returns a **lazy** stream backed by an open file; the file is closed only when the stream is closed. In a loop over many files, unclosed streams leak file descriptors until the process hits "Too many open files". `readAllLines` reads everything and closes the file at once, but loads the whole file into memory. So: `try (Stream<String> s = Files.lines(p)) { … }` for big files, `readAllLines` for small ones. The same applies to `Files.list` and `Files.walk`.

**B7.** The JVM guarantees one instance per enum constant, created lazily and thread-safely when the class initialises, and it protects it: reflection is refused (the check printed `IllegalArgumentException: Cannot reflectively create enum objects`), and serialization returns the same constant instead of a copy. A class-based singleton needs extra code for both (a constructor guard and `readResolve`). Its limits: it can't extend another class, and, like any singleton, there's one instance **per classloader**.

**B8.** Without `volatile`, the write of the reference can become visible to another thread **before** the constructor's writes to the object's fields (the JIT and CPU may reorder them). A thread that sees a non-null reference in the first, unlocked check could then use a half-constructed object. `volatile` adds the happens-before edge that forbids this. Simpler alternatives avoid the question: the holder-class idiom (lazy, thread-safe through class initialisation) or an enum.

**B9.** **No.** javac reports `this case label is dominated by a preceding case label` at `case String s`: every String is a CharSequence, so the second case could never run (checked with javac 21). Put the more specific case first. The same rule applies to guards: `case Integer i when i > 0` must come before `case Integer i`.

**B10.** Virtual threads are cheap (a few hundred bytes of stack on the heap), so you create **one per task** (`Executors.newVirtualThreadPerTaskExecutor()`); pooling them adds nothing, and using a pool as a concurrency limit hides the real limit, which should be a `Semaphore` or the connection pool. **Pinning**: in Java 21, a virtual thread that blocks inside `synchronized` can't unmount from its carrier, so the carrier (one of about as many as there are CPU cores) is blocked too, and throughput collapses. Use `ReentrantLock` around blocking calls; `-Djdk.tracePinnedThreads=short` shows where it happens. JDK 24 removed most of this pinning.

**B11.** **2027-01-01**, while the same instant in UTC is still 2026-12-31 (both printed by the check). A fixed clock makes a test repeatable, but the **zone** is part of the clock: a test that passes on a developer's machine in India can fail on a UTC build server around midnight. Inject a `Clock` with an explicit zone and add test cases right around midnight and year end.

**B12.** It's almost always **shared state** between tests: a static field, a singleton, a cache, a system property, a file or a database row left by an earlier test (the "victim" and the "polluter"). Run the failing test right after each earlier test in the suite to find the polluter (or bisect the order), then fix it: reset state in `@BeforeEach`/`@AfterEach`, avoid static mutable state, use `@TempDir` and fresh data per test. Day 53 section 13 shows two tests that pass in one order and fail in the other through a static list.

---

## Score yourself
> **In one line:** count your points and see which topics to revise next.
>
> **Picture:** a report card you fill in yourself.


| Points | For each Part A problem |
|---|---|
| 1 | You said your design (types, data structure, pattern or Java feature) before coding |
| 1 | You used the intended idea (the "Main idea" column) |
| 1 | Your code passed the samples |
| 1 | You handled one edge case you thought of yourself |

Part B: **1 point** per answer that gets the result right **and** gives the reason. That makes **44 points in total**. 35 or more: ready for a backend Java round. 26 to 34: redo the missed ones tomorrow without notes. Below that: re-read the listed days and redo 3 problems from each day's practice set.

**Compare with Mock Interviews [1](mock-interview-1.md) to [5](mock-interview-5.md):** add any new kind of mistake to [weak-spots.md](weak-spots.md), and keep the Days 49–53 rows of the [patterns cheat sheet](patterns-cheatsheet.md) open while you review. Then take the [Days 49 to 53 quiz](quiz-2026-12-04e.md).
