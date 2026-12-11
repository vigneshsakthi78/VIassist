# Day 13: Array Problem Patterns (prefix sum, Kadane, in-place tricks, rotation)

## 1. Simple explanation
> **In one line:** most array problems are one of a few patterns: prefix sums, Kadane, a write pointer, reversal, counting, or a running best.
>
> **Picture:** a cookbook with six base recipes; most dishes are one of them with different spices.

Most array interview problems are variations of a few **patterns**: reusable ways of thinking. Once you recognize the pattern, the problem becomes familiar. Today: **prefix sums**, **Kadane's algorithm** (maximum subarray), **in-place write pointer**, **reversal-based rotation**, and **frequency counting**.

**Child-level picture:** a prefix sum is like the running total on a shopping bill. If the bill shows the running total after each item, you can find what items 3 to 7 cost by subtracting two totals, without adding them up again.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Subarray** | A continuous slice of an array: in `[1,2,3,4]`, `[2,3]` is a subarray, `[1,3]` is not |
| **Subsequence** | Elements in order but not necessarily continuous (`[1,3]` is a subsequence) |
| **Prefix sum** | `prefix[i]` = sum of the first i elements |
| **Range query** | A question about a slice, like "sum from index l to r" |
| **In-place** | Changing the array itself, using O(1) extra memory |
| **Brute force** | Trying every possibility; correct but usually slow |
| **Optimal** | The best known time/space for the problem |
| **Pattern** | A reusable approach that solves a family of problems |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Running total** | The sum so far as you walk left to right | 3, 3, 10, 12 for `[3, 0, 7, 2]` |
| **Inclusive range** | Both ends are counted | l..r = 2..4 means indexes 2, 3 and 4 |
| **Read pointer / write pointer** | Two indexes: one looks at every element, the other marks the next slot to fill | `a[write++] = a[read]` |
| **Keeper** | An element the filter decides to keep | non-zero values in Move Zeroes |
| **Rotate right by k** | Every element moves k places right, and the ones falling off the end come back at the front | `[1,2,3,4]` by 1 → `[4,1,2,3]` |
| **Frequency (count) array** | An array where index = value and the cell holds how many times it appeared | `count[404] = 2` |
| **Champion / best so far** | The best answer seen up to the current position | the lowest price so far in Stock Profit |
| **Contiguous** | Next to each other with no gaps | `[2, 3]` in `[1, 2, 3, 4]` |
| **XOR (`^`)** | A bit operation where equal bits give 0; any number XOR itself is 0 | `5 ^ 5 = 0`, `5 ^ 0 = 5` |
| **Offset** | A fixed number added to make values fit an array's indexes | `count[x + 1000]` for x from −1000 |
| **Stable** | Keeps equal or kept items in their original order | the write pointer keeps 1, 3, 12 in order |
| **Cache line** | The small block of neighbouring memory the CPU fetches at once (often 64 bytes, 16 ints) | walking an array left to right uses every fetched value |

## 3. Pattern 1: Prefix sums (fast range sums)
> **In one line:** store running totals once, then any range sum is one subtraction: `prefix[r + 1] − prefix[l]`.
>
> **Picture:** the odometer in a car: the distance between two towns is the reading at the second minus the reading at the first.

Build once in O(n); answer each "sum of a[l..r]" in O(1).
```java
import java.util.Arrays;  // Arrays.toString prints the prefix array

public class PrefixSum {  // prefix sums demo
    static long[] build(int[] a) {  // builds the running totals
        long[] prefix = new long[a.length + 1];          // prefix[0] = 0 makes the formula clean
        for (int i = 0; i < a.length; i++) {  // visit every element once
            prefix[i + 1] = prefix[i] + a[i];            // running total
        }
        return prefix;  // n + 1 totals, the first is 0
    }
    static long rangeSum(long[] prefix, int l, int r) {  // sum of a[l..r], both inclusive
        return prefix[r + 1] - prefix[l];                // total up to r minus total before l
    }
    public static void main(String[] args) {  // program starts here
        int[] errorsPerHour = {3, 0, 7, 2, 9, 1, 4};     // errors in each hour of a server.log
        long[] p = build(errorsPerHour);  // O(n) once; every range is O(1) after this
        System.out.println(Arrays.toString(p));          // [0, 3, 3, 10, 12, 21, 22, 26]
        System.out.println(rangeSum(p, 2, 4));           // 7 + 2 + 9 = 18 (hours 2..4)
        System.out.println(rangeSum(p, 0, 6));           // 26, whole day
    }
}
```
| Approach | Per query | k queries |
|---|---|---|
| Add up each time | O(n) | O(k × n) |
| Prefix sums | O(1) after O(n) build | O(n + k) |
Space: O(n) for the prefix array.

**Related problems:** equilibrium/pivot index, subarray sum equals K (prefix sums + HashMap, Day 15), 2D prefix sums for matrix region sums, product of array except self (prefix and suffix products).

**Dry run: building the prefix array for `{3, 0, 7, 2, 9, 1, 4}`**

| i | a[i] | prefix[i + 1] = prefix[i] + a[i] |
|---|---|---|
| | | prefix[0] = 0 |
| 0 | 3 | 3 |
| 1 | 0 | 3 |
| 2 | 7 | 10 |
| 3 | 2 | 12 |
| 4 | 9 | 21 |
| 5 | 1 | 22 |
| 6 | 4 | 26 |

Query sum(2..4) = prefix[5] − prefix[2] = 21 − 3 = **18** (7 + 2 + 9).

## 4. Pattern 2: Kadane's algorithm (maximum subarray sum)
> **In one line:** carry the best sum of a run ending here; when it goes negative, drop it and start again.
>
> **Picture:** a gambler's winning streak: once the streak puts you below zero, a fresh start is always better.

Problem: find the contiguous subarray with the largest sum. `[-2, 1, -3, 4, -1, 2, 1, -5, 4]` → `[4, -1, 2, 1]` = 6.

