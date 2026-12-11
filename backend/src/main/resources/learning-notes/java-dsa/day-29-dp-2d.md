# Day 29: 2D Dynamic Programming (grids, 0/1 knapsack, LCS, edit distance)

## 1. Simple explanation
> **In one line:** 2D DP fills a table where `dp[i][j]` answers the question for the first i items and the first j of something else.
>
> **Picture:** a multiplication table: each cell is built from cells you already filled above and to the left.

On Day 28 a state was **one number**: "step i", "amount x". Many problems need **two numbers** to describe where you are:
- a cell in a grid: **(row, column)**;
- "the first i items, with c kilos of room left": **(i, c)**;
- "the first i letters of word A and the first j letters of word B": **(i, j)**.

So the table becomes a **grid**: `dp[i][j]`. The recipe is the same as before: say what `dp[i][j]` means, think about the **last choice**, set the base cases (usually the first row and column), fill in an order where every cell's inputs are already filled, and read the answer (usually the bottom-right corner).

**Child-level picture: packing a school bag.** The bag holds 7 kg. You have a 1 kg book (worth 1 point), a 3 kg lunch box (4 points), a 4 kg laptop (5 points) and a 5 kg guitar (7 points). For each thing, you decide **take it or leave it**. If you take it, you have less room for the rest. A table with one row per thing and one column per "kilos of room left" lets you try every choice without ever repeating work. That is the **0/1 knapsack**.

Where you meet it at work:
- **`git diff`, code review tools:** the longest common subsequence (LCS) of two files decides which lines are "unchanged" and which are added or removed.
- **Spell check, "did you mean", fuzzy search in logs:** edit distance (Levenshtein) between two strings.
- **Bioinformatics:** sequence alignment is LCS / edit distance with costs.
- **Capacity planning:** which jobs to run on a machine with limited RAM (knapsack).
- **Robots and games:** counting or costing paths on a grid.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **2D state** | `dp[i][j]`: the answer for a subproblem described by two numbers |
| **Grid DP** | `dp[r][c]` built from the cells above and to the left |
| **0/1 knapsack** | Each item is taken **at most once**; maximise value within a weight limit |
| **Unbounded knapsack** | Each item can be taken **any number of times** (coin change, Day 28) |
| **Subsequence** | Characters (or lines) kept in order, with gaps allowed: `ace` is a subsequence of `abcde` |
| **LCS** | Longest common subsequence of two sequences |
| **Edit distance** | Fewest single-character inserts, deletes and replaces to turn one string into another |
| **Rolling array** | Keep only the previous row (or one row) of the table to save memory |
| **Reconstruction** | Walking back from the answer cell to recover the choices (items taken, the diff) |
| **Subsequence vs substring** | Characters in order with gaps allowed / one contiguous block (example: "ace" is a subsequence of "abcde", not a substring) |
| **Capacity** | The limit in a knapsack problem (weight, budget, time) (example: W = 4 kg) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Table / grid** | Boxes in rows and columns; each box holds one answer | `dp` with 3 rows and 4 columns has 12 boxes |
| **Cell** | One box of the table, found by its row and column | `dp[2][3]` is row 2, column 3 |
| **Prefix** | The first few items of a list or string | the prefixes of "cat" are "", "c", "ca", "cat" |
| **Base row / base column** | Row 0 and column 0: the answers for "nothing yet" | LCS with an empty string is 0 |
| **Fill order** | The order you fill the boxes so each box's inputs are already done | row by row, left to right |
| **Diagonal / up / left** | The box above-left, the box above, the box to the left | for `dp[i][j]`: `dp[i−1][j−1]`, `dp[i−1][j]`, `dp[i][j−1]` |
| **Walk-back** | Starting at the answer box and moving back to find which choices made it | knapsack: "row changed, so this item was taken" |
| **Tie** | Two choices give the same best number | LCS: up and left both 3, so either way is right |
| **Edit script** | The list of keeps, inserts, deletes and replaces between two strings | horse → ros: replace h, delete r, delete e |
| **Diff** | An edit script for lines of files: unchanged, added, removed | `git diff` shows `+` and `-` lines |
| **Pseudo-polynomial** | Fast while the number W is small, slow when W is a huge number | knapsack with W = 10⁹ is too slow |
| **Rolling / two rows** | Keeping only the rows you still need | LCS length with `prev` and `cur` |
| **Overflow** | A number grows past what its type can hold and wraps around | int paths in an 18 × 18 grid go negative (12b, trace 8) |
| **Hash of a line** | A short number made from a line, used to compare lines fast | equal lines always have equal hashes |

## 3. Grid DP: counting paths and the cheapest path
> **In one line:** each cell's answer comes from the cell above and the cell to the left.
>
> **Picture:** counting the routes through a city grid where you may only walk right or down.

```java
public class GridDp {  // the class that holds both grid methods
    // Number of right/down paths from top-left to bottom-right avoiding '#'.
    static long paths(String[] g) {  // takes the grid rows; '#' marks a blocked cell
        int R = g.length, C = g[0].length();  // R rows, C columns
        long[][] dp = new long[R][C];            // dp[r][c] = paths from (0,0) to (r,c)
        for (int r = 0; r < R; r++)  // go row by row, top to bottom
            for (int c = 0; c < C; c++) {  // and left to right inside each row
                if (g[r].charAt(c) == '#') { dp[r][c] = 0; continue; } // blocked: nobody gets here
                if (r == 0 && c == 0) { dp[r][c] = 1; continue; }      // the start
                long fromUp = r > 0 ? dp[r - 1][c] : 0;   // arrived by moving down
                long fromLeft = c > 0 ? dp[r][c - 1] : 0; // arrived by moving right
                dp[r][c] = fromUp + fromLeft;  // every path here came from above or from the left
            }
        return dp[R - 1][C - 1];  // the bottom-right corner holds the answer
    }

    // Smallest sum of a right/down path; one row of memory is enough.
    static int minPathSum(int[][] a) {  // takes the grid of numbers
        int R = a.length, C = a[0].length;  // R rows, C columns
        int[] row = new int[C];                  // row[c] = best sum to (current r, c)
        for (int r = 0; r < R; r++)  // row by row
            for (int c = 0; c < C; c++) {  // left to right
                if (r == 0 && c == 0) row[c] = a[0][0];  // the start cell costs its own number
                else if (r == 0) row[c] = row[c - 1] + a[r][c];       // first row: only from the left
                else if (c == 0) row[c] = row[c] + a[r][c];           // first column: only from above (old row[c])
                else row[c] = Math.min(row[c], row[c - 1]) + a[r][c]; // row[c] is still "above", row[c-1] is already "left"
            }
        return row[C - 1];  // the last cell of the last row
    }

    public static void main(String[] args) {  // runs the three examples
        System.out.println(paths(new String[]{"...", ".#.", "..."})); // 2 (around the block, either side)
        System.out.println(paths(new String[]{"....", "....", "...."})); // 10 = C(5, 2)
        System.out.println(minPathSum(new int[][]{{1, 3, 1}, {1, 5, 1}, {4, 2, 1}})); // 7: 1 → 3 → 1 → 1 → 1
    }
}
```
- **Counting paths** (only right or down): a cell is reached from above or from the left, so `dp[r][c] = dp[r−1][c] + dp[r][c−1]`, and a blocked cell is 0. For a 3 × 4 grid with no blocks, the answer is C(5, 2) = 10: choose which 2 of the 5 moves go down.
- **Cheapest path** uses `min` instead of `+`. One row of memory is enough: before you overwrite `row[c]`, it still holds the value from the row **above**, and `row[c − 1]` already holds the **left** neighbour in the current row.
- Why only right/down? Then every move goes "forward", so the states form a DAG (Day 26) and row-by-row order is a valid topological order. If moves can go in all four directions, there are cycles, and you need BFS or Dijkstra (Days 25 and 27) instead.

