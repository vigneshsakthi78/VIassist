# Day 12: Big-O Notation (Time and Space Complexity)

## 1. Simple explanation
> **In one line:** Big-O describes how the work grows when the input grows, ignoring constant factors.
>
> **Picture:** comparing a bicycle and a plane: for a 1 km trip it hardly matters, but for 1,000 km how the cost grows decides everything.

**Big-O** describes how the work an algorithm does **grows** when the input gets bigger. It doesn't measure seconds (those depend on the computer); it measures the *shape of growth*.

**Child-level picture:** you need to find your friend in a school.
- If you know their seat number, you walk straight there: same effort for 10 or 10,000 students → **O(1)**.
- If you check every student one by one: double the students, double the walking → **O(n)**.
- If every student shakes hands with every other student: 10 students = ~45 handshakes, 1,000 students = ~500,000 → **O(n²)**.
- If the students are sorted by name and you open the register in the middle, then the middle of the correct half, and so on: 1,000 students take only about 10 looks → **O(log n)**.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Algorithm** | A step-by-step method to solve a problem |
| **n** | The size of the input (number of elements, characters, lines...) |
| **Time complexity** | How the number of basic steps grows with n |
| **Space complexity** | How much *extra* memory grows with n (not counting the input itself: "auxiliary space") |
| **Big-O (O)** | Upper bound on growth: "grows no faster than", typically quoted for the worst case |
| **Big-Omega (Ω)** | Lower bound: "grows at least as fast as" |
| **Big-Theta (Θ)** | Tight bound: both upper and lower |
| **Worst / best / average case** | Slowest / fastest / typical input of size n |
| **Amortized** | Average cost per operation over a long sequence, even if some single operations are expensive |
| **Asymptotic** | Behaviour as n becomes very large |
| **Input size (n)** | The thing that grows: the number of elements, characters, nodes and so on. With two inputs, use two letters (example: a grid r × c is O(r · c), not O(n²)) |
| **Amortised** | The average cost per operation over many operations, even though a few single ones are expensive (example: `ArrayList.add` is amortised O(1)) |
| **Recurrence** | A formula for an algorithm's time in terms of the time for smaller inputs (example: merge sort: T(n) = 2T(n/2) + n, which gives O(n log n)) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Logarithm (log₂ n)** | How many times you can halve n before you reach 1 | log₂ 8 = 3 (8 → 4 → 2 → 1) |
| **Exponent** | The small raised number: how many times a number is multiplied by itself | 2⁵ = 2 × 2 × 2 × 2 × 2 = 32 |
| **Factorial (n!)** | 1 × 2 × 3 × … × n, the number of ways to order n things | 4! = 24 |
| **Dominant term** | The part of a formula that grows fastest and wins for big n | in n² + 100n, the n² part |
| **Constant factor** | A fixed multiplier that Big-O ignores | 3n and n are both O(n) |
| **Upper bound** | A value the real cost never goes above (for big n) | linear search is at most n checks |
| **Call tree** | A drawing of which recursive call made which | fib(4) calls fib(3) and fib(2), and so on |
| **Stack frame** | The small block of memory one method call uses for its local variables | 1000 nested calls = 1000 frames |
| **Auxiliary space** | Extra memory beyond the input itself | a copy of the array is O(n) auxiliary |
| **In-place** | Works inside the input using only O(1) extra memory | reversing an array with two pointers |
| **Geometric growth** | Growing by multiplying each time, not adding | capacity 10, 15, 22, 33, … (×1.5) |
| **Cache miss** | The CPU must fetch data from slow main memory because it was not nearby | hopping between `LinkedList` nodes |
| **JIT (just-in-time compiler)** | The part of Java that turns hot code into fast machine code while the program runs | the 10th run of a loop is faster than the 1st |
| **Treeify** | Java 8+ turning a long hash bucket into a small balanced tree | many keys with the same hash: O(log n) instead of O(n) |
| **Sift up / sift down** | Moving one element up or down a heap until parents are smaller than children | `PriorityQueue.offer` sifts up |
| **Circular array** | An array whose end wraps around to the start, like seats at a round table | `ArrayDeque` |

## 3. The common complexities (fastest to slowest)
> **In one line:** from fastest to slowest: O(1), O(log n), O(n), O(n log n), O(n²), O(2ⁿ), O(n!).
>
> **Picture:** speeds of travel: teleporting, a jet, a car, a bicycle, walking, crawling, and standing still.

| Big-O | Name | Example | n = 1,000 → steps (approx.) |
|---|---|---|---|
| O(1) | constant | array access `a[i]`, `HashMap.get` (average) | 1 |
| O(log n) | logarithmic | binary search | 10 |
| O(n) | linear | loop over an array, linear search | 1,000 |
| O(n log n) | linearithmic | `Arrays.sort`, merge sort | 10,000 |
| O(n²) | quadratic | nested loops, bubble sort | 1,000,000 |
| O(n³) | cubic | triple nested loops | 1,000,000,000 |
| O(2ⁿ) | exponential | all subsets, naive Fibonacci recursion | ≈ 10³⁰¹ (never finishes) |
| O(n!) | factorial | all permutations (brute-force travelling salesman) | astronomically large |

Memory trick: **"1, log, n, n-log-n, n-squared, 2-to-the-n, n-factorial"** → "**O**ne **L**ittle **N**inja **N**eeds **S**ome **E**xtra **F**ood".

**Rule of thumb for coding tests** (a typical judge does ~10⁸ simple operations per second):
| n up to | Acceptable complexity |
|---|---|
| 10–12 | O(n!) |
| 20–25 | O(2ⁿ) |
| 500 | O(n³) |
| 5,000–10,000 | O(n²) |
| 10⁶ | O(n log n) |
| 10⁸ | O(n) |
| bigger | O(log n) or O(1) |

## 4. The rules for calculating Big-O
> **In one line:** drop constants, keep the biggest term, add steps that come one after another, and multiply loops that sit inside each other.
>
> **Picture:** estimating a trip: "about 5 hours" matters, and the extra 3 minutes at a traffic light doesn't.

1. **Drop constants:** O(2n) → O(n); O(500) → O(1). (Constants matter in practice, but not for growth.)
2. **Keep only the dominant term:** O(n² + n + 100) → O(n²).
3. **Sequential steps add:** loop A then loop B → O(a + b). If both are n → O(n).
4. **Nested steps multiply:** loop of a inside loop of b → O(a × b).
5. **Different inputs, different letters:** two arrays of sizes m and n → O(m + n) or O(m × n), NOT O(n²).
6. **Halving or doubling each step → log n.**
7. **Recursion:** (number of calls) × (work per call). Space = maximum recursion depth (+ extra structures).

## 5. Examples you must be able to analyze
> **In one line:** count how many times the innermost line runs as a formula in n, then keep the biggest term.
>
> **Picture:** counting how many steps you climb in a building with n floors and m stairs per floor.

