# Day 20: Binary Search (on arrays, bounds, and "on the answer")

## 1. Simple explanation
> **In one line:** look at the middle, throw away the half that can't contain the answer, and repeat: O(log n).
>
> **Picture:** finding a word in a dictionary: open in the middle, see whether your word comes before or after, and ignore the other half.

**Binary search** finds something in **sorted** data by repeatedly cutting the search area in **half**. Each look throws away half of what's left, so even a billion items need only about 30 looks. That's **O(log n)**, compared with O(n) for checking one by one.

**Child-level picture: guess my number from 1 to 100.** You guess 50. "Too big." Now you know it's 1 to 49, so you guess 25. "Too small." Now 26 to 49... Each answer halves the range, so you always win in at most 7 guesses (2⁷ = 128 ≥ 100).

It works on anything where a yes/no question **flips only once** along the range: "is a[i] ≥ x?", "can we finish the job with speed s?", "is build #k broken?". That one-flip shape is called **monotonic**, and spotting it is the real skill.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Search space** | The range `[lo, hi]` where the answer can still be |
| **Monotonic predicate** | A yes/no test that is `false, false, ..., false, true, true, ..., true` along the range (flips once) |
| **Lower bound** | The first index whose value is **≥ x** (where x would be inserted to stay sorted) |
| **Upper bound** | The first index whose value is **> x** |
| **Insertion point** | The index where x would go to keep the array sorted (= lower bound) |
| **Invariant** | A promise kept on every loop, e.g. "the answer is always inside `[lo, hi]`" |
| **Binary search on the answer** | Searching over possible answers (speeds, capacities, distances), not over array positions |
| **Bisection** | Binary search on real numbers: stop after enough halvings for the precision you need |
| **Predicate** | A yes/no test, here one that flips from false to true exactly once (example: "can ship all packages in v days?") |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Probe** | One look at the middle element | 3 probes found 23 |
| **Half-open range `[lo, hi)`** | `lo` is included, `hi` is not | `[2, 5)` means 2, 3, 4 |
| **Floor / ceiling** | The largest value ≤ x / the smallest value ≥ x | in `[1, 4, 9]`, floor(5) = 4, ceiling(5) = 9 |
| **Feasible** | Possible within the rules | capacity 15 is feasible for 5 days |
| **Rotated array** | A sorted array cut in two and the parts swapped | `[15, 18, 22, 3, 6, 9]` |
| **Mountain (bitonic) array** | Values go up, then down | `[1, 4, 7, 5, 2]` |
| **Unsigned shift `>>>`** | Moves bits right and fills with 0, so the result is never negative | `-2 >>> 1` = 2147483647 |
| **Overflow** | A result too big for the type wraps around to a wrong value | `2,000,000,000 + 1,500,000,000` as `int` is negative |
| **`git bisect`** | A Git command that binary-searches the history for the first bad commit | about 10 tests for 1,000 commits |
| **Precision** | How many correct digits a decimal answer needs | 6 digits after the point |

## 3. Classic binary search (find x, or say it's missing)
> **In one line:** search a sorted array for x; return its index or say it's missing.
>
> **Picture:** the "guess my number" game with higher/lower hints.

```java
public class BinarySearch {  // classic binary search
    static int find(int[] a, int x) {  // index of x in sorted a, or -1
        int lo = 0, hi = a.length - 1;           // the answer, if any, is inside a[lo..hi]
        while (lo <= hi) {                       // range not empty
            int mid = lo + (hi - lo) / 2;        // middle, written so it can't overflow
            if (a[mid] == x) return mid;         // found it
            if (a[mid] < x) lo = mid + 1;        // x is bigger: throw away the left half and mid
            else hi = mid - 1;                   // x is smaller: throw away the right half and mid
        }
        return -1;                               // range became empty: x isn't there
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {2, 5, 8, 12, 16, 23, 38, 56, 72, 91}; // sorted
        System.out.println(find(a, 23));         // 5
        System.out.println(find(a, 7));          // -1
    }
}
```
Trace for 23: `lo=0 hi=9 mid=4 (16 < 23)` → `lo=5 mid=7 (56 > 23)` → `hi=6 mid=5 (23)` found in 3 looks.

**The famous overflow bug:** `int mid = (lo + hi) / 2;` breaks when `lo + hi` exceeds 2,147,483,647 (arrays of over a billion elements, or searching over big numbers): the sum turns negative. This bug sat in the JDK's own `Arrays.binarySearch` for about nine years until Joshua Bloch reported it in 2006. Write `lo + (hi - lo) / 2`, or `(lo + hi) >>> 1` (the unsigned shift treats the overflowed sum as a positive 32-bit number, which is what the JDK now uses).

## 4. Lower bound and upper bound: the most useful templates
> **In one line:** lower bound = the first index with `a[i] >= x`; upper bound = the first index with `a[i] > x`.
>
> **Picture:** a queue sorted by height: lower bound is where a person of height x would stand in front of everyone as tall, and upper bound is behind them.

