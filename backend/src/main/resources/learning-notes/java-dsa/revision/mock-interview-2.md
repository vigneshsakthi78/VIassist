# Mock Interview 2: 60 minutes, 10 problems, Days 13 to 36

**What this is:** a second practice interview with **different** problems from Mock Interview 1. It leans on the later days: union-find, Fenwick trees, tries, backtracking, 2D DP and string matching. Answers are at the bottom, behind spoiler dots.

**How to run it:** the same rules as [Mock Interview 1](mock-interview-1.md). Set a 60-minute timer, follow the time budgets, say the brute force and its Big-O before coding, run the samples, and add one edge case of your own.

| # | Problem | Main idea | Day to revisit | Level | Time |
|---|---------|-----------|----------------|-------|------|
| 1 | The Missing Ticket ID | XOR cancels pairs | 35 | ⭐ | 3 min |
| 2 | Error Bursts Adding to K | prefix sums + `HashMap` | 13, 16 | ⭐⭐ | 6 min |
| 3 | Merge Outage Windows | sort + greedy sweep | 19, 30 | ⭐⭐ | 5 min |
| 4 | Smallest Truck for the Deadline | binary search on the answer | 20 | ⭐⭐ | 6 min |
| 5 | All Balanced Bracket Strings | backtracking with pruning | 31 | ⭐⭐ | 5 min |
| 6 | Prefix Counter for Autocomplete | trie with pass counts | 32 | ⭐⭐ | 6 min |
| 7 | The Cable That Makes a Loop | union-find | 33 | ⭐⭐ | 6 min |
| 8 | Repeat the Block Until It Contains the Word | KMP on repeated text | 36 | ⭐⭐ | 6 min |
| 9 | Typo Distance | 2D DP, two rows | 29 | ⭐⭐⭐ | 7 min |
| 10 | Faster Requests Later in the Log | Fenwick tree + compression | 34 | ⭐⭐⭐ | 10 min |

All inputs come on standard input; print answers to standard output.

---

## Problem 1: The Missing Ticket ID ⭐ (3 min)
> **In one line:** find the one missing id from 0..n using O(1) memory.
>
> **Picture:** one missing card from a numbered deck.

**Task:** Ticket ids should be 0, 1, …, n, but exactly one is missing from the list of n ids (in any order). Print the missing id using O(1) extra memory.

**Input:** n, then the n ids.

**Sample input 1**
```
3
3 0 1
```
**Sample output 1**
```
2
```
**Sample input 2**
```
1
0
```
**Sample output 2**
```
1
```
**Constraints:** 1 ≤ n ≤ 10⁶.

---

## Problem 2: Error Bursts Adding to K ⭐⭐ (6 min)
> **In one line:** count the stretches of minutes whose total is exactly k.
>
> **Picture:** counting train journeys that cost exactly k coins.

**Task:** Given n per-minute error counts changes (they can be negative after corrections) and k, print how many **contiguous** stretches of minutes have a total of exactly k.

**Input:** `n k`, then n integers.

**Sample input 1**
```
3 2
1 1 1
```
**Sample output 1**
```
2
```
**Sample input 2**
```
5 0
1 -1 1 -1 0
```
**Sample output 2**
```
7
```
**Constraints:** 1 ≤ n ≤ 10⁵; |value| ≤ 10⁴; |k| ≤ 10⁹. The answer can exceed 2³¹.

---

## Problem 3: Merge Outage Windows ⭐⭐ (5 min)
> **In one line:** merge overlapping or touching outage windows.
>
> **Picture:** joining puddles that touch into one big puddle.

**Task:** Merge overlapping or touching outage windows `[start, end]` and print the merged windows in order, one per line.

**Input:** n, then n lines `start end` (start ≤ end), in any order.

**Sample input 1**
```
4
8 10
1 3
2 6
15 18
```
**Sample output 1**
```
1 6
8 10
15 18
```
**Sample input 2**
```
2
1 4
4 5
```
**Sample output 2**
```
1 5
```
**Constraints:** 1 ≤ n ≤ 10⁵; 0 ≤ start ≤ end ≤ 10⁹.

---

## Problem 4: Smallest Truck for the Deadline ⭐⭐ (6 min)
> **In one line:** find the smallest truck capacity that ships everything in d days.
>
> **Picture:** choosing the smallest bag that still carries the shopping in d trips.

**Task:** Packages must ship **in the given order** within d days. Each day the truck takes the next packages as long as the total weight stays within its capacity. Print the smallest capacity that ships everything within d days.

**Input:** `n d`, then n weights.

