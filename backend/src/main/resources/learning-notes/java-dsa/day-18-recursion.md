# Day 18: Recursion (base case, call stack, recursion trees, StackOverflowError)

## 1. Simple explanation
> **In one line:** a recursive function solves a big problem by trusting itself to solve a smaller copy of the same problem.
>
> **Picture:** standing in a long queue and asking the person in front "what number are you?"; each person asks the next, until the first person says "1".

**Recursion** is when a method **calls itself** on a **smaller** version of the same problem, until the problem is so small that the answer is obvious.

**Child-level picture: Russian nesting dolls.** To count the dolls, open the outer doll: "1 + (however many are inside)". To find "how many are inside", open the next doll, the same job, just smaller. Eventually you reach the tiny solid doll that doesn't open: that's **1**, the **base case**. Then the answers travel back out: 1, 2, 3, 4...

Every correct recursive method has two parts:
1. **Base case:** the smallest input, answered directly, **without** recursion. It's the brake.
2. **Recursive case:** shrink the problem, call yourself, and combine the result.

Day 7 introduced recursion with factorial and Fibonacci. Today goes deeper: how to *think* recursively, how the call stack really behaves, how to measure cost with a recursion tree, why stacks overflow, and the first steps of backtracking.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Recursion** | A method that calls itself |
| **Base case** | The input small enough to answer directly; stops the recursion |
| **Recursive case** | The part that calls itself on a smaller input |
| **Call stack** | The JVM's stack of **frames**, one per active method call |
| **Stack frame** | A method call's private space: its parameters, local variables and return address |
| **Recursion depth** | How many calls are "open" at the same time (the height of the call stack) |
| **Recursion tree** | A drawing of every call as a node, with its children being the calls it makes |
| **StackOverflowError** | The JVM's error when the call stack runs out of space |
| **Memoization** | Saving answers to sub-problems so each is computed once |
| **Tail call** | A recursive call that is the very last thing the method does |
| **Backtracking** | Trying a choice, recursing, then **undoing** the choice to try the next one |
| **Divide and conquer** | Split into parts, solve each recursively, combine (merge sort, binary search) |
| **Memoisation** | The British spelling of memoization: remembering answers already computed so they aren't computed again (example: a `long[] memo` for Fibonacci) |
| **Branching factor** | How many recursive calls each call makes (example: Fibonacci makes 2) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Winding / unwinding** | Going down into deeper calls / coming back up as each call returns | `fact(5)` → `fact(1)`, then back to `fact(5)` |
| **Return address** | Where the program continues after a call finishes | the line in `fact(5)` waiting for `fact(4)` |
| **Leap of faith** | Trusting that the smaller call returns the right answer, without tracing it | "digitSum(409) is 13, I just add 6" |
| **Induction** | A maths proof style: show it works for the smallest case, and that each case follows from the one before | dominoes: the first falls, each knocks the next |
| **Recurrence** | A formula for a cost in terms of smaller costs | T(n) = T(n − 1) + 1 |
| **Exponential** | Doubling (or more) with every extra step of n | 2¹⁰ = 1,024, 2²⁰ ≈ 1 million |
| **Prune** | Stop exploring a branch early because it cannot lead to an answer | stop when the sum is already too big |
| **Tower of Hanoi** | A puzzle: move a pile of disks between three pegs, never putting a bigger disk on a smaller one | 3 disks need 7 moves |
| **`-Xss`** | The JVM option that sets each thread's stack size | `java -Xss4m Main` |
| **JIT (just-in-time compiler)** | The part of the JVM that turns often-used methods into fast machine code while the program runs | a loop run 10,000 times gets compiled |
| **`Error` vs `Exception`** | `Error` means the JVM itself is in trouble; `Exception` means a normal problem your code can handle | `StackOverflowError`, `IOException` |
| **`BigInteger`** | Java's class for whole numbers of any size | `21!` = 51090942171709440000 |

## 3. The three-question recipe ("the leap of faith")
> **In one line:** ask: what is the smallest case, what is the smaller problem, and how do I build my answer from its answer?
>
> **Picture:** climbing stairs: "if I can get to step n − 1, one more step gets me to n".

To write any recursive method, answer:
1. **What is the smallest input, and its answer?** (base case)
2. **If I magically had the answer for a slightly smaller input, how would I build my answer?** (recursive case)
3. **Does every call get closer to the base case?** (otherwise: infinite recursion)

The trick is question 2: **trust** that the smaller call works. Don't trace it in your head all the way down. That's like proving something by induction in maths.

```java
public class Recipes {  // three small recursive recipes
    // Sum of digits: 4096 → 4 + 0 + 9 + 6 = 19
    static int digitSum(int n) {  // adds the digits of n
        if (n < 10) return n;                    // 1. base case: a single digit is its own sum
        return n % 10 + digitSum(n / 10);        // 2. last digit + sum of the rest (trust it!)
    }                                            // 3. n / 10 is smaller, so we always reach n < 10

    // Power: x^n by halving, O(log n) calls
    static long power(long x, int n) {  // x to the power n by halving
        if (n == 0) return 1;                    // base: anything^0 = 1
        long half = power(x, n / 2);             // solve the half-size problem ONCE
        return (n % 2 == 0) ? half * half : half * half * x; // combine
    }

    // Is a string a palindrome? Compare the ends, recurse on the middle.
    static boolean isPal(String s, int lo, int hi) {  // true when s[lo..hi] reads the same both ways
        if (lo >= hi) return true;               // base: 0 or 1 chars left
        if (s.charAt(lo) != s.charAt(hi)) return false; // ends differ: not a palindrome
        return isPal(s, lo + 1, hi - 1);         // ends match: the middle decides
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(digitSum(4096));      // 19
        System.out.println(power(3, 13));        // 1594323
        System.out.println(isPal("racecar", 0, 6)); // true
    }
}
```
Notice `isPal` passes **indexes** instead of `s.substring(1, n - 1)`. A substring copies the characters (Day 9), which would make the method O(n²) time and memory instead of O(n).