## 4. 0/1 knapsack: take it or leave it
> **In one line:** for each item and each capacity: skip the item, or take it and add its value to the best answer for the remaining capacity.
>
> **Picture:** packing a suitcase with a weight limit, choosing which gifts give the most joy.

```java
public class Knapsack {  // the class that runs every knapsack version
    public static void main(String[] args) {  // everything happens in main
        int[] w = {1, 3, 4, 5};                  // weights (GB of RAM each job needs)
        int[] v = {1, 4, 5, 7};                  // values (how much each job is worth)
        int W = 7;                               // capacity (GB available)
        int n = w.length;  // n = number of items

        // 2D: dp[i][c] = best value using only the first i items with capacity c
        int[][] dp = new int[n + 1][W + 1];      // row 0 = no items = all zeros
        for (int i = 1; i <= n; i++)  // one row per item
            for (int c = 0; c <= W; c++) {  // every capacity from 0 to W
                dp[i][c] = dp[i - 1][c];         // skip item i-1
                if (w[i - 1] <= c)               // take it, if it fits: value + best of the rest with less room
                    dp[i][c] = Math.max(dp[i][c], dp[i - 1][c - w[i - 1]] + v[i - 1]);  // best of skip and take
            }
        System.out.println("2D:          " + dp[n][W]); // 9 (weights 3 + 4)

        // Which items? Walk back: if the value changed from the row above, item i-1 was taken.
        StringBuilder taken = new StringBuilder();  // collects the taken item indexes
        for (int i = n, c = W; i >= 1; i--)  // start at the bottom-right corner and walk up
            if (dp[i][c] != dp[i - 1][c]) { taken.insert(0, (i - 1) + " "); c -= w[i - 1]; }  // value changed: item i-1 was taken, so use up its weight
        System.out.println("items:       " + taken.toString().trim()); // 1 2  (weights 3 and 4)

        // 1D, capacity loop DOWNWARDS: dp1[c - w] is still last row's value, so each item is used at most once
        int[] dp1 = new int[W + 1];  // one array: the row for the items seen so far
        for (int i = 0; i < n; i++)  // one item at a time
            for (int c = W; c >= w[i]; c--) dp1[c] = Math.max(dp1[c], dp1[c - w[i]] + v[i]);  // go down so dp1[c - w[i]] is still the old row
        System.out.println("1D down:     " + dp1[W]);  // 9

        // 1D, capacity loop UPWARDS: dp2[c - w] may already include item i, so items get reused
        int[] w2 = {2, 3}, v2 = {3, 4};          // a smaller example where reuse pays off
        int[] down = new int[7], up = new int[7]; // capacity 6
        for (int i = 0; i < 2; i++) {  // the two items
            for (int c = 6; c >= w2[i]; c--) down[c] = Math.max(down[c], down[c - w2[i]] + v2[i]); // 0/1: each once
            for (int c = w2[i]; c <= 6; c++) up[c] = Math.max(up[c], up[c - w2[i]] + v2[i]);       // reuse allowed
        }
        System.out.println("down " + down[6] + ", up " + up[6]); // down 7 (2 + 3), up 9 (2 + 2 + 2: item 0 three times)
    }
}
```
**The state:** `dp[i][c]` = the best value using only the first i items with capacity c. **The last choice:** item i − 1 is either skipped (`dp[i−1][c]`) or taken, if it fits (`dp[i−1][c − w] + v`).

**The table** for weights {1, 3, 4, 5}, values {1, 4, 5, 7}, capacity 0..7:
| items \ c | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
|---|---|---|---|---|---|---|---|---|
| none | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| + (1 kg, 1) | 0 | 1 | 1 | 1 | 1 | 1 | 1 | 1 |
| + (3 kg, 4) | 0 | 1 | 1 | 4 | 5 | 5 | 5 | 5 |
| + (4 kg, 5) | 0 | 1 | 1 | 4 | 5 | 6 | 6 | **9** |
| + (5 kg, 7) | 0 | 1 | 1 | 4 | 5 | 7 | 8 | **9** |

The answer is 9 (the 3 kg and 4 kg items). Walking back from the corner: row 4 equals row 3 at c = 7, so item 3 was skipped; row 3 differs from row 2, so item 2 was taken (c becomes 3); row 2 differs from row 1 at c = 3, so item 1 was taken (c becomes 0).

**The 1D version and the loop direction (the most-asked knapsack detail):**
- With one array, `dp1[c − w]` must still mean "**before** this item". Looping c **downwards** guarantees that: the smaller indexes are overwritten later. Each item is used at most once.
- Looping c **upwards** reads values that already include this item, so the item can be used again and again. That is the **unbounded** knapsack. With items {2 kg: 3, 3 kg: 4} and capacity 6, the downward loop gives 7 (both items) and the upward loop gives 9 (the 2 kg item three times), as the run above shows.

**Complexity:** O(n · W) time, O(W) space with one array. Note that W is a **number**, not a size. If W is 10⁹, the table is far too big. Knapsack is NP-hard in general; O(n · W) is called "pseudo-polynomial".

**Dry run: 1D knapsack with W = 4 and items (weight, value) = (1, 1), (3, 4), (4, 5)** (capacity loop goes **down**)

| After item | dp[0] | dp[1] | dp[2] | dp[3] | dp[4] |
|---|---|---|---|---|---|
| (none) | 0 | 0 | 0 | 0 | 0 |
| (1, 1) | 0 | 1 | 1 | 1 | 1 |
| (3, 4) | 0 | 1 | 1 | 4 | **5** (= dp[1] + 4) |
| (4, 5) | 0 | 1 | 1 | 4 | 5 (a tie: item 3 alone, or items 1 + 2) |

Going **up** in capacity would let item (1, 1) be reused: dp[4] would become 4 after the first item alone. That's the unbounded knapsack.

## 5. Longest common subsequence and a tiny `diff`
> **In one line:** equal last characters extend the LCS by 1; otherwise drop one character from either string and keep the better result.
>
> **Picture:** two people's shopping lists: the longest list of items both bought, in the same order.

```java
import java.util.ArrayList;                      // diff lines
import java.util.Collections;                    // reverse
import java.util.List;                           // list type

public class Lcs {  // the class for the line diff
    public static void main(String[] args) {  // everything happens in main
        String[] a = {"start", "load config", "connect db", "serve", "stop"};          // old log steps
        String[] b = {"start", "connect db", "warm cache", "serve", "drain", "stop"};  // new log steps
        int n = a.length, m = b.length;  // n old lines, m new lines
        int[][] dp = new int[n + 1][m + 1];      // dp[i][j] = LCS length of a[0..i) and b[0..j)
        for (int i = 1; i <= n; i++)  // every prefix of a
            for (int j = 1; j <= m; j++)  // every prefix of b
                if (a[i - 1].equals(b[j - 1])) dp[i][j] = dp[i - 1][j - 1] + 1;  // same last line: keep it
                else dp[i][j] = Math.max(dp[i - 1][j], dp[i][j - 1]);          // drop the last line of a or of b
        System.out.println("common lines: " + dp[n][m]);                       // 4

        List<String> diff = new ArrayList<>();   // walk back from the corner to rebuild a diff
        int i = n, j = m;  // start at the bottom-right corner
        while (i > 0 || j > 0) {  // until both lists are used up
            if (i > 0 && j > 0 && a[i - 1].equals(b[j - 1])) { diff.add("  " + a[i - 1]); i--; j--; } // unchanged
            else if (j > 0 && (i == 0 || dp[i][j - 1] >= dp[i - 1][j])) { diff.add("+ " + b[j - 1]); j--; } // added in b
            else { diff.add("- " + a[i - 1]); i--; }                                                 // removed from a
        }
        Collections.reverse(diff);               // we built it backwards
        for (String line : diff) System.out.println(line);  // print the diff top to bottom
    }
}
```
- **The state:** `dp[i][j]` = the LCS length of the first i lines of a and the first j lines of b.
- **The last choice:** if the last lines are equal, keep them both: `dp[i−1][j−1] + 1`. Otherwise one of them is not in the LCS: `max(dp[i−1][j], dp[i][j−1])`.
- **Base cases:** row 0 and column 0 are 0 (one side is empty). Java's zero-filled arrays already give this.
- **Reconstruction = a diff:** equal lines are "unchanged", a step left is an **added** line (`+`), a step up is a **removed** line (`−`). Real `git diff` uses Myers' algorithm, which finds the same kind of shortest edit script faster when the files are similar, but the idea is this table.

