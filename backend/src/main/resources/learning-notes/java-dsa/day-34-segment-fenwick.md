# Day 34: Segment Trees and Fenwick Trees (range queries with updates)

## 1. Simple explanation
> **In one line:** these trees answer range questions (sum, min) and handle updates in O(log n) each, instead of O(n).
>
> **Picture:** a library with a summary card on every shelf, every bookcase and every floor: to count books in a range you read a few cards, not every book.

You have an array that **keeps changing**, and people keep asking questions about **ranges** of it: "total sales from day 3 to day 900?", "lowest latency between minute 20 and minute 75?".

- A plain array answers a range question by walking the range: O(n) per question.
- A prefix-sum array (Day 13) answers in O(1), but **one** change forces rebuilding everything after it: O(n) per change.
- **Fenwick trees** and **segment trees** do **both** in O(log n).

**Child-level picture: a school's head-count board.** Each class teacher knows how many children are in their class. Each floor captain knows the total of the classes on their floor. The principal knows the whole school. "How many children on floors 1 and 2?" The principal doesn't count every child; she asks two floor captains. When one child moves, only their teacher, their floor captain and the principal change their numbers. That is a segment tree: every node stores the answer for a block, and blocks are halves of bigger blocks.

```
Segment tree for sums over a = [5, 3, 7, 9, 6, 4, 1, 2]

                       [0..7] 37
                 /                   \
          [0..3] 24                 [4..7] 13
          /       \                 /        \
     [0..1] 8   [2..3] 16      [4..5] 10   [6..7] 3
      /   \      /    \         /   \       /   \
     5     3    7      9       6     4     1     2

sum(1..5) = 3 + [2..3] 16 + [4..5] 10 = 29: three stored numbers, not five.
```
A **Fenwick tree** (binary indexed tree, BIT) is a cleverer, smaller version for sums only: one array of n numbers, where each slot covers a block whose length is a power of two, chosen by the bits of the index.

Where you meet it at work:
- **Metrics over time windows** with late-arriving corrections (sum or max over any window, while values are updated).
- **Leaderboards and rankings:** "how many players have a score below mine?" with a Fenwick tree over score values.
- **Order books:** total volume at prices in a range, updated on every order.
- **Counting inversions** (how unsorted a list is) and other "how many earlier items are smaller" questions.
- **Databases:** range aggregates in some index structures follow the same idea.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Range query** | A question about `a[l..r]`: sum, minimum, maximum, gcd, … |
| **Point update** | Change one element (`a[i] = v` or `a[i] += d`) |
| **Range update** | Change every element of a range (for example, add d to `a[l..r]`) |
| **Associative operation** | `(x ∘ y) ∘ z = x ∘ (y ∘ z)`: sum, min, max, gcd, xor. Needed to combine blocks |
| **Neutral element (identity)** | The value that changes nothing: 0 for sum, +∞ for min, −∞ for max |
| **Segment tree** | A binary tree where each node stores the answer for a range; children split it in half |
| **Fenwick tree / BIT** | An array where `tree[i]` stores the sum of `(i − lowbit(i), i]` |
| **`lowbit(i)`** | The lowest set bit of i: `i & -i` (for 12 = 1100₂ it is 4) |
| **Lazy propagation** | Postponing a range update at a node until a later query or update needs its children |
| **Lowest set bit** | `i & -i`: the value of the rightmost 1 bit of i (example: 12 (1100) → 4) |
| **Neutral element** | The value that doesn't change the answer when combined (0 for a sum, +∞ for a min) (example: a range with no overlap returns it) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Block** | A run of neighbouring elements that one stored number describes | `tree[6]` holds a[5] + a[6] |
| **Prefix** | Everything from the start up to a point | `prefix(3)` = a[1] + a[2] + a[3] |
| **Leaf** | A node at the bottom that holds one element | the node for a[4] |
| **Node** | One box in the tree that stores the answer for its range | node 1 covers the whole array |
| **Root** | The top node, covering everything | node 1 |
| **Two's complement** | How Java stores negative numbers: flip every bit, then add 1 | −6 is …11111010 |
| **Bit** | One binary digit, 0 or 1 | 6 is 110 in binary |
| **Unsigned shift `>>>`** | Shift right and fill with zeros, even for negative numbers | `-2 >>> 1` = 2,147,483,647 |
| **Half-open range `[l, r)`** | Includes l, excludes r | `[1, 5)` is 1, 2, 3, 4 |
| **Closed range `[l, r]`** | Includes both ends | `[1, 5]` is 1 to 5 |
| **Delta** | The change to add, not the new value | set 9 → 4 means delta −5 |
| **Difference array** | Store how much each element differs from the one before | add 5 to a[2..4]: +5 at 2, −5 at 5 |
| **Inversion** | A pair that is in the wrong order | in [3, 1, 2]: (3,1) and (3,2) |
| **Coordinate compression** | Replace big values by their rank, 1..k | 100, 7, 5000 → 2, 1, 3 |
| **Sparse table** | Precomputed answers for blocks of length 1, 2, 4, …; fast but no updates | min over any range in O(1) |

## 3. Fenwick tree: point add, prefix sum, range sum
> **In one line:** each index stores the sum of a block whose size is its lowest set bit; prefix sums hop down, updates hop up.
>
> **Picture:** a staircase of piggy banks, where each bank holds a different-sized chunk of the savings.

