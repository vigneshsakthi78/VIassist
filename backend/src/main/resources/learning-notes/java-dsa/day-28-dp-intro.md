# Day 28: Dynamic Programming from Zero (memoisation, tabulation, 1D DP)

## 1. Simple explanation
> **In one line:** DP solves a problem by saving the answers to its smaller overlapping subproblems so each is computed once.
>
> **Picture:** writing down 7 × 8 = 56 the first time you work it out, so you never have to recount it.

**Dynamic programming (DP) = solve each small question once, write the answer down, and build bigger answers from the small ones.**

**Child-level picture: counting staircase routes.** You climb stairs taking 1 or 2 steps at a time. How many different ways are there to reach step 5? Think about your **last** move. You arrived at step 5 either from step 4 (a 1-step) or from step 3 (a 2-step). So:

`ways(5) = ways(4) + ways(3)`

and the same rule works for every step. If you write the answers on a piece of paper as you go (step 0: 1 way, step 1: 1, step 2: 2, step 3: 3, step 4: 5, step 5: 8), each new answer takes **one addition**. If you don't write them down, you recalculate `ways(3)` again and again, and the work explodes.

That is the whole idea:
1. **Break** the question into smaller questions of the same kind (subproblems).
2. **Notice** that the same small questions come up many times (overlapping subproblems).
3. **Remember** each answer (memoisation) or **fill a table** from the smallest up (tabulation).

Where you meet it at work:
- **Diff tools** (`git diff`): the longest common subsequence of two files (Day 29).
- **Spell checkers / fuzzy search:** edit distance between words (Day 29).
- **Text and log parsing:** "can this string be split into known tokens?" (word break, practice Problem 12).
- **Resource planning:** best value within a budget (knapsack, Day 29), fewest coins or packets.
- **Caching** in general is the same instinct: compute once, reuse.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **State** | What a subproblem is about, e.g. `dp[i]` = "ways to reach step i" |
| **Transition (recurrence)** | How a state is computed from smaller states, e.g. `dp[i] = dp[i-1] + dp[i-2]` |
| **Base case** | The smallest states, answered directly, e.g. `dp[0] = 1` |
| **Overlapping subproblems** | The same state is needed by many bigger states (so remembering pays off) |
| **Optimal substructure** | The best answer is built from best answers of subproblems |
| **Memoisation (top-down)** | Plain recursion plus a cache: "have I solved this before?" |
| **Tabulation (bottom-up)** | A loop fills `dp[]` from the base cases upward; no recursion |
| **Space optimisation** | Keep only the states the transition still needs (often the last one or two) |
| **Reconstruction** | Walking back through the table to find **which** choices gave the best answer |
| **Memoisation / tabulation** | Caching recursive answers (top-down) / filling a table with loops (bottom-up) (example: `memo[n]` / `dp[i] = dp[i − 1] + dp[i − 2]`) |

## 2a. More new words, in plain language
> **In one line:** the other new words in this note, each explained as if to a child.
>
> **Picture:** sticky notes on the fridge that explain the words grown-ups keep using.

| Word | Plain meaning |
|---|---|
| Subproblem | a smaller version of the same question ("how many ways to reach step 3?" inside "step 5?") |
| Recursion | a function that asks itself a smaller question |
| Call tree | the drawing of who-called-whom in a recursion; repeated boxes mean repeated work |
| Exponential time | the work multiplies with every extra step (about 1.6 times per n for naive Fibonacci) |
| Cache / memo | a notebook where you write answers so you never work them out twice |
| Greedy | always grab what looks best right now, without looking ahead |
| Counting DP vs optimisation DP | "how many ways" (add the options) vs "best way" (take min or max) |
| "Ends at i" state | the best answer that must finish exactly at position i (Kadane) |
| Modulo 10⁹ + 7 | keep only the remainder after dividing by 1,000,000,007, so huge counts stay small |
| Combination vs permutation | a set where order doesn't matter (1+2 = 2+1) vs a sequence where it does |
| Stack overflow | too many unfinished function calls at once; Java runs out of room for them |
| Sentinel | a special value meaning "unknown" or "impossible", such as -1 or INF |

## 3. Fibonacci four ways: why DP matters (measured)
> **In one line:** naive recursion is exponential; memoisation, tabulation and two variables are all linear.
>
> **Picture:** climbing a staircase while remembering which steps you've already counted, instead of recounting from the bottom each time.

```java
import java.util.Arrays;                         // fill

public class Fib {  // four versions of Fibonacci, measured
    static long calls = 0;                       // how many times a function was entered

    static long naive(int n) {                   // plain recursion: recomputes the same values again and again
        calls++;  // count this call
        if (n <= 1) return n;                    // base cases: fib(0) = 0, fib(1) = 1
        return naive(n - 1) + naive(n - 2);      // two calls per call → exponential
    }

    static long[] memo;                          // memo[i] = fib(i) once known, -1 = not computed yet

    static long memoFib(int n) {                 // top-down: recursion + remembering
        calls++;  // count this call
        if (n <= 1) return n;                    // base cases
        if (memo[n] != -1) return memo[n];       // already solved: answer at once
        return memo[n] = memoFib(n - 1) + memoFib(n - 2); // solve once, store, return
    }

    static long table(int n) {                   // bottom-up: fill a table from the smallest case
        if (n <= 1) return n;  // base cases
        long[] dp = new long[n + 1];             // dp[i] = fib(i)
        dp[0] = 0;                               // base case
        dp[1] = 1;                               // base case
        for (int i = 2; i <= n; i++) dp[i] = dp[i - 1] + dp[i - 2]; // each value from the two before it
        return dp[n];  // fib(n)
    }

    static long twoVars(int n) {                 // dp[i] only needs the last two values: O(1) space
        long prev = 0, cur = 1;                  // fib(0), fib(1)
        if (n == 0) return 0;  // fib(0)
        for (int i = 2; i <= n; i++) {  // fib(2) up to fib(n)
            long next = prev + cur;              // fib(i)
            prev = cur;                          // slide the window forward
            cur = next;  // the newest value
        }
        return cur;  // fib(n)
    }

    public static void main(String[] args) {  // program starts here
        long t0 = System.nanoTime();  // start the clock
        long a = naive(40);  // the slow version
        long t1 = System.nanoTime();  // stop the clock
        System.out.println("naive(40) = " + a + ", calls = " + calls + ", ms = " + (t1 - t0) / 1_000_000);  // value, calls and milliseconds
        calls = 0;  // reset the counter
        memo = new long[41];  // slots 0..40
        Arrays.fill(memo, -1);                   // -1 means "unknown" (fib values are never negative)
        System.out.println("memo(40)  = " + memoFib(40) + ", calls = " + calls);  // the fast version: 79 calls
        System.out.println("table(40) = " + table(40) + ", twoVars(90) = " + twoVars(90));  // same answers without recursion
        System.out.println("twoVars(93) = " + twoVars(93) + "  ← overflow: fib(93) does not fit in a long");  // fib(93) is too big for a long
    }
}
```
**Measured on this box (JDK 21):**
| Version | Calls / steps for n = 40 | Time | Space |
|---|---|---|---|
| Naive recursion | **331,160,281 calls** | 458 ms | O(n) stack |
| Memoised recursion | **79 calls** | ~0 ms | O(n) memo + O(n) stack |
| Table | 39 loop steps | ~0 ms | O(n) |
| Two variables | 39 loop steps | ~0 ms | **O(1)** |

