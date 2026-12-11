# Backend Day 67: Parallel Streams and the ForkJoinPool (how a stream source splits and why `ArrayList` halves while `LinkedList` hands out chunks of 1,024, 2,048, 3,072; how many leaves a parallel stream makes and how a wrong identity is added once per leaf; reductions that are right only sequentially; summing a million doubles exactly, naively, in parallel and with compensation; a hand-written `RecursiveTask`; shared state that loses updates or throws; and, timed, when parallel pays, when a tiny input runs 23–42 times slower, and what blocking does to the common pool)

**Goal:**
- Know when `parallelStream()` and `ForkJoinPool` make a Java service faster, and when they make it slower or wrong: the **common pool**, **spliterators** and how sources split, **leaves** and the **identity** of a reduction, **associativity**, **encounter order**, floating-point **summation error**, **side effects**, and **blocking** in a pool sized for the CPUs.
- Ready for: "Should I use a parallel stream here?", "Why did the parallel sum come out different?", "Why is my parallel stream slower?", "Why did a parallel stream freeze the rest of the app?", "What is work stealing?", "How do I run a parallel stream in my own pool?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about the JDK's internals (the leaf target, how `LinkedList` and iterator spliterators batch, how exceptions come back from workers, which pool a stream uses) is as I know them from its source and docs, and is checked against what the programs printed wherever the output shows it.
- `ParallelLab` printed the same output on 6 runs (md5 `e74f7cd7`), and the pasted output is a 7th. It is deterministic even though it runs in parallel, because a parallel stream's split tree depends only on sizes and on the pool's parallelism, not on which thread runs what; on a machine with a different CPU count, sections 1 and 3 change.
- `ParallelBench` runs each case twice in one JVM and prints the second; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - `ParallelLab` first printed the message of the exception from `toMap` with a duplicate key. Two of six runs printed `java.lang.IllegalStateException: Duplicate key a ...` instead of `Duplicate key a ...`: when the exception is thrown in a pool worker, the stream rethrows a new exception of the same type with the original as its cause, and its message is the cause's `toString()`. The lab now prints the root cause, which is the same either way, and `ParallelBench` counts how often each happens (section 4).
  - `ParallelBench` first summed with a plain `for` loop written inside `main`, and the loop came out about twice as slow as the sequential stream (50.2 ms against 26.6 ms). That is the JIT compiling a loop inside a long-running method by on-stack replacement, not a fact about loops; the loop is now its own method, and it is the fastest sequential version.
  - I replaced an asserted "7,812 or 7,813 elements" in section 6 with the minimum and maximum the program measures.
- **What the runs showed:**
  - **Splitting:** `ArrayList`, `int[]` and `IntStream.range` split in halves; `LinkedList` and a plain iterator split off chunks of 1,024, 2,048, 3,072 and then the rest; a `HashSet` only estimates its halves.
  - **Leaves:** with a common pool of 7, a parallel stream over 1,000,000 elements of an `ArrayList` made 32 leaves (about 28 targeted) and a `LinkedList` 53; a reduce with identity 1 instead of 0 came out 32 (or 53) too high.
  - **Wrong answers:** a parallel `reduce(0, (x, y) -> x - y)` over 1..1000 gave 0 against −500,500 sequentially; `reduce(0, Integer::max)` over negative numbers gave 0.
  - **Doubles:** a million doubles of mixed sizes summed with a loop were off by 8,550 from the exact sum, a parallel `reduce` by 578, and `DoubleStream.sum()` (compensated) by 1.59, sequential or parallel.
  - **Timed:** 20,000,000 longs: sequential stream 23.2–30.5 ms, parallel 3.0–4.2 ms (6–8 times faster). A 1,000-element sum: 0.38–0.54 µs sequential, 12.28–16.20 µs parallel (23–42 times slower). 56 tasks sleeping 20 ms: 161.2–162.2 ms on the common pool, 21.0–21.3 ms on virtual threads. `ArrayList.add` from a parallel `forEach` threw in 5–8 of 50 trials, and the other trials ended with anywhere from 12,799 to 100,000 of 100,000 elements.
- Builds on [Day 51](day-51-collections-and-streams.md) (streams), [Day 34](day-34-java-memory-model-concurrency.md) (visibility and atomics), [Day 26](day-26-performance-pools-virtual-threads.md) (pools and virtual threads), [Day 52](day-52-completablefuture-async-composition.md) (async work, which also defaults to the common pool) and [Day 63](day-63-benchmarking-and-load-testing.md) (why the timed numbers are ranges); low-level design [Day 54](../low-level-design/day-54-thread-pool-executor.md) builds a thread pool by hand.

---