Idea in plain words: walk left to right carrying a "current run" sum. If the current run has become negative, it can only hurt whatever comes next, so throw it away and start fresh from the current element. Track the best run ever seen.
```java
public class Kadane {  // Kadane demo
    static int maxSubarray(int[] a) {  // largest sum of any non-empty run of neighbours
        int current = a[0];                              // best sum of a subarray ENDING here
        int best = a[0];                                 // best sum seen anywhere
        for (int i = 1; i < a.length; i++) {  // from the second element to the end
            current = Math.max(a[i], current + a[i]);    // extend the run, or start fresh at a[i]
            best = Math.max(best, current);              // remember the champion
        }
        return best;  // the largest run sum
    }
    static int[] maxSubarrayRange(int[] a) {             // also report where it starts and ends
        int current = a[0], best = a[0], start = 0, bestStart = 0, bestEnd = 0;  // running sum, best sum, and where the runs start and end
        for (int i = 1; i < a.length; i++) {  // from the second element to the end
            if (a[i] > current + a[i]) { current = a[i]; start = i; } // start a new run here
            else current += a[i];                                      // extend the run
            if (current > best) { best = current; bestStart = start; bestEnd = i; }  // a new champion: remember its range
        }
        return new int[]{best, bestStart, bestEnd};  // sum, start index, end index
    }
    public static void main(String[] args) {  // program starts here
        int[] a = {-2, 1, -3, 4, -1, 2, 1, -5, 4};  // the classic example array
        System.out.println(maxSubarray(a));              // 6
        int[] r = maxSubarrayRange(a);  // sum with its range
        System.out.println("sum " + r[0] + " from " + r[1] + " to " + r[2]); // sum 6 from 3 to 6
        System.out.println(maxSubarray(new int[]{-5, -2, -9})); // -2 (all negative: best single element)
    }
}
```
Time **O(n)**, space **O(1)**. Brute force (every start, every end) is O(n²). Starting `best` at 0 instead of `a[0]` is a classic bug for all-negative arrays.

**Dry run: Kadane on `[-2, 1, -3, 4, -1, 2, 1, -5, 4]`** (current = max(a[i], current + a[i]))

| i | a[i] | current | best |
|---|---|---|---|
| 0 | −2 | −2 (start) | −2 |
| 1 | 1 | max(1, −1) = 1 | 1 |
| 2 | −3 | max(−3, −2) = −2 | 1 |
| 3 | 4 | max(4, 2) = 4 (fresh start) | 4 |
| 4 | −1 | max(−1, 3) = 3 | 4 |
| 5 | 2 | max(2, 5) = 5 | 5 |
| 6 | 1 | max(1, 6) = 6 | **6** |
| 7 | −5 | max(−5, 1) = 1 | 6 |
| 8 | 4 | max(4, 5) = 5 | 6 |

## 5. Pattern 3: In-place write pointer (filter/compact without extra array)
> **In one line:** one pointer reads every element, and a second pointer writes only the ones you keep.
>
> **Picture:** sorting good apples onto a shelf: your eyes check every apple, and your hand places only the good ones, side by side.

Keep a `write` index for where the next "keeper" goes; a `read` index scans everything.
```java
import java.util.Arrays;  // Arrays.toString and copyOf for printing

public class WritePointer {  // write-pointer demo
    static void moveZeroes(int[] a) {                    // [0,1,0,3,12] -> [1,3,12,0,0], keep order
        int write = 0;  // next slot to fill with a keeper
        for (int read = 0; read < a.length; read++) {  // read every element once
            if (a[read] != 0) a[write++] = a[read];      // copy keepers forward
        }
        while (write < a.length) a[write++] = 0;         // fill the rest with zeros
    }
    static int removeDuplicatesSorted(int[] a) {         // returns new length; a must be sorted
        if (a.length == 0) return 0;  // empty array: nothing to keep
        int write = 1;  // the first element is always kept
        for (int read = 1; read < a.length; read++) {  // compare each element with the last kept one
            if (a[read] != a[write - 1]) a[write++] = a[read]; // new value? keep it
        }
        return write;  // how many unique values are now at the front
    }
    static int removeElement(int[] a, int val) {         // remove all copies of val
        int write = 0;  // next slot to fill
        for (int x : a) if (x != val) a[write++] = x;  // keep everything that is not val
        return write;  // the new length
    }
    public static void main(String[] args) {  // program starts here
        int[] z = {0, 1, 0, 3, 12};  // zeros mixed in
        moveZeroes(z);  // in place, order kept
        System.out.println(Arrays.toString(z));          // [1, 3, 12, 0, 0]
        int[] s = {1, 1, 2, 3, 3, 3, 4};  // sorted, with repeats
        int len = removeDuplicatesSorted(s);  // the first len slots are now unique
        System.out.println(Arrays.toString(Arrays.copyOf(s, len))); // [1, 2, 3, 4]
        int[] e = {3, 2, 2, 3, 5};  // two copies of 3 to remove
        System.out.println(removeElement(e, 3));         // 3 elements remain: 2, 2, 5
    }
}
```
All O(n) time, O(1) space.

**Dry run: moving the zeros in `[0, 1, 0, 3, 12]` to the end** (`w` = the next write slot)

| read i | a[i] | Keep? | Write | w after | Array |
|---|---|---|---|---|---|
| 0 | 0 | no | | 0 | `[0, 1, 0, 3, 12]` |
| 1 | 1 | yes | a[0] = 1 | 1 | `[1, 1, 0, 3, 12]` |
| 2 | 0 | no | | 1 | |
| 3 | 3 | yes | a[1] = 3 | 2 | `[1, 3, 0, 3, 12]` |
| 4 | 12 | yes | a[2] = 12 | 3 | `[1, 3, 12, 3, 12]` |
| fill | | | a[3..4] = 0 | | **`[1, 3, 12, 0, 0]`** |

## 6. Pattern 4: Rotation by reversal
> **In one line:** reverse the whole array, then reverse the two parts, and the array is rotated in place.
>
> **Picture:** turning a deck of cards over, then flipping each of the two piles back.

Rotate right by k: `[1,2,3,4,5,6,7]`, k = 3 → `[5,6,7,1,2,3,4]`.
Trick: reverse the whole array, then reverse the first k, then reverse the rest.
```java
import java.util.Arrays;  // Arrays.toString for printing

public class Rotate {  // rotation demo
    static void reverse(int[] a, int i, int j) {          // reverse a[i..j] in place
        while (i < j) { int t = a[i]; a[i++] = a[j]; a[j--] = t; }  // swap the ends and move both inwards
    }
    static void rotateRight(int[] a, int k) {  // shift every element k places to the right, wrapping around
        int n = a.length;  // array length
        k %= n;                                           // rotating by n is a full circle: no change
        reverse(a, 0, n - 1);                             // [7,6,5,4,3,2,1]
        reverse(a, 0, k - 1);                             // [5,6,7,4,3,2,1]
        reverse(a, k, n - 1);                             // [5,6,7,1,2,3,4]
    }
    public static void main(String[] args) {  // program starts here
        int[] a = {1, 2, 3, 4, 5, 6, 7};  // seven numbers
        rotateRight(a, 3);  // rotate right by 3
        System.out.println(Arrays.toString(a));           // [5, 6, 7, 1, 2, 3, 4]
        int[] b = {1, 2};  // a two-element array
        rotateRight(b, 5);                                // k bigger than n: 5 % 2 = 1
        System.out.println(Arrays.toString(b));           // [2, 1]
    }
}
```
Time O(n), space O(1). Alternatives: extra array `res[(i + k) % n] = a[i]` (O(n) space), or rotating one step k times (O(n·k), too slow).

