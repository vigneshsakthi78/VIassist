# Backend Day 125: How `Integer.bitCount`, `numberOfLeadingZeros`, `reverse` and the Other Bit Methods Work Inside (the JDK answers "how many 1 bits?", "where is the first 1?", "flip the bits end to end" **without looping over 32 bits**: `bitCount` adds neighbouring bits in parallel inside one `int` (16 two-bit sums, then 8 four-bit sums, then 4 byte sums, then one total), `numberOfLeadingZeros` does a **binary search** on the bits (16, 8, 4, 2), `reverse` swaps neighbours, pairs and nibbles and then the bytes, and `compress` / `expand` (Java 19+) move chosen bits together or apart in five rounds. The Java code is from the book *Hacker's Delight*; after warm-up the JIT usually replaces it with **one CPU instruction**, which on this box made `Integer.bitCount` about 0.3 ns a call against 15 ns for a simple loop)

**Goal:**
- Know how each method works inside on JDK 21, with a simple equivalent and its cost: `bitCount`, `numberOfLeadingZeros`, `numberOfTrailingZeros`, `highestOneBit`, `lowestOneBit`, `reverse`, `reverseBytes`, `rotateLeft` / `rotateRight`, `signum`, `compress`, `expand`, and the `Long` versions.
- Know the corners: `numberOfLeadingZeros(0)` and `numberOfTrailingZeros(0)` are **32**, `highestOneBit(-5)` is `MIN_VALUE`, `reverse(1)` is `MIN_VALUE` (negative), `rotateLeft(x, -1)` is `rotateRight(x, 1)`, `1 << 32` is **1** (shift counts are taken mod 32), `Integer.toBinaryString(5)` is `"101"` with no padding.
- Know what's **not** a bug: three changes that look wrong but give the same answer on all 4,294,967,296 ints (section 3).
- Know where the JDK itself uses them: `HashMap.tableSizeFor`, `BitSet`, and the bitmap tricks of LLD Days 81 and 82.
- Ready for: "Count the 1 bits without a loop", "Is n a power of two?", "Next power of two?", "What does `>>>` do differently from `>>`?", "How does `HashMap` round its capacity?", "What is an intrinsic?".

