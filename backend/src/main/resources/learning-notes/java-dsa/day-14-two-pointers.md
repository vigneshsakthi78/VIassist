# Day 14: Two Pointers (opposite ends, same direction, two arrays)

## 1. Simple explanation
> **In one line:** two indexes move through the data in a planned way, so one pass replaces a double loop.
>
> **Picture:** two people searching a bookshelf from both ends towards the middle, instead of one person checking every pair of books.

**Two pointers** means keeping **two index variables** that walk through the data together, so one smart pass replaces two nested loops. Instead of checking every pair (O(n²)), each step moves one pointer and throws away a pile of pairs that can't be the answer, which makes it O(n).

**Child-level picture:** you and a friend stand at the two ends of a line of kids sorted by height. You want two kids whose heights add up to exactly 200 cm. If the pair is too short, the friend on the short end steps inward (towards taller kids). If too tall, the one on the tall end steps inward. You meet in the middle having checked only n pairs, not all n × n.

There are three flavours:
1. **Opposite ends:** `left` starts at 0, `right` at n − 1, they walk towards each other (pair sums, palindromes, reversing, container with most water).
2. **Same direction (slow and fast):** both start at the left; `fast` reads, `slow` writes or marks a boundary (remove duplicates, move zeros, partition). This is Day 13's write pointer.
3. **Two arrays:** one pointer in each array (merge two sorted arrays, intersection, "is s a subsequence of t").

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Pointer** | Here just an `int` index into an array or string (not a C memory pointer) |
| **Opposite-end pointers** | `left = 0`, `right = n - 1`, moving towards each other until they meet |
| **Slow / fast pointers** | Both move left to right; `fast` explores every element, `slow` moves only when something is kept |
| **Invariant** | A fact that stays true after every step (e.g. "everything before `slow` is already the answer") |
| **Monotonic** | Only goes one way: sorted ascending means moving right never makes a value smaller |
| **Pruning** | Throwing away many candidate pairs at once because they can't win |
| **In-place** | Changing the input array itself with O(1) extra memory |
| **Sorted precondition** | Opposite-end pair tricks only work because the array is sorted |
| **Pointer (here)** | Just an `int` index into the array, not a memory address as in C (example: `int left = 0, right = n - 1;`) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Target** | The number a pair or triplet must add up to | find two prices that add up to 10 |
| **Triplet** | A group of three values | `[-1, 0, 1]` |
| **Palindrome** | Reads the same forwards and backwards | `racecar`, `noon` |
| **Merge** | Combine two sorted lists into one sorted list | `[1, 4] + [2, 3]` → `[1, 2, 3, 4]` |
| **Leftovers (drain)** | What is still unread in one list after the other runs out | `[10, 11]` after `[1, 4, 9]` is used up |
| **Stable merge** | On a tie, the item from the first list goes first | `a[i] <= b[j]` takes from a |
| **Skip duplicates** | Jump past equal neighbours so the same answer is not reported twice | `while (a[l] == a[l - 1]) l++` |
| **Width / height (container)** | Width = distance between the two walls; height = the shorter wall | walls 8 and 7 at distance 7 hold 49 |
| **Discard** | Rule a candidate out forever, so the pointer never comes back to it | `left++` after "too small" |
| **Overflow** | A result too big for the type, which wraps around to a wrong value | `2_000_000_000 + 2_000_000_000` in `int` |

## 3. Why it works: the "throw away a whole row" argument
> **In one line:** in a sorted array, each comparison lets you throw away a whole row of pairs that can't be the answer.
>
> **Picture:** playing "too hot, too cold": each answer rules out a whole side, so you never test those options.

Take a sorted array and a target sum. Look at `a[left] + a[right]`:
- **Too small?** Pairing `a[left]` with anything left of `right` is even smaller (sorted!), so `a[left]` can't be in any answer. Drop it: `left++`.
- **Too big?** Pairing `a[right]` with anything right of `left` is even bigger, so drop `a[right]`: `right--`.
- **Equal?** Found it.

Each step drops one element for good, and there are n elements, so at most n steps: **O(n) time, O(1) space**. That's the whole trick. If the array is **not sorted**, "too small → move left" proves nothing, and the method gives wrong answers.

## 4. Pattern 1: Pair with target sum in a sorted array
> **In one line:** sum too small, move the left pointer right; too big, move the right pointer left.
>
> **Picture:** balancing a seesaw by moving the lighter child forward or the heavier child back.

```java
public class PairSumSorted {  // pair-sum demo
    // Returns the indexes {i, j} with a[i] + a[j] == target, or {-1, -1}. a must be sorted.
    static int[] pairSum(int[] a, int target) {  // sorted array and the sum we want
        int left = 0;                            // smallest value
        int right = a.length - 1;                // largest value
        while (left < right) {                   // two different positions still left
            long sum = (long) a[left] + a[right]; // long: two big ints can overflow
            if (sum == target) {                 // found the pair
                return new int[]{left, right};   // hand back both indexes
            } else if (sum < target) {           // too small: a[left] can't be in any answer
                left++;                          // try a bigger left value
            } else {                             // too big: a[right] can't be in any answer
                right--;                         // try a smaller right value
            }
        }
        return new int[]{-1, -1};                // pointers met: no pair exists
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {1, 3, 4, 6, 8, 11};           // sorted input
        int[] r = pairSum(a, 10);                // 4 + 6 = 10
        System.out.println(r[0] + " " + r[1]);   // prints: 2 3
    }
}
```
**Time:** O(n). **Space:** O(1). **Unsorted input?** Either sort first (O(n log n), but you lose the original indexes) or use a HashSet/HashMap in O(n) (Day 16).