The naive version makes about 1.6ⁿ calls: n = 50 would take roughly a minute at this speed, n = 60 about two hours. The memoised version makes at most 2 calls per value of n. The last line shows another lesson: **fib(93) overflows a `long`** and prints a negative number. Counting problems usually ask for the answer "modulo 10⁹ + 7" for this reason.

**Why 79 calls?** The first chain of calls goes 40 → 39 → ... → 1 (always the `n - 1` call first): 40 calls, and it fills the memo on the way back. Then each of n = 2..40 makes its second call, for n − 2, which is answered at once from the memo or a base case: 39 more calls. 40 + 39 = 79.

## 4. The 5-step recipe (use it on every DP problem)
> **In one line:** state, transition, base cases, order, answer: write each in words before coding.
>
> **Picture:** a recipe card: ingredients, steps, oven temperature, order, and how to tell it's done.

1. **State:** say in words what `dp[i]` means. "dp[i] = the fewest coins that make amount i." If you can't say it, you can't code it.
2. **Transition:** think about the **last choice**. "The last coin was c, so `dp[i] = 1 + dp[i − c]` for the best c."
3. **Base cases:** the states the transition can't compute. `dp[0] = 0`.
4. **Order:** compute a state only after the states it uses. Usually i from small to large.
5. **Answer:** which state is the answer? Often `dp[n]`, sometimes `max(dp[i])` over all i.

Then check: the number of states × the work per state = the time. Can you keep fewer states (space)?

## 5. Climbing stairs and min-cost stairs
> **In one line:** ways(n) = ways(n − 1) + ways(n − 2): your last move was a 1-step or a 2-step.
>
> **Picture:** counting the ways up a staircase by asking "what was my last step?".

```java
public class Stairs {  // climbing stairs: counting and cheapest
    // Ways to climb n steps taking 1 or 2 steps at a time.
    static long ways(int n) {  // ways to climb n steps with 1 or 2 at a time
        long[] dp = new long[n + 1];             // dp[i] = number of ways to stand on step i
        dp[0] = 1;                               // one way to be at the bottom: do nothing
        for (int i = 1; i <= n; i++) {  // every step from 1 to n
            dp[i] = dp[i - 1];                   // last move was a 1-step from i - 1
            if (i >= 2) dp[i] += dp[i - 2];      // or a 2-step from i - 2
        }
        return dp[n];  // ways to reach the top
    }

    // Cheapest way to the top: cost[i] is paid when you step ON stair i; start on stair 0 or 1; top is past the end.
    static int minCost(int[] cost) {  // cheapest way to the top
        int n = cost.length;  // number of stairs
        int[] dp = new int[n + 1];               // dp[i] = cheapest total to arrive at position i
        dp[0] = 0;                               // starting positions are free to arrive at
        dp[1] = 0;  // starting on stair 1 is free too
        for (int i = 2; i <= n; i++)  // every later position
            dp[i] = Math.min(dp[i - 1] + cost[i - 1], dp[i - 2] + cost[i - 2]); // leave stair i-1 or i-2, paying for it
        return dp[n];                            // position n = the top
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(ways(5));             // 8: 11111, 2111, 1211, 1121, 1112, 221, 212, 122
        System.out.println(minCost(new int[]{10, 15, 20})); // 15: start on stair 1, pay 15, jump to the top
        System.out.println(minCost(new int[]{1, 100, 1, 1, 1, 100, 1, 1, 100, 1})); // 6
    }
}
```
- `ways`: **counting** DP, so the transition **adds**. O(n) time, O(n) space, or O(1) with two variables.
- `minCost`: **optimisation** DP, so the transition takes the **min**. Note how the meaning of `dp[i]` ("cheapest total to **arrive** at position i") decides the base cases: you can start on stair 0 or 1 for free, so `dp[0] = dp[1] = 0`.

## 6. House robber: take it or skip it
> **In one line:** for each house: take it plus the best from two houses back, or skip it and keep the best so far.
>
> **Picture:** picking fruit from a row of trees where you can't pick from two trees side by side.

```java
import java.util.ArrayList;                      // chosen houses
import java.util.Collections;                    // reverse
import java.util.List;                           // list type

public class Robber {  // house robber with the chosen houses
    // Pick houses (no two neighbours) with the largest total. Also returns which houses.
    public static void main(String[] args) {  // program starts here
        int[] a = {2, 7, 9, 3, 1};               // money in each house
        int n = a.length;  // number of houses
        long[] dp = new long[n + 1];             // dp[i] = best total using only the first i houses
        dp[0] = 0;                               // no houses, no money
        dp[1] = a[0];                            // one house: take it
        for (int i = 2; i <= n; i++)  // houses 2..n
            dp[i] = Math.max(dp[i - 1],          // skip house i-1 (0-based): keep the best of the first i-1
                             dp[i - 2] + a[i - 1]); // take house i-1: its neighbour must be skipped
        System.out.println(dp[n]);               // 12 = 2 + 9 + 1
        List<Integer> pick = new ArrayList<>();  // rebuild the choice by walking the table backwards
        for (int i = n; i >= 1; ) {  // walk back from the last house
            if (i == 1 || dp[i] != dp[i - 1]) { pick.add(i - 1); i -= 2; } // dp changed here → house i-1 was taken
            else i -= 1;                         // same as without it → skipped
        }
        Collections.reverse(pick);  // now in left-to-right order
        System.out.println(pick);                // [0, 2, 4]
    }
}
```
- **Choice per item:** skip house i (answer stays `dp[i−1]`) or take it (then its neighbour is skipped: `dp[i−2] + a[i]`). This take/skip shape is the start of knapsack (Day 29).
- **Reconstruction:** if `dp[i] != dp[i−1]`, the best answer for the first i houses had to take house i−1. Walk backwards and jump by 2 after a take.
- `dp` table for `{2, 7, 9, 3, 1}`: `[0, 2, 7, 11, 11, 12]`.

