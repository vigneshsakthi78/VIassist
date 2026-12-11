# Day 38: Monotonic Stack and Monotonic Deque (next greater element, largest rectangle, sliding window maximum)

## 1. Simple explanation
> **In one line:** keep a stack or deque in sorted order, popping items that can never be an answer again, so each item is handled once: O(n).
>
> **Picture:** a line of people facing right: anyone shorter than a newcomer behind them can never be "the next taller person" for anyone else, so they leave.

Day 17 taught you what a stack and a queue are. Today you learn a **trick** that uses them to answer "who is the next bigger (or smaller) one?" questions in **one pass**, O(n), instead of O(n²).

**Child-level picture: kids standing in a line, all looking to the right.** Each kid wants to know: "who is the first kid on my right who is taller than me?"
- The slow way: every kid walks to the right, checking each kid, until they meet a taller one. A long line of kids getting shorter and shorter means everyone walks to the end: that's n × n steps.
- The clever way: walk along the line **once**, carrying a **waiting list** of kids who haven't found their answer yet. When a new kid arrives, every shorter kid on the waiting list says "you're my answer!" and leaves the list. Then the new kid joins the list.

The waiting list always goes **from tallest (bottom) to shortest (top)**, because a shorter kid could never stay below a taller newcomer. A stack whose values are always in order like this is called a **monotonic stack** ("monotonic" means "always going one way").

The same idea with a **deque** (a queue you can use from both ends, Day 17) gives the **sliding window maximum**: the biggest number in every window of k numbers, in O(n) total.

Where you meet it at work:
- **Stock and metrics dashboards:** "how many days since the price was higher than today?" (stock span) or "when does latency next exceed today's value?"
- **Monitoring:** the maximum CPU over the last 5 minutes, updated every second, without rescanning 300 samples each time (sliding window maximum).
- **Rate limiting and trading systems:** rolling max/min over a window of events.
- **Layout and graphics:** the biggest rectangle of free space in a skyline, or the biggest all-white rectangle in an image (largest rectangle in a histogram, applied row by row).
- **Compilers:** expression parsing with operator precedence uses a stack that pops while the top has higher priority, the same pop-while pattern.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Monotonic increasing stack** | Values rise from bottom to top; finds the next/previous **smaller** element |
| **Monotonic decreasing stack** | Values fall from bottom to top; finds the next/previous **greater** element |
| **Next greater element (NGE)** | For position i, the first value to the **right** that is bigger than `a[i]` |
| **Previous smaller element (PSE)** | For position i, the first value to the **left** that is smaller than `a[i]` |
| **Pop-while** | `while (stack not empty && top loses to the new item) pop;` the heart of every monotonic stack |
| **Amortized O(1)** | One step may pop many items, but over the whole run each item is pushed once and popped once, so the **total** is O(n) |
| **Monotonic deque** | A deque whose values stay in order front to back; the front is the window's max (or min) |
| **Sentinel** | An imaginary extra item (like a bar of height 0 at the end) that forces the stack to empty |
| **Histogram** | A row of bars of width 1 and given heights |
| **Monotonic stack** | A stack whose values stay increasing (or decreasing) from bottom to top (example: a decreasing stack for next greater) |
| **Sentinel bar** | An extra height-0 bar at the end that pops everything left on the stack (example: `i == n ? 0 : h[i]`) |
| **Span** | How many consecutive days before today had a price ≤ today's (example: stock span) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Stack** | A pile where you only touch the top: last in, first out | plates in a cupboard |
| **Deque** | A line you can join or leave at both ends | `offerLast`, `pollFirst` |
| **Push / pop / peek** | Put on top / take off the top / look at the top | `st.push(3)` |
| **Index** | The position of a value in the array | in `{2, 7}`, 7 is at index 1 |
| **Strictly greater** | Bigger, and not equal | 3 is strictly greater than 2, 2 is not strictly greater than 2 |
| **Window** | A block of k neighbouring values that slides by one | `1 3 -1`, then `3 -1 -3` |
| **Expire** | Leave the window because it is now too old | index 1 when the window starts at 2 |
| **Dominated** | Older **and** not bigger than a newer value, so it can never be a max again | 3 after 5 arrives |
| **Circular (ring)** | After the last item comes the first again | servers round a table |
| **Span** | How many days back in a row the price stayed ≤ today | 6 for the 85 in the sample |
| **Valley** | A low bar between two higher bars, where water collects | the 0 in `2 0 3` |
| **Boxing** | Wrapping an `int` in an `Integer` object so a collection can hold it | `ArrayDeque<Integer>` |
| **Synchronized** | Takes a lock on every call so two threads cannot clash | every `Stack` method |
| **Greedy** | Take the best-looking step now and never undo it | delete the first digit bigger than the next |

## 3. The slow way and why it hurts
> **In one line:** checking every later element for each element is O(n²), too slow for 10⁵ items.
>
> **Picture:** asking everyone in the queue, one by one, every single time.

For every i, walk right until something bigger shows up. On a **falling** list (5, 4, 3, 2, 1) nobody ever finds a bigger number, so every walk goes to the end: n + (n−1) + … = about n²/2 steps.

## 4. Next greater element with a monotonic stack
> **In one line:** a decreasing stack of waiting indexes; a bigger value answers every smaller one it pops.
>
> **Picture:** people waiting for a taller person to arrive.

```java
import java.util.ArrayDeque;                       // the stack we use (faster than the old Stack class)
import java.util.Arrays;                           // printing arrays
import java.util.Deque;                            // stack/queue interface

public class NextGreater {  // the whole program: NextGreater
    // Brute force: for each i, walk right until something bigger shows up
    static int[] slow(int[] a) {  // O(n²) reference
        int n = a.length;                          // how many numbers
        int[] ans = new int[n];                    // answer per position
        for (int i = 0; i < n; i++) {              // every position
            ans[i] = -1;                           // -1 = nobody bigger on the right
            for (int j = i + 1; j < n; j++)        // look to the right
                if (a[j] > a[i]) { ans[i] = a[j]; break; } // first bigger one wins
        }
        return ans;                                // O(n²) in the worst case (a falling list)
    }

    // Monotonic stack: indexes still "waiting" for a bigger number, values falling from bottom to top
    static int[] fast(int[] a) {  // O(n) stack version
        int n = a.length;                          // how many numbers
        int[] ans = new int[n];                    // answer per position
        Arrays.fill(ans, -1);                      // default: nobody bigger
        Deque<Integer> st = new ArrayDeque<>();    // stack of waiting INDEXES
        for (int i = 0; i < n; i++) {              // read left to right once
            while (!st.isEmpty() && a[st.peek()] < a[i]) { // a[i] is bigger than the waiting top...
                ans[st.pop()] = a[i];              // ...so a[i] is its answer; it stops waiting
            }
            st.push(i);                            // now i waits for its own bigger number
        }
        return ans;                                // whatever is still on the stack keeps -1
    }

    public static void main(String[] args) {  // the program starts here
        int[] a = {2, 7, 3, 5, 4, 6, 8};           // example from Section 4
        System.out.println(Arrays.toString(slow(a))); // [7, 8, 5, 6, 6, 8, -1]
        System.out.println(Arrays.toString(fast(a))); // same answer
        int n = 100_000;                           // timing test: a falling list is the worst case for slow()
        int[] down = new int[n];                   // n, n-1, ..., 1
        for (int i = 0; i < n; i++) down[i] = n - i; // fill it
        long t0 = System.nanoTime(); slow(down); long t1 = System.nanoTime(); // time the brute force
        fast(down); long t2 = System.nanoTime();   // time the stack version
        System.out.println("slow ms: " + (t1 - t0) / 1_000_000 + ", fast ms: " + (t2 - t1) / 1_000_000);  // nanoseconds → milliseconds
    }
}
```
**Output (measured on the box, JDK 21):**
```
[7, 8, 5, 6, 6, 8, -1]
[7, 8, 5, 6, 6, 8, -1]
slow ms: 766, fast ms: 13
```
On 100,000 falling numbers, the stack version is about **60 times faster**, and the gap grows with n (10⁶ numbers would take the slow version over a minute).

