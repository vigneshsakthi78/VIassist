# Day 15: Sliding Window (fixed size, variable size, monotonic deque)

## 1. Simple explanation
> **In one line:** keep a window `[left, right]` over the array and slide it, updating the answer in O(1) per step instead of recounting.
>
> **Picture:** a train window: as the train moves, one tree enters the view on the right and one leaves on the left; you don't re-look at the whole view.

A **sliding window** is a slice of an array or string, from index `left` to index `right`, that **slides** forward. Instead of recomputing the whole slice from scratch every time, you **add** the new element entering on the right and **remove** the old element leaving on the left. That turns O(n × k) or O(n²) work into O(n).

**Child-level picture:** you look at a long train through a window that shows 3 carriages at a time. When the train moves one step, one new carriage appears on the right and one disappears on the left. To count the passengers you can see, you don't recount all 3 carriages: you add the new carriage's passengers and subtract the ones that left.

It is a special case of **two pointers** (Day 14) where both pointers move **forward only** and the elements **between** them matter.

Two kinds:
1. **Fixed size k:** the window is always exactly k long (max sum of k days, averages, anagram of length k).
2. **Variable size:** grow `right` every step; **shrink** `left` while the window breaks a rule (longest substring without repeats, shortest subarray with sum ≥ S, at most K distinct).

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Window** | The current slice `a[left..right]` |
| **Window state** | A small summary of what's inside: a sum, a count array, a HashMap of frequencies |
| **Expand** | `right++`, adding `a[right]` to the state |
| **Shrink** | Removing `a[left]` from the state, then `left++` |
| **Valid window** | A window that obeys the rule (e.g. "no repeated characters") |
| **Monotonic** | Only goes one way. "Adding an element never makes the sum smaller" is what makes shrinking safe for positive numbers |
| **Monotonic deque** | A double-ended queue kept in decreasing (or increasing) order, used for window max/min |
| **Amortized O(1)** | One step can cost more, but the total over all n steps is O(n) |
| **Invariant** | A rule the window must always satisfy after the shrink step (example: "no repeated characters in the window") |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Contiguous** | Next to each other with no gaps | `[5, 1, 3]` inside `[2, 1, 5, 1, 3, 2]` |
| **Fixed-size window** | A window that always holds exactly k elements | the last 3 hours of errors |
| **Variable window** | A window that grows and shrinks to obey a rule | the longest stretch with no repeated letter |
| **Grow / expand** | Move `right` one step and add the new element to the summary | `sum += a[right]` |
| **Shrink** | Remove `a[left]` from the summary and move `left` one step | `sum -= a[left]; left++` |
| **Distinct** | Different from each other | `1 2 1` has 2 distinct values |
| **Deque** | A queue you can add to and remove from at both ends | `ArrayDeque` |
| **Expired** | An index that is no longer inside the current window | index 0 when the window is 3..5 |
| **Substring** | A contiguous piece of a string | `"bca"` in `"abcabc"` |
| **Permutation** | The same letters in any order | `"ab"` and `"ba"` |
| **At most K / exactly K** | "K or fewer" versus "precisely K" | exactly 2 = at most 2 − at most 1 |

## 3. Pattern 1: Fixed-size window
> **In one line:** for a window of exactly k, add the new element and subtract the one that just left.
>
> **Picture:** a 7-day rolling average of sales: add today, drop the day 7 days ago.