```java
public class BigOExamples {  // all the examples live in one class
    static int first(int[] a) { return a[0]; }                 // O(1) time, O(1) space

    static int sum(int[] a) {                                  // O(n) time, O(1) space
        int s = 0;  // running total starts at 0
        for (int x : a) s += x;                                // one pass
        return s;  // the sum of all elements
    }

    static int sumAndMax(int[] a) {                            // O(n) + O(n) = O(n)
        int s = 0, m = Integer.MIN_VALUE;  // total and largest-so-far (start at the smallest int)
        for (int x : a) s += x;                                // first loop
        for (int x : a) m = Math.max(m, x);                    // second loop (not nested)
        return s + m;  // both answers combined so main can print one number
    }

    static int countPairs(int[] a) {                           // O(n^2) time
        int pairs = 0;  // pair counter
        for (int i = 0; i < a.length; i++)  // outer loop: n times
            for (int j = i + 1; j < a.length; j++)             // n-1 + n-2 + ... + 1 = n(n-1)/2
                pairs++;  // one more pair (this line runs n(n-1)/2 times)
        return pairs;  // the number of pairs
    }

    static int commonCount(int[] a, int[] b) {                 // O(a * b): two different inputs
        int c = 0;  // match counter
        for (int x : a) for (int y : b) if (x == y) c++;  // every x meets every y: a.length × b.length checks
        return c;  // how many equal pairs
    }

    static int halvings(int n) {                               // O(log n): n, n/2, n/4, ... 1
        int steps = 0;  // how many halvings so far
        while (n > 1) { n /= 2; steps++; }  // halve until we reach 1: about log2(n) rounds
        return steps;  // log2(n) rounded down
    }

    static int binarySearch(int[] sorted, int target) {        // O(log n) time, O(1) space
        int lo = 0, hi = sorted.length - 1;  // the search window is the whole array
        while (lo <= hi) {  // keep going while the window is not empty
            int mid = lo + (hi - lo) / 2;                      // safe middle (no overflow)
            if (sorted[mid] == target) return mid;  // found it: return its position
            if (sorted[mid] < target) lo = mid + 1;            // discard the left half
            else hi = mid - 1;                                 // discard the right half
        }
        return -1;  // window became empty: not present
    }

    static int nLogN(int n) {                                  // O(n log n): n times a log n loop
        int ops = 0;  // operation counter
        for (int i = 0; i < n; i++)  // outer loop: n times
            for (int j = 1; j < n; j *= 2) ops++;  // inner loop doubles j: about log2(n) times
        return ops;  // n × log2(n) for n a power of 2
    }

    static long fibSlow(int n) {                               // O(2^n) time, O(n) stack space
        if (n <= 1) return n;  // base case: fib(0) = 0, fib(1) = 1
        return fibSlow(n - 1) + fibSlow(n - 2);                // two calls each time -> call tree doubles
    }

    static long fibFast(int n) {                               // O(n) time, O(1) space
        long prev = 0, cur = 1;  // the last two Fibonacci numbers
        if (n == 0) return 0;  // special case: fib(0)
        for (int i = 2; i <= n; i++) { long next = prev + cur; prev = cur; cur = next; }  // slide the pair forward n − 1 times
        return cur;  // fib(n)
    }

    static int[] copy(int[] a) {                               // O(n) time, O(n) EXTRA space
        int[] c = new int[a.length];  // a new array of the same size: O(n) extra space
        for (int i = 0; i < a.length; i++) c[i] = a[i];  // copy element by element
        return c;  // the copy
    }

    public static void main(String[] args) {  // runs every example once
        int[] a = {3, 8, 1, 9, 4};  // a small unsorted array
        int[] sorted = {1, 3, 4, 8, 9};  // the same numbers, sorted (binary search needs this)
        System.out.println(first(a) + " " + sum(a) + " " + sumAndMax(a) + " " + countPairs(a)); // 3 25 34 10
        System.out.println(commonCount(a, sorted) + " " + halvings(1024) + " " + binarySearch(sorted, 8)); // 5 10 3
        System.out.println(nLogN(8));                          // 8 * 3 = 24
        long t1 = System.nanoTime(); long s = fibSlow(32); long t2 = System.nanoTime();  // time the slow version (the numbers vary by machine)
        long f = fibFast(32); long t3 = System.nanoTime();  // time the fast version
        System.out.println(s + " == " + f + "  slow: " + (t2 - t1) / 1_000_000 + " ms, fast: " + (t3 - t2) / 1000 + " us");  // same answer, very different time
        System.out.println(copy(a).length);  // 5: the copy has the same length
    }
}
```

**Rough speed guide** (about 10⁸ simple steps per second in Java; use it to pick an approach from the constraints)

| Largest n | Approaches that fit in about 1 second |
|---|---|
| ≤ 10 to 12 | O(n!), permutations |
| ≤ 20 to 25 | O(2ⁿ), subsets and bitmasks |
| ≤ 500 | O(n³) |
| ≤ 5,000 | O(n²) |
| ≤ 10⁶ | O(n log n) or O(n) |
| ≤ 10⁸ | O(n) with a tight loop |
| ≥ 10⁹ | O(log n), O(√n), or a formula |

## 6. Why log n? (intuition)
> **In one line:** log₂ n is how many times you can halve n before reaching 1, so about 20 halvings for a million.
>
> **Picture:** guessing a number from 1 to 1,000,000 with "higher/lower" hints: about 20 guesses are always enough.

log₂(n) = "how many times can I halve n until I reach 1?"
- log₂(8) = 3 (8 → 4 → 2 → 1)
- log₂(1,024) = 10
- log₂(1,000,000) ≈ 20
- log₂(1,000,000,000) ≈ 30

So binary search over a **billion** sorted IDs needs only about **30 comparisons**. The base of the log doesn't matter in Big-O (log₂ n and log₁₀ n differ only by a constant).

**Dry run: how many halvings until 1? (n = 16)**

| Step | n left | Work done |
|---|---|---|
| 0 | 16 | |
| 1 | 8 | one comparison |
| 2 | 4 | one comparison |
| 3 | 2 | one comparison |
| 4 | 1 | one comparison, done |

That's 4 steps = log₂ 16. For n = 1,000,000 it is about 20 steps, and for 10⁹ about 30.

## 7. Space complexity
> **In one line:** space complexity counts the extra memory an algorithm needs, including the recursion stack.
>
> **Picture:** how many extra bowls you need while cooking, not counting the ingredients themselves.

Counts the **extra** memory an algorithm needs as n grows.
| Code | Extra space |
|---|---|
| A few variables (counters, indexes) | O(1) |
| A new array/list of size n | O(n) |
| A 2D n × n grid | O(n²) |
| Recursion of depth d | O(d) stack frames |
| HashSet holding all n elements | O(n) |
**In-place** algorithm = O(1) extra space (e.g. reversing an array with two pointers).

**Time–space trade-off:** you can often go faster by using more memory. Example: checking duplicates with nested loops is O(n²) time / O(1) space; with a `HashSet` it's O(n) time / O(n) space.

## 8. Best, worst, average and amortized
> **In one line:** best, worst and average describe different inputs; amortised is the average cost per operation over a long run.
>
> **Picture:** a bus pass: one day you pay ₹500 for the month (expensive), but per ride it averages out to a few rupees.

- **Linear search:** best O(1) (first element), worst O(n) (last or absent), average O(n).
- **Quick sort:** average O(n log n), worst O(n²) (bad pivots).
- **HashMap get:** average O(1); worst O(n) with many collisions (Java 8+ turns big buckets into balanced trees → O(log n)).
- **ArrayList.add:** usually O(1); occasionally O(n) when the internal array grows and is copied. Over many adds, the average (amortized) is **O(1)**.
Interviewers mostly want the **worst case**, unless they ask otherwise; for hash maps say "O(1) average".

**Dry run: amortised O(1) for `ArrayList.add`** (a toy list that doubles its capacity when full, starting at capacity 1)

| add # | Capacity before | Copies made | Total copies so far |
|---|---|---|---|
| 1 | 1 | 0 | 0 |
| 2 | 1 → 2 | 1 | 1 |
| 3 | 2 → 4 | 2 | 3 |
| 5 | 4 → 8 | 4 | 7 |
| 9 | 8 → 16 | 8 | 15 |

