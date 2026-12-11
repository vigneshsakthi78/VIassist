# Backend Day 119: How `java.util.Random` Works Inside (one **48-bit number** is the whole state; every call moves it with `state = state × 0x5DEECE66D + 0xB` and keeps the **low 48 bits**, then hands out its **top** bits; `new Random(seed)` first **scrambles** the seed with an XOR; `nextInt(bound)` takes the **high** bits for a power of two and otherwise **rejects** the last, partial block so every answer is equally likely; `nextDouble` glues **26 + 27** bits; `nextGaussian` makes **two** values with the polar method and keeps the second for the next call; the state lives in an `AtomicLong`, so threads that share one `Random` **fight** over it; and two outputs are enough to **predict all the rest**)

**Goal:**
- Know every line of `java.util.Random`: the constants, the seed scramble, `next(bits)`, and how `nextInt()`, `nextInt(bound)`, `nextLong()`, `nextBoolean()`, `nextFloat()`, `nextDouble()`, `nextGaussian()` and `nextBytes()` are built from it, plus the newer range methods (`nextInt(origin, bound)`, `nextLong(bound)`, `nextDouble(origin, bound)`) that come from the `RandomGenerator` interface, and `Collections.shuffle` and `Math.random()` on top.
- Know the traps: `nextInt() & 1` repeats every **131,072** values; `nextInt(0, 16)` and `nextInt(16)` give **different** numbers from the same seed; neighbouring seeds start almost the same; `setSeed` also throws away a cached Gaussian; two consecutive `nextInt()` values reveal the state.
- Know the costs on this box: about 9.24–9.56 ns a call on one thread, but 30.38–34.85 ns per call when 8 threads share one `Random`, against 0.29–0.51 ns with `ThreadLocalRandom`.
- Ready for: "Is `Random` thread-safe?", "Why not use `Random` for tokens?", "How does `nextInt(n)` avoid bias?", "Why is `new Random(seed)` reproducible?", "Random vs ThreadLocalRandom vs SplittableRandom vs SecureRandom?".

**Run:** `javac RandLab.java && java RandLab` on JDK 21 (about 1 second: the rule worked by hand, corners, the low-bit periods, rejection counts, a state recovered from two outputs, 180,000 random calls next to my rebuilt generator, then 12 planted bugs each re-running all of them). The timed part: `javac RandTimed.java && java RandTimed` (about 11 seconds).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** I **read the JDK 21 source**, fetched from the OpenJDK `jdk21u` repository on GitHub: `java/util/Random.java` (the constants, `seedUniquifier`, `initialScramble`, `next`, every `next*` method), `jdk/internal/util/random/RandomSupport.java` (`boundedNextInt`, `boundedNextLong`, `boundedNextDouble` and the messages), `java/util/random/RandomGenerator.java` (which defaults call them), `java/util/Collections.java` (`shuffle`), `java/lang/Math.java` (`Math.random()`), and `java/lang/FdLibm.java` (`StrictMath.log`). Sections 1 and 3 are shortened from them. What I say about `ThreadLocalRandom`, `SplittableRandom`, `SecureRandom`, other languages and the history of the constants is **from memory**.
- **My rebuilt generator** (`MyRandom` in the lab) uses a plain `long` instead of the `AtomicLong`, and the lab compares it with the real `java.util.Random` call by call: 3,000 seeds (including 0, -1, 42, `0x5DEECE66D`, `Long.MIN_VALUE`, `Long.MAX_VALUE` and `2^48`), 60 random calls each, of 13 kinds, with edge bounds (1, powers of two, `2^30 + 1`, `Integer.MAX_VALUE`, 0 and negative), ranges wider than an `int`, `nextBytes` of 0 to 9 bytes, shuffles of 0 to 10 elements, and `setSeed` in the middle. Floating-point answers are compared **bit for bit**, exceptions by their message.
- `RandLab` printed the same output on 6 runs (md5 `943e1dfa`), and the pasted output is a 7th.
- **Checked by a separate program:** `java RandLab FILE` dumps every seed and call with the JDK's answer; `xcheck.py` replays them in Python with unlimited integers and its own masking, and compares every answer (section 3).
- `RandTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:**
  - I expected `nextInt(10)` and `nextInt(0, 10)` to differ, because one uses `next(31)` and the other `nextInt()`. The first run printed the **same** five numbers. The source explains it: `nextInt() >>> 1` is exactly the top 31 bits, which is `next(31)`, and the rejection test is the same. They differ only for **powers of two** (high bits vs low bits) and for ranges wider than an `int`. I changed the demo to show both 10 and 16.
  - `xcheck.py` first differed on **425** of 13,791 `nextGaussian` calls (and on nothing else): it used Python's `math.log`, which sometimes differs from Java's `StrictMath.log` in the last bit. `StrictMath.log` is fdlibm's algorithm (ported to Java in `FdLibm.Log`); I ported those 40 lines to Python and then all 180,000 answers agreed. Made to take a power-of-two bound by `% bound` (the low bits), it disagreed on 11,612 calls, so it can tell.

**What you'll be able to do after this:**
- Compute `Random`'s next numbers by hand from a seed, and explain each method's bits.
- Choose the right generator for tests, simulations, many threads and secrets.
- Spot the classic misuses: low bits, modulo bias, one shared `Random`, `Random` for tokens.

---

## 1. Simple explanation
**In one line:** `Random` is a machine with one 48-bit number inside; each call turns the number with a fixed formula and gives you some of its top bits.

**Picture:** a giant odometer with 48 binary wheels. Each click doesn't add 1; it multiplies by a big fixed number and adds 11, and the wheels that fall off the left are thrown away. You are only shown the leftmost wheels. Same starting position, same clicks, same numbers: that's why a seed makes a run **reproducible**. But if someone sees two readings, they can try the 65,536 possible positions of the hidden wheels and know the machine's whole future.

**The core, from `Random.java`:**
```java
private static final long multiplier = 0x5DEECE66DL;                 // 25,214,903,917
private static final long addend = 0xBL;                              // 11
private static final long mask = (1L << 48) - 1;                      // keep 48 bits

public Random(long seed) { this.seed = new AtomicLong((seed ^ multiplier) & mask); }   // the "initial scramble"
public Random() { this(seedUniquifier() ^ System.nanoTime()); }        // a different seed every time