**Trace on `{2, 7, 3, 5, 4, 6, 8}`** (the stack holds indexes; values shown in brackets):

| i | a[i] | Pops (and their answer = a[i]) | Stack after (bottom → top) |
|---|------|--------------------------------|----------------------------|
| 0 | 2 | none | [2] |
| 1 | 7 | 2 → 7 | [7] |
| 2 | 3 | none | [7, 3] |
| 3 | 5 | 3 → 5 | [7, 5] |
| 4 | 4 | none | [7, 5, 4] |
| 5 | 6 | 4 → 6, 5 → 6 | [7, 6] |
| 6 | 8 | 6 → 8, 7 → 8 | [8] |
| end | | 8 stays: answer −1 | |

- **Time:** O(n). The `while` loop looks scary inside a `for`, but each index is pushed once and popped at most once, so all the pops together cost at most n. **Space:** O(n) for the stack.
- **Store indexes, not values.** With the index you can still read the value (`a[i]`), and you can also compute distances (`i − index`, "how many days until a warmer day") and fill the answer at the right position.

### The four variants: change one sign or one direction
| You want | Loop direction | Pop while the top is… | Stack values (bottom → top) |
|---|---|---|---|
| Next **greater** on the right | left → right | **smaller** than a[i] | falling |
| Next **smaller** on the right | left → right | **bigger** than a[i] | rising |
| Previous greater on the left | left → right, answer = top **after** popping | ≤ a[i] | falling |
| Previous smaller on the left | left → right, answer = top after popping | ≥ a[i] | rising |

**Strict or not (`<` vs `<=`)?** With equal values it decides whether "next greater" means strictly greater. Read the problem: for "next **warmer** day" a day with the **same** temperature doesn't count, so pop only on `<`.

**Circular arrays (LeetCode 503):** loop i from 0 to 2n − 1 and use `i % n`. The second lap lets the last elements find answers at the start. Only push during the first lap.

### Two classic one-liners on top of it
- **Daily temperatures (LeetCode 739):** answer = `i − popped index` instead of the value.
- **Stock span (LeetCode 901):** span = today − index of the previous **greater** price (or today + 1 if none).

## 5. Largest rectangle in a histogram
> **In one line:** for each bar, the stack finds the nearest shorter bar on each side, and the width is between them.
>
> **Picture:** measuring how far each building's roof line extends before a lower building interrupts it.

**The question:** bars of width 1 with heights h. What's the biggest rectangle that fits under them?

**The idea:** in the best rectangle, some bar is the **shortest**. If we fix that bar, the rectangle stretches left until the first **smaller** bar and right until the first **smaller** bar. So we need, for every bar, the previous smaller and the next smaller: one monotonic **increasing** stack gives both. When bar i makes us pop bar j, i is j's "next smaller", and the element under j on the stack is j's "previous smaller".

```java
public class Histogram {  // the whole program: Histogram
    // Largest rectangle: for each bar, how far can it stretch left and right while staying the shortest?
    static long largest(int[] h) {  // helper largest(int[] h)
        int n = h.length;                          // number of bars
        int[] st = new int[n + 1];                 // int[] used as a stack of indexes (heights rising bottom → top)
        int top = 0;                               // stack size
        long best = 0;                             // best area so far (long: 10⁵ × 10⁹ overflows int)
        for (int i = 0; i <= n; i++) {             // one extra step at i = n with height 0 to flush the stack
            int cur = (i == n) ? 0 : h[i];         // height of the current bar (0 = the imaginary end bar)
            while (top > 0 && h[st[top - 1]] >= cur) { // the top bar can't stretch past i
                int height = h[st[--top]];         // pop it: this bar is the shortest of its rectangle
                int left = (top == 0) ? -1 : st[top - 1]; // first smaller bar on its left (or the wall)
                long width = i - left - 1;         // bars strictly between left and i
                best = Math.max(best, height * width); // area of that rectangle
            }
            st[top++] = i;                         // push i: it waits for a smaller bar on the right
        }
        return best;                               // O(n): every index is pushed once and popped once
    }

    static long brute(int[] h) {                   // check: try every pair (l, r), O(n²)
        long best = 0;                             // best area
        for (int l = 0; l < h.length; l++) {       // left edge
            int min = Integer.MAX_VALUE;           // shortest bar in [l, r]
            for (int r = l; r < h.length; r++) {   // right edge
                min = Math.min(min, h[r]);         // the rectangle is as tall as the shortest bar
                best = Math.max(best, (long) min * (r - l + 1)); // its area
            }
        }
        return best;                               // the answer
    }

    public static void main(String[] args) {  // the program starts here
        int[] h = {2, 1, 5, 6, 2, 3};              // LeetCode 84 example
        System.out.println(largest(h) + " " + brute(h)); // 10 10 (bars 5 and 6, height 5, width 2)
        java.util.Random rnd = new java.util.Random(1); // random cross-check
        for (int t = 0; t < 1000; t++) {           // 1000 random histograms
            int[] r = new int[1 + rnd.nextInt(12)]; // up to 12 bars
            for (int i = 0; i < r.length; i++) r[i] = rnd.nextInt(6); // heights 0..5
            if (largest(r) != brute(r)) System.out.println("MISMATCH"); // never printed
        }
        System.out.println("1000 random histograms agree"); // done
    }
}
```
**Output:**
```
10 10
1000 random histograms agree
```
- **Time:** O(n). **Space:** O(n).
- **The sentinel:** at i = n we pretend there is a bar of height 0. It's smaller than everything, so it pops every bar left on the stack and their rectangles get measured. Without it you'd need a second clean-up loop (a classic bug: forgetting it gives 0 for a rising histogram like 1, 2, 3).
- **Equal heights:** popping on `>=` is fine. The first of two equal bars gets a too-short width, but the second one measures the full rectangle.
- **Maximal rectangle of 1s in a grid (LeetCode 85):** for each row, build heights (`h[c] = grid[r][c] == 1 ? h[c] + 1 : 0`) and run `largest` on that row. O(rows × cols).

**Dry run: heights `[2, 1, 5, 6, 2, 3]` plus a sentinel 0 at i = 6** (the stack holds indexes of increasing heights)