## 7. Pattern 5: Counting / frequency array
> **In one line:** when the values are small, count them in an array indexed by the value.
>
> **Picture:** a tally board with a column for each score from 0 to 100.

When values are in a small known range, count them in an array instead of sorting or nested loops.
```java
public class Frequency {  // frequency array demo
    public static void main(String[] args) {  // program starts here
        int[] statusCodes = {200, 404, 200, 500, 200, 503, 404};   // from an access log
        int[] count = new int[600];                                // index = status code
        for (int c : statusCodes) count[c]++;                      // O(n)
        for (int code = 0; code < count.length; code++) {  // walk every possible code
            if (count[code] > 0) System.out.println(code + " -> " + count[code]);  // only print codes that appeared
        }
        int[] nums = {4, 3, 2, 7, 8, 2, 3, 1};                     // values 1..n: find the duplicates
        boolean[] seen = new boolean[nums.length + 1];  // seen[v] is true once v has appeared (values are 1..n)
        StringBuilder dups = new StringBuilder();  // collects the repeats
        for (int x : nums) {  // each value once, left to right
            if (seen[x]) dups.append(x).append(' ');  // seen before: a duplicate
            seen[x] = true;  // mark it as seen
        }
        System.out.println("duplicates: " + dups);                 // duplicates: 2 3
    }
}
```

## 8. Pattern 6: Single pass with running "best so far"
> **In one line:** one pass that keeps the best answer so far plus whatever is needed to update it.
>
> **Picture:** walking past shops and remembering only the cheapest price you've seen so far.

```java
public class StockProfit {  // best-so-far demo
    static int maxProfit(int[] prices) {                 // buy once, sell later once: max profit
        int minPrice = Integer.MAX_VALUE, best = 0;  // cheapest price so far (start huge), best profit so far
        for (int p : prices) {  // each day once
            minPrice = Math.min(minPrice, p);            // cheapest buy day so far
            best = Math.max(best, p - minPrice);         // profit if we sell today
        }
        return best;  // the best single buy-then-sell profit (0 if prices only fall)
    }
    static int missingNumber(int[] a) {                  // numbers 0..n with one missing
        int n = a.length;  // n numbers, so the values are 0..n
        long expected = (long) n * (n + 1) / 2;          // Gauss formula
        long actual = 0;  // the real total
        for (int x : a) actual += x;  // add every value
        return (int) (expected - actual);                // (XOR of indexes and values also works)
    }
    public static void main(String[] args) {  // program starts here
        System.out.println(maxProfit(new int[]{7, 1, 5, 3, 6, 4}));   // 5 (buy at 1, sell at 6)
        System.out.println(missingNumber(new int[]{3, 0, 1}));        // 2
    }
}
```

## 9. How to approach an array problem (interview script)
> **In one line:** clarify, give the brute force, name the pattern, optimise, dry-run, then code.
>
> **Picture:** a pilot's pre-flight checklist.

1. **Clarify:** sorted? negatives? duplicates? size limits? can I modify the input? what to return if empty?
2. **Brute force first**, say its complexity out loud.
3. **Look for a pattern:** range sums → prefix; best contiguous → Kadane/sliding window; sorted + pairs → two pointers; "seen before?" → hashing; compact/filter → write pointer.
4. **Optimize**, state the new time/space.
5. **Dry-run** on a small example and edge cases (empty, one element, all same, all negative).
6. Code cleanly, then test.

## 10. Time and space complexity summary
> **In one line:** how much time and memory each array patterns operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | Brute force | Optimal |
|---|---|---|
| Range sum queries | O(n) per query | O(1) per query after O(n) prefix, O(n) space |
| Maximum subarray | O(n²) | O(n) Kadane, O(1) space |
| Move zeroes / remove duplicates | O(n) with extra array | O(n), O(1) in place |
| Rotate by k | O(n·k) | O(n), O(1) via reversal |
| Best time to buy/sell | O(n²) | O(n), O(1) |
| Missing number | O(n log n) sort | O(n), O(1) sum or XOR |

## 11. Common mistakes
> **In one line:** the bugs people really make with array patterns, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Prefix array of size n instead of n + 1 (off-by-one in `prefix[r+1] - prefix[l]`).
- `int` prefix sums overflowing on large inputs: use `long`.
- Kadane: initializing `best = 0` (wrong for all-negative arrays).
- Rotation: forgetting `k %= n` (and dividing by zero when n = 0).
- Removing elements in a loop by shifting each time (O(n²)) instead of a write pointer.
- Not clarifying whether the input may be modified.

### Every-corner checklist (run through it before you say "done")
- **Empty and single-element arrays:** Kadane as written reads `a[0]`, so decide what an empty array means first. A single element is its own answer.
- **All negative:** Kadane must return the largest single element (−1 for `[-3, -1, -2]`). Starting `best` at 0 is the classic bug, unless an empty subarray is allowed.
- **Prefix overflow:** a prefix of 10⁵ values up to 10⁹ reaches 10¹⁴, so use `long[]`. The extra slot `prefix[0] = 0` removes the `l == 0` special case.
- **Off-by-one in ranges:** say out loud whether `r` is inclusive. With `prefix` of size n + 1, the inclusive range l..r is `prefix[r + 1] − prefix[l]`.
- **Rotation by k:** use `k %= n` first (k can be bigger than n, or 0), and guard n = 0. Rotating right by k equals rotating left by n − k.
- **Counting arrays need a known range:** for negative values, shift by an offset (`count[x + 1000]`). For a huge range, use a `HashMap`.
- **Duplicates:** decide whether "pair", "unique" or "first occurrence" counts duplicates. With a write pointer, removing duplicates needs a **sorted** array.
- **Stability:** a write pointer keeps the kept elements in their original order (it is stable). A swap-based partition does not.
- **Changing the input:** in-place patterns modify the caller's array. Copy first if the caller still needs the original.
- **The XOR missing-number trick** works only when exactly one number is missing and there are no extra duplicates. Otherwise use a sum (in a long) or a count.