## 4. What really happens: the call stack, frame by frame
> **In one line:** each call gets its own frame on the call stack, and the frames unwind in reverse order.
>
> **Picture:** a stack of sticky notes: write one per call, and remove them from the top as each call finishes.

```java
public class StackTrace {  // shows the call stack winding and unwinding
    static int fact(int n) {  // n! with a print on the way down and up
        System.out.println("  ".repeat(5 - n) + "enter fact(" + n + ")"); // deeper calls indent more
        if (n <= 1) return 1;                    // base case
        int r = n * fact(n - 1);                 // this frame WAITS here until fact(n-1) returns
        System.out.println("  ".repeat(5 - n) + "return " + r + " from fact(" + n + ")");  // print on the way back up
        return r;  // hand the answer to the waiting caller
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(fact(5));             // 120
    }
}
```
Output:
```text
enter fact(5)
  enter fact(4)
    enter fact(3)
      enter fact(2)
        enter fact(1)
      return 2 from fact(2)
    return 6 from fact(3)
  return 24 from fact(4)
return 120 from fact(5)
120
```
- **Going down ("winding"):** each call pushes a new frame with its **own** `n`. Five frames are alive at the deepest point, so the depth is 5.
- **Coming back up ("unwinding"):** each return pops a frame and hands its value to the waiting caller, which then finishes its multiplication.
- Each frame's `n` and `r` are separate variables: changing one frame's `n` never affects another.

**Space cost of recursion = maximum depth × frame size.** `fact(n)` uses O(n) stack space even though it has no arrays at all.

## 5. Recursion trees: how to find the time cost
> **In one line:** draw the calls as a tree; total time = the number of nodes × the work per node.
>
> **Picture:** a family tree: count everyone, and you know how many phone calls the gossip took.

Draw every call as a node. **Total work = sum of the work in every node.**

**Linear recursion (one call per level):** `fact(n)` → a chain of n nodes, each O(1) → **O(n)** time, O(n) depth.

**Halving (one call, half the size):** `power(x, n)` → a chain of log₂ n nodes → **O(log n)** time and depth.

**Two calls per level (naive Fibonacci):**
```text
                    fib(5)
              /               \
          fib(4)              fib(3)
         /      \             /     \
     fib(3)    fib(2)     fib(2)   fib(1)
     /   \     /   \      /   \
 fib(2) fib(1) f(1) f(0) f(1) f(0)
  /  \
f(1) f(0)
```
Each level roughly doubles, and the depth is n → about **2ⁿ calls** (more precisely ~1.618ⁿ). `fib(50)` would take hours, yet `fib(3)` is recomputed again and again. **Memoization** fixes it: store each answer the first time.
```java
public class FibMemo {  // Fibonacci with a memo table
    static long[] memo = new long[91];           // fib(90) is the largest that fits in a long
    static boolean[] known = new boolean[91];    // has memo[n] been filled?

    static long fib(int n) {  // the n-th Fibonacci number, each computed once
        if (n <= 1) return n;                    // base cases: fib(0)=0, fib(1)=1
        if (known[n]) return memo[n];            // already solved: O(1)
        memo[n] = fib(n - 1) + fib(n - 2);       // solve once...
        known[n] = true;                         // ...and remember it
        return memo[n];  // return the saved answer
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(fib(90));             // 2880067194370816120, instantly
    }
}
```
Now each `fib(k)` is computed once: **O(n)** time, O(n) space. This is the doorway to **dynamic programming**.

**Divide and conquer (two half-size calls + O(n) combining):** merge sort → log n levels, each level does O(n) work in total → **O(n log n)** (Day 19).

| Shape | Example | Time | Depth (stack space) |
|---|---|---|---|
| 1 call, n − 1 | factorial, sum of array | O(n) | O(n) |
| 1 call, n / 2 | fast power, binary search | O(log n) | O(log n) |
| 2 calls, n / 2, O(n) combine | merge sort | O(n log n) | O(log n) |
| 2 calls, n − 1 | naive Fibonacci, Tower of Hanoi | O(2ⁿ) | O(n) |
| n choices, then n − 1, ... | permutations | O(n · n!) | O(n) |
| 2 choices per element | subsets | O(n · 2ⁿ) | O(n) |

**Dry run: how many calls does naive `fib(n)` make?** calls(n) = calls(n − 1) + calls(n − 2) + 1

| n | fib(n) | calls(n) |
|---|---|---|
| 0 | 0 | 1 |
| 1 | 1 | 1 |
| 2 | 1 | 3 |
| 3 | 2 | 5 |
| 4 | 3 | 9 |
| 5 | 5 | 15 |
| 10 | 55 | 177 |
| 30 | 832,040 | 2,692,537 |

The calls grow like 1.6ⁿ. With memoisation each n is computed once: 2n − 1 calls (59 for n = 30).

## 6. Backtracking: choose, explore, un-choose
> **In one line:** try a choice, explore deeper, then undo the choice and try the next one.
>
> **Picture:** walking a maze with chalk: mark a path, and rub out the mark when you hit a dead end.