**Dry run: houses `[2, 7, 9, 3, 1]`** (dp[i] = max(dp[i − 1], dp[i − 2] + a[i]))

| i | a[i] | skip = dp[i − 1] | take = dp[i − 2] + a[i] | dp[i] |
|---|---|---|---|---|
| 0 | 2 | 0 | 2 | 2 |
| 1 | 7 | 2 | 7 | 7 |
| 2 | 9 | 7 | 2 + 9 = 11 | 11 |
| 3 | 3 | 11 | 7 + 3 = 10 | 11 |
| 4 | 1 | 11 | 11 + 1 = 12 | **12** (houses 0, 2, 4) |

## 7. Coin change (fewest coins): when greedy fails
> **In one line:** dp[a] = 1 + min(dp[a − coin]) over all coins; greedy only works for some coin systems.
>
> **Picture:** making ₹6 from coins {1, 3, 4}: greedy grabs 4 + 1 + 1, but 3 + 3 is better.

```java
import java.util.Arrays;                         // fill

public class Coins {  // fewest coins by DP
    // Fewest coins to make amount (each coin can be used any number of times), or -1.
    static int minCoins(int[] coins, int amount) {  // fewest coins for amount, or -1
        int INF = Integer.MAX_VALUE / 2;         // "impossible", safe to add 1 to
        int[] dp = new int[amount + 1];          // dp[x] = fewest coins that make exactly x
        Arrays.fill(dp, INF);  // every amount starts as impossible
        dp[0] = 0;                               // zero coins make 0
        for (int x = 1; x <= amount; x++)        // small amounts first: they are the subproblems
            for (int c : coins)                  // the last coin used is c...
                if (c <= x && dp[x - c] + 1 < dp[x]) dp[x] = dp[x - c] + 1; // ...on top of the best way to make x - c
        return dp[amount] >= INF ? -1 : dp[amount];  // INF means impossible
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(minCoins(new int[]{1, 3, 4}, 6)); // 2 (3 + 3); greedy would take 4 + 1 + 1 = 3 coins
        System.out.println(minCoins(new int[]{2}, 3));       // -1
    }
}
```
Greedy ("always take the biggest coin that fits") works for Indian rupee coins and notes, but not for every coin system. With coins {1, 3, 4} and amount 6, greedy takes 4 + 1 + 1 (3 coins), but 3 + 3 uses 2. DP tries every possible **last coin**, so it can't be fooled. Time O(amount × coins), space O(amount).

**Dry run: the fewest coins for amount 6 with coins {1, 3, 4}**

| a | dp[a − 1] + 1 | dp[a − 3] + 1 | dp[a − 4] + 1 | dp[a] |
|---|---|---|---|---|
| 0 | | | | 0 (base) |
| 1 | 1 | – | – | 1 |
| 2 | 2 | – | – | 2 |
| 3 | 3 | 1 | – | 1 |
| 4 | 2 | 2 | 1 | 1 |
| 5 | 2 | 3 | 2 | 2 |
| 6 | 3 | **2** | 3 | **2** (3 + 3) |

Greedy (take the biggest coin first) gives 4 + 1 + 1 = **3** coins, which is wrong.

## 8. Kadane's algorithm: DP with "ending here"
> **In one line:** best ending here = max(this element, best ending at the previous + this element).
>
> **Picture:** a winning streak that is either continued or restarted.

```java
public class Kadane {  // largest sum of a contiguous subarray
    // Largest sum of a non-empty contiguous subarray.
    public static void main(String[] args) {  // program starts here
        int[] a = {-2, 1, -3, 4, -1, 2, 1, -5, 4};  // the example array
        long endHere = a[0];                     // best sum of a subarray that ENDS at the current index
        long best = a[0];                        // best seen anywhere
        for (int i = 1; i < a.length; i++) {  // every later element
            endHere = Math.max(a[i], endHere + a[i]); // start fresh at i, or extend the run ending at i - 1
            best = Math.max(best, endHere);  // best over all ending points
        }
        System.out.println(best);                // 6 = 4 - 1 + 2 + 1
    }
}
```
The trick is the **state**. "Best subarray in the first i elements" is hard to extend, but "best subarray that **ends at** i" is easy: either extend the run ending at i − 1 or start fresh at i. The answer is the best over all i. Many DP problems (longest increasing subsequence, practice Problem 11) use the same "ends at i" state.

## 9. Top-down vs bottom-up
> **In one line:** top-down = recursion + memo (easy to write); bottom-up = loops over a table (no recursion depth limit).
>
> **Picture:** starting from the goal and asking for help, versus building up from the ground floor.

| | Memoisation (top-down) | Tabulation (bottom-up) |
|---|---|---|
| How it looks | the recursive formula + a cache | a loop filling `dp[]` |
| Computes | only the states actually needed | every state in the range |
| Order | automatic (recursion finds it) | you must choose a valid order |
| Stack depth | up to the number of states: risk of `StackOverflowError` | none |
| Speed | slower (call overhead, cache lookups) | faster, cache-friendly arrays |
| Space optimisation | hard | easy (keep the last rows/values) |
| Best for | first draft, sparse or awkward state spaces | final solution, big n |

**Measured:** the memoised stairs count with recursion depth n worked for n = 1,000 and threw **`StackOverflowError` at n = 10,000** with the default thread stack on this box. The loop version handles n = 10⁷ easily.

## 10. How it works inside
> **In one line:** memo arrays versus HashMaps, boxing costs and recursion depth, measured.
>
> **Picture:** looking under the bonnet of a DP solution.