## 1. Simple explanation
> **In one line:** a parallel stream cuts its source into pieces, works on the pieces on the common pool's threads, and joins the partial results; it pays when the pieces are big, cheap to cut and independent, and costs when they are small, hard to cut, shared or blocking.
>
> **Picture:** a big pile of exam papers cut in half, and in half again, until each of eight markers has a few small stacks; the markers' totals are added at the end. Cutting a pile of three papers costs more than marking them, and a pile tied together with string (a linked list) can only be peeled off from the top.

## 2. Key definitions
> **In one line:** the words of fork/join, with the names the JDK uses.
>
> **Picture:** the labels on the marking room's equipment.

- **ForkJoinPool:** a pool of worker threads, each with its own double-ended queue of tasks; an idle worker **steals** from the other end of a busy worker's queue (work stealing).
- **Common pool:** the shared `ForkJoinPool.commonPool()`; its parallelism is CPUs − 1 by default (7 here), and the thread that starts a parallel stream works too. Parallel streams and `CompletableFuture.*Async` without an executor use it.
- **`RecursiveTask<V>`:** a task that splits itself: `fork()` queues a subtask, `compute()` runs one here, `join()` waits for the forked one.
- **Spliterator:** a source's "splitting iterator"; `trySplit()` hands off a prefix and keeps the rest, or returns null. Characteristics such as `SIZED` and `SUBSIZED` say whether sizes are exact.
- **Leaf:** a piece small enough to process without splitting. A stream splits while a piece is larger than about size / (4 × parallelism), so it aims for about 28 leaves here.
- **Identity:** the value `e` with `e op x = x` (0 for +, 1 for ×); `reduce(identity, op)` starts every leaf from it, so a wrong identity is counted once per leaf.
- **Associative:** `(a op b) op c = a op (b op c)`; required for a parallel reduction to equal the sequential one. Subtraction isn't; floating-point addition isn't exactly.
- **Encounter order:** the source's order; `forEachOrdered`, `collect(toList())` and `findFirst` respect it, `forEach` and `findAny` don't.
- **Compensated (Kahan) summation:** carry the rounding error of each addition into the next.

## 3. The program: splitting, leaves, reductions, doubles and shared state
> **In one line:** seven sections, each printing what the JDK really did on this box.
>
> **Picture:** watching the marking room through a window, with a counter on each desk.

