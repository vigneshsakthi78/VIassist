# Mock Interview 1: 60 minutes, 10 problems, Days 1 to 35

**What this is:** a practice interview that mixes everything so far, easy first and hard last, the way a real coding round feels. Answers are at the bottom, behind spoiler dots.

**How to run it (do it like the real thing):**
1. Set a 60-minute timer. Use the time budget next to each problem. If you go over, move on and come back at the end.
2. For each problem, **say out loud** (or type in a comment) before you code: (a) the brute force and its Big-O, (b) the better idea, (c) its Big-O. Interviewers score your thinking as much as your code.
3. Write the code in [OneCompiler Java](https://onecompiler.com/java), run the samples, then add **one edge case of your own** (empty input, one element, negatives, the biggest value).
4. Afterwards, mark yourself with the scoring table at the end and re-read the day listed for every problem you missed.

**The plan for the hour:**

| # | Problem | Main idea | Day to revisit | Level | Time |
|---|---------|-----------|----------------|-------|------|
| 1 | Reverse the Digits Safely | `%` and `/`, overflow check | 3, 6 | ⭐ | 4 min |
| 2 | Same Letters? | counting array | 9, 16 | ⭐ | 3 min |
| 3 | Pair for the Budget | `HashMap` one pass | 16 | ⭐ | 4 min |
| 4 | Longest Clean Stretch | sliding window | 15 | ⭐⭐ | 6 min |
| 5 | Wait for a Warmer Day | monotonic stack | 17 | ⭐⭐ | 6 min |
| 6 | Find in a Rotated Log | binary search | 20 | ⭐⭐ | 6 min |
| 7 | Top K Error Words | `HashMap` + heap | 16, 24 | ⭐⭐ | 7 min |
| 8 | Infection Across the Data Centre | multi-source BFS | 25 | ⭐⭐ | 7 min |
| 9 | Fewest Packets to Fill a Quota | 1D DP | 28 | ⭐⭐⭐ | 7 min |
| 10 | Last Server to Hear the Alert | Dijkstra | 27 | ⭐⭐⭐ | 10 min |

All inputs come on standard input, and all answers go to standard output on one line.

---

## Problem 1: Reverse the Digits Safely ⭐ (4 min)
> **In one line:** reverse the digits of an int, keep the sign, and print 0 if the result would not fit.
>
> **Picture:** reading a number plate backwards in a mirror that is too small for big plates.

**Task:** Read a 32-bit integer x and print its digits reversed, keeping the sign. If the reversed number doesn't fit in an `int` (−2,147,483,648 to 2,147,483,647), print `0`. You may **not** use `long` or `String` for the reversing.

**Sample input 1**
```
-123
```
**Sample output 1**
```
-321
```
**Sample input 2**
```
1534236469
```
**Sample output 2**
```
0
```
**Constraints:** x fits in an `int`.

---

## Problem 2: Same Letters? ⭐ (3 min)
> **In one line:** say YES if two words use exactly the same letters.
>
> **Picture:** two bags of letter tiles with the same tiles inside.

**Task:** Two words of lowercase letters are given on two lines. Print `YES` if one is a rearrangement of the other (an anagram), otherwise `NO`.

**Sample input 1**
```
listen
silent
```
**Sample output 1**
```
YES
```
**Sample input 2**
```
rat
car
```
**Sample output 2**
```
NO
```
**Constraints:** each word has 1 to 10⁶ letters.

---

## Problem 3: Pair for the Budget ⭐ (4 min)
> **In one line:** find the first pair of prices that adds up to the budget.
>
> **Picture:** two shopping items that together cost exactly your pocket money.

**Task:** You get n prices and a budget. Print the indices `i j` (i < j, 0-based) of the **first** pair (the smallest j, then the smallest i) whose prices add up exactly to the budget, or `-1` if there is none.

**Input:** `n target`, then n integers.

**Sample input 1**
```
5 9
2 7 11 15 1
```
**Sample output 1**
```
0 1
```
**Sample input 2**
```
4 6
3 2 4 3
```
**Sample output 2**
```
1 2
```
**Constraints:** 2 ≤ n ≤ 10⁵; prices and target between −10⁹ and 10⁹.

---

## Problem 4: Longest Clean Stretch ⭐⭐ (6 min)
> **In one line:** find the longest stretch of text with no repeated character.
>
> **Picture:** a caterpillar that stretches until it meets a letter it already has.

**Task:** A line of ASCII text is given. Print the length of the longest substring (a contiguous piece) with **no repeated character**.

**Sample input 1**
```
abcabcbb
```
**Sample output 1**
```
3
```
**Sample input 2**
```
abba
```
**Sample output 2**
```
2
```
**Constraints:** length 0 to 10⁶.

---

## Problem 5: Wait for a Warmer Day ⭐⭐ (6 min)
> **In one line:** for each day, count the days until a warmer one.
>
> **Picture:** a queue of people waiting for someone taller to arrive.

**Task:** For each day's temperature, print how many days you must wait for a **strictly warmer** day, or 0 if no warmer day ever comes.

**Input:** n, then n temperatures.

**Sample input**
```
8
73 74 75 71 69 72 76 73
```
**Sample output**
```
1 1 4 2 1 1 0 0
```
**Constraints:** 1 ≤ n ≤ 10⁶.

---

## Problem 6: Find in a Rotated Log ⭐⭐ (6 min)
> **In one line:** find a target in a sorted list that was rotated, in O(log n).
>
> **Picture:** a clock face that was turned, but still in order from some point.

**Task:** A sorted list of distinct ids was rotated at an unknown point (for example `0 1 2 4 5 6 7` became `4 5 6 7 0 1 2`). Print the index of `target`, or `-1`. It must be O(log n).

**Input:** `n target`, then n integers.

**Sample input 1**
```
7 0
4 5 6 7 0 1 2
```
**Sample output 1**
```
4
```
**Sample input 2**
```
7 3
4 5 6 7 0 1 2
```
**Sample output 2**
```
-1
```
**Constraints:** 1 ≤ n ≤ 10⁶.

---

## Problem 7: Top K Error Words ⭐⭐ (7 min)
> **In one line:** print the k most frequent words, ties in dictionary order.
>
> **Picture:** a chart of the most-shouted words in a noisy room.

**Task:** Given n words from error messages, print the k most frequent ones, most frequent first. Ties go in dictionary (alphabetical) order.

**Input:** `n k`, then n words on one line.

**Sample input**
```
8 2
i love leetcode i love coding i code
```
**Sample output**
```
i love
```
**Constraints:** 1 ≤ k ≤ number of distinct words ≤ n ≤ 10⁵. Aim for better than sorting all distinct words when k is small.

---

## Problem 8: Infection Across the Data Centre ⭐⭐ (7 min)
> **In one line:** count the minutes until every healthy server is infected, or -1.
>
> **Picture:** a drop of ink spreading on squared paper.

**Task:** A grid shows racks: `0` empty, `1` healthy server, `2` infected server. Every minute, each infected server infects its healthy neighbours (up, down, left, right). Print the minutes until no healthy server is left, or `-1` if some server can never be infected.

**Input:** `rows cols`, then the rows as digit strings.

**Sample input 1**
```
3 3
211
110
011
```
**Sample output 1**
```
4
```
**Sample input 2**
```
3 3
211
011
101
```
**Sample output 2**
```
-1
```
**Constraints:** 1 ≤ rows, cols ≤ 1000.

---

## Problem 9: Fewest Packets to Fill a Quota ⭐⭐⭐ (7 min)
> **In one line:** fewest packets whose sizes add up exactly to the amount.
>
> **Picture:** paying an exact bill with the fewest coins.

**Task:** Data packets come in n sizes (unlimited supply of each). Print the fewest packets whose sizes add up **exactly** to `amount`, or `-1` if it can't be done.

**Input:** `n amount`, then the n sizes.

**Sample input 1**
```
3 11
1 2 5
```
**Sample output 1**
```
3
```
**Sample input 2**
```
3 6
1 3 4
```
**Sample output 2**
```
2
```
**Constraints:** 1 ≤ n ≤ 100; 0 ≤ amount ≤ 10⁴; sizes 1 to 10⁴.

---

## Problem 10: Last Server to Hear the Alert ⭐⭐⭐ (10 min)
> **In one line:** the time when the last server hears the alert, or -1.
>
> **Picture:** a phone tree where each call takes a different time.

**Task:** n servers (1..n) pass an alert along m one-way links, and link `u v w` takes w milliseconds. The alert starts at server `src`. Print the time when the **last** server receives it, or `-1` if some server never does.

**Input:** `n m src`, then m lines `u v w`.

**Sample input 1**
```
4 3 2
2 1 1
2 3 1
3 4 1
```
**Sample output 1**
```
2
```
**Sample input 2**
```
2 1 2
1 2 1
```
**Sample output 2**
```
-1
```
**Constraints:** 1 ≤ n ≤ 10⁵, 0 ≤ m ≤ 2·10⁵, 0 ≤ w ≤ 10⁴.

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

## Answer 1: Reverse the Digits Safely
> **In one line:** the model answer: pop the last digit with % 10, push it with * 10, and check for overflow before every push.
>
> **Picture:** reading a number plate backwards in a mirror that is too small for big plates.

**Say this first:** "Brute force is to convert to a `String`, reverse it and parse it back, but the rules forbid that and it costs O(digits) extra memory. Instead I'll peel the last digit with `% 10`, drop it with `/ 10`, and build `rev = rev * 10 + d`. The trap is overflow, so I check **before** multiplying." (Days 3 and 6.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int x = Integer.parseInt(br.readLine().trim()); // the number to reverse (can be negative)
        int rev = 0;                               // the reversed number built so far
        while (x != 0) {                           // until every digit is used
            int d = x % 10;                        // last digit; negative when x is negative (-123 % 10 = -3)
            x /= 10;                               // drop the last digit
            if (rev > Integer.MAX_VALUE / 10 || (rev == Integer.MAX_VALUE / 10 && d > 7)) { rev = 0; break; } // rev*10+d would pass 2147483647
            if (rev < Integer.MIN_VALUE / 10 || (rev == Integer.MIN_VALUE / 10 && d < -8)) { rev = 0; break; } // ...or go below -2147483648
            rev = rev * 10 + d;                    // safe now: append the digit
        }
        System.out.println(rev);                   // 0 means "overflow" (as the problem asks)
    }
}
```
- **Time:** O(number of digits) = O(log₁₀ |x|), at most 10 loop turns. **Space:** O(1).
- **Why the checks work:** `Integer.MAX_VALUE / 10` is 214748364. If `rev` is already bigger, `rev * 10` passes the limit. If it's equal, only a last digit above 7 does (2147483647 ends in 7). The negative side is the mirror image with −8.
- **Common mistakes:** checking after `rev * 10 + d` (too late: the overflow already happened and wrapped around); calling `Math.abs(x)` first (`Math.abs(Integer.MIN_VALUE)` is still negative, Day 3 weak spot); forgetting that `-123 % 10` is −3 in Java.

**Follow-up questions the interviewer may ask:**
1. *"What if you're allowed `long`?"* Build `rev` in a `long` and at the end check `rev < Integer.MIN_VALUE || rev > Integer.MAX_VALUE`. Simpler, same Big-O.
2. *"Is 1200 → 21 correct?"* Yes, leading zeros vanish in an integer. If the caller needs "0021", this must be a `String` problem instead.
3. *"How would `Math.addExact` help?"* `Math.multiplyExact(rev, 10)` and `Math.addExact(...)` throw `ArithmeticException` on overflow: catch it and return 0. Clear, slightly slower because of the exception path.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 2: Same Letters?
> **In one line:** the model answer: count the 26 letters for one word up and the other down; all counts must end at 0.
>
> **Picture:** two bags of letter tiles with the same tiles inside.

**Say this first:** "Sorting both words and comparing is O(n log n). Better: count letters. One `int[26]`, +1 for each letter of the first word, −1 for each of the second, then check all zeros. O(n) time, O(1) space, because 26 doesn't grow with n." (Days 9 and 16.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        String a = br.readLine().trim();           // first word (lowercase a-z)
        String b = br.readLine().trim();           // second word
        if (a.length() != b.length()) { System.out.println("NO"); return; } // different lengths can't match
        int[] count = new int[26];                 // count[c] = (times c is in a) − (times c is in b)
        for (int i = 0; i < a.length(); i++) {     // one pass over both words together
            count[a.charAt(i) - 'a']++;            // a letter from a adds one
            count[b.charAt(i) - 'a']--;            // a letter from b takes one away
        }
        for (int c : count)                        // every letter must balance out to zero
            if (c != 0) { System.out.println("NO"); return; } // some letter appears a different number of times
        System.out.println("YES");                 // all 26 counters are zero
    }
}
```
- **Time:** O(n). **Space:** O(1) (26 counters).
- **Common mistakes:** forgetting the length check (then "ab" vs "abc" is fine for the counting loop but `charAt` on the shorter word crashes); using a `HashMap<Character, Integer>` (works, but boxes every count and is several times slower for a fixed small alphabet); comparing with `==` after sorting `char[]` instead of `Arrays.equals`.