- **Rotation with a negative k:** in Java `-1 % 7` is −1, not 6. If k can be negative (rotate left), use `Math.floorMod(k, n)`.
- **Kadane with a "start at `Integer.MIN_VALUE`" sum:** `Integer.MIN_VALUE + (-1)` wraps to a huge positive number. Start from `a[0]` instead, as the note does.
- **Prefix sums with negative numbers still work:** the formula never assumes values are positive, but "the range with the largest sum" is not simply the biggest prefix; it needs Kadane or min-prefix tracking.
- **Write pointer on a list you are looping over with for-each:** removing from an `ArrayList` inside a for-each throws `ConcurrentModificationException`. Use the write-pointer idea or `removeIf`.
- **Stock profit when prices only fall:** the answer is 0 (do not buy), not a negative number. Starting `best` at 0 is correct here, unlike Kadane.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about array patterns, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a prefix sum and when do you use it?** An array of running totals; use it for many range-sum queries on a static array: O(1) per query.
2. **Explain Kadane's algorithm.** Track the max sum ending at each index (`max(a[i], cur + a[i])`) and the global max. O(n) time, O(1) space.
3. **Subarray vs subsequence?** Subarray is contiguous; subsequence keeps order but may skip elements.
4. **How to rotate an array in O(1) extra space?** Three reversals: whole, first k, rest (after `k %= n`).
5. **How to remove duplicates from a sorted array in place?** Write pointer: copy when the value differs from the last kept one; return the new length.
6. **Find the missing number from 0..n?** Expected sum minus actual sum (use `long`), or XOR all indexes and values.
7. **How would you handle 2D range sums?** 2D prefix: `P[i][j] = a[i-1][j-1] + P[i-1][j] + P[i][j-1] − P[i-1][j-1]`; query with inclusion-exclusion.
8. **Product of array except self without division?** Prefix products from the left times suffix products from the right; O(n) time, O(1) extra besides output.

9. **Why does Kadane reset when the running sum goes below the current element?** A run whose sum is less than a[i] alone only drags a[i] down, so any best subarray ending later is better off starting at i.
10. **How do you find the pivot index (left sum equals right sum) in O(n)?** Take the total once. Walk left to right keeping `left`; at index i, the right sum is `total − left − a[i]`. Return the first i where they are equal.
11. **Why does a write pointer never overwrite an element it still needs?** `write` is always ≤ `read`, so it only writes into slots that have already been read.
12. **What is the cost of `Collections.rotate(list, k)`?** O(n) time, O(1) extra for random-access lists: it uses either cycles of swaps or the three-reversal trick.
13. **When is a counting array better than a `HashMap`?** When the values fall in a small, known range (like HTTP codes 100 to 599). It is faster (no hashing, no boxing) and uses a fixed amount of memory.
14. **Can you find the maximum circular subarray sum (the run may wrap around)?** Yes: the answer is the larger of the normal Kadane result and `total − (minimum subarray sum)`, except when all numbers are negative, where it is the normal Kadane result.

## 13. Scenario-based questions
> **In one line:** real work situations where array patterns decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A monitoring dashboard repeatedly asks "how many errors between hour X and hour Y today?" and recalculates by looping each time. Improve it.**
   Keep a prefix-sum array of hourly error counts; each query becomes `prefix[Y+1] − prefix[X]`, O(1).
2. **From per-minute profit/loss of a trading feed (or net positive/negative documents processed per minute), find the best continuous window. Which algorithm?**
   Kadane's algorithm, O(n) in one pass, also returning the start and end minutes.
3. **A batch removes "deleted" records from a large array by calling a shift-left method for each deleted item and is too slow. Fix?**
   Single pass with a write pointer (copy non-deleted forward), O(n) instead of O(n²).
4. **A rotating on-call schedule array must shift by k weeks every quarter, and k can be larger than the team size. How do you implement it safely?**
   `k %= n` first (handle n = 0), then the three-reversal rotation, or compute `index = (i + k) % n` on the fly without moving data.
5. **You aggregate HTTP status codes from a WildFly access log of 50 million lines. A teammate stores all codes in a list and sorts to count. Better approach?**
   A counting array `int[600]` (or `HashMap`) incremented in one streaming pass: O(n) time, O(1) memory regardless of log size.
6. **An interviewer asks for "maximum sum of a subarray" and you give the O(n²) solution. They say "can you do better?" What next?**
   Explain Kadane: a negative running sum never helps a future subarray, so reset it; O(n). Dry-run on the sample and mention the all-negative edge case.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that array patterns becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Running Sum of 1d Array (1480) and Range Sum Query - Immutable (303).
2. Find Pivot Index (724).
3. Maximum Subarray (53); then Maximum Product Subarray (152).
4. Move Zeroes (283), Remove Duplicates from Sorted Array (26), Remove Element (27).
5. Rotate Array (189).
6. Best Time to Buy and Sell Stock (121).
7. Missing Number (268), Find All Duplicates in an Array (442).
8. Product of Array Except Self (238).

## 14b. How it works inside (built-ins used in this note)
> **In one line:** three-reversal rotate, Kadane, prefix overflow and XOR, run against brute force and the JDK.
>
> **Picture:** a test track for each pattern.

_Added 2 Dec 2026. Today's patterns use very few library calls, so this section also explains **why** the patterns are fast on real hardware and how the JDK's own array helpers do the same jobs._

### `new long[n + 1]` for prefix sums: free zeros
A new array is zero-filled by the JVM (Day 8, 14b), so `prefix[0] = 0` is already true. That extra slot is what makes the formula `prefix[r + 1] − prefix[l]` work even when `l = 0`, with no special case. O(n) time and space to create.

### Why one straight pass over an array is so fast (cache lines)
**Picture:** the CPU doesn't fetch one egg from the fridge at a time. It grabs a whole **egg tray** (a 64-byte **cache line** = 16 ints or 8 longs) and keeps it on the counter (the CPU cache). Walking an array left to right means the next element is almost always already on the counter. The CPU even notices the pattern and fetches the next tray **before** you ask (hardware prefetching).
- That's why O(n) array patterns (prefix sums, Kadane, write pointer) often run at **close to a billion elements per second**.
- A `LinkedList` or an array of objects scattered across the heap breaks this: every element can be a trip to main memory (around 100 times slower than the cache).
- The JIT also removes the bounds check inside simple `for (int i = 0; i < a.length; i++)` loops (it can prove `i` is always valid) and may use **SIMD** instructions that add 4 to 16 numbers in one go.

### `Math.max(a, b)` inside Kadane's loop
An intrinsic: the JIT turns it into a single "conditional move" CPU instruction, with no `if` and no branch to mispredict. O(1). Writing `if (x > best) best = x;` is just as correct; the JIT often produces the same code.

### `Integer.MAX_VALUE` / `Integer.MIN_VALUE` as starting values
`minPrice = Integer.MAX_VALUE` means "bigger than any real price", so the first real price always replaces it. Two traps:
```java
int big = Integer.MAX_VALUE;     // 2147483647
System.out.println(big + 1);     // -2147483648: wraps around to the most negative int!
int small = Integer.MIN_VALUE;   // -2147483648
System.out.println(-small);      // -2147483648: still negative (no positive twin exists)
```
So never do maths on a sentinel (`best + a[i]` when `best` might still be `MIN_VALUE`). Starting from `a[0]`, as Kadane does here, avoids the problem entirely.

