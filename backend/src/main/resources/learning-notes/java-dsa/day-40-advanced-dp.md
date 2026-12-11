# Day 40: Advanced DP Patterns (LIS in O(n log n), interval DP, bitmask DP, DP on trees)

## 1. Simple explanation
> **In one line:** four advanced DP shapes: LIS with binary search, interval DP, bitmask DP and DP on trees.
>
> **Picture:** four special-purpose kitchen gadgets: each makes one kind of dish much faster.

Days 28 and 29 taught the DP recipe: **define a state, write how it is built from smaller states, fill a table in the right order**. Today is about four "shapes" of state that come up again and again in interviews and real systems. Once you recognise the shape, the recurrence almost writes itself.

| Shape | The state is… | Child-level picture |
|---|---|---|
| **LIS (longest increasing subsequence)** | "the best sequence ending here", sped up to O(n log n) | Piles of cards: each new card goes on the leftmost pile whose top is bigger or equal; the number of piles is the answer |
| **Interval DP** | a range `[i, j]` of the input | To cut a long chocolate bar in the cheapest way, first decide the **last** cut; then each side is a smaller bar |
| **Bitmask DP** | a **set** of items, stored as the bits of a number (Day 35) | A row of light switches showing who is already done |
| **DP on trees** | a node and its subtree, sometimes with a small flag | Each manager reports one or two numbers up to their boss; the CEO combines them |

Where you meet it at work:
- **LIS:** version and dependency ordering, "longest chain of compatible upgrades", diffing tools (LCS reduces to LIS when values are distinct), and patience sorting.
- **Interval DP:** query optimisers choosing the order to join tables (the matrix-chain problem with tables instead of matrices), optimal binary search trees, parsing (CYK algorithm), merging files at the lowest cost.
- **Bitmask DP:** assigning a few people to a few tasks, routing a delivery van through up to ~20 stops, choosing a smallest team covering all skills, test-matrix coverage.
- **Tree DP:** org charts ("invite people to a party so no one is with their direct boss"), file-system sizes, network trees (place the fewest monitors so every link is watched), and "sum of distances from every node" in rerooting form.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Subsequence** | Items picked in order, not necessarily next to each other ("2, 5, 7" from "2, 9, 5, 1, 7") |
| **LIS** | The longest subsequence where each item is bigger than the one before |
| **`tails[k]`** | The smallest possible last value of an increasing subsequence of length k + 1 |
| **Lower bound** | The first index whose value is ≥ x in a sorted array |
| **Interval DP** | `dp[i][j]` built from `dp[i][k]` and `dp[k+1][j]`; filled by increasing length |
| **Split point k** | Where the last operation divides the range |
| **Bitmask** | An `int` whose bit i says "item i is in the set" (Day 35) |
| **Submask** | A set contained in another: `sub & mask == sub` |
| **Tree DP** | Values for a node computed from its children's values, bottom-up |
| **Rerooting** | A second, top-down pass that turns "answer for the root" into "answer for every node" |
| **tails array** | tails[k] = the smallest ending value among increasing subsequences of length k + 1 (example: for [2, 5, 3]: tails = [2, 3]) |
| **Meet in the middle** | Split n items into two halves, enumerate each (2^(n/2)), then combine (example: subset sum with n = 40) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Patience sorting** | Dealing cards into piles, each card on the leftmost pile whose top is not smaller | 3, 4, 1 → piles [3, 1] and [4]: 2 piles = LIS length 2 |
| **Upper bound** | The first index whose value is **>** x in a sorted array | in [1, 3, 3, 7], the upper bound of 3 is index 3 |
| **Insertion point** | Where x would go to keep the array sorted | 5 in [1, 3, 3, 7] goes at index 3 |
| **Parent array** | For each element, the index of the element before it in the best chain | parent[7] = 5 means "18 came after 7" |
| **Matrix chain** | Multiplying several matrices in a row; the bracket order changes the cost, not the result | (A × B) × C vs A × (B × C) |
| **Padding** | Adding fake values at the ends so edge cases look like the middle | balloons [3, 1, 5] become [1, 3, 1, 5, 1] |
| **Popcount** | How many bits are 1 in a number | popcount(1011₂) = 3 |
| **Pre-order / post-order** | Visit a parent before its children / after its children | a manager before / after their team |
| **`StackOverflowError`** | Java ran out of space for nested method calls | recursion 10⁵ deep on a path |
| **Dilworth's theorem** | The fewest "never going up" piles needed equals the longest strictly increasing subsequence | [3, 1, 2] needs 2 piles, LIS is 2 |
| **Hungarian algorithm** | A faster O(n³) way to solve the assignment problem for big n | 100 workers, 100 jobs |
| **Heuristic** | A quick rule that gives a good answer, not always the best | "go to the nearest stop next" |
| **Meet in the middle** | Solve two halves separately, then combine | 2 × 2²⁰ instead of 2⁴⁰ |
| **Memo** | A table of answers already computed, so each state is solved once | `gridPaths(3, 4)` stored in a map |

## 3. LIS: from O(n²) to O(n log n)
> **In one line:** keep `tails[len]` = the smallest possible ending value of an increasing run of each length, and binary search where each value goes.
>
> **Picture:** piles of cards in patience: each card goes on the leftmost pile whose top card is not smaller, and the number of piles is the answer.

**O(n²) DP:** `dp[i]` = length of the longest increasing subsequence ending at i = 1 + max `dp[j]` over j < i with `a[j] < a[i]`.

**O(n log n) idea:** keep `tails`, where `tails[k]` is the **smallest** value that can end an increasing subsequence of length k + 1. Smaller tails are always better (they leave more room for future numbers), and `tails` stays sorted. For each new x:
- if x is bigger than every tail, it **extends** the longest sequence (append);
- otherwise it **replaces** the first tail ≥ x (that length now has a smaller ending).

```java
import java.util.Arrays;                           // binarySearch, printing

public class LIS {  // the whole program: LIS
    // O(n²) DP: dp[i] = length of the longest increasing subsequence ENDING at i
    static int slow(int[] a) {  // helper slow(int[] a)
        int n = a.length, best = 0;                // size, answer
        int[] dp = new int[n];                     // one value per position
        for (int i = 0; i < n; i++) {              // every end position
            dp[i] = 1;                             // a[i] alone
            for (int j = 0; j < i; j++)            // every earlier position
                if (a[j] < a[i]) dp[i] = Math.max(dp[i], dp[j] + 1); // extend a sequence ending at j
            best = Math.max(best, dp[i]);          // best over all ends
        }
        return best;                               // O(n²)
    }

    // O(n log n) "patience" method: tails[len-1] = smallest possible LAST value of an increasing subsequence of length len
    static int fast(int[] a) {  // helper fast(int[] a)
        int[] tails = new int[a.length];           // tails is always sorted (strictly increasing)
        int len = 0;                               // how many lengths we can reach so far
        for (int x : a) {                          // each number once
            int lo = 0, hi = len;                  // find the first tail >= x (lower bound) in tails[0..len)
            while (lo < hi) {                      // Day 20 binary search
                int mid = (lo + hi) >>> 1;         // middle
                if (tails[mid] < x) lo = mid + 1;  // too small: go right
                else hi = mid;                     // could be the spot: go left
            }
            tails[lo] = x;                         // x replaces that tail (a smaller end is always better)...
            if (lo == len) len++;                  // ...or extends the longest sequence by one
        }
        return len;                                // tails itself is NOT a valid subsequence, only its length is right
    }

    // Same method, but also rebuild one longest subsequence: remember WHICH index sits in each tail, and each element's parent
    static int[] rebuild(int[] a) {  // returns one real longest increasing subsequence
        int n = a.length, len = 0;                 // size, current longest
        int[] tailIdx = new int[n];                // tailIdx[k] = index in a of the tail for length k + 1
        int[] parent = new int[n];                 // parent[i] = previous index in the best sequence ending at i
        for (int i = 0; i < n; i++) {              // each number
            int lo = 0, hi = len;                  // lower bound over the tail VALUES a[tailIdx[..]]
            while (lo < hi) {  // binary search until the range is empty
                int mid = (lo + hi) >>> 1;  // split point (the unsigned shift never goes negative)
                if (a[tailIdx[mid]] < a[i]) lo = mid + 1; else hi = mid;  // compare the tail VALUE, keep the first one >= a[i]
            }
            parent[i] = lo > 0 ? tailIdx[lo - 1] : -1; // a[i] extends the best sequence of length lo
            tailIdx[lo] = i;                       // a[i] is now the tail for length lo + 1
            if (lo == len) len++;                  // longer than ever before
        }
        int[] seq = new int[len];                  // walk parents back from the last tail
        for (int k = len - 1, i = tailIdx[len - 1]; k >= 0; k--, i = parent[i]) seq[k] = a[i];  // fill from the back, following parents
        return seq;                                // one valid longest increasing subsequence
    }

    public static void main(String[] args) {  // the program starts here
        int[] a = {10, 9, 2, 5, 3, 7, 101, 18};    // LeetCode 300 example
        System.out.println(slow(a) + " " + fast(a)); // 4 4
        System.out.println(Arrays.toString(rebuild(a))); // [2, 3, 7, 18]
        java.util.Random rnd = new java.util.Random(3); // timing
        int n = 30_000;                            // 30,000 random numbers
        int[] big = new int[n];  // big: one int per item, all 0 at first
        for (int i = 0; i < n; i++) big[i] = rnd.nextInt(1_000_000_000);  // random values up to 10⁹
        long t0 = System.nanoTime(); int s = slow(big); long t1 = System.nanoTime();  // time the O(n²) version
        int f = fast(big); long t2 = System.nanoTime();  // time the O(n log n) version
        System.out.println((s == f) + " slow ms: " + (t1 - t0) / 1_000_000 + ", fast ms: " + (t2 - t1) / 1_000_000);  // same answer, very different times
    }
}
```
**Output (measured on the box, JDK 21):**
```
4 4
[2, 3, 7, 18]
true slow ms: 1372, fast ms: 2
```
With 10⁵ numbers, the O(n²) version took **13.8 seconds**; the O(n log n) version took 19 ms.