**Follow-up questions the interviewer may ask:**
1. *"What if the input is any Unicode text?"* Use a `HashMap<Integer, Integer>` over **code points** (`s.codePoints()`), because some characters, like emoji, take two `char`s.
2. *"Group a list of words into anagram groups."* Key each word by its 26 counts (or its sorted letters) in a `HashMap<String, List<String>>`: O(total letters).
3. *"Can you do it with only one pass and stop early?"* Not safely: a count can go negative and come back. You can stop early in a **second** pass over the counts as soon as one is non-zero.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 3: Pair for the Budget
> **In one line:** the model answer: one pass with a HashMap from price to its first index; look up budget minus the current price.
>
> **Picture:** two shopping items that together cost exactly your pocket money.

**Say this first:** "Checking every pair is O(n²), 5·10⁹ steps for n = 10⁵: too slow. Sorting with two pointers is O(n log n) but loses the original indices. One pass with a `HashMap` from value to its first index: for each `v`, look up `target − v`. O(n) average." (Day 16.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.HashMap;                          // value → index lookup in O(1) average
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n target"
        int n = Integer.parseInt(st.nextToken());  // how many numbers
        long target = Long.parseLong(st.nextToken()); // the sum we want (long: two ints can add past int range)
        st = new StringTokenizer(br.readLine());   // the numbers
        HashMap<Long, Integer> seen = new HashMap<>(); // value → the first index where we saw it
        for (int i = 0; i < n; i++) {              // one pass, left to right
            long v = Long.parseLong(st.nextToken()); // the current number
            Integer j = seen.get(target - v);      // did an earlier number complete the pair?
            if (j != null) { System.out.println(j + " " + i); return; } // yes: print the two indices
            seen.putIfAbsent(v, i);                // remember v only after the check, so we never pair v with itself
        }
        System.out.println(-1);                    // no pair adds up to target
    }
}
```
- **Time:** O(n) average (each `HashMap` call is O(1) average). **Space:** O(n) for the map.
- **Why "check, then insert":** if you insert first, a value equal to `target / 2` pairs with itself (budget 6, price 3 gives "0 0").
- **Why `long`:** −10⁹ + −10⁹ doesn't fit in an `int` without care, and `target − v` can reach 2·10⁹.
- **Why `putIfAbsent`:** it keeps the **first** index for a repeated value, which gives the smallest i.
- **Common mistakes:** returning `i j` in the wrong order; `seen.get(...) != null` vs `containsKey` then `get` (two lookups, fine but slower); using `int` and overflowing.

**Follow-up questions the interviewer may ask:**
1. *"The array is sorted. Can you use O(1) memory?"* Two pointers from both ends (Day 14): move the left pointer up if the sum is too small, the right one down if too big. O(n), O(1).
2. *"Count all pairs, not just the first."* Keep counts in the map: when you see `v`, add `count[target − v]` to the answer, then increment `count[v]`. O(n).
3. *"Three numbers that add to the budget?"* Sort, fix one number, then two pointers on the rest: O(n²) (Day 14).

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 4: Longest Clean Stretch
> **In one line:** the model answer: a sliding window with the last index of each character; jump left past a repeat.
>
> **Picture:** a caterpillar that stretches until it meets a letter it already has.

**Say this first:** "Checking every substring for repeats is O(n³), or O(n²) with a set. A sliding window (Day 15) keeps [left..right] repeat-free: grow `right`, and when the new char is already inside, jump `left` past its previous position. I store the last position of each char, so the jump is O(1)." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        String s = br.readLine();                  // the string (ASCII, may contain spaces)
        if (s == null) s = "";                     // an empty input line counts as the empty string
        int[] last = new int[128];                 // last[c] = 1 + the last index where char c was seen (0 = never)
        int best = 0, left = 0;                    // best length so far, and the left edge of the window
        for (int right = 0; right < s.length(); right++) { // grow the window one char at a time
            char c = s.charAt(right);              // the char entering the window
            left = Math.max(left, last[c]);        // if c is already inside, jump left past its old copy (never move left backwards)
            last[c] = right + 1;                   // remember where c was seen (+1 so 0 can mean "never")
            best = Math.max(best, right - left + 1); // the window [left..right] has no repeats now
        }
        System.out.println(best);                  // length of the longest repeat-free substring
    }
}
```
- **Time:** O(n), each index is visited once by `right`, and `left` only moves forward. **Space:** O(1), 128 ints for ASCII.
- **Why `Math.max(left, last[c])`:** in `abba`, when the second `a` arrives its old position (0) is already left of the window (left = 2 after the second `b`). Without `max`, `left` would jump **backwards** to 1 and the answer would be 3 instead of 2. That's the sample built to catch it.
- **Why `+1`:** `last[c] = 0` must mean "never seen", so positions are stored shifted by one.
- **Common mistakes:** shrinking with a `while` loop and a `HashSet` (correct, O(n) too, but slower); `br.readLine()` returns `null` for an empty input; an `int[26]` table crashes on spaces.