**`long[] memo` with `Arrays.fill(memo, -1)`:** a new `long[]` is zero-filled by the JVM. If 0 can be a real answer, you need a different "unknown" marker. `Arrays.fill` is a plain loop: `for (int i = 0; i < a.length; i++) a[i] = val;`, O(n). Alternatives: a `Long[]` (null = unknown, but each value is boxed: about 16 bytes + an 8-byte or 4-byte reference, versus 8 bytes), or a separate `boolean[] known`.

**`HashMap<Integer, Long>` as a memo:** handy when states are sparse or not small integers (for example a string or a pair). `get` hashes the key (`Integer.hashCode()` is the value itself, spread by `h ^ (h >>> 16)`), picks a bucket and compares keys: O(1) on average. It is much slower than an array: boxing, hashing and pointer chasing. Use an array whenever the states are 0..n.

**`computeIfAbsent` with recursion: don't.**
```java
import java.util.HashMap;                        // memo keyed by n
import java.util.Map;                            // map type

public class MapMemo {  // why computeIfAbsent and recursion don't mix
    static Map<Integer, Long> memo = new HashMap<>();  // the memo: n → fib(n)

    static long fibBad(int n) {                  // looks neat, but modifies the map from inside computeIfAbsent
        if (n <= 1) return n;  // base cases
        return memo.computeIfAbsent(n, k -> fibBad(k - 1) + fibBad(k - 2)); // recursive call inserts into the same map
    }

    static long fibGood(int n) {                 // check, compute, then put: always safe
        if (n <= 1) return n;  // base cases
        Long known = memo.get(n);                // null = not computed yet
        if (known != null) return known;  // already known: return it
        long v = fibGood(n - 1) + fibGood(n - 2);  // compute with the map untouched
        memo.put(n, v);                          // store after the recursive calls have finished
        return v;  // fib(n)
    }

    public static void main(String[] args) {  // program starts here
        try {  // the bad version throws
            System.out.println(fibBad(30));  // expected to fail on JDK 9+
        } catch (Exception e) {  // print the exception's name
            System.out.println("fibBad: " + e.getClass().getSimpleName()); // ConcurrentModificationException
        }
        memo.clear();  // start the good version with an empty memo
        System.out.println("fibGood: " + fibGood(30));                      // 832040
    }
}
```
On JDK 9+, `HashMap.computeIfAbsent` records the map's modification count before calling your function and throws **`ConcurrentModificationException`** if the function changed the map. The recursive call inserts other keys, so it fails (verified above on JDK 21). Use the plain `get` / compute / `put` pattern.

**`Math.max(a, b)` / `Math.min`:** `return (a >= b) ? a : b;` (for `int`/`long`). O(1). The JIT turns it into a single conditional-move instruction.

**Recursion cost:** each Java call pushes a stack frame (return address, locals, operands). A deep memoised recursion needs one frame per pending state, which is why the measured n = 10,000 overflowed. Fixes: tabulate, or run the recursion in a `new Thread(null, task, "dp", 1 << 26)` with a bigger stack.

**Modulo arithmetic:** with a and b already reduced (< MOD = 10⁹ + 7), `a + b` is at most 2 × 10⁹ + 12. That just fits in an `int` (max 2,147,483,647), but adding three values or multiplying does not. `a * b` can reach about 10¹⁸, which fits only in a `long` (max about 9.22 × 10¹⁸). Simple rule: keep DP counts in `long` and apply `% MOD` after every addition or multiplication.

## 11. Complexity summary
> **In one line:** how much time and memory each dynamic programming operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | States | Work per state | Time | Space (optimised) |
|---|---|---|---|---|
| Fibonacci / stairs (1 or 2) | n | O(1) | O(n) | O(1) |
| Stairs with steps 1..k | n | O(k) | O(n · k) | O(n), or O(k) with a window |
| Min-cost stairs, house robber | n | O(1) | O(n) | O(1) |
| Coin change (fewest, or count) | amount | O(coins) | O(amount · coins) | O(amount) |
| Kadane | n | O(1) | O(n) | O(1) |
| Longest increasing subsequence | n | O(n) | O(n²) (O(n log n) exists) | O(n) |
| Word break | n + 1 | O(n) substring checks | O(n² · L) | O(n) |

## 12. Common mistakes
> **In one line:** the bugs people really make with dynamic programming, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Not defining the state in words.** Most wrong DP code comes from a vague `dp[i]`.
2. **Wrong base case.** `ways(0) = 1` (one way to do nothing), not 0. `minCoins(0) = 0`.
3. **Wrong order.** Reading `dp[i + 1]` while filling i upward reads a value that is not computed yet.
4. **Overflow.** Counts grow exponentially: use `long` and the modulus at **every** addition.
5. **`INF + 1` overflow in min-DP.** Use `Integer.MAX_VALUE / 2` (or check for INF first).
6. **Memo marker clash.** Using 0 for "unknown" when 0 is a valid answer means those states are recomputed every time (the code is still correct, but it can be exponential again).
7. **Combinations vs permutations in coin counting.** Coins in the **outer** loop counts combinations ({1, 2} = {2, 1}); amounts in the outer loop counts ordered sequences (practice Problem 8).
8. **Greedy instead of DP.** Greedy coin change fails for {1, 3, 4}. Prove greedy or use DP.
9. **Deep recursion.** Memoisation on n = 10⁵ overflows the stack. Tabulate.
10. **Forgetting the circular case.** In house robber on a circle, the first and the last house are neighbours: solve twice (without the first, without the last).

### Every-corner checklist (run through it before you say "done")
- **Size 0 and 1:** `dp[1]` doesn't exist when n = 0, so guard before you set the base cases. Climbing 0 stairs has 1 way. Robbing 0 houses gives 0.
- **Impossible states:** coin change with no solution returns −1. Keep INF as `Integer.MAX_VALUE / 2` so `INF + 1` doesn't wrap, and convert INF to −1 at the end.
- **Negative values:** house robber with negative amounts: skipping is always allowed, so the answer is ≥ 0. Kadane with all negatives must return the largest element (not 0) when the subarray can't be empty.
- **Overflow:** path or way counts grow exponentially. Use `long` and apply the modulus after **every** addition. Climbing stairs overflows an `int` after n = 45.
- **Memo markers:** use `-1` or an `Integer[]` with `null` for "not computed" whenever 0 is a valid answer.
- **Order of loops (coin counting):** coins outside counts combinations, and amounts outside counts ordered sequences. Say which one the problem wants.
- **Recursion depth:** top-down memo with n = 10⁵ overflows the stack, so convert to bottom-up.
- **Space optimisation:** when dp[i] needs only dp[i − 1] and dp[i − 2], keep two variables (O(1) space). Update them in the right order (use a temporary variable).