**Dry run: target 15 in `[1, 2, 4, 7, 11, 15]`**

| Step | l | r | a[l] + a[r] | Compare with 15 | Move |
|---|---|---|---|---|---|
| 1 | 0 | 5 | 1 + 15 = 16 | too big | r-- |
| 2 | 0 | 4 | 1 + 11 = 12 | too small | l++ |
| 3 | 1 | 4 | 2 + 11 = 13 | too small | l++ |
| 4 | 2 | 4 | 4 + 11 = **15** | equal | found (indexes 2 and 4) |

That's 4 checks instead of the 15 pairs a double loop would test.

## 5. Pattern 2: Reverse and palindrome (opposite ends, swap or compare)
> **In one line:** compare or swap the two ends, then step both pointers inwards.
>
> **Picture:** folding a strip of paper in half to check whether the two halves match.

```java
public class ReverseAndPalindrome {  // reverse and palindrome demo
    static void reverse(char[] s) {  // reverses the chars in place
        int left = 0, right = s.length - 1;      // two ends
        while (left < right) {                   // stop when they meet or cross
            char tmp = s[left];                  // remember the left char
            s[left] = s[right];                  // copy right into left
            s[right] = tmp;                      // copy the remembered char into right
            left++;                              // step inward
            right--;                             // step inward
        }
    }

    // Palindrome check that ignores spaces, punctuation and case: "A man, a plan..." style.
    static boolean isPalindrome(String s) {  // true if s reads the same both ways (letters and digits only)
        int left = 0, right = s.length() - 1;    // two ends
        while (left < right) {                   // until they meet
            char l = s.charAt(left);             // current left char
            char r = s.charAt(right);            // current right char
            if (!Character.isLetterOrDigit(l)) { left++; continue; }  // skip junk on the left
            if (!Character.isLetterOrDigit(r)) { right--; continue; } // skip junk on the right
            if (Character.toLowerCase(l) != Character.toLowerCase(r)) return false; // mismatch
            left++;                              // both matched: step inward
            right--;  // (the right pointer steps inward too)
        }
        return true;                             // no mismatch found
    }

    public static void main(String[] args) {  // program starts here
        char[] w = "hello".toCharArray();        // a char array we can change
        reverse(w);                              // in place
        System.out.println(new String(w));       // prints: olleh
        System.out.println(isPalindrome("Was it a car or a cat I saw?")); // true
        System.out.println(isPalindrome("race a car"));                    // false
    }
}
```
No new string is built, so the palindrome check is O(n) time and **O(1)** space. The Day 9 version (`replaceAll` then `reverse`) is O(n) space.

## 6. Pattern 3: Same direction, slow and fast (compact in place)
> **In one line:** a fast pointer reads everything, and a slow pointer marks where the next kept item goes.
>
> **Picture:** a conveyor belt with an inspector (fast) and a packer (slow) who packs only the good items.

`fast` visits every element; `slow` is "the next free slot for a keeper". **Invariant:** `a[0..slow-1]` is the finished answer so far.
```java
import java.util.Arrays;  // Arrays.toString and copyOf for printing

public class SlowFast {  // slow/fast demo
    // Sorted array: keep each value at most twice. Returns the new length.
    static int keepAtMostTwo(int[] a) {  // sorted array in, new length out
        int slow = 0;                            // next slot to write
        for (int fast = 0; fast < a.length; fast++) { // read every element
            // Keep a[fast] if fewer than 2 kept so far, or it differs from the one 2 places back
            if (slow < 2 || a[fast] != a[slow - 2]) {  // keep it: fewer than 2 kept, or not a third copy
                a[slow] = a[fast];               // write the keeper
                slow++;                          // advance the write slot
            }
        }
        return slow;                             // number of kept elements
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {1, 1, 1, 2, 2, 3, 3, 3, 3};   // sorted, with long runs
        int len = keepAtMostTwo(a);              // compact in place
        System.out.println(len + " " + Arrays.toString(Arrays.copyOf(a, len))); // 6 [1, 1, 2, 2, 3, 3]
    }
}
```
Change `2` to `1` and you get Day 13's "remove duplicates". Change the condition to `a[fast] != 0` and you get "move zeros" (then fill the tail with 0).

## 7. Pattern 4: Two arrays, one pointer each (merge)
> **In one line:** one pointer per sorted array; always take the smaller front item.
>
> **Picture:** merging two queues sorted by height into one queue: always call the shorter of the two people at the front.