```java
public class Fenwick {  // the whole program: a Fenwick tree
    long[] tree;                                   // tree[i] = sum of a block ending at i (1-based)
    int n;  // how many elements

    Fenwick(int n) { this.n = n; tree = new long[n + 1]; } // index 0 is unused

    void add(int i, long delta) {                  // a[i] += delta   (i is 1-based)
        for (; i <= n; i += i & -i)                // climb to every block that contains i
            tree[i] += delta;  // this block contains i: add the change
    }

    long prefix(int i) {                           // a[1] + ... + a[i]
        long s = 0;  // the running sum
        for (; i > 0; i -= i & -i)                 // drop the lowest set bit: jump to the previous block
            s += tree[i];  // add this block
        return s;  // the prefix sum a[1] + ... + a[i]
    }

    long range(int l, int r) { return prefix(r) - prefix(l - 1); } // a[l] + ... + a[r]

    public static void main(String[] args) {  // the program starts here
        int[] a = {0, 5, 3, 7, 9, 6, 4, 1, 2};     // a[1..8]; a[0] is a placeholder
        Fenwick f = new Fenwick(8);  // an empty tree for 8 values
        for (int i = 1; i <= 8; i++) f.add(i, a[i]); // build by adding each value (O(n log n))
        System.out.println(f.range(2, 5));         // 3 + 7 + 9 + 6 = 25
        f.add(4, -9);                              // a[4]: 9 → 0
        System.out.println(f.range(2, 5) + " " + f.prefix(8)); // 16 28
        for (int i = 1; i <= 8; i++)               // show which block each tree[i] covers
            System.out.print("tree[" + i + "] covers (" + (i - (i & -i)) + ", " + i + "]  ");  // the block (i - lowbit(i), i]
        System.out.println();  // end the line
    }
}
```
Output (run on JDK 21):
```
25
16 28
tree[1] covers (0, 1]  tree[2] covers (0, 2]  tree[3] covers (2, 3]  tree[4] covers (0, 4]  tree[5] covers (4, 5]  tree[6] covers (4, 6]  tree[7] covers (6, 7]  tree[8] covers (0, 8]  
```
**Why `i & -i` works.** In two's complement, `-i` is `~i + 1`: all bits flipped, plus one. That flips back exactly the lowest set bit and everything below it, so `i & -i` keeps only that bit. For i = 6 (0110₂), `-6` is …1010₂, and `6 & -6` = 0010₂ = 2. So `tree[6]` covers 2 elements: a[5] and a[6].
- **`prefix(i)`** removes the lowest bit each step: 7 → 6 → 4 → 0. Three blocks: (6, 7], (4, 6], (0, 4]. At most log₂ n steps.
- **`add(i)`** adds the lowest bit each step: 3 → 4 → 8. Those are exactly the blocks that contain position 3.
- **1-based** indexing is required: with i = 0, `0 & -0` = 0 and the loop never moves.

**Range add, point query with the same tree.** Store differences: to add d to `a[l..r]`, do `add(l, d)` and `add(r + 1, -d)`. Then `prefix(i)` is the current value of `a[i]`. (For range add **and** range sum, use two Fenwick trees or a lazy segment tree: practice Problem 12.)

**Dry run: Fenwick over a = [5, 2, 9, 1] (1-based)**

| i | Binary | `i & -i` (block size) | Covers | tree[i] |
|---|---|---|---|---|
| 1 | 001 | 1 | a[1] | 5 |
| 2 | 010 | 2 | a[1..2] | 7 |
| 3 | 011 | 1 | a[3] | 9 |
| 4 | 100 | 4 | a[1..4] | 17 |

- **prefix(3):** i = 3 adds tree[3] = 9, then i = 3 − 1 = 2 adds tree[2] = 7, then i = 0 stops. The total is **16** (5 + 2 + 9).
- **add(2, +3):** i = 2 makes tree[2] = 10, then i = 2 + 2 = 4 makes tree[4] = 20, then i = 8 > n stops.

## 4. Segment tree: range minimum with point updates
> **In one line:** each node stores the answer for a range, and splits it into two halves for its children.
>
> **Picture:** a tournament bracket: each match winner (the minimum) moves up, so the champion is the overall minimum.

```java
import java.util.Arrays;                           // fill

public class SegTree {  // the whole program: SegTree
    int n;  // how many elements
    int[] mn;                                      // mn[node] = minimum of the node's range

    SegTree(int[] a) {  // build the tree for array a
        n = a.length;  // remember the size
        mn = new int[4 * n];                       // 4n is always enough for the recursive layout
        build(1, 0, n - 1, a);                     // node 1 covers the whole array
    }

    void build(int node, int lo, int hi, int[] a) {  // fill node, which covers a[lo..hi]
        if (lo == hi) { mn[node] = a[lo]; return; } // a leaf holds one element
        int mid = (lo + hi) >>> 1;  // split point (the unsigned shift never goes negative)
        build(2 * node, lo, mid, a);               // left child: [lo, mid]
        build(2 * node + 1, mid + 1, hi, a);       // right child: [mid + 1, hi]
        mn[node] = Math.min(mn[2 * node], mn[2 * node + 1]); // combine the children
    }

    void set(int node, int lo, int hi, int pos, int val) { // a[pos] = val
        if (lo == hi) { mn[node] = val; return; }  // reached the leaf for pos: store the new value
        int mid = (lo + hi) >>> 1;  // split point (the unsigned shift never goes negative)
        if (pos <= mid) set(2 * node, lo, mid, pos, val); // go to the side that contains pos
        else set(2 * node + 1, mid + 1, hi, pos, val);  // otherwise go right
        mn[node] = Math.min(mn[2 * node], mn[2 * node + 1]); // fix the minimum on the way back up
    }

    int query(int node, int lo, int hi, int l, int r) { // min of a[l..r]
        if (r < lo || hi < l) return Integer.MAX_VALUE;   // no overlap: neutral value for min
        if (l <= lo && hi <= r) return mn[node];         // fully inside: use the stored answer
        int mid = (lo + hi) >>> 1;                        // partial overlap: ask both children
        return Math.min(query(2 * node, lo, mid, l, r), query(2 * node + 1, mid + 1, hi, l, r));  // combine both halves
    }

    public static void main(String[] args) {  // the program starts here
        int[] latency = {40, 12, 55, 7, 31, 18, 90, 25};  // ms per minute, minutes 0..7
        SegTree t = new SegTree(latency);  // build it once, O(n)
        System.out.println(t.query(1, 0, 7, 0, 2) + " " + t.query(1, 0, 7, 2, 6)); // 12 7
        t.set(1, 0, 7, 3, 60);                           // minute 3 corrected: 7 → 60
        System.out.println(t.query(1, 0, 7, 2, 6));      // 18
        System.out.println(Arrays.toString(Arrays.copyOfRange(t.mn, 1, 16))); // the stored minimums, node by node
    }
}
```
Output (run on JDK 21):
```
12 7
18
[12, 12, 18, 12, 55, 18, 25, 40, 12, 55, 60, 31, 18, 90, 25]
```
- **Layout:** node 1 is the root; node k's children are `2k` and `2k + 1`. That's the same trick as the binary heap (Day 24).
- **Query:** three cases. No overlap → return the neutral value. Fully inside → return the stored answer. Partial → ask both children. Any range splits into at most about 2 log₂ n "fully inside" nodes, so a query visits O(log n) nodes.
- **Why `4 * n`?** The recursive tree has height ⌈log₂ n⌉, so it needs up to 2 · 2^⌈log₂ n⌉ slots, which is less than 4n for every n.
- A segment tree works for **any** associative operation (min, max, gcd, "max subarray sum" with a 4-field node). A Fenwick tree works directly only for operations you can **undo** (sum, xor), because a range answer is `prefix(r) − prefix(l − 1)`. You can't "subtract" a minimum.