Max sum of any k consecutive values.
```java
public class FixedWindow {  // fixed-window demo
    static long maxSumK(int[] a, int k) {  // the largest sum of any k neighbours
        long window = 0;                          // sum of the current k elements
        for (int i = 0; i < k; i++) window += a[i]; // first window: a[0..k-1]
        long best = window;                       // best so far
        for (int right = k; right < a.length; right++) { // slide one step at a time
            window += a[right];                   // new element enters on the right
            window -= a[right - k];               // oldest element leaves on the left
            best = Math.max(best, window);        // keep the best
        }
        return best;  // the largest window sum
    }

    public static void main(String[] args) {  // program starts here
        int[] errorsPerHour = {2, 1, 5, 1, 3, 2};  // sample data
        System.out.println(maxSumK(errorsPerHour, 3)); // 5+1+3 = 9
    }
}
```
**Time:** O(n) instead of O(n × k). **Space:** O(1). (Day 13's prefix sums also answer this; the window needs no extra array.)

**Dry run: the maximum sum of k = 3 consecutive values in `[2, 1, 5, 1, 3, 2]`**

| right | Added | Removed (`a[right − 3]`) | Window | Sum | Best |
|---|---|---|---|---|---|
| 0 | 2 | | [2] | 2 | (window not full) |
| 1 | 1 | | [2, 1] | 3 | |
| 2 | 5 | | [2, 1, 5] | 8 | 8 |
| 3 | 1 | 2 | [1, 5, 1] | 7 | 8 |
| 4 | 3 | 1 | [5, 1, 3] | **9** | 9 |
| 5 | 2 | 5 | [1, 3, 2] | 6 | 9 |

## 4. Pattern 2: Variable window, the grow-and-shrink template
> **In one line:** grow `right` every step; shrink `left` while the window breaks the rule; record the answer.
>
> **Picture:** an accordion: stretch it out, and squeeze it back in when it gets too wide.

Almost every variable-window problem fits this skeleton:
```text
left = 0
for right in 0..n-1:
    add a[right] to the window state
    while the window is INVALID:
        remove a[left] from the state
        left++
    the window [left..right] is now valid: update the answer (e.g. its length)
```
Each index enters once (when `right` reaches it) and leaves at most once (when `left` passes it), so the total work is O(n), even with a `while` inside the `for`. That's the **amortized** argument interviewers ask for.

### Example: longest substring without repeating characters
```java
public class LongestUnique {  // longest-unique demo
    static int longest(String s) {  // length of the longest stretch with no repeated char
        int[] count = new int[128];               // how many times each ASCII char is in the window
        int left = 0, best = 0;                   // window start, best length
        for (int right = 0; right < s.length(); right++) { // grow on the right
            char c = s.charAt(right);             // incoming char
            count[c]++;                           // add it to the state
            while (count[c] > 1) {                // invalid: c appears twice
                count[s.charAt(left)]--;          // remove the leftmost char
                left++;                           // shrink
            }
            best = Math.max(best, right - left + 1); // window is valid: measure it
        }
        return best;  // the longest valid length
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(longest("abcabcbb"));  // 3 ("abc")
        System.out.println(longest("pwwkew"));    // 3 ("wke")
    }
}
```

### Example: shortest subarray with sum ≥ S (all values positive)
Here we want the **shortest**, so we measure **inside** the shrink loop, while the window is still good.
```java
public class ShortestAtLeast {  // shortest-window demo
    static int shortest(int[] a, long s) {  // length of the shortest run with sum >= s, or 0
        long sum = 0;                             // window sum
        int left = 0, best = Integer.MAX_VALUE;   // best = "not found yet"
        for (int right = 0; right < a.length; right++) {  // grow the window one element at a time
            sum += a[right];                      // grow
            while (sum >= s) {                    // good window: try to make it shorter
                best = Math.min(best, right - left + 1); // record its length
                sum -= a[left];                   // drop the left element
                left++;                           // shrink
            }
        }
        return best == Integer.MAX_VALUE ? 0 : best; // 0 means no window reaches s
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(shortest(new int[]{2, 3, 1, 2, 4, 3}, 7)); // 2 ([4, 3])
    }
}
```
**Why "positive" matters:** with only positive numbers, growing the window always raises the sum and shrinking always lowers it, so "shrink while too big" is safe. With **negative** numbers that breaks: dropping a negative element makes the sum *bigger*. For "subarray sum equals K" with negatives you need **prefix sums + HashMap** (Day 16).

**Dry run: the longest substring without repeats in `"abcabcbb"`**

| right | char | Repeat in the window? | left after shrinking | Window | Best |
|---|---|---|---|---|---|
| 0 | a | no | 0 | a | 1 |
| 1 | b | no | 0 | ab | 2 |
| 2 | c | no | 0 | abc | **3** |
| 3 | a | yes (a at 0) | 1 | bca | 3 |
| 4 | b | yes (b at 1) | 2 | cab | 3 |
| 5 | c | yes (c at 2) | 3 | abc | 3 |
| 6 | b | yes (b at 4) | 5 | cb | 3 |
| 7 | b | yes (b at 6) | 7 | b | 3 |

Each index enters once and leaves once, so the total is O(n), even with the inner `while`.

## 5. Pattern 3: Counting subarrays: "at most K", and "exactly K = atMost(K) − atMost(K−1)"
> **In one line:** count windows with at most K of something, and then exactly K = atMost(K) − atMost(K − 1).
>
> **Picture:** people at most 30 years old, minus people at most 29, gives the people who are exactly 30.

For a valid window `[left..right]`, every subarray that **ends at `right`** and starts anywhere from `left` to `right` is also valid. That's `right − left + 1` subarrays, added in one go.
```java
public class AtMostKDistinct {  // at-most-k demo
    // Number of subarrays with at most k distinct values (values 0..99 here).
    static long atMost(int[] a, int k) {  // how many subarrays have at most k different values
        if (k < 0) return 0;                      // "at most -1 distinct" is impossible
        int[] freq = new int[100];                // counts inside the window
        int distinct = 0, left = 0;               // distinct values in window, window start
        long total = 0;                           // answer (can be ~n²/2: long)
        for (int right = 0; right < a.length; right++) {  // grow the window one element at a time
            if (freq[a[right]]++ == 0) distinct++; // brand-new value in the window
            while (distinct > k) {                // too many: shrink
                if (--freq[a[left]] == 0) distinct--; // a value left the window completely
                left++;  // shrink from the left
            }
            total += right - left + 1;            // all valid subarrays ending at right
        }
        return total;  // all subarrays with at most k distinct values
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {1, 2, 1, 2, 3};                // sample
        System.out.println(atMost(a, 2) - atMost(a, 1)); // exactly 2 distinct: prints 7
    }
}
```
"Exactly K" is hard to slide directly (the window can be valid, then invalid, then valid again as you shrink), but "at most K" is monotonic, so subtract two "at most" counts.

## 6. Pattern 4: Sliding window maximum (monotonic deque)
> **In one line:** a deque of indexes whose values are decreasing; its front is always the window's maximum.
>
> **Picture:** a queue at a talent show where a taller newcomer sends every shorter person behind them home: the tallest is always at the front.

Max of every window of size k. A heap gives O(n log k). A **deque of indexes whose values are decreasing** gives O(n):
- Before adding index `i`, pop from the **back** every index whose value is ≤ `a[i]`. They can never be a maximum again, because `a[i]` is at least as big and stays in the window longer.
- Pop from the **front** if that index has left the window (`≤ i − k`).
- The front is the current maximum.
```java
import java.util.ArrayDeque;  // the deque of indexes
import java.util.Arrays;  // Arrays.toString for printing

public class WindowMax {  // window-maximum demo
    static int[] maxOfWindows(int[] a, int k) {  // the maximum of every window of size k
        int[] res = new int[a.length - k + 1];   // one answer per window
        ArrayDeque<Integer> dq = new ArrayDeque<>(); // indexes, values decreasing front → back
        for (int i = 0; i < a.length; i++) {  // each index enters once
            while (!dq.isEmpty() && dq.peekFirst() <= i - k) dq.pollFirst(); // front fell out of the window
            while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); // smaller ones are useless now
            dq.offerLast(i);                     // add the new index at the back
            if (i >= k - 1) res[i - k + 1] = a[dq.peekFirst()]; // window complete: front is its max
        }
        return res;  // one maximum per window
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(Arrays.toString(maxOfWindows(new int[]{1, 3, -1, -3, 5, 3, 6, 7}, 3)));  // windows of size 3; expected [3, 3, 5, 5, 6, 7]
        // prints: [3, 3, 5, 5, 6, 7]
    }
}
```
Every index is pushed once and popped at most once: O(n) total, O(k) space.

**Dry run: the window maximum of `[1, 3, -1, -3, 5, 3, 6, 7]` with k = 3** (the deque holds indexes; values are shown in brackets)

| i | a[i] | Front out of the window? | Pop from the back (smaller values) | Deque after | Output |
|---|---|---|---|---|---|
| 0 | 1 | | | 0(1) | |
| 1 | 3 | | 0(1) | 1(3) | |
| 2 | −1 | | | 1(3) 2(−1) | 3 |
| 3 | −3 | no (1 > 3 − 3) | | 1(3) 2(−1) 3(−3) | 3 |
| 4 | 5 | yes, pop 1 | 3(−3), 2(−1) | 4(5) | 5 |
| 5 | 3 | | | 4(5) 5(3) | 5 |
| 6 | 6 | | 5(3), 4(5) | 6(6) | 6 |
| 7 | 7 | | 6(6) | 7(7) | 7 |

The answer is `[3, 3, 5, 5, 6, 7]`.

## 7. How to spot a sliding-window problem
> **In one line:** signal words: contiguous, subarray or substring, longest, shortest, "of size k", at most K distinct.
>
> **Picture:** road signs that tell you which exit to take.

| Clue | Kind |
|---|---|
| "k consecutive", "every window of size k", "average of k" | fixed |
| "longest / shortest **contiguous** subarray or substring such that..." | variable |
| "at most K distinct / K zeros / K replacements" | variable, shrink while > K |
| "count subarrays with at most / exactly K..." | variable + `right − left + 1` counting |
| "anagram / permutation of p inside s" | fixed size = `p.length()`, compare counts |
| "max / min of every window" | monotonic deque |
| "subarray sum = K" **with negatives** | **not** a window → prefix sum + HashMap (Day 16) |
| "subsequence" (not contiguous) | not a window → usually DP or two pointers on strings |

## 8. Time and space complexity summary
> **In one line:** how much time and memory each sliding windows operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | Brute force | Sliding window |
|---|---|---|
| Max sum of k consecutive | O(n·k) | O(n), O(1) |
| Longest substring without repeats | O(n³) / O(n²) | O(n), O(alphabet) |
| Shortest subarray with sum ≥ S (positives) | O(n²) | O(n), O(1) |
| Count subarrays with ≤ K distinct | O(n²) | O(n), O(distinct) |
| Find all anagrams of p in s | O(n·m log m) | O(n + m), O(26) |
| Max of every window of size k | O(n·k) | O(n), O(k) deque |

## 9. Common mistakes
> **In one line:** the bugs people really make with sliding windows, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Using the shrink template when values can be **negative** (sum isn't monotonic).
- Window length off by one: it's `right − left + 1`.
- Fixed window: removing `a[right − k + 1]` instead of `a[right − k]` (the element that just left is `k` steps behind).
- Measuring the answer in the wrong place: **longest** → after the shrink loop; **shortest** → inside it.
- Forgetting to decrement counts when shrinking, so the state goes stale.
- Using `HashMap<Character,Integer>` where an `int[26]` or `int[128]` works: same O(n), but much slower in practice (boxing).
- `int` sums overflowing on big inputs.
- Monotonic deque storing **values** instead of **indexes**, so you can't tell when the front left the window.

### Every-corner checklist (run through it before you say "done")
- **k larger than n, or k ≤ 0:** decide whether the answer is "no window", an empty list or an error, and check it before the loop. With k = n there is exactly one window.
- **Empty input:** the longest window is 0, and the shortest window "not found" is usually reported as 0 or −1. Don't leave `Integer.MAX_VALUE` as the answer.
- **Negative numbers break the shrink template** for sums (shrinking can *raise* the sum). Use prefix sums + HashMap (Day 16) or a monotonic deque of prefix sums (LeetCode 862).
- **Zeros:** with "product < K", a zero makes every window containing it valid. With "sum ≥ S", zeros don't change the sum. Test arrays full of zeros.
- **Overflow:** window sums of 10⁵ values up to 10⁹ need a `long`.
- **Character sets:** `int[26]` works only for lowercase a–z. Use `int[128]` for ASCII, and a `HashMap` for Unicode text.
- **Duplicates in the deque:** pop while `a[back] < a[i]` (strictly less) or `<=`. Either gives the right maximum, but be consistent when you count ties.
- **Off-by-one:** the element leaving a fixed window is `a[right − k]`, and the window length is `right − left + 1`.
- **"Exactly K" is not monotonic.** Compute it as atMost(K) − atMost(K − 1), and handle K = 0 (atMost(−1) = 0).

- **Count arrays and `char` indexes:** `count[c]` works because a `char` is a number (0..65535). For text that may contain characters above 127, `int[128]` throws `ArrayIndexOutOfBoundsException`; use `int[65536]` or a `HashMap`.
- **The answer must be read at the right moment:** for a fixed window, record only once the first full window exists (`right >= k - 1`), or partial windows sneak in.
- **`best` starting at 0 for maximum sums:** with negative numbers every window sum can be negative, so start `best` from the first full window, not from 0.
- **Window maximum with k = 1:** every element is its own window; the deque holds one index at a time and the answer is the array itself.
- **Counting subarrays can overflow `int`:** n = 10⁵ gives up to about 5 × 10⁹ subarrays, so the total needs a `long`.

## 10. Interview questions with answers
> **In one line:** short questions an interviewer asks about sliding windows, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is the sliding-window technique?** Keep a contiguous range `[left, right]` and a summary of it; move the edges forward and update the summary incrementally instead of recomputing. Turns O(n²) or O(nk) into O(n).
2. **Why is the variable window O(n) when there's a while loop inside a for loop?** `left` only moves forward and never passes n, so across the whole run the inner loop executes at most n times in total. Total work: O(2n) = O(n).
3. **When does the sliding window NOT work?** When the window's "goodness" isn't monotonic, e.g. sums with negative numbers, or when the answer isn't contiguous (subsequences).
4. **How do you count subarrays with exactly K distinct values?** `atMost(K) − atMost(K−1)`, each computed with a sliding window adding `right − left + 1` per step.
5. **How do you get the maximum of every window of size k in O(n)?** A monotonic deque of indexes with decreasing values; pop smaller values from the back, expired indexes from the front; the front is the max.
6. **Sliding window vs prefix sums?** Prefix sums answer many arbitrary range queries in O(1) each and handle negatives; a sliding window walks once, uses O(1) extra space, and handles "longest/shortest with a rule" problems that prefix sums don't.
7. **How do you check "does s contain a permutation of p"?** Fixed window of size `|p|` over `s`, with two `int[26]` count arrays (or one array plus a "matches" counter); slide and compare.

8. **Why does "longest" read the answer after the shrink loop, but "shortest" inside it?** For longest, the window is only guaranteed valid after shrinking. For shortest, each shrink step is a still-valid, shorter window, so every one is a candidate.
9. **Can you find the minimum of every window too?** Yes, with a deque kept in increasing order: pop from the back while the back value is ≥ the new value.
10. **What does `total += right - left + 1` count?** All valid subarrays that end at `right`: they start at `left`, `left + 1`, …, `right`.
11. **What if the window must hold at most K zeros (flip K zeros to ones)?** Grow right, count zeros in the window, and shrink while the count is above K. The longest window is the answer. O(n).
12. **How would you handle a stream where data never ends?** A fixed window needs only a ring buffer of the last k values and the running summary; nothing else has to be stored.
13. **Is the monotonic deque O(n) even though it has inner while loops?** Yes. Each index is added once and removed at most once, so all the pops together cost at most n.
14. **Why store indexes, not values, in the deque?** The index tells you when the front has left the window (`index <= i − k`). With values alone you cannot tell an old 5 from a new 5.

## 11. Scenario-based questions
> **In one line:** real work situations where sliding windows decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A monitoring job alerts if any 5-minute span has more than 100 errors. It re-adds the last 300 per-second counts every second. Improve it.**
   Keep a running window sum: add the newest second, subtract the one that fell out 300 seconds ago. O(1) per second instead of O(300). Store the last 300 counts in a circular array (`buffer[t % 300]`).
2. **Rate limiter: "at most 100 requests per user in any 60-second window". How do you implement it?**
   A per-user `ArrayDeque<Long>` of request timestamps. On each request, pop from the front while the front is older than `now − 60s`; if the size is still ≥ 100, reject; else push `now` at the back. Each timestamp is pushed and popped once: amortized O(1). (This is the "sliding log" limiter. A "sliding window counter" uses less memory and approximates the count.)
3. **A teammate uses the sliding window for "longest period where net document balance (+ingested, −deleted) sums to exactly 0" and gets wrong answers. Why?**
   The values can be negative, so shrinking doesn't reliably reduce the sum, and the window rule isn't monotonic. Use prefix sums with a HashMap of "first index where each prefix sum was seen": two equal prefix sums mean the slice between them sums to 0 (Day 16).
4. **A search feature must find every place where a scrambled keyword (an anagram) appears in a long document. How?**
   Fixed window of the keyword's length, with letter counts for the keyword and for the window; slide one char at a time, updating two counts. O(document length) instead of sorting every substring.
5. **A dashboard shows "max CPU in the last 10 minutes" every second from per-second samples. Recomputing max over 600 values each second is fine today but has to scale to 10,000 servers. What's the efficient structure?**
   A monotonic deque per server: amortized O(1) per sample, and at most 600 entries. A heap (`PriorityQueue`) would also work at O(log n) but needs lazy deletion of expired entries.
6. **A fraud check flags a card if any 10 consecutive transactions sum above ₹1,00,000. The service reads transactions in a stream and keeps a full `List` of everything, summing the last 10 each time. Memory grows forever. Fix?**
   A fixed-size window needs only the last 10 values: keep a circular `long[10]` buffer and a running sum. On each new transaction subtract the value being overwritten, add the new one and compare. O(1) time and O(window) memory per card, no matter how long the stream runs.
7. **An analytics job finds the shortest run of consecutive log lines that contains all 5 required event types (to measure a user funnel). It tries every start and end and times out on 2 million lines. Approach?**
   This is the minimum window that covers a set (variable window). Grow `right` and count each event type inside the window; when all 5 types are present, shrink `left` while they stay present and record the length. Each line enters and leaves the window once: O(n).
8. **Product wants "the number of 1-hour windows (by minute) where average latency was above 300 ms" for a whole year of per-minute data. The current code averages each window from scratch.**
   Keep a running sum of the last 60 minutes: add the new minute and subtract the one that leaves. Compare `sum > 300 * 60` (integer maths, no division and no floating-point error). That's 525,600 O(1) steps instead of 525,600 × 60 additions.

## 12. How it works inside (built-ins used in this note)
> **In one line:** count arrays versus HashMap, how `ArrayDeque` works, boxing costs, and `merge`/`getOrDefault`.
>
> **Picture:** looking at the engine behind the window.

### `int[] count = new int[128]` vs `HashMap<Character, Integer>`
An `int[128]` is one block of 128 × 4 = 512 bytes. `count[c]++` is a single array access: the `char` is used directly as the index. A `HashMap<Character,Integer>` has to **box** the char into a `Character` (cached only for values 0 to 127) and the count into an `Integer` (cached only for −128 to 127, so counts above 127 create new objects), compute `hashCode`, find the bucket, and follow the node. Same Big-O, but often 5 to 20 times slower and much more garbage. Use arrays when the alphabet is small and known; use a HashMap when keys are big numbers or arbitrary strings.

### `ArrayDeque`: how the deque works
`ArrayDeque` is a **circular array**: an `Object[]` plus a `head` and a `tail` index. `offerLast` writes at `tail` and moves it forward; `pollFirst` reads at `head` and moves it forward; both wrap around the end of the array with a modulo-like step. When it fills up it grows (doubling while small, then by 50%) and copies the elements in order. So `offerFirst/offerLast/pollFirst/pollLast/peekFirst/peekLast` are all **amortized O(1)**. It doesn't allow `null` (it uses null to mean "empty slot") and isn't thread-safe. It's faster than `LinkedList` as a queue or deque because there's no node object per element and the data sits together in memory.

### `ArrayDeque<Integer>` and boxing
The deque holds `Integer` objects, so `dq.offerLast(i)` autoboxes (`Integer.valueOf(i)`), and `dq.peekFirst() <= i - k` unboxes. Indexes above 127 make new `Integer` objects. For very hot code, people write a deque by hand with an `int[]` and two indexes (head, tail), which avoids boxing entirely. Comparing two `Integer`s with `==` would be a bug here (Day 2's cache trap); using `<=` with an `int` on one side is safe because it unboxes.

### `HashMap.merge(key, 1, Integer::sum)` and `getOrDefault`
`merge` does "look up the key; if absent put 1, else put old + 1" in a **single** hash lookup. `map.put(k, map.getOrDefault(k, 0) + 1)` does two lookups. When shrinking, `map.merge(k, -1, Integer::sum)` and then `if (map.get(k) == 0) map.remove(k)` keeps `map.size()` equal to the number of distinct keys. (A `merge` whose function returns `null` removes the key, which is another neat trick.)

### `Math.max` / `Math.min` and `right - left + 1`
`Math.max(int,int)` is a JVM intrinsic and compiles down to a compare and a conditional move, with no branch to mispredict. Window lengths fit in an `int` for any array Java can create (arrays have at most about 2³¹ − 1 elements), but **counts of subarrays** can reach n²/2 ≈ 2 × 10¹⁰ for n = 2 × 10⁵, so they need `long`.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** five small traces that print the window at every step of each pattern.
>
> **Picture:** a camera on a train window: each frame shows what just came in and what just went out.

The program prints the window at every step for the five demos above, so you can see `left` and `right` move.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Fixed window k = 3 on `2 1 5 1 3 2` | one value enters and one leaves at each slide |
| 2 | Longest unique on `"pwwkew"` | the second `w` forces `left` to jump past the first `w` |
| 3 | Shortest sum ≥ 7 on `2 3 1 2 4 3` | the length is recorded inside the shrink loop |
| 4 | At most 2 distinct on `1 2 1 2 3` | `right − left + 1` new subarrays at each step |
| 5 | Window maximum k = 3 on `1 3 -1 -3 5 3 6 7` | the deque (indexes) after each step, and the front as the maximum |

```java
import java.util.*;                                            // ArrayDeque, Arrays

public class Day15Trace {                                      // prints the window at every step
    public static void main(String[] args) {                   // runs the five traces
        System.out.println("Trace 1: fixed window k=3");       // header
        int[] a = {2, 1, 5, 1, 3, 2}; int k = 3; long w = 0;   // data, size, window sum
        for (int i = 0; i < k; i++) w += a[i];                 // first window
        System.out.println("  window 0..2 sum " + w);          // first sum
        for (int r = k; r < a.length; r++) { w += a[r] - a[r - k]; System.out.println("  +" + a[r] + " -" + a[r - k] + " -> window " + (r - k + 1) + ".." + r + " sum " + w); } // slide
        System.out.println("Trace 2: longest unique in pwwkew"); // header
        String s = "pwwkew"; int[] cnt = new int[128]; int left = 0, best = 0; // counts, window start, best
        for (int r = 0; r < s.length(); r++) {                 // grow on the right
            char c = s.charAt(r); cnt[c]++;                    // add it
            while (cnt[c] > 1) { cnt[s.charAt(left)]--; left++; } // shrink until c is unique
            best = Math.max(best, r - left + 1);               // measure
            System.out.println("  right=" + r + " '" + c + "' window \"" + s.substring(left, r + 1) + "\" best=" + best); // the step
        }
        System.out.println("Trace 3: shortest sum >= 7");      // header
        int[] b = {2, 3, 1, 2, 4, 3}; long sum = 0; left = 0; int shortest = Integer.MAX_VALUE; // data and state
        for (int r = 0; r < b.length; r++) {                   // grow
            sum += b[r];                                       // add
            while (sum >= 7) { shortest = Math.min(shortest, r - left + 1); System.out.println("  window " + left + ".." + r + " sum " + sum + " length " + (r - left + 1) + " shortest " + shortest); sum -= b[left]; left++; } // record, then shrink
        }
        System.out.println("Trace 4: at most 2 distinct");     // header
        int[] c = {1, 2, 1, 2, 3}; int[] f = new int[10]; int distinct = 0; left = 0; long total = 0; // data and state
        for (int r = 0; r < c.length; r++) {                   // grow
            if (f[c[r]]++ == 0) distinct++;                    // new value
            while (distinct > 2) { if (--f[c[left]] == 0) distinct--; left++; } // shrink
            total += r - left + 1;                             // subarrays ending at r
            System.out.println("  right=" + r + " window " + left + ".." + r + " adds " + (r - left + 1) + " total " + total); // the step
        }
        System.out.println("Trace 5: window maximum k=3");     // header
        int[] d = {1, 3, -1, -3, 5, 3, 6, 7}; ArrayDeque<Integer> dq = new ArrayDeque<>(); // data and deque of indexes
        for (int i = 0; i < d.length; i++) {                   // each index once
            while (!dq.isEmpty() && dq.peekFirst() <= i - 3) dq.pollFirst(); // expired front
            while (!dq.isEmpty() && d[dq.peekLast()] <= d[i]) dq.pollLast(); // smaller back values
            dq.offerLast(i);                                   // add this index
            System.out.println("  i=" + i + " value " + d[i] + " deque " + dq + (i >= 2 ? " max " + d[dq.peekFirst()] : "")); // the step
        }
    }
}
```
```text
Trace 1: fixed window k=3
  window 0..2 sum 8
  +1 -2 -> window 1..3 sum 7
  +3 -1 -> window 2..4 sum 9
  +2 -5 -> window 3..5 sum 6
Trace 2: longest unique in pwwkew
  right=0 'p' window "p" best=1
  right=1 'w' window "pw" best=2
  right=2 'w' window "w" best=2
  right=3 'k' window "wk" best=2
  right=4 'e' window "wke" best=3
  right=5 'w' window "kew" best=3
Trace 3: shortest sum >= 7
  window 0..3 sum 8 length 4 shortest 4
  window 1..4 sum 10 length 4 shortest 4
  window 2..4 sum 7 length 3 shortest 3
  window 3..5 sum 9 length 3 shortest 3
  window 4..5 sum 7 length 2 shortest 2
Trace 4: at most 2 distinct
  right=0 window 0..0 adds 1 total 1
  right=1 window 0..1 adds 2 total 3
  right=2 window 0..2 adds 3 total 6
  right=3 window 0..3 adds 4 total 10
  right=4 window 3..4 adds 2 total 12
Trace 5: window maximum k=3
  i=0 value 1 deque [0]
  i=1 value 3 deque [1]
  i=2 value -1 deque [1, 2] max 3
  i=3 value -3 deque [1, 2, 3] max 3
  i=4 value 5 deque [4] max 5
  i=5 value 3 deque [4, 5] max 5
  i=6 value 6 deque [6] max 6
  i=7 value 7 deque [7] max 7
```
**What to notice:**
- Trace 1: after the first window, each step costs one add and one subtract, no matter how big k is.
- Trace 2: `left` never moves backwards. Across the whole string it moves at most n times.
- Trace 3: the window `4 3` is found by shrinking `2 4 3` (sum 9), which is why "shortest" records inside the loop.
- Trace 4: the totals add up to 12; when 3 arrives the window shrinks until only two distinct values remain.
- Trace 5: indexes leave the front when they expire and leave the back when a bigger value arrives, so the front is always the maximum.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the deque, map-counting, substring and min/max calls behind this note, as plain Java with their cost.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

Section 12 explains count arrays, `ArrayDeque`, boxing and `merge` in words. Here each library call used in this note is written as plain Java and checked against the JDK.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `ArrayDeque.offerLast / pollFirst / pollLast / peekFirst / peekLast` | add or remove at either end | a circular array with `head` and `tail` indexes that wrap around | O(1) amortised | O(capacity) |
| `HashMap.merge(k, 1, Integer::sum)` | add 1 to k's count, starting at 1 | `map.put(k, map.getOrDefault(k, 0) + 1)` | O(1) average | O(1) per new key |
| `map.getOrDefault(k, 0)` | k's value, or 0 when missing | `map.containsKey(k) ? map.get(k) : 0` | O(1) average | O(1) |
| `s.substring(l, r)` | a new string with chars l..r−1 | copy those chars into a `StringBuilder` | O(r − l) | O(r − l) |
| `Math.max` / `Math.min` | the larger / smaller value | `a >= b ? a : b` / `a <= b ? a : b` | O(1) | O(1) |
| `Arrays.toString(int[])` | `[1, 2, 3]` text | a loop with `", "` between values | O(n) | O(n) |

The program checks each plain version against the JDK on random operations, then shows three traps.

```java
import java.util.*;                                            // ArrayDeque, HashMap, Arrays, Random

public class Day15Builtins {                                   // plain versions of the helpers used in the Day 15 note
    static class Ring {                                        // a tiny ArrayDeque: circular array of ints
        int[] e = new int[2]; int head = 0, size = 0;          // storage, front index, count
        void grow() { int[] n = new int[e.length * 2]; for (int i = 0; i < size; i++) n[i] = e[(head + i) % e.length]; e = n; head = 0; } // copy in order into a bigger array
        void offerLast(int x) { if (size == e.length) grow(); e[(head + size) % e.length] = x; size++; } // write after the last
        void offerFirst(int x) { if (size == e.length) grow(); head = (head - 1 + e.length) % e.length; e[head] = x; size++; } // step head back, wrapping
        Integer pollFirst() { if (size == 0) return null; int x = e[head]; head = (head + 1) % e.length; size--; return x; } // take the front
        Integer pollLast() { if (size == 0) return null; size--; return e[(head + size) % e.length]; } // take the back
        Integer peekFirst() { return size == 0 ? null : e[head]; } // look at the front
        Integer peekLast() { return size == 0 ? null : e[(head + size - 1) % e.length]; } // look at the back
    }
    public static void main(String[] args) {                   // compare each plain version with the JDK
        Random r = new Random(1515);                           // fixed seed
        int bad = 0;                                           // mismatches
        ArrayDeque<Integer> dq = new ArrayDeque<>(); Ring ring = new Ring(); // JDK and ours
        for (int t = 0; t < 200000; t++) {                     // random operations
            int op = r.nextInt(6), x = r.nextInt(1000);        // which one, which value
            switch (op) {                                      // do it on both
                case 0 -> { dq.offerLast(x); ring.offerLast(x); } // add back
                case 1 -> { dq.offerFirst(x); ring.offerFirst(x); } // add front
                case 2 -> { if (!Objects.equals(dq.pollFirst(), ring.pollFirst())) bad++; } // remove front
                case 3 -> { if (!Objects.equals(dq.pollLast(), ring.pollLast())) bad++; } // remove back
                case 4 -> { if (!Objects.equals(dq.peekFirst(), ring.peekFirst())) bad++; } // look front
                default -> { if (!Objects.equals(dq.peekLast(), ring.peekLast())) bad++; } // look back
            }
        }
        Map<Integer, Integer> m1 = new HashMap<>(), m2 = new HashMap<>(); // merge vs getOrDefault
        for (int t = 0; t < 100000; t++) { int k = r.nextInt(300); m1.merge(k, 1, Integer::sum); m2.put(k, m2.getOrDefault(k, 0) + 1); } // count both ways
        if (!m1.equals(m2)) bad++;                             // same counts
        for (int t = 0; t < 20000; t++) {                      // substring and min/max
            String s = Integer.toString(r.nextInt(Integer.MAX_VALUE), 36); int l = r.nextInt(s.length() + 1), rr = l + r.nextInt(s.length() - l + 1); // a string and a range
            StringBuilder b = new StringBuilder(); for (int i = l; i < rr; i++) b.append(s.charAt(i)); // copy by hand
            if (!s.substring(l, rr).equals(b.toString())) bad++; // substring
            int x = r.nextInt(), y = r.nextInt();              // any ints
            if (Math.max(x, y) != (x >= y ? x : y) || Math.min(x, y) != (x <= y ? x : y)) bad++; // max and min
        }
        int[] arr = {1, 3, -1}; StringBuilder sb = new StringBuilder("["); for (int i = 0; i < arr.length; i++) sb.append(i > 0 ? ", " : "").append(arr[i]); sb.append("]"); // toString by hand
        if (!Arrays.toString(arr).equals(sb.toString())) bad++; // toString
        System.out.println("mismatches: " + bad);              // expect 0
        try { new ArrayDeque<Integer>().offerLast(null); } catch (NullPointerException e) { System.out.println("ArrayDeque.offerLast(null): NullPointerException"); } // trap 1
        ArrayDeque<Integer> two = new ArrayDeque<>(List.of(1000, 1000)); ArrayDeque<Integer> small = new ArrayDeque<>(List.of(100, 100)); // equal pairs, big and small
        System.out.println("1000 == 1000 as Integer objects: " + (two.peekFirst() == two.peekLast()) + ", 100 == 100: " + (small.peekFirst() == small.peekLast()) + ", equals: " + two.peekFirst().equals(two.peekLast())); // trap 2
    }
}
```
```text
mismatches: 0
ArrayDeque.offerLast(null): NullPointerException
1000 == 1000 as Integer objects: false, 100 == 100: true, equals: true
```
**What to notice:**
- Zero mismatches. The small ring buffer behaves exactly like `ArrayDeque` for 200,000 random operations, including growth.
- `ArrayDeque` refuses `null`: `offerLast(null)` throws `NullPointerException`. (`null` is how `pollFirst` says "empty".)
- Comparing two `Integer` objects with `==` is only safe for small values (−128..127 are cached). `dq.peekFirst() == dq.peekLast()` can be false for two equal values like 1000. Compare with `equals`, or unbox to `int` first.
- `s.substring(l, r)` makes a copy. Inside a sliding-window loop, avoid building substrings just to measure the window; use `right − left + 1`.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that sliding windows becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Maximum Average Subarray I (643).
2. Longest Substring Without Repeating Characters (3).
3. Minimum Size Subarray Sum (209).
4. Max Consecutive Ones III (1004), Longest Repeating Character Replacement (424).
5. Permutation in String (567), Find All Anagrams in a String (438).
6. Fruit Into Baskets (904), Subarrays with K Different Integers (992).
7. Sliding Window Maximum (239).
8. Minimum Window Substring (76) (hard: the next step after these).

**Practice:** solve [day-15-practice-problems.md](day-15-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Window = `[left..right]` + a running summary; add on the right, remove on the left.
- Fixed k: `sum += a[r]; sum -= a[r - k]`.
- Variable: grow every step, `while (invalid) shrink`, then measure.
- Longest → measure after shrinking; shortest → measure inside the shrink loop.
- Counting: add `right − left + 1`; exactly K = atMost(K) − atMost(K − 1).
- Window max/min → monotonic deque of **indexes**.
- Negative numbers break "shrink while too big" → prefix sum + HashMap.
- Small alphabet → `int[26]` / `int[128]`, not a HashMap.

**Next:** Day 16, hashing: HashMap and HashSet, and how they work inside.