**Follow-up questions the interviewer may ask:**
1. *"At most k distinct characters instead of no repeats?"* Same window, but keep a count per char and a `distinct` counter; shrink from the left while `distinct > k` (Day 15).
2. *"Return the substring, not the length."* Remember `bestLeft` whenever `best` improves, then `s.substring(bestLeft, bestLeft + best)`.
3. *"The text is Unicode."* Use a `HashMap<Integer, Integer>` from code point to its last index.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 5: Wait for a Warmer Day
> **In one line:** the model answer: a monotonic stack of day indexes; a warmer day answers every colder day on the stack.
>
> **Picture:** a queue of people waiting for someone taller to arrive.

**Say this first:** "For each day, scanning forward for a warmer day is O(n²), up to 10¹² steps. A **monotonic stack** (Day 17) keeps the days still waiting, coldest on top. When a warmer day comes, it answers every colder day on top of the stack." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        int n = Integer.parseInt(br.readLine().trim()); // number of days
        int[] t = new int[n];                      // temperatures
        StringTokenizer st = new StringTokenizer(br.readLine()); // the temperatures on one line
        for (int i = 0; i < n; i++) t[i] = Integer.parseInt(st.nextToken()); // read them
        int[] ans = new int[n];                    // ans[i] = days to wait (0 if never warmer)
        int[] stack = new int[n];                  // our own stack of day indexes, temperatures strictly falling
        int top = 0;                               // number of items in the stack
        for (int i = 0; i < n; i++) {              // each day, left to right
            while (top > 0 && t[stack[top - 1]] < t[i]) { // today is warmer than the day on top...
                int j = stack[--top];              // ...so day j finally has its answer: pop it
                ans[j] = i - j;                    // it waited i - j days
            }
            stack[top++] = i;                      // today waits for a warmer day
        }
        StringBuilder sb = new StringBuilder();    // build the output once
        for (int i = 0; i < n; i++) sb.append(ans[i]).append(i + 1 < n ? " " : ""); // space-separated
        System.out.println(sb);                    // days still on the stack keep 0
    }
}
```
- **Time:** O(n). Each day is pushed once and popped at most once, so the `while` loop runs n times **in total**, not per day. **Space:** O(n) for the stack.
- **Why a plain `int[]` stack:** no boxing, which matters for 10⁶ days. `ArrayDeque<Integer>` also works and is fine in an interview; say which you chose and why.
- **Common mistakes:** using `<=` in the pop condition (then equal temperatures count as "warmer"); storing temperatures instead of indexes on the stack (you need the index to compute `i − j`); building output with `+` in a loop (O(n²) string copies, Day 9).

**Follow-up questions the interviewer may ask:**
1. *"Next greater element in a circular array?"* Loop i from 0 to 2n − 1 and use `i % n`; push only during the first pass.
2. *"Largest rectangle in a histogram?"* Same stack, but pop when the bar is **lower**; each popped bar's width is between the new top and the current index. O(n).
3. *"Why is this O(n) if there's a loop inside a loop?"* Amortised counting: count the total pushes and pops (each ≤ n), not the work per outer step (Day 12).

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 6: Find in a Rotated Log
> **In one line:** the model answer: binary search: one half is always sorted, so check whether the target is inside it.
>
> **Picture:** a clock face that was turned, but still in order from some point.

**Say this first:** "A linear scan is O(n), but the problem demands O(log n). In a rotated sorted array, at least **one half** around `mid` is always sorted. I check whether the target lies inside that sorted half's range; if yes, search there, otherwise search the other half." (Day 20.)

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n target"
        int n = Integer.parseInt(st.nextToken()), target = Integer.parseInt(st.nextToken()); // size and key
        int[] a = new int[n];                      // the rotated sorted array (distinct values)
        st = new StringTokenizer(br.readLine());   // the values
        for (int i = 0; i < n; i++) a[i] = Integer.parseInt(st.nextToken()); // read them
        int lo = 0, hi = n - 1, ans = -1;          // search range [lo, hi]
        while (lo <= hi) {                         // while the range is not empty
            int mid = (lo + hi) >>> 1;             // middle index, overflow-safe
            if (a[mid] == target) { ans = mid; break; } // found it
            if (a[lo] <= a[mid]) {                 // the left half [lo..mid] is sorted
                if (a[lo] <= target && target < a[mid]) hi = mid - 1; // target lies inside the sorted left half
                else lo = mid + 1;                 // otherwise it can only be on the right
            } else {                               // the right half [mid..hi] is sorted
                if (a[mid] < target && target <= a[hi]) lo = mid + 1; // target lies inside the sorted right half
                else hi = mid - 1;                 // otherwise it can only be on the left
            }
        }
        System.out.println(ans);                   // index of target, or -1
    }
}
```
- **Time:** O(log n), the range halves every step. **Space:** O(1).
- **Why `a[lo] <= a[mid]` with `<=`:** when `lo == mid` (two elements left) the left "half" is one element and is sorted. With `<` the code would wrongly treat the right half as sorted.
- **Why `>>> 1`:** `(lo + hi) / 2` can overflow for huge indexes; `>>>` treats the sum as unsigned (Day 20).
- **Common mistakes:** strict vs non-strict comparisons at the range edges (`a[lo] <= target && target < a[mid]`); forgetting that duplicates break the "which half is sorted" test.

