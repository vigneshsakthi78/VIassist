# Day 31: Backtracking (subsets, permutations, combinations, N-Queens, pruning)

## 1. Simple explanation
> **In one line:** backtracking builds a solution one choice at a time, and undoes the last choice when it leads nowhere.
>
> **Picture:** trying keys on a key ring one by one: if a key doesn't fit, take it out and try the next.

**Backtracking = try a choice, go deeper, and if it doesn't work out, undo the choice and try the next one.**

**Child-level picture: a maze with chalk.** At every fork you pick a path and draw a chalk arrow. If you hit a dead end, you walk **back** to the last fork, rub out the arrow, and try a different path. You never try the same path twice, and you always clean up behind you. Eventually you have tried everything that could work, or you found the exit.

In code, every backtracking function has the same three moves:
1. **Choose:** add something to the current partial answer (`path.add(x)`, mark a cell used).
2. **Explore:** recurse to make the next choice.
3. **Unchoose:** undo exactly what you did in step 1 (`path.remove(last)`, unmark the cell).

And one extra move that makes it fast: **prune** = stop early when the partial answer already can't lead to a solution (the sum is already too big, a queen is attacked). Without pruning, backtracking is just brute force. With good pruning, it can skip almost all of the search space.

Backtracking vs DP (Days 28–29): DP **counts** or **optimises** when subproblems repeat. Backtracking **lists** every solution, or finds one when there is no repeated structure to remember. If a problem asks "print all ...", it is usually backtracking, and the output itself can be exponential.