```java
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.*;

public class ParallelLab {                                                      // what parallel streams and the ForkJoinPool actually do, on this box; every line is deterministic
    static void leaves(Spliterator<?> s, List<Long> out, int depth) {
        if (depth == 0) { out.add(s.estimateSize()); return; }
        Spliterator<?> p = s.trySplit(); if (p == null) { out.add(s.estimateSize()); return; }
        leaves(p, out, depth - 1); leaves(s, out, depth - 1);
    }
    static List<Long> chunks(Spliterator<?> s) { List<Long> b = new ArrayList<>(); Spliterator<?> p; while ((p = s.trySplit()) != null) b.add(p.estimateSize()); b.add(s.estimateSize()); return b; }
    static String exactErr(double got, BigDecimal exact) { return new BigDecimal(got).subtract(exact).abs().round(new java.math.MathContext(3)).toPlainString(); }

    static final AtomicInteger TASKS = new AtomicInteger(), MINLEAF = new AtomicInteger(Integer.MAX_VALUE), MAXLEAF = new AtomicInteger();
    static class SumTask extends RecursiveTask<Long> {                          // a hand-written fork/join sum: split in halves until a range is at most THRESHOLD long
        static final int THRESHOLD = 10_000; final long[] a; final int lo, hi;
        SumTask(long[] a, int lo, int hi) { this.a = a; this.lo = lo; this.hi = hi; TASKS.incrementAndGet(); }
        protected Long compute() {
            if (hi - lo <= THRESHOLD) { MINLEAF.accumulateAndGet(hi - lo, Math::min); MAXLEAF.accumulateAndGet(hi - lo, Math::max); long s = 0; for (int i = lo; i < hi; i++) s += a[i]; return s; }
            int mid = (lo + hi) >>> 1; SumTask left = new SumTask(a, lo, mid); left.fork();   // fork one half, compute the other here, then join
            long right = new SumTask(a, mid, hi).compute(); return right + left.join();
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. The common pool on this box ==");
        int par = ForkJoinPool.commonPool().getParallelism();
        System.out.println("  CPUs " + Runtime.getRuntime().availableProcessors() + ", common pool parallelism " + par + " (CPUs - 1; the calling thread also works), so a stream aims for about " + (par << 2) + " leaves");

        System.out.println("== 2. How sources split (trySplit, 3 levels deep, or until it refuses) ==");
        List<Integer> al = new ArrayList<>(); for (int i = 0; i < 1000; i++) al.add(i);
        List<Long> o = new ArrayList<>(); leaves(al.spliterator(), o, 3); System.out.println("  ArrayList of 1,000:          " + o);
        o = new ArrayList<>(); leaves(IntStream.range(0, 1000).spliterator(), o, 3); System.out.println("  IntStream.range(0, 1000):    " + o);
        o = new ArrayList<>(); leaves(Arrays.spliterator(new int[1001]), o, 3); System.out.println("  int[1001]:                   " + o);
        LinkedList<Integer> ll = new LinkedList<>(); for (int i = 0; i < 10_000; i++) ll.add(i);
        System.out.println("  LinkedList of 10,000:        chunks split off in turn " + chunks(ll.spliterator()));
        System.out.println("  an Iterator of 10,000:       chunks split off in turn " + chunks(Spliterators.spliterator(ll.iterator(), 10_000, Spliterator.ORDERED)));
        Set<Integer> hs = new HashSet<>(al); o = new ArrayList<>(); leaves(hs.spliterator(), o, 3); System.out.println("  HashSet of 1,000 (estimates): " + o);

        System.out.println("== 3. Counting leaves: reduce(1, Integer::sum) over n ones adds the identity once per leaf ==");
        for (int n : new int[]{1, 10, 28, 29, 100, 1_000, 1_000_000}) {
            ArrayList<Integer> ones = new ArrayList<>(Collections.nCopies(n, 1));
            int seq = ones.stream().reduce(1, Integer::sum), p = ones.parallelStream().reduce(1, Integer::sum);
            int pl = new LinkedList<>(ones).parallelStream().reduce(1, Integer::sum);
            System.out.printf("  n %,9d: sequential %,9d (1 extra), parallel ArrayList %,9d (%d leaves), parallel LinkedList %,9d (%d)%n", n, seq, p, p - n, pl, pl - n);
        }

        System.out.println("== 4. Reductions that are only right sequentially ==");
        List<Integer> to1000 = IntStream.rangeClosed(1, 1000).boxed().collect(Collectors.toList());
        System.out.println("  sum 1..1000 with identity 0:       sequential " + to1000.stream().reduce(0, Integer::sum) + ", parallel " + to1000.parallelStream().reduce(0, Integer::sum));
        System.out.println("  subtraction (not associative):     sequential " + to1000.stream().reduce(0, (x, y) -> x - y) + ", parallel " + to1000.parallelStream().reduce(0, (x, y) -> x - y));
        System.out.println("  max with identity 0 on negatives:  " + IntStream.rangeClosed(-1000, -1).boxed().parallel().reduce(0, Integer::max) + " (the true max is -1; Optional reduce(Integer::max) gives " + IntStream.rangeClosed(-1000, -1).boxed().parallel().reduce(Integer::max).get() + ")");
        StringBuilder sb = new StringBuilder(); IntStream.range(0, 30).parallel().mapToObj(i -> (char) ('a' + i % 26)).forEachOrdered(sb::append);
        System.out.println("  forEachOrdered keeps order:        " + sb + "; collect(toList()) keeps it too: " + IntStream.range(0, 12).parallel().boxed().collect(Collectors.toList()));

        System.out.println("== 5. Summing 1,000,000 doubles of mixed size (seed 67) ==");
        Random r = new Random(67); double[] d = new double[1_000_000];
        for (int i = 0; i < d.length; i++) d[i] = (r.nextBoolean() ? 1 : -1) * r.nextDouble() * Math.pow(10, r.nextInt(16));
        BigDecimal exact = BigDecimal.ZERO; for (double x : d) exact = exact.add(new BigDecimal(x));
        double loop = 0; for (double x : d) loop += x;
        double seqR = Arrays.stream(d).reduce(0, Double::sum), parR = Arrays.stream(d).parallel().reduce(0, Double::sum);
        double seqS = Arrays.stream(d).sum(), parS = Arrays.stream(d).parallel().sum();
        System.out.println("  exact (BigDecimal):          " + exact.round(new java.math.MathContext(20)));
        System.out.println("  a for loop:                  " + loop + "   off by " + exactErr(loop, exact));
        System.out.println("  reduce(0, Double::sum):      " + seqR + "   off by " + exactErr(seqR, exact) + (seqR == loop ? " (the same as the loop)" : ""));
        System.out.println("  parallel reduce:             " + parR + "   off by " + exactErr(parR, exact));
        System.out.println("  DoubleStream.sum():          " + seqS + "   off by " + exactErr(seqS, exact) + " (compensated summation)");
        System.out.println("  parallel DoubleStream.sum(): " + parS + "   off by " + exactErr(parS, exact));

        System.out.println("== 6. A hand-written RecursiveTask over 1,000,000 longs (threshold 10,000) ==");
        long[] a = new long[1_000_000]; for (int i = 0; i < a.length; i++) a[i] = i;
        long got = ForkJoinPool.commonPool().invoke(new SumTask(a, 0, a.length));
        System.out.printf("  sum %,d (expected %,d), %d tasks created: %d leaves of %,d to %,d elements and %d that only split%n", got, (long) a.length * (a.length - 1) / 2, TASKS.get(), (TASKS.get() + 1) / 2, MINLEAF.get(), MAXLEAF.get(), TASKS.get() / 2);

        System.out.println("== 7. Shared state from inside a parallel stream ==");
        AtomicLong atomic = new AtomicLong(); LongAdder adder = new LongAdder();
        IntStream.range(0, 1_000_000).parallel().forEach(i -> { atomic.incrementAndGet(); adder.increment(); });
        List<Integer> safe = IntStream.range(0, 1_000_000).parallel().boxed().collect(Collectors.toList());
        Map<Integer, Long> byDigit = IntStream.range(0, 1_000_000).parallel().boxed().collect(Collectors.groupingByConcurrent(i -> i % 10, Collectors.counting()));
        System.out.println("  AtomicLong " + atomic.get() + ", LongAdder " + adder.sum() + ", collect(toList()) size " + safe.size() + ", groupingByConcurrent counts " + new TreeMap<>(byDigit).values());
        try { Stream.of("a", "b", "a").parallel().collect(Collectors.toMap(x -> x, x -> 1)); } catch (IllegalStateException e) { Throwable root = e; while (root.getCause() != null) root = root.getCause();   // a worker's exception may come back wrapped (section 10 counts how often)
            System.out.println("  toMap with a duplicate key and no merge function: " + e.getClass().getSimpleName() + ", root cause: " + root.getMessage()); }
        System.out.println("  toMap with Integer::sum as the merge: " + new TreeMap<>(Stream.of("a", "b", "a").parallel().collect(Collectors.toMap(x -> x, x -> 1, Integer::sum))));
    }
}
```