| i | h[i] | Popped bar (height) | left = new top (or −1) | width = i − left − 1 | Area | Best | Stack after |
|---|---|---|---|---|---|---|---|
| 0 | 2 | | | | | 0 | [0] |
| 1 | 1 | 0 (2) | −1 | 1 | 2 | 2 | [1] |
| 2 | 5 | | | | | 2 | [1, 2] |
| 3 | 6 | | | | | 2 | [1, 2, 3] |
| 4 | 2 | 3 (6) | 2 | 1 | 6 | 6 | |
| | | 2 (5) | 1 | 2 | **10** | 10 | [1, 4] |
| 5 | 3 | | | | | 10 | [1, 4, 5] |
| 6 | 0 | 5 (3) | 4 | 1 | 3 | 10 | |
| | | 4 (2) | 1 | 4 | 8 | 10 | |
| | | 1 (1) | −1 | 6 | 6 | **10** | [] |

## 6. Sliding window maximum with a monotonic deque
> **In one line:** a deque of indexes with decreasing values: expire the front, pop smaller values from the back, and read the front.
>
> **Picture:** a talent show queue where the best performer stays at the front until their time slot ends.

**The question:** for every window of k consecutive numbers, what's the maximum? Rescanning each window is O(n·k). A heap is O(n log n). A monotonic deque is O(n).

**The idea:** keep indexes in a deque with values **falling** from front to back.
- When a new number arrives, everything smaller at the back is useless forever: it's older **and** smaller, so it can never be a window's maximum again. Pop it from the back.
- If the front index has slid out of the window, pop it from the front.
- The front is the maximum of the current window.

```java
import java.util.ArrayDeque;                       // double-ended queue
import java.util.Arrays;                           // printing
import java.util.Deque;                            // interface

public class SlidingMax {  // the whole program: SlidingMax
    static int[] maxOfWindows(int[] a, int k) {  // the max of every window of k numbers
        int n = a.length;                          // numbers
        int[] out = new int[n - k + 1];            // one maximum per window
        Deque<Integer> dq = new ArrayDeque<>();    // INDEXES, their values falling from front to back
        for (int i = 0; i < n; i++) {              // slide the right edge
            if (!dq.isEmpty() && dq.peekFirst() <= i - k) dq.pollFirst(); // front fell out of the window
            while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); // smaller ones can never be a max again
            dq.offerLast(i);                       // i joins at the back
            if (i >= k - 1) out[i - k + 1] = a[dq.peekFirst()]; // front = biggest in the window
        }
        return out;                                // O(n): each index enters and leaves once
    }

    public static void main(String[] args) {  // the program starts here
        int[] a = {1, 3, -1, -3, 5, 3, 6, 7};      // LeetCode 239 example
        System.out.println(Arrays.toString(maxOfWindows(a, 3))); // [3, 3, 5, 5, 6, 7]
    }
}
```
**Output:**
```
[3, 3, 5, 5, 6, 7]
```
- **Time:** O(n), each index enters and leaves the deque once. **Space:** O(k), the deque never holds more than k indexes.
- **Window minimum:** flip the comparison (pop from the back while `a[back] >= a[i]`).
- **Why indexes again:** you need them to know when the front has left the window.
- **Heap alternative:** a max-heap of `{value, index}` with lazy deletion (Day 24) is O(n log n). Fine in an interview if you mention the deque is better.

## 7. Classic uses at a glance
> **In one line:** next greater or smaller, stock span, daily temperatures, trapping rain water, and the window min/max.
>
> **Picture:** one tool, many jobs.

| Problem | Stack/deque | What a pop means |
|---|---|---|
| Next greater element, daily temperatures, stock span | decreasing stack | the popped item found its next greater |
| Largest rectangle, maximal rectangle | increasing stack | the popped bar's rectangle is now fully known |
| Trapping rain water (stack version) | decreasing stack | the popped bar is a valley floor; fill water above it |
| Sum of subarray minimums (LeetCode 907) | increasing stack | the popped item is the minimum of (left span × right span) subarrays |
| Remove k digits for the smallest number (LeetCode 402) | increasing stack | a bigger earlier digit is removed while k > 0 |
| Sliding window max/min, shortest subarray with sum ≥ K (LeetCode 862) | monotonic deque | the back is dominated; the front expired |
| Asteroid collision (LeetCode 735) | plain stack with pop-while | a smaller asteroid explodes |

## 8. How it works inside: `ArrayDeque`, `Stack`, and an `int[]` stack
> **In one line:** `ArrayDeque`, the legacy `Stack`, and a hand-rolled `int[]` stack, measured.
>
> **Picture:** three toolboxes compared.

**`ArrayDeque`** is a **circular array**: an array plus a `head` index. `push`/`addFirst` steps `head` back one slot (wrapping to the end of the array), `addLast` writes after the last element (wrapping to the start). Nothing ever shifts, so all of `push`, `pop`, `peek`, `offerLast`, `pollFirst`, `pollLast`, `peekFirst` and `peekLast` are O(1). When the array is full, it grows (doubling while small, then by 50%) and copies the elements in order: O(n) for that one call, amortized O(1) per add (the same argument as `ArrayList`, Day 8). It rejects `null` (it uses `null` to mean "empty slot").

**Stack methods on a Deque:** `push(x)` = `addFirst(x)`, `pop()` = `removeFirst()` (throws `NoSuchElementException` when empty), `peek()` = `peekFirst()` (returns `null` when empty). So the "top" of the stack is the **front** of the deque. Iterating an `ArrayDeque` used as a stack goes **top to bottom**.

**`java.util.Stack`** is an old class (Java 1.0) that extends `Vector`. Every method is `synchronized` (a lock taken on every push and pop, even with one thread), and because it's a `Vector`, you can call `get(i)` or `add(0, x)` on it, which breaks the "stack only" idea. Iterating it goes **bottom to top**, the opposite of `ArrayDeque`. The Java docs themselves recommend `Deque<Integer> st = new ArrayDeque<>();`.

**Boxing:** `ArrayDeque<Integer>` stores `Integer` objects. Values from −128 to 127 come from a cache; any other `push(i)` creates a new 16-byte object, and every `pop` unboxes it. For 10⁶+ items, a plain `int[] st` with a `top` counter is much faster (measured below).

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
public class Day38Inside {  // the whole program: Day38Inside
    // A tiny int deque that works like ArrayDeque: a circular array that doubles when full
    static class MyIntDeque {  // ints only, so no boxing
        int[] buf = new int[4];                    // storage (ArrayDeque starts at 16 + 1)
        int head = 0, size = 0;                    // index of the first element, how many are stored

        void addLast(int x) {                      // = offerLast / add
            if (size == buf.length) grow();        // full: double the array
            buf[(head + size) % buf.length] = x;   // the slot after the last one, wrapping around
            size++;                                // one more
        }
        void addFirst(int x) {                     // = push / offerFirst
            if (size == buf.length) grow();        // full: double
            head = (head - 1 + buf.length) % buf.length; // step head back one slot, wrapping
            buf[head] = x;                         // put x there
            size++;                                // one more
        }
        int pollFirst() {                          // = pop / poll
            int x = buf[head];                     // the first element
            head = (head + 1) % buf.length;        // move head forward
            size--;                                // one fewer
            return x;                              // O(1)
        }
        int pollLast() {                           // = pollLast
            size--;                                // one fewer
            return buf[(head + size) % buf.length]; // the old last slot
        }
        int peekFirst() { return buf[head]; }      // = peek / peekFirst
        int peekLast() { return buf[(head + size - 1) % buf.length]; } // = peekLast
        boolean isEmpty() { return size == 0; }    // = isEmpty
        void grow() {                              // copy into an array twice as big, unwrapping the circle
            int[] nb = new int[buf.length * 2];    // new storage
            for (int i = 0; i < size; i++) nb[i] = buf[(head + i) % buf.length]; // in queue order
            buf = nb; head = 0;                    // first element now at 0
        }
    }