**Trace on `{10, 9, 2, 5, 3, 7, 101, 18}`:**

| x | First tail ≥ x | tails after |
|---|---|---|
| 10 | none → append | [10] |
| 9 | 10 → replace | [9] |
| 2 | 9 → replace | [2] |
| 5 | none → append | [2, 5] |
| 3 | 5 → replace | [2, 3] |
| 7 | none → append | [2, 3, 7] |
| 101 | none → append | [2, 3, 7, 101] |
| 18 | 101 → replace | [2, 3, 7, 18] |

- **Time:** O(n log n). **Space:** O(n).
- **`tails` is not the answer sequence.** Only its length is guaranteed. To print a real LIS, store the **index** in each tail and a `parent` for every element (`rebuild` above).
- **Strict vs non-strict:** "strictly increasing" uses lower bound (first tail **≥** x). "Non-decreasing" uses upper bound (first tail **>** x).
- **Variants:** longest decreasing (negate the values); Russian-doll envelopes (LeetCode 354: sort by width ascending and height **descending**, then LIS on heights); fewest non-increasing piles to cover a sequence = LIS length (Dilworth's theorem); "minimum deletions to make it sorted" = n − LIS.

**Dry run: `[10, 9, 2, 5, 3, 7, 101, 18]` with tails** (strictly increasing: replace the first tail ≥ x)

| x | Position (first tail ≥ x) | tails after | LIS length so far |
|---|---|---|---|
| 10 | 0 (empty) | [10] | 1 |
| 9 | 0 | [9] | 1 |
| 2 | 0 | [2] | 1 |
| 5 | 1 (append) | [2, 5] | 2 |
| 3 | 1 | [2, 3] | 2 |
| 7 | 2 (append) | [2, 3, 7] | 3 |
| 101 | 3 (append) | [2, 3, 7, 101] | 4 |
| 18 | 3 | [2, 3, 7, 18] | **4** |

Here `tails` happens to be a real LIS ([2, 3, 7, 18]), but in general it is not. To print one, store parent indexes.

## 4. Interval DP: decide the last step on a range
> **In one line:** dp[i][j] = the best answer for the range i..j, built by choosing the last split or step inside it; fill by length.
>
> **Picture:** cutting a log into pieces: the cost depends on which cut you make last.

**Pattern:** the answer for a range `[i, j]` comes from splitting it at some k into `[i, k]` and `[k+1, j]` plus the cost of the final step. Because a range depends on **shorter** ranges, fill the table **by length**: all ranges of length 2, then 3, and so on.

**Matrix-chain multiplication:** multiplying a (p × q) matrix by a (q × r) matrix costs p·q·r. The final answer is the same in any bracket order, but the cost isn't.

```java
public class MatrixChain {  // the whole program: MatrixChain
    static long[][] dp;                            // dp[i][j] = cheapest way to multiply matrices i..j
    static int[][] cut;                            // cut[i][j] = where the LAST multiplication splits i..j

    // Matrix i has size dims[i] x dims[i+1]; multiplying (p x q) by (q x r) costs p*q*r
    static long solve(int[] dims) {  // helper solve(int[] dims)
        int n = dims.length - 1;                   // number of matrices
        dp = new long[n][n]; cut = new int[n][n];  // tables (dp[i][i] = 0: one matrix costs nothing)
        for (int len = 2; len <= n; len++) {       // INTERVAL DP: solve short ranges before long ones
            for (int i = 0; i + len - 1 < n; i++) { // every range of this length
                int j = i + len - 1;               // its right end
                dp[i][j] = Long.MAX_VALUE;         // not solved yet
                for (int k = i; k < j; k++) {      // try every split: (i..k) times (k+1..j)
                    long cost = dp[i][k] + dp[k + 1][j] + (long) dims[i] * dims[k + 1] * dims[j + 1]; // both halves + final multiply
                    if (cost < dp[i][j]) { dp[i][j] = cost; cut[i][j] = k; } // keep the best split
                }
            }
        }
        return dp[0][n - 1];                       // the whole chain
    }

    static String order(int i, int j) {            // rebuild the brackets from cut[][]
        if (i == j) return "M" + (i + 1);          // a single matrix
        int k = cut[i][j];                         // best split
        return "(" + order(i, k) + " x " + order(k + 1, j) + ")"; // left part times right part
    }

    public static void main(String[] args) {  // the program starts here
        int[] dims = {10, 30, 5, 60};              // M1: 10x30, M2: 30x5, M3: 5x60
        System.out.println(solve(dims) + " " + order(0, 2)); // 4500 ((M1 x M2) x M3)
        // (M1 x M2) costs 10*30*5 = 1500, then x M3 costs 10*5*60 = 3000: total 4500
        // M1 x (M2 x M3) would cost 30*5*60 + 10*30*60 = 27000: six times more
        int[] dims2 = {40, 20, 30, 10, 30};        // four matrices
        System.out.println(solve(dims2) + " " + order(0, 3)); // 26000 ((M1 x (M2 x M3)) x M4)
    }
}
```
**Output:**
```
4500 ((M1 x M2) x M3)
26000 ((M1 x (M2 x M3)) x M4)
```
- **Time:** O(n³) (n² ranges × n splits). **Space:** O(n²).
- **Why loop by length:** `dp[i][k]` and `dp[k+1][j]` are shorter than `[i, j]`, so they are already final. Looping `i` from 0 upward with `j` inside would read unfinished cells. (Looping i **downward** and j upward also works.)
- **Same skeleton:** burst balloons (LeetCode 312: choose the **last** balloon to burst in the range), minimum cost to cut a stick (1547), merge stones (1000), palindrome partitioning by ranges, optimal BST, "remove boxes"-style games, and two-player "take from either end" games (Day 29's optimal play).
- **The "last step" trick:** if choosing the **first** step makes the two sides depend on each other (bursting a balloon changes its neighbours), choose the **last** step instead: then the two sides are independent.

## 5. Bitmask DP: the state is a set
> **In one line:** the state includes a bitmask of which items are used: 2ⁿ states, so it is only for n up to about 20.
>
> **Picture:** a delivery route with a checklist of visited houses stored as ticks.

**Pattern:** with n ≤ about 20 items, a set of items is an `int` mask from 0 to 2ⁿ − 1, and `dp[mask]` = the best answer for exactly that set. Sub-states are masks with one bit fewer, which are **smaller numbers**, so a plain `for (mask = 0; mask < 1 << n; mask++)` visits them first.

Day 35 used this for the shortest route visiting every place (`dp[mask][last]`). Here is a different flavour where the state stores a **pair**: the elevator problem (CSES 1653). n people with weights; the elevator carries at most X. What's the fewest rides?

```java
import java.util.Arrays;                           // fill

public class Elevator {  // the whole program: Elevator
    // n people with weights w, elevator limit X: the fewest rides to take everyone up
    static int rides(int[] w, int limit) {  // helper rides(int[] w, int limit)
        int n = w.length;                          // people (n <= 20)
        int[] ride = new int[1 << n];              // ride[mask] = fewest rides for the people in mask
        int[] last = new int[1 << n];              // last[mask] = weight in the last (open) ride, as small as possible
        Arrays.fill(ride, Integer.MAX_VALUE);      // unknown
        ride[0] = 1; last[0] = 0;                  // nobody yet: one empty ride open
        for (int mask = 1; mask < (1 << n); mask++) { // every group, in increasing order (sub-groups come first)
            for (int p = 0; p < n; p++) {          // who entered LAST?
                if ((mask & (1 << p)) == 0) continue; // p must be in the group
                int prev = mask ^ (1 << p);        // the group before p joined
                int r = ride[prev], l = last[prev]; // its best state
                if (l + w[p] <= limit) l += w[p];  // p fits in the open ride
                else { r++; l = w[p]; }            // p starts a new ride
                if (r < ride[mask] || (r == ride[mask] && l < last[mask])) { ride[mask] = r; last[mask] = l; } // keep the best pair
            }
        }
        return ride[(1 << n) - 1];                 // everyone
    }

    static int brute(int[] w, int limit) {         // check: try every order of people (n! orders, small n only)
        return perm(w, limit, 0, new boolean[w.length], 1, 0);  // nobody placed, one empty ride open
    }
    static int perm(int[] w, int limit, int done, boolean[] used, int r, int l) {  // helper perm(int[] w, int limit, int done, boolean[] used, int r, int l)
        if (done == w.length) return r;            // everyone placed
        int best = Integer.MAX_VALUE;              // best over all next people
        for (int p = 0; p < w.length; p++) if (!used[p]) { // choose who goes next
            used[p] = true;                        // place p
            best = Math.min(best, l + w[p] <= limit ? perm(w, limit, done + 1, used, r, l + w[p]) : perm(w, limit, done + 1, used, r + 1, w[p]));  // p fits in the open ride, or starts a new one
            used[p] = false;                       // undo
        }
        return best;  // the result
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(rides(new int[]{4, 8, 6, 1}, 10)); // 2 (4+6 and 8+1)
        java.util.Random rnd = new java.util.Random(5); // random cross-check
        for (int t = 0; t < 300; t++) {            // 300 random cases
            int n = 1 + rnd.nextInt(7), lim = 10 + rnd.nextInt(10); // up to 7 people
            int[] w = new int[n];  // w: one int per item, all 0 at first
            for (int i = 0; i < n; i++) w[i] = 1 + rnd.nextInt(lim); // each fits alone
            if (rides(w, lim) != brute(w, lim)) System.out.println("MISMATCH"); // never printed
        }
        System.out.println("300 random cases agree");  // reached only if no MISMATCH was printed
        int[] big = new int[20]; for (int i = 0; i < 20; i++) big[i] = 1 + rnd.nextInt(1000); // 20 people
        long t0 = System.nanoTime(); int r = rides(big, 1000); long t1 = System.nanoTime();  // time the 2²⁰-state DP
        System.out.println("n = 20: " + r + " rides, ms: " + (t1 - t0) / 1_000_000); // 2²⁰ x 20 = 2 x 10⁷ steps
    }
}
```
**Output (measured):**
```
2
300 random cases agree
n = 20: 12 rides, ms: 96
```
- **State:** `(rides, weight in the last ride)` for each set, compared as a pair: fewer rides first, then a lighter last ride.
- **Time:** O(2ⁿ · n). **Space:** O(2ⁿ). n = 20 is 2 × 10⁷ steps (96 ms); n = 25 would be 8 × 10⁸, and n = 30 needs 8 GB of memory (two `int` arrays of 2³⁰ cells, 4 GB each), so the n ≤ 20 limit in a problem is a strong hint for bitmask DP.
- **Enumerating submasks:** `for (int s = mask; s > 0; s = (s - 1) & mask)` visits every non-empty submask. Doing this for every mask costs O(3ⁿ) in total (each item is in s, in mask but not s, or outside mask). That's the tool for "split a set into groups" DPs, n ≤ about 16.
- **Common bitmask DPs:** assignment (`dp[mask]` = cheapest way to give the first popcount(mask) jobs to the workers in mask), travelling salesman, smallest sufficient team (1125), partition into k equal-sum subsets (698), counting Hamiltonian paths, and "broken profile" tilings of a grid.

## 6. DP on trees: children report to their parent
> **In one line:** each node combines its children's answers in a post-order pass (and rerooting moves the root in O(n)).
>
> **Picture:** every team lead collects reports from their team before reporting upwards.

**Pattern:** compute values for each node from its children. Do it with a DFS in post-order (children first), or, to avoid recursion depth problems, record a visit order with a stack and then process it **in reverse**: every child comes after its parent in the order, so reversing finishes children first.

Two classic examples:
1. **Take or skip (House Robber III, "party with no direct boss"):** for each node keep two numbers: the best for its subtree if it's **taken** and if it's **skipped**. A taken node forces its children to be skipped; a skipped node lets each child choose.
2. **Rerooting (sum of distances to every node, LeetCode 834):** one bottom-up pass computes subtree sizes and the answer for the root. A second, top-down pass moves the root from a parent p to a child v: the `size[v]` nodes in v's subtree get one step closer and the other `n − size[v]` get one step further, so `ans[v] = ans[p] − size[v] + (n − size[v])`.

```java
import java.util.ArrayList;                        // adjacency lists
import java.util.Arrays;                           // printing
import java.util.List;                             // list type

public class TreeDP {  // the whole program: TreeDP
    // Visit order from root 0 with a parent array, using our own stack (no recursion, so 10⁵-deep trees are fine)
    static int[] order, parent;                    // order[k] = k-th visited node; parent[v] = v's parent (-1 for the root)
    static void buildOrder(List<List<Integer>> adj) {  // helper buildOrder(List<List<Integer>> adj)
        int n = adj.size();                        // nodes
        order = new int[n]; parent = new int[n];   // outputs
        int[] stack = new int[n]; int top = 0, k = 0; // stack, counters
        parent[0] = -1; stack[top++] = 0;          // start at the root
        while (top > 0) {                          // pre-order walk
            int u = stack[--top]; order[k++] = u;  // visit u (its parent was visited earlier)
            for (int v : adj.get(u)) if (v != parent[u]) { parent[v] = u; stack[top++] = v; } // children
        }
    }

    // 1) "Take or skip": the best total value of chosen nodes with no two chosen nodes adjacent (House Robber III)
    static long maxIndependent(List<List<Integer>> adj, int[] val) {  // helper maxIndependent(List<List<Integer>> adj, int[] val)
        int n = adj.size();                        // nodes
        long[] take = new long[n], skip = new long[n]; // best in v's subtree if v is taken / skipped
        for (int k = n - 1; k >= 0; k--) {         // REVERSE order: children are finished before their parent
            int v = order[k];                      // current node
            take[v] += val[v];                     // taking v adds its value (children were added below as skips)
            if (parent[v] >= 0) {                  // pass the answer up to the parent
                int p = parent[v];                 // the parent
                take[p] += skip[v];                // parent taken → v must be skipped
                skip[p] += Math.max(take[v], skip[v]); // parent skipped → v is free to choose
            }
        }
        return Math.max(take[0], skip[0]);         // the root decides last
    }

    // 2) Rerooting: for EVERY node, the sum of distances to all other nodes (LeetCode 834), in O(n)
    static long[] sumOfDistances(List<List<Integer>> adj) {  // needs buildOrder to have run first
        int n = adj.size();                        // nodes
        long[] size = new long[n], down = new long[n], ans = new long[n]; // subtree size, distances into own subtree, answers
        for (int k = n - 1; k >= 0; k--) {         // pass 1, bottom-up
            int v = order[k];                      // node
            size[v] += 1;                          // count v itself
            if (parent[v] >= 0) {                  // send to the parent
                size[parent[v]] += size[v];        // parent's subtree includes v's
                down[parent[v]] += down[v] + size[v]; // every node under v is one step further from the parent
            }
        }
        ans[0] = down[0];                          // for the root, "into its subtree" = everything
        for (int k = 1; k < n; k++) {              // pass 2, top-down (parents before children)
            int v = order[k], p = parent[v];       // node and its parent
            ans[v] = ans[p] - size[v] + (n - size[v]); // moving the root p → v: size[v] nodes get 1 closer, the rest 1 further
        }
        return ans;                                // all n answers
    }

    public static void main(String[] args) {  // the program starts here
        int n = 6;                                 // nodes 0..5
        int[][] edges = {{0, 1}, {0, 2}, {2, 3}, {2, 4}, {2, 5}}; // LeetCode 834 example tree
        List<List<Integer>> adj = new ArrayList<>(); // adjacency lists
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // one empty list per node
        for (int[] e : edges) { adj.get(e[0]).add(e[1]); adj.get(e[1]).add(e[0]); } // undirected
        buildOrder(adj);                           // visit order and parents from root 0
        System.out.println(maxIndependent(adj, new int[]{3, 2, 1, 10, 1, 1})); // 15: nodes 0, 3, 4, 5 (3 + 10 + 1 + 1)
        System.out.println(Arrays.toString(sumOfDistances(adj))); // [8, 12, 6, 10, 10, 10]
    }
}
```
**Output:**
```
15
[8, 12, 6, 10, 10, 10]
```
- **Time:** O(n) for both. **Space:** O(n).
- **Why rerooting matters:** running the bottom-up DP from every node as root is O(n²) (10¹⁰ for 10⁵ nodes). Rerooting gets all n answers in two O(n) passes.
- **Other tree DPs:** tree diameter (best two child depths per node, Day 22), minimum cameras / vertex cover, counting subtrees with a property, tree knapsack (choose k nodes: merge children's arrays, O(n²) total with the size trick), and the maximum path sum in a binary tree (LeetCode 124).

## 7. How to recognise which pattern
> **In one line:** "longest increasing" → LIS; "merge or burst a range" → interval DP; "visit all of n ≤ 20" → bitmask; a tree input → tree DP.
>
> **Picture:** road signs pointing to the right gadget.

| Clue in the problem | Pattern |
|---|---|
| "longest increasing / chain / nested", n up to 10⁵ | LIS with binary search |
| "merge, burst, cut, multiply, bracket… a sequence; the cost depends on neighbours" | interval DP, by length |
| "n ≤ 20", "every item exactly once", "assign", "visit all" | bitmask DP |
| "n ≤ 16", "split into groups" | submask DP, O(3ⁿ) |
| A tree, "choose nodes with a rule between parent and child" | tree DP with take/skip states |
| A tree, "for **every** node, compute something about all others" | rerooting (two passes) |

## 8. How it works inside: `Arrays.binarySearch`, memo maps, and overflow
> **In one line:** `Arrays.binarySearch` return values, memo maps versus arrays, and overflow guards.
>
> **Picture:** the inside of each gadget.

**`Arrays.binarySearch(a, key)`** expects a sorted array. It returns an index of the key if present, otherwise `−(insertion point) − 1`, a negative number, so you can tell "found" from "not found" and still recover where it would go: `ins = −r − 1`. With **duplicates it returns any matching index**, not necessarily the first. For LIS that is still correct (strictly increasing `tails` has no duplicates), but for "first index ≥ x" in general, write your own lower bound (Day 20). It runs in O(log n).

**`Collections.binarySearch(list, key)`** does the same on a `List`; on an `ArrayList` it's O(log n), on a `LinkedList` it falls back to walking the list (O(n) steps).

**Memo in a `HashMap`:** fine when states are sparse or unbounded, but each entry boxes a key and a value (about 50 to 80 bytes per entry, vs 8 for a `long[]` cell) and hashing costs more than an array index. Pack small multi-part states into one `long` key (`(long) r << 32 | c`) rather than building `String` keys like `r + "," + c`, which allocate on every lookup.

**Overflow in DP:** `Integer.MAX_VALUE` as "infinity" overflows on `+ cost` (it wraps to a negative number, which then looks like the best answer). Use `Long.MAX_VALUE / 4` or check before adding (Day 27).

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
import java.util.Arrays;                           // the real binarySearch, for comparison
import java.util.HashMap;                          // memo table keyed by state
import java.util.Map;                              // map type

public class Day40Inside {  // the whole program: Day40Inside
    // What Arrays.binarySearch(a, from, to, key) returns: the index if found, else -(insertion point) - 1
    static int myBinarySearch(int[] a, int from, int to, int key) {  // helper myBinarySearch(int[] a, int from, int to, int key)
        int lo = from, hi = to - 1;                // search a[from..to-1]
        while (lo <= hi) {                         // classic closed-range search
            int mid = (lo + hi) >>> 1;             // unsigned shift: no overflow
            if (a[mid] < key) lo = mid + 1;        // key is to the right
            else if (a[mid] > key) hi = mid - 1;   // key is to the left
            else return mid;                       // found: ANY matching index, not necessarily the first
        }
        return -(lo + 1);                          // not found: lo is where key would be inserted
    }

    // Lower bound (first index with a[i] >= key): what LIS really needs, handles duplicates safely
    static int lowerBound(int[] a, int len, int key) {  // helper lowerBound(int[] a, int len, int key)
        int r = myBinarySearch(a, 0, len, key);    // try the library-style search
        if (r < 0) return -r - 1;                  // not found: the insertion point IS the lower bound
        while (r > 0 && a[r - 1] == key) r--;      // found some copy: walk left to the first copy (fine when copies are few)
        return r;                                  // first index with a[i] >= key
    }

    // A HashMap memo for a DP whose state is two ints: pack them into one long key
    static Map<Long, Long> memo = new HashMap<>(); // state → answer
    static long gridPaths(int r, int c) {          // paths from (0,0) to (r,c) moving right/down
        if (r == 0 || c == 0) return 1;            // one straight line
        long key = ((long) r << 32) | c;           // (r, c) packed: r in the high 32 bits, c in the low 32
        Long hit = memo.get(key);                  // already solved?
        if (hit != null) return hit;               // yes: O(1) average
        long ans = gridPaths(r - 1, c) + gridPaths(r, c - 1); // the recurrence
        memo.put(key, ans);                        // remember it (boxing a Long key and value each time)
        return ans;  // the result
    }

    public static void main(String[] args) {  // the program starts here
        int[] a = {1, 3, 3, 3, 7};                 // sorted, with duplicates
        System.out.println(myBinarySearch(a, 0, 5, 3) + " " + Arrays.binarySearch(a, 3)); // 2 2: a middle copy, not the first
        System.out.println(myBinarySearch(a, 0, 5, 5) + " " + Arrays.binarySearch(a, 5)); // -5 -5: insertion point 4
        System.out.println(lowerBound(a, 5, 3) + " " + lowerBound(a, 5, 5) + " " + lowerBound(a, 5, 9)); // 1 4 5
        System.out.println(gridPaths(16, 16) + " states: " + memo.size()); // 601080390 states: 256
        System.out.println((Integer.MAX_VALUE + 1) + " " + (Long.MAX_VALUE / 4 + Long.MAX_VALUE / 4 > 0)); // -2147483648 true
    }
}
```
**Output:**
```
2 2
-5 -5
1 4 5
601080390 states: 256
-2147483648 true
```

| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `Arrays.binarySearch(a, from, to, key)` | `myBinarySearch` | O(log n) | O(1) |
| Lower bound (no built-in for arrays) | `lowerBound` / the loop in `LIS.fast` | O(log n) | O(1) |
| `HashMap.get` / `put` as a memo | `gridPaths` with a packed `long` key | O(1) average | O(states), boxed |
| `Integer.MAX_VALUE + 1` | wraps to `Integer.MIN_VALUE` | O(1) | O(1) |

## 9. Complexity summary
> **In one line:** how much time and memory each advanced DP operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Pattern | Time | Space |
|------|------|-------|
| LIS, O(n²) DP | O(n²) | O(n) |
| LIS, patience + binary search | O(n log n) | O(n) |
| Interval DP (matrix chain, burst balloons) | O(n³) | O(n²) |
| Bitmask DP over sets | O(2ⁿ · n) | O(2ⁿ) |
| Bitmask DP with a "last" index (TSP) | O(2ⁿ · n²) | O(2ⁿ · n) |
| Submask enumeration over all masks | O(3ⁿ) | O(2ⁿ) |
| Tree DP (take/skip, diameter) | O(n) | O(n) |
| Rerooting (answers for every root) | O(n) | O(n) |

## 10. Common mistakes
> **In one line:** the bugs people really make with advanced DP, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Printing `tails` as the LIS.** It's often not a valid subsequence (for `[3, 4, 1]`, tails ends as `[1, 4]`). Store indexes and parents.
2. **Upper vs lower bound in LIS:** strictly increasing needs "first ≥ x"; non-decreasing needs "first > x".
3. **Trusting `Arrays.binarySearch` for the first copy** of a duplicate value.
4. **Interval DP filled in the wrong order** (by i then j ascending), reading `dp[k+1][j]` before it's computed. Loop by length.
5. **Choosing the first step instead of the last** in burst-balloons-style problems, so the two halves aren't independent.
6. **Bitmask DP with n = 30:** 2³⁰ states × 4 bytes = 4 GB. Check n first; consider meet-in-the-middle (split into two halves of 15) instead.
7. **`1 << n` with n ≥ 31 in an `int`:** use `1L << n` (Day 35).
8. **Recursive tree DP on a 10⁵-node path:** `StackOverflowError`. Use the reverse-order trick or a big-stack thread (Day 37).
9. **Rerooting formula with the wrong sign** or forgetting the root's answer as the starting point. Test on a 2-node tree: both answers must be 1.
10. **`Integer.MAX_VALUE` as infinity, then adding a cost.** It wraps to negative.

### Every-corner checklist (run through it before you say "done")
- **Empty and single-element inputs:** the LIS of [] is 0, and of [x] is 1. Interval DP on one element is its base case. A tree with one node has a trivial answer (check the rerooting formula on 1 and 2 nodes).
- **Duplicates in LIS:** strictly increasing replaces the first tail **≥ x** (a lower bound), while non-decreasing replaces the first tail **> x** (an upper bound). `[2, 2, 2]` gives 1 vs 3.
- **Negative values** are fine in LIS and interval DP. Tree DP with "max path sum" must handle all-negative trees (Day 22).
- **Overflow:** interval DP costs (matrix chain) can reach 10¹⁸ territory, so use `long`. Count DPs need the modulus.
- **Bitmask size:** check n ≤ 20 before writing `1 << n` states. Use `1L << n` near 31. Unreachable states keep INF, and you must not add to them.
- **Recursion depth on trees:** a path-shaped tree with 10⁵ nodes overflows recursive DFS. Use an order array (BFS order, processed in reverse).
- **Fill order:** interval DP by **length**, bitmask DP by increasing mask (supersets after subsets), tree DP children before parents.

### More corners (checked in the runnable sections below)
- **`tails` is not the sequence:** `[3, 4, 1]` ends with tails `[1, 4]`, which is not a subsequence (12b, trace 1).
- **Strict vs non-decreasing:** `[2, 2, 2]` gives 1 vs 3; `[1, 3, 3, 2, 3]` gives 3 vs 4 (12b, trace 2).
- **Interval DP order:** filling by i then j gave a wrong cost in 759 of 1000 random chains (12b, trace 4).
- **Burst balloons:** "first balloon" thinking was wrong in 791 of 1000 random rows; "last balloon" was always right (12b, trace 5).
- **Submask loop:** stops at 0, so handle the empty set yourself if you need it (12b, trace 7).
- **Deep trees:** a recursive walk on a 10⁵ path throws `StackOverflowError`; a loop in visit order does not (12b, trace 8).
- **`Arrays.binarySearch` on duplicates:** returns index 3 for 3 in `[1, 3, 3, 3, 3, 3, 7]`, not the first copy at 1 (12c).

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about advanced DP, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Explain the O(n log n) LIS.** Keep `tails[k]` = smallest ending value of an increasing subsequence of length k + 1. It's sorted, so for each x, binary-search the first tail ≥ x and replace it, or append if none. The final length of `tails` is the LIS length.
2. **How do you print the actual LIS in O(n log n)?** Store the index of each tail and, for each element, the index of the tail before it (its parent) at the moment it was placed. Walk parents back from the last tail.
3. **What's interval DP and in what order do you fill it?** `dp[i][j]` over ranges, built from splits `[i, k]`, `[k+1, j]`. Fill by increasing range length (or i descending, j ascending) so sub-ranges are ready.
4. **Why is burst balloons solved by choosing the last balloon?** If k is burst last in `(i, j)`, its neighbours at that moment are i and j, so the left and right parts don't affect each other: `dp[i][j] = max(dp[i][k] + dp[k][j] + v[i]·v[k]·v[j])`.
5. **When is bitmask DP feasible?** When the set has at most about 20 items: 2²⁰ ≈ 10⁶ states, times n transitions ≈ 2 × 10⁷. At 30 it's impossible in time and memory.
6. **What is the cost of enumerating all submasks of all masks, and why?** O(3ⁿ): each item is either outside the mask, in the mask but not the submask, or in both.
7. **How do you do tree DP without recursion?** Record a DFS/BFS order with parents using an explicit stack or queue, then process nodes in reverse order (children before parents) for bottom-up values, and forward order for top-down values.
8. **What is rerooting?** Compute a DP for one root bottom-up, then move the root along each edge with an O(1) update, giving the answer for every node in O(n) instead of O(n²).
9. **House Robber III states?** For each node, best if taken (value + sum of children's skip) and best if skipped (sum of max(take, skip) over children).

10. **Why can't you print `tails` as the answer?** It mixes values from different chains: `[3, 4, 1]` ends with `[1, 4]`, and 1 comes after 4 in the input (12b, trace 1).
11. **How does the code change for non-decreasing LIS?** Replace the first tail **>** x instead of ≥ x: change `t[m] < x` to `t[m] <= x` (12b, trace 2).
12. **What happens if you fill matrix chain row by row (i up, j up)?** `dp[k+1][j]` is still 0 when it is read, so the cost comes out too small: 20000 instead of 26000 for `[40, 20, 30, 10, 30]` (12b, trace 4).
13. **Why is "burst the first balloon" wrong?** After k bursts, its neighbours join, so the left and right parts are no longer independent; on `[3, 1, 5, 8]` it gives 98 instead of 167 (12b, trace 5).
14. **How do you list every submask of `1011`?** `for (s = mask; s > 0; s = (s - 1) & mask)` gives 1011, 1010, 1001, 1000, 0011, 0010, 0001; add 0 yourself (12b, trace 7).
15. **Why prefer `Integer.bitCount` to a loop?** It is one CPU instruction on most machines; the loop `x &= x − 1` takes one step per set bit (12c).

## 12. Scenario-based questions
> **In one line:** real work situations where advanced DP decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"Our release tool must find the longest chain of builds where each build's version and date are both strictly newer than the previous one, across 200,000 builds."**
   Sort by version ascending (and by date **descending** for equal versions, so two builds with the same version can't both be chosen), then run LIS on dates with lower bound: O(n log n). The O(n²) DP would be 4 × 10¹⁰ steps.
2. **"A query planner must choose the order to join 12 tables; the cost of joining two intermediate results depends on their sizes."**
   That's interval DP if the order of tables is fixed (like matrix chain, O(n³)), or bitmask DP over subsets of tables if any order is allowed (`dp[set]` = cheapest plan producing the join of that set, combining submask splits, O(3ⁿ) = 531,441 for n = 12). Real databases use exactly this "dynamic programming join enumeration" for small n and heuristics beyond about 15 tables.
3. **"Assign 15 on-call engineers to 15 time slots, each pair with a different cost; minimise the total."**
   Bitmask DP: `dp[mask]` = cheapest way to fill the first popcount(mask) slots with the engineers in mask. 2¹⁵ × 15 ≈ 5 × 10⁵ steps. (The Hungarian algorithm does it in O(n³) for bigger n.)
4. **"HR wants to invite people from the org chart to an offsite to maximise total 'fun score', but nobody should attend with their direct manager. 80,000 employees."**
   Tree DP with take/skip states, processed in reverse BFS order so the deep management chain doesn't overflow the stack. O(n).
5. **"For every server in a tree-shaped network of 10⁵ nodes, report the total hop count to all other servers, to pick the best place for a cache."**
   Rerooting: one bottom-up pass for sizes and the root's total, one top-down pass with `ans[v] = ans[p] − size[v] + (n − size[v])`. Two O(n) passes instead of 10⁵ BFS runs (10¹⁰ steps).
6. **"A data team merges 300 sorted files pairwise, but only **adjacent** files can be merged (they're time ranges), and merging costs the total size. Find the cheapest plan."**
   Interval DP: `dp[i][j] = min over k of dp[i][k] + dp[k+1][j] + sum(i..j)` with prefix sums for the range sum. O(n³) = 2.7 × 10⁷ for n = 300. (If any two files could be merged, a greedy min-heap would be optimal: Huffman, Day 30.)
7. **"An LIS-based diff runs out of memory when printing the changed lines."**
   Someone stored the full sequence for each tail (O(n²) memory). Store only indexes and one parent per element, O(n), and rebuild at the end.
8. **"A delivery planner uses bitmask DP for 18 stops, and the business now wants 40 stops."**
   2⁴⁰ states is impossible. Switch to heuristics (nearest neighbour + 2-opt, or an OR solver), or split the route into clusters of ≤ 18 stops and run the exact DP per cluster. Explain the trade-off: exact for small n, near-optimal for large n.

9. **"The diff tool prints a 'longest common run' that contains lines in the wrong order."**
   It printed `tails` directly. Store the index in each tail and a parent per element, then walk back (12b, traces 1 and 3).
10. **"Our version-chain feature counts 3 for builds 1, 3, 3, 2, 3, but product expects 4 because equal versions are allowed."**
    The code uses the strict rule (lower bound). For "never going down", use the upper bound (12b, trace 2).
11. **"A new join-order planner sometimes reports costs that are far too low."**
    The interval table is filled row by row, so it reads cells that are still 0. Fill by range length (12b, trace 4).
12. **"An org-chart DP crashes only for one very deep company."**
    Recursion depth: a 10⁵-long management chain overflows the call stack. Record a visit order with your own stack and process it in reverse (12b, trace 8).

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print the DP tables step by step and break the common mistakes on purpose.
>
> **Picture:** watching a recipe being cooked slowly, one step at a time, including what burns when you skip a step.

Eight small runs that print the LIS piles, the parent walk, the interval and bitmask tables step by step, and show the section 10 mistakes going wrong on purpose.

```java
import java.util.*;                                            // arrays, lists, random

public class Day40Trace {                                      // eight small runs that show the advanced DP patterns and their traps
    static Random rnd = new Random(4040);                      // fixed seed
    static int lis(int[] a, boolean strict) {                  // patience LIS: strict uses lower bound, non-strict uses upper bound
        int[] t = new int[a.length]; int len = 0;              // tails and their count
        for (int x : a) { int lo = 0, hi = len; while (lo < hi) { int m = (lo + hi) >>> 1; if (strict ? t[m] < x : t[m] <= x) lo = m + 1; else hi = m; } t[lo] = x; if (lo == len) len++; } // place x
        return len;                                            // length only
    }
    static int lisSlow(int[] a, boolean strict) {              // try every subset (small n only)
        int best = 0; for (int mask = 0; mask < (1 << a.length); mask++) { int prev = Integer.MIN_VALUE, c = 0; boolean ok = true; boolean first = true; for (int i = 0; i < a.length; i++) if ((mask >> i & 1) == 1) { if (!first && (strict ? a[i] <= prev : a[i] < prev)) ok = false; prev = a[i]; first = false; c++; } if (ok) best = Math.max(best, c); } return best; // longest valid picked sequence
    }
    static long chain(int[] d, boolean byLength) {             // matrix chain: right fill order (by length) or wrong (i up, j up)
        int n = d.length - 1; long[][] dp = new long[n][n];    // dp[i][i] = 0
        if (byLength) { for (int len = 2; len <= n; len++) for (int i = 0; i + len - 1 < n; i++) fill(dp, d, i, i + len - 1); } // short ranges first
        else { for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) fill(dp, d, i, j); } // reads dp[k+1][j] before row k+1 is done
        return dp[0][n - 1];                                   // whole chain
    }
    static void fill(long[][] dp, int[] d, int i, int j) { dp[i][j] = Long.MAX_VALUE; for (int k = i; k < j; k++) dp[i][j] = Math.min(dp[i][j], dp[i][k] + dp[k + 1][j] + (long) d[i] * d[k + 1] * d[j + 1]); } // best split
    static int burstLast(int[] v) {                            // burst balloons, choosing the LAST balloon in each open range
        int n = v.length; int[] b = new int[n + 2]; b[0] = b[n + 1] = 1; for (int i = 0; i < n; i++) b[i + 1] = v[i]; int[][] dp = new int[n + 2][n + 2]; // padded with 1s
        for (int len = 2; len <= n + 1; len++) for (int i = 0; i + len <= n + 1; i++) { int j = i + len; for (int k = i + 1; k < j; k++) dp[i][j] = Math.max(dp[i][j], dp[i][k] + dp[k][j] + b[i] * b[k] * b[j]); } // k is the last one between i and j
        return dp[0][n + 1];                                   // whole row
    }
    static int burstFirst(int[] v, int i, int j) {             // WRONG: burst k first with its ORIGINAL neighbours, then treat the sides as independent
        if (i > j) return 0; int best = 0; for (int k = i; k <= j; k++) { int l = k > 0 ? v[k - 1] : 1, r = k + 1 < v.length ? v[k + 1] : 1; best = Math.max(best, l * v[k] * r + burstFirst(v, i, k - 1) + burstFirst(v, k + 1, j)); } return best; // sides are not really independent
    }
    static int burstBrute(List<Integer> v) {                   // try every order
        if (v.isEmpty()) return 0; int best = 0; for (int k = 0; k < v.size(); k++) { int l = k > 0 ? v.get(k - 1) : 1, r = k + 1 < v.size() ? v.get(k + 1) : 1; List<Integer> rest = new ArrayList<>(v); rest.remove(k); best = Math.max(best, l * v.get(k) * r + burstBrute(rest)); } return best; // burst k now
    }
    static int depth(int[] parent, int v) { return v < 0 ? 0 : 1 + depth(parent, parent[v]); } // recursive walk up a path (deep recursion on purpose)

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: tails on [3, 4, 1, 2, 8, 5, 6]");  // header
        int[] a = {3, 4, 1, 2, 8, 5, 6}; int[] t = new int[a.length]; int len = 0; // tails
        for (int x : a) { int lo = 0, hi = len; while (lo < hi) { int m = (lo + hi) >>> 1; if (t[m] < x) lo = m + 1; else hi = m; } String act = lo == len ? "append" : "replace " + t[lo]; t[lo] = x; if (lo == len) len++; System.out.println("  x=" + x + ": " + act + " -> " + Arrays.toString(Arrays.copyOf(t, len))); } // one step
        int[] b = {3, 4, 1}; int[] tb = new int[3]; int lb = 0; for (int x : b) { int lo = 0, hi = lb; while (lo < hi) { int m = (lo + hi) >>> 1; if (tb[m] < x) lo = m + 1; else hi = m; } tb[lo] = x; if (lo == lb) lb++; } // the [3, 4, 1] example
        System.out.println("  [3, 4, 1]: tails " + Arrays.toString(Arrays.copyOf(tb, lb)) + " has the right length but 1 comes after 4 in the input, so it is not a subsequence"); // mistake 1

        System.out.println("Trace 2: strict vs non-decreasing on [2, 2, 2] and [1, 3, 3, 2, 3]"); // header
        System.out.println("  [2, 2, 2]: strict " + lis(new int[]{2, 2, 2}, true) + ", non-decreasing " + lis(new int[]{2, 2, 2}, false)); // 1 vs 3
        System.out.println("  [1, 3, 3, 2, 3]: strict " + lis(new int[]{1, 3, 3, 2, 3}, true) + ", non-decreasing " + lis(new int[]{1, 3, 3, 2, 3}, false)); // 2 vs 4
        int okS = 0, okN = 0; for (int r = 0; r < 1000; r++) { int[] c = new int[1 + rnd.nextInt(10)]; for (int i = 0; i < c.length; i++) c[i] = rnd.nextInt(4); if (lis(c, true) == lisSlow(c, true)) okS++; if (lis(c, false) == lisSlow(c, false)) okN++; } // vs every subset
        System.out.println("  1000 random arrays (values 0..3): strict " + okS + "/1000, non-decreasing " + okN + "/1000 match trying every subset"); // both exact

        System.out.println("Trace 3: rebuild with parents on [10, 9, 2, 5, 3, 7, 101, 18]"); // header
        int[] c = {10, 9, 2, 5, 3, 7, 101, 18}; int n = c.length; int[] ti = new int[n], par = new int[n]; int L = 0; // tail indexes, parents
        for (int i = 0; i < n; i++) { int lo = 0, hi = L; while (lo < hi) { int m = (lo + hi) >>> 1; if (c[ti[m]] < c[i]) lo = m + 1; else hi = m; } par[i] = lo > 0 ? ti[lo - 1] : -1; ti[lo] = i; if (lo == L) L++; } // place each index
        System.out.println("  parent = " + Arrays.toString(par) + " (index of the element before it, -1 = none)"); // the parent array
        StringBuilder walk = new StringBuilder(); for (int i = ti[L - 1]; i >= 0; i = par[i]) walk.insert(0, " " + c[i]); System.out.println("  walk back from index " + ti[L - 1] + ":" + walk); // follow parents

        System.out.println("Trace 4: matrix chain filled by length vs by i then j"); // header
        System.out.println("  dims [40, 20, 30, 10, 30]: by length " + chain(new int[]{40, 20, 30, 10, 30}, true) + ", wrong order " + chain(new int[]{40, 20, 30, 10, 30}, false)); // 26000 vs a too-small number
        int wrong4 = 0; for (int r = 0; r < 1000; r++) { int[] d = new int[3 + rnd.nextInt(5)]; for (int i = 0; i < d.length; i++) d[i] = 1 + rnd.nextInt(20); if (chain(d, true) != chain(d, false)) wrong4++; } // random chains of 2..6 matrices
        System.out.println("  wrong order gave a different cost in " + wrong4 + "/1000 random chains"); // count

        System.out.println("Trace 5: burst balloons [3, 1, 5, 8]: last-step DP vs first-step guess vs every order"); // header
        int[] v = {3, 1, 5, 8}; System.out.println("  last " + burstLast(v) + ", first " + burstFirst(v, 0, 3) + ", every order " + burstBrute(List.of(3, 1, 5, 8))); // last-step and every order agree
        int okL = 0, badF = 0; for (int r = 0; r < 1000; r++) { int m = 1 + rnd.nextInt(6); int[] w = new int[m]; List<Integer> wl = new ArrayList<>(); for (int i = 0; i < m; i++) { w[i] = 1 + rnd.nextInt(9); wl.add(w[i]); } int br = burstBrute(wl); if (burstLast(w) == br) okL++; if (burstFirst(w, 0, m - 1) != br) badF++; } // random rows
        System.out.println("  1000 random rows: last-step right " + okL + "/1000, first-step wrong " + badF + "/1000"); // counts

        System.out.println("Trace 6: elevator dp for weights [4, 8, 6, 1], limit 10"); // header
        int[] wt = {4, 8, 6, 1}; int[] ride = new int[16], last = new int[16]; Arrays.fill(ride, Integer.MAX_VALUE); ride[0] = 1; // as in section 5
        for (int mask = 1; mask < 16; mask++) { for (int p = 0; p < 4; p++) if ((mask >> p & 1) == 1) { int pr = mask ^ (1 << p), r = ride[pr], l = last[pr]; if (l + wt[p] <= 10) l += wt[p]; else { r++; l = wt[p]; } if (r < ride[mask] || (r == ride[mask] && l < last[mask])) { ride[mask] = r; last[mask] = l; } } } // fill
        StringBuilder sb6 = new StringBuilder(); for (int mask = 1; mask < 16; mask++) sb6.append(String.format("%4s", Integer.toBinaryString(mask)).replace(' ', '0')).append("=(").append(ride[mask]).append(",").append(last[mask]).append(mask % 5 == 0 ? ")\n  " : ") "); // (rides, last weight)
        System.out.println("  " + sb6.toString().trim() + "\n  answer ride[1111] = " + ride[15]); // the table

        System.out.println("Trace 7: submasks of 1011 and the 3^n total"); // header
        StringBuilder sb7 = new StringBuilder(); for (int s = 0b1011; s > 0; s = (s - 1) & 0b1011) sb7.append(String.format("%4s", Integer.toBinaryString(s)).replace(' ', '0')).append(" "); System.out.println("  " + sb7.toString().trim() + " (then 0000)"); // every non-empty submask
        long total = 0; for (int mask = 0; mask < (1 << 10); mask++) { int s = mask; while (true) { total++; if (s == 0) break; s = (s - 1) & mask; } } System.out.println("  n = 10: all submasks of all masks = " + total + " = 3^10 = " + (long) Math.pow(3, 10)); // count including empty

        System.out.println("Trace 8: tree DP corners");     // header
        int N = 100_000; int[] pp = new int[N]; for (int i = 0; i < N; i++) pp[i] = i - 1; // a path 0-1-2-...: parent of i is i-1
        try { System.out.println("  recursive depth on a 10^5 path: " + depth(pp, N - 1)); } catch (StackOverflowError e) { System.out.println("  recursive walk on a 10^5 path: StackOverflowError"); } // deep recursion
        int[] dd = new int[N]; for (int i = 1; i < N; i++) dd[i] = dd[pp[i]] + 1; System.out.println("  loop in visit order: depth of the last node = " + dd[N - 1]); // order array: parents first
        System.out.println("  rerooting on 2 nodes: ans[0] = 1, ans[1] = 1 - size[1] + (2 - size[1]) = " + (1 - 1 + (2 - 1)) + " (both must be 1)"); // tiny check
    }
}
```
```text
Trace 1: tails on [3, 4, 1, 2, 8, 5, 6]
  x=3: append -> [3]
  x=4: append -> [3, 4]
  x=1: replace 3 -> [1, 4]
  x=2: replace 4 -> [1, 2]
  x=8: append -> [1, 2, 8]
  x=5: replace 8 -> [1, 2, 5]
  x=6: append -> [1, 2, 5, 6]
  [3, 4, 1]: tails [1, 4] has the right length but 1 comes after 4 in the input, so it is not a subsequence
Trace 2: strict vs non-decreasing on [2, 2, 2] and [1, 3, 3, 2, 3]
  [2, 2, 2]: strict 1, non-decreasing 3
  [1, 3, 3, 2, 3]: strict 3, non-decreasing 4
  1000 random arrays (values 0..3): strict 1000/1000, non-decreasing 1000/1000 match trying every subset
Trace 3: rebuild with parents on [10, 9, 2, 5, 3, 7, 101, 18]
  parent = [-1, -1, -1, 2, 2, 4, 5, 5] (index of the element before it, -1 = none)
  walk back from index 7: 2 3 7 18
Trace 4: matrix chain filled by length vs by i then j
  dims [40, 20, 30, 10, 30]: by length 26000, wrong order 20000
  wrong order gave a different cost in 759/1000 random chains
Trace 5: burst balloons [3, 1, 5, 8]: last-step DP vs first-step guess vs every order
  last 167, first 98, every order 167
  1000 random rows: last-step right 1000/1000, first-step wrong 791/1000
Trace 6: elevator dp for weights [4, 8, 6, 1], limit 10
  0001=(1,4) 0010=(1,8) 0011=(2,4) 0100=(1,6) 0101=(1,10)
  0110=(2,6) 0111=(2,8) 1000=(1,1) 1001=(1,5) 1010=(1,9)
  1011=(2,4) 1100=(1,7) 1101=(2,1) 1110=(2,6) 1111=(2,9)
  answer ride[1111] = 2
Trace 7: submasks of 1011 and the 3^n total
  1011 1010 1001 1000 0011 0010 0001 (then 0000)
  n = 10: all submasks of all masks = 59049 = 3^10 = 59049
Trace 8: tree DP corners
  recursive walk on a 10^5 path: StackOverflowError
  loop in visit order: depth of the last node = 99999
  rerooting on 2 nodes: ans[0] = 1, ans[1] = 1 - size[1] + (2 - size[1]) = 1 (both must be 1)
```
**What to notice:**
- Trace 1: each number either extends the piles or replaces the first top that is not smaller. For `[3, 4, 1]`, tails `[1, 4]` has the right length but is not a real subsequence.
- Trace 2: one character (`<` or `<=`) switches between strict and non-decreasing. Both versions matched trying every subset on 1000 random arrays.
- Trace 3: `parent` remembers the element before each one; walking back from the last tail gives `2 3 7 18`.
- Trace 4: filling row by row reads unfinished cells (still 0) and reports 20000 instead of 26000; it was wrong in 759 of 1000 random chains.
- Trace 5: choosing the last balloon matched trying every order 1000 times out of 1000; choosing the first was wrong 791 times.
- Trace 6: each mask stores the pair (rides, weight in the open ride). Mask 1111 needs 2 rides; its open ride weighs 9 (8 + 1).
- Trace 7: `(s − 1) & mask` walks every submask downwards; over all masks of 10 items there are exactly 3¹⁰ = 59049 pairs.
- Trace 8: recursion 10⁵ deep crashes with the default stack; the same work as a loop in visit order is fine. The rerooting formula gives 1 for both nodes of a 2-node tree.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used today, rebuilt in a few lines and checked against the real one 500 times.
>
> **Picture:** opening a gadget to see the few simple parts inside.

Section 8 rebuilt `Arrays.binarySearch`, a lower bound, a `HashMap` memo and the overflow of `Integer.MAX_VALUE + 1`. Here are the other built-ins the note and its practice set use, checked against the JDK (or the true answer) on 500 random cases each.

```java
import java.util.*;                                            // collections, random

public class Day40Builtins {                                   // other built-ins Day 40 relies on, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(4040);                      // fixed seed
    static int myCollectionsSearch(List<Integer> l, int key) { int lo = 0, hi = l.size() - 1; while (lo <= hi) { int m = (lo + hi) >>> 1; int v = l.get(m); if (v < key) lo = m + 1; else if (v > key) hi = m - 1; else return m; } return -(lo + 1); } // same rule as Arrays.binarySearch, through get(i)
    static int myBitCount(int x) { int c = 0; while (x != 0) { x &= x - 1; c++; } return c; } // clear the lowest set bit until none are left
    static int myTrailingZeros(int x) { if (x == 0) return 32; int c = 0; while ((x & 1) == 0) { x >>>= 1; c++; } return c; } // count zeros from the right
    static int[] myCopyOf(int[] a, int len) { int[] b = new int[len]; for (int i = 0; i < Math.min(len, a.length); i++) b[i] = a[i]; return b; } // new array; extra slots stay 0
    static void myFill(long[] a, long v) { for (int i = 0; i < a.length; i++) a[i] = v; } // one write per cell

    public static void main(String[] args) {                   // 500 random cases per built-in
        int bs = 0, cs = 0, bc = 0, tz = 0, cp = 0, fl = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            int n = rnd.nextInt(12); int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = rnd.nextInt(8); Arrays.sort(a); int key = rnd.nextInt(10) - 1; // sorted with duplicates
            int r = Arrays.binarySearch(a, key); boolean okB; if (r >= 0) okB = a[r] == key; else { int ins = -r - 1; okB = (ins == n || a[ins] > key) && (ins == 0 || a[ins - 1] < key); } if (okB) bs++; // found a copy, or the true insertion point
            List<Integer> l = new ArrayList<>(); for (int x : a) l.add(x); int r1 = Collections.binarySearch(l, key), r2 = myCollectionsSearch(l, key); if (r1 == r2) cs++; // same index as the simple version
            int x = rnd.nextInt(); if (Integer.bitCount(x) == myBitCount(x)) bc++; // popcount, negative numbers too
            int y = rnd.nextInt(4) == 0 ? 0 : rnd.nextInt() << rnd.nextInt(32); if (Integer.numberOfTrailingZeros(y) == myTrailingZeros(y)) tz++; // lowest set bit position (32 for 0)
            int len = rnd.nextInt(15); if (Arrays.equals(Arrays.copyOf(a, len), myCopyOf(a, len))) cp++; // shorter or longer copy
            long[] f1 = new long[rnd.nextInt(10)], f2 = new long[f1.length]; long v = rnd.nextLong(); Arrays.fill(f1, v); myFill(f2, v); if (Arrays.equals(f1, f2)) fl++; // fill
        }
        System.out.println("Arrays.binarySearch (a copy or the insertion point): " + bs + "/" + T); // results
        System.out.println("Collections.binarySearch on ArrayList: " + cs + "/" + T); // results
        System.out.println("Integer.bitCount: " + bc + "/" + T);  // results
        System.out.println("Integer.numberOfTrailingZeros: " + tz + "/" + T); // results
        System.out.println("Arrays.copyOf: " + cp + "/" + T);     // results
        System.out.println("Arrays.fill(long[]): " + fl + "/" + T); // results
        int[] dup = {1, 3, 3, 3, 3, 3, 7}; System.out.println("binarySearch for 3 in " + Arrays.toString(dup) + " -> index " + Arrays.binarySearch(dup, 3) + " (the first 3 is at index 1)"); // any copy, not the first
    }
}
```
```text
Arrays.binarySearch (a copy or the insertion point): 500/500
Collections.binarySearch on ArrayList: 500/500
Integer.bitCount: 500/500
Integer.numberOfTrailingZeros: 500/500
Arrays.copyOf: 500/500
Arrays.fill(long[]): 500/500
binarySearch for 3 in [1, 3, 3, 3, 3, 3, 7] -> index 3 (the first 3 is at index 1)
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.binarySearch(a, key)` | closed-range binary search; any matching index, or `−(insertion point) − 1` | O(log n) | O(1) |
| `Collections.binarySearch(list, key)` | the same rule through `get(i)` on an `ArrayList` (a `LinkedList` walks instead) | O(log n) on `ArrayList` | O(1) |
| `Integer.bitCount(x)` | counts the 1 bits (often one CPU instruction); the simple loop clears the lowest bit each step | O(1) | O(1) |
| `Integer.numberOfTrailingZeros(x)` | position of the lowest 1 bit; 32 for x = 0 | O(1) | O(1) |
| `Arrays.copyOf(a, len)` | a new array of length len; extra slots are 0 | O(len) | O(len) |
| `Arrays.fill(a, v)` | writes v into every cell | O(n) | O(1) |

**Worth remembering:** with duplicates, `Arrays.binarySearch` returned index 3 for the value 3, not the first copy at index 1. For "first index ≥ x", write a lower bound.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that advanced DP becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Longest Increasing Subsequence (300), Number of LIS (673), Russian Doll Envelopes (354), Longest String Chain (1048).
- Burst Balloons (312), Minimum Cost to Cut a Stick (1547), Minimum Score Triangulation of Polygon (1039), Strange Printer (664).
- Partition to K Equal Sum Subsets (698), Smallest Sufficient Team (1125), Shortest Path Visiting All Nodes (847), Find the Shortest Superstring (943).
- House Robber III (337), Binary Tree Cameras (968), Sum of Distances in Tree (834), Binary Tree Maximum Path Sum (124).

**Practice:** solve [day-40-practice-problems.md](day-40-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- LIS: `tails` sorted; lower bound to replace, append if none. O(n log n). Rebuild with indexes + parents. Non-decreasing → upper bound.
- Interval DP: `dp[i][j]` from splits k; fill by length; choose the **last** operation when neighbours interact. O(n³).
- Bitmask DP: masks in increasing order; n ≤ 20; `dp[mask]` or `dp[mask][last]`. Submasks: `s = (s − 1) & mask`, O(3ⁿ) total.
- Tree DP: process the reverse visit order (children first). Take/skip pairs. Rerooting: `ans[v] = ans[p] − size[v] + (n − size[v])`.
- `Arrays.binarySearch`: any matching index, or `−(insertion) − 1`.
- Infinity = `Long.MAX_VALUE / 4`, never `Integer.MAX_VALUE` + something.

---

**Next:** [Mock Interview 3](revision/mock-interview-3.md): 10 mixed problems from Days 21 to 40, timed like a real interview.