```java
import java.util.Arrays;  // Arrays.toString for printing

public class MergeSorted {  // merge demo
    static int[] merge(int[] a, int[] b) {  // two sorted arrays in, one sorted array out
        int[] out = new int[a.length + b.length]; // room for everything
        int i = 0, j = 0, k = 0;                 // i reads a, j reads b, k writes out
        while (i < a.length && j < b.length) {   // both still have elements
            if (a[i] <= b[j]) out[k++] = a[i++]; // take from a (<= keeps it stable)
            else              out[k++] = b[j++]; // take from b
        }
        while (i < a.length) out[k++] = a[i++];  // copy whatever is left in a
        while (j < b.length) out[k++] = b[j++];  // copy whatever is left in b
        return out;                              // merged and sorted
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(Arrays.toString(merge(new int[]{1, 4, 9}, new int[]{2, 3, 10, 11})));  // merge two small sorted arrays and print the result
        // prints: [1, 2, 3, 4, 9, 10, 11]
    }
}
```
**Time:** O(n + m). This exact loop is the heart of **merge sort** (and of TimSort, which `Arrays.sort` uses for objects).

## 8. Pattern 5: 3Sum (sort, then a pair-sum for each element)
> **In one line:** sort, fix one number, then run the pair-sum on the rest, skipping duplicates.
>
> **Picture:** picking a team captain, then finding two players who complete the team's total.

Find all **unique** triplets that sum to 0. Brute force is O(n³). Sort, fix `a[i]`, then run Pattern 1 on the rest for target `-a[i]`: **O(n²)**.
```java
import java.util.ArrayList;  // the answer list type
import java.util.Arrays;  // Arrays.sort
import java.util.List;  // the list interface

public class ThreeSum {  // 3Sum demo
    static List<List<Integer>> threeSum(int[] a) {  // all unique triplets that sum to 0
        Arrays.sort(a);                          // sorting makes pair-sum and duplicate-skipping work
        List<List<Integer>> res = new ArrayList<>(); // answers
        for (int i = 0; i < a.length - 2; i++) { // fix the first number
            if (i > 0 && a[i] == a[i - 1]) continue; // same first number as before: skip duplicate triplets
            if (a[i] > 0) break;                 // smallest of the three is positive: sum can't be 0
            int left = i + 1, right = a.length - 1; // pair-sum on the rest
            while (left < right) {  // two different positions still left
                int sum = a[i] + a[left] + a[right]; // the three values (small here; use long if huge)
                if (sum == 0) {                  // found one
                    res.add(List.of(a[i], a[left], a[right])); // record it
                    left++; right--;             // move both inward
                    while (left < right && a[left] == a[left - 1]) left++;   // skip repeated middles
                    while (left < right && a[right] == a[right + 1]) right--; // skip repeated ends
                } else if (sum < 0) left++;      // too small: bigger left
                else right--;                    // too big: smaller right
            }
        }
        return res;  // every unique triplet
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(threeSum(new int[]{-1, 0, 1, 2, -1, -4})); // [[-1, -1, 2], [-1, 0, 1]]
    }
}
```

## 9. Pattern 6: Container with most water (move the shorter wall)
> **In one line:** the water is limited by the shorter wall, so moving the shorter wall inwards is the only move that can help.
>
> **Picture:** a bucket made of two planks: the water level is set by the shorter plank, so only replacing that one can raise it.

Walls of heights `h[i]`. Pick two walls; the water held is `min(h[l], h[r]) × (r − l)`. Start at both ends. **Always move the shorter wall**: the width is shrinking, so the only hope of more water is a taller short wall. Moving the taller one can never help, because the short wall still limits the height.
```java
public class Container {  // container demo
    static long maxWater(int[] h) {  // the most water between two walls
        int l = 0, r = h.length - 1;             // widest possible container
        long best = 0;                           // best area found
        while (l < r) {  // two different walls still left
            long area = (long) Math.min(h[l], h[r]) * (r - l); // water between l and r
            best = Math.max(best, area);         // keep the best
            if (h[l] < h[r]) l++;                // left wall is the limit: move it
            else r--;                            // right wall is the limit (or equal): move it
        }
        return best;  // the largest area seen
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(maxWater(new int[]{1, 8, 6, 2, 5, 4, 8, 3, 7})); // prints: 49
    }
}
```

**Dry run: heights `[1, 8, 6, 2, 5, 4, 8, 3, 7]`**

| Step | l (height) | r (height) | Width | Area = min × width | Best | Move |
|---|---|---|---|---|---|---|
| 1 | 0 (1) | 8 (7) | 8 | 1 × 8 = 8 | 8 | the left is shorter, so l++ |
| 2 | 1 (8) | 8 (7) | 7 | 7 × 7 = **49** | 49 | the right is shorter, so r-- |
| 3 | 1 (8) | 7 (3) | 6 | 3 × 6 = 18 | 49 | r-- |
| 4 | 1 (8) | 6 (8) | 5 | 8 × 5 = 40 | 49 | equal heights: move either |
| ... | | | | nothing beats 49 | **49** | |

## 10. How to spot a two-pointer problem
> **In one line:** signal words: sorted, pair or triplet, in place, palindrome, merge, "from both ends".
>
> **Picture:** road signs that tell you which exit to take.