    public static void main(String[] args) {  // the program starts here
        MyIntDeque d = new MyIntDeque();           // empty
        for (int i = 1; i <= 5; i++) d.addLast(i); // 1 2 3 4 5 (forces one grow from 4 to 8)
        d.addFirst(0);                             // 0 1 2 3 4 5
        System.out.println(d.pollFirst() + " " + d.pollLast() + " " + d.peekFirst() + " " + d.peekLast()); // 0 5 1 4

        // Why int[] beats ArrayDeque<Integer> on big inputs: no boxing into Integer objects
        int n = 10_000_000;                        // ten million pushes and pops
        long t0 = System.nanoTime();               // start timer
        java.util.ArrayDeque<Integer> boxed = new java.util.ArrayDeque<>(); // the usual stack
        for (int i = 0; i < n; i++) boxed.push(i); // each push boxes i into an Integer (values > 127 are new objects)
        long s1 = 0; while (!boxed.isEmpty()) s1 += boxed.pop(); // pop and unbox
        long t1 = System.nanoTime();               // middle
        int[] st = new int[n]; int top = 0;        // the same stack as a plain array
        for (int i = 0; i < n; i++) st[top++] = i; // push
        long s2 = 0; while (top > 0) s2 += st[--top]; // pop
        long t2 = System.nanoTime();               // end
        System.out.println((s1 == s2) + " boxed ms: " + (t1 - t0) / 1_000_000 + ", int[] ms: " + (t2 - t1) / 1_000_000);  // same sums, very different times
    }
}
```
**Output (measured on the box):**
```
0 5 1 4
true boxed ms: 376, int[] ms: 47
```

| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `ArrayDeque.addLast` / `offerLast` | `addLast` | amortized O(1) (O(n) on a grow) | O(n) total |
| `ArrayDeque.push` / `addFirst` | `addFirst` | amortized O(1) | O(n) total |
| `pop` / `pollFirst`, `pollLast` | `pollFirst`, `pollLast` | O(1) | O(1) |
| `peek` / `peekFirst`, `peekLast` | `peekFirst`, `peekLast` | O(1) | O(1) |
| `isEmpty`, `size` | `isEmpty`, `size` field | O(1) | O(1) |
| `Stack.push` / `pop` | (synchronized `Vector` add/remove at the end) | O(1) + a lock | O(n) total |
| `int[] st; st[top++] = x; st[--top]` | plain array stack | O(1), no objects | O(n) up front |

## 9. Which tool should I use?
> **In one line:** next greater/smaller → stack; window min/max → deque; spans and areas → stack with widths.
>
> **Picture:** pick the tool from the question's signal words.

- "**Next / previous** greater or smaller", "how many days until", "how far can this stretch": **monotonic stack**.
- "Biggest rectangle", "sum over all subarrays of their min/max": monotonic stack giving **both** sides for each element.
- "Max or min of **every window** of size k" or "of the last k seconds": **monotonic deque**.
- Window with changing size and you need the max: still a monotonic deque, popping from the front by index or time.
- Only the overall maximum, or the k-th largest: a heap or sorting (Day 24, Day 19), not these.

## 10. Complexity summary
> **In one line:** how much time and memory each monotonic stacks and deques operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Task | Time | Space |
|------|------|-------|
| Next greater / smaller (all positions) | O(n) | O(n) |
| Circular next greater | O(n) (2 laps) | O(n) |
| Largest rectangle in a histogram | O(n) | O(n) |
| Maximal rectangle in an r × c grid | O(r·c) | O(c) |
| Sliding window max/min | O(n) | O(k) |
| Sum of subarray minimums | O(n) | O(n) |
| Same tasks by brute force | O(n²) or O(n·k) | O(1) |

## 11. Common mistakes
> **In one line:** the bugs people really make with monotonic stacks and deques, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Storing values instead of indexes**, then being unable to compute distances or tell when the deque front has left the window.
2. **Wrong comparison direction:** a decreasing stack finds next **greater**. Mixing them up gives next smaller.
3. **`<` vs `<=` with duplicates:** "strictly greater" pops only on `<`. In "sum of subarray minimums", using strict on both sides counts subarrays with equal minimums twice: use `<` on one side and `<=` on the other.
4. **Forgetting the sentinel (or the clean-up loop)** in the histogram: bars left on the stack never get measured.
5. **Width off by one:** width = `i − left − 1`, where left is the index **under** the popped bar (or −1).
6. **`int` overflow:** height 10⁹ × width 10⁵ needs `long`.
7. **Checking the window before popping the front:** expire the front **first**, then read the maximum.
8. **Using `Stack`** (slow, synchronized, iterates the other way) or calling `pop()` on an empty `ArrayDeque` (`NoSuchElementException`); check `isEmpty()` in the `while` condition **first** (`!st.isEmpty() && ...`).
9. **Pushing during the second lap** of a circular problem: the stack grows (up to 2n), every answer is found twice, and if the stack holds raw indexes i ≥ n, `ans[i]` throws `ArrayIndexOutOfBoundsException` (13b, trace 7).

### Every-corner checklist (run through it before you say "done")
- **Empty array:** the largest rectangle is 0, and window max of an empty array is an empty result. A single bar's answer is its own height.
- **All equal values:** with strict pops, equal values stay on the stack; with non-strict pops, they pop each other. Both give the right rectangle area, but counting problems need one strict side and one non-strict side to avoid double counting.
- **Strictly increasing or decreasing input:** the worst case for the stack size (n), but still O(n) total pops.
- **Zeros** in a histogram split it, and the sentinel 0 at the end flushes the stack.
- **Negative values** in "next greater" are fine. In "sum of subarray minimums", use `long` and the modulus.
- **Circular arrays:** loop to 2n − 1 with `i % n`, but push only in the first lap.
- **k = 1 or k = n** in window maximum: k = 1 returns the array itself, and k = n returns one value, the overall maximum.

### More corners (checked in the runnable sections below)
- **Duplicates in next greater:** pop only on `<`, or equal values answer each other (13b, trace 2).
- **Previous smaller:** read the top after popping, never before (13b, trace 3).
- **Sentinel and width:** height 0 at i = n, width `i − left − 1` (13b, traces 4 and 5).
- **Expire before reading:** otherwise an old maximum is reported for a window it left (13b, trace 6).
- **Circular second lap:** answer only; never push (13b, trace 7).
- **Ties in counting problems:** strictly smaller on one side, smaller-or-equal on the other (13b, trace 8).
- **Empty `ArrayDeque`:** `pop()` throws, `peek()` returns `null` (13c).

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about monotonic stacks and deques, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why is a monotonic stack O(n) when it has a while loop inside a for loop?** Each index is pushed once and popped at most once, so the total number of pops over the whole run is at most n. The while loop's cost is shared (amortized) across all iterations.
2. **Decreasing or increasing stack for next greater element?** Decreasing (values fall from bottom to top). A new bigger value pops all smaller ones, and it's their answer.
3. **How do you get the previous smaller element in the same pass?** After popping everything ≥ a[i], the new top (if any) is the previous smaller element of i.
4. **How does the largest-rectangle algorithm find both boundaries?** When bar j is popped by bar i, i is the first smaller bar on j's right, and the bar now on top of the stack is the first smaller on its left. Width = i − left − 1.
5. **Why is the sliding-window-maximum deque O(n) and not O(n·k)?** Each index is added once and removed once (from the back when dominated, or from the front when expired).
6. **Why not use a heap for the sliding window maximum?** It works with lazy deletion but costs O(n log n) and O(n) space. The deque is O(n) and O(k).
7. **Why `ArrayDeque` instead of `Stack`?** `Stack` extends `Vector`: synchronized on every call, allows index access, and iterates bottom to top. `ArrayDeque` is a faster, unsynchronized circular array. The Java docs recommend it.
8. **How would you solve "next greater element" on a circular array?** Two laps, i from 0 to 2n−1, using `a[i % n]`; push only in the first lap.
9. **What changes for "maximal rectangle of 1s in a matrix"?** Turn each row into a histogram of consecutive 1s above it, then run largest rectangle per row: O(rows × cols).

10. **Show what goes wrong with `<=` in next greater.** For `2 2 3` the first 2 gets 2 as its "bigger" value instead of 3 (13b, trace 2).
11. **For previous smaller, when do you read the answer?** After popping: the top that survives is the closest smaller value. Reading before gives the plain previous value (13b, trace 3).
12. **What does the sentinel bar do, and what happens without it?** A bar of height 0 at i = n pops everything left. Without it, a rising histogram gives 0 (13b, trace 4).
13. **In sliding window max, why expire the front before reading?** The front may belong to the window that just ended; for `5 1 1` with k = 2 you would report 5 for `1 1` (13b, trace 6).
14. **Sum of subarray minimums with ties: which side is strict?** One side "strictly smaller", the other "smaller or equal". Same rule on both sides counts tied runs twice or never (13b, trace 8).
15. **Why is the heap version of window max slower, and when is it still fine?** Every add and poll is O(log n), and expired items stay until they reach the top, so O(n log n) time and O(n) space. Fine for small n or when the window is defined by something other than position (13c).

## 13. Scenario-based questions
> **In one line:** real work situations where monotonic stacks and deques decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"The ops dashboard shows the max CPU of the last 60 seconds and recomputes it by scanning all 60 samples every second for 50,000 servers. It's eating a whole core."**
   That's O(k) per update per server. Keep a monotonic deque per server: each new sample pops smaller samples from the back, expired samples leave the front, and the front is the max. That's amortized O(1) per update, and the deque holds at most 60 entries (usually far fewer).
2. **"For each trading day, the analysts want the number of days since the price was last higher (the stock span) for 20 years of tick-level data."**
   Previous-greater with a decreasing stack: span = i − (index under i after popping). O(n) for the whole history instead of O(n²); with 10⁸ ticks, use an `int[]` stack to avoid creating 10⁸ `Integer` objects.
3. **"A warehouse layout tool must find the largest empty rectangular floor area on a grid map where some cells are blocked."**
   Maximal rectangle: for each row build a histogram of free cells stacked above, then run the largest-rectangle stack on that row. O(rows × cols), fine for a 2,000 × 2,000 map (4 × 10⁶ cells).
4. **"Our SRE tool reports 'next time latency exceeded today's p99' for each day, and someone wrote nested loops. It times out on a year of per-minute data (525,600 points)."**
   The nested loops are O(n²) ≈ 2.8 × 10¹¹ steps on a steadily falling stretch. Replace with a next-greater monotonic stack: one pass, about 10⁶ operations.
5. **"A code review shows `Stack<Integer>` used in a hot path that processes millions of events per second."**
   Switch to `ArrayDeque<Integer>` (no lock on every call), or to an `int[]` stack with a top counter if values are ints (no boxing; measured about 8 times faster for 10⁷ pushes and pops). Also check any code that iterates the stack: `ArrayDeque` iterates top to bottom, `Stack` bottom to top.
6. **"A rate limiter must reject a request if the minimum gap between any two requests in the last 10 seconds falls below a threshold."**
   Keep timestamps in a deque (expire from the front by time) and a monotonic deque of gaps for the window minimum. Each event costs amortized O(1). The trick generalises: any "min/max over a time window" is a monotonic deque that expires by time instead of by count.
7. **"The billing team computes, for every customer, the sum over all contiguous billing periods of the cheapest month in that period. It takes hours."**
   That's "sum of subarray minimums". For each month, count how many periods it is the minimum of: (distance to previous smaller) × (distance to next smaller or equal), both from monotonic stacks. One O(n) pass per customer; take care with ties (`<` on one side, `<=` on the other) and use `long` (or the required modulus).
8. **"A UI shows each bar of a chart with a label 'higher than the previous N bars'. With 10⁵ bars and live updates at the end only, it lags."**
   Only new bars are appended, so keep the decreasing stack alive between updates: each new bar pops what it dominates, and its label is i − (new top). Amortized O(1) per new bar.

9. **"Our next-price-rise report says the price rose on days when it stayed exactly the same."**
   The stack pops on `<=`, so equal prices answer each other (13b, trace 2). Pop only on strictly smaller.
10. **"The largest-free-area tool says 0 for a corridor that gets wider towards the end."**
    The heights rise to the end, and the code has no sentinel or clean-up loop (13b, trace 4). Add a height-0 bar at i = n.
11. **"The 5-minute max CPU graph sometimes shows a spike that ended 5 minutes ago."**
    The front of the deque was read before it was expired (13b, trace 6). Expire first, then read.
12. **"The billing sum of cheapest months is too high whenever two months have the same price."**
    Both sides used "strictly smaller" boundaries, so runs with tied minimums count twice (13b, trace 8). Make one side "smaller or equal".

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print the stack and the deque step by step, with their traps.
>
> **Picture:** a slow-motion replay of the waiting line.

Eight small runs that print the stack and the deque step by step, and show the section 11 mistakes going wrong on purpose.

```java
import java.util.*;                                            // arrays, lists, random