### `Collections.reverse(list)` and `Collections.rotate(list, k)`: the JDK versions of Pattern 4
```java
public static void reverse(List<?> list) {              // simplified: random-access lists
    for (int i = 0, mid = list.size() >> 1, j = list.size() - 1; i < mid; i++, j--)  // i from the front, j from the back, until they meet in the middle
        swap(list, i, j);                               // the same two-pointer swap as our reverse()
}
```
`Collections.rotate(list, distance)` rotates **right** by `distance` (negative = left). It first does `distance %= size` (and adds `size` if negative). Then:
- for an `ArrayList` (or small lists), it uses the **cycle-juggling** method: pick up element 0, drop it where it belongs, pick up the element that was there, and so on around each cycle, touching every element exactly once,
- for a big `LinkedList`, it uses the **three reversals** trick from this note (on sub-list views).
Both are O(n) time and O(1) extra space.

### `System.arraycopy` for rotation with extra space
If you're allowed O(k) extra memory, rotating right by k can be three block copies:
```java
int[] tail = Arrays.copyOfRange(a, n - k, n);      // save the last k elements
System.arraycopy(a, 0, a, k, n - k);               // slide the first n-k elements right by k (overlap is safe)
System.arraycopy(tail, 0, a, 0, k);                // put the saved elements at the front
```
`arraycopy` handles overlapping source and destination correctly (it copies as if through a temporary buffer) and moves whole memory blocks at once. O(n) time, O(k) space, and usually the fastest in practice.

### `boolean[] seen` vs `HashSet<Integer>` for "seen before?"
A `boolean[n + 1]` uses 1 byte per value and an O(1) array jump. A `HashSet<Integer>` with n values uses about 40 to 50 bytes per value (a boxed `Integer`, a map node, a table slot) and has to compute hashes. When values are **small, non-negative integers** (status codes, ages, values 1..n), the array wins by a wide margin. Use the set when values are huge or sparse (like document IDs up to 10¹⁸).

### XOR for the missing number
`x ^ x = 0`, `x ^ 0 = x`, and XOR doesn't care about order. XOR together all indexes 0..n and all values: every number that's present appears twice and cancels out, leaving only the missing one. One pass, O(1) space, and **no overflow possible**, which is why some interviewers prefer it to the sum formula.
```java
static int missingXor(int[] a) {  // XOR version of missingNumber
    int x = a.length;                         // start with n (the one index the loop doesn't cover)
    for (int i = 0; i < a.length; i++) {  // every index once
        x ^= i ^ a[i];                        // fold in each index and each value
    }
    return x;                                 // everything else cancelled out
}
```

### `Arrays.toString` and `Arrays.copyOf` used in the demos
See Day 8, 14b: both O(n).

### Run it yourself: `Day13Inside.java`
The patterns from this note, checked against the JDK and against brute force on 20,000 random arrays: three-reversal rotation versus `Collections.rotate`, and Kadane versus trying every subarray. After that come the classic bugs, shown live: starting Kadane at 0, int overflow in prefix sums, and walking a 2D array the slow way.

**New words:** **brute force** means trying every possibility; it's slow but obviously correct, which makes it a perfect checker. A **cache line** is the 64-byte chunk of memory the CPU fetches at once, so reading neighbours is nearly free. **Overflow** is when a number gets too big for its type and wraps around to a wrong value.
```java
import java.util.*;                                         // Collections, ArrayList, Random

public class Day13Inside {                                  // the Day 13 patterns next to the JDK tools they mirror
    static void reverse(int[] a, int i, int j) {            // two-pointer reverse of a[i..j]
        while (i < j) { int t = a[i]; a[i++] = a[j]; a[j--] = t; } // swap ends, move inward
    }

    static void rotateRight(int[] a, long k) {              // three reversals, O(1) extra memory
        int n = a.length;                                   // length
        if (n == 0) return;                                 // nothing to rotate
        int s = (int) (k % n);                              // k can be huge: only k mod n matters
        reverse(a, 0, n - 1);                               // reverse everything
        reverse(a, 0, s - 1);                               // reverse the first s
        reverse(a, s, n - 1);                               // reverse the rest
    }

    static long kadane(int[] a) {                           // best non-empty subarray sum
        long best = a[0], cur = a[0];                       // start from the FIRST element, not from 0
        for (int i = 1; i < a.length; i++) {                // every later element
            cur = Math.max(a[i], cur + a[i]);               // extend the run, or start fresh here
            best = Math.max(best, cur);                     // remember the best seen
        }
        return best;                                        // works even when every value is negative
    }

    public static void main(String[] args) {  // random checks against the JDK and brute force, then a timing demo
        Random rnd = new Random(13);                        // fixed seed
        int bad = 0;                                        // disagreements with the JDK or brute force
        for (int t = 0; t < 20_000; t++) {                  // random arrays
            int n = 1 + rnd.nextInt(8);                     // length 1..8
            int[] a = new int[n]; List<Integer> list = new ArrayList<>(); // same data twice
            for (int i = 0; i < n; i++) { a[i] = rnd.nextInt(21) - 10; list.add(a[i]); } // -10..10
            long k = rnd.nextLong() & Long.MAX_VALUE;       // a huge non-negative k
            rotateRight(a, k); Collections.rotate(list, (int) (k % n)); // ours vs the JDK
            for (int i = 0; i < n; i++) if (a[i] != list.get(i)) { bad++; break; } // must match
            long brute = Long.MIN_VALUE;                    // brute-force best subarray
            for (int i = 0; i < n; i++) { long s = 0; for (int j = i; j < n; j++) { s += a[j]; brute = Math.max(brute, s); } }  // brute force: every start i, every end j
            if (kadane(a) != brute) bad++;                  // Kadane must agree
        }
        System.out.println("mismatches: " + bad);           // expect 0

        int[] allNeg = {-8, -3, -5};                        // every value negative
        long wrongBest = 0, cur = 0;                        // the classic bug: starting best at 0
        for (int x : allNeg) { cur = Math.max(x, cur + x); wrongBest = Math.max(wrongBest, cur); } // never goes below 0
        System.out.println("start at 0 gives " + wrongBest + ", correct is " + kadane(allNeg)); // 0 vs -3

        int[] big = new int[3];                             // three huge values
        Arrays.fill(big, 2_000_000_000);                    // each close to Integer.MAX_VALUE
        int intSum = 0; long longSum = 0;                   // the same sum in int and in long
        for (int x : big) { intSum += x; longSum += x; }    // int wraps around
        System.out.println("int prefix " + intSum + " vs long prefix " + longSum); // wrapped around (wrong) vs 6000000000

        int n = 10; int[] ids = new int[n - 1];             // IDs 1..10 with one missing
        for (int i = 1, j = 0; i <= n; i++) if (i != 7) ids[j++] = i; // 7 is missing
        int x = 0;                                          // XOR trick: pairs cancel out
        for (int i = 1; i <= n; i++) x ^= i;                // XOR of 1..n
        for (int v : ids) x ^= v;                           // XOR of what we have
        System.out.println("missing by XOR: " + x);         // 7

        int size = 2000; int[][] grid = new int[size][size]; // 4 million ints
        long t0 = System.nanoTime(); long s1 = 0;           // clock
        for (int r = 0; r < size; r++) for (int c = 0; c < size; c++) s1 += grid[r][c]; // row by row: neighbours in memory
        long t1 = System.nanoTime(); long s2 = 0;           // middle
        for (int c = 0; c < size; c++) for (int r = 0; r < size; r++) s2 += grid[r][c]; // column by column: jumps around
        long t2 = System.nanoTime();                        // end
        System.out.println("row-by-row faster than column-by-column: " + ((t1 - t0) < (t2 - t1)) + " (sums " + s1 + " " + s2 + ")");  // row by row follows memory order, so it is usually faster
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
mismatches: 0
start at 0 gives 0, correct is -3
int prefix 1705032704 vs long prefix 6000000000
missing by XOR: 7
row-by-row faster than column-by-column: true (sums 0 0)
```
**What the output teaches:**
- Rotating by a huge `k` works because only `k % n` matters. Take the remainder **before** casting to int (`(int) (k % n)`), otherwise a big `long` is cut down to garbage.
- Kadane starting from `best = 0` answers 0 for `{-8, -3, -5}`, a sum that no **non-empty** subarray has. Start from `a[0]` (or `Long.MIN_VALUE`).
- Three values of 2,000,000,000 add up to 6,000,000,000, but an `int` prefix wraps to 1,705,032,704 without any error. Use `long[]` for prefix sums whenever values times length can pass about 2.1 × 10⁹.
- XOR finds the missing ID with O(1) memory: x ^ x = 0, so every present ID cancels its partner from 1..n.
- Reading a 2D array row by row is faster than column by column. Each row is one block of memory, and going down a column jumps to a different row array every step.