**Bottom-up (iterative) segment tree:** leaves at `t[n..2n−1]`, parents at `t[1..n−1]`, half-open ranges `[l, r)`. No recursion, only 2n slots:
```java
public class SegIter {  // the whole program: SegIter
    public static void main(String[] args) {  // the program starts here
        int[] a = {5, 3, 7, 9, 6, 4, 1, 2};  // the same array as the picture
        int n = a.length;  // number of elements
        long[] t = new long[2 * n];                // leaves at t[n..2n-1], parents below them
        for (int i = 0; i < n; i++) t[n + i] = a[i];  // leaves go in the second half
        for (int i = n - 1; i >= 1; i--) t[i] = t[2 * i] + t[2 * i + 1]; // build parents bottom-up

        // point update: a[3] = 0
        int p = 3 + n;  // the leaf for a[3]
        t[p] = 0;  // a[3] = 0
        for (p >>= 1; p >= 1; p >>= 1) t[p] = t[2 * p] + t[2 * p + 1]; // fix every ancestor

        // range sum over [l, r) = [1, 5): 3 + 7 + 0 + 6
        long s = 0;  // the running sum
        for (int l = 1 + n, r = 5 + n; l < r; l >>= 1, r >>= 1) {  // climb from both ends towards each other
            if ((l & 1) == 1) s += t[l++];         // l is a right child: take it, move right
            if ((r & 1) == 1) s += t[--r];         // r is a right child: take its left neighbour
        }
        System.out.println(s);                     // 16
    }
}
```
Output (run on JDK 21): `16`.

## 5. Which one is fastest? (measured)
> **In one line:** Fenwick is shorter and faster for sums; a segment tree handles min, max and lazy range updates.
>
> **Picture:** a bicycle versus a car: lighter for short trips, but less versatile.

Random mix of point updates and range-sum queries, on JDK 21. Build time included (Fenwick by n `add` calls, recursive tree by n point updates, iterative tree bottom-up in O(n)). All versions gave the same checksum.

| Structure | n = q = 10⁵ | n = q = 10⁶ |
|-----------|-------------|-------------|
| Plain array (O(1) update, O(n) query) | 892 ms | (not run: about 100× more work) |
| Prefix sums rebuilt after each update | 2,000 ms | (not run) |
| Fenwick tree | 5–8 ms | 85 ms |
| Iterative segment tree | 10–11 ms | 124–156 ms |
| Recursive segment tree | 36–37 ms | 437–443 ms |

What this shows:
- The O(log n) structures are 100–400× faster than the naive ones already at 10⁵.
- **Fenwick** is the fastest and shortest: one array, two tiny loops. Use it when the operation is a sum (or xor, or a count).
- The **recursive** segment tree is about 5× slower than Fenwick because of calls and the three-case checks, but it is the most flexible (any associative operation, lazy range updates, binary search on the tree).

## 6. How it works inside
> **In one line:** `i & -i`, the array layouts (1-based Fenwick, 2n or 4n segment tree), and lazy propagation.
>
> **Picture:** the wiring behind the summary cards.

**`i & -i` and `Integer.lowestOneBit(i)`:** the JDK's `Integer.lowestOneBit(i)` is literally `i & -i`. The JIT compiles it to two machine instructions (negate, and). `Integer.numberOfTrailingZeros(i)` gives the bit's position instead and is a single CPU instruction (`tzcnt`) on modern x86.

**`(lo + hi) >>> 1`:** `>>>` is the unsigned shift. If `lo + hi` overflows to a negative number, `>>> 1` still gives the correct midpoint (Day 20, binary search). With array indices `lo + hi` won't overflow for n < 2³⁰, but the habit costs nothing.

**`new int[4 * n]` and `new long[n + 1]`:** Java zero-fills new arrays, which is the right start for sums (0 is the neutral element) but **wrong for min**: an unbuilt min tree full of zeros answers 0. Build it, or `Arrays.fill(mn, Integer.MAX_VALUE)` first.

**`Integer.MAX_VALUE` as +∞ for min:** safe as long as you only compare it. `Integer.MAX_VALUE + 1` overflows to `Integer.MIN_VALUE`, so never add to the neutral value.

**`Math.min(int, int)`:** a tiny static method that the JIT inlines; for `int` it usually becomes a compare plus a conditional move, with no branch to mispredict.

**Recursion depth here is safe:** a segment tree's height is about log₂ n (20 for 10⁶), unlike Day 33's chain `find`. The cost of recursion is the call overhead, not the stack.

**`Arrays.copyOfRange(t.mn, 1, 16)`:** allocates a new array and copies with `System.arraycopy`, O(length). Used above only for printing.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
public class Day34Inside {  // the whole program: Day34Inside
    // What Integer.lowestOneBit(i) is in the JDK: literally i & -i
    static int myLowestOneBit(int i) {  // helper myLowestOneBit(int i)
        return i & -i;                            // -i = ~i + 1 flips every bit above the lowest 1: O(1)
    }

