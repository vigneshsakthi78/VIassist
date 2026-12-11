# Day 41: Math for Interviews (GCD and LCM, primes and the sieve, modular arithmetic, fast power)

## 1. Simple explanation
> **In one line:** a handful of number tricks (GCD, the sieve, "mod", and fast power) turn impossible-looking problems into a few lines of code.
>
> **Picture:** a toolbox with four tools. **GCD** is a ruler that finds the biggest tile that fits two floors exactly. The **sieve** is a sieve for flour: shake it and only the primes stay on top. **Mod** is a clock face: after 12 you come back to 0. **Fast power** is folding paper: fold 10 times and it's 2¹⁰ = 1024 layers thick, after only 10 folds rather than 1023 additions.

Interviewers use maths problems to see whether you notice **overflow**, **edge cases** (0, 1, negatives) and **hidden speed-ups**. You don't need to be a mathematician. You need about eight facts and the code for each.

| Tool | Question it answers | Speed |
|---|---|---|
| **GCD (Euclid)** | Biggest number dividing both a and b? | O(log min(a, b)) |
| **LCM** | Smallest number both a and b divide? | one GCD |
| **Sieve of Eratosthenes** | Which numbers up to n are prime? | O(n log log n), about linear |
| **Smallest-prime-factor sieve** | Prime factors of many numbers? | O(log x) per number after the sieve |
| **Modular arithmetic** | Keep huge answers small ("print it mod 10⁹ + 7") | O(1) per operation |
| **Fast power** | aᵇ mod m for b up to 10¹⁸? | O(log b) |
| **Modular inverse** | Division under a mod | one fast power |

Where you meet it at work:
- **GCD/LCM:** scheduling (two cron jobs every 6 and 8 minutes run together every LCM = 24 minutes), screen aspect ratios (1920 × 1080 reduces to 16:9 by dividing by the GCD, 120), gear and frame-rate conversions.
- **Primes and mod:** hashing (hash tables often use prime sizes; rolling hashes from Day 36 work mod a big prime), cryptography (RSA is fast power plus modular inverses), consistent hashing and sharding (`id mod shards`).
- **Fast power:** matrix exponentiation for recurrences, RSA, and "how many states after 10¹⁸ steps" questions.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Divisor** (factor) | A number that divides another with no remainder | 3 is a divisor of 12 |
| **Multiple** | The result of multiplying by a whole number | 12 is a multiple of 3 |
| **Prime** | A whole number ≥ 2 whose only divisors are 1 and itself | 2, 3, 5, 7, 11 |
| **Composite** | A whole number ≥ 2 that is not prime | 4, 6, 9 |
| **GCD** (greatest common divisor) | The largest number dividing both | gcd(12, 18) = 6 |
| **LCM** (least common multiple) | The smallest positive number both divide | lcm(4, 6) = 12 |
| **Coprime** | Two numbers whose GCD is 1 | 8 and 15 |
| **`a mod m`** | The remainder after dividing a by m, in 0..m − 1 | 17 mod 5 = 2 |
| **Congruent** (`a ≡ b mod m`) | a and b leave the same remainder | 17 ≡ 2 (mod 5) |
| **Modular inverse** of a | The number x with a·x ≡ 1 (mod m): "1/a" in clock maths | 3 · 4 = 12 ≡ 1 (mod 11), so 3⁻¹ = 4 |
| **Sieve** | A table that crosses out non-primes in bulk | sieve of Eratosthenes |
| **Overflow** | A result too big for its type, wrapping to a wrong value | `int` 2,000,000,000 + 2,000,000,000 = −294,967,296 |

**Note:** 1 is **not** prime (it has only one divisor), and 2 is the **only** even prime. Both are classic edge-case traps.

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Remainder** | What is left after sharing equally | 17 shared by 5 leaves 2 |
| **Dividend / divisor** | The number being divided / the number you divide by | in 17 ÷ 5, 17 is the dividend, 5 the divisor |
| **Modulus** | The "clock size" in mod maths | in "mod 7", the modulus is 7 |
| **Fermat's little theorem** | For a prime p and a not divisible by p, aᵖ⁻¹ leaves remainder 1 | 2⁶ = 64 = 9 · 7 + 1 |
| **Bézout's identity** | gcd(a, b) can always be written as a·x + b·y | 252·(−2) + 105·5 = 21 |
| **Factorial (n!)** | 1 × 2 × … × n | 5! = 120 |
| **nCr** | Ways to choose r things from n, order not mattering | 4C2 = 6 |
| **Pascal's triangle** | Each number is the sum of the two above; row n holds nC0..nCn | row 4: 1 4 6 4 1 |
| **Smallest prime factor (SPF)** | The smallest prime that divides x | spf(45) = 3 |
| **Segmented sieve** | Sieving one block of numbers at a time to save memory | blocks of 10⁶ up to 10¹⁰ |
| **Miller–Rabin** | A fast random test that catches composites | used by `isProbablePrime` |
| **High word** | The top 64 bits of a 128-bit product | `Math.multiplyHigh` returns it |
| **Floor division** | Division that always rounds down, even for negatives | floorDiv(−7, 2) = −4 |
| **Ceiling division** | Division that always rounds up | ceilDiv(7, 2) = 4 |

## 3. GCD and LCM with Euclid's algorithm
> **In one line:** gcd(a, b) = gcd(b, a mod b), repeated until the remainder is 0.
>
> **Picture:** you have a 252 × 105 cm floor and want the biggest square tiles that fit exactly. Lay as many 105-cm squares as you can along the long side: 2 fit, leaving a 42-cm strip. The tile must also fit that strip, so solve the smaller 105 × 42 problem. Keep going until nothing is left over.

**Why it works:** any number dividing a and b also divides a − b, and so also a mod b (which is a minus some copies of b). So the pair (a, b) and the pair (b, a mod b) have exactly the same common divisors, and the numbers shrink fast (at least halving every two steps), so it takes O(log) steps.

**Dry run, gcd(252, 105):**

| Step | a | b | a mod b |
|---|---|---|---|
| 1 | 252 | 105 | 42 |
| 2 | 105 | 42 | 21 |
| 3 | 42 | 21 | **0**: stop, the answer is b = 21 |

**LCM:** `lcm(a, b) = a / gcd(a, b) * b`. Divide **first**. `a * b / gcd` can overflow even when the final LCM fits.