| Clue in the problem | Flavour |
|---|---|
| "sorted array" + "pair / triplet with sum" | opposite ends |
| "reverse", "palindrome", "in place from both ends" | opposite ends |
| "remove / move / compact in place, keep order, O(1) extra space" | slow and fast |
| "two sorted arrays / lists" (merge, intersect, compare) | one pointer per array |
| "is s a subsequence of t" | one pointer per string |
| "partition by a condition" (negatives left, evens first, 0/1/2 sort) | slow-fast or three pointers (Dutch flag, Day 13) |
| "contiguous window with a sum / count / distinct limit" | **sliding window** (Day 15), a two-pointer cousin |

## 11. Time and space complexity summary
> **In one line:** how much time and memory each two pointers operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Problem | Brute force | Two pointers |
|---|---|---|
| Pair sum (sorted) | O(n²) | O(n), O(1) |
| Pair sum (unsorted) | O(n²) | O(n log n) sort + O(n), or O(n) with hashing |
| Valid palindrome | O(n) with a copy | O(n), O(1) |
| Remove duplicates (sorted) | O(n) extra array | O(n), O(1) |
| Merge two sorted arrays | O((n+m) log(n+m)) concat + sort | O(n + m) |
| 3Sum | O(n³) | O(n²), O(1) besides output (plus sort space) |
| Container with most water | O(n²) | O(n), O(1) |

## 12. Common mistakes
> **In one line:** the bugs people really make with two pointers, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Using opposite-end pointers on an **unsorted** array.
- `while (left <= right)` in pair problems: then `left == right` pairs an element with itself.
- `int sum = a[l] + a[r]` overflowing when values are near ±10⁹: use `long`.
- Forgetting to move a pointer in some branch → infinite loop.
- 3Sum: not skipping duplicates, so the same triplet is printed several times.
- Merging: forgetting to copy the leftovers after the main loop.
- Container: moving the **taller** wall (misses the answer).
- Sorting to use two pointers, then returning indexes from the **sorted** array when the question wanted original indexes.

### Every-corner checklist (run through it before you say "done")
- **Tiny inputs:** fewer than 2 elements means no pair, and fewer than 3 means no triplet. Return early instead of reading `a[1]`.
- **Unsorted input:** the opposite-ends logic needs sorted data. Sorting costs O(n log n) **and loses the original indexes**: sort an array of `{value, index}` pairs if indexes are needed, or use a HashMap (Day 16).
- **Overflow:** `a[l] + a[r]` with values near ±10⁹ overflows an `int`. In 3Sum and 4Sum, the target sum can reach 4 × 10⁹. Use `long`.
- **Duplicates:** in 3Sum, skip equal values for the fixed element **and** after each found pair (`while (l < r && a[l] == a[l - 1]) l++`). Decide whether `[2, 2]` counts as a pair when the target is 4 (two different positions with equal values: yes).
- **`left < right`, not `<=`,** for pairs. `<=` pairs an element with itself.
- **Every branch must move a pointer,** or the loop never ends.
- **Negatives and zeros** work fine with sorted two pointers. Palindrome checks need a rule for case, spaces and punctuation (`Character.isLetterOrDigit`, `toLowerCase`).
- **Merging:** copy the leftovers of whichever array is not used up. Merging in place into `nums1` (LeetCode 88) must fill from the **back** to avoid overwriting.
- **Stability:** a merge that takes from the left array on ties (`<=`) is stable. Slow/fast compaction keeps the original order too.

- **Pair count vs pair existence:** "is there a pair?" can stop at the first hit, but "how many pairs?" must keep moving and handle runs of equal values (count both runs and multiply, or add `r − l` for "at most" questions).
- **Empty strings and one-character strings are palindromes:** the loop `while (left < right)` never runs, so it returns true. A string of only punctuation (`",.!"`) is also true after skipping.
- **Merging when one array is empty:** the main loop never runs and the leftover loop copies the other array. Test it, because forgetting the leftover loops shows up only here.
- **3Sum early stop:** `if (a[i] > 0) break` is safe only because the array is sorted and the target is 0. For a general target, remove it or change the condition.
- **Container with equal walls:** when `h[l] == h[r]`, moving either side is safe; the note moves `r`. Both are correct because neither wall can be part of a bigger area with the same partner.