public class Day38Trace {                                      // eight small runs that show monotonic stacks and deques at work
    static int[] nge(int[] a, boolean popOnEqual) {            // next greater; popOnEqual = the wrong "<=" rule
        int n = a.length; int[] ans = new int[n]; Arrays.fill(ans, -1); int[] st = new int[n]; int top = 0; // answer and stack
        for (int i = 0; i < n; i++) { while (top > 0 && (popOnEqual ? a[st[top - 1]] <= a[i] : a[st[top - 1]] < a[i])) ans[st[--top]] = a[i]; st[top++] = i; } // pop-while, push
        return ans;                                            // answers
    }
    static long hist(int[] h, boolean sentinel, boolean offByOne) { // largest rectangle with optional mistakes
        int n = h.length; int[] st = new int[n + 1]; int top = 0; long best = 0; // stack and best
        for (int i = 0; i <= n; i++) {                         // one extra step only if sentinel
            if (i == n && !sentinel) break;                    // the mistake: no flush at the end
            int cur = i == n ? 0 : h[i];                       // current height
            while (top > 0 && h[st[top - 1]] >= cur) { int height = h[st[--top]]; int left = top == 0 ? -1 : st[top - 1]; long w = offByOne ? i - left : i - left - 1; best = Math.max(best, height * w); } // pop and measure
            st[top++] = i;                                     // push
        }
        return best;                                           // area
    }
    static long brute(int[] h) { long b = 0; for (int l = 0; l < h.length; l++) { int m = Integer.MAX_VALUE; for (int r = l; r < h.length; r++) { m = Math.min(m, h[r]); b = Math.max(b, (long) m * (r - l + 1)); } } return b; } // every (l, r)
    static int[] windowMax(int[] a, int k, boolean readBeforeExpire) { // sliding max; readBeforeExpire = the mistake of reading the front before expiring it
        int n = a.length; int[] out = new int[n - k + 1]; Deque<Integer> dq = new ArrayDeque<>(); // result and deque
        for (int i = 0; i < n; i++) {                          // slide
            if (!readBeforeExpire && !dq.isEmpty() && dq.peekFirst() <= i - k) dq.pollFirst(); // right: expire first
            while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); // drop dominated
            dq.offerLast(i);                                   // join
            if (i >= k - 1) out[i - k + 1] = a[dq.peekFirst()]; // read the front
            if (readBeforeExpire && dq.peekFirst() <= i - k) dq.pollFirst(); // wrong: expire only after reading
        }
        return out;                                            // maxima
    }
    static long subMin(int[] a, boolean leftStrict, boolean rightStrict) { // sum of subarray minimums; strict = the boundary is the first STRICTLY smaller value
        int n = a.length; long s = 0;                          // total
        for (int i = 0; i < n; i++) {                          // each value as the minimum
            int l = i; while (l > 0 && (leftStrict ? a[l - 1] >= a[i] : a[l - 1] > a[i])) l--; // stretch left up to the boundary
            int r = i; while (r < n - 1 && (rightStrict ? a[r + 1] >= a[i] : a[r + 1] > a[i])) r++; // stretch right up to the boundary
            s += (long) a[i] * (i - l + 1) * (r - i + 1);      // a[i] is the minimum of this many runs
        }
        return s;                                              // total
    }

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: next greater on 2 7 3 5 4 6 8, with the stack after each step"); // header
        int[] a = {2, 7, 3, 5, 4, 6, 8}; int[] st = new int[a.length]; int top = 0, pops = 0; // stack and pop counter
        for (int i = 0; i < a.length; i++) { StringBuilder p = new StringBuilder(); while (top > 0 && a[st[top - 1]] < a[i]) { p.append(a[st[--top]]).append("->").append(a[i]).append(' '); pops++; } st[top++] = i; int[] vals = new int[top]; for (int j = 0; j < top; j++) vals[j] = a[st[j]]; System.out.println("  i = " + i + " (" + a[i] + "): pops " + (p.length() == 0 ? "none " : p) + "| stack " + Arrays.toString(vals)); } // one step
        System.out.println("  total pops " + pops + " for n = " + a.length + ": never more than n"); // amortized

        System.out.println("Trace 2: duplicates, 2 2 3, popping on < vs <="); // header
        int[] dup = {2, 2, 3}; System.out.println("  strict <: " + Arrays.toString(nge(dup, false)) + ", wrong <=: " + Arrays.toString(nge(dup, true))); // [3, 3, -1] vs [2, 3, -1]

        System.out.println("Trace 3: previous smaller on 4 5 2 10 8 8: read the top BEFORE or AFTER popping"); // header
        int[] p = {4, 5, 2, 10, 8, 8}; int[] after = new int[p.length], before = new int[p.length]; int[] s2 = new int[p.length]; int t2 = 0; // two answers
        for (int i = 0; i < p.length; i++) { before[i] = t2 == 0 ? -1 : p[s2[t2 - 1]]; while (t2 > 0 && p[s2[t2 - 1]] >= p[i]) t2--; after[i] = t2 == 0 ? -1 : p[s2[t2 - 1]]; s2[t2++] = i; } // both reads
        System.out.println("  after (right): " + Arrays.toString(after) + ", before (wrong): " + Arrays.toString(before)); // compare

        System.out.println("Trace 4: histogram 1 2 3 with and without the sentinel bar"); // header
        int[] rise = {1, 2, 3}; System.out.println("  with sentinel: " + hist(rise, true, false) + ", without: " + hist(rise, false, false)); // 4 vs 0

        System.out.println("Trace 5: width i - left (off by one) vs i - left - 1 on 1000 random histograms"); // header
        Random rnd = new Random(38); int wrongW = 0, okW = 0;  // counters
        for (int t = 0; t < 1000; t++) { int[] h = new int[1 + rnd.nextInt(10)]; for (int i = 0; i < h.length; i++) h[i] = rnd.nextInt(6); long b = brute(h); if (hist(h, true, false) == b) okW++; if (hist(h, true, true) != b) wrongW++; } // compare
        System.out.println("  right width agrees " + okW + "/1000, off-by-one width wrong " + wrongW + "/1000"); // counts

        System.out.println("Trace 6: sliding max of 1 3 -1 -3 5 3 6 7 (k = 3)"); // header
        int[] w = {1, 3, -1, -3, 5, 3, 6, 7}; System.out.println("  expire first, then read: " + Arrays.toString(windowMax(w, 3, false))); // right
        int[] f = {5, 1, 1}; System.out.println("  5 1 1 with k = 2: expire first " + Arrays.toString(windowMax(f, 2, false)) + ", read first " + Arrays.toString(windowMax(f, 2, true))); // [5, 1] vs [5, 5]
        int wrongR = 0; for (int t = 0; t < 1000; t++) { int[] x = new int[1 + rnd.nextInt(10)]; for (int i = 0; i < x.length; i++) x[i] = rnd.nextInt(9); int k = 1 + rnd.nextInt(x.length); if (!Arrays.equals(windowMax(x, k, true), windowMax(x, k, false))) wrongR++; } // the late expiry
        System.out.println("  reading before expiring was wrong in " + wrongR + "/1000 random arrays"); // count

        System.out.println("Trace 7: circular next greater: pushing in the second lap too"); // header
        int diff = 0, size1 = 0, size2 = 0;                    // differing answers, biggest stacks
        for (int t = 0; t < 1000; t++) { int n = 1 + rnd.nextInt(10); int[] c = new int[n]; for (int i = 0; i < n; i++) c[i] = rnd.nextInt(5); int[][] res = new int[2][]; // a ring
            for (int mode = 0; mode < 2; mode++) { int[] ans = new int[n]; Arrays.fill(ans, -1); int[] s = new int[2 * n]; int tp = 0; for (int i = 0; i < 2 * n; i++) { int x = c[i % n]; while (tp > 0 && c[s[tp - 1] % n] < x) ans[s[--tp] % n] = x; if (mode == 1 || i < n) s[tp++] = i; if (mode == 0) size1 = Math.max(size1, tp); else size2 = Math.max(size2, tp); } res[mode] = ans; } // lap-1-only and both laps
            if (!Arrays.equals(res[0], res[1])) diff++; }      // compare
        System.out.println("  answers differed in " + diff + "/1000 rings; biggest stack " + size1 + " (lap 1 only) vs " + size2 + " (both laps)"); // same answers, bigger stack
        int[] ring = {1, 2, 1}; int[] ans3 = new int[3]; int[] s3 = new int[6]; int t3 = 0; // raw indexes this time, pushed in both laps
        try { for (int i = 0; i < 6; i++) { int x = ring[i % 3]; while (t3 > 0 && ring[s3[t3 - 1] % 3] < x) ans3[s3[--t3]] = x; s3[t3++] = i; } System.out.println("  no crash"); } // ans3[i] with i up to 5
        catch (ArrayIndexOutOfBoundsException ex) { System.out.println("  writing ans[i] with a lap-2 index i crashes: " + ex.getMessage()); } // the real crash

        System.out.println("Trace 8: sum of subarray minimums of 2 2 (true answer 2 + 2 + 2 = 6)"); // header
        int[] e = {2, 2}; System.out.println("  strictly smaller on the left, smaller-or-equal on the right: " + subMin(e, true, false) + ", strictly smaller on both sides: " + subMin(e, true, true) + " (counted twice), smaller-or-equal on both: " + subMin(e, false, false) + " (never counted)"); // 6, 8, 4
    }
}
```
```text
Trace 1: next greater on 2 7 3 5 4 6 8, with the stack after each step
  i = 0 (2): pops none | stack [2]
  i = 1 (7): pops 2->7 | stack [7]
  i = 2 (3): pops none | stack [7, 3]
  i = 3 (5): pops 3->5 | stack [7, 5]
  i = 4 (4): pops none | stack [7, 5, 4]
  i = 5 (6): pops 4->6 5->6 | stack [7, 6]
  i = 6 (8): pops 6->8 7->8 | stack [8]
  total pops 6 for n = 7: never more than n