**Follow-up questions the interviewer may ask:**
1. *"Find the rotation point (the minimum)."* Compare `a[mid]` with `a[hi]`: if `a[mid] > a[hi]` the minimum is right of mid (`lo = mid + 1`), else `hi = mid`. O(log n).
2. *"What if ids can repeat?"* When `a[lo] == a[mid] == a[hi]` you can't tell which half is sorted: shrink `lo++` and `hi--`. The worst case becomes O(n) (all equal).
3. *"Why not find the pivot first and then run a normal binary search?"* That's also correct and O(log n): two binary searches. The one-pass version is shorter.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 7: Top K Error Words
> **In one line:** the model answer: count with a HashMap, keep a min-heap of size k with the tie rule, then reverse.
>
> **Picture:** a chart of the most-shouted words in a noisy room.

**Say this first:** "Count with a `HashMap` (Day 16). Sorting all d distinct words is O(d log d). With a **min-heap of size k** (Day 24) whose top is the 'worst' kept word, each word costs O(log k): O(d log k) total, better when k is small." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.ArrayList;                        // to collect the answer
import java.util.Collections;                      // to reverse the answer
import java.util.HashMap;                          // word → count
import java.util.List;                             // list interface
import java.util.Map;                              // map interface
import java.util.PriorityQueue;                    // min-heap holding the best k so far
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n k"
        int n = Integer.parseInt(st.nextToken()), k = Integer.parseInt(st.nextToken()); // words and how many to keep
        st = new StringTokenizer(br.readLine());   // the words
        HashMap<String, Integer> freq = new HashMap<>(); // word → how many times it appears
        for (int i = 0; i < n; i++) freq.merge(st.nextToken(), 1, Integer::sum); // count each word: O(1) average
        // The heap's top is the WORST of the kept words: lowest count, and for equal counts the later word alphabetically
        PriorityQueue<Map.Entry<String, Integer>> heap = new PriorityQueue<>((x, y) ->  // a heap ordered by the rule below
            !x.getValue().equals(y.getValue()) ? Integer.compare(x.getValue(), y.getValue()) // fewer = worse
                                               : y.getKey().compareTo(x.getKey()));         // tie: later word = worse
        for (Map.Entry<String, Integer> e : freq.entrySet()) { // every distinct word
            heap.offer(e);                         // try to keep it
            if (heap.size() > k) heap.poll();      // too many: throw away the worst
        }
        List<String> out = new ArrayList<>();      // the kept words, worst first
        while (!heap.isEmpty()) out.add(heap.poll().getKey()); // pop worst to best
        Collections.reverse(out);                  // best first
        System.out.println(String.join(" ", out)); // space-separated
    }
}
```
- **Time:** O(n) to count (average) + O(d log k) for the heap + O(k log k) to pop. **Space:** O(d) for the map + O(k) for the heap.
- **The comparator is the whole problem:** the heap must throw away the **worst** word, so "worse" = fewer occurrences, and on a tie, **later** in the alphabet (`y.compareTo(x)`, reversed). Then pop gives worst first, so reverse at the end.
- **Why `!x.getValue().equals(y.getValue())`:** the values are `Integer` objects; `==` compares references and fails for counts above 127 (the Integer cache, Day 16 weak spot).
- **Common mistakes:** `x.getValue() - y.getValue()` in a comparator (fine here because counts are small and positive, but a bad habit: Day 24 overflow bug); forgetting the tie rule; printing the heap directly (a heap's array isn't sorted).

**Follow-up questions the interviewer may ask:**
1. *"Words arrive as an endless stream; report the top k every minute."* Exact answers need all counts. For huge streams use a Count-Min Sketch plus a size-k heap (approximate), or count per minute and merge.
2. *"k is close to d."* Then just sort the entries: O(d log d), simpler. Or use **bucket sort** by count (counts are ≤ n): O(n + d).
3. *"Why not `TreeMap<Integer, List<String>>`?"* Works too (count → words), O(d log d). The heap wins when k ≪ d.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 8: Infection Across the Data Centre
> **In one line:** the model answer: multi-source BFS from all infected servers at once, one level per minute.
>
> **Picture:** a drop of ink spreading on squared paper.

**Say this first:** "Simulating minute by minute and rescanning the grid is O((R·C)²). Instead, put **every** infected server in the queue at the start (multi-source BFS, Day 25). BFS level = minute. Count the healthy servers so I know when to stop and whether any are unreachable." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.ArrayDeque;                       // the BFS queue
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "rows cols"
        int R = Integer.parseInt(st.nextToken()), C = Integer.parseInt(st.nextToken()); // grid size
        int[][] g = new int[R][C];                 // 0 empty, 1 healthy server, 2 infected server
        ArrayDeque<int[]> q = new ArrayDeque<>();  // every infected cell starts in the queue (multi-source BFS)
        int healthy = 0;                           // healthy servers still to infect
        for (int r = 0; r < R; r++) {              // read row by row
            String line = br.readLine().trim();    // e.g. "211"
            for (int c = 0; c < C; c++) {          // each cell
                g[r][c] = line.charAt(c) - '0';    // '0'/'1'/'2' → 0/1/2
                if (g[r][c] == 2) q.offer(new int[]{r, c}); // a starting source
                else if (g[r][c] == 1) healthy++;  // count the healthy ones
            }
        }
        int[] dr = {-1, 1, 0, 0}, dc = {0, 0, -1, 1}; // up, down, left, right
        int minutes = 0;                           // BFS levels processed
        while (!q.isEmpty() && healthy > 0) {      // stop once nobody is left to infect
            minutes++;                             // one more minute passes
            for (int size = q.size(); size > 0; size--) { // only the cells infected in the previous minute
                int[] cur = q.poll();              // an infected cell
                for (int d = 0; d < 4; d++) {      // its four neighbours
                    int nr = cur[0] + dr[d], nc = cur[1] + dc[d]; // neighbour position
                    if (nr < 0 || nc < 0 || nr >= R || nc >= C || g[nr][nc] != 1) continue; // off-grid, empty or already infected
                    g[nr][nc] = 2;                 // infect it now (also acts as "visited")
                    healthy--;                     // one fewer healthy server
                    q.offer(new int[]{nr, nc});    // it spreads next minute
                }
            }
        }
        System.out.println(healthy == 0 ? minutes : -1); // -1 if some server can never be reached
    }
}
```
- **Time:** O(R·C), each cell enters the queue at most once and checks 4 neighbours. **Space:** O(R·C) for the grid and queue.
- **Why mark when pushing (`g[nr][nc] = 2` right away):** if you mark only when polling, the same cell can be pushed by several neighbours, and the queue can grow far beyond R·C.
- **Why `while (... && healthy > 0)`:** without it, the last level adds one extra minute after everyone is already infected.
- **Edge cases:** no healthy servers at all gives 0 (sample `1 2 / 02` prints 0); healthy servers but no infected ones gives −1.
- **Common mistakes:** a separate BFS from each infected server (O(sources·R·C)); mixing up rows and columns in bounds checks.

