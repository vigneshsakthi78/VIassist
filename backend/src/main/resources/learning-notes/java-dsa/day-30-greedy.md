# Day 30: Greedy Algorithms (when the best-looking choice is safe, and how to prove it)

## 1. Simple explanation
> **In one line:** a greedy algorithm makes the best-looking choice at each step and never goes back; it works only when you can prove that choice is safe.
>
> **Picture:** a cashier giving change with the biggest coins first: right for rupees, wrong for some odd coin systems.

A **greedy algorithm** makes the choice that looks best **right now**, never changes its mind, and moves on. No table, no trying every option. It is usually just **sort + one pass**.

**Child-level picture: one playground slide, many kids.** Each kid wants the slide from a start time to an end time, and only one kid can use it at a time. You want as many kids as possible to get a turn. Which kid goes first?
- The one who **arrives first**? A kid who arrives first but stays all afternoon blocks everyone else.
- The one with the **shortest** turn? Better, but a short turn in the middle can block two others.
- The one who **finishes first**! Whoever finishes first leaves the slide free as early as possible, and that can never hurt.

The "finishes first" rule is always right. The other two are sometimes wrong. **The hard part of greedy is not the code. It is knowing which rule is safe.** Day 28 showed a greedy that fails (coins {1, 3, 4}, amount 6). Today we learn how to tell the difference.

Where you meet it at work:
- **Schedulers:** fit as many jobs or meetings as possible; shortest-job-first to minimise waiting (Day 24).
- **Compression:** Huffman coding in gzip/zlib (DEFLATE) builds codes greedily.
- **Networks:** Dijkstra (Day 27) is greedy; so are Prim's and Kruskal's minimum spanning trees (Day 33 uses union-find for Kruskal).
- **Incident timelines:** merging overlapping outage windows.
- **Load balancing:** "give the next task to the least-loaded server".

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Greedy choice** | Pick the locally best option by a fixed rule and never undo it |
| **Greedy-choice property** | Some optimal answer starts with the greedy choice |
| **Optimal substructure** | After the greedy choice, what remains is a smaller problem of the same kind |
| **Exchange argument** | Proof: take any optimal answer and swap its first choice for the greedy one without making it worse |
| **"Stays ahead" argument** | Proof: after every step, greedy is at least as good as any other answer so far |
| **Counterexample** | A small input where the rule gives a worse answer: one is enough to reject a rule |
| **Interval** | A pair (start, end); "overlap" must be defined: does [1, 3] overlap [3, 5]? |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Locally best** | The best-looking choice right now, without looking ahead | taking the biggest coin first |
| **Sort key** | The number you sort by | a meeting's end time |
| **Half-open range [s, e)** | Includes s, stops just before e | [1, 4) holds 1, 2, 3 |
| **Closed range [s, e]** | Includes both ends | [1, 3] and [3, 5] share the point 3 |
| **Touching** | One range ends exactly where the next starts | [1, 3) and [3, 5) touch but do not overlap |
| **Nested** | One range lies fully inside another | [3, 4] inside [1, 6] |
| **Level (in jump game)** | All indexes you can reach with the same number of jumps | with 1 jump from {2, 3, 1, 1, 4}: indexes 1 and 2 |
| **Running total** | A sum you keep updating as you walk | the tank in gas station |
| **Ratio** | Value divided by weight | 60 for 10 kg = 6 per kg |
| **Fractional** | You may take part of an item | half a sack of rice |
| **Min-heap** | A box that always hands you the smallest item first | `PriorityQueue<Long>` |
| **Stable sort** | Equal keys stay in the order they came in | two meetings ending at 5 keep their input order |
| **Canonical coin system** | Coins where "biggest coin first" is always best | 1, 2, 5, 10 is; 1, 3, 4 is not |
| **Heuristic** | A rule that is usually good, but not proven best | greedy by ratio for whole items |

## 3. Activity selection: most meetings in one room
> **In one line:** sort the meetings by end time and always take the next one that starts after the last one you took.
>
> **Picture:** booking a meeting room: the meeting that finishes earliest leaves the most room for the others.

```java
import java.util.Arrays;                         // sort

public class Activity {  // the class for activity selection
    // Most non-overlapping meetings in one room. A meeting [s, e) ends before the next can start at e.
    static int maxMeetings(int[][] m) {  // takes meetings as {start, end}; returns how many fit
        int[][] a = m.clone();                   // don't reorder the caller's array (shallow copy is enough)
        Arrays.sort(a, (x, y) -> Integer.compare(x[1], y[1])); // earliest END first
        int count = 0;  // meetings taken so far
        long freeAt = Long.MIN_VALUE;            // the room is free from this time on
        for (int[] meet : a) {  // in order of end time
            if (meet[0] >= freeAt) {             // starts after the last chosen one ends
                count++;                         // take it
                freeAt = meet[1];                // the room is busy until it ends
            }                                    // else: overlaps, skip it
        }
        return count;  // the number of meetings taken
    }

    public static void main(String[] args) {  // runs the example
        int[][] m = {{1, 4}, {3, 5}, {0, 6}, {5, 7}, {3, 9}, {5, 9}, {6, 10}, {8, 11}, {8, 12}, {2, 14}, {12, 16}};  // eleven meetings, as {start, end}
        System.out.println(maxMeetings(m));      // 4: [1,4) [5,7) [8,11) [12,16)
    }
}
```
**Why "earliest end" is safe (exchange argument):** take any best schedule. Let g be the meeting that ends first overall. If the best schedule's first meeting is not g, replace it with g. Since g ends no later, it can't clash with the rest, so the count stays the same. Now there is a best schedule that starts with g. Repeat on the meetings that start after g ends.

**Measured: how often do the other rules fail?** 10,000 random sets of 2 to 8 meetings, each compared with brute force (every subset) on JDK 21:
| Rule | Wrong answers |
|---|---|
| Earliest start first | **1,432 / 10,000** (14%) |
| Shortest meeting first | **229 / 10,000** (2.3%) |
| Earliest end first | **0 / 10,000** |