Where you meet it at work:
- **Test generation:** all combinations of feature flags or config options (or a smart subset of them).
- **Constraint solvers and schedulers:** timetables, Sudoku, rostering ("no one works two night shifts in a row").
- **Regex engines:** Java's `java.util.regex` matches by backtracking, which is why some patterns can get very slow (section 7).
- **Search in games and puzzles;** dependency resolvers that try package versions and back off on conflicts.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **State / path** | The partial answer built so far |
| **Choice** | One option for the next step |
| **Decision tree** | Every path from the root = one sequence of choices; leaves = complete candidates |
| **Choose / explore / unchoose** | Change the state, recurse, restore the state |
| **Pruning** | Cutting off a branch that can't lead to a valid answer |
| **Subset** | Any selection of elements (order doesn't matter): 2ⁿ of them |
| **Permutation** | An ordering of all elements: n! of them |
| **Combination (n choose k)** | A selection of exactly k elements: C(n, k) of them |
| **Duplicates handling** | Sort, then skip an equal element at the same tree level |
| **Search tree** | The tree of all partial choices the backtracking explores (example: the subsets of 3 items form 8 leaves) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Branch** | One way the search can go from a point | "take 1" and "skip 1" are two branches |
| **Leaf** | The end of a branch: every choice has been made | `[1, 3]` in the subsets tree |
| **Node** | Any point in the tree, finished or not | `[2]` after deciding two elements |
| **Depth** | How many choices have been made so far | the leaf `[1, 2, 3]` is at depth 3 |
| **Dead end** | A branch that cannot lead to an answer | remaining sum 1, smallest candidate 2 |
| **Snapshot / copy** | A new list with the same items, which later changes don't touch | `new ArrayList<>(path)` |
| **Start index** | "Only look at elements from here on", so order doesn't repeat | combination sum calls `go(c, i, ...)` |
| **Same level** | Choices made at the same depth, by the same loop | the two 2s in {1, 2, 2} at depth 1 |
| **Attacked square** | A square a placed queen can reach | the whole column of a queen |
| **Most constrained first** | Fill the spot with the fewest options first | the Sudoku cell with only one possible digit |
| **Exponential** | Doubling (or worse) each time n grows by 1 | 2²⁰ ≈ 10⁶, 2³⁰ ≈ 10⁹ |
| **ReDoS** | A regex that takes so long on bad input that the service stops responding | `(.*a){12}` on "aaaa…!" |
| **Bitmask** | An int whose bits say yes/no for each item | `0b101` = items 0 and 2 |

## 3. Subsets: in or out for each element
> **In one line:** for each element, branch twice: take it, or skip it; 2ⁿ leaves.
>
> **Picture:** deciding for each pizza topping: on it, or not.

```java
import java.util.ArrayList;                      // the current choice and the results
import java.util.List;                           // list type

public class Subsets {  // the class for listing subsets
    static List<List<Integer>> out = new ArrayList<>();  // every finished subset is stored here

    static void subsets(int[] a, int i, List<Integer> path) {  // decide element i; path holds the elements chosen so far
        if (i == a.length) {                     // every element decided: one complete subset
            out.add(new ArrayList<>(path));      // COPY it: path keeps changing after this
            return;  // stop this branch
        }
        subsets(a, i + 1, path);                 // choice 1: leave a[i] out
        path.add(a[i]);                          // choice 2: CHOOSE a[i]...
        subsets(a, i + 1, path);                 // ...EXPLORE with it...
        path.remove(path.size() - 1);            // ...UNCHOOSE (remove by INDEX: the last one)
    }

    public static void main(String[] args) {  // runs the example
        subsets(new int[]{1, 2, 3}, 0, new ArrayList<>());  // start at element 0 with an empty path
        System.out.println(out);                 // [[], [3], [2], [2, 3], [1], [1, 3], [1, 2], [1, 2, 3]]
    }
}
```
- Each element has two choices, so the tree has 2ⁿ leaves. Time O(n · 2ⁿ) (copying each subset costs up to n).
- `new ArrayList<>(path)` at the leaf is essential; section 7 shows what happens without it.
- `path.remove(path.size() - 1)` removes **by index**. On a `List<Integer>`, `path.remove(a[i])` would call `remove(int index)` and delete the wrong element (or throw). See section 7.

## 4. Permutations: which unused element goes next?
> **In one line:** at each position, try every unused element; n! leaves.
>
> **Picture:** arranging people in a photo: who stands first, then who second from the rest, and so on.

```java
import java.util.ArrayList;                      // current arrangement and results
import java.util.List;                           // list type

public class Perms {  // the class for listing permutations
    static List<List<Integer>> out = new ArrayList<>();  // every finished ordering is stored here

    static void perms(int[] a, boolean[] used, List<Integer> path) {  // used[i] = element i is already placed
        if (path.size() == a.length) { out.add(new ArrayList<>(path)); return; } // all placed
        for (int i = 0; i < a.length; i++) {  // try every element for the next position
            if (used[i]) continue;               // each element at most once
            used[i] = true;                      // choose
            path.add(a[i]);  // put it in the next position
            perms(a, used, path);                // explore
            path.remove(path.size() - 1);        // unchoose: undo BOTH changes
            used[i] = false;  // element i is free again
        }
    }

    public static void main(String[] args) {  // runs the example
        perms(new int[]{1, 2, 3}, new boolean[3], new ArrayList<>());  // nothing placed yet
        System.out.println(out);                 // [[1, 2, 3], [1, 3, 2], [2, 1, 3], [2, 3, 1], [3, 1, 2], [3, 2, 1]]
    }
}
```
- n choices at the first level, n − 1 at the next, ...: n! leaves. Time O(n · n!).
- `used[]` marks what is already placed. Unchoose undoes **both** changes (`path` and `used`).
- With repeated values (e.g. {1, 1, 2}): sort, and skip `a[i]` if `a[i] == a[i−1]` and `a[i−1]` is **not** used at this moment. That only lets equal values appear in their original order, so each distinct permutation is produced once (practice Problem 4).

## 5. Combinations with pruning (combination sum)
> **In one line:** use a start index so order doesn't matter, and stop early once the sum is too big.
>
> **Picture:** filling a bag to an exact weight and giving up on a branch as soon as it is too heavy.

```java
import java.util.ArrayList;                      // current pick and results
import java.util.Arrays;                         // sort
import java.util.List;                           // list type

public class CombSum {  // the class for combination sum
    static List<List<Integer>> out = new ArrayList<>();  // every combination found is stored here
    static long calls = 0;                       // how many recursive calls were made

    // Combinations (each candidate reusable) that sum to target. Candidates are sorted, so we can stop early.
    static void go(int[] c, int start, int remain, List<Integer> path, boolean prune) {  // try candidates from start on; remain = sum still needed
        calls++;  // count this call
        if (remain == 0) { out.add(new ArrayList<>(path)); return; } // exact hit
        if (remain < 0) return;                  // overshot (only reached without pruning)
        for (int i = start; i < c.length; i++) { // start at i, not 0: combinations, not orderings
            if (prune && c[i] > remain) break;   // sorted: every later candidate is even bigger
            path.add(c[i]);  // choose c[i]
            go(c, i, remain - c[i], path, prune); // i again: the same candidate may be reused
            path.remove(path.size() - 1);  // unchoose: remove the last element by index
        }
    }

    public static void main(String[] args) {  // runs the examples
        int[] c = {2, 3, 5, 7};  // the candidates
        Arrays.sort(c);  // sort so pruning can break early
        go(c, 0, 7, new ArrayList<>(), true);  // target 7, with pruning
        System.out.println(out);                 // [[2, 2, 3], [2, 5], [7]]
        int[] many = {2, 3, 5, 7, 11, 13, 17, 19, 23, 29};  // ten primes
        for (boolean p : new boolean[]{false, true}) {  // run once without pruning, once with
            out.clear(); calls = 0;  // reset the results and the counter
            go(many, 0, 60, new ArrayList<>(), p);  // target 60
            System.out.println("prune=" + p + ": " + out.size() + " answers, " + calls + " calls");  // same answers, different number of calls
        }
    }
}
```
- **`start` index:** the loop starts at `start`, not 0, so `[2, 3]` and `[3, 2]` aren't both produced. That's what makes these combinations, not orderings.
- **Reuse vs no reuse:** recursing with `i` allows the same candidate again; `i + 1` uses each once.
- **Pruning with a sorted array:** once `c[i] > remain`, every later candidate is bigger too, so `break`, not `continue`.
- **Measured:** 10 primes, target 60: **1,839 answers either way**, but **93,115 calls without pruning vs 20,953 with it** (4.4× fewer). Pruning changes the speed, never the answers.

**Dry run: combination sum, candidates `[2, 3, 6, 7]` (sorted, reuse allowed), target 7**

| Path | Remaining | Next candidates tried | Outcome |
|---|---|---|---|
| [] | 7 | 2, 3, 6, 7 | |
| [2] | 5 | 2, 3, (6 > 5: **break**) | |
| [2, 2] | 3 | 2, 3, (6: break) | |
| [2, 2, 2] | 1 | (2 > 1: break) | dead end |
| [2, 2, 3] | 0 | | **found [2, 2, 3]** |
| [2, 3] | 2 | (3 > 2: break) | dead end |
| [3] | 4 | 3, (6: break) | [3, 3] has remaining 1: dead end |
| [6] | 1 | (6 > 1: break) | dead end |
| [7] | 0 | | **found [7]** |

The start index (reuse = same i, next = i or later) prevents finding [3, 2, 2] as a second copy of [2, 2, 3].

## 6. N-Queens: pruning with O(1) checks
> **In one line:** place one queen per row, and check the column and both diagonals in O(1) with boolean arrays.
>
> **Picture:** seating rival guests at a dinner so no two can see each other along a row, column or diagonal.

```java
public class Queens {  // the class for N-Queens
    static long nodes;                           // placements tried
    static boolean[] col, diag1, diag2;          // is this column / "/" diagonal / "\" diagonal taken?

    static int solve(int r, int n) {             // count ways to finish rows r..n-1
        if (r == n) return 1;                    // every row has a queen
        int ways = 0;  // ways found from this row on
        for (int c = 0; c < n; c++) {  // try every column in row r
            nodes++;  // count this placement attempt
            if (col[c] || diag1[r + c] || diag2[r - c + n - 1]) continue; // attacked: PRUNE this branch now
            col[c] = diag1[r + c] = diag2[r - c + n - 1] = true;          // choose
            ways += solve(r + 1, n);                                      // explore
            col[c] = diag1[r + c] = diag2[r - c + n - 1] = false;         // unchoose
        }
        return ways;  // the number of complete boards
    }

    public static void main(String[] args) {  // runs three board sizes
        for (int n : new int[]{4, 8, 12}) {  // board sizes 4, 8 and 12
            nodes = 0;  // reset the counter
            col = new boolean[n]; diag1 = new boolean[2 * n - 1]; diag2 = new boolean[2 * n - 1];  // fresh, empty attack arrays
            long t0 = System.nanoTime();  // start the clock
            int w = solve(0, n);  // count every solution
            System.out.println("n=" + n + ": " + w + " solutions, " + nodes + " placements tried, "  // solutions, placements and time
                + (System.nanoTime() - t0) / 1_000_000 + " ms");  // milliseconds since the start
        }
    }
}
```
- One queen per row, so the choice at row r is the column. A queen at (r, c) attacks its column, its "/" diagonal (`r + c` is constant) and its "\" diagonal (`r − c` is constant; add n − 1 to make it a valid index). Three boolean arrays make the check O(1).
- **Measured:** n = 8: 92 solutions after trying only **15,720 placements**. Placing one queen per row without any checks would generate 8⁸ = **16,777,216** full boards. n = 12: 14,200 solutions, 10.1 million placements, 69 ms.
- Faster still: bitmasks for the three sets (`int cols, d1, d2`) and `Integer.lowestOneBit` to iterate over free columns.

**Grid backtracking (word search):**
```java
public class WordSearch {  // the class for word search
    static char[][] g;  // the grid (shared by the recursive calls)
    static String w;  // the word being searched

    static boolean dfs(int r, int c, int k) {    // can w[k..] be spelled starting at (r, c)?
        if (k == w.length()) return true;        // every letter matched
        if (r < 0 || c < 0 || r >= g.length || c >= g[0].length) return false; // off the grid
        if (g[r][c] != w.charAt(k)) return false; // wrong letter (also rejects '#', our "in use" mark)
        char saved = g[r][c];  // remember the letter to put back later
        g[r][c] = '#';                           // choose: mark this cell as used on the current path
        boolean found = dfs(r + 1, c, k + 1) || dfs(r - 1, c, k + 1)  // try the four neighbours
                     || dfs(r, c + 1, k + 1) || dfs(r, c - 1, k + 1); // explore 4 neighbours (stops at the first success)
        g[r][c] = saved;                         // unchoose: restore, so other paths can use the cell
        return found;  // true if any direction spelled the rest
    }

    static boolean exists(char[][] grid, String word) {  // true if the word can be found anywhere
        g = grid; w = word;  // store them for dfs
        for (int r = 0; r < g.length; r++)  // every row
            for (int c = 0; c < g[0].length; c++)  // every column
                if (dfs(r, c, 0)) return true;   // try every starting cell
        return false;  // no starting cell worked
    }

    public static void main(String[] args) {  // runs three searches
        char[][] grid = {"ABCE".toCharArray(), "SFCS".toCharArray(), "ADEE".toCharArray()};  // the 3 x 4 grid from LeetCode 79
        System.out.println(exists(grid, "ABCCED")); // true
        System.out.println(exists(grid, "SEE"));    // true
        System.out.println(exists(grid, "ABCB"));   // false: the B can't be reused
    }
}
```
Marking a cell `'#'` while it is on the current path stops the word from reusing it; restoring it on the way back lets **other** paths use it. This is the key difference from BFS/DFS reachability (Day 25), where a visited cell stays visited forever.

## 7. How it works inside
> **In one line:** the recursion stack, `ArrayList` add and remove at the end, and copying the path.
>
> **Picture:** the trail of breadcrumbs the search leaves and picks up again.

**`new ArrayList<>(path)`:** allocates a new array of `path.size()` and copies the references (`Arrays.copyOf` → `System.arraycopy`). O(k) for k elements. Without the copy, every result is the **same** object, and after all the unchoose steps it is empty:
```java
import java.util.ArrayList;                      // lists
import java.util.List;                           // list type

public class Pitfalls {  // the class showing two classic bugs
    static List<List<Integer>> out = new ArrayList<>();  // results of the buggy version

    static void noCopy(int[] a, int i, List<Integer> path) {  // subsets WITHOUT copying the path
        if (i == a.length) { out.add(path); return; } // BUG: stores the same list object every time
        noCopy(a, i + 1, path);  // leave a[i] out
        path.add(a[i]);  // take a[i]
        noCopy(a, i + 1, path);  // explore with it
        path.remove(path.size() - 1);  // unchoose
    }

    public static void main(String[] args) {  // runs both demonstrations
        noCopy(new int[]{1, 2}, 0, new ArrayList<>());  // the buggy subsets of {1, 2}
        System.out.println(out);                 // [[], [], [], []]: four references to one list, emptied at the end

        List<Integer> path = new ArrayList<>(List.of(10, 20, 30));  // a list to remove from
        path.remove(1);                          // remove(int index): removes the element AT index 1 (20)
        System.out.println(path);                // [10, 30]
        path.remove(Integer.valueOf(30));        // remove(Object): removes the VALUE 30
        System.out.println(path);                // [10]
    }
}
```
**`ArrayList.remove(int index)` vs `remove(Object o)`:** `List<Integer>` has both. `path.remove(1)` picks `remove(int)` (no boxing needed, so Java prefers it) and deletes **position** 1. To delete a value, write `path.remove(Integer.valueOf(x))`, which does a linear search with `equals`: O(n). Removing the **last** index is O(1): no elements shift (`System.arraycopy` of length 0), and the slot is set to `null` so the garbage collector can reclaim it.

**`ArrayList.add`:** O(1) amortised. When the backing array is full, it grows to about 1.5× (`newCapacity = old + (old >> 1)`) and copies. Along one backtracking path, the list never gets longer than the depth, so it stops growing early.

**Recursion depth:** backtracking depth = the length of a solution (n for subsets and permutations), which is small. The risk here is not stack overflow but **exponential width**.

**Measured: storing all results costs more than finding them.** All 2²⁰ = 1,048,576 subsets of 20 elements: visiting every leaf took **6 ms**, but storing every subset took **85 ms** and copied 10,485,760 elements (n · 2ⁿ⁻¹). If you only need a count or the best one, don't store them all.

**Regex backtracking:** `java.util.regex` matches by backtracking. The textbook "catastrophic" patterns are nested quantifiers like `(a+)+b` on `"aaaa...a"`, which try exponentially many ways to split the a's before failing (ReDoS). **Measured on JDK 21, those classic cases are fast:** `(a+)+b`, `(x+x+)+y`, `^(\d+)*$` and `(\w+)*@` all failed in under 1 ms on 22 characters, because since JDK 9 the engine remembers which positions a greedy group loop has already failed at. But not every pattern is covered: `(.*a){12}` on `"aaa...a!"` took 2 ms at n = 14, 15 ms at n = 18 and **80 ms at n = 22**, growing like a high power of n. Other engines (JavaScript, Python, older JDKs) don't have the cache at all. Rules: avoid nested or repeated quantifiers over the same characters, use possessive quantifiers (`a++`) or atomic groups (`(?>...)`) that never give back what they matched, limit the input length, and use a linear-time engine (RE2-style) for untrusted input.

## 8. Complexity summary
> **In one line:** how much time and memory each backtracking operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | Leaves (answers) | Time | Extra space |
|---|---|---|---|
| All subsets | 2ⁿ | O(n · 2ⁿ) | O(n) depth (+ output) |
| All permutations | n! | O(n · n!) | O(n) |
| Combinations C(n, k) | C(n, k) | O(k · C(n, k)) | O(k) |
| Combination sum | depends on pruning | exponential, pruning helps a lot | O(target / min) depth |
| N-Queens (count) | ~ n!/c in practice | exponential; 69 ms for n = 12 here | O(n) |
| Word search (R × C, word length L) | | O(R · C · 3ᴸ) | O(L) |
| Generate valid parentheses (n pairs) | Catalan(n) | O(n · Catalan(n)) | O(n) |

Rule of thumb for contest limits: n ≤ 20 for 2ⁿ, n ≤ 10 for n!, and only with good pruning beyond that.

## 9. Common mistakes
> **In one line:** the bugs people really make with backtracking, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Storing `path` without copying.** All results become the same (empty) list.
2. **Forgetting to unchoose,** or undoing only half (`path` but not `used[]`). Later branches see a dirty state.
3. **`List<Integer>.remove(x)` removing by index.** Use `remove(size() − 1)` or `remove(Integer.valueOf(x))`.
4. **Generating permutations when combinations are wanted.** Use a `start` index.
5. **Duplicates in the output** when the input has repeated values. Sort, and skip equal elements at the same level (`i > start && a[i] == a[i−1]`).
6. **`continue` instead of `break` when pruning a sorted list.** Correct, but slower: every later candidate is also too big.
7. **Not restoring the grid** in word search. Other starting points can then never use those cells.
8. **Starting backtracking when the answer is a count with repeated subproblems.** That is DP; listing would be exponential.

### Every-corner checklist (run through it before you say "done")
- **Empty input:** subsets of [] are `[[]]` (one empty subset), and permutations of [] are `[[]]`. Target 0 in combination sum gives `[[]]`. Decide whether that's wanted.
- **Duplicates in the input:** sort, then skip `a[i] == a[i − 1]` when `i > start` (subsets, combinations). For permutations, skip when the previous equal element is **unused** (`!used[i − 1]`).
- **Negative numbers or zeros** break "stop when the sum is too big" pruning (a negative can bring the sum back), and a zero allows endless reuse. Prune only when every value is positive.
- **Output size:** 2ⁿ subsets with n = 20 is about 10⁶ lists. n = 30 is too many to print. Read the constraints before choosing to list everything.
- **Copy the path:** results need `new ArrayList<>(path)`. Undo every piece of state (`used[i]`, grid cells, counters) in reverse order.
- **Recursion depth** equals the path length (n), so it's small here. The danger is the *width* (exponential time), not the depth.
- **Mutable Strings:** building with `s + c` creates a new String per call (simple, and nothing to undo). A shared `StringBuilder` is faster but must be trimmed back with `setLength`.

### More corners (checked in the runnable sections below)
- **Repeated values in permutations** double the output unless you skip (11b, trace 3); in subsets the same skip is needed (trace 5).
- **Half an undo** (`path` restored, `used[]` not) silently loses answers (11b, trace 8: 1 ordering instead of 6).
- **Negative candidates** make "break if c[i] > remain" wrong (11b, trace 8).
- **n = 2 and n = 3 N-Queens have no solution;** n = 1 has one (11c counts: 1 0 0 2 10 4 40 92 352 724).
- **Word search must restore the grid** even when it fails; check that no `#` is left (11b, trace 7).
- **`List.of(...)` cannot be changed:** start a path with `new ArrayList<>()`, not `List.of()` (11c).
- **A shared `StringBuilder`** must be cut back with `setLength` after each try.

## 10. Interview questions with answers
> **In one line:** short questions an interviewer asks about backtracking, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is backtracking?** A depth-first search over partial solutions: choose, explore, unchoose, and prune branches that can't work.
2. **How many subsets / permutations / k-combinations?** 2ⁿ, n!, C(n, k).
3. **How do you avoid duplicate subsets when the input has duplicates?** Sort, and at each level skip `a[i]` if it equals `a[i−1]` and i > start.
4. **Backtracking vs DFS?** Backtracking is a DFS over the tree of choices, with undo, and usually pruning. DFS on a graph marks vertices visited permanently.
5. **Backtracking vs DP?** If subproblems repeat and you need a count or an optimum, DP. If you must list solutions, or the state has no reusable structure, backtracking.
6. **Why copy the path at the leaf?** The same list object is changed by later choices; storing it stores a reference, not a snapshot.
7. **How does N-Queens check attacks in O(1)?** Boolean arrays for columns, `r + c` diagonals and `r − c + n − 1` diagonals.
8. **What makes pruning effective?** Checking constraints as early as possible (on the partial answer) and ordering choices so that failures happen early (sort candidates; try the most constrained cell first in Sudoku).
9. **Generate all valid parentheses for n pairs?** Add `(` while opens < n, add `)` while closes < opens. Every leaf is valid, so there is nothing to filter.
10. **What is catastrophic backtracking in regex?** An ambiguous pattern, like nested quantifiers `(a+)+`, makes a backtracking engine try exponentially many splits on a failing input. JDK 9+ caches failed positions for many such loops, but not all patterns (measured: `(.*a){12}` still slows down sharply).

11. **How many nodes does the subsets tree have?** 2ⁿ⁺¹ − 1 (15 for n = 3): one per partial decision, 2ⁿ of them are leaves.
12. **Why does the duplicate-skip rule for permutations check `!used[i − 1]`?** It forces equal values to be placed in their input order. If the earlier copy is not used yet, using the later copy now would just repeat an ordering already found.
13. **Why is `break` safe when pruning sorted candidates, and when is it not?** Safe when all values are positive: every later candidate is bigger, so it also overshoots. Not safe with negatives or zeros (11b, trace 8).
14. **How would you return only the first solution?** Make the function return a boolean and stop as soon as a call returns true, as word search does with `||`.
15. **How do you make N-Queens faster?** Bitmasks for columns and diagonals and `Integer.lowestOneBit` to walk free columns (11c), symmetry (count half of the first row and double it), and no object allocation in the loop.
16. **Your backtracking prints the right answers, but the memory grows to gigabytes. Why?** It probably stores every result (2ⁿ lists). Stream them out, count them, or keep only the best instead (section 7 measured storing as 14× slower than visiting).

## 11. Scenario-based questions
> **In one line:** real work situations where backtracking decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **QA wants to test every combination of 18 boolean feature flags against a service.**
   That is 2¹⁸ = 262,144 configurations: generating them is instant (subsets), but running that many integration tests is not. Prune impossible combinations (flags that depend on others) during generation, and consider pairwise (all-pairs) testing, which covers every pair of flag values with only a few dozen configurations.
2. **A request-validation regex makes the API time out on long inputs that almost match.**
   That is catastrophic backtracking: the pattern can match the same text in many ways (nested quantifiers like `(\w+\s?)+`, or repeated `.*` groups), and on a failing input the engine tries them all. JDK 9+ caches some of these cases, so test the exact pattern on the deployed JDK with long failing inputs (measured: `(.*a){12}` still grew from 2 ms to 80 ms as the input went from 14 to 22 characters). Rewrite without the ambiguity (`^\w+(\s\w+)*$`), use possessive quantifiers or atomic groups, cap the input length, or use a linear-time engine for untrusted input.
3. **An on-call rota: 7 engineers, 14 days, nobody on call two days in a row, everyone at most 3 days, some days blocked. Find a valid rota.**
   Backtracking day by day. Prune immediately when someone exceeds 3 days or repeats. Try the engineer with the fewest remaining options first (most-constrained first). Stop at the first full rota. For bigger instances, a constraint solver does the same with smarter pruning.
4. **A dependency resolver picks versions for 30 packages, each with several versions and compatibility rules. It sometimes takes minutes.**
   That's backtracking over version choices. Speed it up by checking constraints as soon as a version is chosen (not at the end), trying the newest compatible versions first, and remembering conflicts ("learned" clauses) so the same bad combination isn't explored again. That is what SAT-based resolvers do.
5. **The admin UI lists every way to split a 12-person team into two groups of 6. Is that OK?**
   C(12, 6) / 2 = 462 splits: fine to list. For 40 people, C(40, 20) / 2 ≈ 6.9 × 10¹⁰: impossible to list. You would compute the best split with a smarter method instead.
6. **"A test generator creates every combination of 12 config flags × 3 browsers × 4 locales and the CI run takes 9 hours."**
   That's 2¹² × 3 × 4 = 49,152 runs. All of them are rarely needed. Prune with constraints while building, not after: in the backtracking, skip a branch as soon as a flag combination is invalid, so its whole subtree is never generated. Then switch from "all combinations" to **pairwise** coverage, where every pair of values appears together at least once (a few dozen runs). Keep the full set for a nightly job if it's still needed.
7. **"Our puzzle app's Sudoku solver sometimes takes seconds on hard puzzles."**
   Keep a bitmask of used digits per row, column and box (Day 35) so each check is O(1), and always fill the empty cell with the **fewest** remaining candidates first (the "most constrained" rule). That prunes the search tree enormously; typical hard puzzles then solve in milliseconds.
8. **"Support needs to list every valid IPv4 address that could come from a digit string typed without dots."**
   Backtrack over 4 parts, each 1 to 3 digits, value ≤ 255, and no leading zero unless the part is exactly "0"; stop when 4 parts use up the string exactly. At most 3⁴ = 81 branches, so it's instant (LeetCode 93).

9. **"The permission-combination generator shows the same role set twice when a role is listed twice in the config."**
   The input has duplicates, so equal elements at the same level create equal branches (11b, trace 5). Sort the roles and skip `a[i] == a[i − 1]` when `i > start`, or remove duplicates from the input first.
10. **"After a refactor, the seating planner finds only one arrangement instead of hundreds."**
    Someone dropped the `used[i] = false` line, so every element stays marked after the first full arrangement (11b, trace 8). Every change in "choose" needs its undo in "unchoose", in reverse order.
11. **"A budget tool searching for expense items that sum to an exact refund misses answers since credits (negative amounts) were added."**
    The search breaks out of the loop when an item is bigger than the remaining sum. With negative amounts a later item can bring the total back down, so that pruning is wrong (11b, trace 8). Remove the pruning, or prune with a bound that includes the negatives (remaining sum ≥ sum of all remaining negatives).
12. **"The Sudoku solver allocates a new board for every guess and the GC runs constantly."**
    Use one board and undo each guess on the way back (choose, explore, unchoose), with bitmasks for the used digits. Copying is only needed for the final answer.

## 11b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print each search step, so you can check every number in this note yourself.
>
> **Picture:** walking through a maze with a ball of string, and watching where you turn back.

Eight small runs that print the search as it happens: the decision tree, the choices tried, where pruning cuts, and what two classic bugs do.

```java
import java.util.*;                                            // lists, arrays

public class Day31Trace {                                      // eight small traces of the backtracking ideas in this note
    static StringBuilder log = new StringBuilder();            // printed lines of a trace
    static List<List<Integer>> out = new ArrayList<>();        // collected answers
    static int calls = 0;                                      // call counter

    static void subsetTree(int[] a, int i, List<Integer> path) { // subsets, drawing the decision tree
        log.append("  ").append("  ".repeat(i)).append(path).append(i == a.length ? "  <- leaf" : "").append('\n'); // one node per line
        if (i == a.length) return;                             // all decided
        subsetTree(a, i + 1, path);                            // leave a[i] out
        path.add(a[i]); subsetTree(a, i + 1, path); path.remove(path.size() - 1); // take it, explore, untake
    }
    static void perms(int[] a, boolean[] used, List<Integer> path, boolean skipDup, boolean undoUsed) { // permutations with switches
        if (path.size() == a.length) { out.add(new ArrayList<>(path)); return; } // full ordering
        for (int i = 0; i < a.length; i++) {                   // every element
            if (used[i]) continue;                             // already placed
            if (skipDup && i > 0 && a[i] == a[i - 1] && !used[i - 1]) continue; // equal values only in their original order
            used[i] = true; path.add(a[i]);                    // choose
            perms(a, used, path, skipDup, undoUsed);           // explore
            path.remove(path.size() - 1); if (undoUsed) used[i] = false; // unchoose (maybe half of it)
        }
    }
    static void subsetsDup(int[] a, int start, List<Integer> path, boolean skipDup) { // subsets by "which element next"
        out.add(new ArrayList<>(path));                        // every node is a subset
        for (int i = start; i < a.length; i++) {               // next element to add
            if (skipDup && i > start && a[i] == a[i - 1]) continue; // same value at the same level: skip
            path.add(a[i]); subsetsDup(a, i + 1, path, skipDup); path.remove(path.size() - 1); // choose, explore, unchoose
        }
    }
    static void combTrace(int[] c, int start, int remain, List<Integer> path) { // combination sum with a printed trace
        calls++;                                               // count
        if (remain == 0) { log.append("  ").append(path).append(" remain 0 -> FOUND\n"); return; } // hit
        StringBuilder tried = new StringBuilder();             // what this node tries
        for (int i = start; i < c.length; i++) {               // candidates from start
            if (c[i] > remain) { tried.append(" (").append(c[i]).append(" > ").append(remain).append(": break)"); break; } // prune
            tried.append(' ').append(c[i]);                    // tried
        }
        log.append("  ").append(path).append(" remain ").append(remain).append(" tries").append(tried).append('\n'); // the node
        for (int i = start; i < c.length && c[i] <= remain; i++) { path.add(c[i]); combTrace(c, i, remain - c[i], path); path.remove(path.size() - 1); } // recurse
    }
    static int pickTarget(int[] c, int start, int remain, boolean prune) { // each candidate once; count subsets with the exact sum
        int found = remain == 0 && start > 0 ? 1 : 0;          // a non-empty pick that hits the target
        for (int i = start; i < c.length; i++) {               // next candidate
            if (prune && c[i] > remain) break;                 // the usual pruning
            found += pickTarget(c, i + 1, remain - c[i], prune); // take it
        }
        return found;                                          // answers below this node
    }
    static int queens(int r, int n, int[] pos, boolean[] col, boolean[] d1, boolean[] d2) { // N-Queens, printing boards
        if (r == n) { for (int q : pos) { char[] row = new char[n]; Arrays.fill(row, '.'); row[q] = 'Q'; log.append("    ").append(row).append('\n'); } log.append('\n'); return 1; } // draw a board
        int ways = 0;                                          // solutions from here
        for (int c = 0; c < n; c++) {                          // every column
            calls++;                                           // a placement attempt
            if (col[c] || d1[r + c] || d2[r - c + n - 1]) continue; // attacked
            col[c] = d1[r + c] = d2[r - c + n - 1] = true; pos[r] = c; // place
            ways += queens(r + 1, n, pos, col, d1, d2);        // next row
            col[c] = d1[r + c] = d2[r - c + n - 1] = false;    // remove
        }
        return ways;                                           // done
    }
    static boolean word(char[][] g, String w, int r, int c, int k, List<String> path) { // word search, remembering the path
        if (k == w.length()) return true;                      // all letters matched
        if (r < 0 || c < 0 || r >= g.length || c >= g[0].length || g[r][c] != w.charAt(k)) return false; // off grid or wrong letter
        char saved = g[r][c]; g[r][c] = '#'; path.add(w.charAt(k) + "(" + r + "," + c + ")"); // mark and record
        boolean f = word(g, w, r + 1, c, k + 1, path) || word(g, w, r - 1, c, k + 1, path) || word(g, w, r, c + 1, k + 1, path) || word(g, w, r, c - 1, k + 1, path); // four directions
        g[r][c] = saved; if (!f) path.remove(path.size() - 1); // restore; keep the cell in the path only on success
        return f;                                              // result
    }

    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: the subsets decision tree for {1, 2, 3} (left = leave out, right = take)"); // header
        subsetTree(new int[]{1, 2, 3}, 0, new ArrayList<>()); System.out.print(log); log.setLength(0); // 15 nodes, 8 leaves

        System.out.println("Trace 2: permutations of {1, 2, 3} with used[]"); // header
        perms(new int[]{1, 2, 3}, new boolean[3], new ArrayList<>(), false, true); System.out.println("  " + out.size() + " orderings: " + out); out.clear(); // 6

        System.out.println("Trace 3: permutations of {1, 1, 2}"); // header
        perms(new int[]{1, 1, 2}, new boolean[3], new ArrayList<>(), false, true); System.out.println("  without the skip: " + out); out.clear(); // duplicates
        perms(new int[]{1, 1, 2}, new boolean[3], new ArrayList<>(), true, true); System.out.println("  with the skip:    " + out); out.clear(); // 3 distinct

        System.out.println("Trace 4: combination sum, candidates {2, 3, 6, 7}, target 7"); // header
        calls = 0; combTrace(new int[]{2, 3, 6, 7}, 0, 7, new ArrayList<>()); System.out.print(log); log.setLength(0); System.out.println("  " + calls + " calls"); // the dry run

        System.out.println("Trace 5: subsets of {1, 2, 2}"); // header
        subsetsDup(new int[]{1, 2, 2}, 0, new ArrayList<>(), false); System.out.println("  without the skip (" + out.size() + "): " + out); out.clear(); // 8 with repeats
        subsetsDup(new int[]{1, 2, 2}, 0, new ArrayList<>(), true); System.out.println("  with the skip (" + out.size() + "):    " + out); out.clear(); // 6 distinct

        System.out.println("Trace 6: the 4-Queens boards"); // header
        calls = 0; int w = queens(0, 4, new int[4], new boolean[4], new boolean[7], new boolean[7]); System.out.print(log); log.setLength(0); // draw them
        System.out.println("  " + w + " solutions after " + calls + " placement attempts (4^4 = 256 boards without pruning)"); // 2

        System.out.println("Trace 7: word search path for ABCCED"); // header
        char[][] g = {"ABCE".toCharArray(), "SFCS".toCharArray(), "ADEE".toCharArray()}; List<String> path = new ArrayList<>(); // the grid
        boolean found = false; for (int r = 0; r < 3 && !found; r++) for (int c = 0; c < 4 && !found; c++) found = word(g, "ABCCED", r, c, 0, path); // every start
        System.out.println("  found " + found + ": " + String.join(" -> ", path)); // the cells used
        System.out.println("  grid restored: " + new String(g[0]) + " " + new String(g[1]) + " " + new String(g[2])); // no '#' left

        System.out.println("Trace 8: two bugs"); // header
        perms(new int[]{1, 2, 3}, new boolean[3], new ArrayList<>(), false, false); System.out.println("  forgetting used[i] = false: " + out.size() + " ordering(s): " + out); out.clear(); // only one
        int[] neg = {-4, -3, -2};                              // sorted, all negative
        System.out.println("  {-4, -3, -2}, target -5: without pruning " + pickTarget(neg, 0, -5, false) + " answer(s), with 'break if c[i] > remain' " + pickTarget(neg, 0, -5, true)); // 1 vs 0
    }
}
```
```text
Trace 1: the subsets decision tree for {1, 2, 3} (left = leave out, right = take)
  []
    []
      []
        []  <- leaf
        [3]  <- leaf
      [2]
        [2]  <- leaf
        [2, 3]  <- leaf
    [1]
      [1]
        [1]  <- leaf
        [1, 3]  <- leaf
      [1, 2]
        [1, 2]  <- leaf
        [1, 2, 3]  <- leaf
Trace 2: permutations of {1, 2, 3} with used[]
  6 orderings: [[1, 2, 3], [1, 3, 2], [2, 1, 3], [2, 3, 1], [3, 1, 2], [3, 2, 1]]
Trace 3: permutations of {1, 1, 2}
  without the skip: [[1, 1, 2], [1, 2, 1], [1, 1, 2], [1, 2, 1], [2, 1, 1], [2, 1, 1]]
  with the skip:    [[1, 1, 2], [1, 2, 1], [2, 1, 1]]
Trace 4: combination sum, candidates {2, 3, 6, 7}, target 7
  [] remain 7 tries 2 3 6 7
  [2] remain 5 tries 2 3 (6 > 5: break)
  [2, 2] remain 3 tries 2 3 (6 > 3: break)
  [2, 2, 2] remain 1 tries (2 > 1: break)
  [2, 2, 3] remain 0 -> FOUND
  [2, 3] remain 2 tries (3 > 2: break)
  [3] remain 4 tries 3 (6 > 4: break)
  [3, 3] remain 1 tries (3 > 1: break)
  [6] remain 1 tries (6 > 1: break)
  [7] remain 0 -> FOUND
  10 calls
Trace 5: subsets of {1, 2, 2}
  without the skip (8): [[], [1], [1, 2], [1, 2, 2], [1, 2], [2], [2, 2], [2]]
  with the skip (6):    [[], [1], [1, 2], [1, 2, 2], [2], [2, 2]]
Trace 6: the 4-Queens boards
    .Q..
    ...Q
    Q...
    ..Q.

    ..Q.
    Q...
    ...Q
    .Q..

  2 solutions after 60 placement attempts (4^4 = 256 boards without pruning)
Trace 7: word search path for ABCCED
  found true: A(0,0) -> B(0,1) -> C(0,2) -> C(1,2) -> E(2,2) -> D(2,1)
  grid restored: ABCE SFCS ADEE
Trace 8: two bugs
  forgetting used[i] = false: 1 ordering(s): [[1, 2, 3]]
  {-4, -3, -2}, target -5: without pruning 1 answer(s), with 'break if c[i] > remain' 0
```
**What to notice:**
- Trace 1: the tree for 3 elements has 15 nodes and 8 leaves; the leaves come out in the order the note's section 3 prints them.
- Trace 2: `used[]` gives all 3! = 6 orderings, each once.
- Trace 3: with {1, 1, 2} and no skip, every ordering appears twice (the two 1s are swapped). The skip rule keeps 3 distinct orderings.
- Trace 4: this is the dry run of section 5, printed by the program: 10 calls, and every `break` happens at the first candidate that is too big.
- Trace 5: subsets of {1, 2, 2}: without the skip, [1, 2] and [2] appear twice (8 lists); with it, 6 distinct subsets.
- Trace 6: only 60 placement attempts find both 4-Queens boards; a blind search would build 4⁴ = 256 boards.
- Trace 7: the word path uses each cell once, and after the search the grid is back to `ABCE SFCS ADEE` (no `#` left).
- Trace 8: forgetting `used[i] = false` leaves elements marked forever, so only 1 ordering is found. With negative numbers, "break if c[i] > remain" cuts off the real answer [-3, -2] (1 answer without pruning, 0 with it).

## 11c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, rebuilt as a few lines of plain Java and checked against the real one.
>
> **Picture:** opening the back of a clock to see the gears that move the hands.

Section 7 explained `new ArrayList<>(path)`, `remove(int)` vs `remove(Object)` and `add`. Here are the other built-ins the note mentions, as simple code checked against the JDK on 1,000 random inputs, plus the bitmask N-Queens from section 6 checked against the boolean-array version for n = 1 to 10.

```java
import java.util.*;                                            // lists, random

public class Day31Builtins {                                   // simple versions of the other built-ins this note uses, checked against the JDK
    static int myLowestOneBit(int x) { return x & -x; }        // Integer.lowestOneBit: -x flips all bits above the lowest 1, so AND keeps only it; O(1)
    static int myBitCount(int x) { int c = 0; while (x != 0) { x &= x - 1; c++; } return c; } // Integer.bitCount: clear the lowest 1 until none are left; O(number of 1s)
    static int myIndexOf(List<Integer> list, Object o) {       // what remove(Object) searches first: equals from the front
        for (int i = 0; i < list.size(); i++) if (Objects.equals(list.get(i), o)) return i; // first equal element
        return -1;                                             // not there; O(n)
    }
    static void mySetLength(StringBuilder sb, int len) {       // StringBuilder.setLength(shorter): just lower the count
        while (sb.length() > len) sb.deleteCharAt(sb.length() - 1); // the JDK only changes the stored length: O(1); this loop shows the effect
    }
    static int queensBits(int n, int row, int cols, int d1, int d2) { // N-Queens with bitmasks and lowestOneBit
        if (row == n) return 1;                                // every row has a queen
        int free = ~(cols | d1 | d2) & ((1 << n) - 1);         // columns not attacked in this row
        int ways = 0;                                          // solutions below
        while (free != 0) {                                    // each free column
            int bit = Integer.lowestOneBit(free); free -= bit; // take the lowest free column
            ways += queensBits(n, row + 1, cols | bit, (d1 | bit) << 1, (d2 | bit) >> 1); // diagonals shift by one per row
        }
        return ways;                                           // done
    }
    static int queensArrays(int r, int n, boolean[] c, boolean[] a, boolean[] b) { // section 6's version
        if (r == n) return 1;                                  // complete
        int w = 0;                                             // solutions below
        for (int x = 0; x < n; x++) if (!c[x] && !a[r + x] && !b[r - x + n - 1]) { c[x] = a[r + x] = b[r - x + n - 1] = true; w += queensArrays(r + 1, n, c, a, b); c[x] = a[r + x] = b[r - x + n - 1] = false; } // place, recurse, remove
        return w;                                              // done
    }

    public static void main(String[] args) {                   // compare
        Random rnd = new Random(31); int ok = 0, total = 0;    // fixed seed, counters
        for (int k = 0; k < 1000; k++) {                       // random ints, negatives included
            int x = rnd.nextInt();                             // any int
            total++; if (myLowestOneBit(x) == Integer.lowestOneBit(x)) ok++; // lowestOneBit
            total++; if (myBitCount(x) == Integer.bitCount(x)) ok++; // bitCount
            List<Integer> l = new ArrayList<>(); for (int i = rnd.nextInt(6); i > 0; i--) l.add(rnd.nextInt(4)); // small list with repeats
            Integer v = rnd.nextInt(4); int idx = myIndexOf(l, v); List<Integer> copy = new ArrayList<>(l); copy.remove(v); // remove(Object) on the JDK list
            List<Integer> mine = new ArrayList<>(l); if (idx >= 0) mine.remove(idx); total++; if (mine.equals(copy)) ok++; // same as removing the first equal one
            StringBuilder a = new StringBuilder("abcdef"), b = new StringBuilder("abcdef"); int len = rnd.nextInt(7); mySetLength(a, len); b.setLength(len); total++; if (a.toString().equals(b.toString())) ok++; // setLength
        }
        for (int n = 1; n <= 10; n++) { total++; if (queensBits(n, 0, 0, 0, 0) == queensArrays(0, n, new boolean[n], new boolean[2 * n - 1], new boolean[2 * n - 1])) ok++; } // both N-Queens agree
        System.out.println("all checks: " + ok + "/" + total); // every simple version matched
        System.out.println("N-Queens counts n=1..10: " + java.util.stream.IntStream.rangeClosed(1, 10).mapToObj(n -> String.valueOf(queensBits(n, 0, 0, 0, 0))).reduce((p, q) -> p + " " + q).get()); // 1 0 0 2 10 4 40 92 352 724
        System.out.println("lowestOneBit(12) = " + Integer.lowestOneBit(12) + ", bitCount(12) = " + Integer.bitCount(12) + ", List.of(1, 2).add(3) throws " + tryAdd()); // 4, 2, and the exception name
    }
    static String tryAdd() { try { List.of(1, 2).add(3); return "nothing"; } catch (UnsupportedOperationException e) { return "UnsupportedOperationException"; } } // List.of is unmodifiable
}
```
```text
all checks: 4010/4010
N-Queens counts n=1..10: 1 0 0 2 10 4 40 92 352 724
lowestOneBit(12) = 4, bitCount(12) = 2, List.of(1, 2).add(3) throws UnsupportedOperationException
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Integer.lowestOneBit(x)` | `x & -x`: keeps only the lowest 1 bit | O(1) | O(1) |
| `Integer.bitCount(x)` | counts 1 bits (the JDK uses a few shifts and masks, or one CPU instruction) | O(1) | O(1) |
| `list.remove(Object o)` | searches from the front with `equals`, then shifts the rest left | O(n) | O(1) |
| `sb.setLength(shorter)` | lowers the stored length; the characters stay in the array but are ignored | O(1) | O(1) |
| `List.of(...)` | an unmodifiable list; `add` throws `UnsupportedOperationException` | O(n) to build | O(n) |
| `Arrays.sort(int[])` (candidates) | dual-pivot quicksort | O(n log n) | O(log n) |
| `System.nanoTime()` | reads a monotonic clock; only differences between two readings mean anything | O(1) | O(1) |

**Worth remembering:** use `setLength` to undo a shared `StringBuilder` in backtracking, and never `add` to a `List.of(...)` result.

## 12. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that backtracking becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Subsets (78), Subsets II (90), Permutations (46), Permutations II (47).
2. Combinations (77), Combination Sum (39), Combination Sum II (40), Combination Sum III (216).
3. Letter Combinations of a Phone Number (17), Generate Parentheses (22).
4. Word Search (79), Palindrome Partitioning (131), Restore IP Addresses (93).
5. N-Queens (51), N-Queens II (52), Sudoku Solver (37).
6. Partition to K Equal Sum Subsets (698) (backtracking with strong pruning).

**Practice:** solve [day-31-practice-problems.md](day-31-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 13. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Choose → explore → unchoose. Prune as early as possible.
- Subsets: in/out per element (2ⁿ). Permutations: `used[]` (n!). Combinations: a `start` index.
- Copy at the leaf: `new ArrayList<>(path)`. Remove the last element by **index**.
- Duplicates: sort, skip `a[i] == a[i−1]` at the same level.
- Sorted candidates: `break` once a candidate is too big (measured: 4.4× fewer calls).
- N-Queens: column + two diagonal arrays (`r + c`, `r − c + n − 1`). n = 8 tried 15,720 placements instead of 16.7 million boards.
- Grid paths: mark the cell, recurse, restore.

**Next:** Day 32, tries (prefix trees) for autocomplete and prefix search.