Most real questions aren't "is x there?" but "where does x **start**?", "how many are ≤ x?", "what's the first value ≥ x?". Use the **half-open** template `[lo, hi)`, which never gets stuck:
```java
public class Bounds {  // lower bound and upper bound
    // First index i with a[i] >= x (a.length if none). "Where would x be inserted?"
    static int lowerBound(int[] a, int x) {  // first index with a[i] >= x
        int lo = 0, hi = a.length;               // answer is in [lo, hi]; hi = a.length means "none"
        while (lo < hi) {                        // until the range shrinks to one candidate
            int mid = (lo + hi) >>> 1;           // middle (unsigned shift: no overflow problem)
            if (a[mid] >= x) hi = mid;           // mid could be the answer: keep it
            else lo = mid + 1;                   // mid is too small: answer is to its right
        }
        return lo;                               // lo == hi: the first index with a[i] >= x
    }

    // First index i with a[i] > x.
    static int upperBound(int[] a, int x) {  // first index with a[i] > x (a.length if none)
        int lo = 0, hi = a.length;  // answer is in [lo, hi]
        while (lo < hi) {  // until one candidate is left
            int mid = (lo + hi) >>> 1;  // middle without overflow
            if (a[mid] > x) hi = mid;            // the only change: > instead of >=
            else lo = mid + 1;  // a[mid] <= x: the answer is to its right
        }
        return lo;  // the first index with a[i] > x
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {1, 3, 3, 3, 7, 9};            // sorted, with duplicates
        int lb = lowerBound(a, 3), ub = upperBound(a, 3);  // where the 3s start and where they end
        System.out.println(lb + " " + ub);       // 1 4: the 3s live in [1, 4)
        System.out.println("count of 3 = " + (ub - lb)); // 3
        System.out.println("first >= 5 at " + lowerBound(a, 5)); // 4 (value 7)
        System.out.println("number <= 7: " + upperBound(a, 7));  // 5
    }
}
```
| Question | Answer |
|---|---|
| First position of x | `lb = lowerBound(x)`; check `lb < n && a[lb] == x` |
| Last position of x | `upperBound(x) − 1` (if x exists) |
| How many equal x | `upperBound(x) − lowerBound(x)` |
| How many < x / ≤ x | `lowerBound(x)` / `upperBound(x)` |
| How many in [L, R] | `upperBound(R) − lowerBound(L)` |
| Smallest value ≥ x (ceiling) | `a[lowerBound(x)]` if in range |
| Largest value ≤ x (floor) | `a[upperBound(x) − 1]` if ≥ 0 |

**Why `lo < hi` + `hi = mid` doesn't loop forever:** `mid` is always `< hi` (it rounds down), so `hi = mid` shrinks the range, and `lo = mid + 1` shrinks it too. Every loop removes at least one candidate.

**Dry run: the lower bound of 5 in `[1, 3, 5, 5, 5, 8]`** (template: lo = 0, hi = n, `while (lo < hi)`)

| Step | lo | hi | mid | a[mid] | a[mid] ≥ 5? | Update |
|---|---|---|---|---|---|---|
| 1 | 0 | 6 | 3 | 5 | yes | hi = 3 |
| 2 | 0 | 3 | 1 | 3 | no | lo = 2 |
| 3 | 2 | 3 | 2 | 5 | yes | hi = 2 |
| stop | 2 | 2 | | | | **lower bound = 2** |

The upper bound (first value > 5) is 5 by the same template, so the count of 5s is 5 − 2 = **3**.

## 5. Binary search on the answer
> **In one line:** if "can we do it with value v?" is false-false-true-true as v grows, binary search for the first true.
>
> **Picture:** finding the slowest safe speed for a delivery van: if speed 50 works, every faster speed works too.

Sometimes there's no array to search, but the **answer** is a number in a range, and you can test "is `t` good enough?" with a yes/no check that flips once. Then binary-search the smallest `t` that passes.

**Example: ship packages within D days.** Packages must be shipped **in order**; each day the ship carries a run of consecutive packages up to its capacity. What's the smallest capacity that finishes in D days?
- A bigger capacity never needs **more** days, so `canShip(cap)` is `false ... false true ... true`. Monotonic!
- The answer is between `max(weight)` (must fit the heaviest package) and `sum(weights)` (everything in one day).
```java
public class ShipWithinDays {  // binary search on the answer: ship capacity
    static boolean canShip(int[] w, int days, long cap) {  // true if capacity cap finishes within days
        int used = 1;                             // days used so far (we're on day 1)
        long load = 0;                            // weight on today's ship
        for (int x : w) {  // packages in order
            if (load + x > cap) {                 // doesn't fit today
                used++;                           // start a new day
                load = 0;  // the new day starts empty
            }
            load += x;                            // put the package on the ship
        }
        return used <= days;                      // finished in time?
    }

    static long minCapacity(int[] w, int days) {  // smallest capacity that finishes in time
        long lo = 0, hi = 0;                      // search range of capacities
        for (int x : w) { lo = Math.max(lo, x); hi += x; } // lo = heaviest, hi = total
        while (lo < hi) {                         // find the first capacity that works
            long mid = lo + (hi - lo) / 2;        // candidate capacity
            if (canShip(w, days, mid)) hi = mid;  // works: maybe something smaller works too
            else lo = mid + 1;                    // fails: need more
        }
        return lo;  // the first capacity that works
    }

    public static void main(String[] args) {  // program starts here
        int[] w = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}; // package weights
        System.out.println(minCapacity(w, 5));     // 15
    }
}
```
**Cost:** O(n · log(sum)). The check is O(n), and there are about log₂(sum) ≈ 30 to 60 checks.

**Recipe:**
1. What is the answer? (a capacity, a speed, a time, a distance)
2. Write `ok(t)`: can it be done with t? Make sure it's monotonic.
3. Find the smallest (or largest) t where `ok` flips, using the lower-bound loop.
4. Pick safe `lo`/`hi` limits and use `long` if they can be large.