Trace 2: duplicates, 2 2 3, popping on < vs <=
  strict <: [3, 3, -1], wrong <=: [2, 3, -1]
Trace 3: previous smaller on 4 5 2 10 8 8: read the top BEFORE or AFTER popping
  after (right): [-1, 4, -1, 2, 2, 2], before (wrong): [-1, 4, 5, 2, 10, 8]
Trace 4: histogram 1 2 3 with and without the sentinel bar
  with sentinel: 4, without: 0
Trace 5: width i - left (off by one) vs i - left - 1 on 1000 random histograms
  right width agrees 1000/1000, off-by-one width wrong 977/1000
Trace 6: sliding max of 1 3 -1 -3 5 3 6 7 (k = 3)
  expire first, then read: [3, 3, 5, 5, 6, 7]
  5 1 1 with k = 2: expire first [5, 1], read first [5, 5]
  reading before expiring was wrong in 389/1000 random arrays
Trace 7: circular next greater: pushing in the second lap too
  answers differed in 0/1000 rings; biggest stack 9 (lap 1 only) vs 12 (both laps)
  writing ans[i] with a lap-2 index i crashes: Index 3 out of bounds for length 3
Trace 8: sum of subarray minimums of 2 2 (true answer 2 + 2 + 2 = 6)
  strictly smaller on the left, smaller-or-equal on the right: 6, strictly smaller on both sides: 8 (counted twice), smaller-or-equal on both: 4 (never counted)