### More corners (checked in the runnable sections below)
- **0 as the memo marker** when 0 is a real answer: still correct, but 23,886 calls instead of 173 (14b, trace 7).
- **Loop order in coin counting** gives 3 (sets) or 5 (orders) for the same input (14b, trace 6).
- **Two-variable update order:** `prev = cur; cur = prev + cur` doubles instead of adding (14b, trace 8).
- **`int` sums of three values near 10⁹** overflow even when each is below MOD (14c).
- **Negative remainders:** `(a - b) % MOD` can be negative in Java; add MOD first or use `Math.floorMod` (14c).
- **Reconstruction needs the full table** (or a stored choice per state); after squeezing to two variables you can no longer walk back.

## 13. Interview questions with answers
> **In one line:** short questions an interviewer asks about dynamic programming, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is dynamic programming?** Solving a problem by combining solutions of overlapping subproblems, each solved once and stored.
2. **When does DP apply?** When there is optimal substructure (the answer is built from sub-answers) and the subproblems overlap. Without overlap it is just divide and conquer (merge sort).
3. **Memoisation vs tabulation?** Top-down recursion with a cache vs a bottom-up loop. Same complexity; tabulation has no recursion limit and is easier to optimise for space.
4. **How do you find the time complexity of a DP?** The number of states × the work per state.
5. **Why is naive recursive Fibonacci slow?** It recomputes the same values: about 1.6ⁿ calls (331 million for n = 40, measured).
6. **Coin change: why not greedy?** It can fail for some coin systems ({1, 3, 4}, amount 6). DP considers every last coin.
7. **How do you print the chosen items, not just the best value?** Store the choice per state, or walk back through the table checking which transition produced each value.
8. **How do you reduce space?** If `dp[i]` only uses `dp[i−1]` and `dp[i−2]`, keep two variables.
9. **What is Kadane's algorithm?** DP where the state is "best subarray ending here": `end = max(a[i], end + a[i])`. O(n), O(1).
10. **How is DP related to shortest paths?** A DP is a shortest/longest path in the DAG of states (Day 26/27): states are vertices, transitions are edges, and a valid order is a topological order.

11. **How do you tell a counting DP from an optimisation DP?** "How many ways" adds over the choices; "smallest/largest" takes min or max over them. The base cases differ too: ways(0) = 1, cost(0) = 0.
12. **Why can greedy coin change fail, and when is it safe?** It never reconsiders, so {1, 3, 4} with 6 gives 4 + 1 + 1. It is safe for "canonical" coin systems such as Indian rupee denominations; prove it or use DP.
13. **What changes if each coin can be used at most once?** It becomes 0/1 knapsack: loop over coins outside and amounts **downward** inside, so a coin is not reused in the same pass (Day 29).
14. **How do you count the calls a memoised recursion makes?** Each state is computed once; every computation makes a fixed number of calls, so calls ≤ states × choices + 1 (79 for Fibonacci at n = 40: 14b, trace 1).
15. **Why does Kadane restart when the running sum is negative?** A negative prefix can only make any later run smaller, so the best run ending at i either starts fresh at i or extends a positive run (14b, trace 5).

## 14. Scenario-based questions
> **In one line:** real work situations where dynamic programming decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A pricing service computes the fewest "credit packs" (sizes 1, 3, 4, ...) to cover a usage amount. Product says the greedy result is sometimes wrong. What do you do?**
   Replace greedy with the coin-change DP over amounts (section 7). If amounts are huge (10⁹) but pack sizes are small, use DP up to a bound and greedy above it only after proving it is safe, or cache results per amount.
2. **A log ingestion job must split a run-together token string (e.g. `"usererrortimeout"`) into known keywords. It sometimes hangs on long inputs.**
   The hang is naive backtracking, which is exponential on inputs like `"aaaa...ab"`. Use word-break DP: `ok[i]` = "the first i characters can be split", O(n² · L). Memoising the recursive version also fixes it, but watch the recursion depth.
3. **An on-call engineer wants the worst continuous window of latency increase (sum of deltas) in a day's metrics.**
   Kadane's algorithm on the deltas: O(n) in one pass, constant memory, so it even works on a stream.
4. **A recursive memoised solution passes tests but crashes in production with `StackOverflowError` on large inputs.**
   The recursion depth equals the number of chained states. Convert to a bottom-up loop (preferred), or run it on a thread with a larger stack as a stop-gap.
5. **A capacity planner counts how many ways a 30-day budget can be split into weekly or monthly reservations. The numbers become negative.**
   `long` overflow. Either the business really needs exact huge counts (use `BigInteger`) or, as in contests, report modulo a prime. A negative count is always a sign of overflow.
6. **"A pricing service computes 'cheapest bundle for n items' recursively. It's fine for n = 20 but times out at n = 60, and the CPU graph is flat at 100%."**
   The same sub-question (the cheapest price for k items) is being solved again and again: the call tree grows exponentially, like the naive Fibonacci in Section 3. Add a `long[] memo` (top-down) or fill `dp[0..n]` in order (bottom-up). Each state is then solved once, so the time becomes states × choices per state. Also check that the answer fits in a `long`, and add a test that compares the memoised version with the slow one for small n.
7. **"A billing system counts the ways to pay an amount with given voucher values, where order doesn't matter, but the count comes out too high."**
   The loops are probably in the wrong order. With the **amount** in the outer loop, `ways[a] += ways[a − v]` counts every ordering separately (permutations, LeetCode 377). Put the **voucher values** in the outer loop and the amount inside to count each combination once (LeetCode 518).
8. **"A 'fewest steps to reduce n to 0' feature (eat 1, eat n/2 if n is even, eat 2n/3 if divisible by 3) uses an array of size n and runs out of memory for n = 10⁹."**
   Most states are never needed. Memoise only the reachable ones in a `HashMap`: `f(n) = 1 + min(n % 2 + f(n / 2), n % 3 + f(n / 3))` (first eat single oranges until a division works). Only O(log² n) states appear, a few hundred for 10⁹ (LeetCode 1553).

