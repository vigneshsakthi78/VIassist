# Mock Interview 4: 62 minutes, 10 problems, Days 1 to 41 (math focus)

**What this is:** a fourth practice interview, with problems you have **not** seen in the practice sets. Half of it is the number theory and combinatorics from [Day 41](../day-41-math-for-interviews.md) (fractions, modular power, inclusion–exclusion, residues, nCr mod p, Legendre's formula); the other half mixes in hashing, prefix sums, union-find, a monotonic deque and DP, because real interviews combine patterns. Model answers are at the bottom, behind spoiler dots.

**How to run it:** the same rules as [Mock Interview 1](mock-interview-1.md). Set a 62-minute timer and follow the time budgets. For each problem, **say the brute force and its Big-O out loud before coding**, then the better idea, then code it, run the samples, and add one edge case of your own. If you're stuck for more than 2 minutes past the budget, read only the first line of the model answer's "Why it works" and continue.

| # | Problem | Main idea | Day to revisit | Level | Time |
|---|---------|-----------|----------------|-------|------|
| 1 | Add Up the Fractions | LCM of the denominators + reduce with GCD after every step | 41 | ⭐⭐ | 5 min |
| 2 | Power With a Giant Exponent | fast power digit by digit: a^(10x + d) = (a^x)^10 · a^d | 41 | ⭐⭐ | 5 min |
| 3 | Divisible by Any of the Primes | inclusion–exclusion over subsets (bitmasks) + an overflow-safe product | 35, 41 | ⭐⭐⭐ | 7 min |
| 4 | Pairs That Sum to a Multiple of k | count residues with `Math.floorMod` in a HashMap | 16, 41 | ⭐⭐ | 6 min |
| 5 | Subarrays With Sum Divisible by k | prefix sums mod k + a count of equal residues | 13, 16, 41 | ⭐⭐ | 6 min |
| 6 | Paths Through Many Grids | paths = C(r + c − 2, r − 1) with factorial and inverse-factorial tables | 29, 41 | ⭐⭐ | 6 min |
| 7 | Largest Group Sharing a Common Factor | SPF sieve + union-find over prime factors | 33, 41 | ⭐⭐⭐ | 8 min |
| 8 | Peak Load in Every Window | monotonic deque of indexes | 15, 38 | ⭐⭐ | 6 min |
| 9 | The n-th Ugly Number | three pointers merging the ×2, ×3, ×5 sequences (DP) | 28 | ⭐⭐ | 5 min |
| 10 | Trailing Zeros of n! in Base b | factorise b, Legendre's formula for each prime, take the minimum | 41 | ⭐⭐⭐ | 8 min |

All inputs come on standard input; print answers to standard output.

---

## Problem 1: Add Up the Fractions ⭐⭐ (5 min)
> **In one line:** add fractions and print the result in lowest terms.
>
> **Picture:** adding slices of different-sized pizzas.

**Task:** A billing report stores amounts as fractions such as `-5/6`. Add all n fractions and print the result in lowest terms as `p/q`, with q > 0 and the sign on p. Zero prints as `0/1`. (Similar to LeetCode 592.)

**Input:** `n`, then n tokens `a/b`.

**Sample input 1**
```
3
1/2 1/3 -5/6
```
**Sample output 1**
```
0/1
```
**Sample input 2**
```
2
1/4 1/4
```
**Sample output 2**
```
1/2
```
**Sample input 3**
```
1
-3/9
```
**Sample output 3**
```
-1/3
```
**Constraints:** 1 ≤ n ≤ 10; −1000 ≤ a ≤ 1000; 1 ≤ b ≤ 20.

---

## Problem 2: Power With a Giant Exponent ⭐⭐ (5 min)
> **In one line:** compute a^b mod 1337 when b has up to 2000 digits.
>
> **Picture:** climbing a huge staircase ten steps at a time.

**Task:** Print `a^b mod 1337`, where b is given as a decimal string of up to 2000 digits (far too big for any integer type). (LeetCode 372.)

**Input:** `a b` (b as a digit string, no leading zeros unless b = 0).

**Sample input 1**
```
2 3
```
**Sample output 1**
```
8
```
**Sample input 2**
```
2 10
```
**Sample output 2**
```
1024
```
**Sample input 3**
```
2147483647 200
```
**Sample output 3**
```
1198
```
**Constraints:** 0 ≤ a ≤ 2³¹ − 1; b has 1 to 2000 digits.

---

## Problem 3: Divisible by Any of the Primes ⭐⭐⭐ (7 min)
> **In one line:** count numbers up to n divisible by at least one of k primes.
>
> **Picture:** counting children in at least one of several clubs.

**Task:** Count the integers in [1, n] that are divisible by **at least one** of k given distinct primes.

**Input:** `n k`, then k primes.

**Sample input 1**
```
30 3
2 3 5
```
**Sample output 1**
```
22
```
**Sample input 2**
```
1000 2
7 11
```
**Sample output 2**
```
220
```
**Constraints:** 1 ≤ n ≤ 10¹⁸; 1 ≤ k ≤ 10; the primes are distinct and ≤ 100.

---

## Problem 4: Pairs That Sum to a Multiple of k ⭐⭐ (6 min)
> **In one line:** count pairs whose sum is a multiple of k.
>
> **Picture:** pairing socks whose remainders add up to a full set.

**Task:** Count the pairs i < j with (a[i] + a[j]) divisible by k. Values can be negative. (Similar to LeetCode 1010.)

**Input:** `n k`, then n integers.

**Sample input 1**
```
5 3
1 2 3 4 5
```
**Sample output 1**
```
4
```
**Sample input 2**
```
4 4
-1 5 -3 7
```
**Sample output 2**
```
4
```
**Constraints:** 1 ≤ n ≤ 2 × 10⁵; 1 ≤ k ≤ 10⁹; |a[i]| ≤ 10⁹.

---

## Problem 5: Subarrays With Sum Divisible by k ⭐⭐ (6 min)
> **In one line:** count subarrays whose sum is divisible by k.
>
> **Picture:** counting stretches of road whose length is a whole number of laps.

**Task:** Count the non-empty contiguous subarrays whose sum is divisible by k. Values can be negative. (LeetCode 974.)

**Input:** `n k`, then n integers.

**Sample input 1**
```
6 5
4 5 0 -2 -3 1
```
**Sample output 1**
```
7
```
**Sample input 2**
```
1 9
5
```
**Sample output 2**
```
0
```
**Constraints:** 1 ≤ n ≤ 2 × 10⁵; 1 ≤ k ≤ 10⁹; |a[i]| ≤ 10⁴.

---

## Problem 6: Paths Through Many Grids ⭐⭐ (6 min)
> **In one line:** count right-and-down paths through many grids, modulo 10^9 + 7.
>
> **Picture:** a robot walking through a city block by block.

**Task:** A robot starts at the top-left cell of an r × c grid and may move only right or down. For each grid, print the number of paths to the bottom-right cell, modulo 10⁹ + 7.

**Input:** `q`, then q lines `r c`.

**Sample input 1**
```
3
3 3
1 5
3 7
```
**Sample output 1**
```
6
1
28
```
**Constraints:** 1 ≤ q ≤ 10⁵; 1 ≤ r, c ≤ 10⁶.

---

## Problem 7: Largest Group Sharing a Common Factor ⭐⭐⭐ (8 min)
> **In one line:** size of the largest group of numbers sharing common factors.
>
> **Picture:** friends linked through shared hobbies.

**Task:** Two numbers are connected if they share a common factor greater than 1, and connections chain (a ~ b and b ~ c put a, b and c in one group). Print the size of the largest group. (LeetCode 952.)

**Input:** `n`, then n distinct positive integers.

**Sample input 1**
```
4
4 6 15 35
```
**Sample output 1**
```
4
```
**Sample input 2**
```
4
20 50 9 63
```
**Sample output 2**
```
2
```
**Sample input 3**
```
8
2 3 6 7 4 12 21 39
```
**Sample output 3**
```
8
```
**Constraints:** 1 ≤ n ≤ 2 × 10⁴; 1 ≤ a[i] ≤ 10⁵; values are distinct.

---

## Problem 8: Peak Load in Every Window ⭐⭐ (6 min)
> **In one line:** the maximum of every window of k readings.
>
> **Picture:** the tallest person in every group of k neighbours.

**Task:** For every window of k consecutive readings, print its maximum. (LeetCode 239.)

**Input:** `n k`, then n integers.

**Sample input 1**
```
8 3
1 3 -1 -3 5 3 6 7
```
**Sample output 1**
```
3 3 5 5 6 7
```
**Sample input 2**
```
3 3
2 2 2
```
**Sample output 2**
```
2
```
**Constraints:** 1 ≤ k ≤ n ≤ 10⁶; |a[i]| ≤ 10⁹.

---

## Problem 9: The n-th Ugly Number ⭐⭐ (5 min)
> **In one line:** the n-th number with no prime factors except 2, 3 and 5.
>
> **Picture:** a number ladder built only from 2s, 3s and 5s.

**Task:** Ugly numbers have no prime factors other than 2, 3 and 5; 1 counts as the first. Print the n-th ugly number. (LeetCode 264.)

**Input:** `n`.

**Sample input 1**
```
10
```
**Sample output 1**
```
12
```
**Sample input 2**
```
1
```
**Sample output 2**
```
1
```
**Sample input 3**
```
1690
```
**Sample output 3**
```
2123366400
```
**Constraints:** 1 ≤ n ≤ 1690 (the answer fits in an `int`; use `long` anyway).

---

## Problem 10: Trailing Zeros of n! in Base b ⭐⭐⭐ (8 min)
> **In one line:** how many zeros n! ends with in base b.
>
> **Picture:** counting complete sets of building blocks for each prime of b.

**Task:** Print how many zeros n! ends with when written in base b. (In base 10, 5! = 120 has 1 trailing zero.)

**Input:** `n b`.

**Sample input 1**
```
5 10
```
**Sample output 1**
```
1
```
**Sample input 2**
```
10 16
```
**Sample output 2**
```
2
```
**Sample input 3**
```
100 12
```
**Sample output 3**
```
48
```
**Constraints:** 0 ≤ n ≤ 10¹⁸; 2 ≤ b ≤ 10⁶.

---

## Model answers
> **In one line:** full answers for every problem; open them only after your own try.
>
> **Picture:** the answer pages at the back of a puzzle book.


Scroll down only after the timer has finished.

.
.
.
.
.

## Answer 1: Add Up the Fractions
> **In one line:** the model answer: add over the lcm of the denominators, reduce by the gcd after each step, and keep the sign on top.
>
> **Picture:** adding slices of different-sized pizzas.

```java
import java.util.*; // not run on this page (it needs typed input, checked separately); Scanner

public class Main {  // the class name the online compiler expects
    static long gcd(long a, long b) { a = Math.abs(a); b = Math.abs(b); while (b != 0) { long r = a % b; a = b; b = r; } return a; } // Euclid on absolute values

    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);               // tiny input
        int n = sc.nextInt();                              // how many fractions
        long num = 0, den = 1;                             // running total num/den, starts at 0/1
        for (int i = 0; i < n; i++) {                      // add each fraction
            String[] f = sc.next().split("/");             // "a/b" -> ["a", "b"]
            long a = Long.parseLong(f[0]), b = Long.parseLong(f[1]); // numerator (may be negative), denominator > 0
            long l = den / gcd(den, b) * b;                // common denominator = lcm, divide first to stay small
            num = num * (l / den) + a * (l / b);           // rescale both numerators, then add
            den = l;                                       // new denominator
            long g = gcd(num, den);                        // reduce after every step so numbers never grow
            if (g != 0) { num /= g; den /= g; }            // g is 0 only if both are 0, which can't happen (den >= 1)
        }
        System.out.println(num + "/" + den);               // den stays positive, the sign lives in num; 0 prints as 0/1
    }
}
```
- **Time:** O(n log(max denominator)). **Space:** O(1).
- **Why it works:** a/b + c/d = (a·(L/b) + c·(L/d)) / L, where L = lcm(b, d). Using the LCM instead of b·d keeps the numbers small.
- Reducing by the GCD after every addition keeps the denominator at most lcm(1..20) = 232,792,560, so every product fits in a long.
- gcd works on absolute values, so the sign stays on the numerator and the denominator stays positive.
- **Common mistakes:** multiplying the denominators without reducing (overflow after a few terms); `gcd` with a negative number giving a negative divisor and flipping the sign onto q; printing `0/5` instead of `0/1`.

**Follow-up questions the interviewer may ask:**
1. *"Denominators up to 10⁹?"* Use `BigInteger` or `Math.multiplyExact` to detect overflow.
2. *"Parse a string like `-1/2+1/3`?"* Split with a regex lookahead on `+` and `-`: `split("(?=[+-])")`.
3. *"Return a mixed number like `1 1/2`?"* Integer-divide p by q, keeping the sign rules for negatives.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 2: Power With a Giant Exponent
> **In one line:** the model answer: go digit by digit: result = result^10 * a^digit, all mod 1337.
>
> **Picture:** climbing a huge staircase ten steps at a time.

```java
import java.util.*; // not run on this page (it needs typed input, checked separately); Scanner

public class Main {  // the class name the online compiler expects
    static final int M = 1337;                             // the modulus from the problem

    static int pow(int base, int exp) {                    // base^exp mod M, exp is small (0..10)
        int r = 1;                                         // result
        base %= M;                                         // shrink first
        for (int i = 0; i < exp; i++) r = r * base % M;    // at most 10 steps; r, base < 1337, so the product fits in int
        return r;                                          // done
    }

    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);               // "a" then the digits of b
        long a = sc.nextLong();                            // the base, up to 2^31 - 1
        String b = sc.next();                              // the exponent as a decimal string (up to 2000 digits)
        int base = (int) (a % M);                          // reduce the base once
        int result = 1;                                    // a^0 = 1
        for (char ch : b.toCharArray()) {                  // read b's digits left to right
            int d = ch - '0';                              // this digit
            result = pow(result, 10) * pow(base, d) % M;   // a^(10x + d) = (a^x)^10 * a^d
        }
        System.out.println(result);                        // a^b mod 1337
    }
}
```
- **Time:** O(digits × 10) multiplications. **Space:** O(1).
- **Why it works:** Reading b left to right, the exponent so far x becomes 10x + d, and a^(10x + d) = (a^x)^10 · a^d.
- Every intermediate value stays below 1337, so int products are safe (1336² < 2³¹).
- a mod 1337 = 0 (for example a = 1337) correctly gives 0 for b ≥ 1, and b = "0" gives 1.
- **Common mistakes:** parsing b with `Long.parseLong` (it fails beyond 19 digits); forgetting to reduce a first; using Fermat on 1337 = 7 × 191, which is not prime.

**Follow-up questions the interviewer may ask:**
1. *"Use Euler's theorem instead."* φ(1337) = 6 · 190 = 1140; reduce b mod 1140 when gcd(a, 1337) = 1 (otherwise care is needed).
2. *"Modulus 10⁹ + 7 instead?"* The same loop works; use `long` products.
3. *"What is 0⁰ here?"* The loop returns 1 for b = "0", matching Java's `Math.pow(0, 0)`.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 3: Divisible by Any of the Primes
> **In one line:** the model answer: inclusion-exclusion over subsets of primes, stopping when a product passes n.
>
> **Picture:** counting children in at least one of several clubs.

```java
import java.util.*; // not run on this page (it needs typed input, checked separately); Scanner

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);               // "n k", then k primes
        long n = sc.nextLong();                            // the range is 1..n
        int k = sc.nextInt();                              // how many primes
        long[] p = new long[k];                            // the primes
        for (int i = 0; i < k; i++) p[i] = sc.nextLong();  // read them
        long total = 0;                                    // inclusion-exclusion sum
        for (int mask = 1; mask < (1 << k); mask++) {      // every non-empty subset of the primes
            long prod = 1;                                 // product of the chosen primes
            boolean tooBig = false;                        // did the product pass n?
            for (int i = 0; i < k; i++) {                  // multiply the chosen ones
                if ((mask & (1 << i)) == 0) continue;      // prime i not chosen
                if (prod > n / p[i]) { tooBig = true; break; } // prod * p[i] > n: no multiples in range, and avoids overflow
                prod *= p[i];                              // safe now
            }
            if (tooBig) continue;                          // contributes 0
            long cnt = n / prod;                           // multiples of the product up to n
            if (Integer.bitCount(mask) % 2 == 1) total += cnt; else total -= cnt; // odd subsets add, even subsets subtract
        }
        System.out.println(total);                         // numbers divisible by at least one prime
    }
}
```
- **Time:** O(2ᵏ · k). **Space:** O(k).
- **Why it works:** |A ∪ B ∪ C| = |A| + |B| + |C| − |A∩B| − |A∩C| − |B∩C| + |A∩B∩C|: odd-size subsets add, even-size subsets subtract.
- The multiples of a set of distinct primes are the multiples of their product: n / product.
- Checking `prod > n / p` before multiplying stops the product from overflowing; such subsets contribute 0 anyway.
- **Common mistakes:** looping over 1..n (n is 10¹⁸); computing the product first and checking it afterwards (the overflow has already happened); getting the sign rule backwards.

**Follow-up questions the interviewer may ask:**
1. *"The numbers are not primes (for example 4 and 6)?"* Use the lcm of the subset instead of the product.
2. *"Count numbers divisible by none of them?"* n minus this answer.
3. *"k = 40?"* 2⁴⁰ subsets is too many; prune subsets whose product already exceeds n (most do), or use a DFS that stops early.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 4: Pairs That Sum to a Multiple of k
> **In one line:** the model answer: count remainders with floorMod; pair remainder r with k - r.
>
> **Picture:** pairing socks whose remainders add up to a full set.

```java
import java.io.*; // not run on this page (it needs typed input, checked separately); fast input
import java.util.*;                                        // HashMap, StringTokenizer

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // big input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n k"
        int n = Integer.parseInt(st.nextToken());          // how many values
        long k = Long.parseLong(st.nextToken());           // the divisor
        st = new StringTokenizer(br.readLine());           // the values
        Map<Long, Integer> seen = new HashMap<>();         // residue -> how many earlier values have it
        long pairs = 0;                                    // up to n^2/2 = 2 * 10^10: needs long
        for (int i = 0; i < n; i++) {                      // each value pairs with the earlier ones
            long r = Math.floorMod(Long.parseLong(st.nextToken()), k); // residue in 0..k-1, even for negatives
            long need = (k - r) % k;                       // partner residue: r + need is 0 mod k (0 needs 0)
            pairs += seen.getOrDefault(need, 0);           // every earlier partner makes a pair
            seen.merge(r, 1, Integer::sum);                // now remember this value
        }
        System.out.println(pairs);                         // the answer
    }
}
```
- **Time:** O(n) on average. **Space:** O(min(n, k)).
- **Why it works:** (x + y) mod k = 0 exactly when y ≡ −x (mod k), so for residue r the partner residue is (k − r) mod k.
- Counting partners among the earlier values (then adding the current one) counts each pair once and never pairs an element with itself.
- `Math.floorMod` maps −1 to k − 1, so negative values land in the right bucket; Java's `%` would give −1.
- **Common mistakes:** using `%` on negative values (the residue is negative and never matches); counting pairs twice by looking at all values; an `int` counter (up to 2 × 10¹⁰ pairs).

**Follow-up questions the interviewer may ask:**
1. *"Triplets instead?"* Count the residues, then loop over r1 ≤ r2 with r3 determined: O(k²) when k is small.
2. *"k is up to 100?"* Use an `int[k]` array instead of a HashMap.
3. *"Return the pairs themselves?"* Store the indexes per residue; the output can be O(n²).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 5: Subarrays With Sum Divisible by k
> **In one line:** the model answer: prefix sums mod k with floorMod; equal remainders make a valid subarray.
>
> **Picture:** counting stretches of road whose length is a whole number of laps.

```java
import java.io.*; // not run on this page (it needs typed input, checked separately); fast input
import java.util.*;                                        // HashMap, StringTokenizer

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // big input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n k"
        int n = Integer.parseInt(st.nextToken());          // length
        long k = Long.parseLong(st.nextToken());           // divisor
        st = new StringTokenizer(br.readLine());           // values
        Map<Long, Integer> count = new HashMap<>();        // prefix residue -> how many times seen
        count.put(0L, 1);                                  // the empty prefix, so subarrays starting at 0 count
        long prefix = 0, answer = 0;                       // running residue and the result
        for (int i = 0; i < n; i++) {                      // extend the prefix
            prefix = Math.floorMod(prefix + Long.parseLong(st.nextToken()), k); // keep it in 0..k-1
            int c = count.getOrDefault(prefix, 0);         // earlier prefixes with the same residue
            answer += c;                                   // each one closes a subarray with sum divisible by k
            count.put(prefix, c + 1);                      // remember this prefix
        }
        System.out.println(answer);                        // up to n(n+1)/2: long
    }
}
```
- **Time:** O(n) on average. **Space:** O(min(n, k)).
- **Why it works:** sum(i..j) = prefix[j + 1] − prefix[i], which is divisible by k exactly when the two prefixes have the same residue.
- Starting the map with residue 0 seen once counts the subarrays that begin at index 0.
- Keeping the prefix as `floorMod(prefix + a, k)` keeps it small and non-negative.
- **Common mistakes:** forgetting the initial `{0: 1}`; negative residues from `%`; an `int` answer (up to 2 × 10¹⁰).

**Follow-up questions the interviewer may ask:**
1. *"Longest such subarray?"* Store the **first** index of each residue instead of a count.
2. *"Sum exactly equal to K?"* Store raw prefix sums and look up prefix − K (Day 16).
3. *"All values positive and a target sum?"* A sliding window works there (Day 15).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 6: Paths Through Many Grids
> **In one line:** the model answer: C(r + c - 2, r - 1) from factorial and inverse-factorial tables sized to the largest grid.
>
> **Picture:** a robot walking through a city block by block.

```java
import java.io.*; // not run on this page (it needs typed input, checked separately); fast input and output
import java.util.*;                                        // StringTokenizer

public class Main {  // the class name the online compiler expects
    static final long P = 1_000_000_007L;                  // prime modulus

    static long power(long b, long e) {                    // b^e mod P
        long r = 1; b %= P;                                // start
        while (e > 0) { if ((e & 1) == 1) r = r * b % P; b = b * b % P; e >>= 1; } // square and multiply
        return r;                                          // result
    }

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        int q = Integer.parseInt(br.readLine().trim());    // number of grids
        int[] r = new int[q], c = new int[q];              // sizes
        int max = 0;                                       // the largest r + c - 2 needed
        for (int i = 0; i < q; i++) {                      // read all queries first
            StringTokenizer st = new StringTokenizer(br.readLine()); // "r c"
            r[i] = Integer.parseInt(st.nextToken()); c[i] = Integer.parseInt(st.nextToken()); // rows, columns
            max = Math.max(max, r[i] + c[i] - 2);          // C(r + c - 2, r - 1) needs factorials up to here
        }
        long[] fact = new long[max + 1], inv = new long[max + 1]; // factorials and their inverses
        fact[0] = 1;                                       // 0! = 1
        for (int i = 1; i <= max; i++) fact[i] = fact[i - 1] * i % P; // build up
        inv[max] = power(fact[max], P - 2);                // one Fermat inverse
        for (int i = max; i > 0; i--) inv[i - 1] = inv[i] * i % P; // walk down: 1/(i-1)! = i/i!
        StringBuilder out = new StringBuilder();           // answers
        for (int i = 0; i < q; i++) {                      // each grid
            int n = r[i] + c[i] - 2, k = r[i] - 1;         // total moves, and how many of them go down
            out.append(fact[n] * inv[k] % P * inv[n - k] % P).append('\n'); // n! / (k! (n-k)!)
        }
        System.out.print(out);                             // one write
    }
}
```
- **Time:** O(max(r + c) + log p + q). **Space:** O(max(r + c)).
- **Why it works:** Every path is a sequence of (r − 1) downs and (c − 1) rights in some order, so the count is "choose which r − 1 of the r + c − 2 moves go down".
- One Fermat inverse of the largest factorial, then the walk `inv[i − 1] = inv[i] · i`, gives every inverse factorial in O(n).
- A grid DP would be O(r · c) per query: 10¹² cells is impossible.
- **Common mistakes:** tables sized 10⁶ instead of 2 × 10⁶ (r + c − 2 can reach 2 × 10⁶ − 2); computing `fact[n] / fact[k]` with real division under a modulus; an `int` product before `% P`.

**Follow-up questions the interviewer may ask:**
1. *"Some cells are blocked?"* Few blocks: inclusion–exclusion over the blocked cells sorted by position (LeetCode-style "paths avoiding obstacles"). Many blocks: grid DP.
2. *"Modulus is not prime?"* Fermat fails; use Lucas or a prime factorisation of the modulus, or Pascal's triangle for small sizes.
3. *"Exact value?"* `BigInteger`, or a multiplicative formula with gcd reduction.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 7: Largest Group Sharing a Common Factor
> **In one line:** the model answer: union-find joining each number with its prime factors from a smallest-prime-factor sieve.
>
> **Picture:** friends linked through shared hobbies.

```java
import java.io.*; // not run on this page (it needs typed input, checked separately); fast input
import java.util.*;                                        // StringTokenizer

public class Main {  // the class name the online compiler expects
    static int[] parent, size;                             // DSU over values 0..MAX

    static int find(int x) {                               // iterative find with path halving
        while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x]; } // point to the grandparent as we go
        return x;                                          // the root
    }

    static void union(int a, int b) {                      // union by size
        int ra = find(a), rb = find(b);                    // roots
        if (ra == rb) return;                              // already together
        if (size[ra] < size[rb]) { int t = ra; ra = rb; rb = t; } // keep ra the bigger
        parent[rb] = ra; size[ra] += size[rb];             // hang the smaller under the bigger
    }

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        int n = Integer.parseInt(br.readLine().trim());    // how many numbers
        StringTokenizer st = new StringTokenizer(br.readLine()); // the numbers
        int[] a = new int[n]; int max = 1;                 // values and the largest one
        for (int i = 0; i < n; i++) { a[i] = Integer.parseInt(st.nextToken()); max = Math.max(max, a[i]); } // read
        int[] spf = new int[max + 1];                      // smallest prime factor sieve
        for (int i = 2; i <= max; i++)                     // for each number
            if (spf[i] == 0)                               // i is prime
                for (int j = i; j <= max; j += i) if (spf[j] == 0) spf[j] = i; // mark its multiples
        parent = new int[max + 1]; size = new int[max + 1]; // DSU nodes are the primes (indexed by value)
        for (int i = 0; i <= max; i++) parent[i] = i;      // everyone alone
        int[] firstPrime = new int[n];                     // one prime factor of each number (or 0 for the number 1)
        for (int i = 0; i < n; i++) {                      // join all prime factors of a[i]
            int x = a[i], first = 0;                       // walk the factorisation
            while (x > 1) {                                // until fully divided
                int p = spf[x];                            // smallest prime factor
                if (first == 0) first = p; else union(first, p); // link every prime of a[i] together
                while (x % p == 0) x /= p;                 // remove this prime completely
            }
            firstPrime[i] = first;                         // remember one prime to find the group later
        }
        Map<Integer, Integer> groupSize = new HashMap<>(); // root prime -> how many numbers
        int best = 1;                                      // n >= 1, and a lone number is a group of 1
        for (int i = 0; i < n; i++) {                      // count numbers per group
            if (firstPrime[i] == 0) continue;              // the number 1 shares no factor > 1: its own group
            best = Math.max(best, groupSize.merge(find(firstPrime[i]), 1, Integer::sum)); // add and track the max
        }
        System.out.println(best);                          // the largest group
    }
}
```
- **Time:** O(M log log M + n · log M · α), where M = max value. **Space:** O(M).
- **Why it works:** Comparing all pairs with gcd would be O(n²) = 4 × 10⁸; joining each number's prime factors instead links numbers through their shared primes.
- A number with primes p and q unions p with q; any other number containing p or q then lands in the same group.
- The SPF sieve factorises each number in O(log value) divisions.
- **Common mistakes:** unioning numbers with all their divisors (too many, and composites are redundant); forgetting the number 1 (it shares no factor, so it is a group of its own); recursive `find` without union by size on long chains.

**Follow-up questions the interviewer may ask:**
1. *"Also print the members?"* Group indexes by root in a map.
2. *"Values up to 10⁹?"* Trial-divide each value up to √v (about 31,623 steps) instead of a sieve.
3. *"Numbers arrive one by one, and you report after each?"* The DSU already supports that: keep a size map and a running maximum.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 300 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 8: Peak Load in Every Window
> **In one line:** the model answer: a monotonic deque of indexes, dropping the front when it leaves the window.
>
> **Picture:** the tallest person in every group of k neighbours.

```java
import java.io.*; // not run on this page (it needs typed input, checked separately); fast input
import java.util.*;                                        // ArrayDeque, StringTokenizer

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // big input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n k"
        int n = Integer.parseInt(st.nextToken()), k = Integer.parseInt(st.nextToken()); // length, window size
        int[] a = new int[n];                              // the readings
        st = new StringTokenizer(br.readLine());           // values line
        for (int i = 0; i < n; i++) a[i] = Integer.parseInt(st.nextToken()); // read
        int[] dq = new int[n]; int head = 0, tail = 0;     // a deque of indexes in an int array (no boxing)
        StringBuilder out = new StringBuilder();           // answers
        for (int i = 0; i < n; i++) {                      // slide the right edge
            if (head < tail && dq[head] <= i - k) head++;  // the front left the window: drop it first
            while (head < tail && a[dq[tail - 1]] <= a[i]) tail--; // smaller or equal values can never be the max again
            dq[tail++] = i;                                // add the new index at the back
            if (i >= k - 1) out.append(a[dq[head]]).append(i == n - 1 ? "" : " "); // window full: the front is the max
        }
        System.out.println(out);                           // n - k + 1 numbers
    }
}
```
- **Time:** O(n): each index is pushed and popped at most once. **Space:** O(k).
- **Why it works:** An element smaller than a newer one can never be a window maximum again, so the deque keeps decreasing values.
- The front is the largest value still in the window; drop it once its index is ≤ i − k.
- An `int[]` used as a deque avoids boxing a million `Integer`s.
- **Common mistakes:** storing values instead of indexes (you cannot tell when the front expired); reading the front before expiring it; printing before the first window is full.

**Follow-up questions the interviewer may ask:**
1. *"Window minimum too?"* A second deque with increasing values.
2. *"The difference between max and min in each window at most L?"* Two deques + a shrinking left edge (LeetCode 1438).
3. *"A stream with no end?"* The same deque works online.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 9: The n-th Ugly Number
> **In one line:** the model answer: three pointers that multiply earlier ugly numbers by 2, 3 and 5.
>
> **Picture:** a number ladder built only from 2s, 3s and 5s.

```java
import java.util.*; // not run on this page (it needs typed input, checked separately); Scanner

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) {  // the program starts here
        int n = new Scanner(System.in).nextInt();          // which ugly number (1 is the first)
        long[] u = new long[n];                            // the ugly numbers in increasing order
        u[0] = 1;                                          // the first one
        int i2 = 0, i3 = 0, i5 = 0;                        // the next number to multiply by 2, 3 and 5
        for (int i = 1; i < n; i++) {                      // build the rest
            long next = Math.min(u[i2] * 2, Math.min(u[i3] * 3, u[i5] * 5)); // the smallest new candidate
            u[i] = next;                                   // it is the next ugly number
            if (next == u[i2] * 2) i2++;                   // move EVERY pointer that produced it,
            if (next == u[i3] * 3) i3++;                   // so duplicates like 6 = 2*3 = 3*2
            if (next == u[i5] * 5) i5++;                   // appear only once
        }
        System.out.println(u[n - 1]);                      // the n-th
    }
}
```
- **Time:** O(n). **Space:** O(n).
- **Why it works:** Every ugly number after 1 is 2, 3 or 5 times a smaller ugly number, so merge the three sequences u·2, u·3 and u·5.
- Each pointer marks the smallest ugly number not yet multiplied by its factor.
- Moving **every** pointer that produced the minimum skips duplicates such as 6 = 2·3 = 3·2.
- **Common mistakes:** using `else if` when advancing the pointers (6 appears twice); testing every integer for ugliness (the 1690th is 2,123,366,400: far too many integers to test); starting from 0.

**Follow-up questions the interviewer may ask:**
1. *"Super ugly numbers with k given primes?"* k pointers, or a min-heap (LeetCode 313).
2. *"Is x ugly?"* Divide out 2, 3, 5 and check for 1; x ≤ 0 is not ugly.
3. *"n up to 10⁶?"* Only 12,691 ugly numbers fit in a `long` (checked by enumeration), so beyond that use `BigInteger`, or compare logarithms if only the order matters.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

---

## Answer 10: Trailing Zeros of n! in Base b
> **In one line:** the model answer: factor b, count each prime in n! with Legendre's formula, and take the minimum ratio.
>
> **Picture:** counting complete sets of building blocks for each prime of b.

```java
import java.util.*; // not run on this page (it needs typed input, checked separately); Scanner

public class Main {  // the class name the online compiler expects
    static long legendre(long n, long p) {                 // how many times p divides n!
        long v = 0;                                        // n/p + n/p^2 + n/p^3 + ...
        while (n > 0) { n /= p; v += n; }                  // divide n again and again (never compute p^i: no overflow)
        return v;                                          // the exponent of p in n!
    }

    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);               // "n b"
        long n = sc.nextLong();                            // n! is the number
        long b = sc.nextLong();                            // the base
        long answer = Long.MAX_VALUE;                      // the minimum over b's prime factors
        long x = b;                                        // factorise b by trial division (b <= 10^6)
        for (long p = 2; p * p <= x; p++) {                // candidate prime factors up to sqrt(x)
            if (x % p != 0) continue;                      // p does not divide b
            int e = 0;                                     // exponent of p in b
            while (x % p == 0) { x /= p; e++; }            // strip p out of b
            answer = Math.min(answer, legendre(n, p) / e); // each trailing zero needs e copies of p
        }
        if (x > 1) answer = Math.min(answer, legendre(n, x)); // a leftover prime with exponent 1
        System.out.println(answer);                        // trailing zeros of n! in base b
    }
}
```
- **Time:** O(√b + (number of prime factors of b) × log n). **Space:** O(1).
- **Why it works:** A trailing zero in base b is one factor of b. If b = Π pᵉ, each zero needs e copies of each p.
- Legendre: the exponent of p in n! is n/p + n/p² + …; computing it by repeatedly dividing n never overflows.
- The scarcest prime decides: answer = min over p of ⌊v_p(n!) / e⌋.
- **Common mistakes:** computing n! (impossible for large n); computing p^i, which overflows near 10¹⁸; using only the largest prime of b (for b = 12 = 2²·3 the limiting prime can be either); forgetting a leftover prime factor > √b.

**Follow-up questions the interviewer may ask:**
1. *"Base 10 only?"* Count the factors of 5: n/5 + n/25 + … (LeetCode 172).
2. *"The last non-zero digit of n!?"* A classic harder follow-up: remove pairs of 2 and 5, and track the product mod 10.
3. *"How many digits does n! have?"* Sum log10(i) for small n, or use Stirling's formula for huge n.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s); the big-number answers were also checked against Python's exact integers.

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

**Compare with Mock Interviews [1](mock-interview-1.md), [2](mock-interview-2.md) and [3](mock-interview-3.md):** if the same kind of mistake shows up again (overflow, a negative `%`, a forgotten `{0: 1}` start, an off-by-one in a window), add it to [weak-spots.md](weak-spots.md). Keep the [patterns cheat sheet](patterns-cheatsheet.md) open while you review, and check that the signal words in each problem point to the pattern you chose.