```
**What to notice:**
- Trace 1: the stack values always fall from bottom to top, and the total number of pops (6) is never more than n (7). That is the whole O(n) argument.
- Trace 2: with `<=`, the first 2 is "answered" by the second 2, which is not bigger.
- Trace 3: the previous smaller value must be read **after** popping. Read before, and index 2 (price 2) wrongly gets 5.
- Trace 4: without the height-0 sentinel, a rising histogram never pops anything, so the answer stays 0 instead of 4.
- Trace 5: width `i − left` instead of `i − left − 1` was wrong on 977 of 1000 random histograms.
- Trace 6: on `5 1 1` with k = 2, reading the front before expiring it reports 5 for the window `1 1`. Random arrays: wrong 389/1000 times.
- Trace 7: pushing in the second lap gives the same answers here but a bigger stack; with raw indexes it crashes with `ArrayIndexOutOfBoundsException`.
- Trace 8: for `2 2` the three runs have minimums 2, 2, 2. "Strictly smaller" boundaries on both sides count the run `2 2` twice (8), "smaller or equal" on both never counts it (4), and the mixed rule gets 6.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other built-ins the solutions use, rebuilt as simple code and checked against the JDK.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 8 rebuilt `ArrayDeque` and compared it with `Stack` and an `int[]` stack. Here are the other built-ins the practice solutions use, plus the heap alternative to the deque, rewritten as simple code and checked against the JDK on 500 random cases each.

```java
import java.util.*;                                            // collections, random