Real output (JDK 21):

```text
== 1. The common pool on this box ==
  CPUs 8, common pool parallelism 7 (CPUs - 1; the calling thread also works), so a stream aims for about 28 leaves
== 2. How sources split (trySplit, 3 levels deep, or until it refuses) ==
  ArrayList of 1,000:          [125, 125, 125, 125, 125, 125, 125, 125]
  IntStream.range(0, 1000):    [125, 125, 125, 125, 125, 125, 125, 125]
  int[1001]:                   [125, 125, 125, 125, 125, 125, 125, 126]
  LinkedList of 10,000:        chunks split off in turn [1024, 2048, 3072, 3856, 0]
  an Iterator of 10,000:       chunks split off in turn [1024, 2048, 3072, 3856, 0]
  HashSet of 1,000 (estimates): [125, 125, 125, 125, 125, 125, 125, 125]
== 3. Counting leaves: reduce(1, Integer::sum) over n ones adds the identity once per leaf ==
  n         1: sequential         2 (1 extra), parallel ArrayList         2 (1 leaves), parallel LinkedList         2 (1)
  n        10: sequential        11 (1 extra), parallel ArrayList        20 (10 leaves), parallel LinkedList        21 (11)
  n        28: sequential        29 (1 extra), parallel ArrayList        56 (28 leaves), parallel LinkedList        57 (29)
  n        29: sequential        30 (1 extra), parallel ArrayList        58 (29 leaves), parallel LinkedList        59 (30)
  n       100: sequential       101 (1 extra), parallel ArrayList       136 (36 leaves), parallel LinkedList       137 (37)
  n     1,000: sequential     1,001 (1 extra), parallel ArrayList     1,032 (32 leaves), parallel LinkedList     1,033 (33)
  n 1,000,000: sequential 1,000,001 (1 extra), parallel ArrayList 1,000,032 (32 leaves), parallel LinkedList 1,000,053 (53)
== 4. Reductions that are only right sequentially ==
  sum 1..1000 with identity 0:       sequential 500500, parallel 500500
  subtraction (not associative):     sequential -500500, parallel 0
  max with identity 0 on negatives:  0 (the true max is -1; Optional reduce(Integer::max) gives -1)
  forEachOrdered keeps order:        abcdefghijklmnopqrstuvwxyzabcd; collect(toList()) keeps it too: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]
== 5. Summing 1,000,000 doubles of mixed size (seed 67) ==
  exact (BigDecimal):          -286237343871762817.59
  a for loop:                  -2.8623734387175427E17   off by 8550
  reduce(0, Double::sum):      -2.8623734387175427E17   off by 8550 (the same as the loop)
  parallel reduce:             -2.8623734387176224E17   off by 578
  DoubleStream.sum():          -2.862373438717628E17   off by 1.59 (compensated summation)
  parallel DoubleStream.sum(): -2.862373438717628E17   off by 1.59
== 6. A hand-written RecursiveTask over 1,000,000 longs (threshold 10,000) ==
  sum 499,999,500,000 (expected 499,999,500,000), 255 tasks created: 128 leaves of 7,812 to 7,813 elements and 127 that only split
== 7. Shared state from inside a parallel stream ==
  AtomicLong 1000000, LongAdder 1000000, collect(toList()) size 1000000, groupingByConcurrent counts [100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000]
  toMap with a duplicate key and no merge function: IllegalStateException, root cause: Duplicate key a (attempted merging values 1 and 1)
  toMap with Integer::sum as the merge: {a=2, b=1}
```