Classic members of this family: minimum eating speed (Koko), split an array into k parts minimising the largest sum, aggressive cows (maximise the minimum distance), minimum days to make bouquets, the smallest divisor for a threshold.

**Dry run: the integer square root of 17** (the largest m with m·m ≤ 17; round mid **up** because the code does `lo = mid`)

| Step | lo | hi | mid = lo + (hi − lo + 1) / 2 | mid² ≤ 17? | Update |
|---|---|---|---|---|---|
| 1 | 0 | 17 | 9 | 81, no | hi = 8 |
| 2 | 0 | 8 | 4 | 16, yes | lo = 4 |
| 3 | 4 | 8 | 6 | 36, no | hi = 5 |
| 4 | 4 | 5 | 5 | 25, no | hi = 4 |
| stop | 4 | 4 | | | **answer 4** |

Use `mid <= x / mid` (or `long`) so that `mid * mid` can't overflow.

## 6. Binary search on "almost sorted" shapes
> **In one line:** in rotated or mountain arrays, one half is always sorted; use it to decide which side to drop.
>
> **Picture:** a clock face rotated on the wall: the numbers still go round in order, just starting somewhere else.

**Rotated sorted array** (`[15, 18, 22, 3, 6, 9]`, a sorted array cut and swapped): at every `mid`, at least **one** half is properly sorted. Check whether x lies in that half's range; if yes go there, otherwise go to the other half. O(log n), with distinct values. (With duplicates the worst case becomes O(n), e.g. `[1, 1, 1, 1, 0, 1, 1]`.)

**Minimum of a rotated array:** compare `a[mid]` with `a[hi]`. If `a[mid] > a[hi]`, the drop (and the minimum) is to the right of mid; otherwise it's at mid or to its left.

**Peak of a mountain array** (strictly up, then strictly down): if `a[mid] < a[mid + 1]` you're on the up-slope, so the peak is to the right; otherwise it's at mid or to the left. The predicate "is a[i] > a[i+1]?" is monotonic.

## 7. Bisection on real numbers
> **In one line:** for decimals, repeat a fixed number of halvings (about 60 to 100) instead of comparing with an epsilon.
>
> **Picture:** folding a strip of paper in half again and again to find a mark.

For a continuous monotonic function, halve a real interval a fixed number of times. 100 iterations shrink any interval by 2¹⁰⁰, far beyond `double` precision.
```java
public class CubeRoot {  // cube root by bisection
    static double cbrt(double x) {  // cube root of x to double precision
        double lo = Math.min(-1, x), hi = Math.max(1, x); // the cube root is always inside this range
        for (int it = 0; it < 100; it++) {         // a fixed number of halvings: no "while (hi - lo > eps)" traps
            double mid = (lo + hi) / 2;            // middle of the interval
            if (mid * mid * mid < x) lo = mid;     // too small: the root is to the right
            else hi = mid;                         // big enough: the root is at mid or to the left
        }
        return (lo + hi) / 2;                      // the interval is now tiny
    }

    public static void main(String[] args) {  // program starts here
        System.out.printf("%.6f%n", cbrt(27));     // 3.000000
        System.out.printf("%.6f%n", cbrt(2));      // 1.259921
        System.out.printf("%.6f%n", cbrt(-8));     // -2.000000
    }
}
```
One small trap: for x = 0 the result is a tiny negative number, and `printf("%.6f")` shows `-0.000000`, so handle 0 separately when the output format matters. Another: a loop like `while (hi - lo > 1e-9)` can run forever on large values, because the gap between neighbouring `double`s near 10¹⁵ is bigger than 1e-9. A fixed iteration count avoids that.

## 8. How it works inside: Java's built-in binary searches
> **In one line:** `Arrays.binarySearch` and `Collections.binarySearch` return the index, or `−(insertion point) − 1`.
>
> **Picture:** a librarian who, when a book is missing, tells you the shelf slot where it would go.

### `Arrays.binarySearch(a, key)`
```java
// Essentially the JDK code (Arrays.binarySearch0 for int[]):
int low = fromIndex, high = toIndex - 1;  // search a[fromIndex..toIndex-1]
while (low <= high) {  // range not empty
    int mid = (low + high) >>> 1;              // unsigned shift: correct even if low + high overflows
    int midVal = a[mid];  // the middle value
    if (midVal < key) low = mid + 1;  // key is bigger: go right
    else if (midVal > key) high = mid - 1;  // key is smaller: go left
    else return mid;                           // found: ANY matching index
}
return -(low + 1);                             // not found: -(insertion point) - 1
```
- **Return value when missing:** `-(insertionPoint) - 1`, always negative. Recover the insertion point with `-(r + 1)`. The `- 1` exists because insertion point 0 would otherwise be `-0 = 0`, which looks like "found at index 0".
- **Duplicates:** it returns **some** matching index, not necessarily the first. For the first or last, write lower/upper bound yourself.
- **Unsorted input:** no error, just a meaningless answer. Sort first (O(n log n)) or don't use it.
- `float`/`double` versions compare with `Double.compare` semantics, so `NaN` and `-0.0` are handled consistently with `Arrays.sort`.
- There are overloads for a sub-range `(a, from, to, key)` and for objects with a `Comparator`. The comparator must match the one the array was **sorted** with.

### `Collections.binarySearch(list, key)`
For a `RandomAccess` list (like `ArrayList`) or a small list, it does the index-based search above: O(log n). For a big non-random-access list (`LinkedList`), it uses a `ListIterator` that walks back and forth: O(log n) **comparisons** but O(n) **steps**. Binary search needs O(1) random access to be truly O(log n).