After n adds, the total copies are below 2n, so the average cost is a constant. (The real `ArrayList` grows by 1.5×; the argument is the same.)

## 9. Complexity of Java operations (cheat sheet)
> **In one line:** the cost of the common `ArrayList`, `HashMap`, `TreeMap` and `String` operations, to memorise.
>
> **Picture:** a menu with prices: you check it before ordering.

| Structure | Access | Search | Insert | Delete |
|---|---|---|---|---|
| Array | O(1) | O(n) / O(log n) sorted | O(n) | O(n) |
| `ArrayList` | O(1) | O(n) | O(1) amortized at end, O(n) middle | O(n) (O(1) at end) |
| `LinkedList` | O(n) | O(n) | O(1) at ends / at iterator | O(1) at ends / at iterator |
| `HashMap` / `HashSet` | — | O(1) avg | O(1) avg | O(1) avg |
| `TreeMap` / `TreeSet` | — | O(log n) | O(log n) | O(log n) |
| `PriorityQueue` (heap) | O(1) peek | O(n) | O(log n) | O(log n) poll |
| `ArrayDeque` (stack/queue) | O(1) ends | O(n) | O(1) ends | O(1) ends |
| `String.charAt` / `length` | O(1) | `indexOf` O(n·m) worst | — | — |
| `Arrays.sort` / `Collections.sort` | O(n log n) | | | |

## 10. Hidden costs in Java code (interview traps)
> **In one line:** innocent-looking calls like `list.contains`, `remove(0)` and `s + x` in a loop are O(n) each.
>
> **Picture:** a "free" phone that comes with an expensive contract.

```java
import java.util.ArrayList;  // the list type we test
import java.util.List;  // the interface type

public class HiddenCosts {  // small demo of hidden O(n) calls
    public static void main(String[] args) {  // program starts here
        List<Integer> list = new ArrayList<>();  // an empty array-backed list
        for (int i = 0; i < 5; i++) list.add(i);  // fill with 0..4
        for (int i = 0; i < list.size(); i++) {      // size() is O(1): fine
            if (list.contains(i * 2)) { }             // contains is O(n) -> whole loop O(n^2)!
        }
        String s = "";  // start with an empty string
        for (int i = 0; i < 5; i++) s += i;           // each += copies the string -> O(n^2) total
        while (!list.isEmpty()) list.remove(0);       // remove(0) shifts every element: O(n) each -> O(n^2)
        System.out.println(s + " " + list.size());    // 01234 0
    }
}
```
Watch for: `contains`/`indexOf`/`remove(Object)` on lists inside loops, `+=` on Strings in loops, `substring` in loops (copies), `list.remove(0)` repeatedly (use `ArrayDeque`), sorting inside a loop.

## 11. How to answer complexity questions in an interview
> **In one line:** say the time, the space, which input size it means, and why, in one or two sentences.
>
> **Picture:** giving directions: the distance, the time, and the route, briefly.

1. Define n (and m if there are two inputs).
2. Walk through the code: loops (multiply when nested), recursion (calls × work), library calls (know their cost).
3. State time **and** space: "O(n log n) time because of the sort, O(n) extra space for the map."
4. Mention best/average/worst if they differ.
5. Then suggest whether it can be improved and the trade-off.