What it shows:
- **Section 2:** array-backed sources split exactly in halves (a `SUBSIZED` source); `int[1001]` leaves one piece of 126. A `LinkedList` can't jump to its middle, so its spliterator copies a chunk into an array and hands that off: 1,024 elements, then 2,048, then 3,072, then all 3,856 left, leaving an empty remainder. An iterator wrapped by `Spliterators.spliterator` does the same. A `HashSet` splits its table, so the 125s are estimates; the real pieces depend on which buckets are full.
- **Section 3:** the leaf count. With 10 elements, every element is a leaf (10); from 100 elements on, the count stays between 32 and 36 for an `ArrayList`. A `LinkedList` gets one leaf more at small sizes (probably the empty remainder from section 2) and 53 at 1,000,000, because its chunks are cut further on their own.
- **Section 4:** with a true identity and an associative operation, parallel equals sequential (500,500). Subtraction is not associative: each leaf subtracts from 0, then partial results are subtracted from each other, giving 0. `Integer::max` with identity 0 isn't wrong in a sequential stream over positives, but over negatives every leaf starts at 0; the `Optional` form has no identity and is right.
- **Section 5:** the loop and the sequential `reduce` add in the same order and get the same, worst, answer (off by 8,550); the parallel `reduce` adds in a tree, where the partial sums are smaller, which likely explains why it lost less (578), but it is also a *different* answer from the sequential one; `DoubleStream.sum()` compensates and is off by 1.59 either way.
- **Section 6:** a threshold of 10,000 on 1,000,000 elements splits in halves 7 times: 128 leaves, 127 splitting tasks, 255 tasks in all.
- **Section 7:** atomics, `LongAdder` and collectors give exact results. `toMap` without a merge function throws on a duplicate key, in parallel as in sequential.

## 4. When parallel pays, and when it hurts (timed)
> **In one line:** big arrays of primitives: about 6–8 times faster on 8 CPUs; a tiny array: 23–42 times slower; blocking tasks: the common pool's 8 threads take 8 rounds where 56 threads take one.
>
> **Picture:** eight markers are great for a thousand papers, absurd for three, and useless when each paper means waiting 20 ms for a phone call.

`ParallelBench` times the same sums of squares over 20,000,000 `long`s in an array, 5,000,000 boxed `Integer`s in an `ArrayList` and 1,000,000 in a `LinkedList`; a 1,000-element `int[]` summed 20,000 times; 56 tasks that each sleep 20 ms (a stand-in for blocking I/O) on the common pool, in a `ForkJoinPool(56)` and on virtual threads; then three things that go wrong: `ArrayList.add` from a parallel `forEach` (50 trials), `toMap` with duplicate keys (1,000 trials) and `findAny` (200 trials).

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