**Follow-up questions the interviewer may ask:**
1. *"Some links are slow and take 2 minutes."* Then edges have weights 1 or 2: use Dijkstra, or a 0-1-BFS-style trick by splitting slow cells (Day 27).
2. *"Return, for each cell, the minute it gets infected."* Store the level in a `dist[][]` array instead of overwriting with 2 (Day 25 grid BFS).
3. *"The grid is 10⁵ × 10⁵ but only 10⁶ servers exist."* Store servers in a `HashMap<Long, Integer>` keyed by `(long) r << 32 | c` and BFS over that.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 9: Fewest Packets to Fill a Quota
> **In one line:** the model answer: DP over amounts: dp[a] = 1 + min of dp[a - size].
>
> **Picture:** paying an exact bill with the fewest coins.

**Say this first:** "Greedy (biggest packet first) fails: with sizes 1, 3, 4 and amount 6, greedy takes 4 + 1 + 1 = 3 packets, but 3 + 3 is 2 (Day 30). Use DP (Day 28): `dp[x]` = fewest packets that make exactly x. The last packet is some size c, so `dp[x] = 1 + min(dp[x − c])`." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.Arrays;                           // Arrays.fill
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n amount"
        int n = Integer.parseInt(st.nextToken()), amount = Integer.parseInt(st.nextToken()); // coin types and target
        int[] coins = new int[n];                  // the coin values (unlimited supply of each)
        st = new StringTokenizer(br.readLine());   // the values
        for (int i = 0; i < n; i++) coins[i] = Integer.parseInt(st.nextToken()); // read them
        final int INF = Integer.MAX_VALUE / 2;     // "impossible" (halved so INF + 1 can't overflow)
        int[] dp = new int[amount + 1];            // dp[x] = fewest coins that make exactly x
        Arrays.fill(dp, INF);                      // nothing is reachable yet...
        dp[0] = 0;                                 // ...except 0, with zero coins
        for (int x = 1; x <= amount; x++)          // amounts in increasing order
            for (int c : coins)                    // the LAST coin used is c
                if (c <= x && dp[x - c] + 1 < dp[x]) dp[x] = dp[x - c] + 1; // make x - c, then add coin c
        System.out.println(dp[amount] >= INF ? -1 : dp[amount]); // -1 when the amount can't be made
    }
}
```
- **Time:** O(amount × n) = 10⁶ steps at most. **Space:** O(amount).
- **The 5 steps (Day 28):** state `dp[x]`; transition `dp[x − c] + 1`; base `dp[0] = 0`, others "impossible"; order x = 1, 2, …, amount; answer `dp[amount]`.
- **Why `Integer.MAX_VALUE / 2`:** `MAX_VALUE + 1` wraps to a negative number, which would look like the best answer of all. Half of it stays positive after +1.
- **Common mistakes:** greedy; `dp` of size `amount` instead of `amount + 1`; forgetting that amount = 0 needs 0 packets.

**Follow-up questions the interviewer may ask:**
1. *"Count the number of ways instead (order doesn't matter)."* Put the **coin loop outside** the amount loop, so each combination is counted once: `ways[x] += ways[x − c]` (Day 28 "Combinations vs Orders").
2. *"Each packet size can be used at most once."* That's 0/1 knapsack: loop x **downwards** so a size isn't reused (Day 29).
3. *"Print which packets."* Keep `from[x] = c` when `dp[x]` improves, then walk back from `amount`.

- ✅ Compiled and run on JDK 21: the output matches every sample above.

## Answer 10: Last Server to Hear the Alert
> **In one line:** the model answer: Dijkstra from the source; the answer is the largest distance, -1 if any is unreached.
>
> **Picture:** a phone tree where each call takes a different time.

**Say this first:** "Non-negative weights and a single source: **Dijkstra** with a `PriorityQueue` (Day 27). The answer is the largest shortest distance; if any server is unreachable, −1. Plain BFS would be wrong, because it counts links, not milliseconds." 

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.ArrayList;                        // adjacency lists
import java.util.Arrays;                           // Arrays.fill
import java.util.List;                             // list interface
import java.util.PriorityQueue;                    // min-heap by distance
import java.util.StringTokenizer;                  // splits a line into words

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader on standard input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n m src"
        int n = Integer.parseInt(st.nextToken()), m = Integer.parseInt(st.nextToken()), src = Integer.parseInt(st.nextToken()); // nodes 1..n, edges, start
        List<List<int[]>> adj = new ArrayList<>(); // adj.get(u) = list of {v, w}
        for (int i = 0; i <= n; i++) adj.add(new ArrayList<>()); // one empty list per node (index 0 unused)
        for (int i = 0; i < m; i++) {              // read every directed edge
            st = new StringTokenizer(br.readLine()); // "u v w"
            int u = Integer.parseInt(st.nextToken()), v = Integer.parseInt(st.nextToken()), w = Integer.parseInt(st.nextToken()); // edge u → v costing w ms
            adj.get(u).add(new int[]{v, w});       // store it
        }
        long[] dist = new long[n + 1];             // best known time to reach each node
        Arrays.fill(dist, Long.MAX_VALUE);         // unknown = infinity
        dist[src] = 0;                             // the signal starts here at time 0
        PriorityQueue<long[]> pq = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0])); // {dist, node}, smallest first
        pq.offer(new long[]{0, src});              // start from the source
        while (!pq.isEmpty()) {                    // until no more candidates
            long[] top = pq.poll();                // the closest unsettled entry
            int u = (int) top[1];                  // its node
            if (top[0] > dist[u]) continue;        // an old, longer entry: skip it (lazy deletion)
            for (int[] e : adj.get(u)) {           // try every edge out of u
                long nd = dist[u] + e[1];          // time to reach e[0] through u
                if (nd < dist[e[0]]) {             // better than what we knew?
                    dist[e[0]] = nd;               // relax
                    pq.offer(new long[]{nd, e[0]}); // push the new candidate
                }
            }
        }
        long worst = 0;                            // the answer is the LAST node to hear the signal
        for (int v = 1; v <= n; v++) {             // check every node
            if (dist[v] == Long.MAX_VALUE) { System.out.println(-1); return; } // someone never hears it
            worst = Math.max(worst, dist[v]);      // the slowest one decides
        }
        System.out.println(worst);                 // time until every node has the signal
    }
}
```
- **Time:** O((n + m) log m) with lazy deletion (each push is O(log m), at most m + 1 pushes). **Space:** O(n + m).
- **Why `if (top[0] > dist[u]) continue;`:** Java's `PriorityQueue` has no decrease-key, so old entries stay in the heap. Skipping them keeps the work to O(m log m) (Day 27).
- **Why `long` and `Long.compare`:** paths can add up beyond `int` in bigger versions; `(int) (a[0] − b[0])` in the comparator can flip signs (Day 24 overflow bug).
- **Zero-weight links are fine** for Dijkstra. Only **negative** weights break it (use Bellman–Ford then).
- **Common mistakes:** marking a node "done" when it's pushed instead of when it's polled; forgetting the source itself has time 0; 0- vs 1-based node numbers.