## 13. Interview questions with answers
> **In one line:** short questions an interviewer asks about two pointers, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is the two-pointer technique?** Two indexes that move through the data under a rule, so each step discards candidates and the whole thing is one O(n) pass instead of nested loops.
2. **Why must the array be sorted for pair sum?** The rule "too small → move left forward" is only safe because every value to the right is larger. Without order, moving a pointer could skip the answer.
3. **Two pointers vs hashing for Two Sum?** Sorted input: two pointers, O(n) time and O(1) space. Unsorted and indexes needed: HashMap, O(n) time and O(n) space. Sorting first costs O(n log n) and loses the indexes.
4. **How is 3Sum O(n²)?** Sort once (O(n log n)), then for each of n first elements run an O(n) pair search: n × n.
5. **In "container with most water", why move the shorter wall?** Area is limited by the shorter wall. Moving the taller one only shrinks the width with the same or lower height, so it can never beat the current area.
6. **What invariant does the slow pointer keep?** Everything before `slow` is the finished, correct output; `slow` is the next place to write.
7. **Two pointers vs sliding window?** A sliding window is two pointers that both move forward and mark the edges of a contiguous range, with a running summary (sum, counts) of what's inside. It's the topic of Day 15.
8. **Can two pointers work on linked lists?** Yes: slow/fast to find the middle (fast moves 2 steps, slow 1) and to detect a cycle (Floyd's algorithm). That comes with linked lists.

9. **How do you find pairs with a given difference (not sum) in a sorted array?** Same-direction pointers: both start at the left. If `a[j] − a[i]` is too small, move j; if too big, move i (keeping i < j). O(n).
10. **How do you merge two sorted arrays in place when the first has room at the end (LeetCode 88)?** Fill from the back: compare the largest unused values of each and write the bigger one at the last free slot. Front-to-back would overwrite values not yet read.
11. **What does "Squares of a Sorted Array" teach about two pointers?** After squaring, the biggest values sit at the two ends (big negatives and big positives). Compare the ends and fill the answer from the back. O(n), no sort.
12. **Why does 3Sum skip a fixed value equal to the previous one?** The same first value would find exactly the same pairs again, so the answer would contain duplicate triplets.
13. **What is the worst-case time of "Valid Palindrome II" (remove at most one char)?** O(n): one normal two-pointer pass; at the first mismatch, check the two remaining substrings once each (skipping the left or the right char).
14. **How would you explain two pointers to a junior in one sentence?** Each step uses the sorted order (or the symmetry of the task) to rule out a whole row of candidates, so n steps replace n² checks.

## 14. Scenario-based questions
> **In one line:** real work situations where two pointers decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **Two services each export a sorted list of 5 million document IDs. You need the IDs present in both. A teammate uses `listA.contains(id)` for every id of listB. How long will it take, and what's better?**
   `ArrayList.contains` is O(n), so that's about 5M × 5M = 2.5 × 10¹³ steps: hours. Since both are sorted, walk them together with one pointer each: equal → record and move both, smaller → move that side. O(n + m), well under a second, and no extra memory.
2. **A cleanup job must drop blank lines from a huge in-memory array of log lines without allocating a second array. How?**
   Slow/fast: `fast` reads every line, copies non-blank lines to `slow`, and `slow` advances. Afterwards the first `slow` slots are the result; null out the tail so the old strings can be garbage-collected.
3. **An interviewer gives Two Sum on an unsorted array and asks for O(1) extra space. Is it possible?**
   Sort in place, then two pointers: O(n log n) time, O(1) extra (ignoring sort internals). Mention that you lose the original indexes, so if they need indexes, the HashMap O(n)-space solution is the right one. Saying the trade-off out loud is what they want.
4. **A pricing service has a sorted array of product prices and asks "how many pairs cost at most B together?" A nested loop times out. Idea?**
   Opposite ends: if `a[l] + a[r] <= B`, then `a[l]` pairs with **every** index from `l+1` to `r`, so add `r − l` and move `l`; otherwise move `r` left. O(n). (Practice Problem 10.)
5. **Your merge of two sorted files of timestamps loses the last few records of one file. What's the likely bug?**
   The loop `while (i < n && j < m)` stops as soon as one side is empty; the leftover tail of the other side was never copied. Add the two "drain the rest" loops.
6. **A data-quality job must check whether each customer's name reads the same forwards and backwards after removing spaces and punctuation (for a puzzle feature). A teammate builds a cleaned copy with `replaceAll("[^a-z0-9]", "")` and then reverses it. It's correct but allocates a lot for 10 million names. Better?**
   Two pointers on the original string: `l` from the left, `r` from the right; skip characters that aren't letters or digits (`Character.isLetterOrDigit`), compare `Character.toLowerCase` of both, then move inward. That's O(n) time and O(1) extra memory: no regex, no copy and no reversed string per name.
7. **A matching service pairs 1,000 drivers and 1,000 riders, both sorted by location along a highway, and wants the number of pairs within 2 km of each other. A nested loop works but the city will grow to 1 million each. Idea?**
   Since both lists are sorted, move two pointers together (Day 14, two-array pattern). For counting pairs within distance d, keep a window `[lo, hi)` in the drivers list for the current rider; as riders move right, both edges only move right. That's O(n + m) after sorting, instead of O(n · m).
8. **A teammate "removes duplicates" from a sorted array of order ids in place, but the result still has duplicates at the end of the array. Bug?**
   With the slow/fast pattern, only the first `slow` slots are the answer; the cells after `slow` still hold old values, because nothing clears them. Return `slow` (the new length) and have callers use only `a[0..slow)`, or copy that prefix with `Arrays.copyOf(a, slow)`.

## 15. How it works inside (built-ins used in this note)
> **In one line:** sorting, character checks, `charAt` and `List.of`, plus the cost each one adds.
>
> **Picture:** looking at the tools in the box, and what each one costs to use.

### `Arrays.sort(int[])` before two pointers
Primitives are sorted with **dual-pivot quicksort** (Day 8): O(n log n) on average, and since JDK 14 it falls back to heap sort if recursion gets too deep, so the worst case is O(n log n) too. It sorts **in place**, so your original order (and original indexes) is gone. If you need the old indexes, sort an array of indexes (`Integer[] idx` with a comparator) or pairs instead.

### `Character.isLetterOrDigit(c)` and `Character.toLowerCase(c)`
For ASCII characters these are a quick table lookup (the JDK keeps a `CharacterDataLatin1` table of 256 entries with flag bits for "letter", "digit", and so on). For other characters a bigger Unicode table is used. Both are O(1) and allocate nothing, which is why the two-pointer palindrome stays at O(1) extra space. `toLowerCase(char)` works one char at a time, so it doesn't have the `String.toLowerCase()` locale trap (Day 9), but it also can't handle the few characters whose lowercase form is two chars.

### `s.charAt(i)` vs `s.toCharArray()`
`charAt` reads one char from the String's internal `byte[]` (Latin-1 strings use 1 byte per char, others 2 bytes) after a bounds check: O(1), no copy. `toCharArray()` makes a **new** `char[]` copy, O(n) memory. Use `charAt` for read-only scans and `toCharArray` only when you need to swap characters (reverse in place).

### `List.of(a, b, c)` in 3Sum
Creates a small **immutable** list (a special `List12` or `ListN` class). It's cheaper than an `ArrayList` and safe to share, but `add` or `set` throws `UnsupportedOperationException`, and it refuses `null` elements.

### `(long) a[l] + a[r]`
The cast happens **before** the add, so the addition is done in 64 bits. `(long)(a[l] + a[r])` is wrong: the `int` add overflows first and then the already-wrong value is widened.

## 15b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that print both pointers at every step of each pattern.
>
> **Picture:** two people walking towards each other along a corridor, and you write down where each one is after every step.

The program prints the pointers at every step of each pattern, on the same small inputs as the sections above.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Pair sum 10 in `1 3 4 6 8 11` | "too big" moves right, "too small" moves left, and the pair appears at indexes 2 and 3 |
| 2 | Palindrome check of `"No 'x' in Nixon"` | spaces and quotes are skipped; letters are compared in lower case |
| 3 | Keep at most two copies in `1 1 1 2 2 3 3 3 3` | `slow` stops moving when a third copy arrives |
| 4 | Merging `1 4 9` with `2 3 10 11` | which side each value is taken from, and the leftovers at the end |
| 5 | 3Sum on `-4 -1 -1 0 1 2` (already sorted) | the fixed element, the pair search, and the skipped duplicate |
| 6 | Container on `1 8 6 2 5 4 8 3 7` | the shorter wall moves every time; the best area 49 appears at walls 1 and 8 |

```java
import java.util.*;                                            // Arrays, List, ArrayList

public class Day14Trace {                                      // prints the pointers at every step
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: pair sum 10");            // header
        int[] a = {1, 3, 4, 6, 8, 11}; int l = 0, r = a.length - 1; // sorted input, both ends
        while (l < r) {                                        // two different positions
            long s = (long) a[l] + a[r];                       // the pair sum
            String move = s == 10 ? "found" : s < 10 ? "too small, left++" : "too big, right--"; // the decision
            System.out.println("  l=" + l + " r=" + r + " " + a[l] + "+" + a[r] + "=" + s + " " + move); // the step
            if (s == 10) break; else if (s < 10) l++; else r--; // act on it
        }
        System.out.println("Trace 2: palindrome");             // header
        String t = "No 'x' in Nixon"; l = 0; r = t.length() - 1; boolean ok = true; // the text and both ends
        while (l < r) {                                        // until they meet
            char x = t.charAt(l), y = t.charAt(r);             // the two chars
            if (!Character.isLetterOrDigit(x)) { System.out.println("  skip left '" + x + "'"); l++; continue; } // junk on the left
            if (!Character.isLetterOrDigit(y)) { System.out.println("  skip right '" + y + "'"); r--; continue; } // junk on the right
            boolean same = Character.toLowerCase(x) == Character.toLowerCase(y); // compare ignoring case
            System.out.println("  compare '" + x + "' and '" + y + "': " + (same ? "same" : "different")); // the step
            if (!same) { ok = false; break; }                  // mismatch
            l++; r--;                                          // step inward
        }
        System.out.println("  palindrome: " + ok);             // the answer
        System.out.println("Trace 3: keep at most two");       // header
        int[] k = {1, 1, 1, 2, 2, 3, 3, 3, 3}; int slow = 0;   // sorted input, write slot
        for (int fast = 0; fast < k.length; fast++) {          // read every element
            boolean keep = slow < 2 || k[fast] != k[slow - 2]; // the rule
            if (keep) k[slow++] = k[fast];                     // write the keeper
            System.out.println("  fast=" + fast + " value " + k[fast] + (keep ? " keep" : " drop (third copy)") + ", slow=" + slow); // the step
        }
        System.out.println("  answer " + Arrays.toString(Arrays.copyOf(k, slow)) + ", whole array " + Arrays.toString(k)); // prefix vs leftovers
        System.out.println("Trace 4: merge");                  // header
        int[] p = {1, 4, 9}, q = {2, 3, 10, 11}; int i = 0, j = 0; StringBuilder out = new StringBuilder(); // inputs and output
        while (i < p.length && j < q.length) {                 // both have values
            if (p[i] <= q[j]) { out.append(" a:").append(p[i++]); } else { out.append(" b:").append(q[j++]); } // take the smaller
        }
        while (i < p.length) out.append(" a-left:").append(p[i++]); // drain a
        while (j < q.length) out.append(" b-left:").append(q[j++]); // drain b
        System.out.println(" " + out);                         // where each value came from
        System.out.println("Trace 5: 3Sum");                   // header
        int[] s = {-4, -1, -1, 0, 1, 2};                       // sorted already
        for (int f = 0; f < s.length - 2; f++) {               // fix the first value
            if (f > 0 && s[f] == s[f - 1]) { System.out.println("  fixed index " + f + " (" + s[f] + ") same as before: skip"); continue; } // duplicate fixed value
            int lo = f + 1, hi = s.length - 1;                 // pair search on the rest
            while (lo < hi) {                                  // two different positions
                int sum = s[f] + s[lo] + s[hi];                // the triplet sum
                if (sum == 0) { System.out.println("  found [" + s[f] + ", " + s[lo] + ", " + s[hi] + "]"); lo++; hi--; while (lo < hi && s[lo] == s[lo - 1]) lo++; } // record, move, skip repeats
                else if (sum < 0) lo++; else hi--;             // too small or too big
            }
        }
        System.out.println("Trace 6: container");              // header
        int[] h = {1, 8, 6, 2, 5, 4, 8, 3, 7}; l = 0; r = h.length - 1; long best = 0; // walls, both ends
        while (l < r) {                                        // two different walls
            long area = (long) Math.min(h[l], h[r]) * (r - l); best = Math.max(best, area); // water now and best
            System.out.println("  l=" + l + "(" + h[l] + ") r=" + r + "(" + h[r] + ") area=" + area + " best=" + best); // the step
            if (h[l] < h[r]) l++; else r--;                    // move the shorter wall
        }
    }
}
```
```text
Trace 1: pair sum 10
  l=0 r=5 1+11=12 too big, right--
  l=0 r=4 1+8=9 too small, left++
  l=1 r=4 3+8=11 too big, right--
  l=1 r=3 3+6=9 too small, left++
  l=2 r=3 4+6=10 found
Trace 2: palindrome
  compare 'N' and 'n': same
  compare 'o' and 'o': same
  skip left ' '
  skip left '''
  compare 'x' and 'x': same
  skip left '''
  skip left ' '
  compare 'i' and 'i': same
  compare 'n' and 'N': same
  palindrome: true
Trace 3: keep at most two
  fast=0 value 1 keep, slow=1
  fast=1 value 1 keep, slow=2
  fast=2 value 1 drop (third copy), slow=2
  fast=3 value 2 keep, slow=3
  fast=4 value 2 keep, slow=4
  fast=5 value 3 keep, slow=5
  fast=6 value 3 keep, slow=6
  fast=7 value 3 drop (third copy), slow=6
  fast=8 value 3 drop (third copy), slow=6
  answer [1, 1, 2, 2, 3, 3], whole array [1, 1, 2, 2, 3, 3, 3, 3, 3]
Trace 4: merge
  a:1 b:2 b:3 a:4 a:9 b-left:10 b-left:11
Trace 5: 3Sum
  found [-1, -1, 2]
  found [-1, 0, 1]
  fixed index 2 (-1) same as before: skip
Trace 6: container
  l=0(1) r=8(7) area=8 best=8
  l=1(8) r=8(7) area=49 best=49
  l=1(8) r=7(3) area=18 best=49
  l=1(8) r=6(8) area=40 best=49
  l=1(8) r=5(4) area=16 best=49
  l=1(8) r=4(5) area=15 best=49
  l=1(8) r=3(2) area=4 best=49
  l=1(8) r=2(6) area=6 best=49
```
**What to notice:**
- Trace 1: five steps instead of 15 pair checks. Each of the first four throws one value away for good.
- Trace 2: the pointers jump over the space and the quote marks without comparing them.
- Trace 3: the array after `slow` still holds old values; only the first `slow` slots are the answer.
- Trace 4: when `a` runs out first, the loop stops and the leftover `10 11` from `b` is copied in one go.
- Trace 5: the second `-1` as a fixed element is skipped, so `[-1, 0, 1]` is reported once.
- Trace 6: the area only grows when a taller short wall is found, which is why moving the taller wall would be pointless.

## 15c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the helpers behind this note's code (sort, character checks, char arrays, min, List.of) as plain Java, with their cost.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

Section 15 explains `Arrays.sort`, the character checks, `charAt`, `List.of` and the `long` cast in words. Here each one is written as plain Java and checked against the JDK.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Arrays.sort(int[])` | sorts numbers in place | insertion sort (slow, but obviously right) | O(n log n) vs O(n²) | O(log n) vs O(1) |
| `Character.isLetterOrDigit(c)` | true for letters and digits | for ASCII: `'a'..'z'`, `'A'..'Z'` or `'0'..'9'` | O(1) | O(1) |
| `Character.toLowerCase(c)` | `'A'` → `'a'`, others unchanged | for ASCII: add 32 to `'A'..'Z'` | O(1) | O(1) |
| `s.toCharArray()` | a new `char[]` copy of the string | `char[] c = new char[n]; c[i] = s.charAt(i)` | O(n) | O(n) |
| `new String(char[])` | a string from chars (copies them) | a `StringBuilder` appending each char | O(n) | O(n) |
| `Math.min(a, b)` | the shorter wall | `a <= b ? a : b` | O(1) | O(1) |
| `List.of(a, b, c)` | a small fixed list | an `ArrayList` you promise not to change | O(n) | O(n) |

The program checks the plain versions on random input (ASCII only for the character checks), then shows three traps.

```java
import java.util.*;                                            // Arrays, List, ArrayList, Random

public class Day14Builtins {                                   // plain versions of the helpers used in the Day 14 note
    static void insertionSort(int[] a) {                       // stands in for Arrays.sort
        for (int i = 1; i < a.length; i++) {                   // grow the sorted prefix
            int x = a[i], j = i - 1;                           // the value to place
            while (j >= 0 && a[j] > x) { a[j + 1] = a[j]; j--; } // shift bigger values right
            a[j + 1] = x;                                      // drop it in
        }
    }
    static boolean myIsLetterOrDigit(char c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'); } // ASCII only
    static char myLower(char c) { return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c; } // ASCII only
    static char[] myToCharArray(String s) { char[] c = new char[s.length()]; for (int i = 0; i < c.length; i++) c[i] = s.charAt(i); return c; } // copy each char
    static String myNewString(char[] c) { StringBuilder b = new StringBuilder(); for (char x : c) b.append(x); return b.toString(); } // build from chars
    public static void main(String[] args) {                   // compare each plain version with the JDK
        Random r = new Random(1414);                           // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 20000; t++) {                      // random arrays
            int[] a = new int[r.nextInt(12)]; for (int i = 0; i < a.length; i++) a[i] = r.nextInt(); // any ints
            int[] b = a.clone(); Arrays.sort(a); insertionSort(b); // library vs plain
            if (!Arrays.equals(a, b)) bad++;                   // must match
            int x = r.nextInt(), y = r.nextInt();              // two walls
            if (Math.min(x, y) != (x <= y ? x : y)) bad++;     // min
        }
        for (char c = 0; c < 128; c++) {                       // every ASCII char
            if (Character.isLetterOrDigit(c) != myIsLetterOrDigit(c)) bad++; // letter or digit
            if (Character.toLowerCase(c) != myLower(c)) bad++; // lower case
        }
        for (int t = 0; t < 5000; t++) {                       // random ASCII strings
            StringBuilder sb = new StringBuilder(); for (int i = r.nextInt(10); i > 0; i--) sb.append((char) (32 + r.nextInt(95))); // printable chars
            String s = sb.toString();                          // the text
            if (!Arrays.equals(s.toCharArray(), myToCharArray(s))) bad++; // copy
            if (!new String(s.toCharArray()).equals(myNewString(myToCharArray(s)))) bad++; // back to text
        }
        List<Integer> fixed = List.of(-1, 0, 1), plain = new ArrayList<>(Arrays.asList(-1, 0, 1)); // the two lists
        if (!fixed.equals(plain)) bad++;                       // equal contents
        System.out.println("mismatches: " + bad);              // expect 0
        System.out.println("isLetterOrDigit('\u00e9'): JDK " + Character.isLetterOrDigit('\u00e9') + ", ASCII-only " + myIsLetterOrDigit('\u00e9')); // trap 1
        int big = 2_000_000_000;                               // near the int limit
        System.out.println("(long) (big + big) = " + (long) (big + big) + ", (long) big + big = " + ((long) big + big)); // trap 2
        try { fixed.contains(null); } catch (NullPointerException e) { System.out.println("List.of(...).contains(null): NullPointerException"); } // trap 3
    }
}
```
```text
mismatches: 0
isLetterOrDigit('é'): JDK true, ASCII-only false
(long) (big + big) = -294967296, (long) big + big = 4000000000
List.of(...).contains(null): NullPointerException
```
**What to notice:**
- Zero mismatches for ASCII text and random arrays.
- `Character.isLetterOrDigit('é')` is true, but the ASCII-only version says false. The JDK knows all of Unicode; the plain version only the 62 ASCII letters and digits.
- `(long) (a + b)` with two values of 2 × 10⁹ gives a negative number: the `int` add overflows before the cast. `(long) a + b` is correct.
- `List.of(...).contains(null)` throws `NullPointerException`, because these lists refuse `null` completely.

## 16. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that two pointers becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Two Sum II - Input Array Is Sorted (167).
2. Valid Palindrome (125), Valid Palindrome II (680).
3. Reverse String (344), Reverse Vowels of a String (345).
4. Remove Duplicates from Sorted Array II (80), Move Zeroes (283).
5. Merge Sorted Array (88), Is Subsequence (392).
6. Squares of a Sorted Array (977).
7. 3Sum (15), 3Sum Closest (16).
8. Container With Most Water (11).

**Practice:** solve [day-14-practice-problems.md](day-14-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 17. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Two indexes, one pass: O(n) instead of O(n²).
- Opposite ends needs **sorted** data (or a symmetric task like reverse/palindrome).
- Too small → `left++`; too big → `right--`; loop `while (left < right)`.
- Slow/fast: `fast` reads, `slow` writes; `a[0..slow-1]` is the answer.
- Two arrays: one pointer each, then drain the leftovers.
- 3Sum = sort + pair-sum per element, skip duplicates: O(n²).
- Container: move the shorter wall.
- Add with `long` when values are big.

**Next:** Day 15, the sliding window.
