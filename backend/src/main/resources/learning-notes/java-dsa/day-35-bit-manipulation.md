# Day 35: Bit Manipulation (masks, `Integer` bit methods, subsets as numbers)

## 1. Simple explanation
> **In one line:** every integer is a row of 0/1 switches, and bit operators flip, test and combine those switches in one CPU step.
>
> **Picture:** a row of light switches on a wall: you can check, turn on or turn off any single switch.

Inside the computer, every `int` is a row of **32 light switches** (bits), each on (1) or off (0). Bit manipulation means flipping, checking and counting those switches directly, with operators that the CPU runs in a single step.

**Child-level picture: a row of light switches on a wall.** Number them from the right: switch 0, switch 1, switch 2, … The number 13 is `1101`: switches 0, 2 and 3 are on. Now you can:
- **turn one on** (OR with a mask that has only that switch on),
- **turn one off** (AND with a mask that has every switch on **except** that one),
- **flip one** (XOR),
- **check one** (shift it to the end and look at it).

```
   bit:    7 6 5 4 3 2 1 0
   13  =   0 0 0 0 1 1 0 1
   1<<2 =  0 0 0 0 0 1 0 0      13 & (1<<2) ≠ 0  → bit 2 is on
   ~(1<<3)=1 1 1 1 0 1 1 1      13 & ~(1<<3) = 5 → bit 3 turned off
```
Why bother? Because one `int` can hold **32 yes/no answers**, and one operation works on all of them at once.

Where you meet it at work:
- **Permission flags:** READ = 1, WRITE = 2, ADMIN = 16; `perms & ADMIN` checks one in a single instruction. Unix file modes (`chmod 755`) are exactly this.
- **Feature flags and option sets** packed into one column of a database row.
- **Network code:** IP addresses and subnet masks (`ip & mask == network`), protocol headers with flag bits.
- **Bloom filters and bitmaps** in databases and caches: millions of yes/no bits in a few MB.
- **Hashing:** `HashMap` uses `hash & (capacity − 1)` instead of `%` because the capacity is a power of two.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Bit** | One binary digit, 0 or 1 |
| **Mask** | A number used to pick out certain bits (like a stencil) |
| **`&` (AND)** | 1 only where **both** are 1: keep the bits the mask allows |
| **`\|` (OR)** | 1 where **either** is 1: turn bits on |
| **`^` (XOR)** | 1 where they **differ**: flip bits; `x ^ x = 0`, `x ^ 0 = x` |
| **`~` (NOT)** | Flip every bit; `~x = −x − 1` |
| **`<<`** | Shift left: `x << k` = x · 2ᵏ (while it fits) |
| **`>>`** | Arithmetic shift right: keeps the sign bit (−16 >> 2 = −4) |
| **`>>>`** | Logical shift right: fills with 0 (−16 >>> 28 = 15) |
| **Two's complement** | How Java stores negative ints: `−x = ~x + 1`; the top bit is the sign |
| **Popcount** | The number of 1 bits (`Integer.bitCount`) |
| **Bitmask DP** | DP whose state includes a set of chosen items, stored as the bits of an int |
| **Submask** | A mask whose 1 bits are a subset of another mask's 1 bits (example: `0b100` is a submask of `0b101`) |
| **Sign bit** | The highest bit of an int (bit 31): 1 means negative (example: `1 << 31` is `Integer.MIN_VALUE`) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Binary** | Writing numbers with only 0 and 1 | 13 = 1101 |
| **Switch / flag** | One bit used as a yes/no answer | bit 4 = "is admin" |
| **Lowest set bit** | The rightmost 1 | in 40 = 101000 it is 8 |
| **Precedence** | Which operator is done first when there are no brackets | `==` before `&` |
| **Modulo 32** | Only the remainder after dividing by 32 counts | shifting by 35 acts like 3 |
| **Sign extension** | Copying the sign bit into the new high bits when a small type grows | byte −16 becomes int −16 |
| **Subset** | Some of the items, maybe none, maybe all | {a, c} of {a, b, c} |
| **Intrinsic** | A method the JIT replaces with a single CPU instruction | `Integer.bitCount` → `popcnt` |
| **Bitmap** | A long row of bits, one per id | bit 42 on = user 42 logged in |
| **Gray code** | A counting order where neighbours differ in one bit | 00, 01, 11, 10 |
| **CIDR mask** | A network mask with k leading ones | /24 = 255.255.255.0 |
| **TSP (travelling salesman)** | Visit every place once and come back by the shortest route | 4 warehouses, best 80 |
| **State** | Everything the DP needs to remember at one point | (visited set, current place) |
| **Kernighan's trick** | Counting 1s by clearing the lowest one each step | 13 → 12 → 8 → 0 |

## 3. The everyday tricks
> **In one line:** test, set, clear and toggle bit i; `x & (x − 1)` drops the lowest 1; `x & -x` keeps only the lowest 1.
>
> **Picture:** a toolbox of tiny tools that each move one switch.