**Follow-up questions the interviewer may ask:**
1. *"Some links can have negative delays (clock skew)."* Dijkstra is wrong then. Use Bellman–Ford, O(n·m), which also detects negative cycles (Day 27).
2. *"Only the time to one target server, as fast as possible."* Stop as soon as the target is **polled** (not pushed). With coordinates, A* with a good heuristic explores less.
3. *"At most K hops."* Bellman–Ford limited to K rounds (copy `dist` each round), or BFS by hops with state (node, hops).

- ✅ Compiled and run on JDK 21: the output matches every sample above.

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

**40 points in total.** 32 or more: you're interview-ready for these patterns. 24 to 31: redo the problems you missed tomorrow without notes. Below 24: re-read the days in the table for each missed problem, then redo 3 problems from those days' practice sets before trying again.

**Write down after the session:** which problem took longest, and why (didn't see the pattern? slow to code? a bug?). Patterns you missed go into [weak-spots.md](weak-spots.md). Use the [patterns cheat sheet](patterns-cheatsheet.md) to practise spotting the pattern from the problem statement alone.

**Next:** [Mock Interview 2](mock-interview-2.md) uses different problems from the same days, plus Days 29 to 36 (2D DP, greedy, backtracking, tries, union-find, Fenwick, bits, string matching).