public class ParallelBench {                                                    // when parallel streams pay, when they don't, and what goes wrong; times change every run
    static long sink;
    static long loop(long[] a) { long s = 0; for (long x : a) s += x * x; return s; }   // its own method, so the JIT compiles it like the streams' lambdas
    static double ms(long t0) { return (System.nanoTime() - t0) / 1e6; }
    static void sleep(int ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); } }
    public static void main(String[] args) throws Exception {
        long[] big = new long[20_000_000]; for (int i = 0; i < big.length; i++) big[i] = i % 1000;
        ArrayList<Integer> boxed = new ArrayList<>(); for (int i = 0; i < 5_000_000; i++) boxed.add(i % 1000);
        LinkedList<Integer> linked = new LinkedList<>(boxed.subList(0, 1_000_000));
        int[] small = new int[1_000]; Arrays.fill(small, 3);
        System.out.println("-- CPU-bound work, each case run twice, the second shown --");
        for (int round = 0; round < 2; round++) {
            double[] t = new double[8]; long t0;
            t0 = System.nanoTime(); sink += loop(big); t[0] = ms(t0);
            t0 = System.nanoTime(); sink += Arrays.stream(big).map(x -> x * x).sum(); t[1] = ms(t0);
            t0 = System.nanoTime(); sink += Arrays.stream(big).parallel().map(x -> x * x).sum(); t[2] = ms(t0);
            t0 = System.nanoTime(); sink += boxed.stream().mapToLong(x -> (long) x * x).sum(); t[3] = ms(t0);
            t0 = System.nanoTime(); sink += boxed.parallelStream().mapToLong(x -> (long) x * x).sum(); t[4] = ms(t0);
            t0 = System.nanoTime(); sink += linked.stream().mapToLong(x -> (long) x * x).sum(); t[5] = ms(t0);
            t0 = System.nanoTime(); sink += linked.parallelStream().mapToLong(x -> (long) x * x).sum(); t[6] = ms(t0);
            t0 = System.nanoTime(); for (int k = 0; k < 20_000; k++) sink += Arrays.stream(small).sum(); double a = ms(t0);
            t0 = System.nanoTime(); for (int k = 0; k < 20_000; k++) sink += Arrays.stream(small).parallel().sum(); double b = ms(t0);
            if (round == 1) {
                System.out.printf("20,000,000 longs, x*x summed  | for loop %,8.1f ms | sequential stream %,8.1f ms | parallel stream %,8.1f ms%n", t[0], t[1], t[2]);
                System.out.printf("5,000,000 boxed in ArrayList  | sequential %,8.1f ms | parallel %,8.1f ms%n", t[3], t[4]);
                System.out.printf("1,000,000 boxed in LinkedList | sequential %,8.1f ms | parallel %,8.1f ms%n", t[5], t[6]);
                System.out.printf("1,000 ints, summed 20,000 times | sequential %,6.2f µs a sum | parallel %,6.2f µs a sum%n", a * 1000 / 20_000, b * 1000 / 20_000);
            }
        }
        System.out.println("-- 56 tasks that each sleep 20 ms (blocking I/O stand-ins), the second of two rounds --");
        for (int round = 0; round < 2; round++) {
            long t0 = System.nanoTime(); IntStream.range(0, 56).parallel().forEach(i -> sleep(20)); double common = ms(t0);
            ForkJoinPool own = new ForkJoinPool(56); t0 = System.nanoTime(); own.submit(() -> IntStream.range(0, 56).parallel().forEach(i -> sleep(20))).get(); double mine = ms(t0); own.shutdown();
            t0 = System.nanoTime(); try (ExecutorService v = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 56; i++) v.submit(() -> sleep(20)); } double virt = ms(t0);
            if (round == 1) System.out.printf("parallel stream, common pool %,6.1f ms | the same stream in a ForkJoinPool(56) %,6.1f ms | 56 virtual threads %,6.1f ms%n", common, mine, virt);
        }
        System.out.println("-- what goes wrong --");
        int crashed = 0, minSize = Integer.MAX_VALUE, maxSize = 0;
        for (int trial = 0; trial < 50; trial++) {
            List<Integer> unsafe = new ArrayList<>();
            try { IntStream.range(0, 100_000).parallel().forEach(unsafe::add); minSize = Math.min(minSize, unsafe.size()); maxSize = Math.max(maxSize, unsafe.size()); }
            catch (RuntimeException e) { crashed++; }
        }
        System.out.printf("ArrayList.add from a parallel forEach, 100,000 adds, 50 trials | threw %d times | sizes when it didn't: %,d to %,d%n", crashed, minSize, maxSize);
        int wrapped = 0, direct = 0;
        for (int trial = 0; trial < 1_000; trial++) {
            try { IntStream.range(0, 10_000).parallel().boxed().collect(Collectors.toMap(i -> i % 5_000, i -> i)); }
            catch (IllegalStateException e) { if (e.getCause() != null) wrapped++; else direct++; }
        }
        System.out.printf("toMap duplicate key, 1,000 parallel trials | the original exception %d times | a copy wrapping it (thrown in a worker) %d times%n", direct, wrapped);
        Set<Integer> seen = new TreeSet<>(); int first = 0;
        for (int trial = 0; trial < 200; trial++) { int v = IntStream.range(0, 1_000_000).parallel().filter(x -> x % 1000 == 999).findAny().getAsInt(); seen.add(v); if (v == 999) first++; }
        System.out.printf("findAny on a parallel stream, 200 trials | %d distinct answers | the first match (999) %d times%n", seen.size(), first);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