    // What Integer.numberOfTrailingZeros(i) computes, the slow but obvious way
    static int myTrailingZeros(int i) {  // helper myTrailingZeros(int i)
        if (i == 0) return 32;                    // all 32 bits are zero
        int n = 0;                                // zeros counted so far
        while ((i & 1) == 0) { i >>>= 1; n++; }   // shift right until a 1 reaches bit 0: at most 31 steps
        return n;                                 // the real one is a single CPU instruction (tzcnt)
    }

    // What System.arraycopy / Arrays.copyOfRange do: copy a slice element by element
    static int[] myCopyOfRange(int[] a, int from, int to) {  // copy a[from..to) into a new array
        int[] out = new int[to - from];           // new array for the slice
        for (int k = from; k < to; k++) out[k - from] = a[k]; // O(to − from)
        return out;  // the result
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(myLowestOneBit(12) + " " + Integer.lowestOneBit(12)); // 4 4 (12 = 1100₂)
        System.out.println(myTrailingZeros(40) + " " + Integer.numberOfTrailingZeros(40)); // 3 3 (40 = 101000₂)
        StringBuilder path = new StringBuilder(); // the Fenwick "prefix" walk for i = 13
        for (int i = 13; i > 0; i -= myLowestOneBit(i)) path.append(i).append(' '); // 13 → 12 → 8 → 0
        System.out.println(path.toString().trim()); // 13 12 8
        int[] a = {5, 6, 7, 8, 9};                 // some values
        System.out.println(java.util.Arrays.toString(myCopyOfRange(a, 1, 4))); // [6, 7, 8]
    }
}
```
**Output:**
```
4 4
3 3
13 12 8
[6, 7, 8]
```
| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `Integer.lowestOneBit(i)` | `myLowestOneBit` | O(1) | O(1) |
| `Integer.numberOfTrailingZeros(i)` | `myTrailingZeros` | O(1) (≤ 32 steps; one instruction in the JDK) | O(1) |
| `Arrays.copyOfRange(a, from, to)` | `myCopyOfRange` | O(to − from) | O(to − from) |

## 7. Complexity summary
> **In one line:** how much time and memory each segment and Fenwick trees operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Structure | Build | Point update | Range query | Range update | Space |
|-----------|-------|--------------|-------------|--------------|-------|
| Plain array | O(n) | O(1) | O(n) | O(n) | n |
| Prefix sums | O(n) | O(n) | O(1) | O(n) | n + 1 |
| Fenwick tree | O(n log n) (O(n) possible) | O(log n) | O(log n) for sums | O(log n) with the difference trick | n + 1 |
| Segment tree (recursive) | O(n) | O(log n) | O(log n) | O(log n) with lazy propagation | 4n |
| Segment tree (iterative) | O(n) | O(log n) | O(log n) | harder | 2n |
| Sparse table (min/max, no updates) | O(n log n) | not supported | O(1) | not supported | n log n |

## 8. Common mistakes
> **In one line:** the bugs people really make with segment and Fenwick trees, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **0-based index in a Fenwick tree.** `i & -i` is 0 for i = 0, so `add(0, d)` loops forever. Shift to 1-based.
2. **Wrong neutral element.** Returning 0 for "no overlap" in a **min** tree makes every answer ≤ 0. Use `Integer.MAX_VALUE` for min, `Integer.MIN_VALUE` for max.
3. **`int` sums.** 10⁶ values up to 10⁹ overflow `int`. Use `long` arrays.
4. **Setting vs adding.** Fenwick `add` adds a **delta**. For "set a[i] = v", add `v − a[i]` and keep a copy of the array.
5. **Using Fenwick for min with arbitrary updates.** Prefix minimums can't be undone, so ranges `[l, r]` don't work. Use a segment tree.
6. **`2 * n` slots for a recursive tree.** Recursive layout needs up to 4n; only the bottom-up layout fits in 2n.
7. **Mixing half-open and closed ranges.** The iterative tree uses `[l, r)`; the recursive one above uses `[l, r]`. Pick one per program and write it in a comment.
8. **Forgetting to push lazy values down** before going into children, so children answer with stale values.

### Every-corner checklist (run through it before you say "done")
- **Index base:** Fenwick needs 1-based indexes (`i & -i` is 0 at i = 0, so the loop never moves). Convert user ranges `[l, r]` (0-based) to `prefix(r + 1) − prefix(l)`.
- **Empty and reversed ranges:** decide what `l > r` means (return the neutral element, or swap). n = 0 must not build a tree of size 0 and then query it.
- **Neutral elements:** a sum uses 0, a min uses `Integer.MAX_VALUE`, a max uses `Integer.MIN_VALUE`, a GCD uses 0. A wrong neutral element silently corrupts the answers.
- **Overflow:** sums over 10⁶ values up to 10⁹ need `long`. Lazy "add" tags stack up, so use `long` there too.
- **Negative values** work for sums and min/max. Fenwick "find the k-th" (a walk by powers of two) needs non-negative counts.
- **Set vs add:** a Fenwick tree stores deltas, so keep the original array to turn "set a[i] = v" into "add v − a[i]".
- **Recursion depth** in a segment tree is only about log₂ n (≈ 20), so it is safe. Allocate 4n for the recursive layout.
- **Off-by-one in half-open vs closed ranges** is the top bug. Write the convention as a comment at the top of the class.

### More corners (checked in the runnable sections below)
- **Index 0 in a Fenwick tree** never moves (10b, trace 3).
- **Neutral value for min** must be `Integer.MAX_VALUE`, not 0 (10b, trace 5); a new array is all zeros (10c).
- **Set means add the difference**, and keep a copy of the array (10b, trace 6).
- **2n slots are not enough** for the recursive layout, even for n = 6 (10b, trace 7).
- **Range add past the end:** the cancel at r + 1 is skipped when r = n (10b, trace 8).
- **Midpoints:** `(lo + hi) / 2` breaks for big indexes, `>>> 1` does not (10c).

## 9. Interview questions with answers
> **In one line:** short questions an interviewer asks about segment and Fenwick trees, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why not just prefix sums?** They give O(1) queries but O(n) updates. With both updates and queries, Fenwick or segment trees give O(log n) for each.
2. **Fenwick or segment tree?** Fenwick for sums/counts/xor: less code, less memory, fastest (measured 85 ms vs 437 ms for 10⁶ operations). Segment tree for min/max/gcd, for range updates with lazy propagation, or custom merges.
3. **Explain `i & -i`.** It isolates the lowest set bit, because `-i` = `~i + 1` flips all bits above it. It is the length of the block `tree[i]` covers.
4. **Why does a segment-tree query cost O(log n)?** At each level at most two nodes are partially covered and continue down; all others are fully inside or outside.
5. **How much memory does a segment tree need?** Up to 4n slots for the recursive layout; exactly 2n for the bottom-up layout.
6. **What is lazy propagation?** For range updates: mark a fully covered node with a pending update and apply it to its children only when a later operation needs them. Keeps range updates at O(log n).
7. **How do you count inversions with a Fenwick tree?** Compress values to ranks; go left to right; for each value, the number of earlier values greater than it is `seen − prefix(rank)`; then `add(rank, 1)`. O(n log n).
8. **How do you find the k-th smallest element in a dynamic multiset?** A Fenwick tree over values with counts, plus a binary descent over the tree's powers of two, O(log n). Or binary search on prefix sums, O(log² n).
9. **When is a sparse table better?** For min/max on an array that never changes: O(1) per query after O(n log n) preprocessing.
10. **What does a segment tree node need for "maximum subarray sum in a range"?** Four values: total, best prefix, best suffix, best inside. The merge combines them.

11. **Which slots does `add(5)` touch in a Fenwick tree of size 16, and why?** 5, 6, 8, 16: each step adds the lowest set bit, which jumps to the next bigger block that still contains position 5 (10b, trace 2).
12. **How many nodes does a segment tree query visit?** At most about 4 per level, so O(log n); for min of [2..6] on 8 elements it was 9 (10b, trace 4).
13. **What happens if a min tree returns 0 for ranges outside the query?** Every answer becomes 0 or less, because 0 wins every comparison with positive values (10b, trace 5).
14. **How do you set a value in a Fenwick tree?** Add `new − old` and update your copy of the array; adding the new value double-counts (10b, trace 6).
15. **Why not size the recursive segment tree as 2n?** Node indexes can go past 2n when n is not a power of two: n = 6 already uses index 13 (10b, trace 7).
16. **Is `System.arraycopy` safe when source and target overlap?** Yes: it behaves as if it copied through a temporary array (10c).

## 10. Scenario-based questions
> **In one line:** real work situations where segment and Fenwick trees decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"The metrics service stores per-minute request counts. Late events keep correcting old minutes, and dashboards ask for totals over arbitrary windows, thousands of times per second."**
   A Fenwick tree over minutes: a correction is `add(minute, delta)`, a window total is `prefix(r) − prefix(l − 1)`, both O(log n). For 1 year of minutes (525,600) that's about 20 steps each. Rebuilding prefix sums after each correction (measured 2 s for 10⁵ operations) would not keep up.
2. **"For SLA checks we need the worst (maximum) latency in any time window, and samples can be overwritten."**
   A segment tree with max (neutral `Long.MIN_VALUE`). Fenwick doesn't work for max with overwrites. If the data were append-only and windows always ended at "now", a monotonic deque (Day 15) would be simpler.
3. **"A game leaderboard must answer 'what rank is this score?' while scores change all the time."**
   Fenwick tree over score values (compress them if the range is large): count of players with each score. Rank of s = players with a higher score + 1 = `total − prefix(s)` + 1. An update is `add(old, −1)`, `add(new, +1)`.
4. **"A billing job adds a discount to every customer in an id range, and support asks for a single customer's balance."**
   Range add, point query: Fenwick on differences, `add(l, d)` and `add(r + 1, −d)`; a balance is `prefix(id)`. If they also need range totals, use two Fenwick trees or a lazy segment tree.
5. **"A leaderboard needs 'what rank is a player with score s?' after every score change, for 2 million players with scores 0 to 1,000,000."**
   Keep a Fenwick tree indexed by score, where `count[s]` is the number of players with score s. A score change is `add(old, −1)` and `add(new, +1)`. The rank of score s is 1 + (players with a higher score) = 1 + `prefix(MAX) − prefix(s)`. Each operation is about 20 steps. Sorting 2 million players after every change would be millions of steps each time.
6. **"Our segment tree returns wrong minimums only for some ranges after we changed the array size from 1,000 to 1,500."**
   Classic causes: the tree array was sized `2 * n` instead of `4 * n` (with a recursive build on a size that isn't a power of two you need up to 4n slots), an unbuilt or out-of-range node still holds Java's default 0 instead of `Integer.MAX_VALUE`, or a query mixes up inclusive and exclusive ends. Write a randomized test that compares every query against a plain loop over the range. It finds this kind of bug in seconds.
7. **"Hotel booking: groups arrive in order, each needing k rooms in one hotel; assign the first hotel (by index) with at least k free rooms."**
   A max segment tree over free rooms per hotel. To find the first hotel with at least k free rooms, walk down from the root: go left if the left child's max is ≥ k, otherwise right. Then subtract k with a point update. O(log n) per group (CSES Hotel Queries).
8. **"A heatmap of requests (time bucket × region) needs rectangle totals while individual cells keep being corrected."**
   A 2D Fenwick tree: `update` and `query` each loop over i and j with the `i & −i` steps, O(log n · log m) per operation, and a rectangle total is four prefix queries (inclusion–exclusion). If the data never changes, plain 2D prefix sums answer each rectangle in O(1).

9. **"After a refactor that switched to 0-based indexes, the metrics service hangs on the first event of the day."**
   The event for minute 0 called `add(0, d)`, and `0 & -0` is 0, so the loop never ends (10b, trace 3). Store minute m at index m + 1.
10. **"The minimum-latency panel shows 0 ms for every window."**
    The tree returned 0 for nodes outside the window, or was never built after `new int[4 * n]` (10b, trace 5; 10c). Use `Integer.MAX_VALUE` as the neutral value and build before querying.
11. **"Corrected minutes make the totals grow instead of change."**
    The correction called `add(minute, newValue)` instead of `add(minute, newValue − oldValue)` (10b, trace 6). Keep a copy of the values to compute the difference.
12. **"The segment tree crashed with ArrayIndexOutOfBoundsException only for some sizes."**
    The array was sized 2n for a recursive layout; sizes that are not powers of two need up to 4n (10b, trace 7).

## 10b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print the Fenwick paths, the segment tree's query cases and four traps step by step.
>
> **Picture:** a slow-motion replay of a match: every pass shown frame by frame.

Eight small runs that print what the trees do inside: the Fenwick slots and the paths `add` and `prefix` take, the three cases of a segment tree query, and four traps from section 8.

```java
import java.util.*;                                            // Arrays, lists