## 14c. Corrections and precision notes
> **In one line:** corrections and exact facts about the array patterns.
>
> **Picture:** a red-pen correction in the margin.

- **Section 3, "Related problems":** "subarray sum equals K (prefix sums + HashMap, **Day 15**)" should say **Day 16** (hashing). Day 15 is the sliding window.
- **Section 4, Kadane with `int`:** with up to 10⁵ values of size 10⁹, the running sum can reach 10¹⁴ and overflow an `int`. Use `long current` and `long best` whenever the constraints are big (the practice set does).
- **Section 6, `rotateRight`:** `k %= n` divides by zero when the array is empty. Add `if (n == 0) return;` first. The "Common mistakes" list mentions it; the demo code doesn't guard it.
- **Section 7, `count = new int[600]`:** fine for HTTP status codes, which are always 100 to 599. For values that could be outside the range, check before indexing, or the program throws `ArrayIndexOutOfBoundsException` on the first bad line.

## 14d. More scenario-based questions
> **In one line:** real work situations where array patterns decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A finance dashboard computes "profit over any date range" with prefix sums stored in an `int[]`. It shows a negative total for a year that was clearly profitable. What happened?**
   The running total passed 2,147,483,647 and wrapped around. Prefix arrays should almost always be `long[]` (or `BigDecimal` for money with decimals).
8. **An interviewer asks: "Your Kadane returns 0 for `[-3, -1, -2]`. Is that right?"**
   It depends on the problem statement. If the subarray must be **non-empty**, the answer is −1 and the code has the "best starts at 0" bug. If an empty subarray is allowed, 0 is right. Clarify this before coding; it's exactly the kind of edge case interviewers plant.
9. **You need range sums over a list of hourly error counts that keeps changing (counts are corrected after the fact). Prefix sums need a full rebuild after every change. What's the trade-off and the better structure?**
   A prefix array gives O(1) queries but O(n) updates. A **Fenwick tree** (Binary Indexed Tree) or **segment tree** gives O(log n) for both. That's a later lesson, but naming it in an interview shows you know where prefix sums stop working.
10. **A batch job deletes "expired" entries from a 10-million-element array by calling `System.arraycopy` to close the gap after each deletion. It's slow when many entries expire. Why, and what's the fix?**
   Each gap-closing copy is O(n), so k deletions cost O(k × n). A single write-pointer pass (Pattern 3) does all deletions in one O(n) pass.

11. **A dashboard shows the busiest 60-minute window of the day from per-minute request counts, and the code adds 60 numbers for every possible start. A teammate asks if it can be faster. What do you say?**
   Build a prefix array once; each window is `prefix[i + 60] − prefix[i]`, O(1). The whole scan becomes O(n) instead of O(60n). (A sliding window, Day 15, gives the same result.)
12. **A data feed sends one array of 10 million temperatures, and you must "remove readings below −50, keep the order, and not use another 10-million array." How?**
   A single write-pointer pass: copy each kept reading to `a[write++]`, then use the first `write` slots. O(n) time, O(1) extra memory, and the order is kept.