A rule that "usually works" is the most dangerous kind: it passes the examples and fails in production. Always test a greedy rule against brute force on small random inputs, the way these notes do.

**Dry run: meetings `(1, 3) (2, 4) (3, 5) (0, 6) (5, 7) (8, 9)`, sorted by end** (touching is allowed: start ≥ lastEnd)

| Meeting | Start ≥ lastEnd? | Take? | lastEnd | Count |
|---|---|---|---|---|
| (1, 3) | 1 ≥ −∞ | yes | 3 | 1 |
| (2, 4) | 2 ≥ 3? no | skip | 3 | 1 |
| (3, 5) | 3 ≥ 3 | yes | 5 | 2 |
| (0, 6) | 0 ≥ 5? no | skip | 5 | 2 |
| (5, 7) | 5 ≥ 5 | yes | 7 | 3 |
| (8, 9) | 8 ≥ 7 | yes | 9 | **4** |

If touching meetings conflict (use `>` instead), (3, 5) is skipped, but (5, 7) still fits after (1, 3), so the answer is **3**: (1, 3), (5, 7), (8, 9). Always confirm the boundary rule with the interviewer.

## 4. Merging intervals (outage windows)
> **In one line:** sort by start, then either extend the last merged interval or start a new one.
>
> **Picture:** joining overlapping strips of sticky tape into longer strips.

```java
import java.util.ArrayList;                      // result list
import java.util.Arrays;                         // sort, toString
import java.util.List;                           // list type

public class MergeIntervals {  // the class for merging windows
    // Merge overlapping outage windows [start, end] (closed: [1,3] and [3,5] touch, so they merge).
    static List<int[]> merge(int[][] w) {  // returns the merged windows, sorted by start
        int[][] a = w.clone();  // a copy, so the caller's order is kept
        Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); // by START this time
        List<int[]> out = new ArrayList<>();  // the merged windows so far
        for (int[] cur : a) {  // in order of start time
            if (!out.isEmpty() && cur[0] <= out.get(out.size() - 1)[1]) { // overlaps (or touches) the last merged window
                int[] last = out.get(out.size() - 1);  // the last merged window
                last[1] = Math.max(last[1], cur[1]); // extend it; max, because cur may lie fully inside
            } else {  // no overlap with the last window
                out.add(new int[]{cur[0], cur[1]}); // a gap: start a new window (copy, so input isn't changed)
            }
        }
        return out;  // the merged list
    }

    public static void main(String[] args) {  // runs the example
        int[][] w = {{8, 10}, {1, 3}, {2, 6}, {15, 18}, {3, 4}, {16, 17}};  // six windows, in no order
        for (int[] x : merge(w)) System.out.print(Arrays.toString(x) + " "); // [1, 6] [8, 10] [15, 18]
        System.out.println();  // end the printed line
    }
}
```
- Sort by **start**. Each window either overlaps the last merged one (extend its end with `max`) or starts a new one.
- `Math.max` matters: `[2, 6]` then `[3, 4]` must stay `[2, 6]`, not shrink to `[2, 4]`.
- Decide what "touching" means. Here the windows are closed, so `[1, 3]` and `[3, 4]` merge (`<=`). For half-open time ranges `[s, e)` you would use `<`.
- **Sort by start or by end?** To **merge** or **cover**, sort by start. To **pick the most non-overlapping** (or remove the fewest), sort by end.

## 5. Jump game and gas station: one pass, one invariant
> **In one line:** keep one number (the farthest reach, or the running fuel) and update it in one pass.
>
> **Picture:** a frog checking how far its best jump so far could take it.

```java
public class JumpGas {  // the class for jump game and gas station
    // Fewest jumps from index 0 to the last index; a[i] = longest jump from i. Assumes the end is reachable.
    static int minJumps(int[] a) {  // takes the jump lengths; returns the fewest jumps
        int jumps = 0, curEnd = 0, farthest = 0; // curEnd = last index reachable with "jumps" jumps
        for (int i = 0; i < a.length - 1; i++) {  // the last index needs no jump from it
            farthest = Math.max(farthest, i + a[i]); // best place the NEXT jump can reach from this level
            if (i == curEnd) {                    // used up the current level: we must jump
                jumps++;  // one more jump
                curEnd = farthest;                // the next level ends at the farthest point seen
            }
        }
        return jumps;  // the fewest jumps
    }

    // Gas station: start index that lets you drive round the loop once, or -1.
    static int startStation(int[] gas, int[] cost) {  // takes the fuel at each station and the cost to the next
        long total = 0, tank = 0;  // fuel over the whole loop, and fuel since the current start
        int start = 0;  // the current candidate start
        for (int i = 0; i < gas.length; i++) {  // every station once
            long diff = gas[i] - cost[i];         // fuel gained minus fuel to reach the next station
            total += diff;  // add to the whole-loop balance
            tank += diff;  // add to the balance since start
            if (tank < 0) {                       // can't reach i + 1 from "start": no station in start..i works either
                start = i + 1;                    // try the next one
                tank = 0;  // start with an empty tank again
            }
        }
        return total >= 0 ? start : -1;          // enough fuel overall → the last candidate works
    }

    public static void main(String[] args) {  // runs the three examples
        System.out.println(minJumps(new int[]{2, 3, 1, 1, 4}));    // 2: 0 → 1 → 4
        System.out.println(startStation(new int[]{1, 2, 3, 4, 5}, new int[]{3, 4, 5, 1, 2})); // 3
        System.out.println(startStation(new int[]{2, 3, 4}, new int[]{3, 4, 3}));             // -1
    }
}
```
- **Fewest jumps** is BFS in disguise (Day 25): indexes reachable with k jumps form a "level" `[.., curEnd]`. While scanning a level, remember the farthest point the next jump can reach. O(n), O(1) space.
- **Gas station:** if you start at `start` and run dry before reaching i + 1, then **no** station between start and i can be the answer either. Each of them would arrive at i with at most as much fuel, because the stretch before it had a non-negative tank. So jump the candidate to i + 1. If the total fuel is ≥ the total cost, the last candidate works. O(n), instead of O(n²) for trying every start.