```java
public class BitBasics {  // the whole program: BitBasics
    public static void main(String[] args) {  // the program starts here
        int flags = 0;                             // 32 on/off switches in one int, all off
        final int READ = 0, WRITE = 1, ADMIN = 4;  // bit positions
        flags |= 1 << READ;                        // set bit 0
        flags |= 1 << ADMIN;                       // set bit 4
        System.out.println(Integer.toBinaryString(flags));            // 10001
        System.out.println(((flags >> WRITE) & 1) + " " + ((flags >> ADMIN) & 1)); // check: 0 1
        flags &= ~(1 << ADMIN);                    // clear bit 4
        flags ^= 1 << WRITE;                       // toggle bit 1 (off → on)
        System.out.println(Integer.toBinaryString(flags));            // 11

        int x = 40;                                // 101000
        System.out.println((x & -x) + " " + (x & (x - 1)) + " " + Integer.bitCount(x)); // lowest bit 8, drop it → 32, popcount 2
        System.out.println(isPowerOfTwo(64) + " " + isPowerOfTwo(96) + " " + isPowerOfTwo(0)); // true false false
        System.out.println(Integer.numberOfTrailingZeros(x) + " " + (31 - Integer.numberOfLeadingZeros(x))); // lowest 3, highest 5

        int[] nums = {4, 7, 4, 9, 7};              // every value twice except one
        int single = 0;  // XOR of everything so far (0 changes nothing)
        for (int v : nums) single ^= v;            // pairs cancel: v ^ v = 0, v ^ 0 = v
        System.out.println(single);                // 9

        String[] items = {"a", "b", "c"};  // three items: 2^3 = 8 subsets
        StringBuilder sb = new StringBuilder();  // collect the output, print once
        for (int mask = 0; mask < (1 << items.length); mask++) { // every subset = a number 0..2^n - 1
            sb.append('{');  // open the subset
            for (int i = 0; i < items.length; i++)  // look at every bit of the mask
                if ((mask & (1 << i)) != 0) sb.append(items[i]); // bit i on → item i is in the subset
            sb.append("} ");  // close the subset
        }
        System.out.println(sb.toString().trim());  // print without a trailing space

        int m = 0b1011;                            // submasks of 1011: walk down with (s - 1) & m
        sb.setLength(0);  // empty the builder for the next demo
        for (int s = m; s > 0; s = (s - 1) & m) sb.append(Integer.toBinaryString(s)).append(' ');  // every non-empty submask, biggest first
        System.out.println(sb.append(0));          // the empty submask last
    }

    static boolean isPowerOfTwo(int n) { return n > 0 && (n & (n - 1)) == 0; } // exactly one bit set
}
```
Output (run on JDK 21):
```
10001
0 1
11
8 32 2
true false false
3 5
9
{} {a} {b} {ab} {c} {ac} {bc} {abc}
1011 1010 1001 1000 11 10 1 0
```
| Goal | Code | Why it works |
|------|------|--------------|
| Set bit i | `x \| (1 << i)` | OR turns it on, leaves others |
| Clear bit i | `x & ~(1 << i)` | the mask has 0 only at i |
| Toggle bit i | `x ^ (1 << i)` | XOR with 1 flips |
| Check bit i | `(x >> i) & 1` or `(x & (1 << i)) != 0` | isolate one bit |
| Lowest set bit | `x & -x` | `-x = ~x + 1` (Day 34) |
| Drop lowest set bit | `x & (x - 1)` | `x − 1` flips the lowest 1 and the 0s below it |
| Power of two? | `x > 0 && (x & (x - 1)) == 0` | exactly one bit set |
| All subsets of n items | `for (mask = 0; mask < 1 << n; mask++)` | each number is one subset |
| All submasks of m | `for (s = m; s > 0; s = (s - 1) & m)` | counts down inside m only; 0 handled separately |

Careful with `(x & (1 << i)) != 0`: writing `x & (1 << i) == 1` is a compile error in Java (precedence: `==` binds tighter than `&`), and even with brackets the result is `1 << i`, not 1.