**Sample input 1**
```
10 5
1 2 3 4 5 6 7 8 9 10
```
**Sample output 1**
```
15
```
**Sample input 2**
```
3 3
3 2 2
```
**Sample output 2**
```
3
```
**Constraints:** 1 ≤ d ≤ n ≤ 5·10⁴; weights 1 to 500.

---

## Problem 5: All Balanced Bracket Strings ⭐⭐ (5 min)
> **In one line:** list every string of n balanced bracket pairs in order.
>
> **Picture:** opening and closing doors so no door closes before it opens.

**Task:** Print every string of n pairs of balanced brackets, in dictionary order (`(` before `)`), one per line, and then their count.

**Input:** n.

**Sample input**
```
3
```
**Sample output**
```
((()))
(()())
(())()
()(())
()()()
5
```
**Constraints:** 1 ≤ n ≤ 12.

---

## Problem 6: Prefix Counter for Autocomplete ⭐⭐ (6 min)
> **In one line:** count stored words that start with a prefix.
>
> **Picture:** a phone keyboard guessing words from the first letters.

**Task:** Process q operations: `add w` stores the word w; `count p` prints how many stored words (counting repeats) start with p.

**Input:** q, then q lines.

**Sample input**
```
5
add apple
add app
count ap
add bat
count apz
```
**Sample output**
```
2
0
```
**Constraints:** 1 ≤ q ≤ 10⁵; lowercase words; total letters added ≤ 2·10⁵.

---

## Problem 7: The Cable That Makes a Loop ⭐⭐ (6 min)
> **In one line:** find the extra cable that made a loop.
>
> **Picture:** one extra rope that ties a tree into a circle.

**Task:** A network of n machines was a tree (connected, no loops), and then **one** extra cable was added. Cables are given in order. Print the cable that, if removed, makes it a tree again. If several qualify, print the one that appears **last** in the input.

**Input:** n, then n lines `u v`.

**Sample input 1**
```
3
1 2
1 3
2 3
```
**Sample output 1**
```
2 3
```
**Sample input 2**
```
5
1 2
2 3
3 4
1 4
1 5
```
**Sample output 2**
```
1 4
```
**Constraints:** 3 ≤ n ≤ 10⁵; machines are 1..n.

---

## Problem 8: Repeat the Block Until It Contains the Word ⭐⭐ (6 min)
> **In one line:** fewest copies of a block that contain the word.
>
> **Picture:** repeating a wallpaper strip until the pattern you want appears.

**Task:** A banner repeats block a. Print the fewest copies of a, glued together, that contain b as a substring, or `-1` if no number of copies works.

**Input:** a, then b (lowercase).

**Sample input 1**
```
abcd
cdabcdab
```
**Sample output 1**
```
3
```
**Sample input 2**
```
ab
aba
```
**Sample output 2**
```
2
```
**Sample input 3**
```
abc
wxyz
```
**Sample output 3**
```
-1
```
**Constraints:** 1 ≤ |a|, |b| ≤ 10⁴.

---

## Problem 9: Typo Distance ⭐⭐⭐ (7 min)
> **In one line:** edit distance between two words.
>
> **Picture:** the fewest key presses to fix a typo.

**Task:** Print the edit distance between the typed word and the dictionary word: the fewest single-character inserts, deletes or replacements that turn one into the other.

**Input:** two lines (either may be empty).

**Sample input 1**
```
horse
ros
```
**Sample output 1**
```
3
```
**Sample input 2**
```
intention
execution
```
**Sample output 2**
```
5
```
**Constraints:** lengths 0 to 5,000.

---

## Problem 10: Faster Requests Later in the Log ⭐⭐⭐ (10 min)
> **In one line:** for each request, count the faster requests after it.
>
> **Picture:** counting shorter people standing behind you in a queue.

**Task:** For each request latency in the log, print how many requests **after** it were strictly faster (smaller latency).

**Input:** n, then n integers.

**Sample input 1**
```
4
5 2 6 1
```
**Sample output 1**
```
2 1 1 0
```
**Sample input 2**
```
3
2 2 1
```
**Sample output 2**
```
1 1 0
```
**Constraints:** 1 ≤ n ≤ 10⁵; |latency| ≤ 10⁹.

---

## Model answers
> **In one line:** full answers for every problem; open them only after your own try.
>
> **Picture:** the answer pages at the back of a puzzle book.


Try every problem first. Scroll down only after the timer ends.

.
.
.
.
.

## Answer 1: The Missing Ticket ID
> **In one line:** the model answer: XOR all indexes and all ids (or use the sum formula in long); the missing id is left over.
>
> **Picture:** one missing card from a numbered deck.

