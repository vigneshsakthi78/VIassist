# Backend Day 73: Random Numbers in Java (what `java.util.Random` really is, a 48-bit linear congruential generator you can rewrite in five lines; why the same seed gives the same sequence and two outputs give away all the future ones; modulo bias and the `Math.abs(Integer.MIN_VALUE)` trap; why an LCG's low bits repeat with period 2; shuffles that look right and aren't, and Fisher–Yates; `nextDouble`'s 53 bits; reservoir sampling; `ThreadLocalRandom`, `SplittableRandom`, the JDK 17 `RandomGenerator` family and `SecureRandom`; timed: 9.33–10.41 ns a call for `Random`, 3.95–4.34 ns for `ThreadLocalRandom`, 97.9–106.5 ns for `SecureRandom`, and a shared `Random` across 8 threads at 30.5–48.2 ns a call)

**Goal:**
- Know what each Java random number generator is for, and pick the right one: reproducible tests and simulations, fast random choices in a busy server, and anything an attacker must not guess (tokens, passwords, session ids, keys).
- Turn random bits into the thing you need without bias: an index in a range, a shuffle, a sample, a weighted choice, a token.
- Ready for: "Is `Random` thread-safe? Is it fast?", "Why not `Math.abs(r.nextInt()) % n`?", "How do you shuffle a list correctly?", "How do you generate a password-reset token?", "How do you pick k random rows from a stream you can't hold in memory?", "How do you make a randomised test reproducible?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `RandLab` printed the same output on 6 runs (md5 `2fbc13a0`), and the pasted output is a 7th. Every number it prints comes from a seeded generator or is a true/false whose answer doesn't depend on chance in practice (two unseeded generators agreeing on a 64-bit value). `Random`'s algorithm is specified in its Javadoc, so these values are the same on every JDK, as I know it; the `SecureRandom` algorithm name (`NativePRNG`) is this box's default on Linux.
- `RandBench` runs each measurement twice in one JVM and prints the second; its times are ranges over 7 runs (6 before the build plus the one pasted).
- What I say about the JDK's internals (an `AtomicLong` inside `Random`, where `ThreadLocalRandom` keeps its state, what `NativePRNG` reads, what `UUID.randomUUID` uses), about JEP 356 and about other languages is as I know it, not something these programs show.
- **What the runs showed:**
  - **The algorithm:** a five-line hand-written LCG produced the same `nextInt` and `nextDouble` values as `new Random(42)`, and from two outputs of an unknown `Random` I recovered its state in 31,672 tries and predicted the next 5 outputs, all right.
  - **Bias:** `(x >>> 1) % 1,500,000,000` landed in the lower half 65.06% of the time over 10,000,000 draws (exactly 65.08% in theory), against 50.00% for `nextInt(n)`. `Math.abs(Integer.MIN_VALUE) % 10` is −8.
  - **Shuffles:** "swap each element with any position" made some permutations of 6 elements 4.97 times as likely as others; Fisher–Yates gave each of the 720 exactly once, and matched `Collections.shuffle` element for element.
  - **Timed:** one thread: 9.33–10.41 ns a call for `Random`, 3.95–4.34 for `ThreadLocalRandom`, 3.59–4.29 for `SplittableRandom`, 97.9–106.5 for `SecureRandom` and 198.0–231.2 for `UUID.randomUUID()`. One `Random` shared by 8 threads: 30.5–48.2 ns a call of wall time, against 0.31–0.64 for `ThreadLocalRandom`.