## 6. Edit distance (Levenshtein)
> **In one line:** the fewest inserts, deletes and replacements to turn one string into another.
>
> **Picture:** a spell-checker counting how many key presses separate your typo from the real word.

```java
public class EditDistance {  // the class for the edit distance
    // Fewest single-character inserts, deletes or replaces to turn s into t.
    static int edit(String s, String t) {  // returns the edit distance from s to t
        int n = s.length(), m = t.length();  // n and m are the two lengths
        int[][] dp = new int[n + 1][m + 1];      // dp[i][j] = edits to turn s[0..i) into t[0..j)
        for (int i = 0; i <= n; i++) dp[i][0] = i; // delete all i characters
        for (int j = 0; j <= m; j++) dp[0][j] = j; // insert all j characters
        for (int i = 1; i <= n; i++)  // every prefix of s
            for (int j = 1; j <= m; j++) {  // every prefix of t
                if (s.charAt(i - 1) == t.charAt(j - 1)) dp[i][j] = dp[i - 1][j - 1]; // same last char: free
                else dp[i][j] = 1 + Math.min(dp[i - 1][j - 1],        // replace s's last char with t's
                                    Math.min(dp[i - 1][j],            // delete s's last char
                                             dp[i][j - 1]));          // insert t's last char
            }
        return dp[n][m];  // the bottom-right corner is the answer
    }

    public static void main(String[] args) {  // runs the three examples
        System.out.println(edit("horse", "ros"));          // 3
        System.out.println(edit("timeout", "timeuot"));    // 2 (a swap costs two replaces here)
        System.out.println(edit("", "abc"));               // 3
    }
}
```
- **The state:** `dp[i][j]` = the fewest edits to turn the first i characters of s into the first j characters of t.
- **Base cases:** `dp[i][0] = i` (delete everything), `dp[0][j] = j` (insert everything).
- **The last choice:** if the last characters match, no edit is needed. Otherwise, the cheapest of **replace** (diagonal), **delete** (up) and **insert** (left), plus 1.
- `horse → ros` = 3: replace h with r (rorse), delete r (rose), delete e (ros).
- `timeout → timeuot` = 2: a swap of two neighbouring letters costs two replaces. (The Damerau variant adds a "transpose" move, which makes it 1.)

**Dry run: `"horse"` → `"ros"`** (dp[i][j] = the cost for the first i characters of horse and the first j of ros)

| | "" | r | o | s |
|---|---|---|---|---|
| **""** | 0 | 1 | 2 | 3 |
| **h** | 1 | 1 | 2 | 3 |
| **o** | 2 | 2 | 1 | 2 |
| **r** | 3 | 2 | 2 | 2 |
| **s** | 4 | 3 | 3 | 2 |
| **e** | 5 | 4 | 4 | **3** |

Each cell is min(up + 1 (delete), left + 1 (insert), diagonal + (0 if the characters match, else 1)). Example: the cell (o, o) = diagonal (h, r) = 1 + 0 = **1**. The answer is 3: replace h → r, delete r, delete e.

## 7. Memory: the full table vs two rows (measured)
> **In one line:** when a row needs only the previous row, keep two rows instead of the whole table.
>
> **Picture:** writing on two lines of a notebook and erasing the older one, instead of filling a whole notebook.

LCS on two random strings over 4 letters, JDK 21 on this box:
| Length of each string | Two rows (`int[2][m+1]`) | Full table (`int[n+1][m+1]`) |
|---|---|---|
| 5,000 | 66 ms, about 40 KB | 117 ms, about 100 MB |
| 20,000 | 1,308 ms, about 160 KB | 3,645 ms with the default 4 GB heap; **`OutOfMemoryError`** with `-Xmx256m` (it needs about 1.6 GB) |

Two lessons: a 2D table of n × m `int`s costs **4 · n · m bytes**, which you must check against the memory limit; and the two-row version is also **faster**, because two small rows stay in the CPU cache. The price: with only two rows you can't walk back to rebuild the subsequence. (Hirschberg's algorithm rebuilds it in linear space with a divide-and-conquer trick, if you ever need that.)

The two-row loop:
```java
int[] prev = new int[m + 1], cur = new int[m + 1];      // row i-1 and row i
for (int i = 1; i <= n; i++) {  // one row per character of a
    for (int j = 1; j <= m; j++)  // every column of the row
        cur[j] = a[i - 1] == b[j - 1] ? prev[j - 1] + 1  // diagonal comes from the previous row
                                      : Math.max(prev[j], cur[j - 1]); // up = prev row, left = this row
    int[] t = prev; prev = cur; cur = t;                 // swap the arrays: no copying, O(1)
}
// answer: prev[m]  (after the last swap, prev holds row n)
```

## 8. How it works inside
> **In one line:** 2D arrays as arrays of rows, cache effects, and `char` access, measured.
>
> **Picture:** the shelves behind the table.

**`new int[n + 1][m + 1]`:** Java has no true 2D arrays. This is an array of n + 1 references, each pointing to its own `int[m + 1]` object (16-byte header + 4 bytes per element). The JVM zero-fills them all, which is why base rows of 0 come for free. `dp[i][j]` means two steps: load the row reference `dp[i]`, then index `j` inside it, each with a bounds check. Looping with `j` on the inside walks one row in memory order, which is cache-friendly. Swapping the loops (`i` inside) jumps between rows on every step and can be several times slower.

**`String.charAt(i)`:** since JDK 9 a `String` stores a `byte[]` (Latin-1 when every character fits in one byte, otherwise UTF-16) plus a `coder` flag. `charAt` checks the index and reads one byte (or two). O(1). For tight loops, `s.toCharArray()` once (O(n) copy) and then plain array reads are a little faster.

**`String.equals` in the LCS of lines:** checks the same object, then the length and coder, then compares the bytes. O(length). Comparing whole lines is O(line length) per cell, so diff tools first **hash** each line to an `int` and compare the hashes (equal hashes are then confirmed).

**`Math.min(a, Math.min(b, c))`:** two comparisons, O(1). `Math.min(int, int)` is `(a <= b) ? a : b`.

**`StringBuilder.insert(0, s)`** (used once in the knapsack walk-back): shifts the existing characters right, O(current length). Fine for a few items; for long outputs, append and reverse once.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
public class Day29Inside {  // the class with the simple versions
    // What `new int[rows][cols]` does: one outer array of references, then one row object per slot
    static int[][] makeGrid(int rows, int cols) {  // builds a rows x cols table of zeros
        int[][] g = new int[rows][];              // the outer array: `rows` empty (null) row slots
        for (int i = 0; i < rows; i++) {          // visit every slot
            g[i] = new int[cols];                 // a separate int[] object, already zero-filled by the JVM
        }
        return g;                                 // O(rows × cols) time and memory
    }