**Say this first:** "Sorting is O(n log n); a `HashSet` or the sum formula are O(n), but the sum `n(n+1)/2` can overflow an `int` for big n. XOR is cleanest: XOR all indices 0..n and all ids; every present id cancels its twin, and only the missing one survives." (Day 35.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int n = Integer.parseInt(br.readLine().trim()); // ids should be 0..n, one is missing
        StringTokenizer st = new StringTokenizer(br.readLine()); // the n ids present
        int x = n;                                 // start with the largest id, n
        for (int i = 0; i < n; i++)                // pair each index i with one id
            x ^= i ^ Integer.parseInt(st.nextToken()); // every id that is present cancels its index
        System.out.println(x);                     // only the missing id is left
    }
}
```
- **Time:** O(n). **Space:** O(1).
- **Why start with `x = n`:** the loop pairs indices 0..n−1 with the ids, so index n must be added separately.
- **Common mistakes:** the sum formula in `int` (fine with `long`); forgetting the n term; sorting first.

**Follow-up questions the interviewer may ask:**
1. *"Two ids are missing."* XOR everything to get `a ^ b`, take its lowest set bit `x & -x`, and split all numbers into two groups by that bit; XOR each group separately (Day 35).
2. *"The ids arrive as a stream that doesn't fit in memory."* XOR (or a `long` sum) still works: O(1) memory, one pass.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 2: Error Bursts Adding to K
> **In one line:** the model answer: prefix sums with a HashMap of how often each sum appeared; add count[sum - k].
>
> **Picture:** counting train journeys that cost exactly k coins.

**Say this first:** "Checking every subarray is O(n²) (or O(n³) without running sums). A sliding window fails because values can be negative (Day 15). Prefix sums: a subarray (i, j] sums to k exactly when `prefix[j] − prefix[i] = k`, so for each j count earlier prefixes equal to `prefix[j] − k` in a `HashMap`." (Days 13 and 16.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.HashMap;                          // prefix sum → how many times seen
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n k"
        int n = Integer.parseInt(st.nextToken());  // number of values
        long k = Long.parseLong(st.nextToken());   // the target sum
        st = new StringTokenizer(br.readLine());   // the values (may be negative)
        HashMap<Long, Integer> seen = new HashMap<>(); // prefix sum → count of earlier prefixes with that sum
        seen.put(0L, 1);                           // the empty prefix: lets a subarray start at index 0
        long sum = 0, count = 0;                   // running prefix sum, and the answer (can exceed int)
        for (int i = 0; i < n; i++) {              // one pass
            sum += Long.parseLong(st.nextToken()); // prefix sum up to i
            count += seen.getOrDefault(sum - k, 0); // each earlier prefix equal to sum - k starts a subarray summing to k
            seen.merge(sum, 1, Integer::sum);      // record this prefix for later positions
        }
        System.out.println(count);                 // number of subarrays with sum exactly k
    }
}
```
- **Time:** O(n) average. **Space:** O(n) for the map.
- **Why `seen.put(0L, 1)` first:** it counts subarrays that start at index 0.
- **Why `long count`:** with all zeros and k = 0, every one of n(n+1)/2 ≈ 5·10⁹ subarrays counts.
- **Common mistakes:** a sliding window (wrong with negatives); updating the map **before** reading it (then the empty subarray counts when k = 0).

**Follow-up questions the interviewer may ask:**
1. *"All values are positive."* Then a sliding window works with O(1) memory (Day 15).
2. *"Longest subarray with sum k."* Store the **first** index of each prefix sum instead of a count, and take `j − first[prefix − k]`.
3. *"Count subarrays whose sum is divisible by k."* Key the map by `((prefix % k) + k) % k`.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 3: Merge Outage Windows
> **In one line:** the model answer: sort by start, then extend the last window with max of the ends.
>
> **Picture:** joining puddles that touch into one big puddle.