**Practice:** solve [day-13-practice-problems.md](day-13-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that print every step of each array pattern.
>
> **Picture:** a slow-motion replay of a cricket shot: you see every movement that was too fast to notice live.

The program prints the inside of each pattern, step by step, on small arrays you can follow with a pencil.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Building a prefix array for `3 0 7 2 9 1 4` | each cell is the cell before plus one new value |
| 2 | Kadane on `-2 1 -3 4 -1 2 1 -5 4` | `current` restarts at 1 and at 4, and `best` stops growing at 6 |
| 3 | Move Zeroes on `0 1 0 3 12` | `write` only moves when a keeper is copied |
| 4 | Rotating `1..7` right by 3 with three reversals | the three in-between arrays |
| 5 | Counting status codes | one pass fills the counts; a second walk reads them in code order |
| 6 | Stock profit on `7 1 5 3 6 4` | the cheapest price so far and the best profit after each day |

```java
import java.util.Arrays;                                       // Arrays.toString for printing

public class Day13Trace {                                      // prints every pattern step by step
    static void reverse(int[] a, int i, int j) { while (i < j) { int t = a[i]; a[i++] = a[j]; a[j--] = t; } } // swap ends, move inwards
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: prefix sums");            // header
        int[] e = {3, 0, 7, 2, 9, 1, 4};                       // errors per hour
        long[] p = new long[e.length + 1];                     // one extra cell for the 0
        for (int i = 0; i < e.length; i++) {                   // each value once
            p[i + 1] = p[i] + e[i];                            // previous total plus this value
            System.out.println("  p[" + (i + 1) + "] = p[" + i + "] + a[" + i + "] = " + p[i] + " + " + e[i] + " = " + p[i + 1]); // the step
        }
        System.out.println("  sum of hours 2..4 = p[5] - p[2] = " + p[5] + " - " + p[2] + " = " + (p[5] - p[2])); // a range
        System.out.println("Trace 2: Kadane");                 // header
        int[] k = {-2, 1, -3, 4, -1, 2, 1, -5, 4};             // the classic array
        int cur = k[0], best = k[0], start = 0, bs = 0, be = 0; // start from the first element
        System.out.println("  i=0 a=-2 current=-2 best=-2");   // the starting state
        for (int i = 1; i < k.length; i++) {                   // the rest
            String what;                                       // restart or extend
            if (k[i] > cur + k[i]) { cur = k[i]; start = i; what = "restart"; } else { cur += k[i]; what = "extend"; } // Kadane's choice
            if (cur > best) { best = cur; bs = start; be = i; } // a new champion
            System.out.println("  i=" + i + " a=" + k[i] + " " + what + " current=" + cur + " best=" + best + " (from " + bs + " to " + be + ")"); // the state
        }
        System.out.println("Trace 3: move zeroes");            // header
        int[] z = {0, 1, 0, 3, 12}; int w = 0;                 // array and write pointer
        for (int r = 0; r < z.length; r++) {                   // read every element
            if (z[r] != 0) { z[w++] = z[r]; System.out.println("  read=" + r + " keep " + z[r] + " -> write now " + w + " " + Arrays.toString(z)); } // copy a keeper forward
            else System.out.println("  read=" + r + " skip 0, write stays " + w); // zeros are skipped
        }
        while (w < z.length) z[w++] = 0;                       // fill the tail with zeros
        System.out.println("  final " + Arrays.toString(z));   // [1, 3, 12, 0, 0]
        System.out.println("Trace 4: rotate right by 3");      // header
        int[] a = {1, 2, 3, 4, 5, 6, 7}; int n = a.length, kk = 3 % n; // k %= n first
        reverse(a, 0, n - 1); System.out.println("  reverse all:     " + Arrays.toString(a)); // step 1
        reverse(a, 0, kk - 1); System.out.println("  reverse first 3: " + Arrays.toString(a)); // step 2
        reverse(a, kk, n - 1); System.out.println("  reverse the rest:" + Arrays.toString(a)); // step 3
        System.out.println("Trace 5: counting");               // header
        int[] codes = {200, 404, 200, 500, 200, 503, 404};     // status codes
        int[] count = new int[600];                            // index = code
        for (int c : codes) count[c]++;                        // one pass
        StringBuilder sb = new StringBuilder();                // collect the non-zero counts
        for (int c = 0; c < 600; c++) if (count[c] > 0) sb.append(" ").append(c).append("x").append(count[c]); // in code order
        System.out.println(" " + sb);                          // codes with their counts
        System.out.println("Trace 6: stock profit");           // header
        int[] price = {7, 1, 5, 3, 6, 4}; int min = Integer.MAX_VALUE, prof = 0; // cheapest so far, best profit so far
        for (int d = 0; d < price.length; d++) {               // each day
            min = Math.min(min, price[d]); prof = Math.max(prof, price[d] - min); // update both
            System.out.println("  day " + d + " price " + price[d] + " min so far " + min + " best profit " + prof); // the state
        }
    }
}
```
```text
Trace 1: prefix sums
  p[1] = p[0] + a[0] = 0 + 3 = 3
  p[2] = p[1] + a[1] = 3 + 0 = 3
  p[3] = p[2] + a[2] = 3 + 7 = 10
  p[4] = p[3] + a[3] = 10 + 2 = 12
  p[5] = p[4] + a[4] = 12 + 9 = 21
  p[6] = p[5] + a[5] = 21 + 1 = 22
  p[7] = p[6] + a[6] = 22 + 4 = 26
  sum of hours 2..4 = p[5] - p[2] = 21 - 3 = 18
Trace 2: Kadane
  i=0 a=-2 current=-2 best=-2
  i=1 a=1 restart current=1 best=1 (from 1 to 1)
  i=2 a=-3 extend current=-2 best=1 (from 1 to 1)
  i=3 a=4 restart current=4 best=4 (from 3 to 3)
  i=4 a=-1 extend current=3 best=4 (from 3 to 3)
  i=5 a=2 extend current=5 best=5 (from 3 to 5)
  i=6 a=1 extend current=6 best=6 (from 3 to 6)
  i=7 a=-5 extend current=1 best=6 (from 3 to 6)
  i=8 a=4 extend current=5 best=6 (from 3 to 6)
Trace 3: move zeroes
  read=0 skip 0, write stays 0
  read=1 keep 1 -> write now 1 [1, 1, 0, 3, 12]
  read=2 skip 0, write stays 1
  read=3 keep 3 -> write now 2 [1, 3, 0, 3, 12]
  read=4 keep 12 -> write now 3 [1, 3, 12, 3, 12]
  final [1, 3, 12, 0, 0]
Trace 4: rotate right by 3
  reverse all:     [7, 6, 5, 4, 3, 2, 1]
  reverse first 3: [5, 6, 7, 4, 3, 2, 1]
  reverse the rest:[5, 6, 7, 1, 2, 3, 4]
Trace 5: counting
  200x3 404x2 500x1 503x1
Trace 6: stock profit
  day 0 price 7 min so far 7 best profit 0
  day 1 price 1 min so far 1 best profit 0
  day 2 price 5 min so far 1 best profit 4
  day 3 price 3 min so far 1 best profit 4
  day 4 price 6 min so far 1 best profit 5
  day 5 price 4 min so far 1 best profit 5
```
**What to notice:**
- Trace 1: the prefix array has one more cell than the input, and cell 0 is always 0.
- Trace 2: whenever `current` would be smaller than the element alone, Kadane starts fresh there. The best run is index 3 to 6, sum 6.
- Trace 3: the keepers 1, 3, 12 keep their order. Old values (3, 12) stay in the tail until the last step overwrites them with zeros.
- Trace 4: reversing everything puts the last k elements at the front (but backwards); the two smaller reversals fix their order.
- Trace 5: the counts come out sorted by code for free, because the index is the code.
- Trace 6: the best profit (5) comes from buying at 1 on day 1 and selling at 6 on day 4.

## 14f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the small helpers behind the demos (toString, copyOf, min, swap, equals, floorMod) as plain Java, with their cost.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

Section 14b explains `Math.max`, the min/max constants, `Collections.reverse` and `rotate`, `System.arraycopy`, `boolean[]` versus `HashSet`, and XOR. These are the other helpers the demos call, written out in plain Java.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Arrays.toString(a)` | `[1, 2, 3]` text for an array (`"null"` for a null array) | a `StringBuilder` loop with `", "` between values | O(n) | O(n) for the text |
| `Arrays.copyOf(a, len)` | a new array of length `len`: copies what fits, pads with zeros | `new int[len]`, then copy `min(len, a.length)` values | O(len) | O(len) |
| `Math.min(a, b)` | the smaller of two numbers | `a <= b ? a : b` | O(1) | O(1) |
| `Collections.swap(list, i, j)` | swaps two positions in a list | `T t = list.get(i); list.set(i, list.get(j)); list.set(j, t);` | O(1) for `ArrayList` | O(1) |
| `Arrays.equals(a, b)` | same length and same values in the same order | length check, then compare slot by slot | O(n) | O(1) |
| `Math.floorMod(k, n)` | a remainder in 0..n−1 even for negative k | `((k % n) + n) % n` | O(1) | O(1) |
| `Arrays.deepToString(grid)` | text for a 2D array, row by row | `Arrays.toString` on each row | O(cells) | O(text) |

The program checks each plain version against the JDK on random arrays, then shows three traps.

```java
import java.util.*;                                            // Arrays, Collections, List, ArrayList, Random

public class Day13Builtins {                                   // plain versions of the helpers used in the Day 13 demos
    static String myToString(int[] a) {                        // Arrays.toString
        if (a == null) return "null";                          // the JDK prints null for a null array
        StringBuilder b = new StringBuilder("[");              // opening bracket
        for (int i = 0; i < a.length; i++) { if (i > 0) b.append(", "); b.append(a[i]); } // values with ", " between
        return b.append(']').toString();                       // closing bracket
    }
    static int[] myCopyOf(int[] a, int len) {                  // Arrays.copyOf
        int[] c = new int[len];                                // new array, all zeros
        for (int i = 0; i < Math.min(len, a.length); i++) c[i] = a[i]; // copy what fits
        return c;                                              // the rest stays 0
    }
    static int myMin(int a, int b) { return a <= b ? a : b; }  // Math.min
    static <T> void mySwap(List<T> l, int i, int j) { T t = l.get(i); l.set(i, l.get(j)); l.set(j, t); } // Collections.swap
    static boolean myEquals(int[] a, int[] b) {                // Arrays.equals
        if (a.length != b.length) return false;                // different lengths: not equal
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false; // first difference
        return true;                                           // all equal
    }
    static int myFloorMod(int k, int n) { return ((k % n) + n) % n; } // Math.floorMod for n > 0
    public static void main(String[] args) {                   // compare each plain version with the JDK
        Random r = new Random(1313);                           // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 20000; t++) {                      // random arrays
            int[] a = new int[r.nextInt(8)];                   // 0..7 values
            for (int i = 0; i < a.length; i++) a[i] = r.nextInt(21) - 10; // -10..10
            if (!Arrays.toString(a).equals(myToString(a))) bad++; // toString
            int len = r.nextInt(10);                           // shorter or longer
            if (!Arrays.equals(Arrays.copyOf(a, len), myCopyOf(a, len))) bad++; // copyOf
            int[] b = a.clone(); if (b.length > 0 && r.nextBoolean()) b[r.nextInt(b.length)]++; // sometimes change one value
            if (Arrays.equals(a, b) != myEquals(a, b)) bad++;  // equals
            int x = r.nextInt(), y = r.nextInt();              // any ints
            if (Math.min(x, y) != myMin(x, y)) bad++;          // min
            int k = r.nextInt(2001) - 1000, n = 1 + r.nextInt(50); // possibly negative k
            if (Math.floorMod(k, n) != myFloorMod(k, n)) bad++; // floorMod
            if (a.length >= 2) {                               // swap needs two slots
                List<Integer> l1 = new ArrayList<>(), l2 = new ArrayList<>(); // two copies
                for (int v : a) { l1.add(v); l2.add(v); }      // fill both
                int i = r.nextInt(a.length), j = r.nextInt(a.length); // two positions
                Collections.swap(l1, i, j); mySwap(l2, i, j);  // JDK vs ours
                if (!l1.equals(l2)) bad++;                     // must match
            }
        }
        if (!myToString(null).equals(Arrays.toString((int[]) null))) bad++; // null array
        System.out.println("mismatches: " + bad);              // expect 0
        int[][] grid = {{1, 2}, {3, 4}};                       // a 2D array
        System.out.println("toString on 2D starts with [[I@: " + Arrays.toString(grid).startsWith("[[I@") + "; deepToString = " + Arrays.deepToString(grid)); // trap 1
        System.out.println("-1 % 7 = " + (-1 % 7) + ", floorMod(-1, 7) = " + Math.floorMod(-1, 7)); // trap 2
        System.out.println("Integer.MIN_VALUE - 1 = " + (Integer.MIN_VALUE - 1)); // trap 3
    }
}
```
```text
mismatches: 0
toString on 2D starts with [[I@: true; deepToString = [[1, 2], [3, 4]]
-1 % 7 = -1, floorMod(-1, 7) = 6
Integer.MIN_VALUE - 1 = 2147483647
```
**What to notice:**
- Zero mismatches. The plain versions match the JDK on thousands of random arrays.
- `Arrays.toString` on a 2D array prints the addresses of the rows (`[[I@...`), so the program only checks that it starts with `[[I@`; use `Arrays.deepToString`.
- `-1 % 7` is −1 in Java. Rotating by a negative k with `%` would index out of bounds; `Math.floorMod(-1, 7)` gives 6.
- `Integer.MIN_VALUE - 1` wraps to `Integer.MAX_VALUE`. That is why Kadane starts from `a[0]` and not from a "very small" sum that later has numbers added to it.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Prefix sum: size n+1, `sum(l..r) = p[r+1] − p[l]`, O(1) query, use `long`.
- Kadane: `cur = max(a[i], cur + a[i]); best = max(best, cur)`; start from `a[0]`.
- Write pointer: filter/compact in place, O(n)/O(1).
- Rotate right by k: `k %= n`, reverse all, reverse first k, reverse rest.
- Small value range → counting array.
- Script: clarify → brute force → pattern → optimize → dry-run → code.

**Next:** Two pointers and sliding window.