protected int next(int bits) {
    long oldseed, nextseed;
    do {
        oldseed = seed.get();
        nextseed = (oldseed * multiplier + addend) & mask;             // the linear congruential step
    } while (!seed.compareAndSet(oldseed, nextseed));                  // thread-safe, but threads retry when they collide
    return (int)(nextseed >>> (48 - bits));                            // the TOP bits
}
```

**Everything else is built from `next`:**
```text
nextInt()         next(32)
nextLong()        ((long) next(32) << 32) + next(32)      the low half is added as a SIGNED int
nextBoolean()     next(1) != 0
nextFloat()       next(24) * 2^-24                        24 bits: [0, 1)
nextDouble()      (((long) next(26) << 27) + next(27)) * 2^-53   53 bits: [0, 1)
nextBytes(b)      nextInt() per 4 bytes, lowest byte first
nextInt(bound)    bound a power of 2:  (bound * (long) next(31)) >> 31       the HIGH bits
                  otherwise:           r = u % bound with u = next(31), but retry while u - r + (bound - 1) < 0
                                       (that sum overflows exactly when u is in the last, incomplete block of 2^31)
nextGaussian()    polar method: v1, v2 uniform in (-1, 1) until s = v1² + v2² is in (0, 1);
                  m = StrictMath.sqrt(-2 StrictMath.log(s) / s); return v1·m and KEEP v2·m for the next call
```

**From the `RandomGenerator` interface (`RandomSupport.java`), used by `Random` too:**
```text
nextInt(origin, bound)   r = nextInt(); n = bound - origin
                         n a power of 2:  (r & (n - 1)) + origin                    the LOW bits
                         n > 0:           like nextInt(n), with u = r >>> 1 and retries u = nextInt() >>> 1
                         n <= 0 (overflow: the range is wider than an int): retry nextInt() until it is in range