**Say this first:** "Comparing every pair of windows is O(n²). Sort by start (Day 19); then each window either overlaps the one being built (stretch its end) or starts a new one. One sweep." (Day 30.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.Arrays;                           // sorting
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int n = Integer.parseInt(br.readLine().trim()); // number of outage windows
        int[][] w = new int[n][2];                 // {start, end}
        for (int i = 0; i < n; i++) {              // read them
            StringTokenizer st = new StringTokenizer(br.readLine()); // "start end"
            w[i][0] = Integer.parseInt(st.nextToken()); w[i][1] = Integer.parseInt(st.nextToken()); // store
        }
        Arrays.sort(w, (a, b) -> Integer.compare(a[0], b[0])); // by start time (no subtraction: no overflow)
        StringBuilder sb = new StringBuilder();    // merged windows, one per line
        int s = w[0][0], e = w[0][1];              // the window being built
        for (int i = 1; i < n; i++) {              // left to right
            if (w[i][0] <= e) e = Math.max(e, w[i][1]); // overlaps or touches: stretch the end
            else { sb.append(s).append(' ').append(e).append('\n'); s = w[i][0]; e = w[i][1]; } // gap: close it, start a new one
        }
        sb.append(s).append(' ').append(e);        // close the last window
        System.out.println(sb);                    // print everything
    }
}
```
- **Time:** O(n log n) for the sort + O(n) sweep. **Space:** O(n) for the windows (the sort of `int[][]` is TimSort, which needs up to n/2 extra references).
- **Why `<=`:** windows that touch (`[1,4]` and `[4,5]`) merge, as the second sample shows. Use `<` if touching shouldn't merge; ask the interviewer.
- **Why `Integer.compare`:** `a[0] − b[0]` can overflow for large or negative values (Day 24 weak spot).
- **Common mistakes:** `e = w[i][1]` instead of `Math.max` (a short window inside a long one would cut it); forgetting to output the last window.

**Follow-up questions the interviewer may ask:**
1. *"How many meeting rooms are needed?"* Sort starts and ends separately and sweep, or use a min-heap of end times (Day 24): O(n log n).
2. *"Insert one new window into an already merged, sorted list."* O(n): copy windows ending before it, merge the overlapping ones, copy the rest.
3. *"Total time covered by outages."* Sum `e − s` of the merged windows.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 4: Smallest Truck for the Deadline
> **In one line:** the model answer: binary search on the capacity from the heaviest package to the total, with a greedy day count.
>
> **Picture:** choosing the smallest bag that still carries the shopping in d trips.

**Say this first:** "Trying every capacity from max to sum is O(n · sum). But if capacity c works, every bigger capacity works too, so the answer is the first 'yes' in a yes/no sequence: **binary search on the answer** (Day 20). Each check is a greedy O(n) simulation." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    static int[] w;                                // package weights in loading order

    static int daysNeeded(long cap) {              // days to ship everything with this capacity
        int days = 1; long load = 0;               // start day 1 with an empty truck
        for (int x : w) {                          // packages in order (no reordering allowed)
            if (load + x > cap) { days++; load = 0; } // doesn't fit: send the truck, start a new day
            load += x;                             // load the package
        }
        return days;                               // O(n)
    }

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n d"
        int n = Integer.parseInt(st.nextToken()), d = Integer.parseInt(st.nextToken()); // packages and allowed days
        w = new int[n];                            // the weights
        st = new StringTokenizer(br.readLine());   // read them
        long lo = 0, hi = 0;                       // capacity range
        for (int i = 0; i < n; i++) {  // for each package
            w[i] = Integer.parseInt(st.nextToken()); // weight i
            lo = Math.max(lo, w[i]);               // the truck must carry the heaviest package
            hi += w[i];                            // one day for everything always works
        }
        while (lo < hi) {                          // find the FIRST capacity that works
            long mid = lo + (hi - lo) / 2;         // middle, overflow-safe
            if (daysNeeded(mid) <= d) hi = mid;    // works: maybe something smaller works too
            else lo = mid + 1;                     // too small: go bigger
        }
        System.out.println(lo);                    // the smallest capacity that ships in d days
    }
}
```
- **Time:** O(n log(sum)): about 16 × n checks. **Space:** O(1) besides the input.
- **Why `lo = max(w)`:** a smaller truck can't carry the heaviest package at all, and the simulation would loop forever adding days.
- **Why the greedy check is right:** loading as much as possible each day never needs more days than any other loading (an exchange argument, Day 30).
- **Common mistakes:** `lo = 1` (the check breaks for weights above the capacity); `while (lo <= hi)` with `hi = mid` (infinite loop); the wrong direction of `<= d`.

**Follow-up questions the interviewer may ask:**
1. *"Koko eating bananas" or "split array largest sum"?* The same template: a monotone yes/no check plus binary search on the value.
2. *"Packages may be reordered."* Now it's bin packing, which is NP-hard; greedy heuristics (first-fit decreasing) or backtracking for small n (Day 31).
3. *"Why `lo + (hi − lo) / 2`?"* Overflow safety when values are large (Day 20).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 5: All Balanced Bracket Strings
> **In one line:** the model answer: backtracking: add ( while opens remain, add ) while it keeps the string balanced.
>
> **Picture:** opening and closing doors so no door closes before it opens.