    // What Math.min(a, b) does for int: one comparison
    static int myMin(int a, int b) {  // the smaller of two numbers
        return (a <= b) ? a : b;                  // O(1)
    }

    // What String.charAt(i) does for a Latin-1 string: a bounds check, then one array read
    static char myCharAt(byte[] value, int i) {  // one character of a Latin-1 string
        if (i < 0 || i >= value.length)           // the bounds check
            throw new StringIndexOutOfBoundsException(i); // same exception the JDK throws
        return (char) (value[i] & 0xFF);          // one byte → 0..255 → a char; O(1)
    }

    // What StringBuilder.insert(0, c) does: shift everything right by one, then write at the front
    static int insertFront(char[] buf, int len, char c) {  // inserts c at the front of buf, returns the new length
        for (int k = len; k > 0; k--) buf[k] = buf[k - 1]; // move each char one step right: O(len)
        buf[0] = c;                               // write the new char in the free front slot
        return len + 1;                           // the new length
    }

    public static void main(String[] args) {  // runs every simple version
        int[][] dp = makeGrid(3, 4);              // a 3 × 4 table of zeros
        System.out.println(dp.length + " rows, " + dp[0].length + " cols, dp[2][3] = " + dp[2][3]); // 3 rows, 4 cols, dp[2][3] = 0
        System.out.println(myMin(7, myMin(3, 5))); // 3, like Math.min(a, Math.min(b, c))
        byte[] abc = {'a', 'b', 'c'};             // how "abc" is stored inside a String (Latin-1)
        System.out.println(myCharAt(abc, 1));     // b
        char[] buf = new char[8];                 // room for 8 chars
        int len = 0;                              // nothing stored yet
        for (char c : "CBA".toCharArray()) len = insertFront(buf, len, c); // insert C, then B in front, then A
        System.out.println(new String(buf, 0, len)); // ABC (each insert shifted the rest: O(n²) for n inserts)
    }
}
```
**Output:**
```
3 rows, 4 cols, dp[2][3] = 0
3
b
ABC
```
| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `new int[r][c]` | `makeGrid` | O(r·c) | O(r·c) |
| `Math.min(a, b)` | `myMin` | O(1) | O(1) |
| `s.charAt(i)` | `myCharAt` | O(1) | O(1) |
| `sb.insert(0, c)` | `insertFront` | O(current length) | O(1) (plus growth) |

## 9. Complexity summary
> **In one line:** how much time and memory each 2D dynamic programming operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | States | Work per state | Time | Space (optimised) |
|---|---|---|---|---|
| Grid paths / min path sum (R × C) | R · C | O(1) | O(R · C) | O(C) |
| 0/1 knapsack (n items, capacity W) | n · W | O(1) | O(n · W) | O(W) |
| Unbounded knapsack | W (or n · W) | O(n) / O(1) | O(n · W) | O(W) |
| LCS (lengths n, m) | n · m | O(1) | O(n · m) | O(min(n, m)) for the length only |
| Edit distance | n · m | O(1) | O(n · m) | O(min(n, m)) for the number only |
| Rebuilding the choices | | | O(n + m) walk | needs the full table |

## 10. Common mistakes
> **In one line:** the bugs people really make with 2D dynamic programming, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Off-by-one between `dp` indexes and string indexes.** `dp[i][j]` is about the first i characters, so the last character is `s.charAt(i − 1)`. Make the table (n + 1) × (m + 1).
2. **Forgetting the base row and column** in edit distance (`dp[i][0] = i`, `dp[0][j] = j`). LCS gets them for free (zeros); edit distance doesn't.
3. **1D knapsack with the capacity loop going upwards.** It silently becomes the unbounded knapsack.
4. **Swapping LCS (subsequence, gaps allowed) and longest common substring (contiguous).** For a substring, a mismatch resets to 0 (`dp[i][j] = 0`) and the answer is the maximum cell, not the corner.
5. **A table too big for memory.** Compute 4 · n · m bytes before coding. Use two rows when only the number is needed.
6. **Reconstructing from a rolled (two-row) table.** The earlier rows are gone. Keep the full table, or store the choices separately.
7. **Grid DP with moves in all directions.** That has cycles; use BFS/Dijkstra.
8. **Knapsack with a huge W.** O(n · W) is not polynomial in the input size. If W is 10⁹ but values are small, swap the roles: `dp[value] = min weight`.

### Every-corner checklist (run through it before you say "done")
- **Empty strings or zero capacity:** LCS with an empty string is 0. The edit distance from "" to t is `t.length()` (all inserts). Knapsack with W = 0 gives 0. The `n + 1` by `m + 1` table handles all of these through its row and column 0.
- **Blocked cells:** in grid path counting, an obstacle at the start or the end makes the answer 0. Obstacles in the first row or column block every cell after them.
- **Negative costs** in a min-path grid are fine (no cycles, because moves go only right and down). Negative weights in a knapsack make no sense, so reject them.
- **Overflow:** path counts in a 100 × 100 grid are about 10⁵⁸. Use mod 10⁹ + 7, or `BigInteger` if the exact value is needed.
- **Reconstruction:** to print the LCS or the edit script, keep the full table (or the choices), and walk back from `dp[n][m]`. Ties decide *which* optimal answer you print, so state the rule.
- **Memory:** a 10⁴ × 10⁴ `int` table is 400 MB. Use two rows when you only need the number.
- **Case and Unicode:** decide whether 'A' equals 'a' before you compare characters. Emoji take two `char`s each.

### More corners (checked in the runnable sections below)
- **A 1 × 1 grid:** one path (if it is open), and the cost is the cell itself. A blocked start or end gives 0 paths.
- **A single row or single column:** only one route; one blocked cell makes everything after it 0.
- **Items heavier than the capacity:** they never fit; their row copies the row above.
- **Ties in the walk-back** decide which LCS or edit script you print (12b, traces 5 and 6). Say your tie rule when the output must match exactly.
- **Missing base cases** in edit distance give 0 for "" → "abc" while "cat" → "cut" still looks right (12b, trace 7). Test with empty strings and different lengths.
- **`int` path counts** go wrong at 18 × 18 and `long` at 35 × 35 (12b, trace 8).
- **`Arrays.copyOfRange` past the end pads with zeros** instead of throwing (12c).
- **The 1D knapsack loop direction** turns 0/1 into unbounded silently (12b, trace 4).

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about 2D dynamic programming, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What changes from 1D to 2D DP?** The state needs two numbers. The table is a grid, base cases are usually a row and a column, and the fill order must have each cell's inputs ready (usually row by row, left to right).
2. **0/1 knapsack recurrence?** `dp[i][c] = max(dp[i−1][c], dp[i−1][c − w_i] + v_i)` if `w_i ≤ c`. O(n · W).
3. **Why does the 1D knapsack loop go backwards?** So that `dp[c − w]` still holds the value without the current item. Forwards allows reuse (unbounded).
4. **Is knapsack polynomial?** No. O(n · W) is pseudo-polynomial: W can be exponential in its number of digits. The decision problem is NP-complete.
5. **LCS recurrence?** Equal last characters: `dp[i−1][j−1] + 1`; otherwise `max(dp[i−1][j], dp[i][j−1])`. O(n · m).
6. **How do you print the LCS?** Walk back from `dp[n][m]`: diagonal on a match, otherwise move toward the larger neighbour; reverse at the end.
7. **Edit distance recurrence?** Match: `dp[i−1][j−1]`. Otherwise `1 + min(replace dp[i−1][j−1], delete dp[i−1][j], insert dp[i][j−1])`. Base: `dp[i][0] = i`, `dp[0][j] = j`.
8. **How do you reduce LCS memory?** Keep two rows: O(m) space. Only the length is then available, unless you use Hirschberg's algorithm.
9. **Unique paths in an m × n grid without obstacles?** C(m + n − 2, m − 1), or the DP. With obstacles, DP with blocked cells set to 0.
10. **How is `diff` related to LCS?** The unchanged lines are a longest common subsequence; everything else is an addition or a deletion.

11. **Why is the table (n + 1) × (m + 1), not n × m?** Row 0 and column 0 stand for "empty prefix". They hold the base cases, so the loops need no special `if` for the first character.
12. **Can you fill the LCS table column by column instead?** Yes. Any order works as long as up, left and diagonal are done first. Row by row is faster in Java, because each row is one array in memory.
13. **Longest common substring vs subsequence?** For a substring, a mismatch sets the cell to 0 and the answer is the biggest cell anywhere. For a subsequence, a mismatch takes max(up, left) and the answer is the corner.
14. **How do you count the paths when the grid is 10⁵ × 10⁵ with no blocks?** Not with a table (10¹⁰ cells). Use the formula C(R + C − 2, R − 1) mod p with factorials and modular inverses: O(R + C).
15. **Knapsack with capacity 10⁹ but values at most 100 each and 100 items?** Swap the roles: `dp[value] = the least weight that reaches this value`, for values up to 10⁴. The answer is the biggest value whose weight is ≤ W.
16. **How do you test a 2D DP?** Compare with brute force (try every subset, or every alignment) on many tiny random inputs, and add the edge cases: empty strings, W = 0, a 1 × 1 grid, blocked start.

## 12. Scenario-based questions
> **In one line:** real work situations where 2D dynamic programming decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A deploy tool shows config changes as "everything removed, everything added" when one line is inserted at the top. Fix it.**
   It is comparing line i with line i. Compute the LCS of the two line lists (hash each line first) and print unchanged / added / removed lines from the walk-back, like section 5.
2. **Support search: users type service names with typos ("paymnet-servce"). Suggest the right service from 3,000 names.**
   Edit distance from the query to each name (O(len²) each, so 3,000 × ~400 operations is instant), and suggest the smallest few, maybe only within a distance of 2 or 3. For millions of names, index them first (a BK-tree, or n-gram candidates) and run edit distance only on the candidates.
3. **A batch scheduler has 64 GB of RAM and 200 jobs, each with a RAM need (whole GB) and a business value. Pick jobs to maximise value.**
   0/1 knapsack with W = 64 (GB): 200 × 65 states, trivial. If RAM were measured in bytes (W ≈ 6.9 × 10¹⁰), round to GB or MB first, or use the value-indexed version if values are small.
4. **An LCS-based log comparison job gets `OutOfMemoryError` on two 50,000-line logs.**
   The full table is 50,001² × 4 bytes ≈ 10 GB. If only a similarity score is needed, use two rows (O(m) memory). If the diff is needed, split the logs at lines that match uniquely (the patience-diff idea), use Myers' algorithm, or Hirschberg's linear-space LCS.
5. **A robot warehouse grid has blocked shelves. Operations want "how many shortest routes" from the dock to each shelf, moving only right/down.**
   Grid path counting with blocked cells = 0 (section 3), modulo a prime if it can get large. If the robot may move in all four directions, use BFS with path counting instead (layers by distance).
6. **"Our 'did you mean?' feature computes edit distance between the typed word and all 200,000 dictionary words on every keystroke. It's slow."**
   One edit distance costs O(m·n), and doing it 200,000 times per keystroke is far too much. Filter first: skip words whose length differs from the typed word's by more than the allowed edits (2), compare only words that share the first letter or a bigram, and stop a row early once every cell in it is above the limit (the banded DP). Keep two rows, not the full table (Section 7). At larger scale, use a BK-tree or a trie walk that carries the DP row down the trie (Day 32).
7. **"A video tool must show the longest common sequence of scenes between two edits of 20,000 scenes each, and an `int[20001][20001]` table needs 1.6 GB."**
   Two rows give the **length** in O(m) memory, but rebuilding the actual sequence needs the full table. Hirschberg's algorithm splits the problem in the middle using two two-row passes (forward and backward) and recurses, giving the sequence in O(n + m) memory and still O(n·m) time (4 × 10⁸ steps, a few seconds).
8. **"Finance wants the maximum profit from at most two buy-then-sell trades over a year of daily prices."**
   A small state machine DP: keep four numbers through the days, `buy1`, `sell1`, `buy2`, `sell2` (best balance after each step). Each day: `buy1 = max(buy1, −p)`, `sell1 = max(sell1, buy1 + p)`, `buy2 = max(buy2, sell1 − p)`, `sell2 = max(sell2, buy2 + p)`. O(n) time, O(1) space (LeetCode 123).

9. **"A teammate's unique-paths service returns negative numbers for 20 × 20 grids."**
   The count for 20 × 20 is C(38, 19) = 35,345,263,800, far above `int`'s limit, so the sum wraps around (it already breaks at 18 × 18, 12b trace 8). Use `long` (safe up to 34 × 34), a modulus if the spec allows, or `BigInteger`. Add `Math.addExact` in tests so overflow throws instead of hiding.
10. **"Our edit-distance check says the empty name and 'abc' are identical."**
   The base row and column were never set, so they stayed 0 (12b trace 7). Set `dp[i][0] = i` and `dp[0][j] = j`, and add tests with empty strings and strings of different lengths.
11. **"Budget planner: pick projects (cost, benefit) within ₹50 lakh, but costs come in rupees, so W = 5,000,000 and 300 projects."**
   300 × 5,000,001 cells is 1.5 × 10⁹ steps: slow but possible with one array (20 MB). Better: round costs to thousands of rupees (W = 5,000) if the business accepts that, or use `dp[benefit] = least cost` when benefits are small numbers.
12. **"The diff tool shows a different (but correct) set of changed lines than git does."**
   Many diffs have the same minimum size; ties in the walk-back choose one (12b trace 5 shows one LCS out of three). git uses Myers' algorithm with its own tie rules, and options like `--patience` change them. Both are correct; if users need matching output, use the same algorithm and tie rule.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print each table cell by cell, so you can check every number in this note yourself.
>
> **Picture:** watching a builder lay bricks row by row instead of only seeing the finished wall.

Eight small runs that print the tables the note describes, so you can follow each 2D DP one cell at a time. Read a table row by row: every cell uses only cells above it and to its left.

```java
import java.math.BigInteger;                                   // exact big numbers for trace 8
import java.util.*;                                            // Arrays, lists