### `TreeMap` / `TreeSet`: binary search built into a tree
`floorKey(x)` (largest ≤ x), `ceilingKey(x)` (smallest ≥ x), `lowerKey`, `higherKey`, `headMap`, `tailMap` walk down the red-black tree: O(log n). Use them when values keep being **added or removed**. A sorted array + binary search is faster and smaller when the data is **fixed**.

### Why binary search is fast but can still be beaten
O(log n) probes jump around memory, and each jump on a big array is likely a cache miss (Day 13). For a few dozen elements a linear scan can be just as fast. For huge static tables, a hash lookup (O(1), Day 16) wins when you need only exact matches. Binary search's real superpower is **ordered** questions: ranges, floors, ceilings, "first that satisfies".

## 9. Common mistakes
> **In one line:** the bugs people really make with binary search, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Searching an **unsorted** array.
- `(lo + hi) / 2` overflow on large ranges.
- Mixing templates: `while (lo <= hi)` with `hi = mid` (infinite loop), or `while (lo < hi)` with `hi = mid - 1` (skips the answer).
- `lo = mid` together with a `mid` that rounds **down**: when `hi = lo + 1`, `mid == lo` forever. If you need `lo = mid`, round up: `mid = lo + (hi - lo + 1) / 2`.
- Assuming `Arrays.binarySearch` returns the **first** duplicate, or exactly −1 when missing.
- Binary search on the answer with a predicate that isn't monotonic.
- `hi` too small (the real answer can't be reached) or using `int` when the answer range goes beyond 2³¹.
- Real-number bisection with `while (hi - lo > eps)` on huge values (never terminates).
- `mid * mid <= x` overflowing in an integer square root: use `mid <= x / mid` or `long`.

### Every-corner checklist (run through it before you say "done")
- **Empty array:** with `hi = n − 1` and n = 0, the loop doesn't run, so return "not found" (or insertion point 0). Don't read `a[0]`.
- **The target outside the range:** smaller than everything gives lower bound 0, and bigger than everything gives n. Callers must check `idx < n && a[idx] == x`.
- **Duplicates:** classic search returns *some* matching index. Use lower or upper bound for the first or last occurrence, and their difference for the count.
- **Overflow:** `(lo + hi) / 2` overflows for big ints. Use `lo + (hi - lo) / 2` or `(lo + hi) >>> 1`. Answer ranges up to 10¹⁸ need `long`, and `mid * k` inside the check can overflow too.
- **Negative ranges:** `(lo + hi) / 2` rounds towards zero, not down, when the sum is negative. For a search over negatives, use `Math.floorDiv(lo + hi, 2)` or the `lo + (hi - lo) / 2` form.
- **Infinite loops:** `lo = mid` needs mid rounded **up**, and `hi = mid` needs it rounded down. Check that a 2-element range always shrinks.
- **Monotonic check:** binary search on the answer is valid only if the predicate never flips back. Prove "if v works, v + 1 works" first.
- **The return value of `Arrays.binarySearch`:** for a missing value it is `−(ins) − 1`, so −1 means "would go at index 0", not a special code. `Collections.binarySearch` on a `LinkedList` takes O(n) time to walk the list.
- **Real numbers:** loop a fixed 100 times instead of `while (hi - lo > 1e-9)`, which may never end for huge magnitudes. Print with the precision the problem asks for.

- **One-element and two-element ranges** are where most off-by-one bugs hide: trace both by hand before trusting a new template.
- **Searching for a value smaller than every element** must return insertion point 0 (`Arrays.binarySearch` gives −1), and bigger than every element returns n (gives `−n − 1`).
- **Binary search on the answer needs an upper limit that surely works:** for "ship in D days" it is the total weight; for speeds it is the largest pile; if you guess too small, the loop silently returns the wrong answer.
- **The check inside "search on the answer" can overflow too:** summing `ceil(pile / speed)` over 10⁵ piles needs `long`.
- **`Collections.binarySearch` with a comparator** must use the same comparator the list was sorted with, or the answer is meaningless.

## 10. Interview questions with answers
> **In one line:** short questions an interviewer asks about binary search, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What does binary search need?** Sorted (or monotonic) data and O(1) random access. Then it's O(log n) time and O(1) space.
2. **Why `lo + (hi − lo) / 2`?** `lo + hi` can overflow an `int`; the difference can't (for non-negative indexes).
3. **What does `Arrays.binarySearch` return for a missing key?** `-(insertionPoint) − 1`. The insertion point is `-(result + 1)`.
4. **How do you find the first and last occurrence of x?** Lower bound (first index ≥ x) and upper bound (first index > x) − 1. Count = upper − lower.
5. **What is "binary search on the answer"?** When the answer is a number and "is t feasible?" is monotonic, binary-search t, running a feasibility check at each step: O(check × log(range)).
6. **How do you search a rotated sorted array?** At each mid, one half is sorted; if the target is within that half's endpoints go there, else go to the other half. O(log n) for distinct values.
7. **Binary search vs HashMap lookup?** Hash: O(1) average, exact matches only. Binary search: O(log n), but also answers floor, ceiling, range and rank questions, using less memory on a sorted array.
8. **How many comparisons for a billion items?** About log₂(10⁹) ≈ 30.
9. **Recursive or iterative?** Iterative: same O(log n) time and O(1) space instead of O(log n) stack; the recursion depth is small either way.
10. **How do you binary-search over real numbers?** Halve the interval a fixed number of times (about 60 to 100) and return the midpoint.

11. **What is the loop invariant of the lower-bound template?** Everything before `lo` is `< x`, everything from `hi` on is `≥ x`. When `lo == hi`, that index is the first `≥ x`.
12. **How do you find the last index with `a[i] <= x`?** `upperBound(x) − 1`. If it is −1, every value is bigger than x.
13. **Why must "search on the answer" be monotonic, and how do you check it?** Binary search throws half the range away based on one test; if the answer could flip back, the thrown-away half might contain it. Argue "if t works, t + 1 also works".
14. **How do you find the peak of a mountain array?** If `a[mid] < a[mid + 1]` the peak is to the right (`lo = mid + 1`), otherwise at mid or to the left (`hi = mid`). O(log n).
15. **How do you search an infinite or unknown-size sorted stream?** Double an upper index (1, 2, 4, 8, ...) until the value there is ≥ x, then binary-search between the last two indexes. O(log position).
16. **Median of two sorted arrays in O(log(min(n, m)))?** Binary-search how many elements to take from the shorter array so that the left parts of both arrays together hold half the elements and every left value ≤ every right value.

## 11. Scenario-based questions
> **In one line:** real work situations where binary search decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A release went bad somewhere between build #12,001 and build #13,024, and each check takes 10 minutes. How do you find the first bad build fast?**
   "Is build k bad?" is false then true: monotonic. Binary search needs about log₂(1024) = 10 checks (about 100 minutes) instead of up to 1024. That's exactly `git bisect`.
2. **A pricing service looks up tax slabs (`0–2.5L: 0%`, `2.5L–5L: 5%`, ...) with a linear `for` loop on every request. Better?**
   Keep the slab start values in a sorted array and use `upperBound(income) − 1` to find the slab (floor), or a `TreeMap<Long, Rate>` with `floorEntry(income)`. O(log n) per lookup, and it's clearer.
3. **You must pick the smallest thread-pool size that processes a nightly batch within 2 hours, and each trial run is expensive. Approach?**
   If more threads never makes it slower (in the useful range), "finishes in 2 h with t threads?" is monotonic: binary-search t between 1 and the maximum, so only O(log max) trial runs are needed. Mention the caveat: beyond some point, contention can break monotonicity.
4. **A log-analysis tool needs "how many requests happened between 10:15:00 and 10:20:00?" for thousands of ad-hoc ranges over 50 million sorted timestamps. How?**
   Two binary searches per query: `upperBound(end) − lowerBound(start)`. O(log n) per query, no extra memory beyond the sorted `long[]`.
5. **A teammate uses `Collections.binarySearch` on a 5-million-element `LinkedList` and it's slow. Why?**
   A linked list has no O(1) access by index, so every probe walks along the nodes: O(n) per search. Copy it into an `ArrayList`/array once, or keep the data in a `TreeSet`.
6. **`Arrays.binarySearch(ids, 1042)` returns 3 one day and 4 the next for the same sorted data with two 1042s. Bug?**
   No: with duplicates it may return any matching index. Which one depends on where the probes land, which depends on the array length, so it changes as soon as other IDs are added or removed (the exact same array always gives the same answer, so "the same data" was probably not quite the same). If the code needs the first occurrence, use a lower-bound search.
7. **A video player must jump to the keyframe at or just before a timestamp. Keyframe times are stored in a sorted `long[]` of 200,000 entries, and the current code scans linearly on every seek.**
   That's a floor query: binary search for the last index with `times[i] <= t` (the upper-bound template minus one, Day 20), O(log n), about 18 steps. `Arrays.binarySearch` returns `-(insertionPoint) − 1` when the value is missing, so the floor index is `insertionPoint − 1`. A `TreeMap.floorKey` also works if keyframes are added over time.
8. **A rate limiter needs the smallest per-second limit at which last week's traffic would have dropped fewer than 0.1% of requests. Each replay of the week takes 30 seconds.**
   "Dropped requests" can only fall as the limit rises, so the yes/no answer is monotone: binary search on the limit. Between 1 and 100,000 requests per second that's about 17 replays (8.5 minutes) instead of trying every value. Write the replay as a pure function `drops(limit)` so it's easy to test.

9. **An autocomplete box must show all product names starting with "lap" from 2 million sorted names, on every keystroke.** Two binary searches: lower bound of `"lap"` and lower bound of `"laq"` (the next prefix). Everything in between starts with "lap". O(log n) per keystroke.
10. **A capacity planner wants the smallest number of servers so that the 99th percentile latency in a simulation stays under 200 ms. Each simulation takes 5 minutes.** If more servers never make latency worse, binary-search the server count. Between 1 and 512 servers that is 9 simulations (45 minutes) instead of hundreds.
11. **A teammate's binary search over an `int` range of prices 0 to 2,000,000,000 hangs only for very large prices.** `(lo + hi) / 2` overflows and turns negative, so `mid` never moves the bounds correctly. Use `lo + (hi - lo) / 2` or `long`.
12. **A sensor log is sorted by time, but clocks were reset once in the middle, so the times jump back.** The array is a rotated sorted array. Find the reset point (the minimum) with the rotated-array search, then binary-search the correct half.

## 11b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show every probe of classic search, bounds, search on the answer, square root, rotated arrays and bisection.
>
> **Picture:** watching someone play 'guess my number' and writing down every guess and every hint.

The program shows every probe of the main templates with real numbers: classic search (a hit and a miss), lower and upper bound, binary search on the answer, the rounded-up integer square root, a rotated array, and bisection.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Classic search for 23 and for 7 | 3 probes to find 23; for 7 the loop ends with `lo` at the insertion point |
| 2 | Lower and upper bound of 5 | they stop at 2 and 5; the 5s live in `[2, 5)` |
| 3 | Ship capacity for weights 1..10 in 5 days | each try runs the O(n) check; the answer is 15 |
| 4 | Integer square root of 17 | mid is rounded up because the code does `l = mid` |
| 5 | Rotated array | one half is always sorted, and it decides the direction |
| 6 | Bisection | the interval halves every step; the cube root of 0 prints as `-0.000000` |

```java
import java.util.*;                                            // Arrays

public class Day20Trace {                                      // prints binary search step by step
    static boolean canShip(int[] w, int days, long cap) { int used = 1; long load = 0; for (int x : w) { if (load + x > cap) { used++; load = 0; } load += x; } return used <= days; } // the note's check
    public static void main(String[] args) {                   // runs the six traces
        int[] a = {2, 5, 8, 12, 16, 23, 38, 56, 72, 91};      // sorted data
        for (int x : new int[]{23, 7}) {                       // one present, one missing
            System.out.println("Trace 1: classic search for " + x); // header
            int lo = 0, hi = a.length - 1, found = -1;         // the range
            while (lo <= hi) {                                 // not empty
                int mid = lo + (hi - lo) / 2;                  // middle
                System.out.println("  lo=" + lo + " hi=" + hi + " mid=" + mid + " a[mid]=" + a[mid]); // the probe
                if (a[mid] == x) { found = mid; break; }       // hit
                if (a[mid] < x) lo = mid + 1; else hi = mid - 1; // drop a half
            }
            System.out.println("  result " + found + (found < 0 ? " (lo=" + lo + " is where " + x + " would go)" : "")); // the answer
        }
        System.out.println("Trace 2: lower and upper bound of 5 in [1, 3, 5, 5, 5, 8]"); // header
        int[] b = {1, 3, 5, 5, 5, 8};                          // with duplicates
        for (boolean strict : new boolean[]{false, true}) {    // >= then >
            int lo = 0, hi = b.length;                         // half-open range
            while (lo < hi) { int mid = (lo + hi) >>> 1; boolean go = strict ? b[mid] > 5 : b[mid] >= 5; System.out.println("  " + (strict ? "upper" : "lower") + ": lo=" + lo + " hi=" + hi + " mid=" + mid + " a[mid]=" + b[mid] + (go ? " -> hi=mid" : " -> lo=mid+1")); if (go) hi = mid; else lo = mid + 1; } // one step
            System.out.println("  " + (strict ? "upper" : "lower") + " bound = " + lo); // the answer
        }
        System.out.println("Trace 3: smallest ship capacity for weights 1..10 in 5 days"); // header
        int[] w = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}; long lo = 10, hi = 55; // heaviest and total
        while (lo < hi) { long mid = lo + (hi - lo) / 2; boolean ok = canShip(w, 5, mid); System.out.println("  try " + mid + ": " + (ok ? "fits -> hi=" + mid : "too small -> lo=" + (mid + 1))); if (ok) hi = mid; else lo = mid + 1; } // one check per step
        System.out.println("  answer " + lo);                  // 15
        System.out.println("Trace 4: integer square root of 17 (mid rounded up)"); // header
        long l = 0, h = 17;                                    // the range
        while (l < h) { long mid = l + (h - l + 1) / 2; boolean ok = mid <= 17 / mid; System.out.println("  l=" + l + " h=" + h + " mid=" + mid + (ok ? " ok -> l=mid" : " too big -> h=mid-1")); if (ok) l = mid; else h = mid - 1; } // keep the largest ok value
        System.out.println("  answer " + l);                   // 4
        System.out.println("Trace 5: search 6 in the rotated array [15, 18, 22, 3, 6, 9]"); // header
        int[] r = {15, 18, 22, 3, 6, 9}; int rl = 0, rh = r.length - 1, at = -1; // data and range
        while (rl <= rh) {                                     // not empty
            int mid = (rl + rh) >>> 1;                         // middle
            if (r[mid] == 6) { System.out.println("  mid=" + mid + " found"); at = mid; break; } // hit
            if (r[rl] <= r[mid]) { boolean in = r[rl] <= 6 && 6 < r[mid]; System.out.println("  mid=" + mid + " left half [" + r[rl] + ".." + r[mid] + "] is sorted, 6 " + (in ? "inside: go left" : "not inside: go right")); if (in) rh = mid - 1; else rl = mid + 1; } // left half sorted
            else { boolean in = r[mid] < 6 && 6 <= r[rh]; System.out.println("  mid=" + mid + " right half [" + r[mid] + ".." + r[rh] + "] is sorted, 6 " + (in ? "inside: go right" : "not inside: go left")); if (in) rl = mid + 1; else rh = mid - 1; } // right half sorted
        }
        System.out.println("  index " + at);                   // 4
        System.out.println("Trace 6: bisection for the cube root of 2, first 5 halvings"); // header
        double dl = -1, dh = 2;                                // the note's starting range
        for (int it = 1; it <= 5; it++) { double mid = (dl + dh) / 2; if (mid * mid * mid < 2) dl = mid; else dh = mid; System.out.println("  step " + it + ": [" + dl + ", " + dh + "]"); } // the interval halves
        double zl = -1, zh = 1; for (int it = 0; it < 100; it++) { double mid = (zl + zh) / 2; if (mid * mid * mid < 0) zl = mid; else zh = mid; } // cube root of 0
        System.out.printf("  cube root of 0 printed with %%.6f: %.6f%n", (zl + zh) / 2); // the -0.000000 trap
    }
}
```
```text
Trace 1: classic search for 23
  lo=0 hi=9 mid=4 a[mid]=16
  lo=5 hi=9 mid=7 a[mid]=56
  lo=5 hi=6 mid=5 a[mid]=23
  result 5
Trace 1: classic search for 7
  lo=0 hi=9 mid=4 a[mid]=16
  lo=0 hi=3 mid=1 a[mid]=5
  lo=2 hi=3 mid=2 a[mid]=8
  result -1 (lo=2 is where 7 would go)
Trace 2: lower and upper bound of 5 in [1, 3, 5, 5, 5, 8]
  lower: lo=0 hi=6 mid=3 a[mid]=5 -> hi=mid
  lower: lo=0 hi=3 mid=1 a[mid]=3 -> lo=mid+1
  lower: lo=2 hi=3 mid=2 a[mid]=5 -> hi=mid
  lower bound = 2
  upper: lo=0 hi=6 mid=3 a[mid]=5 -> lo=mid+1
  upper: lo=4 hi=6 mid=5 a[mid]=8 -> hi=mid
  upper: lo=4 hi=5 mid=4 a[mid]=5 -> lo=mid+1
  upper bound = 5
Trace 3: smallest ship capacity for weights 1..10 in 5 days
  try 32: fits -> hi=32
  try 21: fits -> hi=21
  try 15: fits -> hi=15
  try 12: too small -> lo=13
  try 14: too small -> lo=15
  answer 15
Trace 4: integer square root of 17 (mid rounded up)
  l=0 h=17 mid=9 too big -> h=mid-1
  l=0 h=8 mid=4 ok -> l=mid
  l=4 h=8 mid=6 too big -> h=mid-1
  l=4 h=5 mid=5 too big -> h=mid-1
  answer 4
Trace 5: search 6 in the rotated array [15, 18, 22, 3, 6, 9]
  mid=2 left half [15..22] is sorted, 6 not inside: go right
  mid=4 found
  index 4
Trace 6: bisection for the cube root of 2, first 5 halvings
  step 1: [0.5, 2.0]
  step 2: [1.25, 2.0]
  step 3: [1.25, 1.625]
  step 4: [1.25, 1.4375]
  step 5: [1.25, 1.34375]
  cube root of 0 printed with %.6f: -0.000000
```
**What to notice:**
- Trace 1: a miss is not wasted work: when the loop stops, `lo` is exactly where 7 would be inserted (index 2).
- Trace 2: both bounds use the same loop; only `>=` versus `>` changes, and their difference (3) is the count of 5s.
- Trace 3: the tries jump around (32, 21, 15, 12, 14) because each answer halves the range of capacities, not because the check changes.
- Trace 4: with mid rounded down, the step `l = 4, h = 5` would pick mid = 4 again and loop forever.
- Trace 5: at mid = 2 the left half `15..22` is sorted but does not contain 6, so the search jumps right.
- Trace 6: the cube root of 0 ends as a tiny negative number, so `%.6f` prints `-0.000000`; handle 0 separately when the format matters.

## 11c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each binary-search method of the JDK next to a tiny hand-made version, run on 5,000 random sorted arrays.
>
> **Picture:** taking a toy car apart to see that inside it is just four wheels, two axles and a box.

Every built-in method used in this note, what it does inside, a simple version you could write yourself, and its cost. The program compares each one with the simple version on 5,000 random sorted arrays (with duplicates), then shows four traps.

| Built-in | What it does inside | Simple equivalent (in the program) | Time | Extra space |
|---|---|---|---|---|
| `Arrays.binarySearch(a, key)` | the `low <= high` loop of section 8; returns any match or `−(insertion point) − 1` | `bs`, the same loop written out | O(log n) | O(1) |
| `Collections.binarySearch(list, key)` | the same loop with `list.get(mid)` on an `ArrayList` | `Arrays.binarySearch` | O(log n) | O(1) |
| `TreeSet.floor(x)` / `ceiling(x)` | walks down a red-black tree, remembering the best candidate | a scan of the sorted array | O(log n) | O(1) |
| `(lo + hi) >>> 1` | adds, then shifts right treating the 32 bits as unsigned | `((long) lo + hi) / 2` | O(1) | O(1) |
| `lo + (hi - lo) / 2` | the gap never overflows for indexes | `Math.floorDiv(lo + hi, 2)` in `long` | O(1) | O(1) |
| `Math.min`, `Math.max` | `a <= b ? a : b`, `a >= b ? a : b` | the ternary | O(1) | O(1) |
| `System.out.printf("%.6f")` | rounds the double to 6 decimals for printing | `String.format` | O(digits) | O(digits) |

```java
import java.util.*;                                            // Arrays, Collections, TreeSet, Random

public class Day20Builtins {                                   // every built-in of this note against a simple version
    static int bs(int[] a, int key) { int lo = 0, hi = a.length - 1; while (lo <= hi) { int mid = (lo + hi) >>> 1; if (a[mid] < key) lo = mid + 1; else if (a[mid] > key) hi = mid - 1; else return mid; } return -(lo + 1); } // Arrays.binarySearch, written out
    public static void main(String[] args) {                   // compare and show traps
        Random rnd = new Random(2020);                         // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 5000; t++) {                       // random sorted arrays
            int n = rnd.nextInt(30); int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = rnd.nextInt(40); Arrays.sort(a); // sorted, with duplicates
            int key = rnd.nextInt(44) - 2;                     // sometimes below or above every value
            int r1 = Arrays.binarySearch(a, key), r2 = bs(a, key); // library and our copy
            if (r1 != r2) bad++;                               // identical, even which duplicate is returned
            int ins = 0; while (ins < n && a[ins] < key) ins++; // insertion point by a linear scan
            if (r1 < 0 && -(r1 + 1) != ins) bad++;             // missing: -(r + 1) is the insertion point
            if (r1 >= 0 && a[r1] != key) bad++;                // found: really the key
            List<Integer> list = new ArrayList<>(); for (int v : a) list.add(v); // the same data as a list
            if (Collections.binarySearch(list, key) != r1) bad++; // same search on an ArrayList
            TreeSet<Integer> set = new TreeSet<>(list);        // a sorted set of the values
            Integer fl = set.floor(key), ce = set.ceiling(key); // largest <= key, smallest >= key
            Integer fl2 = null, ce2 = null; for (int v : a) { if (v <= key) fl2 = v; if (v >= key && ce2 == null) ce2 = v; } // by scanning
            if (!Objects.equals(fl, fl2) || !Objects.equals(ce, ce2)) bad++; // floor and ceiling agree
            int x = rnd.nextInt(), y = rnd.nextInt(); int lo = Math.min(x, y), hi = Math.max(x, y); // any two ints
            long exact = ((long) lo + hi) / 2;                 // the true middle, computed in long
            if (lo >= 0 && ((lo + hi) >>> 1) != exact) bad++;  // >>> 1 is right for non-negative ends
            if (lo + (hi - lo) / 2 != Math.floorDiv((long) lo + hi, 2) && (long) hi - lo <= Integer.MAX_VALUE) bad++; // lo + (hi - lo) / 2 rounds down when hi - lo fits in an int
        }
        System.out.println("mismatches: " + bad);              // expect 0
        int lo = 1_500_000_000, hi = 2_000_000_000;           // two big indexes
        System.out.println("(lo + hi) / 2 = " + (lo + hi) / 2 + ", (lo + hi) >>> 1 = " + ((lo + hi) >>> 1) + ", lo + (hi - lo) / 2 = " + (lo + (hi - lo) / 2)); // trap 1
        int[] d = {1, 3, 3, 3, 7};                             // duplicates
        System.out.println("binarySearch for 3 in [1, 3, 3, 3, 7] -> " + Arrays.binarySearch(d, 3) + " (not the first 3, which is at 1)"); // trap 2
        System.out.println("binarySearch for 0 -> " + Arrays.binarySearch(d, 0) + " (insertion point 0, not 'missing = -1' by accident)"); // trap 3
        int[] unsorted = {9, 1, 5}; System.out.println("binarySearch for 9 in unsorted [9, 1, 5] -> " + Arrays.binarySearch(unsorted, 9)); // trap 4
    }
}
```
```text
mismatches: 0
(lo + hi) / 2 = -397483648, (lo + hi) >>> 1 = 1750000000, lo + (hi - lo) / 2 = 1750000000
binarySearch for 3 in [1, 3, 3, 3, 7] -> 2 (not the first 3, which is at 1)
binarySearch for 0 -> -1 (insertion point 0, not 'missing = -1' by accident)
binarySearch for 9 in unsorted [9, 1, 5] -> -4
```
**What to notice:**
- Zero mismatches: our 6-line loop returns exactly what `Arrays.binarySearch` returns, even which duplicate it picks, and `-(r + 1)` is always the insertion point.
- `(lo + hi) / 2` with two big indexes is a negative number: the famous bug. Both safe forms give 1,750,000,000.
- With duplicates the search lands on the middle 3 (index 2), not the first one.
- −1 means "missing, would go at index 0", a normal answer. On an unsorted array the search simply fails to find a value that is there.

## 12. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that binary search becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Binary Search (704), Search Insert Position (35).
2. Find First and Last Position of Element in Sorted Array (34).
3. Sqrt(x) (69), Valid Perfect Square (367).
4. First Bad Version (278), Guess Number Higher or Lower (374).
5. Search in Rotated Sorted Array (33), Find Minimum in Rotated Sorted Array (153).
6. Peak Index in a Mountain Array (852), Find Peak Element (162).
7. Koko Eating Bananas (875), Capacity To Ship Packages Within D Days (1011), Split Array Largest Sum (410).
8. Magnetic Force Between Two Balls (1552) (= aggressive cows), Median of Two Sorted Arrays (4) (hard).

**Practice:** solve [day-20-practice-problems.md](day-20-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 13. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Halve the search space each step: O(log n); needs sorted/monotonic data + random access.
- `mid = lo + (hi - lo) / 2` or `(lo + hi) >>> 1`.
- Exact match: `while (lo <= hi)`, `lo = mid + 1` / `hi = mid - 1`.
- Lower bound (first ≥ x) / upper bound (first > x): `[lo, hi)`, `while (lo < hi)`, `hi = mid` / `lo = mid + 1`.
- Count of x = upper − lower; range [L, R] = upper(R) − lower(L).
- `Arrays.binarySearch`: any duplicate; missing → `-(ip) - 1`.
- On the answer: monotonic `ok(t)`, find the first t that works.
- Reals: fixed number of halvings.

**Next:** Day 21, linked lists.