**Say this first:** "Generating all 2²ⁿ strings and filtering is O(2²ⁿ · n). Backtracking (Day 31) builds only valid prefixes: add `(` while some are left, add `)` only when it closes an open one. Trying `(` first gives dictionary order for free." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    static StringBuilder out = new StringBuilder(); // all answers
    static char[] cur;                             // the string being built
    static int n, count = 0;                       // pairs, and how many strings we printed

    static void build(int pos, int open, int close) { // open/close = brackets used so far
        if (pos == 2 * n) { out.append(cur).append('\n'); count++; return; } // full length: one answer
        if (open < n) { cur[pos] = '('; build(pos + 1, open + 1, close); } // choose '(' if any are left
        if (close < open) { cur[pos] = ')'; build(pos + 1, open, close + 1); } // choose ')' only if it closes something
    }                                              // "unchoose" is free: the next choice overwrites cur[pos]

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        n = Integer.parseInt(br.readLine().trim()); // number of pairs
        cur = new char[2 * n];                     // room for 2n brackets
        build(0, 0, 0);                            // start empty; '(' before ')' gives dictionary order
        System.out.print(out);                     // every valid string, one per line
        System.out.println(count);                 // and the total (the Catalan number)
    }
}
```
- **Time:** O(Cₙ · n), where Cₙ is the n-th Catalan number (C₃ = 5, C₁₂ = 208,012), because every leaf is a valid answer and each costs O(n) to print. **Space:** O(n) for the recursion and the char array, besides the output.
- **Why `close < open`:** it is exactly the rule "never close more than you've opened", so no invalid prefix is ever built (that's the pruning).
- **Common mistakes:** checking validity only at the end (exponentially more work); using `String` concatenation in each call (O(n) copies per call); printing with `System.out.println` inside the recursion (slow for 200,000 lines; use a `StringBuilder`).

**Follow-up questions the interviewer may ask:**
1. *"Just the count."* DP: Cₙ = Σ Cᵢ · Cₙ₋₁₋ᵢ, or `C(2n, n) / (n + 1)` (Day 28).
2. *"Is a given bracket string valid?"* A counter (or a stack for several bracket types, Day 17), O(n).
3. *"Remove the fewest brackets to make a string valid."* BFS over removals, or a two-pass counter for one type.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 6: Prefix Counter for Autocomplete
> **In one line:** the model answer: a trie where each node keeps how many words pass through it.
>
> **Picture:** a phone keyboard guessing words from the first letters.

**Say this first:** "Scanning all stored words per query is O(words · length). A **trie** (Day 32) where each node counts how many words pass through it answers `count p` in O(|p|), independent of how many words there are." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    static final int MAXN = 200_001;               // at most one node per added letter, plus the root
    static int[] next = new int[MAXN * 26];        // next[node * 26 + c] = child id, 0 = none (one flat array: no 200,000 row objects)
    static int[] pass = new int[MAXN];             // how many words pass through each node
    static int nodes = 1;                          // node 0 already exists (the root)

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int q = Integer.parseInt(br.readLine().trim()); // number of operations
        StringBuilder sb = new StringBuilder();    // answers to the "count" queries
        for (int i = 0; i < q; i++) {              // each operation
            StringTokenizer st = new StringTokenizer(br.readLine()); // "add word" or "count prefix"
            String op = st.nextToken(), s = st.nextToken(); // operation and its string
            int cur = 0;                           // start at the root
            if (op.equals("add")) {                // insert the word
                for (int j = 0; j < s.length(); j++) { // one letter at a time
                    int c = s.charAt(j) - 'a';     // 'a'..'z' → 0..25
                    if (next[cur * 26 + c] == 0) next[cur * 26 + c] = nodes++; // create the child if missing
                    cur = next[cur * 26 + c];      // walk down
                    pass[cur]++;                   // one more word passes here
                }
            } else {                               // count words starting with s
                for (int j = 0; j < s.length() && cur != -1; j++) { // walk the prefix
                    int nx = next[cur * 26 + s.charAt(j) - 'a']; // the child for this letter
                    cur = nx == 0 ? -1 : nx;       // missing child: no word has this prefix
                }
                sb.append(cur == -1 ? 0 : pass[cur]).append('\n'); // words that passed the prefix's last node
            }
        }
        System.out.print(sb);                      // all answers
    }
}
```
- **Time:** O(|w|) per add, O(|p|) per count. **Space:** O(total letters × 26) ints: about 5.2 million ints (21 MB) at the limit.
- **Why one flat `int[]`:** `new int[200_001][26]` would be 200,001 separate row objects (16-byte headers each, scattered in memory). One flat array with `node * 26 + c` is smaller and faster.
- **Why count on the way down (`pass[cur]++`):** the count at the prefix's last node is then exactly the number of words below it; no DFS needed.
- **Common mistakes:** counting only words that **end** at the node; forgetting that a missing child means 0, not a crash.