- It builds on backend [Day 43](day-43-applied-cryptography.md) (keys and tokens), [Day 66](day-66-unique-ids-uuid-snowflake-sequences.md) (UUIDs), [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (why a contended CAS is slow) and [Day 71](day-71-bits-and-binary-data.md)–[72](day-72-floating-point-in-java.md) (bits and doubles).

---

## 1. Simple explanation
> **In one line:** a pseudo-random generator is a deterministic function that turns a seed into a long sequence that looks random, so the seed decides everything, and "looks random" is not "can't be guessed".
>
> **Picture:** a huge book of numbers printed in advance; the seed says which page to start on, and anyone who sees two lines can find the page.

`new Random(42)` doesn't produce randomness; it computes. Its state is 48 bits, and each call does `state = state × 0x5DEECE66D + 11 (mod 2^48)` and returns the top bits. The same seed always gives the same sequence, which is exactly what you want in a test or a simulation. It is also why `Random` must never generate anything secret: the sequence is a straight line through a small space, and two outputs pin down the rest. For secrets, `SecureRandom` reads entropy from the operating system. Between the two, `ThreadLocalRandom` and `SplittableRandom` are fast generators for servers and parallel code, and turning random bits into a range, a shuffle or a sample has its own traps.

## 2. Key definitions
> **In one line:** the vocabulary of random numbers.
>
> **Picture:** the labels on the book of numbers.

- **PRNG (pseudo-random number generator):** a deterministic algorithm with a state; a **seed** sets the state.
- **LCG (linear congruential generator):** state = (a × state + c) mod m; `java.util.Random` uses a = 0x5DEECE66D, c = 11, m = 2^48, and scrambles the seed by XOR with a first.
- **Period:** how long before the sequence repeats: 2^48 for `Random`'s state; only 2 for its lowest bit.
- **CSPRNG (cryptographically secure PRNG):** a generator whose next output can't be predicted from previous ones without the seed: `SecureRandom`.
- **Entropy:** unpredictability from outside the program (the OS gathers it from hardware events); a CSPRNG is seeded with it.
- **Uniform:** every outcome equally likely. **Bias:** some outcomes more likely, usually from a range that doesn't divide evenly.
- **Rejection sampling:** throw away draws that would cause bias and draw again.
- **Fisher–Yates shuffle:** for i from the end down, swap element i with a random j in [0, i]; every permutation exactly once.
- **Reservoir sampling:** keep k items from a stream of unknown length, each with probability k/n at the end.
- **SplitMix64 / LXM:** fast, statistically strong non-cryptographic generators: `SplittableRandom` is SplitMix64; JDK 17 added the LXM family (`L64X128MixRandom` and others) behind the `RandomGenerator` interface.

## 3. The program: what Java's generators do
> **In one line:** every rule above, printed by real code.
>
> **Picture:** opening the book of numbers at known pages and checking each line.

```java
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

public class RandLab {                                                          // what java.util.Random and friends actually do; every number below comes from a seeded generator
    static final long MULT = 0x5DEECE66DL, ADD = 0xBL, MASK = (1L << 48) - 1;
    static long state;                                                          // a hand-written copy of Random's 48-bit LCG
    static void seed(long s) { state = (s ^ MULT) & MASK; }
    static int next(int bits) { state = (state * MULT + ADD) & MASK; return (int) (state >>> (48 - bits)); }

    public static void main(String[] a) {
        System.out.println("1. java.util.Random is a 48-bit linear congruential generator");
        Random r = new Random(42); seed(42);
        for (int i = 0; i < 3; i++) { int x = r.nextInt(), y = next(32); System.out.printf("   new Random(42).nextInt() #%d = %11d, by hand = %11d, same: %b%n", i + 1, x, y, x == y); }

        System.out.println("2. Same seed, same sequence");
        Random p = new Random(1_733_563_200_000L), q = new Random(1_733_563_200_000L); boolean same = true;
        for (int i = 0; i < 1_000; i++) same &= p.nextLong() == q.nextLong();
        System.out.println("   two Randoms seeded with the same millisecond agree on 1,000 longs: " + same);
        System.out.println("   two new Random() (no seed) give the same first long: " + (new Random().nextLong() == new Random().nextLong()));

        System.out.println("3. Predicting Random from two outputs");
        Random secret = new Random(987_654_321L); int o1 = secret.nextInt(), o2 = secret.nextInt(); long found = -1; int tries = 0;
        for (long low = 0; low < (1L << 16); low++) {                           // nextInt() shows the top 32 of 48 bits; try all 65,536 values of the hidden 16
            tries++; long s = ((long) o1 << 16 | low) & MASK;
            if ((int) (((s * MULT + ADD) & MASK) >>> 16) == o2) { found = (s * MULT + ADD) & MASK; break; }
        }
        state = found; int hit = 0; StringJoiner pred = new StringJoiner(" ");
        for (int i = 0; i < 5; i++) { int guess = next(32); pred.add(String.valueOf(guess)); if (guess == secret.nextInt()) hit++; }
        System.out.printf("   outputs seen: %d %d; state found after %,d tries; next 5 predicted: %d of 5 right%n", o1, o2, tries, hit);

        System.out.println("4. Modulo bias");
        int n = 1_500_000_000; long src = 1L << 31, lowHits = src % n;           // x in [0, 2^31): residues below 2^31 mod n have two sources, the rest one
        System.out.printf("   (x >>> 1) %% %,d: %,d residues have 2 sources, %,d have 1%n", n, lowHits, n - lowHits);
        System.out.printf("   exact chance of landing in the lower half [0, %,d): %.4f (fair: 0.5000)%n", n / 2, (double) (2 * Math.min(lowHits, n / 2) + Math.max(0, n / 2 - lowHits)) / src);
        Random b = new Random(4); int biased = 0, fair = 0, draws = 10_000_000;
        for (int i = 0; i < draws; i++) { if ((b.nextInt() >>> 1) % n < n / 2) biased++; if (b.nextInt(n) < n / 2) fair++; }
        System.out.printf("   over %,d draws: modulo %.4f, nextInt(n) %.4f%n", draws, (double) biased / draws, (double) fair / draws);
        System.out.println("   Math.abs(Integer.MIN_VALUE) = " + Math.abs(Integer.MIN_VALUE) + ", so Math.abs(x) % 10 = " + Math.abs(Integer.MIN_VALUE) % 10 + "; Math.floorMod(x, 10) = " + Math.floorMod(Integer.MIN_VALUE, 10));

        System.out.println("5. The low bits of an LCG are not random");
        seed(42); StringBuilder low = new StringBuilder(), low3 = new StringBuilder();
        for (int i = 0; i < 16; i++) { next(32); low.append(state & 1); low3.append(state & 7).append(i < 15 ? "," : ""); }
        Random h = new Random(42); StringBuilder high = new StringBuilder(); for (int i = 0; i < 16; i++) high.append(h.nextInt(2));
        System.out.println("   lowest state bit, 16 steps:      " + low + "   (period 2)");
        System.out.println("   lowest 3 state bits, 16 steps:   " + low3 + "   (period 8)");
        System.out.println("   Random.nextInt(2), which uses the top bit: " + high);

        System.out.println("6. Shuffles: every permutation must be equally likely");
        for (int m = 3; m <= 6; m++) {
            Map<String, Integer> naive = new HashMap<>(); enumerate(m, 0, ident(m), naive, false);
            Map<String, Integer> fy = new HashMap<>(); enumerate(m, m - 1, ident(m), fy, true);
            int lo = Collections.min(naive.values()), hi = Collections.max(naive.values()), paths = naive.values().stream().mapToInt(Integer::intValue).sum();
            System.out.printf("   n=%d: swap with any j: %,d paths onto %d permutations, each %d to %d times (most likely %.2fx the least); Fisher-Yates: %d paths, each once: %b%n",
                m, paths, naive.size(), lo, hi, (double) hi / lo, fy.values().stream().mapToInt(Integer::intValue).sum(), fy.size() == fact(m) && fy.values().stream().allMatch(c -> c == 1));
        }
        List<Integer> l1 = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7, 8)); Collections.shuffle(l1, new Random(7));
        int[] l2 = { 1, 2, 3, 4, 5, 6, 7, 8 }; Random s7 = new Random(7); for (int i = l2.length; i > 1; i--) { int j = s7.nextInt(i), t = l2[i - 1]; l2[i - 1] = l2[j]; l2[j] = t; }
        System.out.println("   Collections.shuffle(1..8, new Random(7)) = " + l1 + ", hand-written Fisher-Yates = " + Arrays.toString(l2));

        System.out.println("7. nextDouble uses 53 bits and never returns 1.0");
        r = new Random(42); seed(42); double d1 = r.nextDouble(), d2 = (((long) next(26) << 27) + next(27)) * 0x1.0p-53;
        System.out.println("   new Random(42).nextDouble() = " + d1 + ", by hand = " + d2 + ", same: " + (d1 == d2));
        System.out.println("   the largest possible value: (2^53 - 1) / 2^53 = " + ((1L << 53) - 1) * 0x1.0p-53 + "; (int) (that * 10) = " + (int) (((1L << 53) - 1) * 0x1.0p-53 * 10));

        System.out.println("8. Reservoir sampling: 2 of 5, 100,000 times");
        Random rs = new Random(8); int[] cnt = new int[5];
        for (int t = 0; t < 100_000; t++) { int[] res = { 0, 1 }; for (int i = 2; i < 5; i++) { int j = rs.nextInt(i + 1); if (j < 2) res[j] = i; } cnt[res[0]]++; cnt[res[1]]++; }
        System.out.println("   times each item was picked (fair: 40,000): " + Arrays.toString(cnt));

        System.out.println("9. The other generators");
        try { ThreadLocalRandom.current().setSeed(1); System.out.println("   ThreadLocalRandom.setSeed worked"); }
        catch (UnsupportedOperationException e) { System.out.println("   ThreadLocalRandom.current().setSeed(1): UnsupportedOperationException"); }
        SplittableRandom sr = new SplittableRandom(7); long z = 7; boolean mix = true;
        for (int i = 0; i < 1_000; i++) { z += 0x9E3779B97F4A7C15L; mix &= sr.nextLong() == mix64(z); }
        System.out.println("   new SplittableRandom(7) equals SplitMix64 by hand for 1,000 longs: " + mix);
        RandomGenerator g1 = RandomGenerator.of("L64X128MixRandom"), g2 = RandomGenerator.of("L64X128MixRandom");
        System.out.println("   two unseeded L64X128MixRandom give the same first long: " + (g1.nextLong() == g2.nextLong()));
        var f = java.util.random.RandomGeneratorFactory.<RandomGenerator>of("L64X128MixRandom");
        System.out.println("   seeded with 7 twice, the same first long: " + (f.create(7).nextLong() == f.create(7).nextLong()) + "; JDK default RandomGenerator: " + RandomGenerator.getDefault().getClass().getSimpleName());

        System.out.println("10. SecureRandom");
        SecureRandom sec = new SecureRandom(); byte[] b1 = new byte[16], b2 = new byte[16]; sec.nextBytes(b1); new SecureRandom().nextBytes(b2);
        System.out.println("   default algorithm on this box: " + sec.getAlgorithm() + "; two instances' 16 bytes equal: " + Arrays.equals(b1, b2));
        SecureRandom seeded = new SecureRandom(); seeded.setSeed(42); SecureRandom seeded2 = new SecureRandom(); seeded2.setSeed(42);
        System.out.println("   two SecureRandoms given setSeed(42): same first long: " + (seeded.nextLong() == seeded2.nextLong()) + " (the seed is added to, not replacing, the OS entropy)");
    }
    static long mix64(long z) { z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int[] ident(int n) { int[] p = new int[n]; for (int i = 0; i < n; i++) p[i] = i; return p; }
    static int fact(int n) { return n <= 1 ? 1 : n * fact(n - 1); }
    static void enumerate(int n, int i, int[] p, Map<String, Integer> out, boolean fisherYates) {   // every sequence of random choices, each equally likely
        if (fisherYates ? i == 0 : i == n) { out.merge(Arrays.toString(p), 1, Integer::sum); return; }
        int choices = fisherYates ? i + 1 : n;                                  // naive: swap p[i] with any j in [0, n); Fisher-Yates: swap p[i] with j in [0, i]
        for (int j = 0; j < choices; j++) {
            int t = p[i]; p[i] = p[j]; p[j] = t;
            enumerate(n, fisherYates ? i - 1 : i + 1, p, out, fisherYates);
            t = p[i]; p[i] = p[j]; p[j] = t;
        }
    }
}
```

Real output (JDK 21):

```text
1. java.util.Random is a 48-bit linear congruential generator
   new Random(42).nextInt() #1 = -1170105035, by hand = -1170105035, same: true
   new Random(42).nextInt() #2 =   234785527, by hand =   234785527, same: true
   new Random(42).nextInt() #3 = -1360544799, by hand = -1360544799, same: true
2. Same seed, same sequence
   two Randoms seeded with the same millisecond agree on 1,000 longs: true
   two new Random() (no seed) give the same first long: false
3. Predicting Random from two outputs
   outputs seen: 1314001072 -327325441; state found after 31,672 tries; next 5 predicted: 5 of 5 right
4. Modulo bias
   (x >>> 1) % 1,500,000,000: 647,483,648 residues have 2 sources, 852,516,352 have 1
   exact chance of landing in the lower half [0, 750,000,000): 0.6508 (fair: 0.5000)
   over 10,000,000 draws: modulo 0.6506, nextInt(n) 0.5000
   Math.abs(Integer.MIN_VALUE) = -2147483648, so Math.abs(x) % 10 = -8; Math.floorMod(x, 10) = 2
5. The low bits of an LCG are not random
   lowest state bit, 16 steps:      0101010101010101   (period 2)
   lowest 3 state bits, 16 steps:   6,1,0,3,2,5,4,7,6,1,0,3,2,5,4,7   (period 8)
   Random.nextInt(2), which uses the top bit: 1010010110100001
6. Shuffles: every permutation must be equally likely
   n=3: swap with any j: 27 paths onto 6 permutations, each 4 to 5 times (most likely 1.25x the least); Fisher-Yates: 6 paths, each once: true
   n=4: swap with any j: 256 paths onto 24 permutations, each 8 to 15 times (most likely 1.88x the least); Fisher-Yates: 24 paths, each once: true
   n=5: swap with any j: 3,125 paths onto 120 permutations, each 16 to 47 times (most likely 2.94x the least); Fisher-Yates: 120 paths, each once: true
   n=6: swap with any j: 46,656 paths onto 720 permutations, each 32 to 159 times (most likely 4.97x the least); Fisher-Yates: 720 paths, each once: true
   Collections.shuffle(1..8, new Random(7)) = [1, 3, 7, 2, 5, 4, 8, 6], hand-written Fisher-Yates = [1, 3, 7, 2, 5, 4, 8, 6]
7. nextDouble uses 53 bits and never returns 1.0
   new Random(42).nextDouble() = 0.7275636800328681, by hand = 0.7275636800328681, same: true
   the largest possible value: (2^53 - 1) / 2^53 = 0.9999999999999999; (int) (that * 10) = 9
8. Reservoir sampling: 2 of 5, 100,000 times
   times each item was picked (fair: 40,000): [40128, 39847, 39995, 39909, 40121]
9. The other generators
   ThreadLocalRandom.current().setSeed(1): UnsupportedOperationException
   new SplittableRandom(7) equals SplitMix64 by hand for 1,000 longs: true
   two unseeded L64X128MixRandom give the same first long: false
   seeded with 7 twice, the same first long: true; JDK default RandomGenerator: L32X64MixRandom
10. SecureRandom
   default algorithm on this box: NativePRNG; two instances' 16 bytes equal: false
   two SecureRandoms given setSeed(42): same first long: false (the seed is added to, not replacing, the OS entropy)
```

What it shows:
- **1. The algorithm:** five lines (scramble the seed, multiply, add, mask to 48 bits, take the top 32) reproduce `new Random(42)` exactly. That is the whole generator.
- **2. Seeds:**
  - **Same seed:** two generators with the same seed agreed on 1,000 longs. That's why seeding with `System.currentTimeMillis()` is a bug: two servers or two requests in the same millisecond get the same "random" values.
  - **No seed:** `new Random()` with no seed differs each time (as I know it, it mixes a seed-uniquifier counter with `System.nanoTime()`).
- **3. Prediction:** `nextInt()` shows 32 of the 48 state bits. Trying all 65,536 values of the hidden 16 bits, the one that produces the second output is the state. It was found after 31,672 tries, under a millisecond, and the next 5 outputs were predicted exactly. A token, coupon or password made with `Random` can be predicted by anyone who sees two others.
- **4. Modulo bias:**
  - 2^31 values don't split evenly into 1,500,000,000 residues: the first 647,483,648 residues have two sources, the rest one. So `% n` lands in the lower half 65.08% of the time, and 65.06% over 10,000,000 draws. `nextInt(n)` rejects the uneven tail and gave 50.00%.
  - With a small n (say 6) the bias is about 1 in 358 million, but it's never zero unless n is a power of two.
  - `Math.abs(Integer.MIN_VALUE)` is still negative, so `Math.abs(x) % 10` can be −8: an `ArrayIndexOutOfBoundsException` once in 4 billion calls. Use `nextInt(n)`, or `Math.floorMod`.
- **5. Low bits:**
  - The lowest bit of an LCG's state alternates 0, 1, 0, 1, and the lowest 3 bits repeat every 8 steps.
  - `Random` hides this by returning the top bits, and `nextInt(2)` gave a normal-looking 1010010110100001.
  - A hand-rolled `state = state * a + c` used as `state % 2` gives a coin that alternates.
- **6. Shuffles:**
  - "For each position i, swap with any j in [0, n)" has n^n equally likely paths onto n! permutations. n^n isn't a multiple of n!, so some permutations must come up more often: from 1.25 times at n = 3 to 4.97 times at n = 6.
  - Fisher–Yates (swap i with j in [0, i]) has exactly n! paths, one per permutation.
  - `Collections.shuffle` is Fisher–Yates from the end, and with the same seed it gave the same order as the hand-written one.
- **7. `nextDouble`:** 26 + 27 bits make a 53-bit integer, times 2^−53. The largest value is 0.9999999999999999, so `(int) (nextDouble() * 10)` is at most 9 and never 10.
- **8. Reservoir sampling:** keeping 2 of 5 items over 100,000 runs picked each item 39,847 to 40,128 times, against 40,000 for a fair pick.
- **9. Other generators:**
  - **`ThreadLocalRandom`:** it refuses `setSeed`, so it can't be made reproducible; use a seeded `SplittableRandom` or `RandomGenerator` in tests.
  - **`SplittableRandom`:** it is SplitMix64: add the golden-ratio constant, then mix. My hand version matched it on 1,000 values.
  - **The JDK 17 family:** `RandomGenerator.of("L64X128MixRandom")` without a seed differs each time; with a seed from its factory, it is reproducible. The JDK's default `RandomGenerator` is `L32X64MixRandom`.
- **10. `SecureRandom`:** the default here is `NativePRNG` (backed by the OS, as I know it). Two instances given `setSeed(42)` still differed: on this provider, the seed adds to the OS entropy and doesn't replace it. Don't rely on that either way: some other `SecureRandom` algorithms (`SHA1PRNG` seeded before first use, as I know it) *are* deterministic.

## 4. Speed and contention, timed
> **In one line:** the fast generators cost a few nanoseconds a call; `SecureRandom` costs about 97.9–106.5 ns; one `Random` shared by 8 threads is the slowest of all per call.
>
> **Picture:** the book of numbers on one desk, with eight clerks queueing to read the next line.

```java
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.random.RandomGenerator;

public class RandBench {                                                        // how fast each generator is, alone and shared by 8 threads
    static volatile long sink;
    static double single(RandomGenerator g, int n) {                            // ns a call for nextInt(1000) on one thread
        long t0 = System.nanoTime(), acc = 0; for (int i = 0; i < n; i++) acc += g.nextInt(1000); sink = acc; return (System.nanoTime() - t0) / (double) n;
    }
    static double shared(int threads, int each, boolean threadLocal, Random one) throws Exception {   // ns a call, wall time over all calls
        ExecutorService ex = Executors.newFixedThreadPool(threads); CountDownLatch go = new CountDownLatch(1); List<Future<Long>> fs = new ArrayList<>();
        for (int t = 0; t < threads; t++) fs.add(ex.submit(() -> { go.await(); long acc = 0; for (int i = 0; i < each; i++) acc += threadLocal ? ThreadLocalRandom.current().nextInt(1000) : one.nextInt(1000); return acc; }));
        long t0 = System.nanoTime(); go.countDown(); long acc = 0; for (Future<Long> f : fs) acc += f.get(); double ns = (System.nanoTime() - t0) / (double) (threads * (long) each);
        sink = acc; ex.shutdown(); return ns;
    }
    public static void main(String[] a) throws Exception {
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            int n = 20_000_000;
            double r = single(new Random(1), n), tl = single(ThreadLocalRandom.current(), n), sp = single(new SplittableRandom(1), n),
                   lx = single(RandomGenerator.of("L64X128MixRandom"), n), se = single(new SecureRandom(), n / 20);
            long t0 = System.nanoTime(); for (int i = 0; i < 200_000; i++) sink += UUID.randomUUID().getLeastSignificantBits(); double uu = (System.nanoTime() - t0) / 200_000.0;
            double sh1 = shared(1, 4_000_000, false, new Random(1)), sh8 = shared(8, 4_000_000, false, new Random(1)), tl8 = shared(8, 4_000_000, true, null);
            if (round == 0) continue;
            System.out.println("one thread, nextInt(1000):");
            System.out.printf("  Random                 %6.2f ns a call%n  ThreadLocalRandom      %6.2f ns a call%n  SplittableRandom       %6.2f ns a call%n  L64X128MixRandom       %6.2f ns a call%n  SecureRandom           %6.1f ns a call%n  UUID.randomUUID()      %6.1f ns a call%n", r, tl, sp, lx, se, uu);
            System.out.println("8 threads, 4,000,000 calls each (wall time per call over all threads):");
            System.out.printf("  one shared Random, 1 thread    %6.2f ns a call%n  one shared Random, 8 threads   %6.2f ns a call%n  ThreadLocalRandom, 8 threads   %6.2f ns a call%n", sh1, sh8, tl8);
            System.out.printf("  shared Random, 8 threads against 1: %.1fx slower per call%n", sh8 / sh1);
        }
    }
}
```

Real output (JDK 21):

```text
one thread, nextInt(1000):
  Random                   9.49 ns a call
  ThreadLocalRandom        4.05 ns a call
  SplittableRandom         4.29 ns a call
  L64X128MixRandom         4.33 ns a call
  SecureRandom            105.2 ns a call
  UUID.randomUUID()       213.6 ns a call
8 threads, 4,000,000 calls each (wall time per call over all threads):
  one shared Random, 1 thread      9.55 ns a call
  one shared Random, 8 threads    43.56 ns a call
  ThreadLocalRandom, 8 threads     0.37 ns a call
  shared Random, 8 threads against 1: 4.6x slower per call
```

Over 7 runs:
- **One thread:**
  - **`Random`:** 9.33–10.41 ns a call. Each call updates the state with a compare-and-set on an `AtomicLong` (as I know it), even when only one thread uses it.
  - **The others:** `ThreadLocalRandom` took 3.95–4.34 ns, `SplittableRandom` 3.59–4.29 ns, and `L64X128MixRandom` 4.29–4.51 ns, with no atomic update.
  - **`SecureRandom`:** 97.9–106.5 ns, about 10 times `Random`. Fine for tokens and keys, too slow for a hot loop of simulations.
  - **`UUID.randomUUID()`:** 198.0–231.2 ns: 16 bytes from a shared `SecureRandom` plus formatting the version bits.
- **8 threads:**
  - **One shared `Random`:** 30.5–48.2 ns a call of wall time, 3.1–5.0 times one thread's 9.43–9.88 ns. With perfect sharing, 8 threads would be 8 times faster than one, so the contention made it at least 24 times worse than that. Every thread fights over one compare-and-set (Day 69).
  - **`ThreadLocalRandom` on each thread:** 0.31–0.64 ns a call of wall time: no shared state, so the 8 threads run in parallel.
- **What to use:** `ThreadLocalRandom.current()` in server code, called each time rather than stored in a field (as I know it, the returned object only works on its own thread); a seeded `SplittableRandom` or `RandomGenerator` for reproducible simulations and tests; `SecureRandom`, one shared instance, for anything secret.

## 5. Patterns in production practice
> **In one line:** where random numbers show up in real services, and the habit for each.
>
> **Picture:** the book of numbers in each room of the house.

- **Tokens, password resets, session ids, API keys:** `SecureRandom` with 128 bits or more, encoded without bias (base64url, or P12's rejection for a custom alphabet). Never `Random`, `Math.random` or a timestamp.
- **Retry jitter and backoff (Day 29):** `ThreadLocalRandom.current().nextLong(lo, hi)`. Predictability doesn't matter; contention does.
- **Load balancing and sampling:** "power of two choices" picks two backends at random and uses the less loaded one. Log sampling (keep 1%) uses `nextInt(100) == 0`, or a hash of the trace id so that every service keeps the same traces.
- **A/B tests and feature flags (Day 62):** don't draw at random per request; hash the user id with the experiment name, so a user stays in the same group.
- **Tests:** seed from a value the test prints, so a failing random test can be rerun exactly (property-based testing tools do this, as I know them). Never seed with the time and throw the seed away.
- **Shuffling and sampling data:** `Collections.shuffle(list, rng)`; reservoir sampling for streams; Floyd's algorithm for k distinct ids out of a large range (P10).
- **Weighted choices:** cumulative weights and binary search (P08), or an alias table (P09) when the weights are fixed and the draws are many.

## 6. Java built-ins used today, explained
> **In one line:** the JDK pieces for randomness.
>
> **Picture:** the tools on the printer's bench.

- **`java.util.Random`:** a thread-safe 48-bit LCG. `nextInt(bound)` uses rejection, with a fast path for powers of two. `nextDouble` uses 53 bits; `nextGaussian` uses the polar method and caches the second value, as I know it. `Math.random()` uses one shared `Random`.
- **`ThreadLocalRandom.current()`:** a per-thread generator, not seedable, the right default in servers. It has `nextInt(origin, bound)` and `nextLong(origin, bound)`.
- **`SplittableRandom`:** SplitMix64; `split()` makes an independent child for a fork/join task. It isn't thread-safe: give each task its own.
- **`RandomGenerator` (JDK 17):**
  - A common interface for all of them, with `RandomGenerator.of(name)` and `RandomGeneratorFactory`.
  - The LXM algorithms and `Xoshiro256PlusPlus`, among others.
  - `RandomGenerator.getDefault()` is `L32X64MixRandom`.
- **`SecureRandom`:** `new SecureRandom()` takes the platform default (`NativePRNG` here). `SecureRandom.getInstanceStrong()` may block waiting for entropy on some systems, as I know it, so don't use it on a request path. `nextBytes` is the core call.
- **`Collections.shuffle(list, rnd)`:** Fisher–Yates from the end. For a large non-random-access list, it copies the list into an array first.
- **`UUID.randomUUID()`:** a version 4 UUID, 122 random bits from `SecureRandom`.
- **`Math.floorMod(x, n)`:** a non-negative remainder for positive n, unlike `%`.

## 7. Common mistakes
> **In one line:** the random-number bugs that ship.
>
> **Picture:** the printer's misprints.

1. `Random` or `Math.random` for tokens, passwords or session ids.
2. Seeding with `System.currentTimeMillis()`: two instances in the same millisecond agree.
3. Creating a `new Random()` for every call in a hot path, or seeding a new one from a counter.
4. `Math.abs(r.nextInt()) % n`: modulo bias, and a negative result once in 2^32 calls.
5. `(int) (Math.random() * n)` is fine; `Math.round(Math.random() * n)` is biased (the ends get half a share) and can return n.
6. Using an LCG's low bits (`state % 2`) in a hand-rolled generator.
7. The naive shuffle: swapping with any position instead of [0, i].
8. Sorting with a random comparator to shuffle: it breaks the comparator contract and is biased.
9. One `Random` shared by many threads in a hot loop: contention.
10. Storing `ThreadLocalRandom.current()` in a field and using it from other threads.
11. A random test that can't be rerun because its seed was never printed.
12. Assuming `SecureRandom.setSeed` makes it reproducible, or that it never does.

## 8. Every-corner checklist
> **In one line:** what to check before saying the randomness is right.
>
> **Picture:** the printer's checklist before a run.

- Secret or not? Secret → `SecureRandom`, at least 128 bits, unbiased encoding.
- Reproducible or not? Reproducible → a seeded generator, with the seed logged. Not → `ThreadLocalRandom`.
- Ranges: `nextInt(n)` or `nextInt(origin, bound)`, never `%` or `Math.abs`; check n > 0.
- Shuffles and samples: Fisher–Yates, reservoir, Floyd; test the distribution with exact enumeration for small n.
- Threads: no shared `Random` in hot code; `SplittableRandom.split()` per task.
- Edge cases: n = 1, n = 2^31 − 1, an empty list, k = 0 and k = n, weights of 0.

## 9. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards with a page of the book on the back.

1. **What is `java.util.Random`?** A 48-bit LCG: multiply by 0x5DEECE66D, add 11, keep 48 bits, return the top bits. Five lines reproduced it here.
2. **Is it secure?** No: two outputs gave away the state in 31,672 tries and the next 5 outputs exactly. Use `SecureRandom`.
3. **Is it thread-safe?** Yes, but every call is a CAS on one variable; shared by 8 threads it took 30.5–48.2 ns a call against 0.31–0.64 for `ThreadLocalRandom`.
4. **What's wrong with `Math.abs(r.nextInt()) % n`?** Modulo bias (65% in the lower half for n = 1.5 billion), and `Math.abs(MIN_VALUE)` is negative.
5. **How does `nextInt(n)` avoid bias?** It rejects draws from the uneven top slice and draws again; for a power of two it takes the top bits.
6. **How do you shuffle?** Fisher–Yates: from the end, swap i with a random j in [0, i]. Swapping with any j made some orders of 6 items 4.97 times as likely.
7. **How do you sample k items from a huge stream?** Reservoir sampling: keep the first k; the i-th item (0-based) replaces a random slot with probability k/(i + 1).
8. **How do you make a password-reset token?** 16 or more bytes from one shared `SecureRandom`, base64url-encoded; store a hash of it with an expiry.
9. **How do you make random tests reproducible?** Seed a `SplittableRandom` (or a `RandomGenerator`) from a value you print, and accept that value as an input to rerun.
10. **`ThreadLocalRandom` or `SplittableRandom`?** `ThreadLocalRandom` for a server's everyday randomness; `SplittableRandom` when you need seeds and independent streams for parallel tasks.
11. **How fast is `SecureRandom`?** About 97.9–106.5 ns a call here, about 10 times `Random`: fine for tokens, not for simulations.
12. **Does `nextDouble()` ever return 1.0?** No; at most 1 − 2^−53, so `(int) (nextDouble() * n)` is in [0, n).

## 10. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the printer's incident book.

1. **Two pods generated the same "random" invite codes.** Both seeded `Random` with the startup millisecond. Use `SecureRandom` for codes; never seed with the time.
2. **A coupon generator's codes were guessed by a customer.** They came from `Random`; two codes reveal the state. Use `SecureRandom` and at least 64 bits per code, and rate-limit redemption.
3. **One server in a pool gets 30% more traffic.** The balancer picks `Math.abs(hash) % n`, or a modulo of a range that doesn't divide evenly. Use `nextInt(n)` or consistent hashing.
4. **A rare `ArrayIndexOutOfBoundsException: -8`.** `Math.abs(x) % 10` with x = `Integer.MIN_VALUE`. Use `Math.floorMod` or `nextInt(10)`.
5. **Throughput drops when the jitter code runs under load.** Every thread draws from one static `Random`. Use `ThreadLocalRandom.current()`.
6. **A flaky test can't be reproduced.** It seeds from the time and doesn't log the seed. Print the seed, and let the test take it as a parameter.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the printer's homework and pocket card.

- **Practice:** [Day 73 practice problems](day-73-practice-problems.md): 12 problems checked against Python (Random's `nextInt` by hand, `nextInt(bound)` exactly, modulo bias counted, predicting `Random` from two outputs, `Collections.shuffle` by hand, the naive shuffle's bias, reservoir sampling, a weighted choice, Vose's alias table, Floyd's sample of k distinct, SplitMix64, and unbiased tokens from random bytes).
- **Quick revision:**
  - `Random` = 48-bit LCG: reproducible, predictable, thread-safe but contended.
  - Secrets: `SecureRandom`. Servers: `ThreadLocalRandom.current()`. Tests and simulations: seeded `SplittableRandom` or `RandomGenerator`, with the seed printed.
  - Ranges: `nextInt(n)`, not `%`; `Math.abs(MIN_VALUE) < 0`.
  - Shuffle: Fisher–Yates, j in [0, i]. Sample: reservoir or Floyd.
  - `nextDouble()` < 1.0; tokens: 128 bits, unbiased encoding.