public class Day34Trace {                                      // eight small traces of the Fenwick and segment tree ideas in this note
    static long[] tree; static int n;                          // a Fenwick tree, 1-based
    static void init(int size) { n = size; tree = new long[n + 1]; } // empty tree
    static String add(int i, long d) { StringBuilder sb = new StringBuilder(); for (; i <= n; i += i & -i) { tree[i] += d; sb.append(i).append(' '); } return sb.toString().trim(); } // add, returning the path
    static long prefix(int i) { long s = 0; for (; i > 0; i -= i & -i) s += tree[i]; return s; } // sum a[1..i]
    static String prefixPath(int i) { StringBuilder sb = new StringBuilder(); for (; i > 0; i -= i & -i) sb.append(i).append(' '); return sb.toString().trim(); } // the indexes prefix(i) reads
    static int[] mn; static List<String> log = new ArrayList<>(); static int maxNode; static boolean zeroNeutral; // a min segment tree and its trace
    static void build(int node, int lo, int hi, int[] a) { maxNode = Math.max(maxNode, node); if (lo == hi) { mn[node] = a[lo]; return; } int mid = (lo + hi) >>> 1; build(2 * node, lo, mid, a); build(2 * node + 1, mid + 1, hi, a); mn[node] = Math.min(mn[2 * node], mn[2 * node + 1]); } // same build as section 4
    static int query(int node, int lo, int hi, int l, int r) { // same query as section 4, logging each case
        if (r < lo || hi < l) { log.add("[" + lo + ".." + hi + "] outside"); return zeroNeutral ? 0 : Integer.MAX_VALUE; } // no overlap
        if (l <= lo && hi <= r) { log.add("[" + lo + ".." + hi + "] inside -> " + mn[node]); return mn[node]; } // fully inside
        log.add("[" + lo + ".." + hi + "] partial"); int mid = (lo + hi) >>> 1; // split
        return Math.min(query(2 * node, lo, mid, l, r), query(2 * node + 1, mid + 1, hi, l, r)); // both halves
    }