9. **An e-commerce site shows "minimum number of packages to ship n items" using boxes of 6, 9 and 20. The greedy version sometimes says "impossible" for orders that can be packed.**
   Greedy (largest box first) gets stuck: for 24 items it takes a 20 and is left with 4, which no box fits, while 6 + 9 + 9 works (3 boxes). Use the coin-change DP over the item count with the box sizes as coins; INF then means truly impossible (for example 43 items). Both numbers were checked with the DP.
10. **A mobile app counts the ways a user can climb a 100-level game, moving 1, 2 or 3 levels per turn, and the number displayed is negative.**
   The count is about 1.8 × 10²⁶, far beyond a `long`. Show it modulo a prime as contests do, or use `BigInteger` if the exact number is truly needed (it rarely is).
11. **A data team's "longest profitable streak" query sums every possible window and takes 40 minutes on a year of minute data.**
   That is O(n²) or worse. Kadane's algorithm finds the best window sum in one pass, O(n), and can run on the stream as data arrives.
12. **A pricing engine's memoised function uses a `HashMap<String, Long>` keyed by `"item:qty"` strings and is slow.**
   Building strings and hashing them dominates. If the states are small integers, use a 2D `long[][]` array indexed by item and quantity; if not, pack the pair into one `long` key (`item * BIG + qty`).

## 14b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small runs that print every DP table and choice in this note.
>
> **Picture:** filling in a times table one box at a time, using the boxes already filled.

Eight small runs that print the tables and choices the note describes, so you can follow each DP one cell at a time.

```java
import java.util.*;                                            // lists, arrays, maps

public class Day28Trace {                                      // eight small traces of the DP ideas in this note
    static int calls = 0; static StringBuilder tree = new StringBuilder(); // call counter and drawing
    static long naive(int n, int depth) { calls++; tree.append("  ").append("  ".repeat(depth)).append("fib(").append(n).append(")\n"); if (n <= 1) return n; return naive(n - 1, depth + 1) + naive(n - 2, depth + 1); } // draws the call tree
    static long[] memo; static int memoCalls = 0;              // for the memo version
    static long memoFib(int n) { memoCalls++; if (n <= 1) return n; if (memo[n] != -1) return memo[n]; return memo[n] = memoFib(n - 1) + memoFib(n - 2); } // section 3's version
    static int[] coins = {4, 6}; static int[] m0, m1; static int c0 = 0, c1 = 0; // for the marker trace
    static int waysZeroMarker(int x) { c0++; if (x == 0) return 1; if (m0[x] != 0) return m0[x]; int s = 0; for (int c : coins) if (c <= x) s += waysZeroMarker(x - c); return m0[x] = s; } // 0 = "unknown" (clashes)
    static int waysMinusMarker(int x) { c1++; if (x == 0) return 1; if (m1[x] != -1) return m1[x]; int s = 0; for (int c : coins) if (c <= x) s += waysMinusMarker(x - c); return m1[x] = s; } // -1 = "unknown"
    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: the naive call tree for fib(4)"); // header
        naive(4, 0); System.out.print(tree); System.out.println("  " + calls + " calls; fib(2) was computed " + (tree.toString().split("fib\\(2\\)", -1).length - 1) + " times"); // repeated work
        memo = new long[41]; Arrays.fill(memo, -1); memoFib(40); System.out.println("  memo version for n = 40: " + memoCalls + " calls (2n - 1)"); // linear
        System.out.println("Trace 2: stairs tables"); // header
        long[] w = new long[6]; w[0] = 1; for (int i = 1; i <= 5; i++) { w[i] = w[i - 1]; if (i >= 2) w[i] += w[i - 2]; } System.out.println("  ways dp[0..5] = " + Arrays.toString(w)); // counting adds
        int[] cost = {10, 15, 20}; int[] dp = new int[4]; for (int i = 2; i <= 3; i++) dp[i] = Math.min(dp[i - 1] + cost[i - 1], dp[i - 2] + cost[i - 2]); System.out.println("  minCost dp[0..3] for {10, 15, 20} = " + Arrays.toString(dp)); // optimisation takes min
        System.out.println("Trace 3: house robber {2, 7, 9, 3, 1}"); // header
        int[] a = {2, 7, 9, 3, 1}; long[] r = new long[6]; r[1] = a[0]; for (int i = 2; i <= 5; i++) { r[i] = Math.max(r[i - 1], r[i - 2] + a[i - 1]); System.out.println("  i=" + i + " skip " + r[i - 1] + " vs take " + (r[i - 2] + a[i - 1]) + " -> " + r[i]); } // each choice
        List<Integer> pick = new ArrayList<>(); for (int i = 5; i >= 1; ) { if (i == 1 || r[i] != r[i - 1]) { pick.add(i - 1); i -= 2; } else i--; } Collections.reverse(pick); System.out.println("  dp " + Arrays.toString(r) + ", houses " + pick); // rebuild
        System.out.println("Trace 4: fewest coins for 6 with {1, 3, 4}, and which coin came last"); // header
        int[] cs = {1, 3, 4}; int INF = Integer.MAX_VALUE / 2; int[] f = new int[7], last = new int[7]; Arrays.fill(f, INF); f[0] = 0; for (int x = 1; x <= 6; x++) for (int c : cs) if (c <= x && f[x - c] + 1 < f[x]) { f[x] = f[x - c] + 1; last[x] = c; } // DP with the choice
        List<Integer> used = new ArrayList<>(); for (int x = 6; x > 0; x -= last[x]) used.add(last[x]); int g = 6, greedy = 0; for (int i = cs.length - 1; i >= 0; i--) while (g >= cs[i]) { g -= cs[i]; greedy++; } // rebuild, and greedy
        System.out.println("  dp " + Arrays.toString(f) + ", last coin " + Arrays.toString(last) + " -> coins " + used + "; greedy uses " + greedy); // 2 vs 3
        System.out.println("Trace 5: Kadane on {-2, 1, -3, 4, -1, 2, 1, -5, 4}"); // header
        int[] k = {-2, 1, -3, 4, -1, 2, 1, -5, 4}; long end = k[0], best = k[0]; int start = 0, bs = 0, be = 0; StringBuilder kl = new StringBuilder(" " + end); // run start and best range
        for (int i = 1; i < k.length; i++) { if (k[i] > end + k[i]) { end = k[i]; start = i; } else end += k[i]; if (end > best) { best = end; bs = start; be = i; } kl.append(' ').append(end); } // restart or extend
        System.out.println("  endHere per index:" + kl + "; best " + best + " from index " + bs + " to " + be); // 6 from 3 to 6
        System.out.println("Trace 6: ways to pay 4 with {1, 2}: loop order decides what is counted"); // header
        int[] cc = {1, 2}; long[] comb = new long[5], perm = new long[5]; comb[0] = 1; perm[0] = 1; for (int c : cc) for (int x = c; x <= 4; x++) comb[x] += comb[x - c]; for (int x = 1; x <= 4; x++) for (int c : cc) if (c <= x) perm[x] += perm[x - c]; // two loop orders
        System.out.println("  coins outside: " + comb[4] + " (1111, 112, 22);  amounts outside: " + perm[4] + " (1111, 112, 121, 211, 22)"); // 3 vs 5
        System.out.println("Trace 7: memo marker clash: ways to make x with coins {4, 6}, x = 0..60"); // header
        m0 = new int[61]; m1 = new int[61]; Arrays.fill(m1, -1); for (int x = 0; x <= 60; x++) { waysZeroMarker(x); waysMinusMarker(x); } // same work list
        System.out.println("  calls with 0 as 'unknown': " + c0 + ";  with -1: " + c1 + "  (amounts with 0 ways, such as 2 and every odd amount, are recomputed every time)"); // the clash
        System.out.println("Trace 8: two variables updated in the wrong order"); // header
        long p = 0, c = 1, bp = 0, bc = 1; for (int i = 2; i <= 10; i++) { long nx = p + c; p = c; c = nx; bp = bc; bc = bp + bc; } // right vs wrong
        System.out.println("  fib(10) right = " + c + ";  'prev = cur; cur = prev + cur' gives " + bc + " (it doubles)"); // 55 vs 512
    }
}
```
```text
Trace 1: the naive call tree for fib(4)
  fib(4)
    fib(3)
      fib(2)
        fib(1)
        fib(0)
      fib(1)
    fib(2)
      fib(1)
      fib(0)
  9 calls; fib(2) was computed 2 times
  memo version for n = 40: 79 calls (2n - 1)
Trace 2: stairs tables
  ways dp[0..5] = [1, 1, 2, 3, 5, 8]
  minCost dp[0..3] for {10, 15, 20} = [0, 0, 10, 15]
Trace 3: house robber {2, 7, 9, 3, 1}
  i=2 skip 2 vs take 7 -> 7
  i=3 skip 7 vs take 11 -> 11
  i=4 skip 11 vs take 10 -> 11
  i=5 skip 11 vs take 12 -> 12
  dp [0, 2, 7, 11, 11, 12], houses [0, 2, 4]
Trace 4: fewest coins for 6 with {1, 3, 4}, and which coin came last
  dp [0, 1, 2, 1, 1, 2, 2], last coin [0, 1, 1, 3, 4, 1, 3] -> coins [3, 3]; greedy uses 3
Trace 5: Kadane on {-2, 1, -3, 4, -1, 2, 1, -5, 4}
  endHere per index: -2 1 -2 4 3 5 6 1 5; best 6 from index 3 to 6
Trace 6: ways to pay 4 with {1, 2}: loop order decides what is counted
  coins outside: 3 (1111, 112, 22);  amounts outside: 5 (1111, 112, 121, 211, 22)
Trace 7: memo marker clash: ways to make x with coins {4, 6}, x = 0..60
  calls with 0 as 'unknown': 23886;  with -1: 173  (amounts with 0 ways, such as 2 and every odd amount, are recomputed every time)
Trace 8: two variables updated in the wrong order
  fib(10) right = 55;  'prev = cur; cur = prev + cur' gives 512 (it doubles)
```
**What to notice:**
- Trace 1: even for fib(4), fib(2) is computed twice; the memo version needs only 2n − 1 = 79 calls for n = 40 (section 3 explains the count).
- Trace 2: the counting table adds (`1 1 2 3 5 8`), the cheapest-cost table takes the minimum; the answer 15 sits in the last cell.
- Trace 3: each row is one take-or-skip choice; the table `[0, 2, 7, 11, 11, 12]` matches section 6, and walking back gives houses 0, 2 and 4.
- Trace 4: storing the last coin for every amount lets you print the coins (`[3, 3]`); greedy uses 3 coins.
- Trace 5: the run restarts at index 1 and index 3 (where the old run was negative), and the best run is index 3 to 6, sum 6.
- Trace 6: with coins in the outer loop, each set of coins is counted once (3); with amounts outside, every order counts (5).
- Trace 7: using 0 for "unknown" when 0 is a real answer made 23,886 calls instead of 173: still correct, just far slower.
- Trace 8: updating `prev` before computing the new value turns Fibonacci into doubling (512 instead of 55). Use a temporary variable.