-- CPU-bound work, each case run twice, the second shown --
20,000,000 longs, x*x summed  | for loop     26.7 ms | sequential stream     30.5 ms | parallel stream      4.2 ms
5,000,000 boxed in ArrayList  | sequential     26.8 ms | parallel      2.9 ms
1,000,000 boxed in LinkedList | sequential      7.7 ms | parallel     10.0 ms
1,000 ints, summed 20,000 times | sequential   0.50 µs a sum | parallel  16.20 µs a sum
-- 56 tasks that each sleep 20 ms (blocking I/O stand-ins), the second of two rounds --
parallel stream, common pool  161.2 ms | the same stream in a ForkJoinPool(56)   28.1 ms | 56 virtual threads   21.0 ms
-- what goes wrong --
ArrayList.add from a parallel forEach, 100,000 adds, 50 trials | threw 6 times | sizes when it didn't: 13,379 to 100,000
toMap duplicate key, 1,000 parallel trials | the original exception 110 times | a copy wrapping it (thrown in a worker) 890 times
findAny on a parallel stream, 200 trials | 8 distinct answers | the first match (999) 0 times
```

What 7 runs showed:
- **Primitive arrays:** the `for` loop took 20.2–26.7 ms, the sequential stream 23.2–30.5 ms and the parallel stream 3.0–4.2 ms, 6–8 times faster than the sequential stream on 8 CPUs. Halves are free to cut and the work is independent.
- **Boxed `ArrayList`:** sequential 17.9–78.5 ms, parallel 2.3–3.5 ms (5–29 times faster). More than 8 times in some runs, so the CPU count isn't the whole story; my guess, not measured, is that the sequential pass is waiting on memory (5,000,000 `Integer` objects to dereference) and the parallel one gets more memory traffic in flight at once. The sequential time also varied the most of all the cases.
- **`LinkedList`:** sequential 7.2–9.3 ms, parallel 5.9–10.0 ms; parallel was slower in 2 of 7 runs. Copying chunks into arrays is sequential work, done before any worker can start.
- **Tiny inputs:** summing 1,000 ints took 0.38–0.54 µs sequentially and 12.28–16.20 µs in parallel: splitting into ~28 tasks and handing them to other threads costs far more than adding 1,000 numbers.
- **Blocking:** 56 sleeps of 20 ms took 161.2–162.2 ms on the common pool (7 workers plus the calling thread: 7 rounds of 8 is at least 140 ms), 28.1–43.1 ms when the same stream ran inside a `ForkJoinPool(56)` (a parallel stream started from inside a pool uses that pool, as I know it), and 21.0–21.3 ms on virtual threads. And while the common pool sleeps, every other parallel stream and default `CompletableFuture` in the JVM waits for it.
- **Unsafe adds:** `ArrayList.add` from a parallel `forEach` threw an exception (the program counts it, not its type) in 5–8 of 50 trials, and the size when it didn't throw was anywhere from 12,799 to 100,000 of 100,000. A run with all 100,000 proves nothing.
- **Exceptions from workers:** of 1,000 `toMap` failures, 110–173 were the original exception and 827–890 a copy wrapping it, so code that matches the message of an exception from a parallel stream works only sometimes.
- **`findAny`:** 200 trials gave 7–12 different answers and never the first match: "any" means any.

## 5. Patterns in production practice
> **In one line:** prefer plain sequential code; go parallel only for big, CPU-bound, independent work over splittable sources, measured.
>
> **Picture:** hiring extra markers only for the big exams, and never for the ones that need phone calls.

- **Request handlers:** don't use parallel streams inside web request threads by default: all requests share one common pool, so one big parallel stream slows the others, and the gain per request is small. Use them in batch jobs and reports (Day 44).
- **Blocking work:** never in the common pool. Use virtual threads (Day 26) or a dedicated executor sized for the I/O, and `CompletableFuture.supplyAsync(..., executor)` with an explicit executor (Day 52).
- **Own pool:** `new ForkJoinPool(n).submit(() -> list.parallelStream()...).get()` runs the stream in that pool, as I know it (section 4 measured the effect), but it is not documented as a guarantee; size the common pool with `-Djava.util.concurrent.ForkJoinPool.common.parallelism=n` if you must.
- **Containers:** the common pool sizes itself from `availableProcessors()`, which follows the container's CPU limit on modern JDKs, as I know it; a pod with 1 CPU gets parallelism 1 and no speedup (Day 21).
- **Reductions:** use `sum()`, `summaryStatistics()`, collectors and `Optional`-returning `reduce` rather than hand-written identities; for money, `BigDecimal` or `long` cents, never doubles (Day 42).
- **Measure:** use JMH or at least warm-up and repeated runs (Day 63); one run of a parallel stream measures almost nothing.

## 6. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs use, and their costs.
>
> **Picture:** what's in the marking room's cupboard.

- **`Collection.parallelStream()`, `stream().parallel()`:** the same pipeline, run by splitting; `sequential()` switches back, and the last call wins for the whole pipeline.
- **`Spliterator.trySplit()` and `estimateSize()`:** the split protocol; `Spliterators.spliterator(iterator, size, flags)` wraps an iterator with chunks of growing size.
- **`ForkJoinPool.commonPool()`, `getParallelism()`, `invoke`, `submit`:** the shared pool; `invoke` runs a task and waits.
- **`RecursiveTask` / `RecursiveAction`:** fork/join tasks with and without a result; fork one half, compute the other, then join (forking both and joining both wastes the current thread).
- **`AtomicLong`, `LongAdder`:** thread-safe counters; `LongAdder` spreads contention over cells and sums them on read (Day 34).
- **`Collectors.toList()`, `toMap(k, v, merge)`, `groupingByConcurrent`:** collectors combine per-leaf containers, so they are safe in parallel; `groupingByConcurrent` shares one `ConcurrentHashMap` and gives up order.
- **`DoubleStream.sum()`:** compensated summation, as its docs allow and the program's 1.59 against 8,550 suggests.
- **`BigDecimal(double)`:** the exact value of a double, used for the true sum.

## 7. Common mistakes
> **In one line:** what makes parallel streams slow or wrong.
>
> **Picture:** the marking room's incident book.

- Adding to an `ArrayList` or a `HashMap` from `forEach` in a parallel stream; collect instead.
- A `reduce` identity that isn't one (`reduce(1, Integer::sum)`, `reduce(0, Integer::max)`), or an operation that isn't associative (subtraction, averages of averages).
- Expecting a parallel double sum to equal the sequential one.
- `forEach` or `findAny` when order matters; use `forEachOrdered` or `findFirst` (and pay for it).
- Parallel over a `LinkedList`, an iterator, `Stream.iterate`, or I/O lines: the source splits badly.
- Tiny inputs or cheap per-element work: the splitting costs more.
- Blocking calls (HTTP, JDBC, `sleep`) in the common pool; they stall every user of it.
- Matching the message of an exception thrown from a parallel stream; it may be wrapped.
- Measuring once, cold.

## 8. Every-corner checklist
> **In one line:** questions to answer before writing `.parallel()`.
>
> **Picture:** the room manager's list.

- [ ] Is the work CPU-bound, and big (roughly N × cost per element well above the splitting cost)?
- [ ] Does the source split well (arrays, `ArrayList`, ranges)?
- [ ] Is every lambda free of side effects on shared state?
- [ ] Is the reduction associative, with a true identity? Are doubles acceptable?
- [ ] Does order matter (`forEachOrdered`, `findFirst`, `toList`)?
- [ ] Which pool runs it, and who else shares that pool?
- [ ] Any blocking call inside?
- [ ] How many CPUs in production (containers)?
- [ ] Exceptions: matched by type and cause, not by message?
- [ ] Measured with warm-up, against the sequential version?

## 9. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the room manager explaining the room.

1. **When is a parallel stream faster?** Large, CPU-bound, independent work over a source that splits well; here 20,000,000 longs ran about 6–8 times faster on 8 CPUs, and 1,000 ints ran 23–42 times slower.
2. **Which threads run it?** The common `ForkJoinPool` (CPUs − 1 workers) plus the calling thread.
3. **What is work stealing?** Each worker has a deque; it takes its own tasks from one end, and idle workers steal from the other end, so big early-forked tasks get stolen first.
4. **Why does a wrong identity matter?** Each leaf starts from it: a 1 instead of 0 added 32 to a sum of a million.
5. **Why can a parallel double sum differ?** Floating-point addition isn't associative; the tree order rounds differently (578 off against 8,550 here); `DoubleStream.sum()` compensates.
6. **Why is `LinkedList` bad for parallel streams?** It can't split in the middle; it copies growing chunks (1,024, 2,048, …) into arrays one after another.
7. **How do you run a parallel stream in your own pool?** Submit it from a task in that pool; or use an executor and `CompletableFuture`s explicitly, which is clearer.
8. **`forEach` vs `forEachOrdered`?** `forEach` runs in any order on any thread; `forEachOrdered` keeps encounter order at a cost.

## 10. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the room manager.

- **After adding `.parallel()` to an export endpoint, all other endpoints got slower under load.** They share the common pool (and CPUs); remove it, or move exports to a batch job with its own pool.
- **A nightly report's total differs by a few cents from yesterday's run on the same data.** Doubles summed in a different order; use `BigDecimal` or integer cents.
- **A parallel stream calling a REST API is slower than expected and the app freezes.** Blocking calls in the common pool; use virtual threads or an executor sized for I/O.
- **A list built in `parallelStream().forEach(list::add)` is sometimes short, sometimes throws.** `ArrayList` isn't thread-safe; `collect(Collectors.toList())`.
- **A 16-core laptop's speedup disappears in production.** The container has 2 CPUs; check `availableProcessors()` and the pool's parallelism.

## 11. Practice tasks and quick revision
> **In one line:** the practice set, and six lines to remember.
>
> **Picture:** the marking room's rules on one card.

**Practice:** [Day 67 practice problems](day-67-practice-problems.md): 12 Java problems on splitting, leaves, identities, associativity, summation, collectors, fork/join tasks, scheduling, Amdahl's law, blocking and parallel prefix sums.

**Quick revision:**
- Common pool: CPUs − 1 workers plus the caller; about 4 leaves per worker.
- Arrays and `ArrayList` split in halves; linked lists and iterators in growing chunks.
- `reduce` needs a true identity and an associative operation; doubles aren't.
- Collect, don't mutate shared state; atomics and `LongAdder` for counters.
- Parallel pays for big CPU-bound work; it costs for tiny work; never block in the common pool.
- Measure, warmed up, against the sequential version.