public class Day38Builtins {                                   // other built-ins Day 38 uses, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(3838);                      // fixed seed
    static List<String> myTokens(String line) {                // StringTokenizer: split on spaces, tabs and newlines, skip empty pieces
        List<String> out = new ArrayList<>(); int i = 0, n = line.length(); // tokens and position
        while (i < n) { while (i < n && " \t\n\r\f".indexOf(line.charAt(i)) >= 0) i++; int j = i; while (j < n && " \t\n\r\f".indexOf(line.charAt(j)) < 0) j++; if (j > i) out.add(line.substring(i, j)); i = j; } // skip blanks, take a word
        return out;                                            // O(length)
    }
    static int myParseInt(String s) {                          // Integer.parseInt for plain decimal text (no overflow check here)
        int i = 0, sign = 1, v = 0;                            // position, sign, value
        if (s.charAt(0) == '-' || s.charAt(0) == '+') { sign = s.charAt(0) == '-' ? -1 : 1; i = 1; } // optional sign
        for (; i < s.length(); i++) v = v * 10 - (s.charAt(i) - '0'); // build it negative, like the JDK, so MIN_VALUE fits
        return sign == 1 ? -v : v;                             // O(digits)
    }
    static String myNewString(char[] a, int off, int len) {    // new String(char[], offset, count): copy that slice
        StringBuilder sb = new StringBuilder(len);             // room for len chars
        for (int i = off; i < off + len; i++) sb.append(a[i]); // copy
        return sb.toString();                                  // O(len)
    }
    static int myMax(List<Integer> l) {                        // Collections.max: one pass, keep the biggest
        int best = l.get(0); for (int x : l) if (x > best) best = x; return best; // O(n)
    }
    static int[] heapWindowMax(int[] a, int k) {               // the heap alternative: {value, index} max-heap with lazy deletion
        PriorityQueue<int[]> pq = new PriorityQueue<>((x, y) -> y[0] != x[0] ? Integer.compare(y[0], x[0]) : Integer.compare(y[1], x[1])); // biggest value first
        int[] out = new int[a.length - k + 1];                 // one max per window
        for (int i = 0; i < a.length; i++) { pq.add(new int[]{a[i], i}); while (pq.peek()[1] <= i - k) pq.poll(); if (i >= k - 1) out[i - k + 1] = pq.peek()[0]; } // add, drop expired tops, read
        return out;                                            // O(n log n)
    }
    static int[] dequeWindowMax(int[] a, int k) {              // the note's monotonic deque, for comparison
        int[] out = new int[a.length - k + 1]; Deque<Integer> dq = new ArrayDeque<>(); // result and deque
        for (int i = 0; i < a.length; i++) { if (!dq.isEmpty() && dq.peekFirst() <= i - k) dq.pollFirst(); while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); dq.offerLast(i); if (i >= k - 1) out[i - k + 1] = a[dq.peekFirst()]; } // one step
        return out;                                            // O(n)
    }

    public static void main(String[] args) {                   // 500 random cases per built-in
        int tok = 0, parse = 0, str = 0, max = 0, heap = 0, iter = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            StringBuilder line = new StringBuilder(); for (int i = 0, n = rnd.nextInt(8); i < n; i++) line.append(" \t".charAt(rnd.nextInt(2))).append(rnd.nextInt(1000)).append(rnd.nextBoolean() ? "  " : ""); // messy spacing
            StringTokenizer st = new StringTokenizer(line.toString()); List<String> jdk = new ArrayList<>(); while (st.hasMoreTokens()) jdk.add(st.nextToken()); if (jdk.equals(myTokens(line.toString()))) tok++; // StringTokenizer
            int v = switch (rnd.nextInt(4)) { case 0 -> Integer.MIN_VALUE; case 1 -> Integer.MAX_VALUE; default -> rnd.nextInt(); }; String sv = (rnd.nextBoolean() && v >= 0 ? "+" : "") + v; if (myParseInt(sv) == Integer.parseInt(sv)) parse++; // parseInt, edges included
            char[] digits = String.valueOf(Math.abs((long) rnd.nextInt())).toCharArray(); int off = rnd.nextInt(digits.length), len = rnd.nextInt(digits.length - off + 1); if (myNewString(digits, off, len).equals(new String(digits, off, len))) str++; // new String(char[], off, len)
            List<Integer> l = new ArrayList<>(); for (int i = 0, n = 1 + rnd.nextInt(9); i < n; i++) l.add(rnd.nextInt(21) - 10); if (myMax(l) == Collections.max(l)) max++; // Collections.max
            int[] a = new int[1 + rnd.nextInt(12)]; for (int i = 0; i < a.length; i++) a[i] = rnd.nextInt(9) - 4; int k = 1 + rnd.nextInt(a.length); if (Arrays.equals(heapWindowMax(a, k), dequeWindowMax(a, k))) heap++; // heap vs deque
            ArrayDeque<Integer> dq = new ArrayDeque<>(); Stack<Integer> sk = new Stack<>(); for (int i = 0, n = rnd.nextInt(6); i < n; i++) { int x = rnd.nextInt(9); dq.push(x); sk.push(x); } // same pushes
            List<Integer> fromDq = new ArrayList<>(dq), fromSk = new ArrayList<>(sk); Collections.reverse(fromSk); if (fromDq.equals(fromSk)) iter++; // ArrayDeque iterates top → bottom, Stack bottom → top
        }
        System.out.println("StringTokenizer: " + tok + "/" + T);  // results
        System.out.println("Integer.parseInt (with MIN and MAX): " + parse + "/" + T); // results
        System.out.println("new String(char[], off, len): " + str + "/" + T); // results
        System.out.println("Collections.max: " + max + "/" + T); // results
        System.out.println("PriorityQueue window max = deque window max: " + heap + "/" + T); // results
        System.out.println("ArrayDeque order = Stack order reversed: " + iter + "/" + T); // results
        ArrayDeque<Integer> d = new ArrayDeque<>(); d.push(1); d.push(2); d.push(3); Stack<Integer> s = new Stack<>(); s.push(1); s.push(2); s.push(3); // the same three pushes
        System.out.println("after push 1, 2, 3: ArrayDeque prints " + d + ", Stack prints " + s); // [3, 2, 1] vs [1, 2, 3]
        try { new ArrayDeque<Integer>().pop(); } catch (NoSuchElementException e) { System.out.println("pop() on an empty ArrayDeque throws NoSuchElementException; peek() returns " + new ArrayDeque<Integer>().peek()); } // empty behaviour
    }
}
```
```text
StringTokenizer: 500/500
Integer.parseInt (with MIN and MAX): 500/500
new String(char[], off, len): 500/500
Collections.max: 500/500
PriorityQueue window max = deque window max: 500/500
ArrayDeque order = Stack order reversed: 500/500
after push 1, 2, 3: ArrayDeque prints [3, 2, 1], Stack prints [1, 2, 3]
pop() on an empty ArrayDeque throws NoSuchElementException; peek() returns null
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `StringTokenizer.nextToken()` | skips blanks, then takes characters up to the next blank | O(token) | O(token) |
| `Integer.parseInt(s)` | builds the number digit by digit (as a negative, so `MIN_VALUE` fits) | O(digits) | O(1) |
| `new String(chars, off, len)` | copies that slice of the array | O(len) | O(len) |
| `Collections.max(list)` | one pass keeping the biggest | O(n) | O(1) |
| `PriorityQueue` window max (lazy deletion) | adds `{value, index}`, drops expired tops only when they reach the top | O(n log n) | O(n) |
| `ArrayDeque` vs `Stack` iteration | `ArrayDeque` lists top → bottom, `Stack` bottom → top | O(n) | O(n) |

**Worth remembering:** after `push(1)`, `push(2)`, `push(3)`, an `ArrayDeque` prints `[3, 2, 1]` and a `Stack` prints `[1, 2, 3]`. `pop()` on an empty `ArrayDeque` throws; `peek()` returns `null`.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that monotonic stacks and deques becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Next Greater Element I and II (496, 503), Daily Temperatures (739), Online Stock Span (901).
- Largest Rectangle in Histogram (84), Maximal Rectangle (85), Trapping Rain Water (42).
- Sliding Window Maximum (239), Shortest Subarray with Sum at Least K (862), Constrained Subsequence Sum (1425).
- Sum of Subarray Minimums (907), Remove K Digits (402), Asteroid Collision (735), 132 Pattern (456).

**Practice:** solve [day-38-practice-problems.md](day-38-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Pop-while pattern: `while (!st.isEmpty() && a[st.peek()] < a[i]) ans[st.pop()] = a[i]; st.push(i);`
- Decreasing stack → next/previous **greater**; increasing stack → next/previous **smaller**.
- Store **indexes**. Each index is pushed and popped once: O(n) total.
- Previous element = the top **after** popping. Next element = the item that **causes** the pop.
- Histogram: pop on `>=`, width = `i − left − 1`, area in `long`, sentinel height 0 at i = n.
- Sliding max: expire the front (`front <= i − k`), pop smaller from the back, push i, read the front.
- Use `ArrayDeque` (or an `int[]` stack), never `Stack`. `push`/`pop`/`peek` work on the **front**.

---

**Next:** [Day 39, intervals and sweep line](day-39-intervals-sweep-line.md): merging and inserting intervals, meeting rooms, events sorted by time, and difference arrays.