    public static void main(String[] args) {                   // run the eight traces
        System.out.println("Trace 1: the Fenwick dry run of section 3, a = [5, 2, 9, 1]"); // header
        init(4); long[] a = {0, 5, 2, 9, 1}; for (int i = 1; i <= 4; i++) add(i, a[i]); // build by adds
        System.out.println("  tree[1..4] = " + Arrays.toString(Arrays.copyOfRange(tree, 1, 5))); // 5 7 9 17
        System.out.println("  prefix(3) reads " + prefixPath(3) + " -> " + prefix(3)); // 3 then 2
        System.out.println("  add(2, +3) touches " + add(2, 3) + " -> tree[1..4] = " + Arrays.toString(Arrays.copyOfRange(tree, 1, 5))); // 2 then 4

        System.out.println("Trace 2: which blocks the bits choose, n = 16");          // header
        init(16); StringBuilder sb = new StringBuilder(); for (int i = 1; i <= 16; i++) sb.append(i).append(":").append(i & -i).append(i == 16 ? "" : " "); // block length per index
        System.out.println("  block length (i & -i): " + sb);  // powers of two
        System.out.println("  add(5) climbs " + add(5, 1) + "; prefix(13) reads " + prefixPath(13) + " (13 = 8 + 4 + 1)"); // up and down paths

        System.out.println("Trace 3: a 0-based Fenwick index never moves");            // header
        int i0 = 0; StringBuilder steps = new StringBuilder(); for (int s = 0; s < 5; s++) { steps.append(i0).append(' '); i0 += i0 & -i0; } // capped at 5 steps
        System.out.println("  add(0, d) visits: " + steps.toString().trim() + " ... (forever: 0 & -0 = 0)"); // stuck

        System.out.println("Trace 4: the three cases of a segment tree query, min of [2..6]"); // header
        int[] lat = {40, 12, 55, 7, 31, 18, 90, 25}; mn = new int[32]; build(1, 0, 7, lat); // the latencies of section 4
        int ans = query(1, 0, 7, 2, 6); for (String s : log) System.out.println("  " + s); System.out.println("  answer " + ans + ", " + log.size() + " nodes visited"); // every visited node

        System.out.println("Trace 5: returning 0 for 'outside' in a min tree");        // header
        zeroNeutral = true; log.clear(); int bad = query(1, 0, 7, 2, 6); zeroNeutral = false; // the wrong neutral value
        System.out.println("  min of [2..6] with neutral 0 = " + bad + " (true answer " + ans + ")"); // wrong

        System.out.println("Trace 6: 'set' is not 'add' in a Fenwick tree");           // header
        init(4); long[] b = {0, 5, 2, 9, 1}; for (int i = 1; i <= 4; i++) add(i, b[i]); // a = [5, 2, 9, 1]
        add(3, 4); System.out.println("  wrong: add(3, 4) to 'set a[3] = 4' gives sum " + prefix(4)); // 17 + 4 = 21: it added 4 instead of replacing 9
        init(4); for (int i = 1; i <= 4; i++) add(i, b[i]); add(3, 4 - b[3]); b[3] = 4; // right: add the difference, keep the copy
        System.out.println("  right: add(3, 4 - 9) gives sum " + prefix(4) + " (5 + 2 + 4 + 1)"); // 12

        System.out.println("Trace 7: why the recursive tree needs 4n slots");          // header
        int worstN = 0, worst = 0; for (int m = 1; m <= 1000; m++) { maxNode = 0; mn = new int[4 * m]; build(1, 0, m - 1, new int[m]); if (maxNode + 1 > 2 * m && maxNode + 1 - 2 * m > worst) { worst = maxNode + 1 - 2 * m; worstN = m; } } // largest index used vs 2n
        maxNode = 0; mn = new int[24]; build(1, 0, 5, new int[6]); System.out.println("  n = 6: highest node index " + maxNode + " (2n = 12 slots are not enough, 4n = 24 are)"); // small example
        System.out.println("  up to n = 1000, the worst overshoot of 2n is " + worst + " slots, at n = " + worstN); // how bad 2n gets

        System.out.println("Trace 8: range add, point query (difference trick)");      // header
        init(6); add(2, 5); add(5, -5); add(4, 2);             // add 5 to a[2..4]; add 2 to a[4..6] (its cancel at r + 1 = 7 is past the end, so it is skipped)
        StringBuilder vals = new StringBuilder(); for (int i = 1; i <= 6; i++) vals.append(prefix(i)).append(' '); // a[i] = prefix(i)
        System.out.println("  a[1..6] = " + vals.toString().trim()); // 0 5 5 7 2 2
    }
}
```
```text
Trace 1: the Fenwick dry run of section 3, a = [5, 2, 9, 1]
  tree[1..4] = [5, 7, 9, 17]
  prefix(3) reads 3 2 -> 16
  add(2, +3) touches 2 4 -> tree[1..4] = [5, 10, 9, 20]