Backtracking explores every possibility by building an answer one step at a time and **undoing** each step after exploring it.
```java
import java.util.ArrayList;  // a growable list
import java.util.List;  // the list interface

public class Subsets {  // all subsets by backtracking
    static void subsets(int[] a, int i, List<Integer> current, List<List<Integer>> out) {  // decide take or skip for a[i], then recurse
        if (i == a.length) {                     // base: decided for every element
            out.add(new ArrayList<>(current));   // save a COPY (current keeps changing)
            return;  // stop this branch
        }
        subsets(a, i + 1, current, out);         // choice 1: skip a[i]
        current.add(a[i]);                       // choice 2: take a[i]...
        subsets(a, i + 1, current, out);         // ...explore with it...
        current.remove(current.size() - 1);      // ...and UN-choose it (backtrack)
    }

    public static void main(String[] args) {  // program starts here
        List<List<Integer>> out = new ArrayList<>(); // all subsets
        subsets(new int[]{1, 2, 3}, 0, new ArrayList<>(), out);  // start at index 0 with an empty choice list
        System.out.println(out);                 // [[], [3], [2], [2, 3], [1], [1, 3], [1, 2], [1, 2, 3]]
    }
}
```
Two classic bugs: forgetting the **copy** (every saved subset ends up being the same list, empty at the end), and forgetting to **un-choose** (choices leak into other branches).

**Dry run: all subsets of `[1, 2]`** (at index i the code first skips a[i], then takes it, then undoes the take)

| Step | Index | current before | Decision | Recorded at the end |
|---|---|---|---|---|
| 1 | 0 | [] | skip 1 | |
| 2 | 1 | [] | skip 2 → index 2 = end | [] |
| 3 | 1 | [] | take 2 → end | [2] |
| 4 | 1 | [2] | undo 2 | |
| 5 | 0 | [] | take 1 | |
| 6 | 1 | [1] | skip 2 → end | [1] |
| 7 | 1 | [1] | take 2 → end | [1, 2] |
| 8 | 1, then 0 | [1, 2] | undo 2, then undo 1 | back to [] |

That's 2² = 4 subsets. Each one is saved as `new ArrayList<>(current)`, a copy, because `current` keeps changing.

## 7. StackOverflowError: why it happens and what to do
> **In one line:** every frame uses stack memory, and too many unfinished calls exhaust it.
>
> **Picture:** stacking plates until the pile falls over.

Each thread gets a fixed-size call stack. On 64-bit Linux and Windows the default is **1 MB** (`-Xss1m`; you can check with `java -XX:+PrintFlagsFinal -version | grep ThreadStackSize`). When the frames don't fit, the JVM throws `java.lang.StackOverflowError`.

**How deep can you go?** It depends on the frame size (parameters, locals) and on whether the JIT has compiled the method (compiled frames are often smaller). Typically somewhere around **10,000 to 50,000** calls. Measured on this box with JDK 21: a method with no parameters reached about 20,000 calls; one with four `long` parameters about 6,000. Never count on a specific number.

**Common causes:**
1. **Missing or unreachable base case**: `fact(-1)` with `if (n == 0)` as the only base case counts down forever.
2. **Not shrinking, or jumping past the base case**: `f(n)` calling `f(n)` again, or `f(n - 2)` with only `if (n == 0)` as the base case, which skips straight past 0 when n is odd (1 → −1 → −3 ...).
3. **Correct but too deep**: summing a 1,000,000-element linked list recursively, or a DFS on a 10⁶-cell grid.
4. **Accidental recursion**: `toString()` that prints a field whose `toString()` prints the first object again (A → B → A...), or a `hashCode()` on two objects referring to each other.