**Run:** `javac BitLab.java && java BitLab` on JDK 21 (about 12 s on 8 CPUs: the traces, the corners, every check, the three look-alikes on all 2^32 ints, then 11 planted bugs). The timed part: `javac BitTimed.java && java BitTimed` (about 1 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `java/lang/Integer.java` (`highestOneBit` to `reverseBytes`, `compress`, `expand`, `parallelSuffix`), `java/lang/Long.java` (`numberOfLeadingZeros`, `numberOfTrailingZeros`, `bitCount`) and `HashMap.tableSizeFor` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes them (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed methods**.
- **Three ways for every input:** (1) my rebuild of each method, written from the source; (2) the real JDK method; (3) a slow **truth** that tests one bit at a time and shares no trick with either. All three must agree.
- **Inputs:** 25 special values (0, ±1, `MIN_VALUE`, `MAX_VALUE`, 0x55555555, …) in every pair with 10 shift distances, plus 300,000 random triples (value, mask, distance −70..70), mixing uniform, sparse (`a & b & c`), dense (`a | b | c`) and shifted values so every branch of the binary searches is reached: **4,593,750 comparisons, 0 failed**. Then the six branch-heavy rebuilds against the JDK on **all 4,294,967,296 ints**: 0 differ.
- `BitLab` printed the same output on 6 runs (md5 `2771f002`), and the pasted output is a 7th. `BitTimed`'s numbers are ranges over 7 runs; the pasted output is an 8th.
- **Checked by a separate program:** `java BitLab FILE` dumps 6,000 random inputs with the JDK's answers for 10 methods; `xcheck.py` (Python 3) recomputes them from **strings of 32 '0'/'1' characters** (`count('1')`, `lstrip`, slicing and reversing the string): 0 differ. To show it can fail, it also counts a wrong rotate (`>>` instead of `>>>`): 2,028 of 6,000 differ.
- **The intrinsics:** I ran a small loop with `-XX:+UnlockDiagnosticVMOptions -XX:+PrintIntrinsics`; the JIT reported `Integer.bitCount`, `numberOfLeadingZeros`, `numberOfTrailingZeros`, `reverse`, `reverseBytes` and `Long.bitCount` as `(intrinsic)`. `compress` and `expand` did **not** appear in that run (I don't know why; from memory, they are intrinsics on CPUs with BMI2, which this one has, so perhaps they weren't hot enough). Which instructions are used (`popcnt`, `lzcnt`, `tzcnt`, `bswap`) is **from memory**; I didn't read the machine code.
- **What I changed after a run, disclosed:**
  - **Three of my first planted bugs could never be caught, because they aren't bugs:** `>> 1` instead of `>>> 1` in `bitCount` (the mask `0x55555555` clears bit 31 anyway), `i > 1 << 16` instead of `>=` in `numberOfLeadingZeros` (the one input that goes the other way, 65,536, still comes out right: 15), and `MIN_VALUE >> n` instead of `>>> n` in `highestOneBit` (the extra 1s land above the highest 1 of i, and `i &` removes them). I turned them into a check that proves each one equal to the JDK on all 2^32 ints, and planted three real bugs instead (`STEP2_MASK_AFTER_ADD`, `NLZ_SKIP_8`, `HIGHEST_NO_AND`).
  - **The first full run took 98 s:** every check built a label string such as `"rotateLeft" + d` (millions of strings), and the 2^32 loops ran on one CPU. Labels are now plain constants (the failure messages lost the distance and the mask), and the 2^32 loops run in 65,536 chunks on all CPUs; the counts didn't change.
  - **My first timing was unfair to `numberOfLeadingZeros`:** all eight methods were called through one lambda call site, which the JIT can't inline once it has seen many targets, so the JDK method (timed sixth) looked like 1.91 ns. Each method now has its own loop: 0.28–0.57 ns.
  - **Honest weak spots:** `BITCOUNT_MASK_1F` is caught only by the input −1 (1,138 failed comparisons, all of it −1 in the special pairs; it can't show anywhere else, because only a count of 32 needs the sixth bit), and `HIGHEST_NO_AND` only by 0 (4,892): the `i &` exists only for the input 0.

**What you'll be able to do after this:**
- Explain and write, from memory, the parallel bit count, the binary-search leading-zero count and the reverse-by-swaps, and say what each costs.
- Use the bit methods correctly at their corners (0, negative numbers, shift distances of 32 and more).
- Read JDK code that uses them, such as `HashMap.tableSizeFor`, and choose between them, a lookup table and a loop with real numbers.

---

## 1. Simple explanation
> **In one line:** instead of looking at 32 bits one by one, the JDK treats one `int` as many small counters working at the same time, or halves the problem again and again, so every method takes a fixed handful of steps; then the JIT swaps the whole method for one CPU instruction when it can.
>
> **Picture:** counting the people in a stadium: one person walking along every seat (the loop), or every pair of neighbours writes down their count, then every pair of pairs adds theirs, and so on, until one number is left (the parallel count). Five rounds of additions for 32 seats.

### 1.1 `bitCount`: add neighbours in parallel (SWAR)
**SWAR** means "SIMD within a register": one `int` holds many small numbers side by side, and one `+` adds them all. From `Integer.java` (jdk21u):

```java
@IntrinsicCandidate
public static int bitCount(int i) {
    // HD, Figure 5-2
    i = i - ((i >>> 1) & 0x55555555);
    i = (i & 0x33333333) + ((i >>> 2) & 0x33333333);
    i = (i + (i >>> 4)) & 0x0f0f0f0f;
    i = i + (i >>> 8);
    i = i + (i >>> 16);
    return i & 0x3f;
}
```

- **Line 1:** each 2-bit field `ab` becomes `a + b` (the number of 1s in it). The trick: `2a + b − a = a + b`, so subtracting `(i >>> 1) & 0x55555555` (each field's top bit, moved down) does it without unpacking. Fields can't borrow from their neighbours, since `2a + b ≥ a`.
- **Line 2:** add neighbouring 2-bit counts into 4-bit counts (each ≤ 4, fits).
- **Line 3:** add neighbouring 4-bit counts into bytes. The mask comes **after** the add here: each sum is ≤ 8 and fits in 4 bits, so it can't spill into the next field.
- **Lines 4–5:** fold bytes together; the higher bytes now hold garbage, but the lowest byte holds the total.
- **Line 6:** `& 0x3f` keeps 6 bits, enough for 0 to 32.
- **Simple equivalent:** `int c = 0; for (int p = 0; p < 32; p++) c += (i >>> p) & 1;` O(32) steps. The JDK version: 12 operations, O(1), and no branches. **Kernighan's** `while (i != 0) { i &= i - 1; c++; }` runs once per 1 bit.

### 1.2 `numberOfLeadingZeros` and `numberOfTrailingZeros`: a binary search
```java
@IntrinsicCandidate
public static int numberOfLeadingZeros(int i) {
    // HD, Count leading 0's
    if (i <= 0)
        return i == 0 ? 32 : 0;
    int n = 31;
    if (i >= 1 << 16) { n -= 16; i >>>= 16; }
    if (i >= 1 <<  8) { n -=  8; i >>>=  8; }
    if (i >= 1 <<  4) { n -=  4; i >>>=  4; }
    if (i >= 1 <<  2) { n -=  2; i >>>=  2; }
    return n - (i >>> 1);
}
```
- **Idea:** "Is there a 1 in the top 16 bits?" If yes, there are fewer than 16 leading zeros: subtract 16 and look only at the top half. Then 8, 4, 2, and the last step `n − (i >>> 1)` handles the final 2 bits. 4 questions instead of 32.
- **`i <= 0` first:** a negative number has bit 31 set (0 leading zeros), and 0 has 32; neither fits the search.
- **Trailing zeros** first turn `i` into `~i & (i − 1)`: 1s exactly where `i` has trailing 0s (for `0x1f00` that is `0xff`). Then the same kind of search counts them. For odd `i` that value is 0 (answer 0); for `i = 0` it is −1, and `i & 32` gives 32.
- **Simple equivalent:** walk from bit 31 down (or bit 0 up) until the first 1: O(32). The JDK's: O(1), 5 to 9 operations.
- **Uses:** `31 − numberOfLeadingZeros(x)` is ⌊log₂ x⌋ for x > 0; `numberOfTrailingZeros` gives the index of the lowest 1 bit (how `BitSet.nextSetBit` jumps over zeros, Backend Day 101).

### 1.3 `highestOneBit` and `lowestOneBit`
```java
public static int highestOneBit(int i) { return i & (MIN_VALUE >>> numberOfLeadingZeros(i)); }
public static int lowestOneBit(int i)  { return i & -i; }   // HD, Section 2-1
```
- `MIN_VALUE >>> n` is a single 1 at the position of i's highest 1. For `i = 0`: `n = 32` and `>>> 32` is `>>> 0` (shift counts are taken mod 32), so the mask is `MIN_VALUE`; the `i &` turns it back into 0. That `i &` is there **only** for 0 (the planted bug `HIGHEST_NO_AND` shows it).
- `-i = ~i + 1`: everything above the lowest 1 is flipped, the lowest 1 and the zeros below are kept, so `i & -i` is the lowest 1. `lowestOneBit(MIN_VALUE)` is `MIN_VALUE`.
- Both O(1). **Power of two:** `x > 0 && (x & (x − 1)) == 0`.

### 1.4 `reverse` and `reverseBytes`: swaps
```java
@IntrinsicCandidate
public static int reverse(int i) {
    // HD, Figure 7-1
    i = (i & 0x55555555) << 1 | (i >>> 1) & 0x55555555;
    i = (i & 0x33333333) << 2 | (i >>> 2) & 0x33333333;
    i = (i & 0x0f0f0f0f) << 4 | (i >>> 4) & 0x0f0f0f0f;

    return reverseBytes(i);
}

@IntrinsicCandidate
public static int reverseBytes(int i) {
    return (i << 24)            |
           ((i & 0xff00) << 8)  |
           ((i >>> 8) & 0xff00) |
           (i >>> 24);
}
```
- Swap neighbouring bits, then pairs, then nibbles (4 bits), then the 4 bytes: 5 levels for 32 bits, O(1). `reverseBytes` turns big-endian into little-endian (`0x12345678` → `0x78563412`).
- **Simple equivalent:** `for (p = 0..31) if (bit p) y |= 1 << (31 − p)`: O(32).
- `reverse(1)` is `MIN_VALUE`, a negative number: reversing moves the lowest bit into the sign bit.

### 1.5 `rotateLeft` and `rotateRight`
```java
public static int rotateLeft(int i, int distance)  { return (i << distance) | (i >>> -distance); }
public static int rotateRight(int i, int distance) { return (i >>> distance) | (i << -distance); }
```
- Bits pushed out on one side come back on the other. `-distance` works because Java uses only the low 5 bits of a shift count: `-d` and `32 − d` are the same count, so any distance works, including negative ones and 32 (a full turn: no change).
- **`>>>` is required:** `>>` would copy the sign bit into the gap (the planted bug `ROTATE_SIGNED_SHIFT`). O(1).

### 1.6 `signum`
```java
public static int signum(int i) { return (i >> 31) | (-i >>> 31); }   // HD, Section 2-7
```
`i >> 31` is −1 for negatives and 0 otherwise; `-i >>> 31` is 1 for positives. For `MIN_VALUE`, `-i` is `MIN_VALUE` again, so both parts give −1 | 1 = −1: still right. No branches, O(1).

### 1.7 `compress` and `expand` (Java 19+)
- **`compress(i, mask)`** picks the bits of `i` where `mask` has 1s and packs them at the bottom: `compress(0x12345678, 0xf0f0)` = `0x57`. **`expand`** does the reverse: `expand(0x57, 0xf0f0)` = `0x5070`. (From memory, the x86 instructions `pext` and `pdep` do the same.)
- **How (Hacker's Delight 7-4):** five rounds; in round j, each chosen bit moves right by 2^j if the number of mask zeros to its right has bit j set. `parallelSuffix` computes, for every position at once, whether the count of zeros to its right is odd (a prefix XOR in 5 shifts):

```java
@IntrinsicCandidate
public static int compress(int i, int mask) {
    // See Hacker's Delight (2nd ed) section 7.4 Compress, or Generalized Extract

    i = i & mask; // Clear irrelevant bits
    int maskCount = ~mask << 1; // Count 0's to right

    for (int j = 0; j < 5; j++) {
        // Parallel prefix
        // Mask prefix identifies bits of the mask that have an odd number of 0's to the right
        int maskPrefix = parallelSuffix(maskCount);
        // Bits to move
        int maskMove = maskPrefix & mask;
        // Compress mask
        mask = (mask ^ maskMove) | (maskMove >>> (1 << j));
        // Bits of i to be moved
        int t = i & maskMove;
        // Compress i
        i = (i ^ t) | (t >>> (1 << j));
        // Adjust the mask count by identifying bits that have 0 to the right
        maskCount = maskCount & ~maskPrefix;
    }
    return i;
}
```
- `expand` works out the same five move masks first, then applies the moves in reverse order (left shifts), and finally clears the bits outside the mask. Both O(1) (about 50 operations).
- **Simple equivalent:** walk the 32 positions with a second counter k: O(32).
- **Identities checked in the lab:** `expand(compress(x, m), m) == x & m`.

### 1.8 The `Long` versions
`Long.bitCount` is the same SWAR with one more fold (`i + (i >>> 32)`, mask `0x7f` for 0..64). `Long.numberOfLeadingZeros` and `numberOfTrailingZeros` reuse the `int` versions on one half:

```java
public static int numberOfLeadingZeros(long i) {
    int x = (int)(i >>> 32);
    return x == 0 ? 32 + Integer.numberOfLeadingZeros((int)i)
            : Integer.numberOfLeadingZeros(x);
}
public static int numberOfTrailingZeros(long i) {
    int x = (int)i;
    return x == 0 ? 32 + Integer.numberOfTrailingZeros((int)(i >>> 32))
            : Integer.numberOfTrailingZeros(x);
}
```

### 1.9 After the JIT: intrinsics
An **intrinsic** is a method the JIT compiler knows by name and replaces with its own machine code. The `@IntrinsicCandidate` annotation in the source marks them. On this box `-XX:+PrintIntrinsics` reported `Integer.bitCount`, `numberOfLeadingZeros`, `numberOfTrailingZeros`, `reverse`, `reverseBytes` and `Long.bitCount` as intrinsics; this CPU has the `popcnt`, `bmi1` and `bmi2` features. So the Java code above runs only in the interpreter, before the JIT, and on CPUs without the instruction. It must still be right, which is why the lab checks the Java code itself.

## 2. Key definitions
- **Bit position:** bit 0 is the lowest (value 1), bit 31 the sign bit of an `int`.
- **Two's complement:** how Java stores negative numbers: `-x = ~x + 1`; −1 is all 1s; `MIN_VALUE` is only bit 31.
- **`>>` vs `>>>`:** both shift right; `>>` copies the sign bit into the gap (arithmetic), `>>>` puts in 0s (logical).
- **Shift count masking:** for an `int`, only the low 5 bits of the count are used (`& 31`); for a `long`, the low 6 (`& 63`). So `1 << 32 == 1` and `1 << -1 == MIN_VALUE`.
- **Mask:** a constant whose 1s choose bits: `0x55555555` = `0101…`, every even bit; `0x33333333` = `0011…`; `0x0f0f0f0f` = `00001111…`.
- **SWAR:** many small numbers in one register, added with one instruction.
- **Popcount:** another name for `bitCount` (population count).
- **Hacker's Delight:** Henry S. Warren's book of bit tricks; the JDK comments say "HD" with the section number.
- **Intrinsic:** a method the JIT replaces with special machine code.
- **Branch-free:** code with no `if`, so the CPU never has to guess a jump.

## 3. The program: every method rebuilt, next to the JDK and a slow truth

```java
import java.nio.file.*; import java.util.*;

// Backend Day 125: how Integer's and Long's bit methods work inside (JDK 21). Each method is rebuilt from the jdk21u source
// (Hacker's Delight tricks), then checked against the real JDK method and against a slow bit-by-bit truth.
// java BitLab        -> traces, corners, every check (all 2^32 ints for six methods), 10 planted bugs
// java BitLab FILE   -> also writes the dump for xcheck.py
public class BitLab {
    static String bug = "";
    static boolean is(String b) { return !bug.isEmpty() && bug.equals(b); }   // cheap when no bug is planted

    // ---------- the rebuilds (same algorithms as the JDK source, written out here) ----------
    static int bitCount(int i) {
        i = i - ((i >>> 1) & 0x55555555);   // 16 two-bit counts
        i = is("STEP2_MASK_AFTER_ADD") ? (i + (i >>> 2)) & 0x33333333 : (i & 0x33333333) + ((i >>> 2) & 0x33333333);   // 8 four-bit counts
        i = (i + (i >>> 4)) & 0x0f0f0f0f;                                             // 4 byte counts
        i = i + (i >>> 8);                                                            // garbage above, the sum below
        i = i + (i >>> 16);
        return i & (is("BITCOUNT_MASK_1F") ? 0x1f : 0x3f);                            // 0..32 needs 6 bits
    }
    static int nlz(int i) {
        if (i <= 0 && !is("NLZ_NO_SIGN_CASE")) return i == 0 ? 32 : 0;
        if (i == 0) return 32;
        int n = 31;
        if (i >= 1 << 16) { n -= 16; i >>>= 16; }
        if (i >= 1 << 8 && !is("NLZ_SKIP_8")) { n -= 8; i >>>= 8; }
        if (i >= 1 << 4) { n -= 4; i >>>= 4; }
        if (i >= 1 << 2) { n -= 2; i >>>= 2; }
        return n - (i >>> 1);
    }
    static int ntz(int i) {
        i = ~i & (i - 1);                                     // 1s exactly where i has trailing 0s
        if (i <= 0) return i & 32;                            // i was odd (0 -> 0) or i was 0 (-1 -> 32)
        int n = is("NTZ_N_ZERO") ? 0 : 1;
        if (i > 1 << 16) { n += 16; i >>>= 16; }
        if (i > 1 << 8) { n += 8; i >>>= 8; }
        if (i > 1 << 4) { n += 4; i >>>= 4; }
        if (i > 1 << 2) { n += 2; i >>>= 2; }
        return n + (i >>> 1);
    }
    static int highestOneBit(int i) { return (is("HIGHEST_NO_AND") ? -1 : i) & (Integer.MIN_VALUE >>> nlz(i)); }
    static int lowestOneBit(int i) { return i & -i; }
    static int reverseBytes(int i) { return (i << 24) | ((i & 0xff00) << 8) | ((i >>> 8) & 0xff00) | (i >>> 24); }
    static int reverse(int i) {
        i = (i & 0x55555555) << 1 | (i >>> 1) & 0x55555555;   // swap neighbours
        i = (i & 0x33333333) << 2 | (i >>> 2) & 0x33333333;   // swap pairs
        i = (i & 0x0f0f0f0f) << 4 | (i >>> 4) & 0x0f0f0f0f;   // swap nibbles
        return is("REVERSE_NO_BYTE_SWAP") ? i : reverseBytes(i);
    }
    static int rotateLeft(int i, int d) { return (i << d) | (is("ROTATE_SIGNED_SHIFT") ? i >> -d : i >>> -d); }
    static int signum(int i) { return (i >> 31) | (is("SIGNUM_SIGNED_SHIFT") ? -i >> 31 : -i >>> 31); }
    static int parallelSuffix(int m) { m ^= m << 1; m ^= m << 2; m ^= m << 4; m ^= m << 8; m ^= m << 16; return m; }
    static int compress(int i, int mask) {
        i &= mask; int maskCount = ~mask << 1;
        for (int j = 0; j < (is("COMPRESS_FOUR_ROUNDS") ? 4 : 5); j++) {
            int maskPrefix = parallelSuffix(maskCount), maskMove = maskPrefix & mask;
            mask = (mask ^ maskMove) | (maskMove >>> (1 << j));
            int t = i & maskMove; i = (i ^ t) | (t >>> (1 << j));
            maskCount &= ~maskPrefix;
        }
        return i;
    }
    static int expand(int i, int mask) {                      // the JDK unrolls this; same steps as a loop
        int orig = mask, maskCount = ~mask << 1; int[] move = new int[5];
        for (int j = 0; j < 5; j++) {
            int maskPrefix = parallelSuffix(maskCount); move[j] = maskPrefix & mask;
            mask = (mask ^ move[j]) | (move[j] >>> (1 << j)); maskCount &= ~maskPrefix;
        }
        for (int j = 4; j >= 0; j--) { int t = i << (1 << j); i = (i & ~move[j]) | (t & move[j]); }
        return is("EXPAND_NO_FINAL_MASK") ? i : i & orig;
    }
    static int bitCountL(long i) {
        i = i - ((i >>> 1) & 0x5555555555555555L); i = (i & 0x3333333333333333L) + ((i >>> 2) & 0x3333333333333333L);
        i = (i + (i >>> 4)) & 0x0f0f0f0f0f0f0f0fL; i = i + (i >>> 8); i = i + (i >>> 16); i = i + (i >>> 32); return (int) i & 0x7f;
    }
    static int nlzL(long i) { int x = (int) (i >>> 32); return x == 0 ? 32 + nlz((int) i) : nlz(x); }
    static int ntzL(long i) { int x = (int) i; return x == 0 ? 32 + ntz((int) (i >>> 32)) : ntz(x); }

    // ---------- slow truths: one bit at a time, no tricks ----------
    static boolean bit(int x, int p) { return ((x >>> p) & 1) == 1; }
    static int tCount(int x) { int c = 0; for (int p = 0; p < 32; p++) if (bit(x, p)) c++; return c; }
    static int tNlz(int x) { int c = 0; for (int p = 31; p >= 0 && !bit(x, p); p--) c++; return c; }
    static int tNtz(int x) { int c = 0; for (int p = 0; p < 32 && !bit(x, p); p++) c++; return c; }
    static int tHigh(int x) { for (int p = 31; p >= 0; p--) if (bit(x, p)) return 1 << p; return 0; }
    static int tLow(int x) { for (int p = 0; p < 32; p++) if (bit(x, p)) return 1 << p; return 0; }
    static int tRev(int x) { int y = 0; for (int p = 0; p < 32; p++) if (bit(x, p)) y |= 1 << (31 - p); return y; }
    static int tRevB(int x) { int y = 0; for (int b = 0; b < 4; b++) y |= ((x >>> (8 * b)) & 0xff) << (8 * (3 - b)); return y; }
    static int tRot(int x, int d) { int s = ((d % 32) + 32) % 32, y = 0; for (int p = 0; p < 32; p++) if (bit(x, p)) y |= 1 << ((p + s) % 32); return y; }
    static int tSig(int x) { return x > 0 ? 1 : x < 0 ? -1 : 0; }
    static int tComp(int x, int m) { int y = 0, k = 0; for (int p = 0; p < 32; p++) if (bit(m, p)) { if (bit(x, p)) y |= 1 << k; k++; } return y; }
    static int tExp(int x, int m) { int y = 0, k = 0; for (int p = 0; p < 32; p++) if (bit(m, p)) { if (bit(x, k)) y |= 1 << p; k++; } return y; }
    static int tCountL(long x) { int c = 0; for (int p = 0; p < 64; p++) if ((x >>> p & 1) == 1) c++; return c; }
    static int tNlzL(long x) { int c = 0; for (int p = 63; p >= 0 && (x >>> p & 1) == 0; p--) c++; return c; }
    static int tNtzL(long x) { int c = 0; for (int p = 0; p < 64 && (x >>> p & 1) == 0; p++) c++; return c; }

    // ---------- checks ----------
    static long fails, checks; static String firstFail = "";
    static void eq(String what, long x, long rebuilt, long jdk, long truth) {
        checks++;
        if (rebuilt != truth || jdk != truth) { if (fails++ == 0) firstFail = what + "(" + Long.toHexString(x) + ") rebuilt " + rebuilt + " jdk " + jdk + " truth " + truth; }
    }
    static final int[] SPECIAL = {0, 1, -1, 2, 3, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE + 1, 0x80000001, 0x0000ffff, 0xffff0000, 0x00010000,
            0x55555555, 0xaaaaaaaa, 0x12345678, 0xf0f01234, 0x00001f00, 1 << 16, (1 << 16) - 1, 1 << 8, 255, 256, 4, 7, 8};
    static void checkOne(int x, int m, int d) {
        eq("bitCount", x, bitCount(x), Integer.bitCount(x), tCount(x));
        eq("nlz", x, nlz(x), Integer.numberOfLeadingZeros(x), tNlz(x));
        eq("ntz", x, ntz(x), Integer.numberOfTrailingZeros(x), tNtz(x));
        eq("highestOneBit", x, highestOneBit(x), Integer.highestOneBit(x), tHigh(x));
        eq("lowestOneBit", x, lowestOneBit(x), Integer.lowestOneBit(x), tLow(x));
        eq("reverse", x, reverse(x), Integer.reverse(x), tRev(x));
        eq("reverseBytes", x, reverseBytes(x), Integer.reverseBytes(x), tRevB(x));
        eq("rotateLeft", x, rotateLeft(x, d), Integer.rotateLeft(x, d), tRot(x, d));
        eq("signum", x, signum(x), Integer.signum(x), tSig(x));
        eq("compress", x, compress(x, m), Integer.compress(x, m), tComp(x, m));
        eq("expand", x, expand(x, m), Integer.expand(x, m), tExp(x, m));
        checks++; if (expand(compress(x, m), m) != (x & m)) { if (fails++ == 0) firstFail = "expand(compress) != x & m"; }
        long lx = ((long) x << 32) ^ (m & 0xffffffffL) ^ ((long) d << 7);
        eq("Long.bitCount", lx, bitCountL(lx), Long.bitCount(lx), tCountL(lx));
        eq("Long.nlz", lx, nlzL(lx), Long.numberOfLeadingZeros(lx), tNlzL(lx));
        eq("Long.ntz", lx, ntzL(lx), Long.numberOfTrailingZeros(lx), tNtzL(lx));
    }
    static int randomInt(Random r) {                         // mixes uniform ints with sparse, dense and short ones so every branch is reached
        return switch (r.nextInt(5)) { case 0 -> r.nextInt(); case 1 -> r.nextInt() & r.nextInt() & r.nextInt(); case 2 -> r.nextInt() | r.nextInt() | r.nextInt();
            case 3 -> r.nextInt() >>> r.nextInt(32); default -> r.nextInt() << r.nextInt(32); };
    }
    static long exhaustiveFails;
    // all 2^32 ints, in 65,536 chunks of 65,536 run on all CPUs (a sum of counts, so the order doesn't change the answer)
    static long allInts(java.util.function.IntToLongFunction badCount) {
        return java.util.stream.IntStream.range(0, 1 << 16).parallel().mapToLong(c -> {
            long bad = 0; for (int lo = 0; lo < 1 << 16; lo++) bad += badCount.applyAsLong(c << 16 | lo); return bad; }).sum();
    }
    static void exhaustive() {                               // the rebuild must equal the JDK method (the truth was checked on random ints)
        exhaustiveFails = allInts(i -> (bitCount(i) != Integer.bitCount(i) ? 1 : 0) + (nlz(i) != Integer.numberOfLeadingZeros(i) ? 1 : 0)
                + (ntz(i) != Integer.numberOfTrailingZeros(i) ? 1 : 0) + (reverse(i) != Integer.reverse(i) ? 1 : 0)
                + (highestOneBit(i) != Integer.highestOneBit(i) ? 1 : 0) + (signum(i) != Integer.signum(i) ? 1 : 0));
    }
    // three changes that look like bugs but are not
    static int bitCountSignedShift(int i) { i = i - ((i >> 1) & 0x55555555); i = (i & 0x33333333) + ((i >>> 2) & 0x33333333); i = (i + (i >>> 4)) & 0x0f0f0f0f; i = i + (i >>> 8); i = i + (i >>> 16); return i & 0x3f; }
    static int nlzGreater(int i) {
        if (i <= 0) return i == 0 ? 32 : 0;
        int n = 31; if (i > 1 << 16) { n -= 16; i >>>= 16; } if (i >= 1 << 8) { n -= 8; i >>>= 8; } if (i >= 1 << 4) { n -= 4; i >>>= 4; } if (i >= 1 << 2) { n -= 2; i >>>= 2; }
        return n - (i >>> 1);
    }
    static int highestSignedShift(int i) { return i & (Integer.MIN_VALUE >> Integer.numberOfLeadingZeros(i)); }
    static StringBuilder dump;
    static void checkAll() {
        fails = 0; checks = 0; firstFail = "";
        for (int x : SPECIAL) for (int m : SPECIAL) for (int d : new int[]{0, 1, 31, 32, 33, -1, -31, -32, 64, Integer.MIN_VALUE}) checkOne(x, m, d);
        Random r = new Random(12501);
        for (int t = 0; t < 300_000; t++) {
            int x = randomInt(r), m = randomInt(r), d = r.nextInt(141) - 70; checkOne(x, m, d);
            if (dump != null && t < 6000) dump.append(String.format("%d %d %d %d %d %d %d %d %d %d %d %d %d%n", x, m, d, Integer.bitCount(x), Integer.numberOfLeadingZeros(x),
                    Integer.numberOfTrailingZeros(x), Integer.highestOneBit(x), Integer.reverse(x), Integer.reverseBytes(x), Integer.rotateLeft(x, d), Integer.signum(x),
                    Integer.compress(x, m), Integer.expand(x, m)));
        }
    }

    static String b(int x) { String s = String.format("%32s", Integer.toBinaryString(x)).replace(' ', '0'); return s.replaceAll("(.{8})(?!$)", "$1_"); }
    static void traces() {
        int x = 0xF0F01234;
        System.out.println("=== bitCount(0xf0f01234), the HD steps ===");
        int i = x;                                    System.out.println("x                     " + b(i));
        i = i - ((i >>> 1) & 0x55555555);             System.out.println("16 two-bit counts     " + b(i));
        i = (i & 0x33333333) + ((i >>> 2) & 0x33333333); System.out.println("8 four-bit counts     " + b(i));
        i = (i + (i >>> 4)) & 0x0f0f0f0f;             System.out.printf("4 byte counts         %s  = %d %d %d %d%n", b(i), i >>> 24, i >>> 16 & 255, i >>> 8 & 255, i & 255);
        i = i + (i >>> 8); i = i + (i >>> 16);        System.out.printf("after +>>>8 +>>>16    %s  & 0x3f = %d (Integer.bitCount says %d)%n", b(i), i & 0x3f, Integer.bitCount(x));
        System.out.println("=== numberOfLeadingZeros(0x00001f00), a binary search ===");
        i = 0x00001f00; int n = 31;
        for (int s : new int[]{16, 8, 4, 2}) { boolean big = i >= 1 << s; if (big) { n -= s; i >>>= s; } System.out.printf("i >= 1<<%-2d? %-5s n = %2d, i = %s%n", s, big, n, Integer.toBinaryString(i)); }
        System.out.printf("n - (i >>> 1) = %d - %d = %d (JDK %d)%n", n, i >>> 1, n - (i >>> 1), Integer.numberOfLeadingZeros(0x00001f00));
        System.out.println("=== numberOfTrailingZeros(0x00001f00): ~i & (i - 1) keeps only the trailing zeros, as 1s ===");
        System.out.println("~i & (i - 1) = " + b(~0x1f00 & (0x1f00 - 1)) + " -> " + Integer.numberOfTrailingZeros(0x1f00));
        System.out.println("=== reverse(0x00000001) and reverseBytes(0x12345678) ===");
        System.out.printf("reverse(1) = %s = %d (MIN_VALUE); reverseBytes(0x12345678) = 0x%08x%n", b(Integer.reverse(1)), Integer.reverse(1), Integer.reverseBytes(0x12345678));
        System.out.println("=== compress and expand with mask 0x0000f0f0 ===");
        System.out.printf("compress(0x12345678, 0xf0f0) = 0x%x (the 5 and the 7 picked out, packed low)%n", Integer.compress(0x12345678, 0xf0f0));
        System.out.printf("expand(0x57, 0xf0f0)         = 0x%x (spread back into the mask's places)%n", Integer.expand(0x57, 0xf0f0));
        System.out.println("=== corners ===");
        System.out.printf("bitCount(-1)=%d nlz(0)=%d ntz(0)=%d nlz(-1)=%d highestOneBit(0)=%d highestOneBit(-5)=%d lowestOneBit(MIN)=%d%n", Integer.bitCount(-1),
                Integer.numberOfLeadingZeros(0), Integer.numberOfTrailingZeros(0), Integer.numberOfLeadingZeros(-1), Integer.highestOneBit(0), Integer.highestOneBit(-5), Integer.lowestOneBit(Integer.MIN_VALUE));
        System.out.printf("rotateLeft(0x80000001, 1)=0x%x  rotateLeft(x, 32)==x %b  rotateLeft(x, -1)==rotateRight(x, 1) %b  rotateLeft(x, 33)==rotateLeft(x, 1) %b%n",
                Integer.rotateLeft(0x80000001, 1), Integer.rotateLeft(x, 32) == x, Integer.rotateLeft(x, -1) == Integer.rotateRight(x, 1), Integer.rotateLeft(x, 33) == Integer.rotateLeft(x, 1));
        System.out.printf("1 << 32 = %d, 1 << -1 = %d, 1L << 32 = %d, -8 >> 1 = %d, -8 >>> 1 = %d%n", 1 << 32, 1 << -1, 1L << 32, -8 >> 1, -8 >>> 1);
        System.out.printf("signum(MIN)=%d signum(0)=%d signum(7)=%d; Long.bitCount(-1L)=%d Long.nlz(1L)=%d; toBinaryString(5)=\"%s\" (no padding)%n",
                Integer.signum(Integer.MIN_VALUE), Integer.signum(0), Integer.signum(7), Long.bitCount(-1L), Long.numberOfLeadingZeros(1L), Integer.toBinaryString(5));
        System.out.printf("rotate with 32 - d instead of -d agrees on every d in -70..70: %b (shift counts are taken mod 32)%n",
                java.util.stream.IntStream.rangeClosed(-70, 70).allMatch(d -> ((x << d) | (x >>> (32 - d))) == Integer.rotateLeft(x, d)));
    }

    public static void main(String[] a) throws Exception {
        traces();
        if (a.length > 0) dump = new StringBuilder();
        checkAll();
        if (a.length > 0) Files.writeString(Path.of(a[0]), dump);
        dump = null;
        System.out.printf("random + special inputs: %,d comparisons (rebuild = JDK = bit-by-bit truth), %d failed%n", checks, fails);
        exhaustive(); System.out.printf("all 4,294,967,296 ints: bitCount, nlz, ntz, reverse, highestOneBit, signum rebuilt vs JDK: %d differ%n", exhaustiveFails);
        System.out.printf("not a bug: bitCount with >> 1 instead of >>> 1             differs from the JDK on %d of 4,294,967,296 ints%n", allInts(i -> bitCountSignedShift(i) != Integer.bitCount(i) ? 1 : 0));
        System.out.printf("not a bug: nlz with i > 1 << 16 instead of >=              differs from the JDK on %d of 4,294,967,296 ints%n", allInts(i -> nlzGreater(i) != Integer.numberOfLeadingZeros(i) ? 1 : 0));
        System.out.printf("not a bug: highestOneBit with MIN_VALUE >> instead of >>>  differs from the JDK on %d of 4,294,967,296 ints%n", allInts(i -> highestSignedShift(i) != Integer.highestOneBit(i) ? 1 : 0));
        String[] bugs = {"STEP2_MASK_AFTER_ADD", "BITCOUNT_MASK_1F", "NLZ_NO_SIGN_CASE", "NLZ_SKIP_8", "NTZ_N_ZERO", "HIGHEST_NO_AND",
                "REVERSE_NO_BYTE_SWAP", "ROTATE_SIGNED_SHIFT", "SIGNUM_SIGNED_SHIFT", "COMPRESS_FOUR_ROUNDS", "EXPAND_NO_FINAL_MASK"};
        int caught = 0;
        for (String bg : bugs) {
            bug = bg; checkAll(); bug = ""; if (fails > 0) caught++;
            System.out.printf("bug %-22s failed %,9d of %,d  first: %s%n", bg, fails, checks, firstFail);
        }
        System.out.println("planted bugs caught: " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
=== bitCount(0xf0f01234), the HD steps ===
x                     11110000_11110000_00010010_00110100
16 two-bit counts     10100000_10100000_00010001_00100100
8 four-bit counts     01000000_01000000_00010001_00100001
4 byte counts         00000100_00000100_00000010_00000011  = 4 4 2 3
after +>>>8 +>>>16    00000100_00001000_00001010_00001101  & 0x3f = 13 (Integer.bitCount says 13)
=== numberOfLeadingZeros(0x00001f00), a binary search ===
i >= 1<<16? false n = 31, i = 1111100000000
i >= 1<<8 ? true  n = 23, i = 11111
i >= 1<<4 ? true  n = 19, i = 1
i >= 1<<2 ? false n = 19, i = 1
n - (i >>> 1) = 19 - 0 = 19 (JDK 19)
=== numberOfTrailingZeros(0x00001f00): ~i & (i - 1) keeps only the trailing zeros, as 1s ===
~i & (i - 1) = 00000000_00000000_00000000_11111111 -> 8
=== reverse(0x00000001) and reverseBytes(0x12345678) ===
reverse(1) = 10000000_00000000_00000000_00000000 = -2147483648 (MIN_VALUE); reverseBytes(0x12345678) = 0x78563412
=== compress and expand with mask 0x0000f0f0 ===
compress(0x12345678, 0xf0f0) = 0x57 (the 5 and the 7 picked out, packed low)
expand(0x57, 0xf0f0)         = 0x5070 (spread back into the mask's places)
=== corners ===
bitCount(-1)=32 nlz(0)=32 ntz(0)=32 nlz(-1)=0 highestOneBit(0)=0 highestOneBit(-5)=-2147483648 lowestOneBit(MIN)=-2147483648
rotateLeft(0x80000001, 1)=0x3  rotateLeft(x, 32)==x true  rotateLeft(x, -1)==rotateRight(x, 1) true  rotateLeft(x, 33)==rotateLeft(x, 1) true
1 << 32 = 1, 1 << -1 = -2147483648, 1L << 32 = 4294967296, -8 >> 1 = -4, -8 >>> 1 = 2147483644
signum(MIN)=-1 signum(0)=0 signum(7)=1; Long.bitCount(-1L)=64 Long.nlz(1L)=63; toBinaryString(5)="101" (no padding)
rotate with 32 - d instead of -d agrees on every d in -70..70: true (shift counts are taken mod 32)
random + special inputs: 4,593,750 comparisons (rebuild = JDK = bit-by-bit truth), 0 failed
all 4,294,967,296 ints: bitCount, nlz, ntz, reverse, highestOneBit, signum rebuilt vs JDK: 0 differ
not a bug: bitCount with >> 1 instead of >>> 1             differs from the JDK on 0 of 4,294,967,296 ints
not a bug: nlz with i > 1 << 16 instead of >=              differs from the JDK on 0 of 4,294,967,296 ints
not a bug: highestOneBit with MIN_VALUE >> instead of >>>  differs from the JDK on 0 of 4,294,967,296 ints
bug STEP2_MASK_AFTER_ADD   failed   131,443 of 4,593,750  first: bitCount(ffffffffffffffff) rebuilt 7 jdk 32 truth 32
bug BITCOUNT_MASK_1F       failed     1,138 of 4,593,750  first: bitCount(ffffffffffffffff) rebuilt 0 jdk 32 truth 32
bug NLZ_NO_SIGN_CASE       failed   370,886 of 4,593,750  first: Long.nlz(ffffffffffffff80) rebuilt -2147483616 jdk 0 truth 0
bug NLZ_SKIP_8             failed   364,569 of 4,593,750  first: Long.nlz(f80) rebuilt 26 jdk 52 truth 52
bug NTZ_N_ZERO             failed   359,950 of 4,593,750  first: Long.ntz(80) rebuilt 6 jdk 7 truth 7
bug HIGHEST_NO_AND         failed     4,892 of 4,593,750  first: highestOneBit(0) rebuilt -2147483648 jdk 0 truth 0
bug REVERSE_NO_BYTE_SWAP   failed   299,134 of 4,593,750  first: reverse(1) rebuilt 128 jdk -2147483648 truth -2147483648
bug ROTATE_SIGNED_SHIFT    failed   103,729 of 4,593,750  first: rotateLeft(ffffffff80000000) rebuilt -1 jdk 1 truth 1
bug SIGNUM_SIGNED_SHIFT    failed   179,152 of 4,593,750  first: signum(1) rebuilt -1 jdk 1 truth 1
bug COMPRESS_FOUR_ROUNDS   failed   157,296 of 4,593,750  first: compress(ffffffffffffffff) rebuilt 65536 jdk 1 truth 1
bug EXPAND_NO_FINAL_MASK   failed   485,711 of 4,593,750  first: expand(1) rebuilt 1 jdk 0 truth 0
planted bugs caught: 11 of 11
```

**What the output shows:**
- **The traces:** `bitCount(0xf0f01234)` goes 16 two-bit counts → 8 four-bit counts → bytes 4, 4, 2, 3 → 13. `numberOfLeadingZeros(0x1f00)`: no 1 in the top 16, a 1 in the top 8 of what's left, and so on: 19.
- **4,593,750 comparisons, 0 failed,** and **0 differ on all 2^32 ints** for the six methods with branches or tricky masks.
- **Three look-alikes that are not bugs,** each proven equal on all 2^32 ints: worth knowing in a code review, where a "fix" to `>>>` changes nothing.
- **11 planted bugs, all caught.** The weakest: `BITCOUNT_MASK_1F` (only −1 has 32 ones), `HIGHEST_NO_AND` (only 0). Tests of bit code must include 0, −1 and `MIN_VALUE`.

**The independent Python check** (strings of '0' and '1', run on the dump):

```python
# Independent check for Backend Day 125: every dumped int recomputed with Python strings of 32 '0'/'1' characters (no bit tricks)
import sys
def s32(x): return format(x & 0xFFFFFFFF, '032b')                 # bit 31 first
def i32(s): v = int(s, 2); return v - (1 << 32) if v >> 31 else v
def bitcount(x): return s32(x).count('1')
def nlz(x): s = s32(x); return len(s) - len(s.lstrip('0'))
def ntz(x): s = s32(x); return len(s) - len(s.rstrip('0'))
def highest(x): s = s32(x); k = s.find('1'); return 0 if k < 0 else i32('0' * k + '1' + '0' * (31 - k))
def rev(x): return i32(s32(x)[::-1])
def revbytes(x): s = s32(x); return i32(s[24:] + s[16:24] + s[8:16] + s[:8])
def rotl(x, d, arithmetic=False):
    d %= 32; s = s32(x)
    if arithmetic and d and s[0] == '1': return i32(s[d:] + '1' * d)   # the planted bug's model: >> drags the sign in
    return i32(s[d:] + s[:d])
def signum(x): return (x > 0) - (x < 0)
def compress(x, m): xs, ms = s32(x)[::-1], s32(m)[::-1]; picked = ''.join(b for b, k in zip(xs, ms) if k == '1'); return i32((picked[::-1] or '0').zfill(32))
def expand(x, m):
    xs, ms = s32(x)[::-1], s32(m)[::-1]; out, j = [], 0
    for k in ms:
        if k == '1': out.append(xs[j]); j += 1
        else: out.append('0')
    return i32(''.join(out)[::-1])
names = ['bitCount', 'nlz', 'ntz', 'highestOneBit', 'reverse', 'reverseBytes', 'rotateLeft', 'signum', 'compress', 'expand']
bad = {n: 0 for n in names}; wrong_rot = 0; lines = open(sys.argv[1]).read().split('\n')[:-1]
for ln in lines:
    x, m, d, *got = map(int, ln.split())
    exp = [bitcount(x), nlz(x), ntz(x), highest(x), rev(x), revbytes(x), rotl(x, d), signum(x), compress(x, m), expand(x, m)]
    for n, g, e in zip(names, got, exp): bad[n] += g != e
    wrong_rot += got[6] != rotl(x, d, True)
print(f'{len(lines):,} dumped ints, 10 methods each: {sum(bad.values())} differ' + (' (' + ', '.join(f'{n} {v}' for n, v in bad.items() if v) + ')' if any(bad.values()) else ''))
print(f'a wrong rotate (>> instead of >>>) would differ on {wrong_rot:,} of them')
```

Real output:

```text
6,000 dumped ints, 10 methods each: 0 differ
a wrong rotate (>> instead of >>>) would differ on 2,028 of them
```

## 4. Timed: what the methods cost

```java
import java.util.*;
// Backend Day 125, timed: ns per call for bitCount and numberOfLeadingZeros, the JDK method (a CPU instruction after the JIT)
// vs the same Java code rebuilt (no intrinsic) vs a bit-by-bit loop vs a 256-entry table. 1,048,576 random ints, best of 5 rounds after warm-up.
public class BitTimed {
    static final byte[] TABLE = new byte[256];
    static { for (int i = 0; i < 256; i++) TABLE[i] = (byte) Integer.bitCount(i); }
    static int hd(int i) { i = i - ((i >>> 1) & 0x55555555); i = (i & 0x33333333) + ((i >>> 2) & 0x33333333); i = (i + (i >>> 4)) & 0x0f0f0f0f; i = i + (i >>> 8); i = i + (i >>> 16); return i & 0x3f; }
    static int loop(int i) { int c = 0; while (i != 0) { c += i & 1; i >>>= 1; } return c; }
    static int kernighan(int i) { int c = 0; while (i != 0) { i &= i - 1; c++; } return c; }
    static int table(int i) { return TABLE[i & 255] + TABLE[i >>> 8 & 255] + TABLE[i >>> 16 & 255] + TABLE[i >>> 24]; }
    static int nlzHd(int i) { if (i <= 0) return i == 0 ? 32 : 0; int n = 31; if (i >= 1 << 16) { n -= 16; i >>>= 16; } if (i >= 1 << 8) { n -= 8; i >>>= 8; } if (i >= 1 << 4) { n -= 4; i >>>= 4; } if (i >= 1 << 2) { n -= 2; i >>>= 2; } return n - (i >>> 1); }
    static int nlzLoop(int i) { int c = 0; for (int p = 31; p >= 0 && (i >>> p & 1) == 0; p--) c++; return c; }
    // one loop per method (no shared lambda call site, so each loop is compiled for its own method)
    static long s0(int[] a) { long s = 0; for (int x : a) s += Integer.bitCount(x); return s; }
    static long s1(int[] a) { long s = 0; for (int x : a) s += hd(x); return s; }
    static long s2(int[] a) { long s = 0; for (int x : a) s += kernighan(x); return s; }
    static long s3(int[] a) { long s = 0; for (int x : a) s += loop(x); return s; }
    static long s4(int[] a) { long s = 0; for (int x : a) s += table(x); return s; }
    static long s5(int[] a) { long s = 0; for (int x : a) s += Integer.numberOfLeadingZeros(x); return s; }
    static long s6(int[] a) { long s = 0; for (int x : a) s += nlzHd(x); return s; }
    static long s7(int[] a) { long s = 0; for (int x : a) s += nlzLoop(x); return s; }
    static long run(int k, int[] a) { return switch (k) { case 0 -> s0(a); case 1 -> s1(a); case 2 -> s2(a); case 3 -> s3(a); case 4 -> s4(a); case 5 -> s5(a); case 6 -> s6(a); default -> s7(a); }; }
    static long sink;
    static double time(int k, int[] a) {
        double best = 1e18;
        for (int round = 0; round < 15; round++) {
            long t = System.nanoTime(); sink += run(k, a); t = System.nanoTime() - t;
            if (round >= 10) best = Math.min(best, (double) t / a.length);
        }
        return best;
    }
    public static void main(String[] args) {
        int[] a = new int[1 << 20]; Random r = new Random(12502); for (int i = 0; i < a.length; i++) a[i] = r.nextInt() >>> r.nextInt(32);
        String[] names = {"Integer.bitCount", "bitCount rebuilt (HD)", "bitCount, Kernighan x &= x - 1", "bitCount, bit-by-bit loop", "bitCount, 256-entry table",
                "Integer.numberOfLeadingZeros", "nlz rebuilt (HD)", "nlz, bit-by-bit loop"};
        for (int i = 0; i < names.length; i++) System.out.printf("%-32s %6.2f ns per call%n", names[i], time(i, a));
        System.out.println(sink == 42 ? "" : "(checksum printed so the JIT can't skip the work: " + (sink & 0xffff) + ")");
    }
}
```

Real output (JDK 21):

```text
Integer.bitCount                   0.36 ns per call
bitCount rebuilt (HD)              1.43 ns per call
bitCount, Kernighan x &= x - 1    11.19 ns per call
bitCount, bit-by-bit loop         15.97 ns per call
bitCount, 256-entry table          1.06 ns per call
Integer.numberOfLeadingZeros       0.35 ns per call
nlz rebuilt (HD)                  14.00 ns per call
nlz, bit-by-bit loop              12.76 ns per call
(checksum printed so the JIT can't skip the work: 7300)
```

| Method (1,048,576 random ints, best of 5 rounds, 7 runs) | ns per call |
|---|---|
| `Integer.bitCount` (intrinsic) | 0.28–0.38 |
| the same SWAR code, rebuilt (no intrinsic) | 1.37–1.53 |
| a 256-entry table, 4 lookups | 0.95–0.98 |
| Kernighan `x &= x − 1` | 10.64–11.53 |
| bit-by-bit loop | 14.71–16.07 |
| `Integer.numberOfLeadingZeros` (intrinsic) | 0.28–0.57 |
| the same binary search, rebuilt | 13.33–14.16 |
| bit-by-bit loop from the top | 12.86–14.36 |

- **The intrinsics win by a lot:** one instruction (from memory) inside a loop the JIT can also unroll and overlap.
- **The SWAR rebuild is still fast** (about 1.4 ns): 12 operations and no branches. The **table** is even a little faster here (about 1 ns, four lookups in a 256-byte table that stays in the fastest cache), but it costs memory and cache space that a bigger program needs for other things; a 65,536-entry table would no longer fit in the fastest cache (from memory).
- **The rebuilt `numberOfLeadingZeros` is as slow as the loop here:** its four `if`s depend on the data, and with random inputs the CPU guesses them wrong often; each wrong guess costs several ns. Branch-free code (like `bitCount`) doesn't have that problem. This is why the JIT intrinsic matters most for the binary searches.
- **Loops cost what they loop:** Kernighan's runs once per 1 bit (about 8 here, since every input is shifted right by a random amount), the plain loop once per bit up to the highest 1 (about 16 here).

## 5. Patterns in production practice
- **`HashMap` rounds capacities with `numberOfLeadingZeros`** (from `HashMap.tableSizeFor`, jdk21u):

```java
static final int tableSizeFor(int cap) {
    int n = -1 >>> Integer.numberOfLeadingZeros(cap - 1);
    return (n < 0) ? 1 : (n >= MAXIMUM_CAPACITY) ? MAXIMUM_CAPACITY : n + 1;
}
```
  `-1 >>> nlz(cap − 1)` is all 1s up to the highest bit of `cap − 1`; plus 1 is the next power of two ≥ cap. For cap = 1, `cap − 1 = 0` and `nlz(0) = 32`, and `-1 >>> 32` is `-1 >>> 0 = -1` (counts mod 32), so `n < 0` covers it (and cap = 0). Backend Day 76 covers why the table size must be a power of two.
- **`BitSet`** uses `Long.bitCount` for `cardinality()` and `Long.numberOfTrailingZeros` in `nextSetBit` (Backend Day 101).
- **Bitmap-indexed nodes:** a HAMT finds a child's slot with `bitCount(bitmap & (bit − 1))` (LLD Day 81); roaring bitmaps count containers with `bitCount` (LLD Day 82).
- **log₂ and sizes:** `31 − numberOfLeadingZeros(x)` for "how many bits does x need", bucket indexes in histograms, the level of a skip list.
- **Hashing:** `rotateLeft` mixes bits in many hash functions (from memory: MurmurHash3, xxHash).
- **Endianness:** `reverseBytes` converts a value read in one byte order to the other; `ByteBuffer.order(...)` (Backend Day 71) does it for you.
- **Don't write your own** loops or tables for these: the JDK methods are clearer and, after the JIT, faster.

## 6. Java built-ins used today, explained
- **`Integer.toBinaryString(x)`:** the binary digits **without** leading zeros (`5` → `"101"`), negatives as 32 digits (two's complement). The lab pads with `String.format("%32s", …).replace(' ', '0')`.
- **`String.replaceAll("(.{8})(?!$)", "$1_")`:** a regex that puts `_` after every 8 characters except at the end, for readable traces. O(length).
- **`IntStream.range(0, 1 << 16).parallel().mapToLong(…).sum()`:** splits the 65,536 chunks over the common fork–join pool (Backend Day 88); a sum doesn't depend on order, so the output is the same every run.
- **`java.util.function.IntToLongFunction`:** a lambda `int → long` without boxing.
- **`Random(seed)`:** the same inputs every run (Backend Day 119).
- **`Files.writeString`:** writes the dump in one call.
- **`switch` with `->`** (`randomInt`): a switch expression (Backend Day 124).
- **`System.nanoTime()`:** a monotonic timer for `BitTimed`; only differences are meaningful.

## 7. Common mistakes
1. `>>` where `>>>` is needed (rotations, unsigned shifts): the sign bit spreads.
2. Expecting `1 << 32` to be 0, or `x >>> 32` to be 0: counts are mod 32 (mod 64 for `long`); use `1L << 32` for a `long`.
3. Forgetting that `numberOfLeadingZeros(0)` is 32, so `31 − nlz(0)` is −1, not a log.
4. `Integer.toBinaryString` for fixed-width output: it has no leading zeros.
5. `Long.bitCount` returns an `int`, and `Integer.bitCount(longValue)` doesn't compile without a cast (which drops the top 32 bits).
6. Testing bit code without 0, −1 and `MIN_VALUE`: the planted bugs `BITCOUNT_MASK_1F` and `HIGHEST_NO_AND` hide everywhere else.
7. Assuming `reverse(x)` of a small positive number is positive (`reverse(1)` is `MIN_VALUE`).
8. "Fixing" code that isn't broken: `>> 1` before `& 0x55555555` is fine.
9. Writing loops or lookup tables for popcount in hot code when the JDK method is an intrinsic.
10. Timing several implementations through one lambda call site: the JIT stops inlining it and every result gets slower.

## 8. Every-corner checklist
- [ ] `bitCount`: 0 → 0, −1 → 32, `MIN_VALUE` → 1; `Long.bitCount(-1L)` → 64.
- [ ] `numberOfLeadingZeros`: 0 → 32, negatives → 0, 1 → 31; `Long.numberOfLeadingZeros(1L)` → 63.
- [ ] `numberOfTrailingZeros`: 0 → 32, odd → 0.
- [ ] `highestOneBit`: 0 → 0, negatives → `MIN_VALUE`; `lowestOneBit(MIN_VALUE)` → `MIN_VALUE`.
- [ ] `reverse(1)` → `MIN_VALUE`; `reverseBytes(0x12345678)` → `0x78563412`.
- [ ] Rotations by 0, 32, 33, −1, −32, `Integer.MIN_VALUE`: counts taken mod 32.
- [ ] `signum(MIN_VALUE)` → −1.
- [ ] `compress` / `expand` with mask 0 (→ 0) and −1 (unchanged); `expand(compress(x, m), m) == x & m`.
- [ ] `tableSizeFor(0)` and `tableSizeFor(1)` → 1.

## 9. Interview questions with answers
1. **Count the 1 bits of an int without a loop.** SWAR: 2-bit sums with `i − ((i >>> 1) & 0x55555555)`, then 4-bit sums, then bytes, then fold; or simply `Integer.bitCount`, which the JIT makes one instruction.
2. **Is n a power of two?** `n > 0 && (n & (n − 1)) == 0`: subtracting 1 clears the only 1 bit and sets the bits below.
3. **The next power of two ≥ n?** `n <= 1 ? 1 : 1 << (32 − Integer.numberOfLeadingZeros(n − 1))` (for n ≤ 2^30); that is what `HashMap.tableSizeFor` does.
4. **`>>` vs `>>>`?** `>>` keeps the sign (fills with the sign bit), `>>>` fills with 0s.
5. **How does `numberOfLeadingZeros` work?** A binary search: check the top 16 bits, then 8, 4, 2, adjusting the count; 0 and negatives are handled first.
6. **What is `i & -i`?** The lowest 1 bit of i (two's complement flips everything above it).
7. **Why does `rotateLeft(i, d)` use `i >>> -d`?** Shift counts are taken mod 32, so `-d` is `32 − d`, and it works for every d, including 0 and negatives.
8. **What is an intrinsic?** A method the JIT replaces with special machine code (here a single CPU instruction); the Java body is the fallback.
9. **What do `compress` and `expand` do?** Gather the bits chosen by a mask into the low end, and scatter low bits back into the mask's positions (Java 19+; like `pext`/`pdep`, from memory).
10. **How would you test bit code?** Every value if you can (2^32 ints take seconds on 8 CPUs), a slow bit-by-bit truth, special values (0, −1, `MIN_VALUE`, alternating patterns), and planted bugs.

## 10. Scenario-based questions
1. **"A code review says `>> 1` in our popcount must be `>>> 1`."** Check the mask after it: with `& 0x55555555` the sign copy is cleared, so the code is correct (proven on all 2^32 ints in the lab). Changing it is harmless but not a fix.
2. **"Our 'next power of two' returns 0 for big inputs."** `1 << 32` is 1, and above 2^30 the answer doesn't fit in an `int`: cap it (as `HashMap` does at 2^30) or use `long`.
3. **"Our bitmap index counts set bits with a loop and it's the top of the profile."** Use `Long.bitCount` per 64-bit word: an intrinsic, about 50× faster than a bit-by-bit loop here.
4. **"A hash function ported from C gives different results in Java for negative keys."** C's rotate is on unsigned values; in Java use `Integer.rotateLeft` (or `>>>`), never `>>`.
5. **"Bytes from a network header come out scrambled."** Byte order: the header is big-endian; read with `ByteBuffer` in the right order, or apply `Integer.reverseBytes`.
6. **"Log of a size shows −1."** `31 − numberOfLeadingZeros(0)`: guard zero.

## 11. Practice tasks and quick revision
**Practice:** [day-125-practice-problems.md](day-125-practice-problems.md): 12 problems.

**Tasks:**
1. Trace `bitCount(0xdeadbeef)` by hand through the five lines and check with `Integer.bitCount` (24).
2. Write `numberOfLeadingZeros` as a binary search for a `long` without calling the `int` version, and test it against `Long.numberOfLeadingZeros` on special values and a million random ones.
3. Run your own loop with `-XX:+UnlockDiagnosticVMOptions -XX:+PrintIntrinsics` and find which methods became intrinsics.

**Quick revision:**
- `bitCount`: 2-bit sums (`i − ((i >>> 1) & 0x55…)`), 4-bit, bytes, fold, `& 0x3f`; branch-free, O(1).
- `numberOfLeadingZeros` / `TrailingZeros`: binary search 16-8-4-2; 0 → 32; trailing uses `~i & (i − 1)`.
- `highestOneBit = i & (MIN_VALUE >>> nlz(i))` (the `i &` is for 0); `lowestOneBit = i & -i`.
- `reverse`: swap 1, 2, 4 bits, then bytes; `reverse(1) = MIN_VALUE`.
- Rotations use `>>>` and `-d`; shift counts are mod 32 (`1 << 32 == 1`).
- `compress`/`expand`: gather/scatter by a mask in 5 rounds (Java 19+).
- After the JIT: intrinsics (0.3–0.6 ns here vs about 15 ns for loops).