Trace 2: which blocks the bits choose, n = 16
  block length (i & -i): 1:1 2:2 3:1 4:4 5:1 6:2 7:1 8:8 9:1 10:2 11:1 12:4 13:1 14:2 15:1 16:16
  add(5) climbs 5 6 8 16; prefix(13) reads 13 12 8 (13 = 8 + 4 + 1)
Trace 3: a 0-based Fenwick index never moves
  add(0, d) visits: 0 0 0 0 0 ... (forever: 0 & -0 = 0)
Trace 4: the three cases of a segment tree query, min of [2..6]
  [0..7] partial
  [0..3] partial
  [0..1] outside
  [2..3] inside -> 7
  [4..7] partial
  [4..5] inside -> 18
  [6..7] partial
  [6..6] inside -> 90
  [7..7] outside
  answer 7, 9 nodes visited
Trace 5: returning 0 for 'outside' in a min tree
  min of [2..6] with neutral 0 = 0 (true answer 7)
Trace 6: 'set' is not 'add' in a Fenwick tree
  wrong: add(3, 4) to 'set a[3] = 4' gives sum 21
  right: add(3, 4 - 9) gives sum 12 (5 + 2 + 4 + 1)
Trace 7: why the recursive tree needs 4n slots
  n = 6: highest node index 13 (2n = 12 slots are not enough, 4n = 24 are)
  up to n = 1000, the worst overshoot of 2n is 930 slots, at n = 528
Trace 8: range add, point query (difference trick)
  a[1..6] = 0 5 5 7 2 2
```
**What to notice:**
- Trace 1: this is the Fenwick dry run of section 3, printed by the program: `prefix(3)` reads slots 3 and 2, and `add(2, +3)` touches slots 2 and 4.
- Trace 2: the block length of slot i is always a power of two, `i & -i`. `add(5)` climbs 5 → 6 → 8 → 16 (every block that contains 5); `prefix(13)` reads 13 → 12 → 8, one slot per 1-bit of 13.
- Trace 3: at index 0 the step `i & -i` is 0, so `add(0, d)` would loop forever. Fenwick indexes start at 1.
- Trace 4: the query for [2..6] visited 9 nodes: some partial (split), two outside (return the neutral value) and three fully inside (return the stored minimum). The answer is 7.
- Trace 5: returning 0 for "outside" makes every min answer 0 or less. The neutral value for min is `Integer.MAX_VALUE`.
- Trace 6: to set a[3] from 9 to 4 you must add 4 − 9 = −5. Adding 4 gave 21 instead of 12.
- Trace 7: for n = 6 the recursive layout already uses node 13, more than 2n = 12 slots. Up to n = 1000, the worst case (n = 528) needs 930 slots more than 2n. That is why the recursive tree uses 4n.
- Trace 8: with the difference trick, adding 5 to a[2..4] is `add(2, 5)` and `add(5, −5)`, and `prefix(i)` is then the value of a[i].

## 10c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other built-ins this note uses, rebuilt as simple code and checked against the JDK.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 6 explained `Integer.lowestOneBit`, `Integer.numberOfTrailingZeros` and `Arrays.copyOfRange`. Here are the other built-ins the note uses, written as simple code and checked against the JDK on 500 random cases each.

```java
import java.util.*;                                            // Arrays, Random

public class Day34Builtins {                                   // simple versions of the other built-ins this note uses, checked against the JDK
    static Random rnd = new Random(3434);                      // fixed seed