**Dry run: counting the 1 bits of 13 with `x &= x − 1`** (Kernighan's trick)

| Step | x (binary) | x − 1 | x & (x − 1) | Count |
|---|---|---|---|---|
| 1 | 1101 (13) | 1100 | 1100 (12) | 1 |
| 2 | 1100 (12) | 1011 | 1000 (8) | 2 |
| 3 | 1000 (8) | 0111 | 0000 (0) | **3** |

**Dry run: all submasks of m = 101₂ with `s = (s − 1) & m`:** 101 (5) → (100 & 101) = 100 (4) → (011 & 101) = 001 (1) → (000 & 101) = 000. The loop `s > 0` stops there, so handle the empty set 000 separately.

## 4. Bitmask DP: the shortest delivery route
> **In one line:** use an int whose bits mark which items are already used, so the state is (set of visited, current place).
>
> **Picture:** a checklist of cities on a delivery route, with ticks stored as bits.

**Problem:** start at warehouse 0, visit every warehouse once, come back, shortest total time (the travelling salesman problem). Brute force tries (n − 1)! orders. Bitmask DP stores, for each **set of visited warehouses** and each **last warehouse**, the best time so far: 2ⁿ · n states, n moves each.
```java
import java.util.Arrays;                           // fill

public class Tsp {  // the whole program: Tsp
    public static void main(String[] args) {  // the program starts here
        int[][] d = {                              // travel minutes between 4 warehouses
            {0, 10, 15, 20},  // from warehouse 0
            {10, 0, 35, 25},  // from warehouse 1
            {15, 35, 0, 30},  // from warehouse 2
            {20, 25, 30, 0}  // from warehouse 3
        };
        int n = d.length, FULL = (1 << n) - 1;  // n warehouses; FULL has all n bits on
        int[][] dp = new int[1 << n][n];           // dp[mask][last] = shortest route from 0 visiting exactly mask, ending at last
        for (int[] row : dp) Arrays.fill(row, Integer.MAX_VALUE / 2); // "infinity" that can still be added to
        dp[1][0] = 0;                              // start at warehouse 0: mask = {0}
        for (int mask = 1; mask <= FULL; mask++)  // sets in increasing order: a smaller set is always done first
            for (int last = 0; last < n; last++) {  // where the route ends now
                if (dp[mask][last] >= Integer.MAX_VALUE / 2) continue; // state not reachable
                for (int nxt = 0; nxt < n; nxt++) {  // try every next warehouse
                    if ((mask & (1 << nxt)) != 0) continue;            // already visited
                    int nm = mask | (1 << nxt);                        // visit nxt
                    dp[nm][nxt] = Math.min(dp[nm][nxt], dp[mask][last] + d[last][nxt]);  // keep the shorter route
                }
            }
        int best = Integer.MAX_VALUE;  // shortest full tour so far
        for (int last = 1; last < n; last++) best = Math.min(best, dp[FULL][last] + d[last][0]); // return to 0
        System.out.println(best);                  // 0 → 1 → 3 → 2 → 0 = 10 + 25 + 30 + 15 = 80
    }
}
```
Output (run on JDK 21): `80`.

**Measured on JDK 21 with random distances:**

| n | Brute force (all orders) | Bitmask DP |
|---|--------------------------|------------|
| 10 | 362,880 routes, 13 ms | 1 ms |
| 11 | 3,628,800 routes, 84 ms | 1 ms |
| 12 | 39,916,800 routes, 720 ms | 1 ms |
| 16 | not run (15! ≈ 1.3 × 10¹²; extrapolated about 6.5 hours) | 31 ms |
| 18 | not run | 141 ms |

Same answers where both ran. O(2ⁿ · n²) beats O(n!) completely, but 2ⁿ still limits it to about n ≤ 20 (2²⁰ · 20 longs is 160 MB).

## 5. Bits as a compact set (measured)
> **In one line:** a long holds 64 yes/no flags; `BitSet` holds millions using 1 bit each.
>
> **Picture:** an attendance sheet with one tick box per student, instead of a whole page per student.

| Task (JDK 21) | Choice A | Choice B |
|---------------|----------|----------|
| Popcount of 10⁸ ints | loop over 32 bits: 1,272–1,444 ms; `x &= x − 1` loop: 1,590–1,646 ms | `Integer.bitCount`: **49–65 ms** |
| Sieve of Eratosthenes up to 10⁸ | `boolean[]`: 592–850 ms, about 100 MB | `BitSet`: 512–615 ms, about **12 MB** |
| Mark all 2²⁰ masks as visited | `HashSet<Integer>`: 118 ms | `boolean[1 << 20]`: 7 ms |

What this shows:
- `Integer.bitCount` was about 25× faster than any hand-written loop: the JIT replaces it with the CPU's single `popcnt` instruction.
- A `boolean` takes a whole byte; a `BitSet` packs 64 flags into each `long`. 8× less memory, and here even a bit faster, because more of the array fits in the CPU cache.
- When states **are** small numbers (masks), index an array with them. Don't box them into a `HashSet`.

## 6. How it works inside
> **In one line:** two's complement, `Integer.bitCount`, `numberOfTrailingZeros` and `BitSet`'s long array.
>
> **Picture:** the circuitry behind the switches.

**Two's complement:** −1 is 32 ones (`Integer.toBinaryString(-1)` has length 32). `Integer.MIN_VALUE` = 1 followed by 31 zeros, and `-Integer.MIN_VALUE` overflows back to itself. `~x` = `−x − 1`.

**Shift distances are taken modulo 32 (for `int`) or 64 (for `long`):** `1 << 32` is **1**, not 0 (measured). `1 << 31` is −2,147,483,648 (the sign bit). For bit 40 you need a `long`: `1L << 40` = 1,099,511,627,776. Writing `1 << 40` with a `long` variable on the left still computes in `int` first.

**`>>` vs `>>>`:** `>>` copies the sign bit in from the left (−16 >> 2 = −4, a division by 4 rounded down); `>>>` shifts in zeros (−16 >>> 28 = 15). For bytes, `b & 0xFF` turns a negative `byte` into 0..255 before shifting.

**`Integer.bitCount`, `numberOfTrailingZeros`, `numberOfLeadingZeros`:** written in Java with clever bit tricks, but marked as **intrinsics**: on x86 the JIT emits `popcnt`, `tzcnt` and `lzcnt`, one instruction each. `31 − Integer.numberOfLeadingZeros(x)` is ⌊log₂ x⌋ for x > 0.

**`Integer.toBinaryString(x)`:** builds a new `String` without leading zeros; for negative numbers it shows all 32 bits. `String.format("%8s", Integer.toBinaryString(x)).replace(' ', '0')` pads it for printing.

**`BitSet`:** a `long[] words`; bit i lives in `words[i >> 6]` at position `i & 63`. `set`, `get`, `clear` are a shift and a mask. `cardinality()` sums `Long.bitCount` over the words. `nextSetBit(i)` uses `Long.numberOfTrailingZeros`, so walking the set bits skips 64 zeros at a time. It grows automatically, like an `ArrayList`.

**`HashMap` and `& (n − 1)`:** `HashMap` keeps its table size a power of two, so the bucket is `(hash ^ (hash >>> 16)) & (n − 1)`: the XOR mixes the high bits into the low ones, because the mask only looks at the low bits.

**Operator precedence:** `==` and `!=` bind tighter than `&`, `^`, `|`. Always bracket: `(x & mask) != 0`. And `+` binds tighter than `<<`: `1 << n - 1` is `1 << (n − 1)`.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
public class Day35Inside {  // the whole program: Day35Inside
    // Integer.bitCount(x), the simple way: remove the lowest 1 until nothing is left (Kernighan's trick)
    static int myBitCount(int x) {  // helper myBitCount(int x)
        int c = 0;                                // ones counted
        while (x != 0) { x &= x - 1; c++; }       // x & (x-1) clears the lowest 1: one loop per set bit
        return c;                                 // O(number of ones) ≤ 32; the real one is one popcnt instruction
    }

    // Integer.numberOfLeadingZeros(x), the simple way: walk from the top bit down
    static int myLeadingZeros(int x) {  // helper myLeadingZeros(int x)
        for (int b = 31; b >= 0; b--)             // bit 31 is the sign bit, the leftmost one
            if ((x >>> b & 1) == 1) return 31 - b; // first 1 found: count the zeros above it
        return 32;                                // x == 0: all zeros
    }

    // Integer.toBinaryString(x), the simple way: peel off the lowest bit with unsigned shifts
    static String myToBinary(int x) {  // helper myToBinary(int x)
        if (x == 0) return "0";                   // special case: no bits set
        StringBuilder sb = new StringBuilder();   // collects digits from right to left
        while (x != 0) { sb.append(x & 1); x >>>= 1; } // >>> pulls in zeros, so negatives stop after 32 steps
        return sb.reverse().toString();           // we built it backwards: O(32)
    }

    // A mini BitSet: bit i lives in word i / 64 at position i % 64
    static long[] words = new long[2];            // room for 128 bits
    static void set(int i) { words[i >> 6] |= 1L << (i & 63); } // i >> 6 = i / 64, i & 63 = i % 64: O(1)
    static boolean get(int i) { return (words[i >> 6] & (1L << (i & 63))) != 0; } // O(1)

    public static void main(String[] args) {  // the program starts here
        System.out.println(myBitCount(13) + " " + Integer.bitCount(13)); // 3 3 (1101₂)
        System.out.println(myLeadingZeros(1) + " " + Integer.numberOfLeadingZeros(1)); // 31 31
        System.out.println(myToBinary(10) + " " + Integer.toBinaryString(10)); // 1010 1010
        System.out.println(myToBinary(-1).length());                   // 32
        set(3); set(70);                          // one bit in each word
        System.out.println(get(3) + " " + get(4) + " " + get(70)); // true false true
    }
}
```
**Output:**
```
3 3
31 31
1010 1010
32
true false true
```
| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `Integer.bitCount(x)` | `myBitCount` | O(number of ones) ≤ 32; one `popcnt` in the JDK | O(1) |
| `Integer.numberOfLeadingZeros(x)` | `myLeadingZeros` | O(32) here; one `lzcnt` in the JDK | O(1) |
| `Integer.toBinaryString(x)` | `myToBinary` | O(32) | O(32) |
| `BitSet.set / get` | `set` / `get` | O(1) | n/64 longs for n bits |

## 7. Complexity summary
> **In one line:** how much time and memory each bit manipulation operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time | Space |
|-----------|------|-------|
| Set / clear / toggle / check one bit | O(1) | O(1) |
| `Integer.bitCount`, `numberOfTrailingZeros` | O(1) (one instruction) | O(1) |
| Popcount by loop | O(bits) or O(set bits) | O(1) |
| Enumerate all subsets of n | O(2ⁿ · n) to list them | O(1) besides output |
| Enumerate all submasks of every mask of n bits | O(3ⁿ) | O(1) |
| Bitmask DP (TSP) | O(2ⁿ · n²) | O(2ⁿ · n) |
| `BitSet` of N bits | O(1) per bit, O(N / 64) for `cardinality` | N / 8 bytes |

## 8. Common mistakes
> **In one line:** the bugs people really make with bit manipulation, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Precedence:** `x & 1 == 0` doesn't compile (`1 == 0` is evaluated first); `(x & 1) == 0` is right.
2. **`1 << i` for i ≥ 31 in an `int`.** At 31 you get the sign bit (negative); at 32 it wraps to 1. Use `1L << i` for 64-bit masks.
3. **Checking with `== 1`:** `(x & (1 << i)) == 1` is true only for i = 0. Compare with `!= 0`, or shift first: `((x >> i) & 1) == 1`.
4. **`>>` on negative numbers** when you wanted the raw bits: use `>>>`.
5. **`isPowerOfTwo(0)`:** `0 & −1` is 0, so the trick alone says "yes". Add `n > 0`.
6. **Forgetting the empty submask** with `for (s = m; s > 0; s = (s − 1) & m)`.
7. **Bitmask DP for n = 30:** 2³⁰ states × n is billions. Bitmask DP is for n ≤ about 20.
8. **`byte` values in bit code:** `(byte) 0xF0 >> 4` is −1, because the byte is sign-extended to an int first. Mask with `& 0xFF`.

### Every-corner checklist (run through it before you say "done")
- **Zero:** `Integer.numberOfTrailingZeros(0)` is 32, `highestOneBit(0)` is 0, `isPowerOfTwo(0)` must be false (add `n > 0`), and `x & -x` is 0.
- **Negative numbers:** `-1` is all ones (bitCount 32). `>>` copies the sign bit, so `-8 >> 1` is −4, while `>>>` fills with zeros. `Integer.MIN_VALUE & -Integer.MIN_VALUE` is MIN_VALUE itself.
- **Widths:** `1 << 31` is negative, and `1 << 32` is 1. Use `1L << i` for masks over 31 bits, and `Long.bitCount` for longs.
- **Bytes and chars:** a `byte` is sign-extended when used in an `int` expression, so mask with `& 0xFF`. A `char` is unsigned (0..65535).
- **Precedence:** `==` binds tighter than `&`, `|`, `^`, so always bracket: `(x & mask) != 0`.
- **XOR tricks** (single number, swap) assume exactly one odd-count element, or two distinct variables. Swapping a variable with itself zeroes it.
- **Bitmask DP size:** 2ⁿ · n states is fine for n ≤ 20 (2 × 10⁷), too big for n = 25 with an extra n factor, and impossible for n = 30.

### More corners (checked in the runnable sections below)
- **`== 1` after a mask** is right only for bit 0 (10b, trace 3).
- **A `long` on the left does not widen the shift:** `long v = 1 << 35` is still 8 (10b, trace 4).
- **`>>>` on small negatives** gives huge positives (`-16 >>> 2` = 1,073,741,820) (10b, trace 5).
- **Ties in bitmask DP:** the reverse tour costs the same, so do not test for one exact route (10b, trace 6).
- **XOR-swap of one element with itself** zeroes it (10b, trace 7).
- **The /0 mask** must be 0, not `-1 << 32` (10b, trace 8).
- **`highestOneBit` of a negative** is `MIN_VALUE`; `BitSet.size()` is not its `length()` (10c).

## 9. Interview questions with answers
> **In one line:** short questions an interviewer asks about bit manipulation, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **How do you check if a number is a power of two?** `n > 0 && (n & (n − 1)) == 0`: a power of two has exactly one set bit, and `n − 1` turns it off.
2. **Find the one number that appears once when every other appears twice.** XOR all of them: pairs cancel. O(n) time, O(1) space.
3. **Count set bits.** `Integer.bitCount` (one CPU instruction; measured 25× faster than a loop). By hand: `x &= x − 1` until 0, once per set bit.
4. **Difference between `>>` and `>>>`?** `>>` keeps the sign (arithmetic), `>>>` fills with zeros (logical). They differ only for negative numbers.
5. **Why is `1 << 32` equal to 1 in Java?** The shift distance of an `int` is taken modulo 32.
6. **Swap two ints without a temporary?** `a ^= b; b ^= a; a ^= b;`. It's a puzzle answer; in real code a temporary is clearer and just as fast, and the XOR version breaks if a and b are the same variable (array element).
7. **Generate all subsets with bits.** Loop mask from 0 to 2ⁿ − 1; bit i says whether item i is in.
8. **When is bitmask DP the right tool?** When the state must remember **which** of a small set of items (≤ about 20) are used: TSP, assignment, covering.
9. **Why does `HashMap` use power-of-two capacities?** `hash & (n − 1)` is faster than `%` and never negative; the hash is first mixed with `h ^ (h >>> 16)` so the high bits matter too.
10. **`BitSet` or `boolean[]`?** `BitSet` uses 8× less memory and has fast `cardinality` and `nextSetBit`; `boolean[]` is simpler. For 10⁸ flags: 12 MB vs 100 MB (measured).

11. **How many (mask, submask) pairs are there for n bits, and why?** 3ⁿ: each bit is either outside the mask, in the mask but not the submask, or in both (10b, trace 2).
12. **Why is `(x & (1 << i)) == 1` wrong?** The masked value is `1 << i`, which equals 1 only when i = 0 (10b, trace 3).
13. **What is `long v = 1 << 35`?** 8: the shift is done in `int` (distance 35 mod 32 = 3) before widening; write `1L << 35` (10b, trace 4).
14. **How do you read a byte as 0..255?** `b & 0xFF`; without the mask, 0xF0 is −16 and `b >> 4` is −1 (10b, trace 5).
15. **How do you get the actual route out of the TSP DP?** Store the previous place for each (mask, last) state and walk back from the best final state, removing one bit each step (10b, trace 6).
16. **What does `BitSet.nextSetBit` cost?** It skips whole zero words, so it is about O(gap / 64), which makes walking all set bits fast (10c).

## 10. Scenario-based questions
> **In one line:** real work situations where bit manipulation decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"Our user table stores 12 permission flags as 12 boolean columns. Checking 'has any admin permission' is a long OR in every query."**
   Store one `int` (or `bigint`) column `perms`. "Has any admin permission" becomes `(perms & ADMIN_MASK) != 0` (the brackets matter: `==` and `!=` bind tighter than `&`), adding a permission is `perms | bit`, removing is `perms & ~bit`. Define the bit positions as constants in one place and never reuse a retired bit.
2. **"The service is checking which of 100 million user ids have logged in today, and the `HashSet<Long>` uses 6 GB."**
   Ids are dense integers, so use a bitmap: `BitSet` or a `long[]` of 100,000,000 / 64 words, about 12.5 MB. `set(id)` on login, `cardinality()` for the count. For sparse or huge id spaces, use a compressed bitmap (for example Roaring) or a Bloom filter if false positives are acceptable.
3. **"A config job tries every combination of 25 optional features to find the cheapest valid one, and runs forever."**
   2²⁵ ≈ 33 million combinations, each checked from scratch. Use masks with pruning (skip supersets of a known-invalid set), or model the constraints and use DP over masks if the state is small, or reformulate (often it's a knapsack or a graph problem). And measure how long one check takes before choosing.
4. **"An IP allow-list check is slow: it parses strings and compares prefixes for every request."**
   Convert IPs to `int` once. A CIDR rule `a.b.c.d/k` matches when `(ip & mask) == network`, with `mask = k == 0 ? 0 : -1 << (32 − k)` (note the special case: `-1 << 32` is −1, not 0). For many rules, a binary trie on the bits (Day 32) gives longest-prefix match.
5. **"A feature-flag service stores 40 flags per user in an `int` and flag 35 never turns on."**
   An `int` has only 32 bits, and Java takes shift distances modulo 32, so `1 << 35` is really `1 << 3`: it silently changes flag 3 instead. Switch the column and the variable to `long` and write `1L << 35` (the `L` matters, because `1 << 35` is computed in `int` before it's widened). Add a guard that rejects flag numbers ≥ 64, or move to a `BitSet` if the flag count keeps growing.
6. **"A checksum written in Java gives different results from the C version for the same file."**
   Java's `byte` is signed (−128..127). A byte like `0xF0` reads as −16, and when it is widened to `int` the sign bit is copied into the upper 24 bits. Mask it first: `b & 0xFF` gives 0..255. Also use `>>>` instead of `>>` when shifting the running checksum right, so zeros (not copies of the sign bit) come in from the left, matching C's `unsigned` behaviour.
7. **"In a stream of 10⁸ sensor ids, every id appears an even number of times except one. Find it with O(1) memory."**
   XOR all ids together: equal pairs cancel (`x ^ x = 0`) and the odd one remains. One pass, one `long` of memory.
8. **"A rotary encoder (or a test order) must step through all 2ⁿ states so that consecutive states differ in exactly one bit."**
   Use the Gray code `g = i ^ (i >> 1)` for i = 0 to 2ⁿ − 1. Neighbouring values differ in exactly one bit, so a mechanical sensor never reads a half-changed value.

9. **"Permission check `if (perms & ADMIN == 1)` does not compile, and the 'fixed' version `(perms & ADMIN) == 1` never grants admin."**
   `==` binds before `&`, and the masked value is `ADMIN` (16), not 1 (10b, trace 3). Write `(perms & ADMIN) != 0`.
10. **"Flags above 31 overwrite low flags even though the column is a `long`."**
    The code built the mask as `1 << flag`, an `int` shift, so 35 became 3 (10b, trace 4). Use `1L << flag`.
11. **"A firewall rule `0.0.0.0/0` was meant to match everything but matches only one address."**
    The mask was computed as `-1 << (32 − k)`, which is all ones for k = 0 (10b, trace 8). Special-case k = 0 as mask 0.
12. **"The route optimiser's regression test fails randomly on a 4-stop route although the cost is the same."**
    Several tours tie (one is the other reversed), and the test compared the exact order (10b, trace 6). Compare costs, or define a tie rule.

## 10b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print the bit tricks and their traps step by step.
>
> **Picture:** a slow-motion replay of a match: every pass shown frame by frame.

Eight small runs that print what the bit tricks do inside: Kernighan's loop, the submask walk, the TSP table, and the traps from section 8 (`== 1`, shift wrap-around, sign bits, XOR-swap with itself, the /0 mask).

```java
import java.util.*;                                            // lists

public class Day35Trace {                                      // eight small traces of the bit ideas in this note
    static String bin(int x, int w) { String s = Integer.toBinaryString(x); while (s.length() < w) s = "0" + s; return s; } // pad to w digits

    public static void main(String[] args) {                   // run the eight traces
        System.out.println("Trace 1: counting the 1 bits of 13 with x &= x - 1"); // header
        int x = 13, c = 0; while (x != 0) { int y = x & (x - 1); c++; System.out.println("  x=" + bin(x, 4) + " x-1=" + bin(x - 1, 4) + " x&(x-1)=" + bin(y, 4) + " count=" + c); x = y; } // one row per set bit

        System.out.println("Trace 2: submasks with s = (s - 1) & m");              // header
        for (int m : new int[]{0b101, 0b1011}) { StringBuilder sb = new StringBuilder(); for (int s = m; s > 0; s = (s - 1) & m) sb.append(bin(s, 4)).append(' '); System.out.println("  m=" + bin(m, 4) + ": " + sb + "+ the empty one 0000 (the loop stops before it)"); } // every submask
        long pairs = 0; for (int m = 0; m < 16; m++) { pairs++; for (int s = m; s > 0; s = (s - 1) & m) pairs++; } // every (mask, submask) pair for 4 bits
        System.out.println("  all (mask, submask) pairs for 4 bits: " + pairs + " = 3^4 = 81"); // each bit is out, in the mask only, or in both

        System.out.println("Trace 3: checking a bit with '== 1' only works for bit 0");  // header
        x = 13; for (int i = 0; i < 4; i++) System.out.println("  bit " + i + ": (x & (1<<i)) = " + (x & (1 << i)) + " -> '== 1' says " + ((x & (1 << i)) == 1) + ", '!= 0' says " + ((x & (1 << i)) != 0)); // 13 = 1101

        System.out.println("Trace 4: shift distances are taken modulo 32 for int");  // header
        System.out.println("  1 << 31 = " + (1 << 31) + ", 1 << 32 = " + (1 << 32) + ", 1 << 35 = " + (1 << 35) + " (same as 1 << 3)"); // wraps
        long wrong = 1 << 35, right = 1L << 35; System.out.println("  long wrong = 1 << 35 -> " + wrong + "; long right = 1L << 35 -> " + right); // the L matters

        System.out.println("Trace 5: >> keeps the sign, >>> does not; bytes are signed"); // header
        System.out.println("  -16 >> 2 = " + (-16 >> 2) + ", -16 >>> 28 = " + (-16 >>> 28) + ", -16 >>> 2 = " + (-16 >>> 2)); // sign copied vs zeros
        byte b = (byte) 0xF0; System.out.println("  byte 0xF0 reads as " + b + "; b >> 4 = " + (b >> 4) + "; (b & 0xFF) >> 4 = " + ((b & 0xFF) >> 4)); // mask first

        System.out.println("Trace 6: the TSP table of section 4, row by row");      // header
        int[][] d = {{0, 10, 15, 20}, {10, 0, 35, 25}, {15, 35, 0, 30}, {20, 25, 30, 0}}; int n = 4, FULL = 15, INF = Integer.MAX_VALUE / 2; // the same distances
        int[][] dp = new int[16][4]; int[][] from = new int[16][4]; for (int[] r : dp) Arrays.fill(r, INF); dp[1][0] = 0; // start at 0
        for (int mask = 1; mask <= FULL; mask++) for (int last = 0; last < n; last++) { if (dp[mask][last] >= INF) continue; for (int nx = 0; nx < n; nx++) { if ((mask & (1 << nx)) != 0) continue; int nm = mask | (1 << nx); if (dp[mask][last] + d[last][nx] < dp[nm][nx]) { dp[nm][nx] = dp[mask][last] + d[last][nx]; from[nm][nx] = last; } } } // same DP, remembering the previous warehouse
        for (int mask : new int[]{0b0011, 0b0111, 0b1011, 0b1111}) { StringBuilder sb = new StringBuilder(); for (int l = 0; l < n; l++) sb.append(dp[mask][l] >= INF ? "-" : String.valueOf(dp[mask][l])).append(l < n - 1 ? " " : ""); System.out.println("  mask " + bin(mask, 4) + " (last = 0 1 2 3): " + sb); } // a few rows
        int best = INF, bl = -1; for (int l = 1; l < n; l++) if (dp[FULL][l] + d[l][0] < best) { best = dp[FULL][l] + d[l][0]; bl = l; } // close the tour
        List<Integer> route = new ArrayList<>(); int mask = FULL, cur = bl; while (cur != 0) { route.add(0, cur); int p = from[mask][cur]; mask ^= 1 << cur; cur = p; } // walk back
        System.out.println("  best " + best + " via 0 -> " + route + " -> 0");    // the route

        System.out.println("Trace 7: XOR tricks and their trap");                    // header
        int[] nums = {4, 7, 4, 9, 7}; int acc = 0; StringBuilder sb7 = new StringBuilder(); for (int v : nums) { acc ^= v; sb7.append(acc).append(' '); } // running XOR
        System.out.println("  running XOR: " + sb7 + "-> single = " + acc);         // pairs cancel
        int[] arr = {5, 8}; int i = 0, j = 0; arr[i] ^= arr[j]; arr[j] ^= arr[i]; arr[i] ^= arr[j]; System.out.println("  XOR-swap of arr[0] with itself: arr[0] = " + arr[0] + " (was 5)"); // same element zeroes

        System.out.println("Trace 8: Gray code and the /0 network mask");            // header
        StringBuilder g = new StringBuilder(); boolean oneBit = true; for (int k = 0; k < 8; k++) { int gk = k ^ (k >> 1); g.append(bin(gk, 3)).append(' '); if (k > 0 && Integer.bitCount(gk ^ ((k - 1) ^ ((k - 1) >> 1))) != 1) oneBit = false; } // 3-bit Gray code
        System.out.println("  " + g + "-> neighbours differ in one bit: " + oneBit); // check
        for (int k : new int[]{0, 8, 24, 32}) System.out.println("  /" + k + ": -1 << (32 - k) = " + Integer.toHexString(-1 << (32 - k)) + ", safe mask = " + Integer.toHexString(k == 0 ? 0 : -1 << (32 - k))); // the k = 0 trap
    }
}
```
```text
Trace 1: counting the 1 bits of 13 with x &= x - 1
  x=1101 x-1=1100 x&(x-1)=1100 count=1
  x=1100 x-1=1011 x&(x-1)=1000 count=2
  x=1000 x-1=0111 x&(x-1)=0000 count=3
Trace 2: submasks with s = (s - 1) & m
  m=0101: 0101 0100 0001 + the empty one 0000 (the loop stops before it)
  m=1011: 1011 1010 1001 1000 0011 0010 0001 + the empty one 0000 (the loop stops before it)
  all (mask, submask) pairs for 4 bits: 81 = 3^4 = 81
Trace 3: checking a bit with '== 1' only works for bit 0
  bit 0: (x & (1<<i)) = 1 -> '== 1' says true, '!= 0' says true
  bit 1: (x & (1<<i)) = 0 -> '== 1' says false, '!= 0' says false
  bit 2: (x & (1<<i)) = 4 -> '== 1' says false, '!= 0' says true
  bit 3: (x & (1<<i)) = 8 -> '== 1' says false, '!= 0' says true
Trace 4: shift distances are taken modulo 32 for int
  1 << 31 = -2147483648, 1 << 32 = 1, 1 << 35 = 8 (same as 1 << 3)
  long wrong = 1 << 35 -> 8; long right = 1L << 35 -> 34359738368
Trace 5: >> keeps the sign, >>> does not; bytes are signed
  -16 >> 2 = -4, -16 >>> 28 = 15, -16 >>> 2 = 1073741820
  byte 0xF0 reads as -16; b >> 4 = -1; (b & 0xFF) >> 4 = 15
Trace 6: the TSP table of section 4, row by row
  mask 0011 (last = 0 1 2 3): - 10 - -
  mask 0111 (last = 0 1 2 3): - 50 45 -
  mask 1011 (last = 0 1 2 3): - 45 - 35
  mask 1111 (last = 0 1 2 3): - 70 65 75
  best 80 via 0 -> [2, 3, 1] -> 0
Trace 7: XOR tricks and their trap
  running XOR: 4 3 7 14 9 -> single = 9
  XOR-swap of arr[0] with itself: arr[0] = 0 (was 5)
Trace 8: Gray code and the /0 network mask
  000 001 011 010 110 111 101 100 -> neighbours differ in one bit: true
  /0: -1 << (32 - k) = ffffffff, safe mask = 0
  /8: -1 << (32 - k) = ff000000, safe mask = ff000000
  /24: -1 << (32 - k) = ffffff00, safe mask = ffffff00
  /32: -1 << (32 - k) = ffffffff, safe mask = ffffffff
```
**What to notice:**
- Trace 1: this is the Kernighan dry run of section 3, printed by the program: one step per 1-bit, so 13 takes 3 steps.
- Trace 2: `(s − 1) & m` walks down through the submasks only; the empty one is never printed by the loop. Over all masks of 4 bits there are 81 = 3⁴ (mask, submask) pairs, which is why "every submask of every mask" costs O(3ⁿ).
- Trace 3: `(x & (1 << i)) == 1` is right only for bit 0; for bits 2 and 3 of 13 it says false although they are on. Use `!= 0`.
- Trace 4: `1 << 35` is 8 because the distance is taken modulo 32, and storing it in a `long` does not help; `1L << 35` does.
- Trace 5: `>>` copies the sign bit (−16 → −4), `>>>` pulls in zeros. A `byte` 0xF0 is −16, so mask it with `& 0xFF` before shifting.
- Trace 6: the TSP table fills row by row; the best tour is 80. The program found 0 → 2 → 3 → 1 → 0, the same tour as section 4 driven backwards (equal cost, so ties can pick either direction).
- Trace 7: the running XOR cancels pairs and leaves 9. XOR-swapping an element with itself turns it into 0.
- Trace 8: neighbouring Gray codes differ in exactly one bit. For a /0 network, `-1 << 32` is −1 (all ones), not 0, so treat k = 0 separately.

## 10c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other bit built-ins this note mentions, rebuilt as simple code and checked against the JDK.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 6 rebuilt `Integer.bitCount`, `numberOfLeadingZeros`, `toBinaryString` and `BitSet.set/get`. Here are the other bit built-ins the note mentions, written as simple code and checked against the JDK on 500 cases each (including 0, −1 and `Integer.MIN_VALUE`).

```java
import java.util.*;                                            // BitSet, Random

public class Day35Builtins {                                   // simple versions of the other bit built-ins this note mentions, checked against the JDK
    static Random rnd = new Random(3535);                      // fixed seed

    static int myTrailingZeros(int x) { if (x == 0) return 32; int n = 0; while ((x & 1) == 0) { x >>>= 1; n++; } return n; } // Integer.numberOfTrailingZeros
    static int myHighestOneBit(int x) { if (x == 0) return 0; int b = 1 << 31; while ((x & b) == 0) b >>>= 1; return b; } // Integer.highestOneBit: the top 1 alone
    static int myLongBitCount(long x) { int c = 0; while (x != 0) { x &= x - 1; c++; } return c; } // Long.bitCount
    static int myCardinality(long[] words) { int c = 0; for (long w : words) c += myLongBitCount(w); return c; } // BitSet.cardinality: popcount of every word
    static int myNextSetBit(long[] words, int from) {          // BitSet.nextSetBit(from), or -1
        for (int i = from; i < words.length * 64; i++) if ((words[i >> 6] & (1L << (i & 63))) != 0) return i; // bit by bit (the JDK skips whole zero words)
        return -1;                                             // none left
    }
    static String myPad8(int x) { String s = Integer.toBinaryString(x); StringBuilder sb = new StringBuilder(); for (int i = s.length(); i < 8; i++) sb.append('0'); return sb.append(s).toString(); } // String.format("%8s", ...).replace(' ', '0')

    public static void main(String[] args) {                   // 500 random cases for each built-in
        int ntz = 0, hob = 0, lbc = 0, card = 0, nsb = 0, pad = 0; // agreements
        for (int t = 0; t < 500; t++) {                        // one case
            int x = t < 3 ? new int[]{0, -1, Integer.MIN_VALUE}[t] : rnd.nextInt() >> rnd.nextInt(32); // edge values first, then random widths
            if (myTrailingZeros(x) == Integer.numberOfTrailingZeros(x)) ntz++; // trailing zeros
            if (myHighestOneBit(x) == Integer.highestOneBit(x)) hob++; // highest one bit
            long y = rnd.nextLong() >>> rnd.nextInt(64); if (myLongBitCount(y) == Long.bitCount(y)) lbc++; // long popcount
            BitSet bs = new BitSet(256); long[] words = new long[4]; for (int k = 0, m = rnd.nextInt(40); k < m; k++) { int i = rnd.nextInt(256); bs.set(i); words[i >> 6] |= 1L << (i & 63); } // the same bits in both
            if (myCardinality(words) == bs.cardinality()) card++; // cardinality
            int from = rnd.nextInt(256); if (myNextSetBit(words, from) == bs.nextSetBit(from)) nsb++; // nextSetBit
            int v = rnd.nextInt(256); if (myPad8(v).equals(String.format("%8s", Integer.toBinaryString(v)).replace(' ', '0'))) pad++; // padding
        }
        System.out.println("Integer.numberOfTrailingZeros: " + ntz + "/500"); // results
        System.out.println("Integer.highestOneBit: " + hob + "/500"); // results
        System.out.println("Long.bitCount: " + lbc + "/500");  // results
        System.out.println("BitSet.cardinality: " + card + "/500"); // results
        System.out.println("BitSet.nextSetBit: " + nsb + "/500"); // results
        System.out.println("padded toBinaryString: " + pad + "/500"); // results
        System.out.println("highestOneBit(-1) = " + Integer.highestOneBit(-1) + ", numberOfTrailingZeros(0) = " + Integer.numberOfTrailingZeros(0)); // edge values
        BitSet bs = new BitSet(); bs.set(1000); System.out.println("BitSet grows: after set(1000), size() = " + bs.size() + " bits, length() = " + bs.length()); // words grow like an ArrayList
    }
}
```
```text
Integer.numberOfTrailingZeros: 500/500
Integer.highestOneBit: 500/500
Long.bitCount: 500/500
BitSet.cardinality: 500/500
BitSet.nextSetBit: 500/500
padded toBinaryString: 500/500
highestOneBit(-1) = -2147483648, numberOfTrailingZeros(0) = 32
BitSet grows: after set(1000), size() = 1024 bits, length() = 1001
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Integer.numberOfTrailingZeros(x)` | counts zeros below the lowest 1; 32 for x = 0; one `tzcnt` instruction on x86 | O(1) | O(1) |
| `Integer.highestOneBit(x)` | keeps only the top 1-bit; 0 for 0, `MIN_VALUE` for negatives | O(1) | O(1) |
| `Long.bitCount(x)` | popcount of 64 bits; one `popcnt` instruction | O(1) | O(1) |
| `BitSet.cardinality()` | `Long.bitCount` of every word, added up | O(n / 64) | O(1) |
| `BitSet.nextSetBit(i)` | masks the first word, then skips whole zero words with `numberOfTrailingZeros` | O(gap / 64) | O(1) |
| `String.format("%8s", …).replace(' ', '0')` | pads with spaces, then swaps them for zeros | O(width) | O(width) |

**Worth remembering:** `highestOneBit` of any negative number is `Integer.MIN_VALUE` (the sign bit is the top 1), and a `BitSet` grows in whole 64-bit words: setting bit 1000 makes `size()` 1024 but `length()` 1001.

## 11. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that bit manipulation becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Single Number (136), Number of 1 Bits (191), Counting Bits (338), Power of Two (231), Missing Number (268).
- Reverse Bits (190), Hamming Distance (461), Single Number II (137), Single Number III (260).
- Subsets (78) with masks, Maximum Product of Word Lengths (318), Bitwise AND of Numbers Range (201).
- Shortest Path Visiting All Nodes (847), Find the Shortest Superstring (943), Partition to K Equal Sum Subsets (698) with bitmask DP.

**Practice:** solve [day-35-practice-problems.md](day-35-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 12. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Set `x | 1<<i`, clear `x & ~(1<<i)`, toggle `x ^ 1<<i`, check `(x >> i) & 1`.
- `x & -x` = lowest bit; `x & (x − 1)` drops it; power of two: `x > 0 && (x & (x − 1)) == 0`.
- XOR: `x ^ x = 0`, `x ^ 0 = x`, order doesn't matter: pairs cancel.
- Bracket every bit expression: `(x & m) != 0`.
- `int` shifts are mod 32 (`1 << 32 == 1`); use `1L` for bits ≥ 31. `>>` keeps the sign, `>>>` doesn't.
- `Integer.bitCount` is one CPU instruction (measured 25× faster than a loop).
- `BitSet` = 1 bit per flag (12 MB for 10⁸ vs 100 MB for `boolean[]`).
- Bitmask DP: 2ⁿ states, n ≤ about 20. TSP n = 18 in 141 ms; brute force at n = 12 already took 720 ms.

---

**Next:** [Day 36, string algorithms](day-36-string-algorithms.md) (KMP, Z-function, rolling hash).