public class Day29Trace {                                      // eight small traces of the 2D DP ideas in this note
    static String row(int[] a) { StringBuilder sb = new StringBuilder(); for (int x : a) sb.append(String.format("%3d", x)); return sb.toString(); } // one table row, 3 chars per cell
    static String row(long[] a) { StringBuilder sb = new StringBuilder(); for (long x : a) sb.append(String.format("%4d", x)); return sb.toString(); } // same for long

    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: path-count table for {\"...\", \".#.\", \"...\"}"); // header
        String[] g = {"...", ".#.", "..."};                    // the grid from section 3
        long[][] p = new long[3][3];                           // dp[r][c] = paths to (r, c)
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) { // row by row
            if (g[r].charAt(c) == '#') p[r][c] = 0;            // blocked
            else if (r == 0 && c == 0) p[r][c] = 1;            // start
            else p[r][c] = (r > 0 ? p[r - 1][c] : 0) + (c > 0 ? p[r][c - 1] : 0); // above + left
        }
        for (long[] x : p) System.out.println("  " + row(x));   // print the table
        long[][] q = new long[3][4];                           // a 3 x 4 grid with no blocks
        for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) q[r][c] = (r == 0 || c == 0) ? 1 : q[r - 1][c] + q[r][c - 1]; // edges have 1 path
        for (long[] x : q) System.out.println("  " + row(x));   // last cell is 10 = C(5, 2)

        System.out.println("Trace 2: one-row min path sum on {{1,3,1},{1,5,1},{4,2,1}}"); // header
        int[][] a = {{1, 3, 1}, {1, 5, 1}, {4, 2, 1}};         // section 3's grid
        int[] one = new int[3];                                // the single row
        for (int r = 0; r < 3; r++) {                          // each grid row
            for (int c = 0; c < 3; c++) {                      // each column
                if (r == 0 && c == 0) one[c] = a[0][0];         // start
                else if (r == 0) one[c] = one[c - 1] + a[r][c]; // only from the left
                else if (c == 0) one[c] = one[c] + a[r][c];     // only from above
                else one[c] = Math.min(one[c], one[c - 1]) + a[r][c]; // above or left
            }
            System.out.println("  after row " + r + ": " + Arrays.toString(one)); // the row after it is rewritten
        }

        System.out.println("Trace 3: 2D knapsack table, w {1,3,4,5}, v {1,4,5,7}, W = 7"); // header
        int[] w = {1, 3, 4, 5}, v = {1, 4, 5, 7}; int W = 7, n = 4; // section 4's items
        int[][] k = new int[n + 1][W + 1];                     // row 0 = no items
        for (int i = 1; i <= n; i++) for (int c = 0; c <= W; c++) { // fill rows
            k[i][c] = k[i - 1][c];                             // skip
            if (w[i - 1] <= c) k[i][c] = Math.max(k[i][c], k[i - 1][c - w[i - 1]] + v[i - 1]); // take
        }
        for (int i = 0; i <= n; i++) System.out.println("  row " + i + ":" + row(k[i])); // print the table
        for (int i = n, c = W; i >= 1; i--) {                  // walk back from the corner
            boolean took = k[i][c] != k[i - 1][c];             // changed from the row above?
            System.out.println("  item " + (i - 1) + " at c=" + c + ": " + (took ? "taken" : "skipped")); // the decision
            if (took) c -= w[i - 1];                           // use up its weight
        }

        System.out.println("Trace 4: one array, items {2 kg: 3, 3 kg: 4}, capacity 6"); // header
        int[] w2 = {2, 3}, v2 = {3, 4};                        // the small example
        int[] down = new int[7], up = new int[7];              // two arrays
        for (int i = 0; i < 2; i++) {                          // each item
            for (int c = 6; c >= w2[i]; c--) down[c] = Math.max(down[c], down[c - w2[i]] + v2[i]); // downwards: once
            for (int c = w2[i]; c <= 6; c++) up[c] = Math.max(up[c], up[c - w2[i]] + v2[i]);       // upwards: reuse
            System.out.println("  after item " + i + ": down " + Arrays.toString(down) + "  up " + Arrays.toString(up)); // both arrays
        }

        System.out.println("Trace 5: LCS table of ABCBDAB and BDCABA"); // header
        String s = "ABCBDAB", t = "BDCABA";                     // the classic textbook pair
        int[][] L = new int[s.length() + 1][t.length() + 1];    // zero row and column
        for (int i = 1; i <= s.length(); i++) for (int j = 1; j <= t.length(); j++) // fill
            L[i][j] = s.charAt(i - 1) == t.charAt(j - 1) ? L[i - 1][j - 1] + 1 : Math.max(L[i - 1][j], L[i][j - 1]); // match or drop one
        System.out.println("      " + String.join("  ", t.split(""))); // column letters
        for (int i = 1; i <= s.length(); i++) System.out.println("  " + s.charAt(i - 1) + " " + row(Arrays.copyOfRange(L[i], 1, t.length() + 1))); // rows
        StringBuilder lcs = new StringBuilder();               // rebuild one LCS
        for (int i = s.length(), j = t.length(); i > 0 && j > 0; ) { // from the corner
            if (s.charAt(i - 1) == t.charAt(j - 1)) { lcs.append(s.charAt(i - 1)); i--; j--; } // diagonal: part of the LCS
            else if (L[i - 1][j] >= L[i][j - 1]) i--; else j--; // follow the bigger neighbour
        }
        System.out.println("  length " + L[s.length()][t.length()] + ", one LCS = " + lcs.reverse()); // 4

        System.out.println("Trace 6: edit distance horse -> ros, with the operations"); // header
        String x = "horse", y = "ros";                         // section 6's pair
        int[][] e = new int[6][4];                             // the table
        for (int i = 0; i <= 5; i++) e[i][0] = i;              // delete all
        for (int j = 0; j <= 3; j++) e[0][j] = j;              // insert all
        for (int i = 1; i <= 5; i++) for (int j = 1; j <= 3; j++) // fill
            e[i][j] = x.charAt(i - 1) == y.charAt(j - 1) ? e[i - 1][j - 1] : 1 + Math.min(e[i - 1][j - 1], Math.min(e[i - 1][j], e[i][j - 1])); // the recurrence
        List<String> ops = new ArrayList<>();                  // operations, built backwards
        for (int i = 5, j = 3; i > 0 || j > 0; ) {             // walk back
            if (i > 0 && j > 0 && x.charAt(i - 1) == y.charAt(j - 1) && e[i][j] == e[i - 1][j - 1]) { ops.add("keep " + x.charAt(i - 1)); i--; j--; } // free diagonal
            else if (i > 0 && j > 0 && e[i][j] == e[i - 1][j - 1] + 1) { ops.add("replace " + x.charAt(i - 1) + "->" + y.charAt(j - 1)); i--; j--; } // paid diagonal
            else if (i > 0 && e[i][j] == e[i - 1][j] + 1) { ops.add("delete " + x.charAt(i - 1)); i--; } // up
            else { ops.add("insert " + y.charAt(j - 1)); j--; } // left
        }
        Collections.reverse(ops);                              // front to back
        System.out.println("  distance " + e[5][3] + ": " + ops); // 3 paid operations

        System.out.println("Trace 7: forgetting the base row and column of edit distance"); // header
        String[][] pairs = {{"", "abc"}, {"abc", ""}, {"cat", "cut"}, {"ab", "xab"}}; // test pairs
        for (String[] pr : pairs) {                            // each pair
            int good = edit(pr[0], pr[1], true), bad = edit(pr[0], pr[1], false); // with and without the base cases
            System.out.println("  \"" + pr[0] + "\" -> \"" + pr[1] + "\": right " + good + ", without bases " + bad); // compare
        }

        System.out.println("Trace 8: paths in an n x n grid overflow"); // header
        for (int size : new int[]{17, 18, 34, 35}) {            // grid sizes
            int[] ri = new int[size]; long[] rl = new long[size]; BigInteger[] rb = new BigInteger[size]; // int, long, exact rows
            Arrays.fill(ri, 1); Arrays.fill(rl, 1); Arrays.fill(rb, BigInteger.ONE); // first row: one path each
            boolean longOverflow = false;                      // did Math.addExact complain?
            for (int r = 1; r < size; r++) for (int c = 1; c < size; c++) { // one row array, as in section 3
                ri[c] += ri[c - 1];                            // int silently wraps
                try { rl[c] = Math.addExact(rl[c], rl[c - 1]); } catch (ArithmeticException ex) { longOverflow = true; rl[c] += rl[c - 1]; } // long, checked
                rb[c] = rb[c].add(rb[c - 1]);                  // exact
            }
            System.out.println("  " + size + "x" + size + ": exact " + rb[size - 1] + ", int " + ri[size - 1] + ", long " + rl[size - 1] + (longOverflow ? " (long overflowed)" : "")); // compare
        }
    }

    static int edit(String s, String t, boolean bases) {       // edit distance, optionally without the base cases
        int n = s.length(), m = t.length(); int[][] dp = new int[n + 1][m + 1]; // zero-filled
        if (bases) { for (int i = 0; i <= n; i++) dp[i][0] = i; for (int j = 0; j <= m; j++) dp[0][j] = j; } // the base cases
        for (int i = 1; i <= n; i++) for (int j = 1; j <= m; j++) // fill
            dp[i][j] = s.charAt(i - 1) == t.charAt(j - 1) ? dp[i - 1][j - 1] : 1 + Math.min(dp[i - 1][j - 1], Math.min(dp[i - 1][j], dp[i][j - 1])); // recurrence
        return dp[n][m];                                       // the corner
    }
}
```
```text
Trace 1: path-count table for {"...", ".#.", "..."}
     1   1   1
     1   0   1
     1   1   2
     1   1   1   1
     1   2   3   4
     1   3   6  10