    static int myMin(int a, int b) { return a <= b ? a : b; }  // Math.min(int, int): one compare
    static void myFill(int[] a, int v) { for (int i = 0; i < a.length; i++) a[i] = v; } // Arrays.fill
    static String myToString(int[] a) {                        // Arrays.toString(int[])
        if (a == null) return "null";                          // the JDK prints null for a null array
        StringBuilder sb = new StringBuilder("[");             // opening bracket
        for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(", "); sb.append(a[i]); } // comma and space between items
        return sb.append(']').toString();                      // closing bracket
    }
    static void myArraycopy(int[] src, int sp, int[] dst, int dp, int len) { // System.arraycopy, including overlapping ranges in one array
        if (src == dst && sp < dp) for (int k = len - 1; k >= 0; k--) dst[dp + k] = src[sp + k]; // overlap to the right: copy from the back
        else for (int k = 0; k < len; k++) dst[dp + k] = src[sp + k]; // otherwise from the front
    }
    static int midUnsigned(int lo, int hi) { return (lo + hi) >>> 1; } // the note's midpoint

    public static void main(String[] args) {                   // 500 random cases for each built-in
        int min = 0, fill = 0, ts = 0, copy = 0, mid = 0, midBad = 0; // agreements, and failures of (lo + hi) / 2
        for (int t = 0; t < 500; t++) {                        // one case
            int x = rnd.nextInt(), y = rnd.nextInt(); if (myMin(x, y) == Math.min(x, y)) min++; // any ints, negatives included
            int n = rnd.nextInt(20); int[] a = new int[n], b = new int[n]; int v = rnd.nextInt(); myFill(a, v); Arrays.fill(b, v); if (Arrays.equals(a, b)) fill++; // fill
            for (int i = 0; i < n; i++) a[i] = rnd.nextInt(201) - 100; if (myToString(a).equals(Arrays.toString(a))) ts++; // toString
            int len = n == 0 ? 0 : rnd.nextInt(n + 1), sp = rnd.nextInt(n - len + 1), dp = rnd.nextInt(n - len + 1); // a slice and a target inside the same array
            int[] c1 = a.clone(), c2 = a.clone(); myArraycopy(c1, sp, c1, dp, len); System.arraycopy(c2, sp, c2, dp, len); if (Arrays.equals(c1, c2)) copy++; // overlapping copy
            int lo = rnd.nextInt(Integer.MAX_VALUE), hi = lo + rnd.nextInt(Integer.MAX_VALUE - lo + 1 > 0 ? Integer.MAX_VALUE - lo : 1); // 0 <= lo <= hi, often huge
            long trueMid = ((long) lo + hi) / 2; if (midUnsigned(lo, hi) == trueMid) mid++; if ((lo + hi) / 2 != trueMid) midBad++; // >>> 1 vs / 2
        }
        System.out.println("Math.min: " + min + "/500");       // results
        System.out.println("Arrays.fill: " + fill + "/500");   // results
        System.out.println("Arrays.toString: " + ts + "/500"); // results
        System.out.println("System.arraycopy inside one array (overlapping): " + copy + "/500"); // results
        System.out.println("(lo + hi) >>> 1 correct: " + mid + "/500; (lo + hi) / 2 wrong: " + midBad + "/500"); // the overflow
        int[] demo = {1, 2, 3, 4, 5}; System.arraycopy(demo, 0, demo, 1, 4); System.out.println("arraycopy(demo, 0, demo, 1, 4) -> " + Arrays.toString(demo) + " (as if through a temporary copy)"); // overlap is safe
        int[] mnTree = new int[4]; System.out.println("new int[4] before building: " + Arrays.toString(mnTree) + " -> min of anything would be 0"); // zero-filled
        Arrays.fill(mnTree, Integer.MAX_VALUE); System.out.println("after Arrays.fill(MAX_VALUE): min(" + mnTree[0] + ", 42) = " + Math.min(mnTree[0], 42) + "; MAX_VALUE + 1 = " + (mnTree[0] + 1)); // safe to compare, never add
    }
}
```
```text
Math.min: 500/500
Arrays.fill: 500/500
Arrays.toString: 500/500
System.arraycopy inside one array (overlapping): 500/500
(lo + hi) >>> 1 correct: 500/500; (lo + hi) / 2 wrong: 357/500
arraycopy(demo, 0, demo, 1, 4) -> [1, 1, 2, 3, 4] (as if through a temporary copy)
new int[4] before building: [0, 0, 0, 0] -> min of anything would be 0
after Arrays.fill(MAX_VALUE): min(2147483647, 42) = 42; MAX_VALUE + 1 = -2147483648
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Math.min(a, b)` | one compare; the JIT often turns it into a conditional move | O(1) | O(1) |
| `Arrays.fill(a, v)` | one loop writing v into every slot | O(n) | O(1) |
| `Arrays.toString(a)` | a `StringBuilder` with `[`, `", "` between items and `]` | O(n) | O(n) for the text |
| `System.arraycopy(src, sp, dst, dp, len)` | a fast block copy; inside one array it behaves as if it copied through a temporary array, so overlapping ranges are safe | O(len) | O(1) |
| `(lo + hi) >>> 1` | unsigned shift: reads the overflowed sum as a 32-bit unsigned number, so the midpoint is right | O(1) | O(1) |

**Worth remembering:** `(lo + hi) / 2` was wrong in 357 of 500 cases with large indexes, while `>>> 1` was always right. And a new `int[]` is full of zeros, which is the wrong start for a min tree.

## 11. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that segment and Fenwick trees becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Range Sum Query: Mutable (307), Count of Smaller Numbers After Self (315), Reverse Pairs (493).
- Range Sum Query 2D: Mutable (308, premium), My Calendar III (732), Falling Squares (699).
- Count of Range Sum (327), Create Sorted Array through Instructions (1649).
- Longest Increasing Subsequence II (2407), Number of Longest Increasing Subsequence (673, with a tree).

**Practice:** solve [day-34-practice-problems.md](day-34-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 12. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Range queries **and** updates: Fenwick or segment tree, O(log n) each.
- Fenwick: 1-based, `tree[i]` covers `(i − (i & -i), i]`. `add` climbs with `i += i & -i`; `prefix` descends with `i -= i & -i`.
- Range sum = `prefix(r) − prefix(l − 1)`. Range add + point query = Fenwick on differences.
- Segment tree: node k has children 2k and 2k + 1; size 4n; three cases in a query; any associative operation; neutral element per operation.
- Bottom-up segment tree: 2n slots, leaves at n.., half-open `[l, r)`, no recursion.
- Measured, 10⁶ operations: Fenwick 85 ms, iterative tree about 140 ms, recursive tree about 440 ms. Naive was 892 ms already at 10⁵.
- Use `long` for sums, `MAX_VALUE` as the neutral element for min, and never add to it.

---

**Next:** Day 35, bit manipulation (masks, `Integer` bit methods, subsets as numbers).