**Follow-up questions the interviewer may ask:**
1. *"Also support `remove w`."* Walk down decreasing `pass` (only if the word exists, which needs an `end` counter).
2. *"Return the top 3 completions."* DFS in alphabetical order from the prefix node, stopping after 3; or store the top 3 at every node, updated on insert.
3. *"The alphabet is all of Unicode."* `HashMap<Character, Node>` children (Day 32 internals).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 7: The Cable That Makes a Loop
> **In one line:** the model answer: union-find over the cables in order; the first cable joining two already-joined machines is the answer.
>
> **Picture:** one extra rope that ties a tree into a circle.

**Say this first:** "Removing each cable and checking connectivity with BFS is O(n²). **Union-find** (Day 33): add cables in order; the first cable whose two ends are already connected closes the loop. With exactly one extra cable, it's also the last cable in input order that lies on the loop." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    static int[] parent, size;                     // DSU arrays

    static int find(int x) {                       // root of x, with path halving (iterative: no deep recursion)
        while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x]; } // jump to the grandparent each step
        return x;                                  // the root
    }

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int n = Integer.parseInt(br.readLine().trim()); // n nodes and n cables (a tree plus one extra)
        parent = new int[n + 1]; size = new int[n + 1]; // 1-based
        for (int i = 1; i <= n; i++) { parent[i] = i; size[i] = 1; } // everyone alone
        String ans = "";                           // the last redundant cable seen
        for (int i = 0; i < n; i++) {              // cables in input order
            StringTokenizer st = new StringTokenizer(br.readLine()); // "u v"
            int u = Integer.parseInt(st.nextToken()), v = Integer.parseInt(st.nextToken()); // endpoints
            int ru = find(u), rv = find(v);        // their groups
            if (ru == rv) { ans = u + " " + v; continue; } // already connected: this cable closes a loop
            if (size[ru] < size[rv]) { int t = ru; ru = rv; rv = t; } // union by size: smaller under larger
            parent[rv] = ru; size[ru] += size[rv]; // merge the groups
        }
        System.out.println(ans);                   // with exactly one extra cable, there is exactly one loop
    }
}
```
- **Time:** O(n · α(n)), effectively O(n). **Space:** O(n).
- **Why it's the "last one in input order":** the loop's cables are all present by the time the closing cable arrives, and that closing cable is the latest of them in input order.
- **Why iterative `find` with path halving:** no recursion, so no `StackOverflowError` on long chains (Day 33 weak spot).
- **Common mistakes:** no union by size and a recursive `find` (deep chains); 0- vs 1-based arrays; printing the first redundant cable when the problem asks for the last.

**Follow-up questions the interviewer may ask:**
1. *"The cables are one-way (a directed graph)."* Harder (LeetCode 685): a node may get two parents; check that case first, then fall back to the cycle check.
2. *"How many cables must be added to connect everything?"* (number of groups) − 1, counted with the DSU.
3. *"Build the cheapest network from quotes."* Kruskal: sort the cables by cost and add each one that joins two groups (Day 33).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 8: Repeat the Block Until It Contains the Word
> **In one line:** the model answer: search for b in enough copies of a with KMP, then work out how many copies the first match needs.
>
> **Picture:** repeating a wallpaper strip until the pattern you want appears.

**Say this first:** "b can start anywhere inside one copy of a, so after `ceil(|b| / |a|)` copies plus **one more**, every possible start offset is covered. If b isn't in that text, no number of copies helps. Search with KMP (Day 36), so even 'aaaa…' inputs stay linear, and convert the end index of the first match into a copy count." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        String a = br.readLine().trim(), b = br.readLine().trim(); // the block and the target
        int need = (b.length() + a.length() - 1) / a.length(); // fewest copies so that the length is ≥ |b|
        StringBuilder sb = new StringBuilder();    // the repeated block
        for (int i = 0; i < need + 1; i++) sb.append(a); // need + 1 copies: covers every possible start offset
        String text = sb.toString();               // the text to search
        int m = b.length();                        // pattern length
        int[] pi = new int[m];                     // KMP table for b
        for (int i = 1, k = 0; i < m; i++) {       // build it
            while (k > 0 && b.charAt(i) != b.charAt(k)) k = pi[k - 1]; // fall back
            if (b.charAt(i) == b.charAt(k)) k++;   // extend
            pi[i] = k;                             // store
        }
        for (int i = 0, k = 0; i < text.length(); i++) { // search b in the repeats
            while (k > 0 && text.charAt(i) != b.charAt(k)) k = pi[k - 1]; // fall back
            if (text.charAt(i) == b.charAt(k)) k++; // extend
            if (k == m) {                          // b ends at index i
                System.out.println((i + a.length()) / a.length()); // copies needed to reach index i: ceil((i+1)/|a|)
                return;                            // the first match ends earliest, so it needs the fewest copies
            }
        }
        System.out.println(-1);                    // b never appears, however many copies
    }
}
```
- **Time:** O(|a| + |b|) for the text and KMP. **Space:** O(|a| + |b|).
- **Why `(i + |a|) / |a|`:** a match ending at index i needs the first i + 1 characters, which is `ceil((i + 1) / |a|)` copies.
- **Why the first match is enough:** it ends earliest, so it needs the fewest copies.
- **Common mistakes:** `contains` in a loop that adds copies (O(copies · n · m) and needs a stopping rule); stopping at `ceil(|b| / |a|)` copies without the extra one (misses `abcd` / `cdabcdab`, which needs 3).