Trace 2: one-row min path sum on {{1,3,1},{1,5,1},{4,2,1}}
  after row 0: [1, 4, 5]
  after row 1: [2, 7, 6]
  after row 2: [6, 8, 7]
Trace 3: 2D knapsack table, w {1,3,4,5}, v {1,4,5,7}, W = 7
  row 0:  0  0  0  0  0  0  0  0
  row 1:  0  1  1  1  1  1  1  1
  row 2:  0  1  1  4  5  5  5  5
  row 3:  0  1  1  4  5  6  6  9
  row 4:  0  1  1  4  5  7  8  9
  item 3 at c=7: skipped
  item 2 at c=7: taken
  item 1 at c=3: taken
  item 0 at c=0: skipped
Trace 4: one array, items {2 kg: 3, 3 kg: 4}, capacity 6
  after item 0: down [0, 0, 3, 3, 3, 3, 3]  up [0, 0, 3, 3, 6, 6, 9]
  after item 1: down [0, 0, 3, 4, 4, 7, 7]  up [0, 0, 3, 4, 6, 7, 9]
Trace 5: LCS table of ABCBDAB and BDCABA
      B  D  C  A  B  A
  A   0  0  0  1  1  1
  B   1  1  1  1  2  2
  C   1  1  2  2  2  2
  B   1  1  2  2  3  3
  D   1  2  2  2  3  3
  A   1  2  2  3  3  4
  B   1  2  2  3  4  4
  length 4, one LCS = BCBA