## 14c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, in plain code or checked against a second method, with the DP traps.
>
> **Picture:** opening the toolbox and naming every tool before the job starts.

Every library call used in this note, written in plain code or run next to a second method, with the traps that matter in DP code.

| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.fill(a, v)` | a loop writing v into every slot | O(n) | O(1) |
| `Math.max` / `Math.min` | one comparison | O(1) | O(1) |
| `new long[n]` / `new Long[n]` | zero-filled / null-filled | O(n) | 8 bytes / a reference (+16 bytes per boxed value) per slot |
| `x % MOD` | integer remainder; negative if x is negative | O(1) | O(1) |
| `Math.floorMod(x, m)` | remainder that is never negative | O(1) | O(1) |
| `Collections.reverse` | swaps the ends inward | O(n) | O(1) |
| `HashMap.get/put` | hash the key, look in one bucket | O(1) average | O(n) |
| `computeIfAbsent` | get, else run the function and put; checks the map was not changed meanwhile | O(1) + the function | O(1) |
| `new Thread(null, task, name, stackSize)` | a thread with its own (bigger) stack | O(1) to start | the stack size |

```java
import java.util.*;                                            // Arrays, Collections, HashMap

public class Day28Builtins {                                   // the library calls of this note, next to simple versions
    static void myFill(long[] a, long v) { for (int i = 0; i < a.length; i++) a[i] = v; } // Arrays.fill: O(n)
    static long myMax(long a, long b) { return a >= b ? a : b; } // Math.max: O(1)
    static long myMin(long a, long b) { return a <= b ? a : b; } // Math.min: O(1)
    static Map<Integer, Long> memo = new HashMap<>();          // for the computeIfAbsent check
    static long fibBad(int n) { if (n <= 1) return n; return memo.computeIfAbsent(n, k -> fibBad(k - 1) + fibBad(k - 2)); } // changes the map inside the function
    public static void main(String[] args) {                   // compares each simple version with the JDK
        long[] a = new long[5], b = new long[5]; myFill(a, -1); Arrays.fill(b, -1); System.out.println("myFill = Arrays.fill: " + Arrays.equals(a, b) + " " + Arrays.toString(b)); // same
        System.out.println("myMax = Math.max: " + (myMax(-3, 7) == Math.max(-3, 7)) + ", myMin = Math.min: " + (myMin(-3, 7) == Math.min(-3, 7))); // same
        System.out.println("new long[3] " + Arrays.toString(new long[3]) + ", new Long[3] " + Arrays.toString(new Long[3])); // 0 vs null as "unknown"
        Long x = 127L, y = 127L, p = 128L, q = 128L; System.out.println("Long == : 127 " + (x == y) + ", 128 " + (p == q) + "; equals 128: " + p.equals(q)); // boxing trap in Long[] memos
        int INF = Integer.MAX_VALUE / 2; System.out.println("Integer.MAX_VALUE + 1 = " + (Integer.MAX_VALUE + 1) + ";  (MAX / 2) + 1 = " + (INF + 1)); // why INF = MAX / 2
        long MOD = 1_000_000_007L, s = 0; int bad = 0; for (int i = 0; i < 3; i++) { s = (s + 999_999_999L) % MOD; bad += 999_999_999; } System.out.println("adding 999999999 three times: long with % MOD = " + s + ", plain int = " + bad); // int overflow
        long big = 1_000_000_006L * 1_000_000_006L; System.out.println("(MOD - 1) * (MOD - 1) as long = " + big + " (fits); as int it would not"); // products need long
        System.out.println("-7 % 5 = " + (-7 % 5) + ", Math.floorMod(-7, 5) = " + Math.floorMod(-7, 5) + " (after a subtraction, add MOD before %)"); // negative remainders
        List<Integer> l = new ArrayList<>(List.of(4, 2, 0)); Collections.reverse(l); System.out.println("Collections.reverse([4, 2, 0]) = " + l); // O(n)
        Map<Integer, Long> m = new HashMap<>(); m.put(5, 5L); System.out.println("HashMap get(5) = " + m.get(5) + ", get(6) = " + m.get(6) + " (null = not computed)"); // O(1) average
        try { System.out.println(fibBad(30)); } catch (Exception e) { System.out.println("computeIfAbsent with recursion: " + e.getClass().getSimpleName()); } // the trap of section 10
        int depth = 0; try { depth = deep(0); } catch (StackOverflowError e) { System.out.println("plain recursion overflowed the default stack (as section 9 measured)"); } // recursion depth
        int[] holder = new int[1]; Thread t = new Thread(null, () -> holder[0] = deepTo(100_000), "dp", 1 << 26); t.start(); try { t.join(); } catch (InterruptedException e) { } System.out.println("depth 100000 on a thread with a 64 MB stack: reached " + holder[0]); // the stop-gap fix
    }
    static int deep(int d) { return deep(d + 1) + 1; }         // never stops: shows the overflow
    static int deepTo(int n) { return n == 0 ? 0 : 1 + deepTo(n - 1); } // depth n
}
```
```text
myFill = Arrays.fill: true [-1, -1, -1, -1, -1]
myMax = Math.max: true, myMin = Math.min: true
new long[3] [0, 0, 0], new Long[3] [null, null, null]
Long == : 127 true, 128 false; equals 128: true
Integer.MAX_VALUE + 1 = -2147483648;  (MAX / 2) + 1 = 1073741824
adding 999999999 three times: long with % MOD = 999999983, plain int = -1294967299
(MOD - 1) * (MOD - 1) as long = 1000000012000000036 (fits); as int it would not
-7 % 5 = -2, Math.floorMod(-7, 5) = 3 (after a subtraction, add MOD before %)
Collections.reverse([4, 2, 0]) = [0, 2, 4]
HashMap get(5) = 5, get(6) = null (null = not computed)
computeIfAbsent with recursion: ConcurrentModificationException
plain recursion overflowed the default stack (as section 9 measured)
depth 100000 on a thread with a 64 MB stack: reached 100000
```
**What to notice:**
- A `long[]` memo starts with 0 everywhere; a `Long[]` memo starts with `null`, which is a clean "unknown" but costs a boxed object per value, and `==` on boxed values above 127 compares objects.
- `INF = Integer.MAX_VALUE / 2` leaves room for `INF + 1`; `Integer.MAX_VALUE + 1` wraps to the most negative number, which a min-DP would then pick.
- Three additions of 999,999,999 overflow an `int`. Keep counts in `long` and apply `% MOD` after every addition. After a subtraction, use `Math.floorMod` or add MOD first.
- `computeIfAbsent` with a recursive function throws `ConcurrentModificationException` on JDK 9 and later; use `get`, compute, `put`.
- Deep recursion overflows the default stack; a thread with a 64 MB stack reached depth 100,000. Prefer a bottom-up loop.

**Try it:** change Trace 7's memo to `Long[]` with `null` for "unknown" and check that the call count drops to 173 as well.

## 15. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that dynamic programming becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Fibonacci Number (509), Climbing Stairs (70), Min Cost Climbing Stairs (746).
2. House Robber (198), House Robber II (213), Delete and Earn (740).
3. Coin Change (322), Coin Change II (518), Combination Sum IV (377).
4. Decode Ways (91), Word Break (139).
5. Maximum Subarray (53), Maximum Product Subarray (152).
6. Longest Increasing Subsequence (300).

**Practice:** solve [day-28-practice-problems.md](day-28-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- DP = overlapping subproblems + remembering answers. Time = states × work per state.
- Recipe: state in words → transition from the **last choice** → base cases → order → answer.
- Counting DP adds (mod 10⁹ + 7); optimisation DP takes min/max.
- Memoisation: recursion + cache (watch stack depth and the "unknown" marker). Tabulation: loop, no stack, easy space savings.
- Never recurse inside `HashMap.computeIfAbsent`: `ConcurrentModificationException` (JDK 9+).
- Classic 1D shapes: stairs, take/skip (robber), unbounded items (coins), "ends at i" (Kadane, LIS).

**Next:** Day 29, 2D dynamic programming (grids, knapsack, longest common subsequence, edit distance).