nextLong(bound)          like nextInt(bound) on nextLong(): r & (bound - 1) for a power of 2, else u = r >>> 1 with rejection
nextDouble(origin, bound)  nextDouble() * (bound - origin) + origin, pulled back below bound if rounding reached it
```
- **`Collections.shuffle(list, rnd)`:** `for (int i = size; i > 1; i--) swap(list, i - 1, rnd.nextInt(i));` (Fisher–Yates, from the back). Lists that aren't random-access and have 5 or more elements are copied to an array first.
- **`Math.random()`:** `nextDouble()` of one shared `new Random()`, created lazily in a holder class.
- **`new Random()`:** the seed is `seedUniquifier ^ System.nanoTime()`, where `seedUniquifier` is a static `AtomicLong` multiplied by `1181783497276652981` on each use (a constant from L'Ecuyer's tables, says the comment), so two `Random`s made in the same nanosecond still differ.

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Pseudorandom** | numbers made by a formula that look random but are completely determined by the start |
| **Seed** | the start value; the same seed gives the same numbers on every JVM (the algorithm is in the Javadoc's contract) |
| **State** | what the generator remembers between calls: here one 48-bit number (plus a cached Gaussian) |
| **LCG (linear congruential generator)** | `x = (a·x + c) mod m`; here `a = 0x5DEECE66D`, `c = 11`, `m = 2^48` (the same constants as C's `drand48`, from memory) |
| **Mask** | `(1L << 48) - 1`, 48 one-bits; `& mask` keeps the low 48 bits, which is "mod 2^48" |
| **Period** | how many steps before the sequence repeats: 2^48 for the state, but only 2^(k+1) for its bit k |
| **Scramble** | `seed ^ 0x5DEECE66D`, so the small seeds people type (0, 1, 2) don't start at tiny states |
| **Modulo bias** | `x % n` makes small answers more likely when the range of x isn't a multiple of n |
| **Rejection sampling** | drawing again when the value falls in the incomplete last block, so all answers are equally likely |
| **CAS (compare-and-set)** | "write the new value only if the old one is still there"; on failure, try again |
| **Contention** | many threads hitting the same memory location, so CAS retries and cache-line transfers pile up |
| **Polar method (Marsaglia)** | turns two uniform numbers into two normally distributed ones, without sin and cos |
| **Normal (Gaussian) distribution** | the bell curve; mean 0 and standard deviation 1 here |
| **`StrictMath`** | math functions that give bit-identical results on every platform (fdlibm algorithms); `Math` may be faster and differ |
| **CSPRNG** | a cryptographically secure generator (`SecureRandom`): seeing outputs doesn't let you predict the next |

## 3. The program: Random rebuilt, next to the JDK's
What it does:
- **The rule by hand:** the first three states of `new Random(42)` computed with plain `long` arithmetic, next to the JDK's `nextInt()`.
- **Corners:** the seed `0x5DEECE66D` (state 0 after the scramble), neighbouring seeds, `nextInt(10)` vs `nextInt(0, 10)` and the same for 16, one value of each method, `nextBytes`' byte order, and the three `IllegalArgumentException` messages.
- **Low bits:** the period of the lowest bit of `nextInt()`, `nextInt(2)` and `nextInt(0, 2)`, measured over 2^19 values.
- **Rejection:** a subclass that counts `next` calls, for 1,000,000 draws of each bound.
- **Prediction:** a `Random` with an unknown seed shows two `nextInt()` values; the lab tries all 65,536 possible hidden low bits, finds the state, and predicts the third.
- **Fuzz:** 3,000 seeds × 60 random calls on `MyRandom` and `java.util.Random` side by side, every answer compared exactly.
- **12 planted bugs** in `MyRandom`, each re-running the fuzz.

```java
import java.io.*; import java.util.*;
// Backend Day 119: java.util.Random rebuilt line by line (JDK 21 source), compared with the real one call by call.
public class RandLab {
    static int BUG = 0;
    static final String[] BUGS = {"", "NO_SCRAMBLE", "LOW_BITS", "POW2_BY_MODULO", "NO_REJECTION", "DOUBLE_26_26", "GAUSSIAN_NO_CACHE",
        "SETSEED_KEEPS_GAUSSIAN", "ORIGIN_BOUND_NEXT31", "NEXTLONG_UNSIGNED_LOW", "BYTES_BIG_ENDIAN", "SHUFFLE_FORWARD", "MASK_47"};
    // ---------- the rebuilt generator ----------
    static final class MyRandom {
        static final long MULTIPLIER = 0x5DEECE66DL, ADDEND = 0xBL;
        final long mask = BUG == 12 ? (1L << 47) - 1 : (1L << 48) - 1;
        long seed; boolean haveNextNextGaussian; double nextNextGaussian;
        MyRandom(long s) { setSeed(s); haveNextNextGaussian = false; }
        void setSeed(long s) { seed = BUG == 1 ? s & mask : (s ^ MULTIPLIER) & mask; if (BUG != 7) haveNextNextGaussian = false; }
        int next(int bits) {
            seed = (seed * MULTIPLIER + ADDEND) & mask;                        // the JDK does this in a compareAndSet loop
            return BUG == 2 ? (int) (seed & ((1L << bits) - 1)) : (int) (seed >>> (48 - bits));   // the TOP bits of the 48
        }
        int nextInt() { return next(32); }
        int nextInt(int bound) {
            if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
            int r = next(31), m = bound - 1;
            if ((bound & m) == 0) return BUG == 3 ? r % bound : (int) ((bound * (long) r) >> 31);   // a power of 2: the high bits
            if (BUG == 4) return r % bound;
            for (int u = r; u - (r = u % bound) + m < 0; u = next(31)) ;          // u - r + m overflows exactly when u is in the last, partial block
            return r;
        }
        long nextLong() { return ((long) next(32) << 32) + (BUG == 9 ? next(32) & 0xffffffffL : next(32)); }   // the low word is added SIGNED
        boolean nextBoolean() { return next(1) != 0; }
        float nextFloat() { return next(24) * 0x1.0p-24f; }
        double nextDouble() { return (((long) next(26) << 27) + (BUG == 5 ? next(26) : next(27))) * 0x1.0p-53; }
        double nextGaussian() {
            if (haveNextNextGaussian && BUG != 6) { haveNextNextGaussian = false; return nextNextGaussian; }
            double v1, v2, s;
            do { v1 = 2 * nextDouble() - 1; v2 = 2 * nextDouble() - 1; s = v1 * v1 + v2 * v2; } while (s >= 1 || s == 0);
            double mul = StrictMath.sqrt(-2 * StrictMath.log(s) / s);
            nextNextGaussian = v2 * mul; haveNextNextGaussian = true; return v1 * mul;
        }
        void nextBytes(byte[] b) {
            for (int i = 0; i < b.length; ) {
                int rnd = nextInt(), n = Math.min(b.length - i, 4);
                if (BUG == 10) { for (int k = 0; k < n; k++) b[i++] = (byte) (rnd >>> (24 - 8 * k)); continue; }
                for (; n-- > 0; rnd >>= 8) b[i++] = (byte) rnd;                    // lowest byte first
            }
        }
        int nextInt(int origin, int bound) {                                    // RandomGenerator's default, RandomSupport.boundedNextInt
            if (origin >= bound) throw new IllegalArgumentException("bound must be greater than origin");
            if (BUG == 8) return origin + nextInt(bound - origin);
            int r = nextInt(); int n = bound - origin, m = n - 1;
            if ((n & m) == 0) return (r & m) + origin;                            // a power of 2: the LOW bits of nextInt()
            if (n > 0) { for (int u = r >>> 1; u + m - (r = u % n) < 0; u = nextInt() >>> 1) ; return r + origin; }
            while (r < origin || r >= bound) r = nextInt();                       // the range is wider than an int: just retry
            return r;
        }
        long nextLong(long bound) {                                             // RandomSupport.boundedNextLong(rng, bound)
            if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
            long m = bound - 1, r = nextLong();
            if ((bound & m) == 0L) return r & m;
            for (long u = r >>> 1; u + m - (r = u % bound) < 0L; u = nextLong() >>> 1) ;
            return r;
        }
        double nextDouble(double origin, double bound) {                        // RandomSupport.boundedNextDouble (finite ranges only here)
            if (!(origin < bound && bound - origin < Double.POSITIVE_INFINITY)) throw new IllegalArgumentException("bound must be greater than origin");
            double r = nextDouble() * (bound - origin) + origin;
            return r >= bound ? Math.nextDown(bound) : r;
        }
        void shuffle(List<?> list) {
            if (BUG == 11) { for (int i = 0; i < list.size() - 1; i++) Collections.swap(list, i, i + nextInt(list.size() - i)); return; }
            for (int i = list.size(); i > 1; i--) Collections.swap(list, i - 1, nextInt(i));   // backwards, as the JDK does
        }
    }
    // ---------- one random call, done on both ----------
    static final int[] BOUNDS = {1, 2, 3, 7, 10, 16, 100, 1 << 30, (1 << 30) + 1, Integer.MAX_VALUE, 0, -5};
    static String call(Object g, int op, long a, long b) {
        Random j = g instanceof Random r ? r : null; MyRandom m = j == null ? (MyRandom) g : null;
        try {
            return switch (op) {
                case 0 -> "" + (j != null ? j.nextInt() : m.nextInt());
                case 1 -> "" + (j != null ? j.nextInt((int) a) : m.nextInt((int) a));
                case 2 -> "" + (j != null ? j.nextLong() : m.nextLong());
                case 3 -> "" + (j != null ? j.nextBoolean() : m.nextBoolean());
                case 4 -> Integer.toHexString(Float.floatToIntBits(j != null ? j.nextFloat() : m.nextFloat()));
                case 5 -> Long.toHexString(Double.doubleToLongBits(j != null ? j.nextDouble() : m.nextDouble()));
                case 6 -> Long.toHexString(Double.doubleToLongBits(j != null ? j.nextGaussian() : m.nextGaussian()));
                case 7 -> { byte[] x = new byte[(int) a]; if (j != null) j.nextBytes(x); else m.nextBytes(x); yield HexFormat.of().formatHex(x); }
                case 8 -> "" + (j != null ? j.nextInt((int) a, (int) b) : m.nextInt((int) a, (int) b));
                case 9 -> "" + (j != null ? j.nextLong(a) : m.nextLong(a));
                case 10 -> Long.toHexString(Double.doubleToLongBits(j != null ? j.nextDouble(a, b) : m.nextDouble(a, b)));
                case 11 -> { List<Integer> l = new ArrayList<>(); for (int i = 0; i < a; i++) l.add(i); if (j != null) Collections.shuffle(l, j); else m.shuffle(l); yield l.toString().replace(" ", ""); }
                default -> { if (j != null) j.setSeed(a); else m.setSeed(a); yield "seed"; }
            };
        } catch (IllegalArgumentException e) { return "IAE " + e.getMessage(); }
    }
    static long[] args(Random R, int op) {
        return switch (op) {
            case 1 -> new long[]{R.nextInt(4) == 0 ? R.nextInt(1000) + 1 : BOUNDS[R.nextInt(BOUNDS.length)], 0};
            case 7 -> new long[]{R.nextInt(10), 0};
            case 8 -> { int k = R.nextInt(5); yield k == 0 ? new long[]{Integer.MIN_VALUE, Integer.MAX_VALUE} : k == 1 ? new long[]{-3, 13} : k == 2 ? new long[]{5, 5 + (1 << R.nextInt(31))}
                : k == 3 ? new long[]{-2_000_000_000, 2_000_000_000} : new long[]{R.nextInt(100) - 50, R.nextInt(100) - 50}; }
            case 9 -> { int k = R.nextInt(4); yield new long[]{k == 0 ? 1L << R.nextInt(63) : k == 1 ? (1L << 62) + 1 : k == 2 ? R.nextInt(1000) - 2 : Long.MAX_VALUE, 0}; }
            case 10 -> { long x = R.nextInt(200) - 100; yield new long[]{x, x + R.nextInt(50) - 5}; }   // the dump stores them as longs; used as doubles
            case 11 -> new long[]{R.nextInt(11), 0};
            case 12 -> new long[]{R.nextLong(), 0};
            default -> new long[]{0, 0};
        };
    }
    static String call(Object g, int op, long[] x) { return op == 10 ? callD(g, x[0], x[1]) : call(g, op, x[0], x[1]); }
    static String callD(Object g, double a, double b) {
        try { return Long.toHexString(Double.doubleToLongBits(g instanceof Random r ? r.nextDouble(a, b) : ((MyRandom) g).nextDouble(a, b))); }
        catch (IllegalArgumentException e) { return "IAE " + e.getMessage(); }
    }
    static final long[] SPECIAL = {0, 1, -1, 42, 0x5DEECE66DL, Long.MIN_VALUE, Long.MAX_VALUE, 1L << 48};
    static int[] fuzz(PrintWriter dump) {
        Random R = new Random(119); int diff = 0, calls = 0;
        for (int s = 0; s < 3000; s++) {
            long seed = s < SPECIAL.length ? SPECIAL[s] : R.nextLong();
            Random j = new Random(seed); MyRandom m = new MyRandom(seed);
            if (dump != null) dump.println("S " + seed);
            for (int k = 0; k < 60; k++) {
                int op = R.nextInt(13); long[] x = args(R, op);
                String a = call(j, op, x), b = call(m, op, x); calls++; if (!a.equals(b)) diff++;
                if (dump != null) dump.println(op + " " + x[0] + " " + x[1] + " " + a);
            }
        }
        return new int[]{calls, diff};
    }
    static int lowBitPeriod(java.util.function.IntSupplier g) {             // the smallest power of two p with bits[i] == bits[i + p] for all i < 2^18
        int N = 1 << 19; int[] b = new int[N]; for (int i = 0; i < N; i++) b[i] = g.getAsInt() & 1;
        for (int p = 1; p <= 1 << 18; p <<= 1) { boolean ok = true; for (int i = 0; i + p < N && ok; i++) ok = b[i] == b[i + p]; if (ok) return p; }
        return -1;
    }
    static final class Counting extends Random { int calls; Counting(long s) { super(s); } @Override protected int next(int bits) { calls++; return super.next(bits); } }
    public static void main(String[] args) throws Exception {
        System.out.println("the rule, straight from the state: new Random(42)");
        Random r42 = new Random(42); long st = (42 ^ 0x5DEECE66DL) & ((1L << 48) - 1);
        System.out.printf("  scrambled seed = (42 ^ 0x5DEECE66D) & (2^48-1) = %d%n", st);
        for (int i = 0; i < 3; i++) { st = (st * 0x5DEECE66DL + 0xB) & ((1L << 48) - 1); System.out.printf("  state %d = %,d -> nextInt() = state >>> 16 = %d; the JDK says %d%n", i + 1, st, (int) (st >>> 16), r42.nextInt()); }
        System.out.println("corners:");
        System.out.println("  new Random(0x5DEECE66DL).nextInt() = " + new Random(0x5DEECE66DL).nextInt() + "  (the scramble turns this seed into state 0; the first state is 11, and 11 >>> 16 = 0)");
        System.out.println("  new Random(s).nextDouble() for s = 0..4: " + java.util.stream.LongStream.range(0, 5).mapToObj(s -> String.format("%.6f", new Random(s).nextDouble())).toList() + "  (neighbouring seeds start almost the same)");
        for (int bound : new int[]{10, 16}) {
            Random a = new Random(7), b = new Random(7);
            System.out.println("  seed 7: nextInt(" + bound + ") x5 = " + java.util.stream.IntStream.range(0, 5).map(i -> a.nextInt(bound)).boxed().toList() + ", nextInt(0, " + bound + ") x5 = " + java.util.stream.IntStream.range(0, 5).map(i -> b.nextInt(0, bound)).boxed().toList()
                + (bound == 10 ? "  (the same: next(31) and nextInt() >>> 1 are the same 31 top bits)" : "  (different: high bits vs low bits)"));
        }
        Random c = new Random(1); System.out.println("  nextLong with seed 1: " + c.nextLong() + "; nextBoolean: " + c.nextBoolean() + "; nextFloat: " + c.nextFloat() + "; nextGaussian: " + c.nextGaussian() + ", " + c.nextGaussian());
        byte[] by = new byte[6]; new Random(1).nextBytes(by); int first = new Random(1).nextInt();
        System.out.printf("  nextBytes(6) with seed 1: %s; the first nextInt() is %08x, written lowest byte first%n", HexFormat.of().formatHex(by), first);
        for (String bad : new String[]{"nextInt(0)", "nextInt(5, 5)", "nextLong(-1)"}) {
            try { Random z = new Random(1); if (bad.equals("nextInt(0)")) z.nextInt(0); else if (bad.equals("nextInt(5, 5)")) z.nextInt(5, 5); else z.nextLong(-1); }
            catch (IllegalArgumentException e) { System.out.println("  " + bad + " -> IllegalArgumentException: " + e.getMessage()); }
        }
        System.out.println("low bits: the period of (x & 1)");
        Random p1 = new Random(3), p2 = new Random(3), p3 = new Random(3);
        System.out.println("  nextInt() & 1: repeats every " + lowBitPeriod(p1::nextInt) + " values (2^17: the lowest output bit is bit 16 of the state)");
        System.out.println("  nextInt(2):    " + (lowBitPeriod(() -> p2.nextInt(2)) < 0 ? "no period up to 2^18 (a power-of-two bound takes the HIGH bits)" : "periodic?!"));
        System.out.println("  nextInt(0, 2): repeats every " + lowBitPeriod(() -> p3.nextInt(0, 2)) + " values (the range method takes the LOW bits of nextInt())");
        System.out.println("rejection: next() calls per nextInt(bound), 1,000,000 draws each");
        for (int bound : new int[]{10, 1 << 30, (1 << 30) + 1, Integer.MAX_VALUE}) { Counting cn = new Counting(5); for (int i = 0; i < 1_000_000; i++) cn.nextInt(bound); System.out.printf("  bound %,13d: %.4f calls a draw%n", bound, cn.calls / 1e6); }
        System.out.println("predicting Random from two outputs (why it is not for passwords or tokens):");
        Random secretGen = new Random(new Random(2026).nextLong()); int o1 = secretGen.nextInt(), o2 = secretGen.nextInt(); int tries = 0; long found = -1;
        for (long low = 0; low < (1 << 16); low++) { tries++; long s = ((long) o1 << 16 | low) & ((1L << 48) - 1); if ((int) (((s * 0x5DEECE66DL + 0xB) & ((1L << 48) - 1)) >>> 16) == o2) { found = s; break; } }
        long s3 = (((found * 0x5DEECE66DL + 0xB) & ((1L << 48) - 1)) * 0x5DEECE66DL + 0xB) & ((1L << 48) - 1);
        System.out.printf("  seen %d and %d; found the state after %,d guesses; predicted next nextInt() = %d, actual = %d%n", o1, o2, tries, (int) (s3 >>> 16), secretGen.nextInt());
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        int[] f = fuzz(dump); if (dump != null) dump.close();
        System.out.printf("fuzz: 3,000 seeds x 60 random calls (13 kinds, edge bounds, setSeed in between): %,d calls, MyRandom differs from java.util.Random on %d%n", f[0], f[1]);
        System.out.println("planted bugs (calls that differ out of " + String.format("%,d", f[0]) + "):");
        int caught = 0;
        for (int bg = 1; bg < BUGS.length; bg++) { BUG = bg; int[] x = fuzz(null); BUG = 0; caught += x[1] > 0 ? 1 : 0; System.out.printf("  %-22s %,7d  -> %s%n", BUGS[bg], x[1], x[1] > 0 ? "caught" : "MISSED"); }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
the rule, straight from the state: new Random(42)
  scrambled seed = (42 ^ 0x5DEECE66D) & (2^48-1) = 25214903879
  state 1 = 204,790,973,191,750 -> nextInt() = state >>> 16 = -1170105035; the JDK says -1170105035
  state 2 = 15,386,904,305,625 -> nextInt() = state >>> 16 = 234785527; the JDK says 234785527
  state 3 = 192,310,312,797,552 -> nextInt() = state >>> 16 = -1360544799; the JDK says -1360544799
corners:
  new Random(0x5DEECE66DL).nextInt() = 0  (the scramble turns this seed into state 0; the first state is 11, and 11 >>> 16 = 0)
  new Random(s).nextDouble() for s = 0..4: [0.730968, 0.730878, 0.731147, 0.731057, 0.730609]  (neighbouring seeds start almost the same)
  seed 7: nextInt(10) x5 = [6, 4, 5, 4, 0], nextInt(0, 10) x5 = [6, 4, 5, 4, 0]  (the same: next(31) and nextInt() >>> 1 are the same 31 top bits)
  seed 7: nextInt(16) x5 = [11, 10, 11, 0, 5], nextInt(0, 16) x5 = [9, 8, 10, 9, 9]  (different: high bits vs low bits)
  nextLong with seed 1: -4964420948893066024; nextBoolean: false; nextFloat: 0.40743977; nextGaussian: -1.0912278829447088, -0.6245401364066232
  nextBytes(6) with seed 1: 73d51abbd89c; the first nextInt() is bb1ad573, written lowest byte first
  nextInt(0) -> IllegalArgumentException: bound must be positive
  nextInt(5, 5) -> IllegalArgumentException: bound must be greater than origin
  nextLong(-1) -> IllegalArgumentException: bound must be positive
low bits: the period of (x & 1)
  nextInt() & 1: repeats every 131072 values (2^17: the lowest output bit is bit 16 of the state)
  nextInt(2):    no period up to 2^18 (a power-of-two bound takes the HIGH bits)
  nextInt(0, 2): repeats every 131072 values (the range method takes the LOW bits of nextInt())
rejection: next() calls per nextInt(bound), 1,000,000 draws each
  bound            10: 1.0000 calls a draw
  bound 1,073,741,824: 1.0000 calls a draw
  bound 1,073,741,825: 2.0006 calls a draw
  bound 2,147,483,647: 1.0000 calls a draw
predicting Random from two outputs (why it is not for passwords or tokens):
  seen 1473236211 and -217433956; found the state after 35,732 guesses; predicted next nextInt() = 257219237, actual = 257219237
fuzz: 3,000 seeds x 60 random calls (13 kinds, edge bounds, setSeed in between): 180,000 calls, MyRandom differs from java.util.Random on 0
planted bugs (calls that differ out of 180,000):
  NO_SCRAMBLE            147,178  -> caught
  LOW_BITS               147,293  -> caught
  POW2_BY_MODULO          11,612  -> caught
  NO_REJECTION             4,169  -> caught
  DOUBLE_26_26            39,940  -> caught
  GAUSSIAN_NO_CACHE       30,560  -> caught
  SETSEED_KEEPS_GAUSSIAN  19,028  -> caught
  ORIGIN_BOUND_NEXT31     43,116  -> caught
  NEXTLONG_UNSIGNED_LOW   12,911  -> caught
  BYTES_BIG_ENDIAN        12,480  -> caught
  SHUFFLE_FORWARD         11,353  -> caught
  MASK_47                108,405  -> caught
12/12 planted bugs caught
```

**Reading the output:**
- **The rule:** each state is the previous one times `0x5DEECE66D` plus 11, kept to 48 bits; `nextInt()` is the state shifted right by 16, read as a signed `int`. The JDK agrees on all three.
- **Seed `0x5DEECE66D`:** the XOR makes it 0, the first state is 11, and `11 >>> 16 = 0`. A seed is just a starting point, and some are worse than others.
- **Neighbouring seeds:** seeds 0 to 4 all start near 0.731. The first step from nearby states lands nearby; don't seed many generators with 0, 1, 2, … and use only their first value.
- **10 vs 16:** for 10 both methods take the top 31 bits; for 16, `nextInt(16)` takes the **top** 4 bits and `nextInt(0, 16)` the **bottom** 4 bits of `nextInt()`, so they differ. Switching between the two forms changes a seeded test's numbers.
- **Low bits:** bit k of the state repeats every 2^(k+1) steps (an LCG with a power-of-two modulus). `nextInt()` starts at state bit 16, so its lowest bit repeats every 2^17 = 131,072. `nextInt(2)` uses the top bit and shows no period up to 2^18. `nextInt(0, 2)` uses the lowest bit of `nextInt()` and repeats every 131,072. Never use `nextInt() % 2` or `& 1` as a coin.
- **Rejection:** for `2^30 + 1`, about half of all 31-bit values fall in the incomplete last block, so it takes **2.0006** calls on average; for 10 or `Integer.MAX_VALUE`, almost never.
- **Prediction:** 35,732 guesses (well under the 65,536 possible) found the state; the predicted third value matched. Anyone who sees two outputs of a `Random` (a session id, a reset code) can produce all the next ones.
- **Fuzz:** 180,000 calls, 0 differences, including `nextGaussian` bit for bit.
- **The planted bugs:** every one changes thousands of answers:
  - `NO_SCRAMBLE` and `LOW_BITS` change almost everything.
  - `MASK_47` too (wrong period, wrong numbers).
  - `POW2_BY_MODULO`, `NO_REJECTION` (only bounds with rejections), `DOUBLE_26_26`.
  - `GAUSSIAN_NO_CACHE` and `SETSEED_KEEPS_GAUSSIAN` (the cached second value).
  - `ORIGIN_BOUND_NEXT31` (the range method built on `next(31)`, which is how a careful person might write it, and still wrong).
  - `NEXTLONG_UNSIGNED_LOW` (adding the low half as unsigned), `BYTES_BIG_ENDIAN`.
  - `SHUFFLE_FORWARD`: a front-to-back Fisher–Yates is still a fair shuffle, but a **different** one, so seeded shuffles change.

**The independent Python check** (`xcheck.py`, run on the dump of all 180,000 calls):

```python
# java.util.Random again, in Python with unlimited integers, replaying every call RandLab dumped and comparing every answer.
# nextGaussian needs StrictMath.log, which is fdlibm's log: ported below from the JDK 21 source (FdLibm.Log), because Python's math.log differs in the last bit sometimes.
import sys, struct, math
M, A, MASK = 0x5DEECE66D, 0xB, (1 << 48) - 1
def s32(x): x &= 0xFFFFFFFF; return x - (1 << 32) if x >> 31 else x
def s64(x): x &= (1 << 64) - 1; return x - (1 << 64) if x >> 63 else x
def dhex(d): return format(struct.unpack('<Q', struct.pack('<d', d))[0], 'x')
def hi(x): return struct.unpack('<q', struct.pack('<d', x))[0] >> 32
def with_hi(x, h): lo = struct.unpack('<Q', struct.pack('<d', x))[0] & 0xFFFFFFFF; return struct.unpack('<d', struct.pack('<Q', ((h & 0xFFFFFFFF) << 32) | lo))[0]
Lg = [float.fromhex(h) for h in ['0x1.5555555555593p-1', '0x1.999999997fa04p-2', '0x1.2492494229359p-2', '0x1.c71c51d8e78afp-3', '0x1.7466496cb03dep-3', '0x1.39a09d078c69fp-3', '0x1.2f112df3e5244p-3']]
LN2_HI, LN2_LO = float.fromhex('0x1.62e42feep-1'), float.fromhex('0x1.a39ef35793c76p-33')
def fdlog(x):                                                    # only for 0 < x < 1, normal numbers (all that nextGaussian needs)
    hx = hi(x); k = (hx >> 20) - 1023; hx &= 0x000fffff; i = (hx + 0x95f64) & 0x100000
    x = with_hi(x, hx | (i ^ 0x3ff00000)); k += i >> 20; f = x - 1.0
    if (0x000fffff & (2 + hx)) < 3:
        if f == 0.0: return 0.0 if k == 0 else k * LN2_HI + k * LN2_LO
        R = f * f * (0.5 - 0.33333333333333333 * f)
        return f - R if k == 0 else k * LN2_HI - ((R - k * LN2_LO) - f)
    s = f / (2.0 + f); dk = float(k); z = s * s; i = hx - 0x6147a; w = z * z; j = 0x6b851 - hx
    t1 = w * (Lg[1] + w * (Lg[3] + w * Lg[5])); t2 = z * (Lg[0] + w * (Lg[2] + w * (Lg[4] + w * Lg[6]))); i |= j; R = t2 + t1
    if i > 0:
        hfsq = 0.5 * f * f
        return f - (hfsq - s * (hfsq + R)) if k == 0 else dk * LN2_HI - ((hfsq - (s * (hfsq + R) + dk * LN2_LO)) - f)
    return f - s * (f - R) if k == 0 else dk * LN2_HI - ((s * (f - R) - dk * LN2_LO) - f)
LOG = fdlog
class R:
    def __init__(s, seed): s.set(seed)
    def set(s, seed): s.st = (seed ^ M) & MASK; s.have = False
    def next(s, bits): s.st = (s.st * M + A) & MASK; return s32(s.st >> (48 - bits))   # top bits, as a signed int
    def i(s): return s.next(32)
    def ib(s, b):
        if b <= 0: raise ValueError('bound must be positive')
        r = s.next(31)
        if b & (b - 1) == 0: return (b * r) >> 31
        while r - r % b + b - 1 >= 1 << 31: r = s.next(31)                 # the last, partial block of 2^31 is rejected
        return r % b
    def l(s): return s64((s.next(32) << 32) + s.next(32))
    def f(s): return s.next(24) / (1 << 24)
    def d(s): return ((s.next(26) << 27) + s.next(27)) / (1 << 53)
    def g(s):
        if s.have: s.have = False; return s.nng
        while True:
            v1 = 2 * s.d() - 1; v2 = 2 * s.d() - 1; q = v1 * v1 + v2 * v2
            if 0 < q < 1: break
        mul = math.sqrt(-2 * LOG(q) / q); s.nng = v2 * mul; s.have = True; return v1 * mul
    def bytes_(s, n):
        out = []
        while len(out) < n:
            x = s.i() & 0xFFFFFFFF
            out += [(x >> (8 * k)) & 0xFF for k in range(min(4, n - len(out)))]
        return bytes(out).hex()
    def iob(s, o, b):
        if o >= b: raise ValueError('bound must be greater than origin')
        n = b - o
        if n < 1 << 31 and n & (n - 1) == 0: return o + (s.i() & (n - 1))
        if n < 1 << 31:
            u = (s.i() & 0xFFFFFFFF) >> 1
            while u - u % n + n - 1 >= 1 << 31: u = (s.i() & 0xFFFFFFFF) >> 1
            return o + u % n
        r = s.i()
        while not (o <= r < b): r = s.i()
        return r
    def lb(s, b):
        if b <= 0: raise ValueError('bound must be positive')
        if b & (b - 1) == 0: return s.l() & (b - 1)
        u = (s.l() & ((1 << 64) - 1)) >> 1
        while u - u % b + b - 1 >= 1 << 63: u = (s.l() & ((1 << 64) - 1)) >> 1
        return u % b
    def dob(s, o, b):
        if not (o < b): raise ValueError('bound must be greater than origin')
        r = s.d() * (b - o) + o
        return math.nextafter(b, -math.inf) if r >= b else r
    def shuf(s, n):
        a = list(range(n))
        for i in range(n, 1, -1): k = s.ib(i); a[i - 1], a[k] = a[k], a[i - 1]
        return '[' + ','.join(map(str, a)) + ']'
def do(g, op, x, y):
    try:
        if op == 0: return str(g.i())
        if op == 1: return str(g.ib(x))
        if op == 2: return str(g.l())
        if op == 3: return 'true' if g.next(1) != 0 else 'false'
        if op == 4: return format(struct.unpack('<I', struct.pack('<f', g.f()))[0], 'x')
        if op == 5: return dhex(g.d())
        if op == 6: return dhex(g.g())
        if op == 7: return g.bytes_(x)
        if op == 8: return str(g.iob(x, y))
        if op == 9: return str(g.lb(x))
        if op == 10: return dhex(g.dob(float(x), float(y)))
        if op == 11: return g.shuf(x)
        g.set(x); return 'seed'
    except ValueError as e: return 'IAE ' + str(e)
n = bad = gbad = gn = 0; g = None
for line in open(sys.argv[1]):
    p = line.split(' ', 3)
    if p[0] == 'S': g = R(int(p[1])); continue
    op, x, y, java = int(p[0]), int(p[1]), int(p[2]), p[3].rstrip('\n')
    py = do(g, op, x, y); n += 1; bad += py != java
    if op == 6: gn += 1; gbad += py != java
print(f'calls {n:,}: Python differs on {bad} (nextGaussian {gn:,} calls, differing {gbad})')
```

```text
calls 180,000: Python differs on 0 (nextGaussian 13,791 calls, differing 0)
```

## 4. Timed: what a random number costs
```java
import java.util.*; import java.util.concurrent.*; import java.util.random.RandomGenerator;
// What a random number costs: one thread, then 8 threads sharing one Random (one AtomicLong, CAS retries) vs one generator per thread.
public class RandTimed {
    static final int N = 20_000_000;
    static double oneThread(RandomGenerator g, int bound) { long t0 = System.nanoTime(); long s = 0; for (int i = 0; i < N; i++) s += bound == 0 ? g.nextInt() : g.nextInt(bound); sink += s; return (System.nanoTime() - t0) / (double) N; }
    static volatile long sink;
    static double threads(int k, java.util.function.IntFunction<RandomGenerator> per) throws Exception {   // ns per call for the whole group (wall time / all calls)
        ExecutorService ex = Executors.newFixedThreadPool(k); CountDownLatch go = new CountDownLatch(1); List<Future<Long>> fs = new ArrayList<>();
        for (int t = 0; t < k; t++) { int id = t; fs.add(ex.submit(() -> { RandomGenerator g = per.apply(id); go.await(); long s = 0; for (int i = 0; i < N / k; i++) s += g.nextInt(); return s; })); }
        Thread.sleep(50); long t0 = System.nanoTime(); go.countDown(); long s = 0; for (Future<Long> f : fs) s += f.get(); long t1 = System.nanoTime(); ex.shutdown(); sink += s;
        return (t1 - t0) / (double) N;
    }
    public static void main(String[] args) throws Exception {
        double[] best = new double[8]; Arrays.fill(best, 1e18);
        for (int round = 0; round < 5; round++) {
            Random shared = new Random(1);
            double[] v = {oneThread(new Random(1), 0), oneThread(ThreadLocalRandom.current(), 0), oneThread(new SplittableRandom(1), 0),
                oneThread(new Random(1), 1 << 30), oneThread(new Random(1), (1 << 30) + 1),
                threads(8, id -> shared), threads(8, id -> ThreadLocalRandom.current()), threads(8, id -> new Random(id))};
            if (round >= 2) for (int i = 0; i < v.length; i++) best[i] = Math.min(best[i], v[i]);
        }
        System.out.printf("one thread, ns a call:  Random.nextInt() %.2f, ThreadLocalRandom %.2f, SplittableRandom %.2f%n", best[0], best[1], best[2]);
        System.out.printf("Random.nextInt(bound): 2^30 %.2f ns, 2^30 + 1 %.2f ns (about two next() calls)%n", best[3], best[4]);
        System.out.printf("8 threads, wall ns per call for all 8: one shared Random %.2f, ThreadLocalRandom %.2f, a Random per thread %.2f%n", best[5], best[6], best[7]);
        System.out.printf("(best of 3 rounds after 2 warm-ups, %,d calls each; sink %d)%n", N, sink % 7 < 0 ? 0 : 1);
    }
}
```

Real output (JDK 21):

```text
one thread, ns a call:  Random.nextInt() 9.40, ThreadLocalRandom 3.10, SplittableRandom 2.94
Random.nextInt(bound): 2^30 9.25 ns, 2^30 + 1 24.22 ns (about two next() calls)
8 threads, wall ns per call for all 8: one shared Random 30.76, ThreadLocalRandom 0.29, a Random per thread 1.26
(best of 3 rounds after 2 warm-ups, 20,000,000 calls each; sink 1)
```

Over 7 runs (6 plus the pasted one):
- **One thread:** `Random.nextInt()` 9.24–9.56 ns, `ThreadLocalRandom` 3.00–3.24 ns, `SplittableRandom` 2.94–3.09 ns. `Random` pays for the `AtomicLong` compare-and-set even with no other thread; the other two keep plain fields (from memory) and use a different, 64-bit algorithm.
- **Rejection:** `nextInt(2^30)` 9.19–9.62 ns, `nextInt(2^30 + 1)` 24.08–24.57 ns: about two `next` calls plus a division.
- **8 threads:** one **shared** `Random` 30.38–34.85 ns per call for the whole group, slower than a single thread alone, because every call is a CAS on the same cache line and most of them retry. `ThreadLocalRandom` 0.29–0.51 ns; a separate `Random` per thread 1.26–1.53 ns.
- **Rule:** never share one `Random` between busy threads; use `ThreadLocalRandom.current()` (never store it in a field shared across threads), or one generator per thread.

## 5. Patterns in production practice
- **Tests and simulations:** `new Random(fixedSeed)` (or `SplittableRandom`) passed in, so a failing run can be repeated. Print the seed on failure.
- **Request handling, load balancers, jitter in retries:** `ThreadLocalRandom.current().nextInt(...)`.
- **Parallel streams and fork/join work:** `SplittableRandom.split()` gives each task its own independent generator (from memory).
- **Secrets:** tokens, password-reset codes, session ids, salts, keys: `SecureRandom` only. Two `nextInt()` values break `Random` in 65,536 guesses (section 3).
- **Shuffling:** `Collections.shuffle(list, rnd)` with a seeded `rnd` for reproducible order; it's uniform as long as the generator is.
- **Picking a random element:** `list.get(rnd.nextInt(list.size()))`, never `Math.abs(rnd.nextInt()) % n` (`Math.abs(Integer.MIN_VALUE)` is negative, and `%` is biased).
- **New code:** `RandomGenerator.of("L64X128MixRandom")` and the other JDK 17+ algorithms when quality matters more than compatibility (from memory).

## 6. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `AtomicLong.get` / `compareAndSet` | the state, updated without a lock; a failed CAS means another thread moved it, so `next` retries |
| `x >>> n` vs `x >> n` | unsigned vs signed right shift; `next` uses `>>>` on a positive 48-bit value, then `(int)` keeps the low 32 bits of that |
| `(int)` of a `long` | keeps the low 32 bits; bit 31 becomes the sign |
| `0x1.0p-53` | a hexadecimal floating-point literal: exactly 2^-53 |
| `Float.floatToIntBits`, `Double.doubleToLongBits` | the raw bits of a float or double, for bit-exact comparison |
| `StrictMath.log`, `StrictMath.sqrt` | platform-independent results (fdlibm), so `nextGaussian` is the same everywhere |
| `Math.nextDown(x)` | the largest double below x, used when rounding reached the bound |
| `HexFormat.of().formatHex(bytes)` | bytes as hex (JDK 17+) |
| `Collections.swap(list, i, j)` | swaps two elements, used by `shuffle` |
| `ThreadLocalRandom.current()` | the calling thread's own generator |
| `SplittableRandom` | a fast, splittable, non-thread-safe generator |
| `protected int next(int bits)` | the one method a subclass can override to change every other method (the lab's `Counting`) |

## 7. Common mistakes
1. **`Random` for anything secret.**
2. **One `Random` shared by many threads** (correct but slow), or one per call (`new Random().nextInt()`: wasteful, and seeds from the clock).
3. **`rnd.nextInt() % n`**: biased, and negative for negative values; `Math.abs` doesn't fix `Integer.MIN_VALUE`.
4. **Using the low bits** (`& 1`, `% 2`, `& 0xff` of `nextInt()`), or `nextInt(0, 2^k)`, as if they were good: they have short periods.
5. **Expecting `nextInt(n)` and `nextInt(0, n)` to give the same seeded sequence** (they do except for powers of two and huge ranges).
6. **Seeding many generators with 0, 1, 2, …** and using their first values.
7. **Forgetting that `nextGaussian` caches a value:** interleaving it with other calls, or a `setSeed` between them, changes the sequence.
8. **Re-implementing the shuffle front to back** and expecting the JDK's seeded order.
9. **Assuming `Math.random()` is per-thread:** it's one shared `Random`.
10. **Using `Math.log` instead of `StrictMath.log`** when reproducing `nextGaussian` (bit differences).

## 8. Every-corner checklist
- [ ] State: `(seed ^ 0x5DEECE66D) & (2^48 - 1)`; step: `× 0x5DEECE66D + 11`, `& mask`; output: top bits.
- [ ] `nextInt(bound)`: `bound <= 0` → IAE "bound must be positive"; power of two → high bits; else rejection.
- [ ] `nextInt(origin, bound)`: `origin >= bound` → IAE "bound must be greater than origin"; power-of-two range → low bits; range wider than `int` → retry.
- [ ] `nextLong()`: low half signed; `nextLong(bound)` power of two → `& (bound - 1)`.
- [ ] `nextDouble`: 26 + 27 bits; `nextFloat`: 24 bits; `nextBoolean`: the top bit.
- [ ] `nextBytes`: lowest byte of each `nextInt()` first; a short tail uses part of one int.
- [ ] `nextGaussian`: two values per loop; the second cached; `setSeed` clears it.
- [ ] `shuffle`: from the back, `nextInt(i)` for `i = size … 2`.
- [ ] Threads: no shared `Random` on hot paths; secrets: `SecureRandom`.

## 9. Interview questions with answers
1. **How does `Random` generate numbers?** A 48-bit LCG: `state = state × 0x5DEECE66D + 11 mod 2^48`; each method takes the top bits it needs.
2. **Is `Random` thread-safe?** Yes: the state is an `AtomicLong` updated by CAS. But it's slow under contention (30.38–34.85 ns per call across 8 threads here); use `ThreadLocalRandom`.
3. **How does `nextInt(n)` avoid modulo bias?** It rejects values in the last, incomplete block of 2^31 and draws again; for powers of two it takes the high bits.
4. **Why are the low bits bad?** With a power-of-two modulus, bit k repeats every 2^(k+1) steps; `nextInt()`'s lowest bit repeats every 131,072.
5. **Can you predict `Random`?** From two `nextInt()` outputs: guess the 16 hidden bits (65,536 tries), check against the second, and you have the state.
6. **Why does the same seed give the same numbers everywhere?** The algorithm is specified in the Javadoc, and `nextGaussian` uses `StrictMath`.
7. **What does `new Random()` use as a seed?** `seedUniquifier ^ System.nanoTime()`; the uniquifier changes on every construction.
8. **How does `nextGaussian` work?** The polar method: two uniforms in the unit circle give two normal values; one is returned, one cached.
9. **How does `Collections.shuffle` work?** Fisher–Yates from the back: swap position i-1 with a random index in [0, i).
10. **Random vs SecureRandom vs ThreadLocalRandom vs SplittableRandom?** Reproducible and thread-safe but slow and predictable; secure but slower; fast per thread, can't be seeded; fast and splittable for parallel work.

## 10. Scenario-based questions
1. **"Our password-reset codes were guessed."** They came from `Random`; switch to `SecureRandom`, invalidate outstanding codes, and rate-limit attempts.
2. **"A load test shows `Random.nextInt` hot in the profile with 64 threads."** One shared generator; use `ThreadLocalRandom.current()`.
3. **"A seeded test broke after a refactor, nothing else changed."** Someone replaced `nextInt(16)` with `nextInt(0, 16)`, or added a `nextGaussian` call, or changed a shuffle; seeded sequences depend on every call.
4. **"Our A/B split by `userRandom.nextInt() % 2` isn't 50/50 over time."** Low bits and sign: use `nextInt(2)` or, better, a hash of the user id.
5. **"Simulations seeded 1 to 1,000 look correlated at the start."** Neighbouring seeds; seed from one master generator (`master.nextLong()`) or use `SplittableRandom.split()`.
6. **"Shuffled exam questions are the same for students who logged in at the same moment."** `new Random(System.currentTimeMillis())` per request; use `ThreadLocalRandom` or `new Random()` (which adds the uniquifier and `nanoTime`).

## 11. Practice tasks and quick revision
**Practice:** [day-119-practice-problems.md](day-119-practice-problems.md): 12 problems (the scramble and one step, `next(bits)`, `nextInt(bound)` with rejection, the range method, `nextLong` and its signed low half, `nextDouble`'s bits, `nextBytes`' order, the shuffle, the low-bit period, recovering the state, `nextGaussian`'s cache, and `nextLong(bound)`).

**Tasks:**
1. Write `nextInt(bound)` without the overflow trick: compute the limit `2^31 - 2^31 % bound` and reject `u >= limit`. Check it against the JDK on 1,000,000 draws.
2. Recover a `Random`'s state from two `nextInt(100)` values instead. Why is it much harder?
3. Measure `Collections.shuffle` on a `LinkedList` of 1,000,000 elements, and on an `ArrayList`.

**Quick revision:**
- 48 bits; `× 0x5DEECE66D + 11`; top bits out; seed XOR-scrambled.
- `nextInt(bound)`: high bits for powers of 2, rejection otherwise; `nextInt(origin, bound)`: low bits for powers of 2.
- `nextDouble` = 26 + 27 bits; `nextLong` = two ints, low half signed; `nextBytes` lowest byte first.
- `nextGaussian` caches its second value; `setSeed` clears it.
- Shared `Random` = contention; secrets = `SecureRandom`.