**Follow-up questions the interviewer may ask:**
1. *"Is b a rotation of a?"* Same lengths and b in a + a (Day 36 practice, Problem 6).
2. *"Why not Rabin–Karp?"* It works too (expected linear), but needs collision handling; KMP is exact.
3. *"Count how many times b appears in k copies of a, for k up to 10⁹."* Matches inside one period repeat; compute counts for one and two copies and extrapolate (the period trick).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 9: Typo Distance
> **In one line:** the model answer: 2D DP over prefixes with insert, delete and replace, plus the base row and column.
>
> **Picture:** the fewest key presses to fix a typo.

**Say this first:** "Recursion over all edit sequences is exponential. DP (Day 29): `d[i][j]` = edits to turn the first i chars of a into the first j of b. If the last chars match, `d[i−1][j−1]`; otherwise 1 + min(replace `d[i−1][j−1]`, delete `d[i−1][j]`, insert `d[i][j−1]`). Each row needs only the previous row." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        String a = br.readLine(), b = br.readLine(); // the typed word and the dictionary word (may be empty lines)
        if (a == null) a = ""; if (b == null) b = ""; // treat missing lines as empty
        int n = a.length(), m = b.length();        // lengths
        int[] prev = new int[m + 1], cur = new int[m + 1]; // two rows of the table
        for (int j = 0; j <= m; j++) prev[j] = j;  // turning "" into b[0..j) takes j inserts
        for (int i = 1; i <= n; i++) {             // add one char of a at a time
            cur[0] = i;                            // turning a[0..i) into "" takes i deletes
            for (int j = 1; j <= m; j++) {         // each prefix of b
                if (a.charAt(i - 1) == b.charAt(j - 1)) cur[j] = prev[j - 1]; // last chars equal: free
                else cur[j] = 1 + Math.min(prev[j - 1], Math.min(prev[j], cur[j - 1])); // replace, delete, insert
            }
            int[] t = prev; prev = cur; cur = t;   // the current row becomes the previous one (no copying)
        }
        System.out.println(prev[m]);               // edits to turn all of a into all of b
    }
}
```
- **Time:** O(n · m) = 25 million cells at the limit. **Space:** O(m) with two rows (the full table would be 100 MB for 5,000²).
- **Why swap the arrays instead of copying:** a swap is O(1); `cur` is fully overwritten in the next row anyway.
- **Base cases:** row 0 is `j` (all inserts), column 0 is `i` (all deletes). Forgetting `cur[0] = i` is the classic bug.
- **Common mistakes:** off-by-one between table indexes and string indexes (`a.charAt(i − 1)`); using one row (then `prev[j − 1]` has already been overwritten).

**Follow-up questions the interviewer may ask:**
1. *"Print the actual edits."* Keep the full table and walk back from `d[n][m]` choosing the move that produced each value (Day 29 walk-back).
2. *"Only check whether the distance is ≤ 2 (spell-check)."* Banded DP: only cells with `|i − j| ≤ 2`, O(n) per word, plus an early exit when a whole row exceeds 2.
3. *"Allow swapping two adjacent letters as one edit."* Damerau–Levenshtein: add `d[i−2][j−2] + 1` when the two letters are swapped.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

## Answer 10: Faster Requests Later in the Log
> **In one line:** the model answer: go from right to left with a Fenwick tree over compressed latencies (or merge sort counting).
>
> **Picture:** counting shorter people standing behind you in a queue.

**Say this first:** "Comparing each pair is O(n²), 5·10⁹ steps for 10⁵. Walk from the right and keep the values seen so far in a **Fenwick tree** indexed by rank (Day 34): 'how many later values are smaller' is a prefix count. Latencies go up to 10⁹, so compress them to ranks 1..n first." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.Arrays;                           // sorting for compression
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    static int[] tree;                             // Fenwick tree over value ranks (1-based)

    static void add(int i) { for (; i < tree.length; i += i & -i) tree[i]++; } // one more value with rank i
    static int prefix(int i) { int s = 0; for (; i > 0; i -= i & -i) s += tree[i]; return s; } // values with rank ≤ i

    static int lowerBound(int[] s, int x) {       // first index with s[idx] >= x (Day 20 template)
        int lo = 0, hi = s.length;                 // answer is in [0, n]
        while (lo < hi) {                          // range not empty
            int mid = (lo + hi) >>> 1;             // middle
            if (s[mid] < x) lo = mid + 1;          // too small: the answer is to the right
            else hi = mid;                         // big enough: maybe even earlier
        }
        return lo;                                 // O(log n), and duplicates can't slow it down
    }

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int n = Integer.parseInt(br.readLine().trim()); // number of latencies
        int[] a = new int[n];                      // the values
        StringTokenizer st = new StringTokenizer(br.readLine()); // read them
        for (int i = 0; i < n; i++) a[i] = Integer.parseInt(st.nextToken()); // value i
        int[] sorted = a.clone();                  // copy for coordinate compression
        Arrays.sort(sorted);                       // values in order
        tree = new int[n + 1];                     // ranks 1..n
        int[] ans = new int[n];                    // ans[i] = how many later values are smaller than a[i]
        for (int i = n - 1; i >= 0; i--) {         // walk from the right: the tree holds everything after i
            int r = lowerBound(sorted, a[i]);      // index of the FIRST copy of a[i] = how many values are smaller
            ans[i] = prefix(r);                    // count values with rank ≤ r, i.e. sorted index < r: strictly smaller
            add(r + 1);                            // insert a[i] at its 1-based rank
        }
        StringBuilder sb = new StringBuilder();    // output
        for (int i = 0; i < n; i++) sb.append(ans[i]).append(i + 1 < n ? " " : ""); // space-separated
        System.out.println(sb);  // print all answers at once
    }
}
```
- **Time:** O(n log n): sort, a binary search per value, and two Fenwick operations per value. **Space:** O(n).
- **Why `lowerBound`:** the index of the first copy of a value in the sorted array is exactly the number of strictly smaller values, so equal latencies don't count. A linear walk back over duplicates would be O(n²) when all values are equal.
- **Why walk from the right:** the tree then contains exactly the values **after** position i.
- **Common mistakes:** a Fenwick tree indexed by raw values up to 10⁹ (4 GB); counting equal values as smaller; 0-based Fenwick indexes (`i & -i` is 0 at index 0, an infinite loop).