## 12. Common mistakes
> **In one line:** the bugs people really make with Big-O, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Saying O(n²) for two loops that run one after another (it's O(n)).
- Saying O(n²) when the inputs are different sizes (it's O(m × n)).
- Forgetting the cost of library calls (`contains`, `sort`, `substring`).
- Forgetting recursion stack space.
- Calling a loop that halves "O(n/2)" (it's O(log n)), or a loop to n/2 "O(log n)" (it's O(n)).
- Thinking Big-O tells you real speed for small n (an O(n²) on 10 elements can beat O(n log n) with heavy constants).

### Every-corner checklist (run through it before you say "done")
- **Two inputs need two letters:** looping over n users and m orders separately is O(n + m), and nested over them it's O(n · m). Writing O(n²) for those is wrong.
- **Recursion uses space:** recursion depth d costs O(d) stack space even when you allocate nothing. A balanced recursion is O(log n) deep, and a chain-shaped one is O(n) deep (and can overflow).
- **Output size counts:** a method that returns all n² pairs can't be faster than O(n²). Generating all subsets is at least O(2ⁿ · n).
- **String costs:** `s1.equals(s2)`, `substring`, `s + x`, `toCharArray` and `hashCode` (the first time) are O(length), not O(1). A loop of `s = s + c` is O(n²).
- **Hash maps:** O(1) on average. Many collisions make a bucket a tree (Java 8+), so O(log n) at worst. A bad `hashCode` that returns a constant makes everything slow.
- **Sorting is O(n log n),** so "sort, then scan" can't beat that. Sorting strings costs O(n log n × length).
- **Log bases and constants don't matter in Big-O,** but in real life 10 × n can lose to n log n for small n. Measure when the constants are big.
- **Amortised ≠ every call:** one `ArrayList.add` can cost O(n) (a resize). In a latency-sensitive loop, pre-size it: `new ArrayList<>(n)`.
- **"O(1)" for a fixed alphabet:** a `count[26]` array is O(1) space only because the alphabet is fixed. With general Unicode it's O(k) for k distinct characters.

- **A loop that grows by a constant is O(n), one that multiplies is O(log n):** `for (i = 0; i < n; i += 2)` runs n/2 times (O(n)), but `for (i = 1; i < n; i *= 2)` runs about log₂ n times.
- **The inner loop's bound matters:** `for i` then `for j < i` is n(n−1)/2 (O(n²)), but `for i` then `for j < 10` is 10n (O(n)).
- **`(lo + hi) / 2` can overflow for huge ints:** two values near 2 × 10⁹ add past `Integer.MAX_VALUE` and turn negative. Use `lo + (hi - lo) / 2`.
- **`Math.log(x) / Math.log(2)` is a `double`:** it can come out as 2.9999… instead of 3, and `(int)` then gives 2. For whole powers of two, count halvings or use `31 - Integer.numberOfLeadingZeros(n)`.
- **Timing a single run proves nothing:** the first call includes JIT warm-up. Repeat many times, ignore the first runs, and keep the result in use so the work is not removed.
- **n = 0 and n = 1 are cheap for everything:** Big-O is about large n, so test a slow-looking solution with the largest allowed n before you trust it.

## 13. Interview questions with answers
> **In one line:** short questions an interviewer asks about Big-O, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is Big-O?** An upper bound on how an algorithm's running time or memory grows with input size, ignoring constants and lower-order terms.
2. **O(1) vs O(n) vs O(log n)?** Constant regardless of n; grows proportionally to n; grows with the number of halvings of n.
3. **Big-O vs Big-Θ vs Big-Ω?** Upper bound, tight bound, lower bound.
4. **Complexity of binary search and why?** O(log n): each step halves the search space. Requires sorted data.
5. **Complexity of two nested loops where the inner runs from i to n?** n(n+1)/2 → O(n²).
6. **What is amortized complexity? Example?** Average cost per operation over a sequence: `ArrayList.add` is amortized O(1) even though resizing is O(n).
7. **Time and space of recursive Fibonacci?** O(2ⁿ) time (roughly φⁿ ≈ 1.618ⁿ, tight), O(n) space (stack depth). With memoization/loop: O(n) time.
8. **Space complexity of merge sort vs quick sort?** Merge sort O(n) extra; quick sort O(log n) average stack.
9. **Why drop constants?** Big-O describes growth for large n; constants depend on hardware and implementation.
10. **Is O(log n) with base 2 different from base 10?** No, they differ by a constant factor.
11. **Worst case of HashMap lookup?** O(n) with all keys colliding before Java 8; O(log n) since Java 8 when a bucket is treeified (requires keys to be comparable for best results).
12. **What does "in-place" mean?** Uses O(1) extra memory beyond the input.

13. **A loop runs `for (int i = n; i > 0; i /= 3)`. What is its cost?** O(log n): n is divided by 3 each time, so it takes about log₃ n rounds, and the log base is just a constant factor.
14. **Your code sorts once (O(n log n)) and then does n binary searches (O(n log n)). Total?** O(n log n + n log n) = O(n log n). Two steps one after another add, and a constant 2 is dropped.
15. **What is the space cost of recursive binary search versus the loop version?** Recursive: O(log n) for the call stack. Loop: O(1). The time is O(log n) for both.
16. **Is O(n) always faster than O(n log n) in real life?** No. For small n, an O(n log n) method with tiny constants (like `Arrays.sort` on 50 elements) can beat an O(n) method with heavy constants (like building a `HashMap`). Big-O predicts growth, not exact speed.

## 14. Scenario-based questions
> **In one line:** real work situations where Big-O decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A MACK-DMS dedup job compares every new document hash with every stored hash using a list. It took 2 minutes for 10k documents and 3+ hours at 300k. Explain and fix.**
   Nested comparison is O(n²): 30× more data → ~900× more time. Use a `HashSet<String>` of hashes: O(n) total, average O(1) per check.
2. **You're analyzing a 10 GB WildFly `server.log` to count errors per logger. A teammate loads all lines into a list, sorts them, then counts. Critique.**
   Sorting is O(n log n) time and storing all lines is O(n) memory (may OOM). Streaming once with a `HashMap<logger, count>` is O(n) time and O(k) memory (k = distinct loggers).
3. **An API endpoint is fast in testing (100 rows) but times out in production (1 million rows). What do you look for?**
   Hidden O(n²) patterns: `list.contains` in a loop, nested loops over results, N+1 database queries, String `+=` in loops. Measure with a profiler, fix with hashing, indexing, batching.
4. **The interviewer gives an O(n²) solution for "find two numbers that sum to target" and asks you to improve it. What do you say?**
   Use a `HashSet` of seen numbers: for each x, check whether `target - x` was seen. O(n) time, O(n) space. Or sort + two pointers: O(n log n) time, O(1) extra space (Day 14).
5. **You must look up user permissions 50,000 times per second among 2 million users. Which structure and complexity?**
   `HashMap<userId, Permissions>`: O(1) average per lookup. A sorted array + binary search (O(log n) ≈ 21 steps) also works and uses less memory.
6. **A recursive directory scanner crashes with `StackOverflowError` on a deep folder tree. Complexity view?**
   Recursion uses O(depth) stack space. Convert to an iterative traversal with an explicit `ArrayDeque` (heap memory instead of stack).

## 15. Practice tasks
> **In one line:** problems to solve on your own so that Big-O becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

Give the time and space complexity of each, then check with the rules:
1. A loop from 1 to n that inside loops from 1 to 100.
2. A loop where `i` goes 1, 3, 9, 27, ... up to n.
3. `for (i = n; i > 0; i /= 2) for (j = 0; j < i; j++)` (hint: n + n/2 + n/4 + ... = 2n → O(n)).
4. Recursively printing all subsets of an array of n elements.
5. Sorting an array, then running binary search k times.
6. Write both an O(n²) and an O(n) solution for "does this array contain a duplicate?" and time them with n = 100,000.

## 15b. How it works inside (built-ins used in this note)
> **In one line:** a home-made deque and heap, checked against the JDK, and timings that show the hidden O(n) costs.
>
> **Picture:** a stopwatch held next to each operation.

_Added 2 Dec 2026. The cheat sheet in section 9 tells you **what** each operation costs. This section shows **why**, with simplified versions of the real JDK code._

### `ArrayList.get(i)`, `add(x)`, `size()`
```java
public E get(int i) {  // read slot i
    Objects.checkIndex(i, size);        // IndexOutOfBoundsException if i < 0 or i >= size
    return (E) elementData[i];          // one array read: O(1)
}
public boolean add(E e) {  // append at the end
    if (size == elementData.length) elementData = grow(); // full: copy into a 1.5× bigger array, O(n) rarely
    elementData[size++] = e;            // write at the end: O(1)
    return true;  // add always reports success
}
public int size() { return size; }      // just a field: O(1)
```
**Why "amortized O(1)":** growing from 10 to n copies about 10 + 15 + 22 + ... ≈ 3n elements in total over n adds (geometric growth). Spread over n adds, that's a constant amount of copying per add.

### `ArrayList.contains(x)` / `indexOf(x)`: the hidden O(n)
```java
public int indexOf(Object o) {  // first position of o, or -1
    for (int i = 0; i < size; i++) {        // walk from the front
        if (o.equals(elementData[i])) return i; // calls equals on each element (null handled separately)
    }
    return -1;                              // checked everyone: not here
}
public boolean contains(Object o) { return indexOf(o) >= 0; }  // contains is just indexOf in disguise: O(n)
```
A list has **no idea** where a value might be, so it checks everyone. Calling it inside a loop over n items is O(n²). `remove(Object o)` = `indexOf` (O(n)) + a shift (O(n)).

### `ArrayList.remove(0)`: shifting everyone left
```java
public E remove(int index) {  // remove the element at index and close the gap
    E old = (E) elementData[index];                     // remember the removed element
    int moved = size - index - 1;                       // how many come after it
    System.arraycopy(elementData, index + 1,            // slide them all one place left
                     elementData, index, moved);  // (continued) destination and how many to move
    elementData[--size] = null;                         // clear the last slot so the GC can free it
    return old;  // hand back the removed element
}
```
Removing at the front moves **n − 1** elements: O(n). Doing it n times (`while (!list.isEmpty()) list.remove(0)`) is O(n²). Removing at the end moves nothing: O(1). For a queue, use `ArrayDeque.pollFirst()` (O(1)).

### `LinkedList.get(i)`: walking the chain
```java
Node<E> node(int index) {  // find the node at a position
    if (index < (size >> 1)) {              // in the first half? start from the head
        Node<E> x = first;  // start at the head
        for (int i = 0; i < index; i++) x = x.next;   // hop, hop, hop...
        return x;  // found after index hops
    } else {                                // in the second half? start from the tail
        Node<E> x = last;  // start at the tail
        for (int i = size - 1; i > index; i--) x = x.prev;  // hop backwards from the end
        return x;  // found after size−1−index hops
    }
}
```
Each node is a separate object (about 24 bytes plus the element) scattered around the heap, so hops are slow **cache misses**. `get(i)` is O(n) (at most n/2 hops). Adding/removing at the ends is O(1) (just relink `first`/`last`). In practice `ArrayList` or `ArrayDeque` beat `LinkedList` for almost everything.

### `ArrayDeque`: a circular array
**Picture:** seats around a round table. `head` points at the first person and `tail` at the next free seat. Adding at the back fills the seat at `tail` and moves it one step clockwise; adding at the front moves `head` one step anticlockwise. When they meet, the table is full and gets replaced by a bigger one.
```java
void addLast(E e) {  // add at the back
    elements[tail] = e;                          // sit at the free seat
    tail = inc(tail, elements.length);           // move tail forward, wrapping to 0 at the end
    if (head == tail) grow();                    // table full: double it (1.5× once big) and copy
}
E pollFirst() {  // remove from the front
    E e = elements[head];                        // the person at the front
    elements[head] = null;                       // free the seat
    head = inc(head, elements.length);           // the next person is now at the front
    return e;  // hand back the front element
}
```
Both ends are **O(1)** (amortized for growth). No node objects, so it's faster and lighter than `LinkedList`. It doesn't allow `null` elements. Use it for stacks (`push`/`pop`) and queues (`offer`/`poll`).

### `PriorityQueue`: a binary heap in an array
**Picture:** a family tree where every parent is smaller than (or equal to) its children, stored row by row in an array. The children of slot `i` are at `2i + 1` and `2i + 2`; the parent of `i` is at `(i - 1) / 2`.
```java
void offer(E x) {                                // add
    int k = size++;                              // start at the first free slot (bottom of the tree)
    while (k > 0) {                              // "sift up"
        int parent = (k - 1) >>> 1;              // parent's slot
        if (cmp(x, queue[parent]) >= 0) break;   // parent is smaller: x has found its place
        queue[k] = queue[parent];                // otherwise pull the parent down...
        k = parent;                              // ...and keep climbing
    }
    queue[k] = x;                                // drop x into its final place
}
E poll() {                                       // remove the smallest
    E min = queue[0];                            // the root is always the smallest
    E last = queue[--size];                      // take the bottom-right element...
    siftDown(0, last);                           // ...put it at the root and push it down past smaller children
    return min;  // the smallest element
}
```
- `peek()` = `queue[0]`: **O(1)**. `offer`/`poll`: the tree is log₂(n) levels tall, so **O(log n)**.
- `contains(x)` and `remove(x)`: there's no order between siblings, so it scans the array: **O(n)**.
- Iterating a `PriorityQueue` (or printing it) is **not** in sorted order. Only repeated `poll()` gives sorted order (that's heap sort: O(n log n)).

### `TreeMap` / `TreeSet`: a red-black tree
A **binary search tree** (left child smaller, right child bigger) that repaints nodes red/black and rotates them after inserts and deletes, so the tree's height always stays below 2·log₂(n + 1). Every `get`, `put`, `remove`, `firstKey`, `floorKey`, `ceilingKey` walks one path from the root: **O(log n)**. Iteration is in sorted order. Keys must be `Comparable` (or you pass a `Comparator`).

### `HashMap.get` and `put`: why "O(1) average"
`hash(key)` → bucket index → check the few entries in that bucket with `equals`. With a good `hashCode` and the table kept less than 75% full, each bucket holds about one entry, so it's O(1) on average. If many keys collide, one bucket gets long: O(n) as a list, or O(log n) once Java 8+ turns it into a tree. Full internals: Day 16.

### `Collections.sort` / `List.sort`
Copies the list into an array, runs TimSort (Day 8, 14b): O(n log n), O(n) temporary space, stable. Sorting **inside** a loop of n rounds is therefore O(n² log n).

### `System.nanoTime()` vs `System.currentTimeMillis()` for timing
- `currentTimeMillis()` is the wall clock. It can **jump** (NTP adjustments, daylight-saving changes, someone changing the server time), so the difference between two readings can even be negative.
- `nanoTime()` is a **monotonic** clock meant only for measuring durations. It never goes backwards. Use it for timing; use `currentTimeMillis()` / `Instant.now()` for timestamps.
- Both are O(1) (a fast OS call, often without entering the kernel).

### Why your timing numbers lie (JIT warm-up)
The first calls to a method run in the **interpreter** (slow). After a method is called enough times (thousands), the JIT compiles it to optimised machine code. So the first measurement in the section 5 demo includes interpreting and compiling. The JIT can also delete code whose result is never used ("dead code elimination"), making something look free. For serious measurements use **JMH** (the Java Microbenchmark Harness), which warms up, repeats, and prevents dead-code tricks.

### Run it yourself: `Day12Inside.java`
Two collections built from scratch, a circular-array deque (the `ArrayDeque` idea) and an array-based min-heap (the `PriorityQueue` idea). Both are checked against the JDK on 200,000 random operations. After that come three timing tests that expose hidden O(n) costs.

**New words:** a **circular array** treats the end of the array as joined to the start, like seats around a round table, so removing from the front just moves a `head` marker. A **heap** is a tree kept in an array where every parent is ≤ its children, so the smallest item is always at index 0. **Amortized O(1)** means "O(1) on average over many calls", even if an occasional call (a resize) costs more.
```java
import java.util.*;                                         // ArrayList, ArrayDeque, PriorityQueue, HashSet, LinkedList

public class Day12Inside {                                  // simple versions of two collections, plus the hidden costs
    static class MyDeque {                                  // ArrayDeque idea: a circular array
        int[] a = new int[2];                               // storage (tiny on purpose, so it grows)
        int head = 0, size = 0;                             // index of the first element, how many there are
        void grow() {                                       // double the array, unrolling the circle
            int[] b = new int[a.length * 2];                // twice as big
            for (int i = 0; i < size; i++) b[i] = a[(head + i) % a.length]; // copy in logical order
            a = b; head = 0;                                // the first element now sits at index 0
        }
        void addLast(int x) { if (size == a.length) grow(); a[(head + size) % a.length] = x; size++; } // O(1) amortized
        void addFirst(int x) { if (size == a.length) grow(); head = (head - 1 + a.length) % a.length; a[head] = x; size++; } // step back, wrapping
        int pollFirst() { int x = a[head]; head = (head + 1) % a.length; size--; return x; } // O(1): no shifting
        int pollLast() { size--; return a[(head + size) % a.length]; } // O(1)
    }

    static class MyHeap {                                   // PriorityQueue idea: a binary min-heap in an array
        int[] h = new int[16]; int n = 0;                   // the tree stored level by level; children of i are 2i+1, 2i+2
        void add(int x) {                                   // put at the bottom, then bubble up
            if (n == h.length) h = Arrays.copyOf(h, n * 2); // grow when full
            int i = n++; h[i] = x;                          // new leaf
            while (i > 0 && h[(i - 1) / 2] > h[i]) {        // parent bigger? swap upward
                int p = (i - 1) / 2; int t = h[p]; h[p] = h[i]; h[i] = t; i = p; // one level up
            }
        }
        int poll() {                                        // take the root, move the last leaf up, sift down
            int top = h[0]; h[0] = h[--n]; int i = 0;       // root out, last leaf in
            while (true) {                                  // sift down
                int l = 2 * i + 1, r = l + 1, m = i;        // children and the smallest so far
                if (l < n && h[l] < h[m]) m = l;            // left child smaller?
                if (r < n && h[r] < h[m]) m = r;            // right child smaller?
                if (m == i) return top;                     // heap order restored
                int t = h[m]; h[m] = h[i]; h[i] = t; i = m; // swap down one level
            }
        }
    }

    public static void main(String[] args) {  // runs the agreement test, then the timing tests
        Random rnd = new Random(12);                        // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        MyDeque d = new MyDeque(); ArrayDeque<Integer> jd = new ArrayDeque<>(); // ours and the JDK's
        MyHeap hp = new MyHeap(); PriorityQueue<Integer> pq = new PriorityQueue<>(); // ours and the JDK's
        for (int t = 0; t < 200_000; t++) {                 // random operations
            int op = rnd.nextInt(4), x = rnd.nextInt(1000); // which operation, which value
            if (op == 0) { d.addLast(x); jd.addLast(x); }   // add at the back
            else if (op == 1) { d.addFirst(x); jd.addFirst(x); } // add at the front
            else if (op == 2 && d.size > 0) { if (d.pollFirst() != jd.pollFirst()) bad++; } // remove front
            else if (op == 3 && d.size > 0) { if (d.pollLast() != jd.pollLast()) bad++; }   // remove back
            if (rnd.nextBoolean()) { hp.add(x); pq.add(x); } // heap: add...
            else if (hp.n > 0 && hp.poll() != pq.poll()) bad++; // ...or take the smallest
        }
        System.out.println("mismatches: " + bad);           // expect 0

        int n = 20_000;                                     // size for the hidden-cost tests
        List<Integer> list = new ArrayList<>(); Set<Integer> set = new HashSet<>(); // same numbers in both
        for (int i = 0; i < n; i++) { list.add(i); set.add(i); } // fill them
        long t0 = System.nanoTime(); int hits = 0;          // clock
        for (int i = 0; i < n; i++) if (list.contains(n - 1 - i)) hits++; // contains on a list: O(n) each
        long t1 = System.nanoTime();                        // middle
        for (int i = 0; i < n; i++) if (set.contains(n - 1 - i)) hits++;  // contains on a set: O(1) average
        long t2 = System.nanoTime();                        // end
        System.out.println("list.contains loop slower than set.contains loop: " + ((t1 - t0) > (t2 - t1)) + " (hits " + hits + ")");  // true on a normal machine: O(n²) versus O(n)

        List<Integer> arr = new ArrayList<>(list); ArrayDeque<Integer> dq = new ArrayDeque<>(list); // queues of n items
        long t3 = System.nanoTime();                        // clock
        while (!arr.isEmpty()) arr.remove(0);               // shifts everyone left every time: O(n^2) total
        long t4 = System.nanoTime();                        // middle
        while (!dq.isEmpty()) dq.pollFirst();               // just moves head: O(n) total
        long t5 = System.nanoTime();                        // end
        System.out.println("ArrayList.remove(0) slower than ArrayDeque.pollFirst: " + ((t4 - t3) > (t5 - t4)));  // true on a normal machine: O(n²) versus O(n)

        LinkedList<Integer> linked = new LinkedList<>(list); // a chain of nodes
        long t6 = System.nanoTime(); long sum = 0;          // clock
        for (int i = 0; i < 5_000; i++) sum += linked.get(i); // each get walks from an end: O(n)
        long t7 = System.nanoTime();                        // middle
        for (int i = 0; i < 5_000; i++) sum += list.get(i); // array index: O(1)
        long t8 = System.nanoTime();                        // end
        System.out.println("LinkedList.get(i) loop slower than ArrayList.get(i) loop: " + ((t7 - t6) > (t8 - t7)) + " (sum " + sum + ")");  // true on a normal machine: O(n) per get versus O(1)
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
mismatches: 0
list.contains loop slower than set.contains loop: true (hits 40000)
ArrayList.remove(0) slower than ArrayDeque.pollFirst: true
LinkedList.get(i) loop slower than ArrayList.get(i) loop: true (sum 24995000)
```
**What the output teaches:**
- The deque never shifts elements: `pollFirst` just moves `head` forward (wrapping with `%`), and `grow` unrolls the circle into a bigger array. That's why `ArrayDeque.pollFirst` is O(1) while `ArrayList.remove(0)` is O(n).
- The heap keeps only one rule: parent ≤ children. `add` bubbles a new leaf **up**, and `poll` moves the last leaf to the root and sifts it **down**. Each is O(log n), because the tree's height is log₂ n.
- `list.contains` inside a loop is a hidden O(n²); a `HashSet` makes it O(n) on average.
- `LinkedList.get(i)` walks node by node from the nearer end, so an index loop over a LinkedList is O(n²). Use an iterator (for-each), or use an ArrayList.
- The timing lines print only true/false: absolute numbers change between runs and machines, and the first runs are slower while the JIT compiler warms up.

## 15c. Corrections and precision notes
> **In one line:** corrections and exact facts about complexity.
>
> **Picture:** a red-pen correction in the margin.

- **Section 9 table, `LinkedList` insert/delete "O(1) at iterator":** true only if you **already hold** an iterator at that position. `list.add(i, x)` or `list.remove(i)` by index first walks to position i, so they're **O(n)**.
- **Section 9 table, `PriorityQueue` delete:** `poll()` (remove the smallest) is O(log n), but `remove(Object)` is **O(n)** because it must search first.
- **Section 8, `ArrayList.add`:** `ArrayList` grows by **1.5×**, not 2×. Any constant factor above 1 gives amortized O(1); growing by a fixed **amount** (say +10 each time) would make n adds cost O(n²).
- **Section 3, rule of thumb "10⁸ simple operations per second":** a fair guide for C++ judges. Java is usually a bit slower in contests because of JIT warm-up and slow I/O with `Scanner`; with `BufferedReader` and `StringBuilder` output it's close.
- **Section 13, answer 7:** `fibSlow` makes exactly 2·F(n+1) − 1 calls. That grows like 1.618ⁿ, so O(2ⁿ) is a correct but loose upper bound; Θ(φⁿ) is the tight answer.

## 15d. More scenario-based questions
> **In one line:** real work situations where Big-O decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A job processes a work queue with `while (!queue.isEmpty()) { Task t = queue.remove(0); ... }` where `queue` is an `ArrayList` of 500,000 tasks. It takes 40 minutes. A teammate swaps it to `LinkedList` and it takes 2 seconds. Explain both numbers, and is `LinkedList` the best fix?**
   `ArrayList.remove(0)` shifts every remaining element, so the whole loop is O(n²) ≈ 125 billion moves. `LinkedList.removeFirst` is O(1), so the loop becomes O(n). `ArrayDeque.pollFirst()` is also O(1) and uses less memory with better cache behaviour, so it's the best fix.
8. **A "top 10 slowest requests" feature sorts all 50 million requests of the day by duration every minute. How would you make it cheaper?**
   Keep a `PriorityQueue` (min-heap) of size 10: for each request, `offer` it and `poll` the smallest when the size passes 10. That's O(n log 10) ≈ O(n) time and O(10) memory, instead of O(n log n) time and O(n) memory.
9. **A benchmark claims a new parsing method is "1000× faster", measured by timing one call each with `System.currentTimeMillis()`. What's wrong with the measurement?**
   One call is dominated by JIT warm-up and timer resolution (`currentTimeMillis` can have 1 to 15 ms granularity), and the wall clock can jump. Use `nanoTime`, many iterations after a warm-up, and ideally JMH, and make sure the result is actually used so the JIT can't delete the work.
10. **A leaderboard keeps scores in a `TreeMap<Integer, String>` and needs "who is just above score X?" many times per second. Which operation and what cost?**
   `higherEntry(X)` (or `ceilingEntry` for ≥ X): one root-to-leaf walk in the red-black tree, O(log n). A `HashMap` can't answer "next bigger key" at all without scanning everything.

**Practice:** solve [day-12-practice-problems.md](day-12-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that count the real steps behind each Big-O class.
>
> **Picture:** counting your actual footsteps on a walk instead of guessing from the map.

The program counts the real steps of the examples from section 5, so you can see each Big-O class with actual numbers instead of trusting a formula.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Counting pairs for n = 1, 2, 4, 8, 16 | the count is exactly n(n−1)/2, and doubling n roughly multiplies it by 4 |
| 2 | Binary search for 23 (present) and 24 (absent) in 16 sorted numbers | the window lo..hi halves each step; 23 is hit on the first look (it sits in the middle), 24 needs 4 looks |
| 3 | Halving 100 down to 1 | 6 steps, which is log₂ 100 = 6.64 rounded down |
| 4 | Calls made by `fibSlow(n)` | the count is 2·F(n+1) − 1 and grows about 1.6× per extra n |
| 5 | Copies made by a growing array | total copies stay under 2n (doubling) and under 3n (×1.5 growth) |
| 6 | Deepest recursion of a recursive sum | n + 1 frames deep (n down to 0), so recursion uses O(n) stack space even with no arrays |

```java
public class Day12Trace {                                      // counts real steps for each Big-O example
    static long calls = 0;                                     // how many times fibSlow was entered
    static long fibSlow(int n) {                               // the slow recursive Fibonacci
        calls++;                                               // count this call
        return n <= 1 ? n : fibSlow(n - 1) + fibSlow(n - 2);   // two calls per level
    }
    static int maxDepth = 0;                                   // deepest recursion seen
    static long sumRec(int n, int depth) {                     // 1 + 2 + ... + n, recursively
        maxDepth = Math.max(maxDepth, depth);                  // remember the deepest level
        return n == 0 ? 0 : n + sumRec(n - 1, depth + 1);      // one call per number
    }
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: pairs");                  // header
        for (int n = 1; n <= 16; n *= 2) {                     // n = 1, 2, 4, 8, 16
            long c = 0;                                        // inner-line counter
            for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) c++; // the countPairs loops
            System.out.println("  n=" + n + " pairs=" + c + " formula n(n-1)/2=" + (long) n * (n - 1) / 2); // the same number
        }
        System.out.println("Trace 2: binary search");          // header
        int[] a = new int[16];                                 // 16 sorted numbers
        for (int i = 0; i < 16; i++) a[i] = 3 * i + 2;         // 2, 5, 8, ..., 47
        for (int target : new int[]{23, 24}) {                 // one present, one absent
            int lo = 0, hi = a.length - 1, looks = 0, found = -1; // the whole window
            while (lo <= hi) {                                 // window not empty
                int mid = lo + (hi - lo) / 2; looks++;         // safe middle, one more look
                System.out.println("  target " + target + ": lo=" + lo + " hi=" + hi + " mid=" + mid + " a[mid]=" + a[mid]); // the window now
                if (a[mid] == target) { found = mid; break; }  // found
                if (a[mid] < target) lo = mid + 1; else hi = mid - 1; // keep the half that can hold it
            }
            System.out.println("  -> index " + found + " after " + looks + " looks"); // result
        }
        System.out.println("Trace 3: halving");                // header
        int n = 100, steps = 0; StringBuilder path = new StringBuilder("100"); // start at 100
        while (n > 1) { n /= 2; steps++; path.append(" -> ").append(n); } // halve until 1
        System.out.println("  " + path + " : " + steps + " steps"); // 6 steps
        System.out.println("Trace 4: fibSlow calls");          // header
        long[] F = new long[32]; F[1] = 1;                     // Fibonacci table for the formula
        for (int i = 2; i < 32; i++) F[i] = F[i - 1] + F[i - 2]; // F(i)
        for (int k : new int[]{5, 10, 20, 30}) {               // a few sizes
            calls = 0; fibSlow(k);                             // count the calls
            System.out.println("  n=" + k + " calls=" + calls + " formula 2F(n+1)-1=" + (2 * F[k + 1] - 1)); // matches
        }
        System.out.println("Trace 5: copies when growing");    // header
        for (int total : new int[]{10, 1000, 1000000}) {       // number of adds
            long copiesDouble = 0, copies15 = 0;               // copy counters
            for (long cap = 1, size = 0; size < total; size++) { if (size == cap) { copiesDouble += size; cap *= 2; } } // doubling from 1
            for (long cap = 10, size = 0; size < total; size++) { if (size == cap) { copies15 += size; cap = cap + (cap >> 1); } } // ArrayList style x1.5 from 10
            System.out.println("  adds=" + total + " doubling copies=" + copiesDouble + " (< 2n: " + (copiesDouble < 2L * total) + ")" + " x1.5 copies=" + copies15 + " (< 3n: " + (copies15 < 3L * total) + ")"); // both bounded
        }
        System.out.println("Trace 6: recursion depth");        // header
        for (int k : new int[]{10, 1000}) {                    // two sizes
            maxDepth = 0; long s = sumRec(k, 1);               // run it
            System.out.println("  n=" + k + " sum=" + s + " deepest frame=" + maxDepth); // depth = n + 1 frames (n down to 0)
        }
    }
}
```
```text
Trace 1: pairs
  n=1 pairs=0 formula n(n-1)/2=0
  n=2 pairs=1 formula n(n-1)/2=1
  n=4 pairs=6 formula n(n-1)/2=6
  n=8 pairs=28 formula n(n-1)/2=28
  n=16 pairs=120 formula n(n-1)/2=120
Trace 2: binary search
  target 23: lo=0 hi=15 mid=7 a[mid]=23
  -> index 7 after 1 looks
  target 24: lo=0 hi=15 mid=7 a[mid]=23
  target 24: lo=8 hi=15 mid=11 a[mid]=35
  target 24: lo=8 hi=10 mid=9 a[mid]=29
  target 24: lo=8 hi=8 mid=8 a[mid]=26
  -> index -1 after 4 looks
Trace 3: halving
  100 -> 50 -> 25 -> 12 -> 6 -> 3 -> 1 : 6 steps
Trace 4: fibSlow calls
  n=5 calls=15 formula 2F(n+1)-1=15
  n=10 calls=177 formula 2F(n+1)-1=177
  n=20 calls=21891 formula 2F(n+1)-1=21891
  n=30 calls=2692537 formula 2F(n+1)-1=2692537
Trace 5: copies when growing
  adds=10 doubling copies=15 (< 2n: true) x1.5 copies=0 (< 3n: true)
  adds=1000 doubling copies=1023 (< 2n: true) x1.5 copies=2456 (< 3n: true)
  adds=1000000 doubling copies=1048575 (< 2n: true) x1.5 copies=2430972 (< 3n: true)
Trace 6: recursion depth
  n=10 sum=55 deepest frame=11
  n=1000 sum=500500 deepest frame=1001
```
**What to notice:**
- Trace 1: going from 8 to 16 elements takes the pair count from 28 to 120, about 4×. That is what "quadratic" feels like.
- Trace 2: 16 items need at most 5 looks (log₂ 16 + 1). A billion items would need about 31.
- Trace 3: halving is fast because each step throws away half of what is left.
- Trace 4: `fibSlow(30)` already makes over 2.6 million calls; the loop version makes 29 steps.
- Trace 5: even though single adds sometimes copy everything, the total copying per add stays a small constant. That is amortised O(1).
- Trace 6: a recursion with no arrays still uses memory: one stack frame per level.

## 15f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the small helpers behind this note's code (max, arraycopy, checkIndex, indexOf, string building, log2) as plain Java, with their cost.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

Section 15b opens up the collections. These are the smaller helpers the note's code also calls, each written out in plain Java with its cost.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Math.max(a, b)` | the larger of two numbers | `a >= b ? a : b` | O(1) | O(1) |
| `Integer.MIN_VALUE` | the smallest `int`, −2,147,483,648, a safe start for "largest so far" | `-2147483648` (or `1 << 31`) | O(1) | O(1) |
| `System.arraycopy(src, i, dst, j, len)` | copies `len` slots, safely even when src and dst overlap | a loop, run backwards when copying right inside the same array | O(len) | O(1) |
| `Objects.checkIndex(i, size)` | returns i, or throws `IndexOutOfBoundsException` | `if (i < 0 or i >= size) throw ...; return i;` (in Java the "or" is written as two bars) | O(1) | O(1) |
| `list.indexOf(x)` | first position of x, or −1 (handles `null`) | a loop with `Objects.equals` | O(n) | O(1) |
| `s += x` in a loop | builds a brand-new string every time | `new StringBuilder().append(s).append(x).toString()` | O(length) per step, O(n²) for the loop | O(length) |
| `StringBuilder.append` | adds to a growing char array | the same doubling idea as `ArrayList` | amortised O(1) per char | O(n) total |
| `31 - Integer.numberOfLeadingZeros(n)` | ⌊log₂ n⌋ for n ≥ 1, exactly, with whole numbers | count halvings until 1 | O(1) (one CPU instruction) | O(1) |
| `(k - 1) >>> 1` | the heap parent of slot k | `(k - 1) / 2` for k ≥ 1 | O(1) | O(1) |
| `System.nanoTime()` | a clock for measuring gaps (not the date) | no plain equivalent: it asks the operating system | O(1) | O(1) |

The program checks every plain version against the JDK, counts the characters copied by `+=`, then shows three traps.

```java
import java.util.*;                                            // Random, Arrays, List, ArrayList, Objects

public class Day12Builtins {                                   // plain versions of the helpers used in this note
    static int myMax(int a, int b) { return a >= b ? a : b; }  // Math.max
    static void myArraycopy(int[] src, int i, int[] dst, int j, int len) { // System.arraycopy for int arrays
        if (src == dst && i < j) { for (int k = len - 1; k >= 0; k--) dst[j + k] = src[i + k]; } // overlap, moving right: copy from the back
        else { for (int k = 0; k < len; k++) dst[j + k] = src[i + k]; } // otherwise copy from the front
    }
    static int myCheckIndex(int i, int size) {                 // Objects.checkIndex
        if (i < 0 || i >= size) throw new IndexOutOfBoundsException("Index " + i + " out of bounds for length " + size); // outside 0..size-1
        return i;                                              // inside: hand it back
    }
    static int myIndexOf(List<String> list, String x) {        // List.indexOf
        for (int i = 0; i < list.size(); i++) if (Objects.equals(x, list.get(i))) return i; // first equal one (null-safe)
        return -1;                                             // not found
    }
    static int myLog2(int n) { int s = 0; while (n > 1) { n /= 2; s++; } return s; } // count halvings
    public static void main(String[] args) {                   // compare each plain version with the JDK
        Random r = new Random(1212);                           // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 100000; t++) {                     // random numbers
            int a = r.nextInt(), b = r.nextInt();              // any ints
            if (Math.max(a, b) != myMax(a, b)) bad++;          // max
            int n = 1 + r.nextInt(Integer.MAX_VALUE);          // 1..MAX
            if (31 - Integer.numberOfLeadingZeros(n) != myLog2(n)) bad++; // floor log2
            int k = 1 + r.nextInt(1_000_000);                  // a heap slot >= 1
            if (((k - 1) >>> 1) != (k - 1) / 2) bad++;         // parent index
        }
        for (int t = 0; t < 20000; t++) {                      // random copies, many overlapping
            int[] x = new int[20]; for (int i = 0; i < 20; i++) x[i] = r.nextInt(100); // source
            int[] y = x.clone();                               // same start for our version
            int i = r.nextInt(20), j = r.nextInt(20), len = r.nextInt(20 - Math.max(i, j) + 1); // a legal range
            System.arraycopy(x, i, x, j, len); myArraycopy(y, i, y, j, len); // shift inside the same array
            if (!Arrays.equals(x, y)) bad++;                   // must match
        }
        for (int t = 0; t < 20000; t++) {                      // random index checks
            int size = r.nextInt(10), i = r.nextInt(14) - 2;   // includes -2..-1 and past the end
            String lib, mine;                                  // the outcomes as text
            try { lib = "ok " + Objects.checkIndex(i, size); } catch (IndexOutOfBoundsException e) { lib = e.getMessage(); } // JDK
            try { mine = "ok " + myCheckIndex(i, size); } catch (IndexOutOfBoundsException e) { mine = e.getMessage(); } // ours
            if (!lib.equals(mine)) bad++;                      // same result and same message
        }
        for (int t = 0; t < 20000; t++) {                      // random lists with nulls
            List<String> list = new ArrayList<>();             // a small list
            for (int i = r.nextInt(8); i > 0; i--) list.add(r.nextInt(4) == 0 ? null : "s" + r.nextInt(4)); // repeats and nulls
            String x = r.nextInt(4) == 0 ? null : "s" + r.nextInt(5); // value to find
            if (list.indexOf(x) != myIndexOf(list, x)) bad++;  // must match
        }
        System.out.println("mismatches: " + bad);              // expect 0
        long copied = 0; String s = "";                        // count characters copied by +=
        for (int i = 0; i < 10000; i++) { copied += s.length() + 1; s += "x"; } // each += copies the old string plus 1
        StringBuilder sb = new StringBuilder();                // the fast way
        for (int i = 0; i < 10000; i++) sb.append('x');        // amortised O(1) each
        System.out.println("+= copied " + copied + " chars; same text: " + s.equals(sb.toString())); // about n^2/2
        System.out.println("(int)(log 1000 / log 10) = " + (int) (Math.log(1000) / Math.log(10)) + " (raw " + Math.log(1000) / Math.log(10) + ")"); // trap 1
        int lo = 2_000_000_000, hi = 2_100_000_000;            // two big indexes
        System.out.println("(lo+hi)/2 = " + (lo + hi) / 2 + ", lo+(hi-lo)/2 = " + (lo + (hi - lo) / 2)); // trap 2: overflow
        System.out.println("Math.abs(Integer.MIN_VALUE) = " + Math.abs(Integer.MIN_VALUE)); // trap 3
    }
}
```
```text
mismatches: 0
+= copied 50005000 chars; same text: true
(int)(log 1000 / log 10) = 2 (raw 2.9999999999999996)
(lo+hi)/2 = -97483648, lo+(hi-lo)/2 = 2050000000
Math.abs(Integer.MIN_VALUE) = -2147483648
```
**What to notice:**
- Zero mismatches. Every plain version gives the same answer as the JDK, including overlapping copies and `null` searches.
- Building a 10,000-character string with `+=` copies about 50 million characters; a `StringBuilder` copies about 10,000 (plus a few doublings). That is O(n²) versus O(n).
- `(int) (Math.log(1000) / Math.log(10))` is 2, not 3, because the division gives 2.9999999999999996. Floating-point logs are not exact.
- `(lo + hi) / 2` with two big ints wraps to a negative number; `lo + (hi - lo) / 2` stays correct.
- `Math.abs(Integer.MIN_VALUE)` is still negative, because +2,147,483,648 does not fit in an `int`.

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Big-O = growth rate (upper bound). Order: 1 < log n < n < n log n < n² < 2ⁿ < n!.
- Drop constants and smaller terms; sequential adds, nested multiplies; different inputs get different letters.
- Halving → log n (≈ 30 steps for a billion). Recursion: calls × work; space = depth.
- Space counts extra memory; in-place = O(1).
- Average vs worst vs amortized (HashMap O(1) avg; ArrayList.add amortized O(1)).
- Hidden costs: `contains` in loops, String `+=`, `remove(0)`.
- Always state time AND space, then the trade-off.

**Next:** Array problem patterns: prefix sums, Kadane's algorithm and in-place tricks.