Trace 6: edit distance horse -> ros, with the operations
  distance 3: [replace h->r, keep o, delete r, keep s, delete e]
Trace 7: forgetting the base row and column of edit distance
  "" -> "abc": right 3, without bases 0
  "abc" -> "": right 3, without bases 0
  "cat" -> "cut": right 1, without bases 1
  "ab" -> "xab": right 1, without bases 0
Trace 8: paths in an n x n grid overflow
  17x17: exact 601080390, int 601080390, long 601080390
  18x18: exact 2333606220, int -1961361076, long 2333606220
  34x34: exact 7219428434016265740, int 451208716, long 7219428434016265740
  35x35: exact 28453041475240576740, int -1758738716, long -8440446672178526492 (long overflowed)
```
**What to notice:**
- Trace 1: the blocked centre holds 0, so the corner gets 1 + 1 = 2. In the open 3 × 4 grid the first row and column are all 1 and the corner is 10 = C(5, 2).
- Trace 2: one array is rewritten three times; after the last row its end holds 7, the cheapest path. The middle value 8 after row 2 is the cheapest way to reach the bottom-middle cell (1 → 1 → 4 → 2).
- Trace 3: the printed rows are the table in section 4. Walking back: row 4 equals row 3 at c = 7 (item 3 skipped), then items 2 and 1 are taken, and at c = 0 nothing more fits.
- Trace 4: after item 0 the upward array already has 6 at c = 4 and 9 at c = 6: the same 2 kg item was counted two and three times. The downward array never does that.
- Trace 5: the table of the classic pair gives length 4. Ties decide which LCS you print; with "go up on a tie" you get BCBA (BDAB and BCAB are also correct).
- Trace 6: the walk-back prints the edit script: replace h with r, keep o, delete r, keep s, delete e. Three paid operations = distance 3.
- Trace 7: without the base row and column, turning "" into "abc" costs 0 (wrong) and "ab" → "xab" costs 0 (wrong). The "cat"/"cut" pair hides the bug, which is why tests need empty and different-length strings.
- Trace 8: `int` path counts break at 18 × 18 (the corner is 2,333,606,220, above 2³¹ − 1). `long` lasts to 34 × 34 and breaks at 35 × 35; `Math.addExact` notices it, plain `+` would not. Use a modulus or `BigInteger`.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, rebuilt as a few lines of plain Java and checked against the real one.
>
> **Picture:** opening the back of a clock to see the gears that move the hands.

Section 8 explained `new int[r][c]`, `Math.min`, `charAt` and `StringBuilder.insert`. Here are the other built-ins the note and the traces use, each written as simple code and checked against the real JDK method on 2,000 random inputs.

```java
import java.math.BigInteger;                                   // for the addExact check
import java.util.*;                                            // lists, arrays, random