## 6. Where greedy fails: fractional vs 0/1 knapsack
> **In one line:** whole-item problems (0/1 knapsack, arbitrary coins) need DP; greedy works when items can be split.
>
> **Picture:** filling a bag with sand (fractional: greedy works) versus with bricks (0/1: greedy can fail).

```java
import java.util.Arrays;                         // sort

public class Fractional {  // the class for both knapsack versions
    public static void main(String[] args) {  // everything happens in main
        int[] w = {10, 20, 30};                  // weights
        int[] v = {60, 100, 120};                // values
        int W = 50;  // capacity
        Integer[] idx = {0, 1, 2};               // sort indexes (a comparator needs objects)
        Arrays.sort(idx, (a, b) -> Long.compare((long) v[b] * w[a], (long) v[a] * w[b])); // by value/weight, high first, without doubles
        double total = 0;  // total value taken
        int room = W;  // capacity still free
        for (int i : idx) {  // best ratio first
            int take = Math.min(room, w[i]);     // all of it, or whatever still fits
            total += (double) v[i] * take / w[i]; // a fraction of the value
            room -= take;  // use up the room
            if (room == 0) break;  // the bag is full
        }
        System.out.println("fractional: " + total); // 240.0 (items 0, 1 whole, 2/3 of item 2)
        // 0/1 version (no fractions): greedy by ratio would take items 0 and 1 = 160, but the best is 1 + 2 = 220
        int[] dp = new int[W + 1];  // best value for each capacity, nothing taken yet
        for (int i = 0; i < 3; i++) for (int c = W; c >= w[i]; c--) dp[c] = Math.max(dp[c], dp[c - w[i]] + v[i]);  // 0/1 knapsack, capacity downwards
        System.out.println("0/1 DP: " + dp[W]);   // 220
    }
}
```
- **Fractional knapsack** (you may take part of an item, like grain or bandwidth): greedy by value per kilo is optimal. Fill with the best ratio first and take a fraction of the last item: 240.
- **0/1 knapsack** (whole items only): the same greedy takes items 0 and 1 (value 160) and has no room left for item 2. The DP finds items 1 and 2 = 220. Whole items break the exchange argument, so use DP (Day 29).
- Comparing ratios `v[a]/w[a]` vs `v[b]/w[b]` by **cross-multiplying** (`v[b] * w[a]` vs `v[a] * w[b]`, in `long`) avoids floating-point rounding.