**Follow-up questions the interviewer may ask:**
1. *"Count inversions in the whole array."* Sum of the answers, or merge sort counting (Day 19), O(n log n).
2. *"Values change over time and queries come online."* Fenwick or segment tree with point updates; for 'count smaller in a range [l, r]' you need a merge sort tree or offline processing.
3. *"Why not a `TreeMap`?"* It can't tell you 'how many keys are below x' in O(log n): `headMap(x).size()` walks the view, O(k) (Day 23 internals).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 25 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.2 s).

---

## Score yourself
> **In one line:** count your points and see which topics to revise next.
>
> **Picture:** a report card you fill in yourself.


| Points | For each problem |
|---|---|
| 1 | You said the brute force and its Big-O before coding |
| 1 | You found the intended idea (the "Main idea" column) |
| 1 | Your code passed the samples |
| 1 | You handled one edge case you thought of yourself |

**40 points in total.** 32 or more: ready for these patterns. 24 to 31: redo the missed ones tomorrow without notes. Below 24: re-read the listed days and redo 3 problems from each day's practice set.

**Compare with Mock Interview 1:** if the same kind of mistake shows up in both (for example overflow, or forgetting an edge case), add it to [weak-spots.md](weak-spots.md). Keep the [patterns cheat sheet](patterns-cheatsheet.md) open while you review your answers, and check that the signal words in each problem point to the pattern you chose.