**Fixes, in order of preference:**
1. Fix the base case or the shrinking step.
2. Rewrite it as a **loop** (for linear recursion it's easy).
3. Use your **own stack** (`ArrayDeque`) on the heap, which can hold millions of items (Day 17).
4. Run the work in a thread with a bigger stack: `new Thread(null, task, "worker", 256L << 20)` (256 MB). Contest programmers use this trick for deep DFS; it's a workaround, not a design.
5. Raise `-Xss` for all threads (costs memory for **every** thread, so use it carefully on servers).

**Catching it:** `StackOverflowError` is an `Error`, not an `Exception`, so `catch (Exception e)` does **not** catch it. You *can* catch it with `catch (StackOverflowError e)`, but the program may be in a bad state; treat it as a bug to fix, not normal control flow.

**Java has no tail-call optimisation.** In some languages, a call that is the very last action (`return f(n − 1, acc * n)`) reuses the current frame, so it never overflows. The JVM doesn't do this, so even "tail-recursive" Java code uses O(depth) stack. Turn it into a loop instead.

## 8. Recursion vs iteration
> **In one line:** anything recursive can be written with a loop and an explicit stack; choose whichever is clearer and safe for the depth.
>
> **Picture:** taking the stairs (a loop) versus a lift that stops at every floor (recursion): both get you there.

| | Recursion | Iteration (loops) |
|---|---|---|
| Fits naturally | trees, nested structures, divide and conquer, backtracking | linear scans, counting, simple repetition |
| Extra space | O(depth) call stack | usually O(1) |
| Risk | StackOverflowError on deep inputs | infinite loops |
| Speed | a method call per step (small overhead) | usually a bit faster |
| Readability | very clear for tree-shaped problems | clearer for flat problems |
Anything recursive **can** be written with a loop plus an explicit stack, and every loop can be written recursively. Choose whichever makes the code obviously correct, then check the depth.

## 9. How it works inside
> **In one line:** the JVM pushes a frame with the locals and the return address for each call and pops it on return.
>
> **Picture:** a bookmark placed in each book you put down to open another.

### What a frame holds
When `fact(4)` calls `fact(3)`, the JVM pushes a frame with: the **local variable array** (slot 0 = `n`, then other locals), an **operand stack** for intermediate values (e.g. the `4` waiting to be multiplied), and the information needed to return to the caller (the return address and a link to the caller's frame). The bytecode is `invokestatic` (Day 7). `return`/`ireturn` pops the frame and pushes the result onto the caller's operand stack.

### Why the depth varies at runtime
A method starts out **interpreted** (bigger, more general frames). After it's called many times, the JIT compiles it to machine code with **compiled frames** that may keep values in CPU registers and use less stack. So the same recursion might overflow at different depths in a short test vs a long-running server. The JIT can also **inline** a recursive call a few levels deep, which is another reason the limit isn't a fixed number.

### `-Xss`, thread stacks and memory
The stack size is reserved per **thread**. 200 threads × 1 MB = 200 MB of address space reserved (it is committed only as it's used). Raising `-Xss` to 16 MB "to be safe" multiplies that. Virtual threads (Java 21) store their stacks on the heap in chunks that grow and shrink, so millions of them are cheap, but deep recursion still costs memory there.

### Stack traces of a StackOverflowError
The JVM records at most **1024** frames in a stack trace by default (`-XX:MaxJavaStackTraceDepth`). For an overflow, you'll see the same line repeated 1024 times. Look at the **bottom** of the trace you have (or for the repeating pair of methods) to find the cycle.

### `String.repeat`, `substring`, and recursion cost
`"  ".repeat(k)` builds a new String of 2k characters. `substring` copies characters (since Java 7u6). Passing `s.substring(1)` down a recursion of depth n copies n + (n−1) + ... = O(n²) characters. Pass indexes instead.

## 10. Common mistakes
> **In one line:** the bugs people really make with recursion, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- No base case, or a base case that some inputs skip (negative numbers, odd sizes).
- Recursing on the **same** size (`f(n)` inside `f(n)`), or growing instead of shrinking.
- Naive double recursion (Fibonacci-style) on large n without memoization: exponential time.
- Building substrings or new arrays at every level: hidden O(n²).
- Backtracking: saving `current` instead of `new ArrayList<>(current)`; forgetting to undo a choice.
- Using recursion for a simple linear task on huge inputs (e.g. summing 10⁶ numbers) → StackOverflowError.
- `catch (Exception e)` expecting it to catch `StackOverflowError`.
- Ignoring the return value: writing `fact(n - 1);` instead of `return n * fact(n - 1);`.
- Mutating shared state (a static counter, a shared list) without resetting it between test cases.

### Every-corner checklist (run through it before you say "done")
- **Inputs that skip the base case:** `fact(-1)` with `if (n == 0)` recurses forever. Test with `n <= 1`, and reject negative inputs. Odd or even halving needs both `n == 0` and `n == 1` as base cases.
- **Empty inputs:** recursion over an empty array or string must hit a base case at once (`if (i == a.length) return 0;`).
- **Depth limits:** the default stack handles around 10⁴ frames easily, and fails somewhere in the 10⁴ to 10⁵ range depending on the frame size. Use a loop, an explicit stack, or `new Thread(null, task, "big", 1 << 28)` for a bigger stack in contests.
- **Overflow in the results:** `fact(21)` overflows a `long`, and `fib(93)` overflows a `long`. Use `BigInteger` or `% MOD`.
- **Catching the error:** `StackOverflowError` is an `Error`, not an `Exception`. `catch (Exception e)` does not catch it (and catching it is rarely a fix).
- **Shared mutable state:** a static list or counter keeps values across test cases. Reset it, or pass state as parameters.
- **Copy before saving:** in backtracking, store `new ArrayList<>(path)`. Undo each change in the reverse order you made it.
- **Duplicates in the input:** for subsets or permutations with repeated values, sort first and skip `a[i] == a[i − 1]` at the same depth (Day 31).
- **Hidden costs:** `s.substring(1)` or `Arrays.copyOfRange` at every level adds O(n) per call. Pass indexes instead.

- **Static memo tables keep old answers between test cases:** if the problem changes (a new array, a new modulus), clear the table, or the second case reads the first case's answers.
- **A memo that uses 0 as "not computed" breaks when the real answer is 0:** use a separate `boolean[] known`, fill with −1 (if answers are never negative), or use `Long` with `null`.
- **The order of the two recursive calls changes the output order, not the result:** skip-then-take prints `[]` first; take-then-skip prints the full set first. Match the order the task asks for.
- **Negative exponents in halving:** `n / 2` rounds toward zero (`-3 / 2 = -1`), so `power(x, -3)` does reach 0 (−3 → −1 → 0), but it returns x³ instead of 1/x³ because `-3 % 2` is −1, not 1. Handle negative exponents separately (`1 / power(x, -n)` with doubles, and watch `Integer.MIN_VALUE`, whose negation overflows).
- **A thread with a big stack still needs `join()`:** without it, `main` may print the result before the worker has finished.

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about recursion, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What are the two parts of a recursive function?** A base case answered directly, and a recursive case that calls itself on a smaller input and combines the result.
2. **What happens in memory when a method calls itself?** A new stack frame with its own parameters and locals is pushed; when it returns, it's popped and the caller continues with the result.
3. **What causes StackOverflowError and how do you fix it?** Too many nested calls for the thread's stack (default about 1 MB): usually a missing or wrong base case, sometimes genuinely deep input. Fix the base case, or convert to a loop or an explicit heap-allocated stack; as a last resort, run in a thread with a bigger stack.
4. **Is StackOverflowError an exception?** It's an `Error` (a subclass of `Throwable`, not `Exception`), so `catch (Exception e)` doesn't catch it.
5. **Time complexity of naive Fibonacci, and how to improve it?** O(2ⁿ) (≈1.618ⁿ) because sub-problems repeat; memoization or a bottom-up loop makes it O(n).
6. **Space complexity of recursion?** At least O(maximum depth) for the call stack, plus any data allocated per call.
7. **Does Java optimise tail recursion?** No. Tail-recursive Java code still uses one frame per call; rewrite it as a loop.
8. **Recursion vs iteration: when to choose recursion?** For naturally recursive structures: trees, nested data, divide and conquer, backtracking, where the depth is bounded (e.g. O(log n) or a modest tree height).
9. **What is backtracking?** Build a solution step by step; at each step try a choice, recurse, then undo the choice and try the next one. Used for subsets, permutations, N-Queens, Sudoku.
10. **How do you estimate the running time of a recursive function?** Draw the recursion tree: (number of calls) × (work per call), or sum the work level by level. Or write a recurrence like T(n) = 2T(n/2) + O(n).

11. **What is the difference between memoization and bottom-up DP?** Memoization is top-down: recurse and save answers as they come. Bottom-up fills a table from the smallest case upward with a loop, so it has no recursion depth problem.
12. **How many moves does the Tower of Hanoi need for n disks, and why?** 2ⁿ − 1: moving n disks means moving n − 1 disks twice plus the biggest disk once, so M(n) = 2M(n − 1) + 1.
13. **Why can't you use `s.substring(1)` freely in recursion?** Each call copies the rest of the string, so depth n costs O(n²) time and memory. Pass a start index instead.
14. **Mutual recursion: what is it?** Two methods that call each other, like `isEven(n)` calling `isOdd(n − 1)` and back. The same base-case and depth rules apply to the pair.
15. **How do you turn any recursion into a loop?** Push the starting state on your own `ArrayDeque`; while it is not empty, pop a state, handle it, and push the smaller states it would have recursed on. Add a "come back later" marker if work must happen after the children.
16. **How many subsets and permutations do n items have?** 2ⁿ subsets and n! permutations. Printing them all costs O(n · 2ⁿ) and O(n · n!), so n must be small (about 20 and 10).

## 12. Scenario-based questions
> **In one line:** real work situations where recursion decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A JSON-to-object mapper crashes with StackOverflowError on one customer's file. The stack trace shows `parseValue → parseObject → parseValue → ...` repeated. What's going on and how do you handle it?**
   The file is nested extremely deeply (possibly maliciously), and each nesting level costs a few frames. Real parsers enforce a **maximum nesting depth** (Jackson's `StreamReadConstraints.maxNestingDepth` is 1000 by default in recent versions) and reject deeper input with a clear error. The alternative is an iterative parser with its own stack.
2. **A `toString()` on a `Customer` that holds a list of `Order`s, each with a back-reference to its `Customer`, crashes the logging call. Why?**
   `Customer.toString` prints the orders, each `Order.toString` prints its customer, which prints the orders again: infinite mutual recursion. Print only the ID of the back-reference (`customerId=42`). Lombok's `@ToString.Exclude` and `@EqualsAndHashCode.Exclude` exist for exactly this. `hashCode`/`equals` on bidirectional JPA relations can hit the same loop.
3. **A folder-size calculator recursively visits subfolders. It works on dev, but on a production NAS it never finishes and eventually overflows. Likely cause?**
   Symbolic links that point back up the tree (a cycle), so the recursion never reaches a base case. Track visited real paths (`toRealPath()` in a `HashSet`), don't follow links (`Files.walkFileTree` doesn't follow them unless you ask it to), and add a depth limit.
4. **A teammate's flood-fill over a 2000 × 2000 grid image crashes with StackOverflowError only on big images. Fix?**
   The recursion depth can reach 4 million cells on a large connected area. Use an explicit `ArrayDeque<int[]>` (BFS or iterative DFS) so the "stack" lives on the heap. Or, as a quick contest-style fix, run it in a thread with a large stack size.
5. **An interviewer asks you to compute the n-th Fibonacci number for n = 10⁶ modulo 10⁹+7 and your memoized recursion overflows. What now?**
   Memoization still recurses n levels deep. Go bottom-up with two variables in a loop (O(n) time, O(1) space). For huge n (10¹⁸), use matrix fast exponentiation in O(log n), whose recursion depth is only about 60.
6. **A recursive permission check walks "role inherits from role" links. After an admin creates role A inheriting B and B inheriting A, the login service fails. What should the code do?**
   Detect cycles: keep a set of roles on the current path (or visited) and stop when you revisit one. Also validate on save that a new inheritance link doesn't create a cycle. It's the same idea as the visited set for symlinks.
7. **A menu builder renders nested categories recursively. Product adds "Recently viewed", which contains links back to parent categories, and the page now times out. Why?**
   The data stopped being a tree: there's now a cycle (child → parent), so the recursion never reaches a base case. Track the categories on the current path in a `Set` and skip one that is already on it (or keep a `visited` set if each category should appear once). Also add a maximum depth as a safety net.
8. **An interviewer asks for all subsets of a 25-element list for a report, and the recursive solution "hangs". What do you say?**
   2²⁵ is about 33.5 million subsets, and printing them all is far more output than any report can use. Clarify the real goal: usually it's "find the best subset" (prune, or use DP like knapsack, Day 29) or "count the subsets that meet a rule" (DP or meet-in-the-middle). Recursion is the right shape, but the size of the answer is the problem.

9. **A recursive "total price of a product bundle" (bundles contain bundles) is correct but slow: the same sub-bundle appears in hundreds of bundles. Fix?** Memoize by bundle ID in a `HashMap<Long, Long>`, so each sub-bundle is priced once. Clear the cache when prices change.
10. **A unit test of a recursive tree method passes alone but fails when the whole suite runs. The method uses a static counter. Why?** The static counter keeps its value from earlier tests. Reset it at the start of the public method, or pass the counter down as a parameter or return value.
11. **A new developer wraps a deep recursion in `try { ... } catch (Exception e) { log(e); }`, and the service still dies with `StackOverflowError`. Explain.** `StackOverflowError` is an `Error`, not an `Exception`, so that catch never runs. The real fix is to remove the deep recursion (a loop or an explicit stack), not to catch the error.
12. **A recursive file search must stop as soon as it finds the first match, but it keeps scanning the whole disk. What is missing?** The return value of each recursive call is ignored. Return a boolean (or the found path), and when a child returns "found", return immediately instead of looping over the remaining folders.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show recursion going down and coming back up, its cost, backtracking and the stack running out.
>
> **Picture:** a line of people passing a question forward and the answers passing back, one person at a time.

The program shows recursion with real values: the way down and the way back up, fast power, how many calls Fibonacci makes with and without a memo, backtracking on subsets, the Tower of Hanoi, and what happens when the stack runs out.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | `digitSum(4096)` | the calls go down to `4`, then the sums are built on the way back up |
| 2 | `power(3, 13)` | only five calls: 13, 6, 3, 1, 0 |
| 3 | Fibonacci call counts | naive calls grow like 1.6ⁿ; memo calls are 2n − 1 |
| 4 | Subsets of `[1, 2]` | skip, take, undo; the copy saved at every end |
| 5 | Tower of Hanoi, 3 disks | 7 moves = 2³ − 1 |
| 6 | No base case | `catch (Exception)` does not catch `StackOverflowError` |

```java
import java.util.*;                                            // ArrayList, List

public class Day18Trace {                                      // prints recursion step by step
    static int depth = 0;                                      // how many calls are open right now
    static int digitSum(int n) {                               // sum of digits, with prints
        String pad = "  ".repeat(depth);                       // indent by depth
        System.out.println(pad + "digitSum(" + n + ")");       // going down
        if (n < 10) { System.out.println(pad + "base case -> " + n); return n; } // a single digit
        depth++; int rest = digitSum(n / 10); depth--;         // trust the smaller call
        System.out.println(pad + n % 10 + " + " + rest + " = " + (n % 10 + rest)); // coming back up
        return n % 10 + rest;                                  // combine
    }
    static long power(long x, int n) {                         // fast power, with prints
        if (n == 0) { System.out.println("  power(" + x + ", 0) = 1"); return 1; } // base
        long half = power(x, n / 2);                           // one half-size call
        long r = n % 2 == 0 ? half * half : half * half * x;   // combine
        System.out.println("  power(" + x + ", " + n + ") = " + half + " * " + half + (n % 2 == 0 ? "" : " * " + x) + " = " + r); // the step
        return r;                                              // up
    }
    static long calls;                                         // call counter
    static long fibNaive(int n) { calls++; return n <= 1 ? n : fibNaive(n - 1) + fibNaive(n - 2); } // two calls per level
    static long[] memo = new long[91]; static boolean[] known = new boolean[91]; // the memo table
    static long fibMemo(int n) { calls++; if (n <= 1) return n; if (known[n]) return memo[n]; memo[n] = fibMemo(n - 1) + fibMemo(n - 2); known[n] = true; return memo[n]; } // each n solved once
    static void subsets(int[] a, int i, List<Integer> cur, String pad) { // take-or-skip with prints
        if (i == a.length) { System.out.println(pad + "end: record " + cur); return; } // a full decision
        System.out.println(pad + "i=" + i + " skip " + a[i]); subsets(a, i + 1, cur, pad + "  "); // choice 1
        cur.add(a[i]); System.out.println(pad + "i=" + i + " take " + a[i] + " -> " + cur); subsets(a, i + 1, cur, pad + "  "); // choice 2
        cur.remove(cur.size() - 1); System.out.println(pad + "i=" + i + " undo " + a[i] + " -> " + cur); // backtrack
    }
    static int moves = 0;                                      // Hanoi move counter
    static void hanoi(int n, char from, char to, char via) {   // move n disks from -> to
        if (n == 0) return;                                    // nothing to move
        hanoi(n - 1, from, via, to);                           // park the smaller pile
        moves++; System.out.println("  move " + moves + ": disk " + n + " " + from + " -> " + to); // move the biggest
        hanoi(n - 1, via, to, from);                           // put the smaller pile back on top
    }
    static int deep(int n) { return deep(n + 1) + 1; }         // no base case: runs until the stack is full
    static int reached = 0;                                    // deepest n seen
    static int deepCount(int n) { reached = n; return deepCount(n + 1) + 1; } // same, but remembers the depth
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: digitSum(4096)");         // header
        System.out.println("  answer " + digitSum(4096));      // 19
        System.out.println("Trace 2: power(3, 13)");           // header
        System.out.println("  answer " + power(3, 13));        // 1594323
        System.out.println("Trace 3: calls made by Fibonacci"); // header
        for (int n : new int[]{0, 1, 2, 3, 4, 5, 10, 30}) {    // the note's table
            calls = 0; long v = fibNaive(n); long naive = calls; // naive count
            calls = 0; Arrays.fill(known, false); fibMemo(n); long mc = calls; // memo count with a fresh table
            System.out.println("  n=" + n + " fib=" + v + " naive calls=" + naive + " memo calls=" + mc); // compare
        }
        System.out.println("Trace 4: subsets of [1, 2]");      // header
        subsets(new int[]{1, 2}, 0, new ArrayList<>(), "  ");  // take or skip
        System.out.println("Trace 5: Tower of Hanoi with 3 disks"); // header
        hanoi(3, 'A', 'C', 'B'); System.out.println("  total " + moves + " moves = 2^3 - 1"); // 7
        System.out.println("Trace 6: StackOverflowError");     // header
        try { try { deep(0); } catch (Exception e) { System.out.println("  caught by catch (Exception)"); } } // does NOT happen
        catch (StackOverflowError e) { System.out.println("  catch (Exception) missed it; catch (StackOverflowError) caught it"); } // Error, not Exception
        try { deepCount(0); } catch (StackOverflowError e) { System.out.println("  more than 1,000 frames fit: " + (reached > 1000) + "; more than 10,000,000 fit: " + (reached > 10_000_000)); } // the exact depth changes from run to run
    }
}
```
```text
Trace 1: digitSum(4096)
digitSum(4096)
  digitSum(409)
    digitSum(40)
      digitSum(4)
      base case -> 4
    0 + 4 = 4
  9 + 4 = 13
6 + 13 = 19
  answer 19
Trace 2: power(3, 13)
  power(3, 0) = 1
  power(3, 1) = 1 * 1 * 3 = 3
  power(3, 3) = 3 * 3 * 3 = 27
  power(3, 6) = 27 * 27 = 729
  power(3, 13) = 729 * 729 * 3 = 1594323
  answer 1594323
Trace 3: calls made by Fibonacci
  n=0 fib=0 naive calls=1 memo calls=1
  n=1 fib=1 naive calls=1 memo calls=1
  n=2 fib=1 naive calls=3 memo calls=3
  n=3 fib=2 naive calls=5 memo calls=5
  n=4 fib=3 naive calls=9 memo calls=7
  n=5 fib=5 naive calls=15 memo calls=9
  n=10 fib=55 naive calls=177 memo calls=19
  n=30 fib=832040 naive calls=2692537 memo calls=59
Trace 4: subsets of [1, 2]
  i=0 skip 1
    i=1 skip 2
      end: record []
    i=1 take 2 -> [2]
      end: record [2]
    i=1 undo 2 -> []
  i=0 take 1 -> [1]
    i=1 skip 2
      end: record [1]
    i=1 take 2 -> [1, 2]
      end: record [1, 2]
    i=1 undo 2 -> [1]
  i=0 undo 1 -> []
Trace 5: Tower of Hanoi with 3 disks
  move 1: disk 1 A -> C
  move 2: disk 2 A -> B
  move 3: disk 1 C -> B
  move 4: disk 3 A -> C
  move 5: disk 1 B -> A
  move 6: disk 2 B -> C
  move 7: disk 1 A -> C
  total 7 moves = 2^3 - 1
Trace 6: StackOverflowError
  catch (Exception) missed it; catch (StackOverflowError) caught it
  more than 1,000 frames fit: true; more than 10,000,000 fit: false
```
**What to notice:**
- Trace 1: the additions happen only on the way back up. Each frame waits for the smaller call before it can add its own digit.
- Trace 2: `power` calls itself once per level, so 13 needs 5 calls, and 10⁹ would need about 31.
- Trace 3: the naive count for n = 30 is 2,692,537, while the memo version makes 59 calls. For n ≥ 1 the memo count is 2n − 1, because each `fibMemo(k)` is entered at most twice.
- Trace 4: `undo` puts `current` back exactly as it was before the choice, which is why the branches do not leak into each other.
- Trace 5: the biggest disk moves once; each smaller pile is moved twice, which gives 2ⁿ − 1 moves.
- Trace 6: the exact depth changes between runs (frame size, JIT), so the program prints only safe facts: more than 1,000 frames fit, far fewer than 10 million.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library method used with recursion next to a tiny hand-made version, plus the overflow and stack-size traps.
>
> **Picture:** taking a toy car apart to see that inside it is just four wheels, two axles and a box.

Every built-in method used in this note, what it does inside, a simple version you could write yourself, and its cost. The program compares each one with the simple version on 20,000 random cases, then shows three traps.

| Built-in | What it does inside | Simple equivalent (in the program) | Time | Extra space |
|---|---|---|---|---|
| `"  ".repeat(k)` | makes a new String with the text k times | `repeat` with a `StringBuilder` loop | O(k × length) | O(k × length) |
| `s.substring(a, b)` | copies characters a..b−1 into a new String | `sub` with a `char[]` loop | O(b − a) | O(b − a) |
| `s.charAt(i)` | reads one character from the String's array | `array[i]` | O(1) | O(1) |
| `new ArrayList<>(list)` | copies every element into a new list | `copy` with a loop | O(n) | O(n) |
| `list.add(x)` / `list.remove(list.size() - 1)` | write at the end / clear the last slot | an array plus a size counter | O(1) amortized / O(1) | O(1) |
| `BigInteger.multiply` | multiplies numbers of any length, digit block by digit block | school multiplication | about O(d²) for d digits | O(d) |
| `Math.multiplyExact(a, b)` | multiplies and throws `ArithmeticException` on overflow | check `a * b / b == a` | O(1) | O(1) |
| `new Thread(null, task, name, stackSize)` | starts a thread whose call stack can be bigger than the default | none (a JVM feature) | O(1) to start | the stack size you ask for (reserved as it is used) |

```java
import java.math.BigInteger;                                   // numbers of any size
import java.util.*;                                            // ArrayList, List, Random

public class Day18Builtins {                                   // every built-in of this note against a simple version
    static String repeat(String s, int k) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < k; i++) sb.append(s); return sb.toString(); } // String.repeat
    static String sub(String s, int from, int to) { char[] c = new char[to - from]; for (int i = from; i < to; i++) c[i - from] = s.charAt(i); return new String(c); } // String.substring: a copy
    static List<Integer> copy(List<Integer> l) { List<Integer> c = new ArrayList<>(); for (int x : l) c.add(x); return c; } // new ArrayList<>(list)
    static long sumTo(int n) { return n == 0 ? 0 : n + sumTo(n - 1); } // linear recursion, depth n
    public static void main(String[] args) throws Exception {  // compare and show traps
        Random rnd = new Random(1818);                         // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 20000; t++) {                      // random small cases
            String s = Integer.toString(rnd.nextInt(1_000_000), 36); int k = rnd.nextInt(5); // a short word and a count
            if (!s.repeat(k).equals(repeat(s, k))) bad++;      // repeat
            int a = rnd.nextInt(s.length() + 1), b = a + rnd.nextInt(s.length() - a + 1); // 0 <= a <= b <= length
            if (!s.substring(a, b).equals(sub(s, a, b))) bad++; // substring
            List<Integer> l = new ArrayList<>(); for (int i = 0; i < k; i++) l.add(rnd.nextInt(9)); // a small list
            if (!new ArrayList<>(l).equals(copy(l))) bad++;    // copy constructor
            List<Integer> before = copy(l); l.add(7); l.remove(l.size() - 1); if (!l.equals(before)) bad++; // add then remove the last = undo
        }
        System.out.println("mismatches: " + bad);              // expect 0
        List<Integer> cur = new ArrayList<>(List.of(1, 2)); List<List<Integer>> saved = new ArrayList<>(); // backtracking state
        saved.add(cur); saved.add(new ArrayList<>(cur)); cur.clear(); // save once without and once with a copy, then change cur
        System.out.println("saved without copy: " + saved.get(0) + ", saved with copy: " + saved.get(1)); // trap 1
        long f = 1; for (int i = 1; i <= 21; i++) f *= i;      // 21! in a long overflows silently
        BigInteger g = BigInteger.ONE; for (int i = 1; i <= 21; i++) g = g.multiply(BigInteger.valueOf(i)); // the exact value
        System.out.println("21! as long = " + f + ", exact = " + g); // trap 2
        try { long h = 1; for (int i = 1; i <= 21; i++) h = Math.multiplyExact(h, i); } catch (ArithmeticException e) { System.out.println("Math.multiplyExact on 21! -> ArithmeticException"); } // a loud overflow
        long[] out = new long[1];                              // result from the worker thread
        Thread big = new Thread(null, () -> out[0] = sumTo(1_000_000), "big", 256L << 20); // 256 MB stack for this one thread
        big.start(); big.join();                               // run it and wait
        System.out.println("sumTo(1,000,000) in a 256 MB-stack thread = " + out[0]); // 500000500000
    }
}
```
```text
mismatches: 0
saved without copy: [], saved with copy: [1, 2]
21! as long = -4249290049419214848, exact = 51090942171709440000
Math.multiplyExact on 21! -> ArithmeticException
sumTo(1,000,000) in a 256 MB-stack thread = 500000500000
```
**What to notice:**
- Zero mismatches: `repeat`, `substring` and the copy constructor all build NEW objects. That is why calling them at every level of a recursion adds hidden O(n) work per call.
- Saving `current` itself in backtracking saves a link to one list that keeps changing (here it ends up empty). Save `new ArrayList<>(current)`.
- `21!` in a `long` silently wraps to a negative number. `Math.multiplyExact` fails loudly instead, and `BigInteger` gives the exact answer.
- A recursion one million calls deep overflows the default stack, but finishes in a thread that was given a 256 MB stack. Use this in contests; in real code, use a loop.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that recursion becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Fibonacci Number (509), Climbing Stairs (70) with memoization.
2. Pow(x, n) (50).
3. Reverse String (344) recursively, Reverse Linked List (206) recursively (after linked lists).
4. Subsets (78), Subsets II (90).
5. Permutations (46), Letter Combinations of a Phone Number (17).
6. Generate Parentheses (22).
7. Combination Sum (39).
8. N-Queens (51), Flood Fill (733).

**Practice:** solve [day-18-practice-problems.md](day-18-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Base case + smaller recursive case; trust the smaller call.
- Each call = one stack frame; space = O(max depth).
- Recursion tree: total calls × work per call. 2 calls of n−1 → O(2ⁿ); memoize repeated sub-problems.
- Halving → O(log n) depth; n − 1 → O(n) depth.
- Default thread stack ≈ 1 MB → roughly 10⁴ frames; StackOverflowError is an `Error`.
- Java has no tail-call optimisation; deep linear recursion → loop or explicit stack.
- Backtracking: choose → explore → un-choose, and save **copies**.
- Pass indexes, not substrings.

**Next:** Day 19, sorting algorithms (merge sort and quicksort are recursion in action).