public class Day29Builtins {                                   // simple versions of the other built-ins in this note, checked against the JDK
    static int myMax(int a, int b) { return (a >= b) ? a : b; } // Math.max: one comparison, O(1)
    static boolean myEquals(String a, String b) {              // String.equals: same object, then length, then each char
        if (a == b) return true;                               // the same object: equal at once
        if (a.length() != b.length()) return false;            // different lengths: cannot be equal
        for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) return false; // first difference stops
        return true;                                           // every char matched: O(length)
    }
    static String myTrim(String s) {                           // String.trim: cut chars <= ' ' from both ends
        int lo = 0, hi = s.length();                           // the kept range [lo, hi)
        while (lo < hi && s.charAt(lo) <= ' ') lo++;           // skip from the left
        while (hi > lo && s.charAt(hi - 1) <= ' ') hi--;       // skip from the right
        return s.substring(lo, hi);                            // copy the middle: O(n)
    }
    static <T> void myReverse(List<T> list) {                  // Collections.reverse: swap pairs from both ends
        for (int i = 0, j = list.size() - 1; i < j; i++, j--) { T t = list.get(i); list.set(i, list.get(j)); list.set(j, t); } // n/2 swaps, O(n), O(1) extra
    }
    static void myFill(int[] a, int v) { for (int i = 0; i < a.length; i++) a[i] = v; } // Arrays.fill: one write per slot, O(n)
    static int[] myCopyOfRange(int[] a, int from, int to) {    // Arrays.copyOfRange: a new array with a[from..to)
        int[] r = new int[to - from];                          // the new array (zero-filled)
        for (int i = from; i < to && i < a.length; i++) r[i - from] = a[i]; // copy what exists; the rest stays 0
        return r;                                              // O(to - from) time and space
    }
    static long myAddExact(long a, long b) {                   // Math.addExact: add, then check the sign trick
        long r = a + b;                                        // the wrapped sum
        if (((a ^ r) & (b ^ r)) < 0) throw new ArithmeticException("long overflow"); // both inputs differ in sign from r: overflow
        return r;                                              // O(1)
    }
    static String myJoin(String sep, String[] parts) {         // String.join: parts with sep between them
        StringBuilder sb = new StringBuilder();                // one growing buffer
        for (int i = 0; i < parts.length; i++) { if (i > 0) sb.append(sep); sb.append(parts[i]); } // separator only between
        return sb.toString();                                  // O(total length)
    }
    static String[] mySplitChars(String s) {                   // s.split("") for a non-empty string: one string per char
        String[] r = new String[s.length()];                   // one slot per char
        for (int i = 0; i < s.length(); i++) r[i] = String.valueOf(s.charAt(i)); // one-char strings
        return r;                                              // O(n) time and space
    }

    public static void main(String[] args) {                   // compare each simple version with the JDK
        Random rnd = new Random(29);                           // fixed seed: the same run every time
        int ok = 0, total = 0;                                 // counters
        for (int k = 0; k < 2000; k++) {                       // random checks
            int a = rnd.nextInt(201) - 100, b = rnd.nextInt(201) - 100; // small ints, negatives too
            total++; if (myMax(a, b) == Math.max(a, b)) ok++;  // max
            String s = randomWord(rnd), t = rnd.nextBoolean() ? s : randomWord(rnd); // often equal, often not
            total++; if (myEquals(s, new String(t)) == s.equals(t)) ok++; // equals (new String: not the same object)
            String padded = " ".repeat(rnd.nextInt(3)) + s + "\t".repeat(rnd.nextInt(2)) + " ".repeat(rnd.nextInt(3)); // spaces and tabs around
            total++; if (myTrim(padded).equals(padded.trim())) ok++; // trim
            List<Integer> l1 = new ArrayList<>(), l2 = new ArrayList<>(); // two equal lists
            for (int i = 0; i < rnd.nextInt(8); i++) { int x = rnd.nextInt(10); l1.add(x); l2.add(x); } // 0..7 items
            myReverse(l1); Collections.reverse(l2); total++; if (l1.equals(l2)) ok++; // reverse
            int[] f1 = new int[rnd.nextInt(6)], f2 = new int[f1.length]; myFill(f1, a); Arrays.fill(f2, a); total++; if (Arrays.equals(f1, f2)) ok++; // fill
            int[] src = {1, 2, 3, 4, 5}; int from = rnd.nextInt(6), to = from + rnd.nextInt(5); // to may pass the end
            total++; if (Arrays.equals(myCopyOfRange(src, from, to), Arrays.copyOfRange(src, from, to))) ok++; // copyOfRange pads with 0
            String[] parts = mySplitChars(s.isEmpty() ? "x" : s); // non-empty, so split("") agrees
            total++; if (Arrays.equals(parts, (s.isEmpty() ? "x" : s).split(""))) ok++; // split into chars
            total++; if (myJoin("  ", parts).equals(String.join("  ", parts))) ok++; // join
            long p = rnd.nextLong(), q = rnd.nextLong();       // full-range longs: overflow is common
            String mine, jdk;                                  // "overflow" or the sum
            try { mine = "" + myAddExact(p, q); } catch (ArithmeticException e) { mine = "overflow"; } // mine
            try { jdk = "" + Math.addExact(p, q); } catch (ArithmeticException e) { jdk = "overflow"; } // the JDK's
            boolean really = !BigInteger.valueOf(p).add(BigInteger.valueOf(q)).equals(BigInteger.valueOf(p + q)); // exact check
            total++; if (mine.equals(jdk) && mine.equals("overflow") == really) ok++; // all three agree
        }
        System.out.println("all checks: " + ok + "/" + total); // every simple version matched
        System.out.println("copyOfRange({1,2,3,4,5}, 3, 7) = " + Arrays.toString(Arrays.copyOfRange(new int[]{1, 2, 3, 4, 5}, 3, 7))); // [4, 5, 0, 0]
        System.out.println("\"\".split(\"\").length = " + "".split("").length + ", \"ab\".split(\"\").length = " + "ab".split("").length); // 1 and 2
        System.out.println("trim keeps inner spaces: [" + "  a b \t".trim() + "]"); // [a b]
    }

    static String randomWord(Random rnd) {                     // a word of 0..4 letters from {a, b}
        StringBuilder sb = new StringBuilder();                // the word
        for (int i = rnd.nextInt(5); i > 0; i--) sb.append((char) ('a' + rnd.nextInt(2))); // few letters: many equal pairs
        return sb.toString();                                  // done
    }
}
```
```text
all checks: 18000/18000
copyOfRange({1,2,3,4,5}, 3, 7) = [4, 5, 0, 0]
"".split("").length = 1, "ab".split("").length = 2
trim keeps inner spaces: [a b]
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Math.max(a, b)` | one comparison | O(1) | O(1) |
| `a.equals(b)` (String) | same object? same length? then char by char, stops at the first difference | O(length) | O(1) |
| `s.trim()` | moves two pointers past chars ≤ ' ' (space, tab, newline), then copies the middle | O(n) | O(n) for the copy |
| `Collections.reverse(list)` | swaps the two ends, moving inwards | O(n) | O(1) |
| `Arrays.fill(a, v)` | writes v into every slot | O(n) | O(1) |
| `Arrays.copyOfRange(a, from, to)` | new array, copies a[from..to); slots past the end stay 0 | O(to − from) | O(to − from) |
| `Math.addExact(a, b)` | adds, then the sign test `((a ^ r) & (b ^ r)) < 0` spots overflow | O(1) | O(1) |
| `String.join(sep, parts)` | one buffer, the separator only between parts | O(total length) | O(total length) |
| `s.split("")` | one string per char (a regex split; `"".split("")` gives one empty string) | O(n) | O(n) |
| `list.add(x)` (ArrayList, the diff lines) | writes at the end; grows by 1.5× when full | O(1) on average | O(1) on average |

**Worth remembering:** `copyOfRange` past the end pads with zeros instead of failing, and `"".split("")` has length 1, not 0. Both surprise people in tests.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that 2D dynamic programming becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Unique Paths (62), Unique Paths II (63), Minimum Path Sum (64), Triangle (120).
2. Partition Equal Subset Sum (416), Target Sum (494), Last Stone Weight II (1049) (0/1 knapsack in disguise).
3. Ones and Zeroes (474) (knapsack with two capacities).
4. Longest Common Subsequence (1143), Delete Operation for Two Strings (583), Shortest Common Supersequence (1092).
5. Edit Distance (72), Distinct Subsequences (115), Interleaving String (97).
6. Maximal Square (221), Longest Palindromic Subsequence (516).

**Practice:** solve [day-29-practice-problems.md](day-29-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- 2D state `dp[i][j]`; base row/column; fill so inputs come first; the answer is often the corner.
- Grid (right/down): `dp = up + left` (count) or `min(up, left) + cell` (cost). One row of memory is enough.
- 0/1 knapsack: `max(skip, take)`. 1D: capacity loop **downwards**. Upwards = unbounded.
- LCS: match → diagonal + 1; else max(up, left). Walk back for the diff.
- Edit distance: base `i` and `j`; match → diagonal; else 1 + min(replace, delete, insert).
- Memory = 4 · n · m bytes for `int`. Two rows when only the number is needed (measured: also 2–3× faster).

**Next:** Day 30, greedy algorithms (exchange arguments, intervals, when greedy is safe and when DP is needed).