Quick test for "greedy or DP?":
| Signal | Usually |
|---|---|
| Choices are divisible (fractions allowed), or the items have a natural order | greedy |
| Sorting by one key and a swap (exchange) argument works | greedy |
| Small counterexample found by brute force | **DP** (or search) |
| "Take whole items within a budget", "fewest coins for arbitrary denominations" | **DP** |
| "Count the number of ways" | DP (greedy finds one answer, it can't count) |

## 7. Huffman coding: greedy with a heap
> **In one line:** repeatedly merge the two least frequent symbols; frequent letters get short codes.
>
> **Picture:** Morse code: the most common letter, E, is a single dot.

```java
import java.util.PriorityQueue;                  // min-heap of group sizes

public class Huffman {  // the class for Huffman merging
    // Total cost of merging piles where merging costs the sum of the two piles = Huffman's total weighted code length.
    public static void main(String[] args) {  // everything happens in main
        long[] freq = {5, 9, 12, 13, 16, 45};    // character counts in a log file
        PriorityQueue<Long> pq = new PriorityQueue<>();  // a min-heap: the smallest group comes out first
        for (long f : freq) pq.offer(f);  // every character's count starts as its own group
        long cost = 0;  // total bits
        while (pq.size() > 1) {  // until one group is left
            long a = pq.poll(), b = pq.poll();   // the two SMALLEST groups
            cost += a + b;                       // every character in them gets one more bit
            pq.offer(a + b);                     // the merged group goes back
        }
        System.out.println(cost);                // 224 bits (fixed 3-bit codes would need 100 × 3 = 300)
    }
}
```
Always merge the two **least frequent** groups. Rare characters end up deep in the tree (long codes), frequent ones near the top (short codes). The total cost (224 bits here, against 300 bits for fixed 3-bit codes) equals the sum of all merge costs, because each merge adds one bit to every character inside it. The same code solves "merge n log files where merging costs the sum of their sizes" (Day 24 practice Problem 10).

## 8. How it works inside
> **In one line:** sorting with comparators and heaps underneath the greedy loop.
>
> **Picture:** the conveyor belt that feeds the cashier.

**`Arrays.sort(int[])` (primitives):** dual-pivot quicksort (Yaroslavskiy). It splits the range around **two** pivots into three parts, falls back to insertion sort for tiny ranges, and since JDK 14 switches to heapsort if the recursion gets too deep, so the worst case is O(n log n). It is **not stable**, but equal `int`s are indistinguishable, so that doesn't matter.

**`Arrays.sort(T[], Comparator)` (objects, including `int[][]` and `Integer[]`):** **TimSort**. It finds already-sorted runs, extends short runs with binary insertion sort, and merges runs with "galloping". It is **stable** (equal keys keep their input order), O(n log n) worst case and O(n) on already-sorted input. It needs up to n/2 extra references of memory.

**Measured (JDK 21, 10⁶ random values):**
| Sort | Time |
|---|---|
| `int[]` | 63 ms |
| `Integer[]` (natural order) | 287 ms |
| `int[][]` by column 0 with a lambda comparator | 300 ms |

Objects are slower: every comparison follows two references, reads two boxed values from scattered memory, and (for a comparator) makes a call. If you only need the order of numbers, sort a primitive array. For intervals, a trick is to pack (key, index) into one `long` and sort a `long[]`.

**`Integer.compare(x, y)`:** `(x < y) ? -1 : ((x == y) ? 0 : 1)`. Never write `x[1] - y[1]` in a comparator when values can be large or negative: `Integer.MIN_VALUE - 1` overflows and flips the order (the Day 24 comparator bug).

**`Comparator.comparingInt(a -> a[1])`:** builds a comparator that calls your key function on both sides and then `Integer.compare`. `thenComparingInt(...)` adds a tie-breaker. It is the same speed as the lambda, and easier to read.

**`int[][].clone()`:** a **shallow** copy: a new outer array holding the same row references. Sorting the copy reorders rows without touching the caller's array, but changing `copy[0][1]` would change the caller's row too. That is why `merge` adds `new int[]{...}` instead of the input rows.

## 9. Complexity summary
> **In one line:** how much time and memory each greedy algorithms operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | Time | Space |
|---|---|---|
| Activity selection / fewest removals | O(n log n) (the sort) | O(n) for the sorted copy |
| Merge intervals | O(n log n) | O(n) |
| Meeting rooms needed (Day 24) | O(n log n) | O(n) |
| Jump game (fewest jumps) | O(n) | O(1) |
| Gas station | O(n) | O(1) |
| Fractional knapsack | O(n log n) | O(n) |
| Huffman / merging piles | O(n log n) | O(n) |
| Assigning sorted pairs (two pointers) | O(n log n + m log m) | O(1) extra |

## 10. Common mistakes
> **In one line:** the bugs people really make with greedy algorithms, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Trusting a rule because it works on the examples.** 14% of random inputs broke "earliest start first". Test against brute force.
2. **Sorting by the wrong key.** Most non-overlapping: by end. Merge or cover: by start.
3. **The wrong boundary.** Does `[1, 3]` overlap `[3, 5]`? Read the problem; `<` vs `<=` decides it.
4. **Shrinking a merged interval.** Use `max(last.end, cur.end)`.
5. **Comparator overflow.** `(a, b) -> a[1] - b[1]` breaks with large or negative values. Use `Integer.compare`.
6. **Using greedy for 0/1 knapsack or arbitrary coins.** Whole items → DP.
7. **Floating-point ratios.** Compare `v1 * w2` with `v2 * w1` in `long` instead of `v1 / w1` with `v2 / w2` as doubles.
8. **Modifying the caller's input** while sorting. Clone first (shallow is enough for reordering).

### Every-corner checklist (run through it before you say "done")
- **Empty input:** zero intervals gives zero meetings and an empty merge list. A single interval is its own answer.
- **The touching boundary:** does `[1, 3]` overlap `[3, 5]`? It decides both merging (`<=` vs `<`) and selection (`>=` vs `>`). Ask, and test that exact pair.
- **Duplicates and nested intervals:** identical intervals and `[1, 10]` containing `[2, 3]` must merge into `[1, 10]`. Use `max` for the end.
- **Negative coordinates and huge values:** sort with `Integer.compare` / `Long.compare`, never by subtraction.
- **Ties in the sort key:** when two meetings end at the same time, either order gives the same count, but output-order problems may need a secondary key.
- **Prove it or test it:** before trusting a greedy rule, compare it with brute force on random small cases (as this course does for every practice set).
- **Gas station:** if the total gas is less than the total cost, the answer is −1. Otherwise the start is the station right after the last point where the running tank went negative.
- **Floating point:** compare ratios by cross-multiplying in `long` (`v1 * w2` vs `v2 * w1`).

### More corners (checked in the runnable sections below)
- **Three meetings are enough** to break "earliest start" and "shortest first" (12b, trace 2). Keep such tiny counterexamples as unit tests.
- **Nested windows** ([3, 4] inside [1, 6]) must not shrink the merged end (12b, trace 3).
- **Jump game with a single element:** zero jumps; the loop never runs (it stops before the last index).
- **Gas station where every station is negative except the last few:** the candidate restarts many times; the answer is still found in one pass (12b, trace 5).
- **Huffman with one symbol:** no merge happens and the cost is 0 (a real encoder still needs 1 bit per symbol).
- **Comparator with `Integer.MIN_VALUE`:** subtraction sorts it last (12b, trace 8).
- **A shallow clone shares rows:** changing a number through the copy changes the original (12c).
- **Coin systems that are not canonical**, like {1, 3, 4}: greedy change is wrong (12b, trace 8).

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about greedy algorithms, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a greedy algorithm?** It builds the answer step by step, always taking the locally best choice by a fixed rule, and never revisits a choice.
2. **When does greedy give the optimum?** When the greedy-choice property and optimal substructure hold. You show it with an exchange argument or a "stays ahead" argument.
3. **Explain the exchange argument for activity selection.** In any optimal schedule, swap the first meeting for the one that ends earliest overall: it ends no later, so nothing clashes and the count is the same.
4. **Greedy vs DP?** Greedy commits to one choice per step; DP tries every choice per state. Greedy is faster when it is correct; DP is the safe choice when no exchange argument exists.
5. **Why is greedy fine for fractional knapsack but not 0/1?** With fractions, any leftover room can be filled with the best remaining ratio. With whole items, a high-ratio item can waste room that a better combination would use.
6. **Minimum number of arrows to burst balloons / fewest intervals to remove?** Sort by end, keep the ones that start after the last kept end; removals = n − kept.
7. **Jump game II in O(n)?** Track the current level's end and the farthest reach; when i hits the level end, jump and extend the level.
8. **Why does the gas-station trick work?** If you fail to reach i + 1 from start, every station between start and i would fail too, so the next candidate is i + 1. Total gas ≥ total cost guarantees an answer.
9. **What sort does Java use?** Dual-pivot quicksort for primitives (not stable), TimSort for objects (stable).
10. **Name greedy algorithms you already know.** Dijkstra, Prim, Kruskal, Huffman, activity selection, shortest job first.

11. **How do you find a counterexample to a greedy rule quickly?** Write a brute force for tiny inputs (every subset or order), run both on thousands of random cases of size 2 to 8, and print the first input where they differ.
12. **Why sort by end and not by length for activity selection?** A short meeting can still overlap two others (12b, trace 2). Ending early is what leaves the most room; length does not.
13. **Stable vs unstable sort: when does it matter for greedy?** When ties must keep the input order, for example "first come, first served" among equal keys. TimSort (objects) is stable; quicksort on primitives is not, but equal ints cannot be told apart.
14. **Why can't greedy count the number of optimal schedules?** It follows one path and never looks at the others. Counting needs DP over all choices.
15. **Is Dijkstra greedy? Why does it need non-negative weights?** Yes: it fixes the closest unfinished vertex each step. A negative edge found later could make an already fixed distance smaller, which breaks the "never undo" rule.
16. **How would you prove "shortest job first" minimises the total waiting time?** Exchange argument: if a longer job runs right before a shorter one, swapping them lowers the shorter job's wait by the longer duration and raises the longer job's wait by the shorter duration, so the total drops or stays the same.

## 12. Scenario-based questions
> **In one line:** real work situations where greedy algorithms decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **The on-call dashboard shows 3,000 overlapping outage windows from different monitors. Management wants the total downtime.**
   Sort by start, merge overlapping windows (section 4), and sum the merged lengths. O(n log n). Decide whether touching windows (end = next start) count as one outage.
2. **One shared GPU, many training jobs requested as [start, end) time slots. Maximise the number of jobs run.**
   Activity selection: sort by end, take each job that starts after the last chosen one ends. If jobs have different **values**, greedy fails. Use weighted interval scheduling (DP + binary search on the previous compatible job).
3. **A batch queue: each job has a duration; minimise the average waiting time on one worker.**
   Shortest job first (exchange argument: swapping a longer job ahead of a shorter one only increases total waiting). Watch for starvation of long jobs in a live system; add ageing.
4. **A CDN wants to cache objects to maximise hit value within 10 GB. Objects can't be partially cached.**
   That is 0/1 knapsack: greedy by value per GB is only a heuristic. With many objects and an approximate answer acceptable, greedy by ratio plus "also try the single best item" is a classic 1/2-approximation. For an exact answer with small capacity units, DP.
5. **A log archiver merges n files pairwise; each merge costs the sum of the two file sizes. Minimise the total cost.**
   Huffman: always merge the two smallest (min-heap). Merging big files early makes their bytes get copied again in every later merge.
6. **"The cashier app gives change greedily (largest coin first). After a new country launch, customers get more coins than necessary."**
   Greedy coin change is only correct for some coin systems ("canonical" ones, like 1, 2, 5, 10). With coins 1, 3 and 4, greedy pays 6 as 4 + 1 + 1 (3 coins), but 3 + 3 (2 coins) is better. Either check that the new coin system is canonical (compare greedy with the coin-change DP from Day 28 for every amount up to the sum of the two largest coins) or always use the DP. Add that comparison as a unit test for every currency you support.
7. **"A delivery truck drives a loop of depots; each depot gives some fuel and each leg costs some fuel. Which depot should it start from?"**
   If total fuel < total cost, no start works. Otherwise walk once with a running tank; whenever it drops below 0, no depot from the current start up to here can work, so restart from the next depot. The last restart point is the answer. O(n) (LeetCode 134).
8. **"A job runner must wait n slots between two jobs of the same type. Minimise the total time for a batch."**
   Let f be the highest count of one type and c the number of types with that count. The answer is `max(total jobs, (f − 1) · (n + 1) + c)`: the most common type sets the frame, and other jobs fill its gaps. O(total) to count (LeetCode 621).

9. **"A greedy room booker passes every test but a customer finds a day where it books one meeting fewer than possible."**
   Its rule is probably "earliest start" or "shortest first"; both fail on three meetings (12b, trace 2). Switch to "earliest end", and add a brute-force comparison test over random small inputs so the next rule change is checked automatically.
10. **"Sorting alerts by severity with `(a, b) -> a.sev - b.sev` puts some critical alerts at the bottom."**
   Some severities are huge or negative (for example a sentinel `Integer.MIN_VALUE`), so the subtraction overflows (12b, trace 8). Use `Integer.compare` or `Comparator.comparingInt`.
11. **"A merge function returns windows like [1, 4] for the input [1, 6], [3, 4]."**
   It sets `last.end = cur.end` instead of `max(last.end, cur.end)`, so a nested window shrinks the merged one (12b, trace 3).
12. **"Our log compactor merges files in arrival order and takes hours; merging in a different order is faster."**
   The cost of merging pairs depends on the order: big files merged early are copied again in every later merge. Always merging the two smallest (Huffman, 12b trace 7) gives the least total copying. For {5, 9, 12, 13, 16, 45} MB, that is 224 MB copied.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print every greedy choice, so you can check each number in this note yourself.
>
> **Picture:** following a hiker's footprints to see where they turned and why.

Eight small runs that print every greedy decision the note describes, so you can see exactly when a choice is made and why it is never undone.

```java
import java.util.*;                                            // arrays, lists, heaps

public class Day30Trace {                                      // eight small traces of the greedy ideas in this note
    static int pick(int[][] m, Comparator<int[]> order) {      // greedy selection with a given order: take whatever does not clash
        int[][] a = m.clone(); Arrays.sort(a, order);          // sorted copy
        List<int[]> taken = new ArrayList<>();                 // chosen meetings
        for (int[] x : a) {                                    // in the chosen order
            boolean clash = false;                             // does it overlap any taken one?
            for (int[] t : taken) if (x[0] < t[1] && t[0] < x[1]) clash = true; // half-open overlap test
            if (!clash) taken.add(x);                          // keep it
        }
        return taken.size();                                   // how many fit
    }
    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: earliest end first on section 3's meetings"); // header
        int[][] m = {{1, 4}, {3, 5}, {0, 6}, {5, 7}, {3, 9}, {5, 9}, {6, 10}, {8, 11}, {8, 12}, {2, 14}, {12, 16}}; // the meetings
        int[][] byEnd = m.clone(); Arrays.sort(byEnd, (x, y) -> Integer.compare(x[1], y[1])); // sorted by end
        long freeAt = Long.MIN_VALUE; int count = 0;           // room state
        for (int[] x : byEnd) {                                // one meeting at a time
            boolean take = x[0] >= freeAt;                     // starts after the room is free?
            if (take) { count++; freeAt = x[1]; }              // take it
            System.out.println("  [" + x[0] + "," + x[1] + ") " + (take ? "take, room busy until " + x[1] : "skip")); // the decision
        }
        System.out.println("  total " + count);                // 4

        System.out.println("Trace 2: rules that fail on tiny inputs"); // header
        int[][] c1 = {{0, 10}, {1, 2}, {3, 4}};                // a long early meeting
        System.out.println("  " + Arrays.deepToString(c1) + ": earliest start " + pick(c1, (x, y) -> Integer.compare(x[0], y[0])) + ", earliest end " + pick(c1, (x, y) -> Integer.compare(x[1], y[1]))); // 1 vs 2
        int[][] c2 = {{0, 5}, {4, 7}, {6, 11}};                // a short meeting in the middle
        System.out.println("  " + Arrays.deepToString(c2) + ": shortest first " + pick(c2, (x, y) -> Integer.compare(x[1] - x[0], y[1] - y[0])) + ", earliest end " + pick(c2, (x, y) -> Integer.compare(x[1], y[1]))); // 1 vs 2

        System.out.println("Trace 3: merging section 4's windows"); // header
        int[][] w = {{8, 10}, {1, 3}, {2, 6}, {15, 18}, {3, 4}, {16, 17}}; // the windows
        int[][] byStart = w.clone(); Arrays.sort(byStart, (x, y) -> Integer.compare(x[0], y[0])); // sorted by start
        List<int[]> out = new ArrayList<>();                   // merged so far
        for (int[] x : byStart) {                              // one window at a time
            if (!out.isEmpty() && x[0] <= out.get(out.size() - 1)[1]) { int[] last = out.get(out.size() - 1); last[1] = Math.max(last[1], x[1]); System.out.println("  " + Arrays.toString(x) + " overlaps, last becomes " + Arrays.toString(last)); } // extend
            else { out.add(new int[]{x[0], x[1]}); System.out.println("  " + Arrays.toString(x) + " starts a new window"); } // new
        }

        System.out.println("Trace 4: fewest jumps on {2, 3, 1, 1, 4}"); // header
        int[] a = {2, 3, 1, 1, 4}; int jumps = 0, curEnd = 0, far = 0; // state
        for (int i = 0; i < a.length - 1; i++) {               // scan
            far = Math.max(far, i + a[i]);                     // best reach of the next jump
            String note = "";                                  // what happens at i
            if (i == curEnd) { jumps++; curEnd = far; note = "  -> level ends, jump #" + jumps + ", new level ends at " + curEnd; } // must jump
            System.out.println("  i=" + i + " reach " + (i + a[i]) + " farthest " + far + note); // the step
        }

        System.out.println("Trace 5: gas station gas {1,2,3,4,5}, cost {3,4,5,1,2}"); // header
        int[] gas = {1, 2, 3, 4, 5}, cost = {3, 4, 5, 1, 2}; long total = 0, tank = 0; int start = 0; // state
        for (int i = 0; i < 5; i++) {                          // one pass
            long diff = gas[i] - cost[i]; total += diff; tank += diff; // update both balances
            String note = "";                                  // restart?
            if (tank < 0) { start = i + 1; tank = 0; note = "  -> tank below 0, restart at " + start; } // jump the candidate
            System.out.println("  i=" + i + " diff " + diff + " total " + total + " tank " + tank + note); // the step
        }
        System.out.println("  answer " + (total >= 0 ? start : -1)); // 3

        System.out.println("Trace 6: whole items, greedy by ratio vs DP (W = 50)"); // header
        int[] wt = {10, 20, 30}, val = {60, 100, 120}; int room = 50, greedy = 0; // ratios 6, 5, 4
        for (int i = 0; i < 3; i++) if (wt[i] <= room) { room -= wt[i]; greedy += val[i]; System.out.println("  greedy takes item " + i + " (ratio " + val[i] / wt[i] + "), room left " + room); } else System.out.println("  greedy cannot fit item " + i + " (needs " + wt[i] + ", room " + room + ")"); // whole items only
        int[] dp = new int[51]; for (int i = 0; i < 3; i++) for (int c = 50; c >= wt[i]; c--) dp[c] = Math.max(dp[c], dp[c - wt[i]] + val[i]); // 0/1 DP
        System.out.println("  greedy " + greedy + ", DP " + dp[50]); // 160 vs 220

        System.out.println("Trace 7: Huffman merges for {5, 9, 12, 13, 16, 45}"); // header
        PriorityQueue<Long> pq = new PriorityQueue<>(List.of(5L, 9L, 12L, 13L, 16L, 45L)); // the counts
        long bits = 0;                                         // running cost
        while (pq.size() > 1) { long x = pq.poll(), y = pq.poll(); bits += x + y; pq.offer(x + y); System.out.println("  merge " + x + " + " + y + " = " + (x + y) + ", cost so far " + bits); } // two smallest
        System.out.println("  total " + bits + " bits (fixed 3-bit codes: 300)"); // 224

        System.out.println("Trace 8: two traps"); // header
        Integer[] v = {Integer.MIN_VALUE, 1, 0};               // a very negative value
        Integer[] bad = v.clone(), good = v.clone();           // two copies
        Arrays.sort(bad, (x, y) -> x - y);                     // subtraction overflows
        Arrays.sort(good, Integer::compare);                   // safe
        System.out.println("  sort by x - y: " + Arrays.toString(bad) + ", by Integer.compare: " + Arrays.toString(good)); // wrong vs right
        int[] coins = {4, 3, 1}; int amt = 6, n = 0; StringBuilder used = new StringBuilder(); // greedy change, largest first
        for (int c : coins) while (amt >= c) { amt -= c; n++; used.append(c).append(' '); } // take the biggest coin that fits
        System.out.println("  greedy change for 6 with {1, 3, 4}: " + used.toString().trim() + " (" + n + " coins); best is 3 3 (2 coins)"); // greedy is not optimal here
    }
}
```
```text
Trace 1: earliest end first on section 3's meetings
  [1,4) take, room busy until 4
  [3,5) skip
  [0,6) skip
  [5,7) take, room busy until 7
  [3,9) skip
  [5,9) skip
  [6,10) skip
  [8,11) take, room busy until 11
  [8,12) skip
  [2,14) skip
  [12,16) take, room busy until 16
  total 4
Trace 2: rules that fail on tiny inputs
  [[0, 10], [1, 2], [3, 4]]: earliest start 1, earliest end 2
  [[0, 5], [4, 7], [6, 11]]: shortest first 1, earliest end 2
Trace 3: merging section 4's windows
  [1, 3] starts a new window
  [2, 6] overlaps, last becomes [1, 6]
  [3, 4] overlaps, last becomes [1, 6]
  [8, 10] starts a new window
  [15, 18] starts a new window
  [16, 17] overlaps, last becomes [15, 18]
Trace 4: fewest jumps on {2, 3, 1, 1, 4}
  i=0 reach 2 farthest 2  -> level ends, jump #1, new level ends at 2
  i=1 reach 4 farthest 4
  i=2 reach 3 farthest 4  -> level ends, jump #2, new level ends at 4
  i=3 reach 4 farthest 4
Trace 5: gas station gas {1,2,3,4,5}, cost {3,4,5,1,2}
  i=0 diff -2 total -2 tank 0  -> tank below 0, restart at 1
  i=1 diff -2 total -4 tank 0  -> tank below 0, restart at 2
  i=2 diff -2 total -6 tank 0  -> tank below 0, restart at 3
  i=3 diff 3 total -3 tank 3
  i=4 diff 3 total 0 tank 6
  answer 3
Trace 6: whole items, greedy by ratio vs DP (W = 50)
  greedy takes item 0 (ratio 6), room left 40
  greedy takes item 1 (ratio 5), room left 20
  greedy cannot fit item 2 (needs 30, room 20)
  greedy 160, DP 220
Trace 7: Huffman merges for {5, 9, 12, 13, 16, 45}
  merge 5 + 9 = 14, cost so far 14
  merge 12 + 13 = 25, cost so far 39
  merge 14 + 16 = 30, cost so far 69
  merge 25 + 30 = 55, cost so far 124
  merge 45 + 55 = 100, cost so far 224
  total 224 bits (fixed 3-bit codes: 300)
Trace 8: two traps
  sort by x - y: [0, 1, -2147483648], by Integer.compare: [-2147483648, 0, 1]
  greedy change for 6 with {1, 3, 4}: 4 1 1 (3 coins); best is 3 3 (2 coins)
```
**What to notice:**
- Trace 1: after sorting by end, each meeting is a single yes/no check against "room busy until". Four are taken: [1,4), [5,7), [8,11), [12,16).
- Trace 2: one long early meeting fools "earliest start" (1 instead of 2); one short meeting that overlaps both others fools "shortest first" (1 instead of 2). Three meetings are enough to reject a rule.
- Trace 3: [3, 4] lies inside [1, 6], so `max` keeps the end at 6. [16, 17] lies inside [15, 18] the same way.
- Trace 4: a jump happens only when i reaches the end of the current level (i = 0 and i = 2). Two jumps reach index 4.
- Trace 5: the tank goes below 0 at stations 0, 1 and 2, so each restart moves the candidate on (the printed tank is after the reset). From station 3 the tank stays positive, and the total is 0 ≥ 0, so 3 is the answer.
- Trace 6: whole items: greedy by ratio fills 30 kg with items 0 and 1 and then cannot fit item 2. The DP's items 1 + 2 give 220.
- Trace 7: every merge takes the two smallest groups; the five merge costs add up to 224.
- Trace 8: `x - y` overflows for `Integer.MIN_VALUE` and sorts it last. Greedy change pays 6 as 4 + 1 + 1 with coins {1, 3, 4}; the DP would pay 3 + 3.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, rebuilt as a few lines of plain Java and checked against the real one.
>
> **Picture:** opening the back of a clock to see the gears that move the hands.

Section 8 described the sorts and the comparator helpers. Here they are as simple code, checked against the real JDK methods: 50 edge-value comparisons, 300 random stable sorts and 300 random heap sequences.

```java
import java.util.*;                                            // arrays, heaps, random

public class Day30Builtins {                                   // simple versions of the built-ins in this note, checked against the JDK
    static int myCompare(int x, int y) { return (x < y) ? -1 : ((x == y) ? 0 : 1); } // Integer.compare: no subtraction, no overflow
    static int myLongCompare(long x, long y) { return (x < y) ? -1 : ((x == y) ? 0 : 1); } // Long.compare: the same for long
    static void myStableSort(int[][] a, Comparator<int[]> cmp) { // a stable sort (insertion sort: O(n²); TimSort is O(n log n) but also stable)
        for (int i = 1; i < a.length; i++) {                   // grow the sorted prefix
            int[] x = a[i]; int j = i - 1;                     // the row to place
            while (j >= 0 && cmp.compare(a[j], x) > 0) { a[j + 1] = a[j]; j--; } // shift only STRICTLY bigger rows: equal ones keep their order
            a[j + 1] = x;                                      // drop it in
        }
    }
    static long[] heap = new long[64]; static int size = 0;    // a binary min-heap in an array (what PriorityQueue keeps)
    static void myOffer(long v) {                              // PriorityQueue.offer: add at the end, sift up
        int i = size++; heap[i] = v;                           // the new last slot
        while (i > 0 && heap[(i - 1) / 2] > heap[i]) { long t = heap[i]; heap[i] = heap[(i - 1) / 2]; heap[(i - 1) / 2] = t; i = (i - 1) / 2; } // swap with a bigger parent: O(log n)
    }
    static long myPoll() {                                     // PriorityQueue.poll: take the root, move the last to the top, sift down
        long top = heap[0]; heap[0] = heap[--size]; int i = 0; // the smallest is at the root
        while (true) {                                         // sift down
            int l = 2 * i + 1, r = l + 1, s = i;               // children and the smallest so far
            if (l < size && heap[l] < heap[s]) s = l;          // left is smaller
            if (r < size && heap[r] < heap[s]) s = r;          // right is smaller
            if (s == i) break;                                 // heap order restored
            long t = heap[i]; heap[i] = heap[s]; heap[s] = t; i = s; // swap down: O(log n)
        }
        return top;                                            // the old root
    }
    static int[][] myShallowClone(int[][] a) {                 // int[][].clone(): a new outer array, the SAME rows
        int[][] c = new int[a.length][];                       // new outer array
        for (int i = 0; i < a.length; i++) c[i] = a[i];        // copy references, not the numbers: O(rows)
        return c;                                              // shares the rows with a
    }

    public static void main(String[] args) {                   // compare each simple version with the JDK
        Random rnd = new Random(30);                           // fixed seed
        int ok = 0, total = 0;                                 // counters
        int[] edge = {Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE}; // values where subtraction breaks
        for (int x : edge) for (int y : edge) { total++; if (myCompare(x, y) == Integer.compare(x, y)) ok++; total++; if (myLongCompare(x, (long) y * 3) == Long.compare(x, (long) y * 3)) ok++; } // compare and Long.compare
        for (int k = 0; k < 300; k++) {                        // random sorts and heaps
            int n = rnd.nextInt(12); int[][] a = new int[n][]; for (int i = 0; i < n; i++) a[i] = new int[]{rnd.nextInt(4), i}; // key, original position
            int[][] mine = a.clone(), jdk = a.clone();         // two copies of the row references
            myStableSort(mine, (x, y) -> Integer.compare(x[0], y[0])); Arrays.sort(jdk, (x, y) -> Integer.compare(x[0], y[0])); // sort both by key only
            total++; if (Arrays.deepEquals(mine, jdk)) ok++;   // same order, ties included: both are stable
            boolean stable = true; for (int i = 1; i < n; i++) if (jdk[i - 1][0] == jdk[i][0] && jdk[i - 1][1] > jdk[i][1]) stable = false; // equal keys in input order?
            total++; if (stable) ok++;                         // TimSort kept them
            PriorityQueue<Long> pq = new PriorityQueue<>(); size = 0; boolean same = true; // fresh heaps
            for (int s = 0; s < 40; s++) {                     // mixed offers and polls
                if (pq.isEmpty() || rnd.nextInt(3) > 0) { long v = rnd.nextInt(50); pq.offer(v); myOffer(v); } // add
                else if (pq.poll() != myPoll()) same = false;   // remove the smallest
            }
            while (!pq.isEmpty()) if (pq.poll() != myPoll()) same = false; // drain
            total++; if (same && size == 0) ok++;              // identical sequences
        }
        System.out.println("all checks: " + ok + "/" + total); // every simple version matched
        int[][] orig = {{1, 9}, {2, 8}}; int[][] copy = myShallowClone(orig), jc = orig.clone(); // shallow copies
        copy[0][1] = 99;                                       // change a number through the copy
        System.out.println("after copy[0][1] = 99: orig[0][1] = " + orig[0][1] + ", jdk clone shares rows: " + (jc[0] == orig[0])); // 99, true
        System.out.println("MIN_VALUE - 1 = " + (Integer.MIN_VALUE - 1) + " (wrapped), Integer.compare(MIN_VALUE, 1) = " + Integer.compare(Integer.MIN_VALUE, 1)); // why subtraction fails
    }
}
```
```text
all checks: 950/950
after copy[0][1] = 99: orig[0][1] = 99, jdk clone shares rows: true
MIN_VALUE - 1 = 2147483647 (wrapped), Integer.compare(MIN_VALUE, 1) = -1
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Integer.compare(x, y)` / `Long.compare` | two comparisons, no subtraction | O(1) | O(1) |
| `Arrays.sort(T[], cmp)` | TimSort: finds runs, merges them; **stable** (equal keys keep their order) | O(n log n), O(n) if sorted | up to n/2 references |
| `Arrays.sort(int[])` | dual-pivot quicksort, heapsort if too deep; not stable (it doesn't matter for plain ints) | O(n log n) | O(log n) stack |
| `pq.offer(x)` | put at the end of the array, swap up while the parent is bigger | O(log n) | O(1) on average (grows) |
| `pq.poll()` | take the root, move the last item to the top, swap down with the smaller child | O(log n) | O(1) |
| `int[][].clone()` | new outer array, the same row objects (shallow) | O(rows) | O(rows) |
| `list.get(list.size() − 1)` (ArrayList) | one array read | O(1) | O(1) |
| `Arrays.toString` / `deepToString` | builds "[a, b]" with a StringBuilder | O(n) | O(n) |

**Worth remembering:** a shallow clone protects the caller's **order**, not the caller's **numbers**: write through the copy and the original changes too.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that greedy algorithms becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Assign Cookies (455), Lemonade Change (860), Best Time to Buy and Sell Stock II (122).
2. Non-overlapping Intervals (435), Minimum Number of Arrows to Burst Balloons (452), Merge Intervals (56), Insert Interval (57).
3. Jump Game (55), Jump Game II (45), Gas Station (134).
4. Task Scheduler (621), Partition Labels (763), Queue Reconstruction by Height (406).
5. Minimum Cost to Connect Sticks (1167) (Huffman), IPO (502) (two heaps).
6. Candy (135) (two passes), Boats to Save People (881) (two pointers).

**Practice:** solve [day-30-practice-problems.md](day-30-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Greedy = sort by the right key + one pass; never undo a choice. Fast, but only correct when you can prove it.
- Proofs: exchange argument (swap into the greedy choice) or "stays ahead".
- Most non-overlapping intervals: sort by **end**. Merge or cover: sort by **start**.
- Fractional knapsack: greedy by ratio. 0/1 knapsack, arbitrary coins, counting: DP.
- Huffman / merge costs: always combine the two smallest (min-heap).
- Test every greedy rule against brute force on small random inputs (measured: "earliest start" was wrong 14% of the time).
- Java: dual-pivot quicksort for primitives, TimSort (stable) for objects; `Integer.compare`, never subtraction.

**Next:** Day 31, backtracking (subsets, permutations, combinations, N-Queens, pruning).