**Extended Euclid** finds whole numbers x, y with `a·x + b·y = gcd(a, b)` (this is **Bézout's identity**: Bézout was a French mathematician, and the identity says such x and y always exist). It is how you find a modular inverse when the modulus is **not** prime (section 6).

`Gcd.java`: Euclid, LCM without overflow, extended Euclid, and the edge cases.
```java
public class Gcd {                                          // GCD, LCM and extended Euclid, with a dry run
    static long gcd(long a, long b) {                       // Euclid: gcd(a, b) = gcd(b, a mod b)
        a = Math.abs(a); b = Math.abs(b);                   // signs don't change the gcd
        while (b != 0) {                                    // until the remainder is 0
            long r = a % b;                                 // what is left after taking out all b's
            a = b;                                          // shift: the old b becomes a
            b = r;                                          // the remainder becomes b
        }
        return a;                                           // gcd(x, 0) = x
    }

    static long lcm(long a, long b) {                       // smallest number both divide
        if (a == 0 || b == 0) return 0;                     // convention: lcm with 0 is 0
        return Math.abs(a / gcd(a, b) * b);                 // divide FIRST so the middle value stays small
    }

    static long[] extGcd(long a, long b) {                  // returns {g, x, y} with a*x + b*y = g
        if (b == 0) return new long[]{a, 1, 0};             // a*1 + 0*0 = a
        long[] r = extGcd(b, a % b);                        // solve the smaller problem first
        long g = r[0], x = r[2], y = r[1] - (a / b) * r[2]; // rewrite b*x' + (a%b)*y' in terms of a and b
        return new long[]{g, x, y};                         // the same g, new coefficients
    }

    public static void main(String[] args) {  // the program starts here
        long a = 252, b = 105;                              // the dry-run pair
        System.out.println("a b a%b");                      // table header
        long x = a, y = b;                                  // copies to walk with
        while (y != 0) {                                    // the same loop as gcd(), printing each row
            System.out.println(x + " " + y + " " + (x % y)); // one step of Euclid
            long r = x % y; x = y; y = r;                   // shift
        }
        System.out.println("gcd = " + gcd(a, b) + ", lcm = " + lcm(a, b)); // 21 and 1260
        long[] e = extGcd(a, b);                            // coefficients
        System.out.println(a + "*" + e[1] + " + " + b + "*" + e[2] + " = " + (a * e[1] + b * e[2])); // check: equals 21

        long big1 = 1_000_000_007L * 5, big2 = 999_999_937L * 5; // two big numbers sharing the factor 5
        System.out.println("lcm(divide first) = " + lcm(big1, big2)); // correct
        System.out.println("a*b/gcd overflows = " + (big1 * big2 / gcd(big1, big2))); // big1*big2 passes 9.2e18: garbage
        System.out.println("gcd(0, 5) = " + gcd(0, 5) + ", gcd(-12, 18) = " + gcd(-12, 18) + ", gcd(0, 0) = " + gcd(0, 0)); // edge cases
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
a b a%b
252 105 42
105 42 21
42 21 0
gcd = 21, lcm = 1260
252*-2 + 105*5 = 21
lcm(divide first) = 4999999719999997795
a*b/gcd overflows = 1310650905258087471
gcd(0, 5) = 5, gcd(-12, 18) = 6, gcd(0, 0) = 0
```
- **Time:** O(log min(a, b)) for gcd, lcm and extended Euclid. **Space:** O(1) for the loop; O(log) stack frames for the recursive `extGcd`.
- The overflow line is the lesson: `big1 * big2` passed 9.2 × 10¹⁸ and wrapped, so dividing afterwards gave nonsense. `a / g * b` never builds the huge product.
- **Edge cases:** gcd(0, 5) = 5 (everything divides 0), gcd(0, 0) = 0 by convention, and signs are ignored (gcd(−12, 18) = 6). In Java, `%` keeps the sign of the left number, so take `Math.abs` first or the loop can return a negative "gcd".
- **Integer.MIN_VALUE trap:** `Math.abs(Long.MIN_VALUE)` is still negative. If inputs can be exactly −2⁶³, use `BigInteger` or reject them.

## 4. Primes: trial division, the sieve, and factorising
> **In one line:** to test one number, try divisors up to √n; to find **all** primes up to n, cross out multiples in a table (the sieve).
>
> **Picture:** a classroom with seats numbered 2 to 30. The first standing child, 2, tells every second child after them to sit down. The next child still standing, 3, tells every third child to sit. Keep going. Whoever is still standing at the end is prime.

**Trial division (one number):** if n = a × b with a ≤ b, then a ≤ √n. So if no number from 2 to √n divides n, then n is prime. That's O(√n): about 31,623 checks for n = 10⁹. Write the loop as `d * d <= n` (with `long d`), not `d <= Math.sqrt(n)`, so no floating-point rounding can sneak in.

**Sieve of Eratosthenes (all numbers up to n):**
1. Mark every number 2..n as "maybe prime".
2. For p = 2, 3, 4, ... while p·p ≤ n: if p is still unmarked it is prime, so cross out p·p, p·p + p, p·p + 2p, ...
3. Every number left unmarked is prime.

Why start at p·p? Smaller multiples such as 2p and 3p were already crossed out by 2 and 3. Why stop at √n? Any composite number ≤ n has a factor ≤ √n, so it's already crossed out.

**Dry run, n = 30** (✗ = crossed out in that round):

| p | Crosses out | Still standing afterwards |
|---|---|---|
| 2 | 4 6 8 10 12 14 16 18 20 22 24 26 28 30 | 2 3 5 7 9 11 13 15 17 19 21 23 25 27 29 |
| 3 | 9 15 21 27 (12, 18, 24, 30 are already out) | 2 3 5 7 11 13 17 19 23 25 29 |
| 5 | 25 (5 × 5; 10, 15, 20 are already out) | 2 3 5 7 11 13 17 19 23 29 |
| 6 | stop: 6 × 6 = 36 > 30 | those 10 numbers are the primes |

**Smallest-prime-factor (SPF) sieve:** store, for every x, its smallest prime factor. Then factorising x is "divide by spf[x], repeat", which takes at most log₂ x steps. It's the right tool when you must factorise **many** numbers.

`Sieve.java`: the sieve, a count up to 10⁷, and factorising with an SPF table.
```java
import java.util.*;                                         // ArrayList, List

public class Sieve {                                        // sieve of Eratosthenes and smallest-prime-factor sieve
    static boolean[] sieve(int n) {                         // isComposite[i] for 0..n
        boolean[] composite = new boolean[n + 1];           // false = "still might be prime"
        composite[0] = true;                                // 0 is not prime
        if (n >= 1) composite[1] = true;                    // 1 is not prime
        for (int p = 2; (long) p * p <= n; p++) {           // only primes up to sqrt(n) need to cross out
            if (composite[p]) continue;                     // p was crossed out: not prime, skip
            for (int m = p * p; m <= n; m += p) composite[m] = true; // start at p*p: smaller multiples are done already
        }
        return composite;                                   // index i is prime when composite[i] is false
    }

    static int[] spf(int n) {                               // smallest prime factor of every number 2..n
        int[] s = new int[n + 1];                           // 0 = not set yet
        for (int i = 2; i <= n; i++) {                      // every number
            if (s[i] != 0) continue;                        // already has a smaller prime factor
            for (int m = i; m <= n; m += i)                 // i is prime: mark its multiples
                if (s[m] == 0) s[m] = i;                    // the FIRST prime to reach m is its smallest factor
        }
        return s;                                           // factorise any x <= n in O(log x)
    }

    static List<Integer> factor(int x, int[] s) {           // prime factors using the spf table
        List<Integer> out = new ArrayList<>();              // e.g. 360 -> 2 2 2 3 3 5
        while (x > 1) { out.add(s[x]); x /= s[x]; }         // peel off the smallest factor each time
        return out;                                         // at most log2(x) factors
    }

    public static void main(String[] args) {  // the program starts here
        boolean[] c = sieve(30);                            // the dry-run size
        StringBuilder primes = new StringBuilder();         // collect primes up to 30
        for (int i = 0; i <= 30; i++) if (!c[i]) primes.append(i).append(' '); // not crossed out = prime
        System.out.println("primes <= 30: " + primes.toString().trim());  // the dry-run list

        int n = 10_000_000;                                 // ten million
        long t0 = System.nanoTime();                        // clock
        boolean[] big = sieve(n);                           // O(n log log n)
        int count = 0, last = 0;                            // how many primes, and the largest
        for (int i = 2; i <= n; i++) if (!big[i]) { count++; last = i; } // count them
        long ms = (System.nanoTime() - t0) / 1_000_000;     // elapsed milliseconds
        System.out.println("primes <= 10^7: " + count + ", largest " + last + ", under 1 s: " + (ms < 1000));  // count, largest, and a speed check

        int[] s = spf(1000);                                // smallest prime factors up to 1000
        System.out.println("360 = " + factor(360, s) + ", 997 = " + factor(997, s) + ", 1000 = " + factor(1000, s));  // a composite, a prime, a power of 10
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
primes <= 30: 2 3 5 7 11 13 17 19 23 29
primes <= 10^7: 664579, largest 9999991, under 1 s: true
360 = [2, 2, 2, 3, 3, 5], 997 = [997], 1000 = [2, 2, 2, 5, 5, 5]
```
- **Time:** the sieve is O(n log log n), which is close to O(n): crossing out does n/2 + n/3 + n/5 + ... steps, and that sum grows like n · log log n. The SPF sieve is O(n log log n) too. **Space:** n + 1 booleans (10 MB for 10⁷) or n + 1 ints (40 MB for 10⁷).
- **Overflow trap:** `p * p` overflows `int` when p > 46,340. The loop guard uses `(long) p * p <= n`, and the inner loop only starts once p·p ≤ n, so `m += p` stays below n + p, which is safe for n ≤ 10⁷. For n near `Integer.MAX_VALUE`, use `long m`.
- **Memory:** a `boolean[]` uses one **byte** per entry. For n = 10⁹ that's 1 GB, too much. Use a `BitSet` (1 bit per entry), sieve only odd numbers, or use a **segmented sieve** (sieve one block of the range at a time).
- **Edge cases:** n = 0 or 1 means there are no primes; 2 is prime; the sieve array needs size n + 1 so that index n exists.

## 5. Modular arithmetic: clock maths
> **In one line:** to keep a huge answer small, take `% m` after **every** `+`, `−` and `×`; the final remainder comes out the same.
>
> **Picture:** a 12-hour clock. 9 o'clock plus 5 hours is 2 o'clock, not 14. You never need to know how many full days went by, only where the hand points.

**The rules** (m is the modulus, usually 10⁹ + 7):

| Operation | Safe form | Why |
|---|---|---|
| Add | `(a + b) % m` | Each of a, b < m, so the sum < 2m fits easily |
| Subtract | `((a - b) % m + m) % m` | Java's `%` can be **negative**; adding m fixes it |
| Multiply | `a * b % m` with **long** a, b | (10⁹)² = 10¹⁸ < 9.2 × 10¹⁸ fits in a long, but not in an int |
| Divide | `a * inverse(b) % m` | `(a / b) % m` is **wrong**; division needs the modular inverse (section 6) |
| Power | `power(a, e, m)` | Fast power, section 6 |

**Why 10⁹ + 7?** It is prime (so every non-zero number has an inverse), it is just under 2³⁰ (so the sum of two values fits in an int), and the product of two values fits in a long.

**Java's `%` is a remainder, not a mathematical mod:** `-7 % 3` is `-1`, because the sign follows the left number. `Math.floorMod(-7, 3)` is `2`. This matters for hashing negative numbers into buckets, for circular arrays (`(i - 1) % n` when i = 0), and for any subtraction under a mod.

**Dry run, (5 − 8) mod 7:** 5 − 8 = −3. In Java, `-3 % 7` is −3, which is wrong as an index. Then −3 + 7 = 4, and `4 % 7` = 4. **Answer: 4.** (Check: 4 + 8 = 12 ≡ 5 mod 7. ✓)

## 6. Fast power, modular inverse, and nCr mod p
> **In one line:** aᵇ comes from squaring: a, a², a⁴, a⁸, ... multiplied together wherever b's binary form has a 1. That takes log₂ b steps instead of b.
>
> **Picture:** paying ₹13 with coins worth 1, 2, 4 and 8. You hand over 8 + 4 + 1, because 13 = 1101 in binary. Fast power does the same with a¹, a⁴ and a⁸.

**Dry run, 3¹³ mod 1000** (13 = binary 1101, read from the lowest bit):

| exp | lowest bit | result (after this step) | base (before squaring) |
|---|---|---|---|
| 13 | 1 → multiply | 1 × 3 = **3** | 3 = 3¹ |
| 6 | 0 → skip | 3 | 9 = 3² |
| 3 | 1 → multiply | 3 × 81 = **243** | 81 = 3⁴ |
| 1 | 1 → multiply | 243 × 561 mod 1000 = **323** | 561 = 3⁸ mod 1000 (6561) |

So 3¹³ mod 1000 = 323, and indeed 3¹³ = 1,594,323.

**Modular inverse:** the inverse x of a satisfies a·x ≡ 1 (mod m), and it exists **only when gcd(a, m) = 1**.
- If m is **prime**, then by **Fermat's little theorem** (aᵖ⁻¹ ≡ 1 mod p for any a not divisible by p), the inverse is `a^(p−2) mod p`. That's one fast power.
- If m is **not** prime, use extended Euclid: solve a·x + m·y = 1, and x mod m is the inverse.
- 0 never has an inverse, and neither does any a that shares a factor with m (for example, 2 mod 10).

**nCr mod p** (the number of ways to choose r items from n): precompute `fact[i] = i! mod p`, then `invFact[n] = inverse(fact[n])`, then walk down with `invFact[i-1] = invFact[i] * i`. Each query is `fact[n] * invFact[r] % p * invFact[n-r] % p` in O(1). Check r < 0 or r > n first (the answer is 0).

`ModMath.java`: the fast-power dry run printed by the program itself, the negative-mod and int-overflow traps, inverses, and nCr mod p.
```java
public class ModMath {                                      // modular arithmetic toolkit
    static final long MOD = 1_000_000_007L;                 // a prime, so every non-zero number has an inverse

    static long power(long base, long exp, long mod) {      // base^exp % mod by repeated squaring
        long result = 1 % mod;                              // "1 % mod" handles mod = 1 (answer 0)
        base %= mod;                                        // shrink the base first
        if (base < 0) base += mod;                          // a negative base becomes its positive twin
        while (exp > 0) {                                   // look at the bits of exp, lowest first
            if ((exp & 1) == 1) result = result * base % mod; // this bit is on: multiply it in
            base = base * base % mod;                       // base, base^2, base^4, base^8 ...
            exp >>= 1;                                      // next bit
        }
        return result;                                      // O(log exp) multiplications
    }

    static long inverse(long a) { return power(a, MOD - 2, MOD); } // Fermat: a^(p-2) is 1/a mod a prime p

    public static void main(String[] args) {  // the program starts here
        System.out.println("exp  bit  result  base");       // dry-run header for 3^13 mod 1000
        long base = 3, exp = 13, result = 1, mod = 1000;    // 13 = binary 1101
        while (exp > 0) {                                   // same loop as power(), printing each step
            long bit = exp & 1;                             // current lowest bit
            if (bit == 1) result = result * base % mod;     // multiply in when the bit is 1
            System.out.println(exp + "  " + bit + "  " + result + "  " + base); // one row
            base = base * base % mod; exp >>= 1;            // square and shift
        }
        System.out.println("3^13 mod 1000 = " + power(3, 13, 1000) + " (3^13 = 1594323)"); // 323

        System.out.println(-7 % 3 + " vs " + Math.floorMod(-7, 3) + " vs " + ((-7 % 3) + 3) % 3); // -1 vs 2 vs 2
        long a = 999_999_999L, b = 999_999_999L;            // two numbers just under MOD
        System.out.println("long product % MOD = " + (a * b % MOD)); // fits: about 10^18 < 9.2 * 10^18
        int ia = 999_999_999, ib = 999_999_999;             // the same numbers as ints
        System.out.println("int product % MOD = " + (ia * ib % MOD) + "  <- wrong, int overflowed first"); // garbage

        long inv2 = inverse(2);                             // 1/2 mod p
        System.out.println("inverse of 2 = " + inv2 + ", check 2*inv2 % MOD = " + (2 * inv2 % MOD)); // 500000004, 1
        System.out.println("(10 / 4) mod p via inverse = " + 10 * inverse(4) % MOD + " (not 2: 10/4 is not a whole number)"); // 10 * 4^-1

        int n = 1000; long[] fact = new long[n + 1], inv = new long[n + 1]; // factorials and their inverses
        fact[0] = 1;                                        // 0! = 1
        for (int i = 1; i <= n; i++) fact[i] = fact[i - 1] * i % MOD; // i! mod p
        inv[n] = inverse(fact[n]);                          // one Fermat call for the biggest
        for (int i = n; i > 0; i--) inv[i - 1] = inv[i] * i % MOD; // 1/(i-1)! = 1/i! * i, walking down
        long c = fact[1000] * inv[500] % MOD * inv[500] % MOD; // C(1000, 500) mod p
        System.out.println("C(1000, 500) mod p = " + c);   // checked against BigInteger in Day41Inside
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
exp  bit  result  base
13  1  3  3
6  0  3  9
3  1  243  81
1  1  323  561
3^13 mod 1000 = 323 (3^13 = 1594323)
-1 vs 2 vs 2
long product % MOD = 64
int product % MOD = 808348673  <- wrong, int overflowed first
inverse of 2 = 500000004, check 2*inv2 % MOD = 1
(10 / 4) mod p via inverse = 500000006 (not 2: 10/4 is not a whole number)
C(1000, 500) mod p = 159835829
```
- **Time:** fast power is O(log exp); inverse is O(log p); factorial tables are O(n) to build and O(1) per nCr. **Space:** O(1) for power and O(n) for the tables.
- `1 % mod` as the starting result handles mod = 1, where every answer must be 0.
- The int line shows the most common contest bug: `ia * ib` overflowed **before** `% MOD` ran. Make at least one operand a `long` (`(long) ia * ib % MOD`).
- `10 * inverse(4) % MOD` is not 2, because 10/4 isn't a whole number. Modular division gives the number x with 4·x ≡ 10, which is a different idea from ordinary division.

## 7. Small number tools interviewers like
> **In one line:** a few one-liners that save you from loops and overflow.
>
> **Picture:** the shortcut keys on a keyboard. You can do everything without them, but they're faster and you make fewer mistakes.

| Task | Code | Trap it avoids |
|---|---|---|
| Sum 1..n | `(long) n * (n + 1) / 2` | int overflow from n = 46,341: the product n·(n + 1) passes 2³¹ − 1 before the division (the sum itself would fit until n = 65,535) |
| Count digits of n > 0 | `String.valueOf(n).length()` or loop `/10` | `Math.log10(0)` is −∞; n = 0 has 1 digit |
| Is n a power of two? | `n > 0 && (n & (n - 1)) == 0` | 0 and negatives |
| Integer square root | binary search, or `Math.sqrt` then adjust ±1 | `(long) Math.sqrt(n)` can be off by one near 10¹⁸ |
| Ceiling division a/b (a, b > 0) | `(a + b - 1) / b` or `Math.ceilDiv` (Java 18) | `(int) Math.ceil(a / b)` does int division first |
| Average without overflow | `lo + (hi - lo) / 2` | `(lo + hi) / 2` overflows |
| Reverse digits | loop `% 10` and `/ 10` in a long | the reverse of 1,999,999,999 doesn't fit in an int |
| Number of divisors | loop d up to √n; count d and n/d | counting d = √n twice for perfect squares |

### Inclusion–exclusion: counting "divisible by at least one"
> **In one line:** add the single sets, subtract the pairs you counted twice, add back the triples, and so on.
>
> **Picture:** counting guests who like tea or coffee. Add the tea fans and the coffee fans, then subtract the people who like both, because they raised their hand twice.

**New word: inclusion–exclusion.** A counting rule for a union of sets: |A ∪ B| = |A| + |B| − |A ∩ B|. With more sets, subsets of odd size are added and subsets of even size are subtracted.

For "how many numbers in 1..n are divisible by 2, 3 or 5", the multiples of several distinct primes are exactly the multiples of their product, so each subset contributes n / product.

| Subset | Product | n / product (n = 30) | Sign | Running total |
|---|---|---|---|---|
| {2} | 2 | 15 | + | 15 |
| {3} | 3 | 10 | + | 25 |
| {5} | 5 | 6 | + | 31 |
| {2, 3} | 6 | 5 | − | 26 |
| {2, 5} | 10 | 3 | − | 23 |
| {3, 5} | 15 | 2 | − | 21 |
| {2, 3, 5} | 30 | 1 | + | **22** |

```java
public class IncExc {  // the whole program: IncExc
    static long countDivisibleByAny(long n, long[] primes) {  // numbers in 1..n divisible by at least one prime
        int k = primes.length;                                  // number of primes (keep k <= about 20)
        long total = 0;                                         // the inclusion-exclusion sum
        for (int mask = 1; mask < (1 << k); mask++) {           // every non-empty subset as a bitmask (Day 35)
            long prod = 1;                                      // product of the chosen primes
            boolean tooBig = false;                             // true once the product passes n
            for (int i = 0; i < k; i++) {                       // look at each bit of the mask
                if ((mask >> i & 1) == 0) continue;             // prime i is not in this subset
                if (prod > n / primes[i]) { tooBig = true; break; } // prod * p > n: check BEFORE multiplying, so no overflow
                prod *= primes[i];                              // safe: the product stays <= n
            }
            if (tooBig) continue;                               // n / prod would be 0 anyway
            long term = n / prod;                               // how many multiples of prod are in 1..n
            total += (Integer.bitCount(mask) % 2 == 1) ? term : -term; // odd subset: add, even subset: subtract
        }
        return total;                                           // the size of the union
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(countDivisibleByAny(30, new long[]{2, 3, 5}));  // 22, as in the table
        System.out.println(countDivisibleByAny(1_000_000_000_000_000_000L, new long[]{2, 3, 5, 7, 11, 13, 17, 19, 23, 29})); // 842052776898047765
        System.out.println(30 - countDivisibleByAny(30, new long[]{2, 3, 5})); // 8 numbers divisible by none (the complement)
    }
}
```

- **Gotcha: the numbers are not prime.** For {4, 6}, the common multiples are the multiples of lcm(4, 6) = 12, not 24. Use the lcm of the subset (with the same overflow check) instead of the product.
- **Gotcha: overflow.** Multiplying first and checking afterwards is too late: the product may already have wrapped around to a small or negative number. Check `prod > n / p` first.
- **Gotcha: 2ᵏ subsets.** Fine for k ≤ 20. For larger k, a DFS that stops as soon as the product passes n visits far fewer subsets.
- Practise it in [Mock Interview 4, problem 3](revision/mock-interview-4.md).

### Legendre's formula: how many times p divides n!
> **In one line:** count the multiples of p, then of p², then of p³, and add them up.
>
> **Picture:** collecting stickers. Every multiple of 5 gives you one sticker, every multiple of 25 gives you a second one, every multiple of 125 a third.

**New word: Legendre's formula.** The exponent of a prime p in n! is ⌊n/p⌋ + ⌊n/p²⌋ + ⌊n/p³⌋ + … (the terms become 0 once pⁱ > n).

Dry run: how many zeros does 100! end with? Each zero needs a 2 and a 5, and 5s are scarcer than 2s, so count the 5s.

| Step | n after `n /= 5` | Added | Running total |
|---|---|---|---|
| 1 | 20 (multiples of 5) | 20 | 20 |
| 2 | 4 (multiples of 25) | 4 | 24 |
| 3 | 0 (multiples of 125) | 0 | **24** |

```java
public class Legendre {  // the whole program: Legendre
    static long exponentInFactorial(long n, long p) {   // how many times prime p divides n!
        long v = 0;                                     // running total
        while (n > 0) {                                 // stop when no multiples are left
            n /= p;                                     // multiples of p, then p^2, ... (dividing n avoids computing p^i, which could overflow)
            v += n;                                     // each one adds one more factor p
        }
        return v;                                       // the exponent of p in n!
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(exponentInFactorial(100, 5));                    // 24 trailing zeros in 100!
        System.out.println(exponentInFactorial(1_000_000_000_000_000_000L, 5)); // 249999999999999995, no overflow
        System.out.println(exponentInFactorial(10, 2) / 4);                 // 2: 10! ends with 2 zeros in base 16 = 2^4
    }
}
```

- **Gotcha: computing pⁱ.** A loop `for (long q = p; q <= n; q *= p)` overflows when n is near 10¹⁸ (q·p wraps around and the loop may never stop). Dividing n instead is always safe.
- **Gotcha: other bases.** For base b = Π pᵉ, the answer is the minimum over b's primes of ⌊v_p(n!) / e⌋. For b = 12 = 2²·3 you must check both primes. Practise it in [Mock Interview 4, problem 10](revision/mock-interview-4.md).

## 8. How it works inside: `BigInteger.gcd`, `modPow`, `modInverse`, `isProbablePrime`, `Math.floorMod`, `Math.multiplyExact`
> **In one line:** the JDK uses the same ideas (Euclid, square-and-multiply, Miller–Rabin) on arbitrarily large numbers.
>
> **Picture:** the same recipe cooked in a bigger pot. `BigInteger` stores a number as an array of 32-bit "digits", so it never overflows, but every operation costs more.

| API | What it does inside | Cost |
|---|---|---|
| `BigInteger.gcd(b)` | A mix of Euclid and **binary GCD** (Stein's algorithm: strip common factors of 2, then repeatedly subtract odd numbers, using only shifts and subtraction) | O(n²) in the number of 32-bit words |
| `BigInteger.modPow(e, m)` | Square-and-multiply, like our `power`, but with sliding windows (several bits at a time) and Montgomery multiplication (a trick that avoids slow division) for odd m | about O(log e) big multiplications |
| `BigInteger.modInverse(m)` | Extended Euclid; throws `ArithmeticException` if gcd ≠ 1 | O(n²) |
| `BigInteger.isProbablePrime(c)` | **Miller–Rabin**: random tests that a composite fails with probability ≥ 3/4 each time, so a "false" is certain and a "true" is wrong with chance ≤ 2⁻ᶜ (plus a Lucas test for big numbers) | about c fast powers |
| `Math.floorMod(a, b)` | `a - floorDiv(a, b) * b`: the result takes b's sign | O(1) |
| `Math.multiplyExact(a, b)` | Multiplies, then (when either number is big) divides back to check, with a special case for `Long.MIN_VALUE × −1`; throws `ArithmeticException` on overflow. The JIT usually swaps this for the CPU's overflow flag | O(1) |

`Day41Inside.java`: our gcd (Euclid **and** binary GCD), fast power, Fermat inverse and trial-division primality, each checked against `BigInteger` on 100,000 random inputs.
```java
import java.math.BigInteger;                                // exact big-number maths from the JDK
import java.util.Random;                                    // random test values

public class Day41Inside {                                  // our versions vs the JDK's BigInteger and Math helpers
    static long gcd(long a, long b) { while (b != 0) { long r = a % b; a = b; b = r; } return Math.abs(a); } // Euclid

    static long binaryGcd(long a, long b) {                 // Stein's algorithm: only shifts and subtraction
        a = Math.abs(a); b = Math.abs(b);                   // work with non-negative numbers
        if (a == 0) return b;                               // gcd(0, b) = b
        if (b == 0) return a;                               // gcd(a, 0) = a
        int shift = Long.numberOfTrailingZeros(a | b);      // common factors of 2
        a >>= Long.numberOfTrailingZeros(a);                // make a odd
        while (b != 0) {                                    // until b runs out
            b >>= Long.numberOfTrailingZeros(b);            // make b odd
            if (a > b) { long t = a; a = b; b = t; }        // keep a <= b
            b -= a;                                         // odd - odd = even, and gcd is unchanged
        }
        return a << shift;                                  // put the common 2s back
    }

    static long power(long b, long e, long m) {             // fast modular power
        long r = 1 % m; b %= m; if (b < 0) b += m;          // safe start
        while (e > 0) { if ((e & 1) == 1) r = r * b % m; b = b * b % m; e >>= 1; } // square and multiply
        return r;                                           // b^e mod m
    }

    static boolean isPrime(long n) {                        // trial division up to sqrt(n)
        if (n < 2) return false;                            // 0 and 1 are not prime
        for (long d = 2; d * d <= n; d++) if (n % d == 0) return false; // found a divisor
        return true;                                        // no divisor up to sqrt(n)
    }

    public static void main(String[] args) {  // the program starts here
        Random rnd = new Random(41);                        // fixed seed
        long M = 1_000_000_007L;                            // the usual prime modulus
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 100_000; t++) {                 // random checks
            long a = rnd.nextLong() % 1_000_000_000_000L, b = rnd.nextLong() % 1_000_000_000_000L; // up to 10^12, any sign
            long jdk = BigInteger.valueOf(a).gcd(BigInteger.valueOf(b)).longValue(); // the JDK's gcd
            if (gcd(a, b) != jdk || binaryGcd(a, b) != jdk) bad++; // both of ours must match
            long base = rnd.nextLong() % M, exp = rnd.nextLong() & Long.MAX_VALUE; // any base, a huge exponent
            long jdkPow = BigInteger.valueOf(base).modPow(BigInteger.valueOf(exp), BigInteger.valueOf(M)).longValue(); // JDK
            if (power(base, exp, M) != jdkPow) bad++;       // fast power must match
            long x = 1 + Math.floorMod(rnd.nextLong(), M - 1); // a non-zero value mod M
            if (power(x, M - 2, M) != BigInteger.valueOf(x).modInverse(BigInteger.valueOf(M)).longValue()) bad++; // Fermat inverse
            long n = rnd.nextInt(2_000_000);                // a number for the prime test
            if (isPrime(n) != BigInteger.valueOf(n).isProbablePrime(30)) bad++; // trial division vs Miller-Rabin
        }
        System.out.println("mismatches: " + bad);           // expect 0

        BigInteger exact = BigInteger.ONE;                  // C(1000, 500) exactly, as a huge number
        for (int i = 0; i < 500; i++) exact = exact.multiply(BigInteger.valueOf(1000 - i)).divide(BigInteger.valueOf(i + 1)); // stays whole each step
        System.out.println("C(1000,500) has " + exact.toString().length() + " digits; mod p = " + exact.mod(BigInteger.valueOf(M))); // 159835829

        System.out.println(Math.floorMod(-7, 3) + " " + Math.floorMod(-7L, 3L) + " " + Math.floorDiv(-7, 2)); // 2 2 -4
        try { Math.multiplyExact(3_037_000_500L, 3_037_000_500L); } catch (ArithmeticException e) { System.out.println("multiplyExact: " + e.getMessage()); } // just over 2^63
        System.out.println("isProbablePrime(1_000_000_007) = " + BigInteger.valueOf(M).isProbablePrime(30)); // true
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
mismatches: 0
C(1000,500) has 300 digits; mod p = 159835829
2 2 -4
multiplyExact: long overflow
isProbablePrime(1_000_000_007) = true
```
- Binary GCD gives the same answers as Euclid using only shifts and subtraction, which is useful on hardware where division is slow.
- `C(1000, 500)` has 300 digits; `BigInteger` gives the same remainder as the factorial-table method in `ModMath` (159835829). Use BigInteger to **check** small cases, and modular arithmetic for speed.
- `Math.multiplyExact` throws instead of silently wrapping. That's the safe choice when overflow would be a bug rather than an expected wrap.

## 9. Complexity summary
> **In one line:** how much time and memory each number maths operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Task | Time | Space |
|---|---|---|
| gcd(a, b), lcm, extended Euclid | O(log min(a, b)) | O(1) loop / O(log) recursion |
| Trial-division prime test | O(√n) | O(1) |
| Sieve of Eratosthenes up to n | O(n log log n) | O(n) |
| SPF sieve, then factorise x | O(n log log n) build, O(log x) per query | O(n) |
| Fast power aᵇ mod m | O(log b) | O(1) |
| Modular inverse (Fermat or ext. Euclid) | O(log m) | O(1) |
| nCr mod p with factorial tables | O(n) build, O(1) per query | O(n) |
| Count divisors of n | O(√n) | O(1) |
| Inclusion–exclusion over k primes | O(2ᵏ · k) | O(k) |
| Legendre exponent of p in n! | O(log n / log p) | O(1) |

## 10. Common mistakes
> **In one line:** the bugs people really make with number maths, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Overflow before `%`:** `int a, b; a * b % MOD` multiplies in int first. Fix: `(long) a * b % MOD`.
2. **Negative remainder:** `(a - b) % MOD` can be negative. Fix: `((a - b) % MOD + MOD) % MOD`, or `Math.floorMod`.
3. **Dividing under a mod:** `(a / b) % MOD` is wrong once a was reduced mod MOD. Fix: multiply by the inverse.
4. **LCM overflow:** `a * b / gcd`. Fix: `a / gcd * b`.
5. **Treating 1 as prime**, or forgetting that 2 is prime. Sieve arrays must mark 0 and 1 as not prime.
6. **`i * i` overflow in loop guards** (`i * i <= n` with int i near 46,341). Use `long i`, or `i <= n / i`.
7. **`Math.sqrt` for exact integer roots:** for n near 10¹⁸, a double is not exact. Adjust ±1 or use binary search.
8. **`Math.pow` for whole-number powers:** it returns a double, which is inexact above 2⁵³ (Day 3). Use fast power.
9. **Forgetting r > n or r < 0 in nCr**, which should give 0, not an exception or garbage.
10. **Inverse that doesn't exist:** a ≡ 0 (mod p), or a non-prime modulus where gcd(a, m) ≠ 1.

## 11. Every-corner checklist (run through this before you say "done")
> **In one line:** run through these corners (0, 1, negatives, overflow, a non-prime modulus) before you say "done".
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Zero** | gcd(0, x) = x; lcm(0, x) = 0; 0 has no inverse; 0⁰ = 1 by convention in code | `power(0, 0, m)` returns 1 |
| **One** | 1 is not prime; anything mod 1 = 0; 1 is its own inverse | `power(5, 3, 1)` must be 0 |
| **Negatives** | Java `%` keeps the left sign; gcd ignores signs | `Math.floorMod(-7, 3) = 2` |
| **MIN_VALUE** | `Math.abs(Integer.MIN_VALUE)` stays negative | reject it, or use long/BigInteger |
| **Overflow** | every `*` before `%` in long; sums of many values in long | (10⁹ + 6)² fits in a long, not in an int |
| **Big exponents** | b up to 10¹⁸ means loop over bits, never b times | fast power |
| **Off-by-one** | sieve size n + 1; loop `p * p <= n` (not `<`) | n = 25 must cross out 25 |
| **Perfect squares** | divisor counting must not count √n twice | 36 has 9 divisors |
| **Duplicates** | factorisation repeats primes (360 = 2·2·2·3·3·5) | count exponents, not distinct primes, when asked |
| **Memory** | `boolean[10⁹]` is 1 GB | BitSet, odd-only, or segmented sieve |
| **Floating point** | never compare doubles with `==`; avoid `Math.sqrt`/`pow` for exact integers | `(long) Math.sqrt(999999999999999999L)` |

### More corners (checked in the runnable sections below)
- **Slowest Euclid:** neighbouring Fibonacci numbers; still only 43 steps for numbers near 10⁹ (14b, trace 1).
- **LCM order:** multiplying first was wrong in 993 of 1000 pairs whose LCM fits; dividing first never was (14b, trace 2).
- **`p * p` in an int:** 46341² wraps to a negative number (14b, trace 3).
- **Negative `%`:** negative in 465 of 1000 random subtractions; `+ m` then `% m` fixes it (14b, trace 4).
- **Fermat needs a prime modulus:** with m = 10 it gives wrong inverses; extended Euclid gives 3⁻¹ = 7 (14b, trace 6).
- **Overflow checks:** `multiplyHigh == 0` misses 3,037,000,500², and divide-back misses `MIN_VALUE × −1` (14b, trace 8).
- **`(long) Math.sqrt(999999999999999999)`** is 10⁹, one too big (14c).

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about number maths, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why does Euclid's algorithm terminate quickly?** The remainder is smaller than b, and every two steps the larger number at least halves, so it takes O(log min(a, b)) steps. The worst case is consecutive Fibonacci numbers.
2. **Sieve or trial division?** Testing one or a few numbers: trial division, O(√n) each (or Miller–Rabin for 64-bit numbers). Testing all numbers up to n, or many queries ≤ n: the sieve.
3. **Why is the sieve O(n log log n)?** Each prime p crosses out about n/p numbers, and the sum of 1/p over primes ≤ n grows like log log n.
4. **Why take mod after every multiplication instead of once at the end?** The intermediate value overflows long long before the end. Mod is compatible with + and ×, so reducing early doesn't change the final remainder.
5. **How do you compute a/b mod p?** a · b^(p−2) mod p (Fermat) when p is prime and b ≢ 0. Otherwise use extended Euclid, and only if gcd(b, m) = 1.
6. **What's the complexity of fast power, and why?** O(log b): each step halves the exponent, and the number of steps equals the number of bits in b.
7. **How do you find the prime factors of 10⁶ numbers, each ≤ 10⁷?** Build an SPF sieve once, then divide by spf[x] repeatedly: O(log x) per number.
8. **How do you count primes up to 10¹⁰?** A full sieve won't fit in memory. A segmented sieve does: first sieve the primes up to 10⁵ (√10¹⁰), then sieve each block of, say, 10⁶ numbers with them.
9. **What's the difference between `%` and `Math.floorMod` in Java?** `%` takes the sign of the dividend (the left side); `floorMod` takes the sign of the divisor, so it is always in 0..m − 1 for m > 0.
10. **How do you check that a·b overflows a long?** `Math.multiplyExact` throws; or test `a != 0 && (a * b) / a != b` (it misses `Long.MIN_VALUE × −1`, so check that pair separately); or, for non-negative values, `Math.multiplyHigh(a, b) != 0 || a * b < 0` (the high word alone misses products between 2⁶³ and 2⁶⁴, such as 3,037,000,500²).

11. **What input makes Euclid slowest?** Neighbouring Fibonacci numbers: each step only removes one copy. F(45) and F(44) take 43 steps (14b, trace 1).
12. **Why does a Fermat inverse fail for m = 10?** Fermat's theorem needs a prime modulus. 3⁸ mod 10 = 1, and 3 · 1 is not 1 mod 10; extended Euclid gives the real inverse 7 (14b, trace 6).
13. **How do you check your nCr tables?** Compare them with Pascal's triangle (only additions) for small n, including r = −1 and r = n + 1 (14b, trace 7).
14. **When is `n * (n + 1) / 2` first wrong in `int`?** At n = 46,341, because the product overflows before the division (14b, trace 8).
15. **How do you get an exact integer square root of a long?** Take `(long) Math.sqrt(n)`, then fix it by ±1 using divisions (`r > n / r`) so nothing overflows (14c).

## 13. Scenario-based questions
> **In one line:** real work situations where number maths decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **Two cron jobs run every 6 and every 8 minutes, both starting at midnight. When do they next run together, and how often after that?** Every lcm(6, 8) = 24 minutes: at 00:24, 00:48, and so on. For many jobs, fold: `lcm = lcm(lcm(a, b), c)`, dividing first, and check overflow (use `Math.multiplyExact` or BigInteger) when the periods are large.
2. **A design tool must show 1920 × 1080 as an aspect ratio.** Divide both by gcd(1920, 1080) = 120 to get 16:9. That's O(log) steps and exact, with no floating-point ratios.
3. **A sharding service maps user IDs, some negative from a legacy system, to 16 shards with `id % 16`. Some requests crash with index −3.** Java's `%` keeps the sign. Use `Math.floorMod(id, 16)` (or `id & 15` for a power of two). Add a unit test with negative IDs and `Long.MIN_VALUE`.
4. **A contest-style report needs the number of ways to pick 500 of 1000 servers, modulo 10⁹ + 7, for 10⁵ different (n, r) queries.** Precompute factorials and inverse factorials up to max n once (O(n)), then answer each query in O(1). Return 0 when r < 0 or r > n.
5. **A crypto library needs aᵇ mod m with 2048-bit numbers.** Use `BigInteger.modPow`: square-and-multiply with windowing and Montgomery multiplication. Never compute aᵇ first; it would have billions of digits.
6. **A batch job checks which of 5 million invoice numbers (each ≤ 10⁷) are prime, to build a test fixture.** One sieve up to 10⁷ (about 10 MB as boolean[], 0.1 s), then O(1) lookups. Running trial division 5 million times would be far slower.
7. **A rate limiter's token bucket refills 7 tokens every 3 seconds. How many tokens after t seconds without overflow, if t can reach 10¹⁸?** tokens = (t / 3) × 7 would overflow for large t, so cap first: `min(capacity, ...)`, computed with `Math.multiplyExact` in a try block or with a division check (`t / 3 > capacity / 7` means "full").
8. **A hash function `h = h * 31 + c` is computed mod 2⁶⁴ by letting long wrap, but a teammate wants mod 10⁹ + 7 for a rolling hash (Day 36).** Wrapping mod 2⁶⁴ is free but easy to attack with crafted collisions (Thue–Morse strings break it). A prime modulus with a random base spreads values better. Use `(h * B + c) % MOD` with long h, or two moduli (a double hash) when correctness matters.

9. **"Our scheduler computes the LCM of two job periods and sometimes gets a small or negative number."**
   It multiplies first. Use `a / gcd(a, b) * b`, and `Math.multiplyExact` if even the LCM may not fit (14b, trace 2).
10. **"A ring buffer index `(i - 1) % n` crashes with index −1."**
    Java's `%` keeps the sign. Use `Math.floorMod(i - 1, n)` or `(i - 1 + n) % n` (14b, trace 4).
11. **"Our licence-key check uses `pow(a, m − 2) % m` as an inverse, with m = 10⁶, and fails."**
    Fermat only works for a prime modulus. Use extended Euclid, and check gcd(a, m) = 1 first (14b, trace 6).
12. **"The overflow guard `Math.multiplyHigh(a, b) != 0` let a negative total through."**
    Products between 2⁶³ and 2⁶⁴ have a high word of 0 but do not fit a signed long. Use `Math.multiplyExact` (14b, trace 8).

## 14b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print the number tricks step by step and break the common mistakes on purpose.
>
> **Picture:** doing a sum on paper slowly, line by line, and seeing exactly where a slip changes the answer.

Eight small runs that print Euclid's steps, the sieve's crossings and the mod tricks, and show the section 10 mistakes going wrong on purpose.

```java
import java.math.BigInteger;                                   // exact checks
import java.util.*;                                            // arrays, random

public class Day41Trace {                                      // eight small runs that show the number tools and their traps
    static Random rnd = new Random(4141);                      // fixed seed
    static long gcd(long a, long b) { a = Math.abs(a); b = Math.abs(b); while (b != 0) { long r = a % b; a = b; b = r; } return a; } // Euclid
    static long power(long b, long e, long m) { long r = 1 % m; b %= m; if (b < 0) b += m; while (e > 0) { if ((e & 1) == 1) r = r * b % m; b = b * b % m; e >>= 1; } return r; } // fast power
    static long[] ext(long a, long b) { if (b == 0) return new long[]{a, 1, 0}; long[] r = ext(b, a % b); return new long[]{r[0], r[2], r[1] - (a / b) * r[2]}; } // extended Euclid

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: Euclid's steps on neighbouring Fibonacci numbers (the slowest case)"); // header
        long f1 = 1, f2 = 1; for (int i = 3; i <= 45; i++) { long t = f1 + f2; f1 = f2; f2 = t; } long a = f2, b = f1; int steps = 0; // F(45), F(44)
        long x = a, y = b; while (y != 0) { long r = x % y; x = y; y = r; steps++; } System.out.println("  gcd(" + a + ", " + b + ") = " + x + " after " + steps + " steps (about 1.44 x log2 of the smaller, which is " + (63 - Long.numberOfLeadingZeros(b)) + ")"); // steps stay small
        int maxSteps = 0; for (int t = 0; t < 1000; t++) { long p = 1 + (rnd.nextLong() & Long.MAX_VALUE) % 1_000_000_000_000L, q = 1 + (rnd.nextLong() & Long.MAX_VALUE) % 1_000_000_000_000L; int s = 0; while (q != 0) { long r = p % q; p = q; q = r; s++; } maxSteps = Math.max(maxSteps, s); } // random pairs up to 10^12
        System.out.println("  1000 random pairs up to 10^12: at most " + maxSteps + " steps");  // tiny

        System.out.println("Trace 2: lcm = a / gcd * b vs a * b / gcd");  // header
        int wrongMul = 0, rightDiv = 0; for (int t = 0; t < 1000; t++) { long g = 1 + rnd.nextInt(10_000_000), p = g * (1 + rnd.nextInt(100_000)), q = g * (1 + rnd.nextInt(100_000)); BigInteger exact = BigInteger.valueOf(p).multiply(BigInteger.valueOf(q)).divide(BigInteger.valueOf(gcd(p, q))); // true lcm
            if (exact.bitLength() > 62) continue; if (BigInteger.valueOf(p / gcd(p, q) * q).equals(exact)) rightDiv++; else System.out.println("  unexpected"); if (!BigInteger.valueOf(p * q / gcd(p, q)).equals(exact)) wrongMul++; } // both ways
        System.out.println("  divide first right in " + rightDiv + " pairs whose lcm fits; multiply first wrong in " + wrongMul + " of them"); // counts

        System.out.println("Trace 3: sieve up to 30, and the p * p overflow");  // header
        boolean[] comp = new boolean[31]; for (int p = 2; p * p <= 30; p++) { if (comp[p]) continue; StringBuilder sb = new StringBuilder(); for (int m = p * p; m <= 30; m += p) if (!comp[m]) { comp[m] = true; sb.append(m).append(' '); } System.out.println("  p = " + p + " crosses out: " + sb.toString().trim()); } // only new crossings
        int p46 = 46_341; System.out.println("  int 46341 * 46341 = " + (p46 * p46) + " (negative: the guard p * p <= n would pass forever); (long) gives " + ((long) p46 * p46)); // overflow

        System.out.println("Trace 4: (a - b) % m in Java vs the fixed versions"); // header
        int neg = 0; for (int t = 0; t < 1000; t++) { long p = rnd.nextInt(1000), q = rnd.nextInt(1000), m = 1 + rnd.nextInt(97); long plain = (p - q) % m, fixed = ((p - q) % m + m) % m; if (plain < 0) neg++; if (fixed != Math.floorMod(p - q, m)) System.out.println("  unexpected"); } // compare
        System.out.println("  plain % was negative in " + neg + "/1000 random cases; the +m fix always equals Math.floorMod"); // count
        System.out.println("  (5 - 8) % 7 = " + ((5 - 8) % 7) + ", fixed = " + (((5 - 8) % 7 + 7) % 7));  // the section 5 dry run

        System.out.println("Trace 5: 999999999 * 999999999 % MOD as int and as long"); // header
        long MOD = 1_000_000_007L; int ia = 999_999_999; long okL = (long) ia * ia % MOD, bad = ia * ia % MOD; System.out.println("  long: " + okL + ", int first: " + bad + " (int wrapped before %)"); // the trap
        int over = 0; for (int t = 0; t < 1000; t++) { int u = rnd.nextInt((int) MOD), v = rnd.nextInt((int) MOD); if ((long) u * v % MOD != (u * v) % MOD) over++; } System.out.println("  int product wrong in " + over + "/1000 random pairs below MOD"); // almost always
        System.out.println("  power(5, 3, 1) = " + power(5, 3, 1) + " (1 % m start), power(0, 0, 7) = " + power(0, 0, 7)); // corners

        System.out.println("Trace 6: inverses when the modulus is not prime (m = 10)"); // header
        for (long v : new long[]{3, 7, 9, 2}) { long[] e = ext(v, 10); String ex = e[0] == 1 ? String.valueOf(Math.floorMod(e[1], 10)) : "none (gcd " + e[0] + ")"; long fer = power(v, 8, 10); System.out.println("  " + v + ": extended Euclid " + ex + "; Fermat-style v^(m-2) = " + fer + ", check v*that % 10 = " + (v * fer % 10)); } // Fermat needs a prime

        System.out.println("Trace 7: nCr mod p from factorial tables vs Pascal's triangle"); // header
        int N = 60; long[] fact = new long[N + 1], inv = new long[N + 1]; fact[0] = 1; for (int i = 1; i <= N; i++) fact[i] = fact[i - 1] * i % MOD; inv[N] = power(fact[N], MOD - 2, MOD); for (int i = N; i > 0; i--) inv[i - 1] = inv[i] * i % MOD; // tables
        long[][] pas = new long[N + 1][N + 1]; for (int n = 0; n <= N; n++) { pas[n][0] = 1; for (int r = 1; r <= n; r++) pas[n][r] = (pas[n - 1][r - 1] + pas[n - 1][r]) % MOD; } // additions only
        int agree = 0, total = 0; for (int n = 0; n <= N; n++) for (int r = -1; r <= n + 1; r++) { long tab = (r < 0 || r > n) ? 0 : fact[n] * inv[r] % MOD * inv[n - r] % MOD, pt = (r < 0 || r > n) ? 0 : pas[n][r]; total++; if (tab == pt) agree++; } // includes r = -1 and r = n + 1
        System.out.println("  " + agree + "/" + total + " (n, r) pairs agree, including r = -1 and r = n + 1 (answer 0)"); // count

        System.out.println("Trace 8: overflow thresholds and two overflow checks"); // header
        int firstBad = -1; for (int n = 1; n < 100_000; n++) { int s = n * (n + 1) / 2; if (s != (long) n * (n + 1) / 2) { firstBad = n; break; } } System.out.println("  int n * (n + 1) / 2 is first wrong at n = " + firstBad + " (the product passes 2^31 - 1 before the division)"); // threshold
        long big = 3_037_000_500L; System.out.println("  " + big + "^2: multiplyHigh = " + Math.multiplyHigh(big, big) + " but the low 64 bits read " + (big * big) + " (negative): multiplyHigh == 0 alone misses this"); // high word 0, still overflow
        long mn = Long.MIN_VALUE, m1 = -1, prod = mn * m1; System.out.println("  MIN_VALUE * -1 = " + prod + "; divide-back check (prod / -1 != MIN_VALUE) says " + (prod / m1 != mn ? "overflow" : "fine (missed!)")); // the one case divide-back misses
        try { Math.multiplyExact(mn, m1); } catch (ArithmeticException e) { System.out.println("  Math.multiplyExact(MIN_VALUE, -1): " + e.getMessage()); } // the library catches it
    }
}
```
```text
Trace 1: Euclid's steps on neighbouring Fibonacci numbers (the slowest case)
  gcd(1134903170, 701408733) = 1 after 43 steps (about 1.44 x log2 of the smaller, which is 29)
  1000 random pairs up to 10^12: at most 35 steps
Trace 2: lcm = a / gcd * b vs a * b / gcd
  divide first right in 1000 pairs whose lcm fits; multiply first wrong in 993 of them
Trace 3: sieve up to 30, and the p * p overflow
  p = 2 crosses out: 4 6 8 10 12 14 16 18 20 22 24 26 28 30
  p = 3 crosses out: 9 15 21 27
  p = 5 crosses out: 25
  int 46341 * 46341 = -2147479015 (negative: the guard p * p <= n would pass forever); (long) gives 2147488281
Trace 4: (a - b) % m in Java vs the fixed versions
  plain % was negative in 494/1000 random cases; the +m fix always equals Math.floorMod
  (5 - 8) % 7 = -3, fixed = 4
Trace 5: 999999999 * 999999999 % MOD as int and as long
  long: 64, int first: 808348673 (int wrapped before %)
  int product wrong in 1000/1000 random pairs below MOD
  power(5, 3, 1) = 0 (1 % m start), power(0, 0, 7) = 1
Trace 6: inverses when the modulus is not prime (m = 10)
  3: extended Euclid 7; Fermat-style v^(m-2) = 1, check v*that % 10 = 3
  7: extended Euclid 3; Fermat-style v^(m-2) = 1, check v*that % 10 = 7
  9: extended Euclid 9; Fermat-style v^(m-2) = 1, check v*that % 10 = 9
  2: extended Euclid none (gcd 2); Fermat-style v^(m-2) = 6, check v*that % 10 = 2
Trace 7: nCr mod p from factorial tables vs Pascal's triangle
  2013/2013 (n, r) pairs agree, including r = -1 and r = n + 1 (answer 0)
Trace 8: overflow thresholds and two overflow checks
  int n * (n + 1) / 2 is first wrong at n = 46341 (the product passes 2^31 - 1 before the division)
  3037000500^2: multiplyHigh = 0 but the low 64 bits read -9223372036709301616 (negative): multiplyHigh == 0 alone misses this
  MIN_VALUE * -1 = -9223372036854775808; divide-back check (prod / -1 != MIN_VALUE) says fine (missed!)
  Math.multiplyExact(MIN_VALUE, -1): long overflow
```
**What to notice:**
- Trace 1: even the slowest pair near 10⁹ needs only 43 steps; random pairs up to 10¹² needed at most 35.
- Trace 2: whenever the LCM fits, dividing first is right; multiplying first was wrong 993 times out of 1000.
- Trace 3: each prime starts crossing at p·p, so 3 only adds 9, 15, 21, 27. In an `int`, 46341² is negative.
- Trace 4: `(5 − 8) % 7` is −3 in Java; adding 7 and taking `% 7` again gives 4.
- Trace 5: the `int` product of two numbers below 10⁹ + 7 was wrong in all 1000 random pairs. `1 % m` makes `power(5, 3, 1)` return 0.
- Trace 6: with modulus 10, extended Euclid finds 3⁻¹ = 7 and 7⁻¹ = 3, and says 2 has none; the Fermat formula gives wrong answers.
- Trace 7: factorial tables and Pascal's triangle agree on all 2013 pairs, including the out-of-range ones that must be 0.
- Trace 8: `multiplyHigh` is 0 for 3,037,000,500² although the product does not fit; divide-back misses `MIN_VALUE × −1`; `Math.multiplyExact` catches both.

## 14c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used today, rebuilt in a few lines and checked against the real one 500 times.
>
> **Picture:** opening a calculator to see the few simple parts inside.

Section 8 rebuilt Euclid, binary GCD, fast power, the Fermat inverse and trial division against `BigInteger`. Here are the other built-ins the note and its practice set use, checked against the JDK (or `BigInteger`) on 500 random cases each, including `Long.MIN_VALUE` and `Long.MAX_VALUE`.

```java
import java.math.BigInteger;                                   // exact reference values
import java.util.*;                                            // random

public class Day41Builtins {                                   // other built-ins Day 41 relies on, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(4141);                      // fixed seed
    static long myFloorDiv(long a, long b) { long q = a / b; if ((a % b != 0) && ((a < 0) != (b < 0))) q--; return q; } // round towards minus infinity
    static long myFloorMod(long a, long b) { return a - myFloorDiv(a, b) * b; } // the result takes b's sign
    static long myCeilDiv(long a, long b) { long q = a / b; if ((a % b != 0) && ((a < 0) == (b < 0))) q++; return q; } // round towards plus infinity
    static long myMultiplyHigh(long a, long b) { return BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)).shiftRight(64).longValue(); } // top 64 bits of the 128-bit product
    static boolean fits(long a, long b) { BigInteger p = BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)); return p.bitLength() <= 63; } // does a*b fit in a long?
    static long isqrt(long n) { long r = (long) Math.sqrt((double) n); while (r > 0 && r > n / r) r--; while (r + 1 <= n / (r + 1)) r++; return r; } // Math.sqrt, then fix by ±1 (divisions, so r * r can never overflow)

    static long pick() { switch (rnd.nextInt(4)) { case 0: return rnd.nextInt(41) - 20; case 1: return rnd.nextLong(); case 2: return rnd.nextLong() >> rnd.nextInt(64); default: return rnd.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE; } } // small, huge and extreme values
    static long pickNonZero() { long v; do v = pick(); while (v == 0); return v; } // divisors must not be 0

    public static void main(String[] args) {                   // 500 random cases per built-in
        int fd = 0, fm = 0, cd = 0, me = 0, mh = 0, sq = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            long a = pick(), b = pickNonZero(); if (a == Long.MIN_VALUE && b == -1) b = 7; // MIN_VALUE / -1 overflows in every version, so skip it
            if (Math.floorDiv(a, b) == myFloorDiv(a, b)) fd++; if (Math.floorMod(a, b) == myFloorMod(a, b)) fm++; if (Math.ceilDiv(a, b) == myCeilDiv(a, b)) cd++; // division family
            long x = pick(), y = pick(); boolean threw = false; try { Math.multiplyExact(x, y); } catch (ArithmeticException e) { threw = true; } if (threw == !fits(x, y)) me++; // throws exactly when it does not fit
            if (Math.multiplyHigh(x, y) == myMultiplyHigh(x, y)) mh++; // high word
            long n = rnd.nextInt(5) == 0 ? Long.MAX_VALUE - rnd.nextInt(1000) : rnd.nextBoolean() ? (rnd.nextLong() & Long.MAX_VALUE) : rnd.nextInt(1_000_000); BigInteger root = BigInteger.valueOf(n).sqrt(); if (isqrt(n) == root.longValue()) sq++; // floor square root
        }
        System.out.println("Math.floorDiv: " + fd + "/" + T);  // results
        System.out.println("Math.floorMod: " + fm + "/" + T);  // results
        System.out.println("Math.ceilDiv (Java 18+): " + cd + "/" + T); // results
        System.out.println("Math.multiplyExact throws exactly on overflow: " + me + "/" + T); // results
        System.out.println("Math.multiplyHigh: " + mh + "/" + T); // results
        System.out.println("isqrt via Math.sqrt then +-1 vs BigInteger.sqrt: " + sq + "/" + T); // results
        long n = 999_999_999_999_999_999L; System.out.println("(long) Math.sqrt(" + n + ") = " + (long) Math.sqrt(n) + ", true floor root = " + BigInteger.valueOf(n).sqrt()); // off by one without the fix
    }
}
```
```text
Math.floorDiv: 500/500
Math.floorMod: 500/500
Math.ceilDiv (Java 18+): 500/500
Math.multiplyExact throws exactly on overflow: 500/500
Math.multiplyHigh: 500/500
isqrt via Math.sqrt then +-1 vs BigInteger.sqrt: 500/500
(long) Math.sqrt(999999999999999999) = 1000000000, true floor root = 999999999
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Math.floorDiv(a, b)` | `a / b`, minus 1 when there is a remainder and the signs differ | O(1) | O(1) |
| `Math.floorMod(a, b)` | `a − floorDiv(a, b) · b`: same sign as b | O(1) | O(1) |
| `Math.ceilDiv(a, b)` | `a / b`, plus 1 when there is a remainder and the signs match (Java 18+) | O(1) | O(1) |
| `Math.multiplyExact(a, b)` | throws `ArithmeticException` exactly when the true product does not fit | O(1) | O(1) |
| `Math.multiplyHigh(a, b)` | the top 64 bits of the 128-bit product | O(1) | O(1) |
| `Math.sqrt` + fix | a `double` root, then nudged by ±1 with divisions; `BigInteger.sqrt()` is the exact reference | O(1) | O(1) |

**Worth remembering:** `(long) Math.sqrt(999999999999999999L)` gives 1000000000, but the true floor root is 999999999. A `double` cannot hold every 18-digit number exactly.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that number maths becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Greatest Common Divisor of Strings (1071), Find Greatest Common Divisor of Array (1979), Fraction Addition and Subtraction (592).
2. Count Primes (204), Closest Prime Numbers in Range (2523), Four Divisors (1390).
3. Pow(x, n) (50), Super Pow (372), Count Good Numbers (1922).
4. Unique Paths (62) with nCr, Number of Ways to Reorder Array to Get Same BST (1569), Count Anagrams (2514).
5. Ugly Number II (264), Nth Magical Number (878) with LCM and binary search, Water and Jug Problem (365) with GCD.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **gcd(a, b) = gcd(b, a mod b)**; gcd(a, 0) = a; O(log). **lcm = a / gcd * b** (divide first).
- **Prime test:** try d while d·d ≤ n. **All primes ≤ n:** sieve from p·p in steps of p; O(n log log n). **Many factorisations:** SPF sieve.
- **Mod rules:** + − × are safe with `% m` after each step (use long, and fix negatives). Division means multiplying by the inverse.
- **Fast power:** square the base, multiply when the bit is 1: O(log b). **Inverse mod prime p:** a^(p−2).
- **nCr mod p:** fact and invFact tables; 0 when r is outside 0..n.
- **Corners:** 0, 1, negatives, MIN_VALUE, overflow before `%`, sieve size n + 1, perfect squares, memory for big n.
- **Java:** `Math.floorMod`, `Math.multiplyExact`, `BigInteger.gcd/modPow/modInverse/isProbablePrime`.

---

**Next:** [Mock interview 4](revision/mock-interview-4.md): a timed mixed set that includes today's maths tools.
