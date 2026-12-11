# Backend Day 107: How `Arrays.sort(int[])` Works Inside (JDK 21 sorts primitive arrays with a **dual-pivot quicksort**: it picks **five samples** near the middle, sorts them with a tiny sorting network, and if they're all different splits the array around **two pivots** into three parts (less than the first, between, greater than the second); if samples repeat it switches to a **3-way single-pivot** split that sets all equal values aside at once; parts under 44 elements get **insertion sort**, and after 64 levels of splitting it gives up on quicksort and runs **heap sort**, so no input can make it quadratic)

**Goal:**
- Know what `Arrays.sort(int[])` actually does, step by step, from the OpenJDK 21 source: the insertion-sort threshold, the five sample positions, the pivot choice, the two partitioning schemes, the loop on the left part, and the depth limit that switches to heap sort, well enough to write the core in about 100 lines of Java that sorts exactly like the JDK's core on every input.
- See why two pivots and why the special case for repeated values: all-equal arrays sort in one pass, and few distinct values in a handful.
- See an **adversary** at work: a comparator that invents the values while the sort runs, always making the pivots bad. It pushes the sort to its 64-level limit, and only the heap-sort fallback keeps the cost at 9 × n log2 n instead of growing like n².
- Know the costs: about 62.3–67.0 ms for 1,000,000 random ints on this box, under 1.5 ms for sorted or all-equal input, 13.9–16.5 ms with `parallelSort` on 8 CPUs, and about 3.5 times as long for the same values boxed in an `Integer[]`.
- Ready for: "What sort does Java use for `int[]`?", "Why is it not stable, and does it matter?", "Can quicksort be O(n²) in Java?", "Why is sorting `Integer[]` slower than `int[]`?", "What's wrong with `(a, b) -> a - b`?", "When does `parallelSort` help?".

**Run:** `javac QuickLab.java && java QuickLab` on JDK 21 (about 7 s: two traced partitioning steps, 10,000 arrays of 10 shapes against `Arrays.sort`, comparison counts per shape, the adversary, and 8 planted bugs). The timed part uses the lab's classes: `javac QuickLab.java QuickTimed.java && java QuickTimed` (about 11 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this JDK's `src.zip` is a broken link on the box, so I read `DualPivotQuicksort.java` from the OpenJDK `jdk21u` repository on GitHub (raw file, 4,164 lines) and ported the `int[]` path from it. Every constant and step in section 1 is from that file, not from memory. I didn't confirm that the file matches this exact build (21.0.13.1) line by line.
- **What my port leaves out** (and so where it differs from the JDK): the "mixed" insertion sort the JDK uses for small parts that are not leftmost (pin insertion plus pair insertion, up to 65 + depth elements), the run detection and merging (`tryMergeRuns`, tried for the whole array and for big parts), and the parallel `Sorter`. The partitioning, sampling, thresholds and heap sort are the JDK's, with every comparison going through a counting comparator.
- `QuickLab` printed the same output on 6 runs (md5 `cda5b271`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **10,000 arrays** (seed 1071), 10 shapes (random, range 0..n, 4 values, all equal, ascending, descending, organ pipe, sawtooth, nearly sorted, extremes such as `Integer.MIN_VALUE` and `MAX_VALUE`), sizes 0–20,000: my port's output must equal `Arrays.sort`'s, and its comparisons must stay under **4 n log2 n + 2n**.
  - **Heap sort on its own** on 2,000 arrays (normally it runs only after 64 levels, so random inputs would never test it).
  - **The adversary** at n = 1,000, 10,000 and 20,000: the result must be sorted, cost at most 40 n log2 n comparisons, and the "killer" input it leaves behind must replay exactly the same number of comparisons through a plain comparator.
  - **8 planted bugs** must each break at least one check.
- **Checked by a separate program:** `xcheck.py` sorts every 19th array (527 of them) with Python's own `sorted()`, and runs its own Python port of the JDK code, written from the OpenJDK file rather than from my Java, to recount the comparisons; it also replays the three killer inputs (section 3).
- `QuickTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - **My first adversary had its freezing rule backwards.** McIlroy's adversary turns the likely pivot into a small value; I first froze the *other* value, and the result was meaningless. After fixing that, **McIlroy's own rule didn't hurt this sort at all** (1.1 × n log2 n at n = 20,000, as the output still shows): it guesses that the pivot is the gas value compared most recently, but this sort compares each element with *both* pivots, and the comparison with the first pivot, which is already decided, moves the guess to the element instead. Guessing "the gas value compared most often" works: it drives the sort to its 64-level limit. Both are in the output.
  - The first run crashed when making a "nearly sorted" array of size 0 (`Random.nextInt(0)`); I guarded it.
  - The `dump` mode first wrote every 20th array, which with 10 shapes in rotation meant only the random shape; `xcheck.py` therefore saw nothing from `EQUAL_SAMPLES_USE_TWO_PIVOTS`. It now writes every 19th, so all shapes appear.
  - My first `xcheck.py` reported `HEAP_SIFT_PAST_END` as clean: with that bug the dump crashes (`ArrayIndexOutOfBoundsException`) before writing any killer, and the script only checked the killers it found. A missing killer now counts as failing.
  - The killer input turned out to sort *faster* than random input in `Arrays.sort` (section 4). To look for a reason I added two counts to `QuickTimed` (descents and the longest descending stretch) and reran all its timings.

**What you'll be able to do after this:**
- Explain the JDK's primitive sort precisely, including the parts interviewers rarely expect you to know (sampling, two partitioning schemes, the depth limit).
- Write a correct dual-pivot or 3-way quicksort, and recognise the classic bugs (off-by-one bounds, lost pivots, subtraction comparators).
- Choose between `int[]`, `Integer[]`, `parallelSort` and a `Comparator` with numbers to back the choice.

---

## 1. Simple explanation
> **In one line:** split the array around two values into small, middle and large; repeat on each part; use insertion sort for small parts and heap sort if splitting goes on too long.
>
> **Picture:** sorting exam papers by mark. Pull five papers from the middle of the pile, pick the lowest and highest of those five marks as dividers, and deal every paper into three piles: below the low divider, between, above the high one. Then do the same with each pile, and sort tiny piles by hand.

**The steps in `DualPivotQuicksort.sort(int[] a, bits, low, high)` (JDK 21, sequential path):**
1. **Small part (fewer than 44 elements):** insertion sort, done. (Non-leftmost parts use a "mixed" insertion sort, up to 65 + depth elements; my port uses plain insertion sort.)
2. **Whole array, or a big part over 4,096 elements:** first try to find and merge already-sorted runs (`tryMergeRuns`); if the input is nearly sorted, that's the whole job. (Not in my port.)
3. **Depth limit:** `bits += 6`; if it passes 384 (64 levels), heap sort this part and stop. This is what makes the worst case O(n log n).
4. **Five samples:** `step = (size >> 3) * 3 + 3`, about 3/8 of the part; `e1 = low + step`, `e5 = end - step`, `e3` the middle, `e2` and `e4` halfway between. They sit in the middle quarter of the part. A 4-element sorting network sorts `e1, e2, e4, e5`, then `a[e3]` is inserted.
5. **All five different:** **two pivots**, `pivot1 = a[e1]` and `pivot2 = a[e5]` (the smallest and largest sample). Partition backwards into `< pivot1 | pivot1..pivot2 | > pivot2`, put the pivots in their final places, and recursively sort the middle and right parts.
6. **Some samples equal:** **one pivot**, `a[e3]` (the median sample), with a 3-way "Dutch national flag" partition into `< pivot | == pivot | > pivot`. The equal block is finished; sort the right part recursively.
7. **The left part** is not a recursive call: the method sets `high = lower` and loops.

**Why two pivots?** Each partitioning pass reads every element once and puts it in one of three parts instead of two, so there are fewer passes over memory. With five random samples, the smallest and largest are about the 1/6 and 5/6 points, so the middle part gets about two-thirds of the elements. (In the trace below: 7 left, 48 middle, 3 right.)

**Why heap sort as the fallback?** It's O(n log n) on every input, sorts in place, and needs no extra memory. It's slower than quicksort on average (scattered memory access), so it's only the safety net.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Pivot** | A value the part is split around; elements go left or right of it by comparison |
| **Dual-pivot quicksort** | Quicksort with two pivots p1 ≤ p2 and three parts; Yaroslavskiy's variant became Java 7's primitive sort |
| **3-way partitioning** | Splitting into less, equal and greater; equal elements are done after one pass |
| **Sorting network** | A fixed sequence of compare-and-swap steps (here 5 of them for 4 elements) |
| **Introsort-style fallback** | Switch to heap sort when recursion gets too deep, so the worst case stays O(n log n) |
| **Stable sort** | Equal elements keep their input order; irrelevant for primitives, where equal values are indistinguishable |
| **Adversary** | An opponent that chooses the input (here, while the sort runs) to make the algorithm as slow as possible |
| **Killer input** | The fixed array an adversary leaves behind; the same code sorting it again repeats the same comparisons |
| **Comparisons / (n log2 n)** | How I compare costs across sizes; a good sort stays near a constant, a quadratic one grows with n |

## 3. The program: the JDK's core rebuilt and checked against `Arrays.sort`
> **In one line:** the port sorts 10,000 arrays exactly like `Arrays.sort`, stays under the comparison budget on every shape, survives the adversary only because of the heap-sort fallback, and every planted bug breaks a check.
>
> **Picture:** a mechanic's replica of an engine, with a counter on every moving part, run side by side with the factory engine.

```java
import java.util.*;

// QuickLab: how Arrays.sort(int[]) works inside on JDK 21: a dual-pivot quicksort, ported from OpenJDK's DualPivotQuicksort
// (the int[] path) with every comparison going through a counting comparator, checked against Arrays.sort itself.
public class QuickLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    static final int MAX_INSERTION_SORT_SIZE = 44;   // as in the JDK
    static final int DELTA = 3 << 1;                 // each partitioning level adds 6 to "bits"
    static final int MAX_RECURSION_DEPTH = 64 * DELTA;   // past 64 levels: heap sort

    interface Cmp { boolean less(int x, int y); }

    static final class Sorter {
        final Cmp c; long cmps; int heapSorts, maxLevel; boolean trace;
        Sorter(Cmp c) { this.c = c; }
        boolean lt(int x, int y) { cmps++; return c.less(x, y); }
        void swap(int[] a, int i, int j) { int t = a[i]; a[i] = a[j]; a[j] = t; }

        void sort(int[] a) { sort(a, 0, 0, a.length); }

        void sort(int[] a, int bits, int low, int high) {
            while (true) {
                int end = high - 1, size = high - low;
                if (size < MAX_INSERTION_SORT_SIZE) { insertionSort(a, low, high); return; }
                if ((bits += DELTA) > MAX_RECURSION_DEPTH && !bug("NO_HEAPSORT_FALLBACK")) { heapSort(a, low, high); heapSorts++; return; }
                maxLevel = Math.max(maxLevel, bits / DELTA);

                int step = bug("SAMPLES_AT_ENDS") ? 1 : (size >> 3) * 3 + 3;   // five samples around the middle, unevenly spaced
                int e1 = low + step, e5 = end - step, e3 = (e1 + e5) >>> 1, e2 = (e1 + e3) >>> 1, e4 = (e3 + e5) >>> 1;
                int a3 = a[e3];
                // sort a[e1], a[e2], a[e4], a[e5] with a 4-element network, then insert a3
                if (lt(a[e5], a[e2])) swap(a, e5, e2);
                if (lt(a[e4], a[e1])) swap(a, e4, e1);
                if (lt(a[e5], a[e4])) swap(a, e5, e4);
                if (lt(a[e2], a[e1])) swap(a, e2, e1);
                if (lt(a[e4], a[e2])) swap(a, e4, e2);
                if (lt(a3, a[e2])) {
                    if (lt(a3, a[e1])) { a[e3] = a[e2]; a[e2] = a[e1]; a[e1] = a3; } else { a[e3] = a[e2]; a[e2] = a3; }
                } else if (lt(a[e4], a3)) {
                    if (lt(a[e5], a3)) { a[e3] = a[e4]; a[e4] = a[e5]; a[e5] = a3; } else { a[e3] = a[e4]; a[e4] = a3; }
                }
                int lower = low, upper = end;
                boolean distinct = bug("EQUAL_SAMPLES_USE_TWO_PIVOTS")
                        ? !lt(a[e2], a[e1]) && !lt(a[e3], a[e2]) && !lt(a[e4], a[e3]) && !lt(a[e5], a[e4])
                        : lt(a[e1], a[e2]) && lt(a[e2], a[e3]) && lt(a[e3], a[e4]) && lt(a[e4], a[e5]);
                if (distinct) {
                    int pivot1 = a[e1], pivot2 = a[e5];          // the 1st and 5th samples: rough tertiles
                    a[e1] = a[lower]; a[e5] = a[upper];           // the ends go where the pivots were
                    while (lt(a[++lower], pivot1));
                    while (lt(pivot2, a[--upper]));
                    // backward 3-interval partitioning: (low, lower] < pivot1 <= (k, upper) <= pivot2 < [upper, end)
                    for (int unused = --lower, k = ++upper; --k > lower; ) {
                        int ak = a[k];
                        if (lt(ak, pivot1)) {                     // a[k] belongs on the left
                            while (lower < k) {
                                if (!lt(a[++lower], pivot1)) {
                                    if (lt(pivot2, a[lower])) { a[k] = a[--upper]; a[upper] = a[lower]; } else a[k] = a[lower];
                                    a[lower] = ak; break;
                                }
                            }
                        } else if (lt(pivot2, ak)) {              // a[k] belongs on the right
                            a[k] = a[--upper]; a[upper] = ak;
                        }
                    }
                    a[low] = a[lower]; a[lower] = pivot1;         // the pivots go to their final places
                    if (!bug("PIVOT2_NOT_RESTORED")) a[end] = a[upper];
                    a[upper] = pivot2;
                    if (trace) { traceDual(a, low, high, lower, upper, pivot1, pivot2); trace = false; }
                    sort(a, bits, lower + 1, upper);                                      // the middle part
                    sort(a, bits, bug("RIGHT_PART_OFF_BY_ONE") ? upper + 2 : upper + 1, high);   // the right part
                } else {
                    int pivot = a[e3];                            // many equal values: one pivot, 3-way partitioning
                    a[e3] = a[lower];
                    for (int k = ++upper; --k > lower; ) {
                        int ak = a[k]; boolean less = lt(ak, pivot);
                        if (less || lt(pivot, ak)) {
                            a[k] = pivot;
                            if (less) {
                                while (lt(a[++lower], pivot));
                                if (lt(pivot, a[lower])) a[--upper] = a[lower];
                                a[lower] = ak;
                            } else a[--upper] = ak;
                        }
                    }
                    a[low] = a[lower]; a[lower] = pivot;
                    if (trace) { System.out.printf("  single pivot %d: left [%d, %d), equal [%d, %d), right [%d, %d)%n", pivot, low, lower, lower, upper, upper, high); trace = false; }
                    sort(a, bits, upper, high);                   // the equal block is done
                }
                high = lower;                                     // loop on the left part instead of recursing
            }
        }

        void insertionSort(int[] a, int low, int high) {
            for (int i, k = low; ++k < high; ) {
                int ai = a[i = k];
                if (lt(ai, a[i - 1])) {
                    while (bug("INSERTION_STOPS_EARLY") ? --i > low && lt(ai, a[i]) : --i >= low && lt(ai, a[i])) a[i + 1] = a[i];
                    a[i + 1] = ai;
                }
            }
        }
        void heapSort(int[] a, int low, int high) {
            for (int k = (low + high) >>> 1; k > low; ) { --k; pushDown(a, k, a[k], low, high); }
            while (--high > low) { int max = a[low]; pushDown(a, low, a[high], low, high); a[high] = max; }
        }
        void pushDown(int[] a, int p, int value, int low, int high) {
            for (int k; ; a[p] = a[p = k]) {
                k = (p << 1) - low + 2;                           // the right child
                if (k > high) break;
                if (bug("HEAP_SIFT_PAST_END") ? lt(a[k], a[k - 1]) : k == high || lt(a[k], a[k - 1])) --k;
                if (!lt(value, a[k])) break;
            }
            a[p] = value;
        }
        void traceDual(int[] a, int low, int high, int lower, int upper, int p1, int p2) {
            System.out.printf("  pivots %d and %d; after one partitioning step:%n", p1, p2);
            System.out.println("  left  (< " + p1 + "):  " + Arrays.toString(Arrays.copyOfRange(a, low, lower)));
            System.out.println("  pivot1 at " + lower + ", middle (" + p1 + ".." + p2 + "): " + Arrays.toString(Arrays.copyOfRange(a, lower + 1, upper)));
            System.out.println("  pivot2 at " + upper + ", right (> " + p2 + "): " + Arrays.toString(Arrays.copyOfRange(a, upper + 1, high)));
        }
    }

    static Cmp plain() { return bug("SUBTRACTION_COMPARE") ? (x, y) -> x - y < 0 : (x, y) -> x < y; }

    static final String[] SHAPES = {"random", "range 0..n", "4 values", "all equal", "ascending", "descending", "organ pipe", "sawtooth", "nearly sorted", "extremes"};
    static int[] make(Random r, int shape, int n) {
        int[] a = new int[n]; int m = 1 + r.nextInt(50);
        int[] ex = {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1, 0, 1, Integer.MAX_VALUE - 1, Integer.MAX_VALUE};
        for (int i = 0; i < n; i++) a[i] = switch (shape) {
            case 0 -> r.nextInt(); case 1 -> r.nextInt(n + 1); case 2 -> r.nextInt(4); case 3 -> 7;
            case 4, 8 -> i * 3 - n; case 5 -> n - i; case 6 -> Math.min(i, n - i); case 7 -> i % m; default -> ex[r.nextInt(ex.length)];
        };
        if (shape == 8 && n > 0) for (int s = 0; s < n / 50 + 1; s++) { int i = r.nextInt(n), j = r.nextInt(n); int t = a[i]; a[i] = a[j]; a[j] = t; }
        return a;
    }
    static long budget(int n) { return n < 2 ? 0 : (long) Math.ceil(4 * n * (Math.log(n) / Math.log(2)) + 2 * n); }

    // McIlroy's adversary ("A Killer Adversary for Quicksort", 1999): every value starts as "gas" (bigger than everything) and is
    // frozen to the next small value only when two gas values meet. Which one to freeze is a guess for the pivot: McIlroy freezes the
    // gas value compared most recently before ("candidate"); "mostCompared" freezes the gas value that has been compared most often.
    static final class Adversary implements Cmp {
        final int[] val, seen; final int gas; final boolean mostCompared; int solid, candidate;
        Adversary(int n, boolean mostCompared) { val = new int[n]; seen = new int[n]; gas = n; this.mostCompared = mostCompared; Arrays.fill(val, gas); }
        public boolean less(int x, int y) {
            seen[x]++; seen[y]++;
            if (val[x] == gas && val[y] == gas) {
                boolean freezeX = mostCompared ? seen[x] > seen[y] || seen[x] == seen[y] && x == candidate : x == candidate;
                if (freezeX) val[x] = solid++; else val[y] = solid++;   // the likely pivot becomes the smallest value so far
            }
            if (val[x] == gas) candidate = x; else if (val[y] == gas) candidate = y;
            return val[x] < val[y];
        }
    }
    static final class AdvResult { long cmps, replay; int heapSorts, maxLevel; boolean sorted; int[] killer; }
    static AdvResult adversary(int n, boolean mostCompared) {
        AdvResult res = new AdvResult(); Adversary adv = new Adversary(n, mostCompared); int[] ids = new int[n];
        for (int i = 0; i < n; i++) ids[i] = i;
        Sorter s = new Sorter(adv); s.sort(ids); res.cmps = s.cmps; res.heapSorts = s.heapSorts; res.maxLevel = s.maxLevel;
        int[] killer = adv.val.clone(); for (int i = 0; i < n; i++) if (killer[i] == adv.gas) killer[i] = adv.solid++;   // never frozen: any larger value
        res.killer = killer;
        int[] k2 = killer.clone(); Sorter s2 = new Sorter(plain()); s2.sort(k2); res.replay = s2.cmps;   // the plain input replays the same comparisons
        int[] ref = killer.clone(); Arrays.sort(ref); res.sorted = Arrays.equals(ref, k2);
        return res;
    }

    static final class Result { int cases, wrong, crashed, overBudget, heapWrong; double maxRatio; long totalCmps; Map<String, Integer> overByShape = new TreeMap<>(); }
    static Result run(long seed, int cases, boolean dump) {
        Random r = new Random(seed); Result R = new Result();
        for (int c = 0; c < cases; c++) {
            int shape = c % SHAPES.length;
            int n = switch (r.nextInt(10)) { case 0, 1, 2, 3 -> r.nextInt(101); case 4, 5, 6, 7, 8 -> 100 + r.nextInt(2901); default -> 3000 + r.nextInt(17001); };
            int[] a = make(r, shape, n), mine = a.clone(), ref = a.clone(); Arrays.sort(ref);
            Sorter s = new Sorter(plain()); R.cases++;
            try { s.sort(mine); } catch (RuntimeException e) { R.crashed++; continue; }
            if (!Arrays.equals(mine, ref)) R.wrong++;
            R.totalCmps += s.cmps;
            if (s.cmps > budget(n)) { R.overBudget++; R.overByShape.merge(SHAPES[shape], 1, Integer::sum); }
            if (n >= 44) R.maxRatio = Math.max(R.maxRatio, s.cmps / (n * Math.log(n) / Math.log(2)));
            if (dump && c % 19 == 0) {
                StringBuilder sb = new StringBuilder("C " + n + " " + s.cmps + "\nI");
                for (int x : a) sb.append(' ').append(x);
                sb.append("\nO"); for (int x : mine) sb.append(' ').append(x);
                System.out.println(sb);
            }
        }
        for (int c = 0; c < cases / 5; c++) {                    // heap sort on its own (normally reached only after 64 levels)
            int n = r.nextInt(300); int[] a = make(r, c % SHAPES.length, n), mine = a.clone(), ref = a.clone(); Arrays.sort(ref);
            try { new Sorter(plain()).heapSort(mine, 0, n); if (!Arrays.equals(mine, ref)) R.heapWrong++; } catch (RuntimeException e) { R.heapWrong++; }
        }
        return R;
    }

    static final int[] ADV_N = {1_000, 10_000, 20_000};
    static boolean advOk(AdvResult a, int n) { return a.sorted && a.replay == a.cmps && a.cmps <= 40L * n * (Math.log(n) / Math.log(2)); }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) {
            BUG = args.length > 1 ? args[1] : "";
            run(1071, 10_000, true);
            for (int n : ADV_N) { AdvResult a = adversary(n, true); System.out.println("A " + n + " " + a.cmps + " " + a.replay); StringBuilder sb = new StringBuilder("K"); for (int x : a.killer) sb.append(' ').append(x); System.out.println(sb); }
            return;
        }
        System.out.println("== one partitioning step on 60 values (dual pivot) ==");
        Random r = new Random(7); int[] demo = new int[60]; for (int i = 0; i < 60; i++) demo[i] = r.nextInt(100);
        System.out.println("  input: " + Arrays.toString(demo));
        Sorter d = new Sorter(plain()); d.trace = true; d.sort(demo);
        System.out.println("  sorted: " + Arrays.toString(demo) + " (" + d.cmps + " comparisons)");
        System.out.println("== one partitioning step on 60 values from 0..3 (samples not all different: single pivot) ==");
        int[] few = new int[60]; for (int i = 0; i < 60; i++) few[i] = r.nextInt(4);
        Sorter d2 = new Sorter(plain()); d2.trace = true; d2.sort(few);
        System.out.println("  sorted: " + Arrays.toString(few) + " (" + d2.cmps + " comparisons)");

        System.out.println("== 10,000 arrays (10 shapes, sizes 0..20,000) against Arrays.sort ==");
        Result R = run(1071, 10_000, false);
        System.out.printf("  wrong %d, crashed %d, over the budget 4 n log2 n + 2n: %d; worst comparisons / (n log2 n) for n >= 44: %.3f; heap sort alone on 2,000 arrays wrong %d%n",
            R.wrong, R.crashed, R.overBudget, R.maxRatio, R.heapWrong);
        System.out.println("== per shape, n = 20,000 (comparisons / (n log2 n), deepest level, heap sorts) ==");
        for (int sh = 0; sh < SHAPES.length; sh++) {
            int[] a = make(new Random(sh), sh, 20_000); Sorter s = new Sorter(plain()); s.sort(a);
            System.out.printf("  %-14s %,10d comparisons = %.3f; level %2d; heap sorts %d%n", SHAPES[sh], s.cmps, s.cmps / (20_000 * Math.log(20_000) / Math.log(2)), s.maxLevel, s.heapSorts);
        }
        System.out.println("== McIlroy's adversary: values decided only when compared ==");
        for (int n : ADV_N) {
            AdvResult a = adversary(n, false);
            System.out.printf("  McIlroy's rule (freeze the candidate), n %,6d: %,10d comparisons = %.1f x n log2 n (deepest level %d)%n", n, a.cmps, a.cmps / (n * Math.log(n) / Math.log(2)), a.maxLevel);
        }
        boolean advAll = true;
        for (int n : ADV_N) {
            AdvResult a = adversary(n, true); advAll &= advOk(a, n);
            System.out.printf("  freeze the most compared gas value, n %,6d: %,12d comparisons = %.1f x n log2 n (deepest level %d, heap sorts %d); the killer input replays %,d comparisons; sorted %b%n",
                n, a.cmps, a.cmps / (n * Math.log(n) / Math.log(2)), a.maxLevel, a.heapSorts, a.replay, a.sorted);
        }
        System.out.println("  the same killer through Arrays.sort: see QuickTimed");
        boolean good = R.wrong == 0 && R.crashed == 0 && R.overBudget == 0 && R.heapWrong == 0 && advAll;
        System.out.println("  all checks: " + (good ? "pass" : "FAIL"));

        System.out.println("== planted bugs (each must break a check) ==");
        String[] bugs = {"NO_HEAPSORT_FALLBACK", "SAMPLES_AT_ENDS", "EQUAL_SAMPLES_USE_TWO_PIVOTS", "INSERTION_STOPS_EARLY", "PIVOT2_NOT_RESTORED", "RIGHT_PART_OFF_BY_ONE", "HEAP_SIFT_PAST_END", "SUBTRACTION_COMPARE"};
        int caught = 0;
        for (String b : bugs) {
            BUG = b; Result B = run(1071, 3_000, false); StringJoiner adv = new StringJoiner(", "); boolean advBad = false;
            for (int n : ADV_N) {
                AdvResult a; try { a = adversary(n, true); } catch (StackOverflowError e) { adv.add(String.format("n %,d stack overflow", n)); advBad = true; continue; } catch (RuntimeException e) { adv.add(String.format("n %,d %s", n, e.getClass().getSimpleName())); advBad = true; continue; }
                boolean ok = advOk(a, n); advBad |= !ok; adv.add(String.format("n %,d %.1f x%s", n, a.cmps / (n * Math.log(n) / Math.log(2)), ok ? "" : (a.sorted ? " (over 40)" : " (unsorted)")));
            }
            boolean hit = B.wrong + B.crashed + B.overBudget + B.heapWrong > 0 || advBad; caught += hit ? 1 : 0;
            System.out.printf("  %-28s 3,000 arrays: wrong %d, crashed %d, over budget %d %s, heap sort alone wrong %d; adversary: %s%n",
                b, B.wrong, B.crashed, B.overBudget, B.overByShape, B.heapWrong, adv);
        }
        BUG = "";
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== one partitioning step on 60 values (dual pivot) ==
  input: [36, 64, 85, 44, 80, 54, 68, 49, 50, 34, 0, 12, 8, 11, 95, 62, 61, 38, 7, 79, 42, 24, 83, 51, 18, 4, 39, 0, 76, 11, 23, 73, 79, 91, 35, 92, 18, 6, 46, 34, 25, 80, 73, 47, 33, 95, 12, 89, 76, 52, 12, 45, 94, 70, 44, 52, 8, 65, 26, 57]
  pivots 11 and 92; after one partitioning step:
  left  (< 11):  [0, 8, 6, 0, 4, 7, 8]
  pivot1 at 7, middle (11..92): [50, 34, 49, 12, 68, 11, 64, 62, 61, 38, 54, 79, 42, 24, 83, 51, 36, 80, 18, 44, 76, 39, 23, 73, 79, 91, 35, 57, 18, 85, 46, 34, 25, 80, 73, 47, 33, 65, 12, 89, 76, 52, 12, 45, 26, 70, 44, 52]
  pivot2 at 56, right (> 92): [95, 94, 95]
  sorted: [0, 0, 4, 6, 7, 8, 8, 11, 11, 12, 12, 12, 18, 18, 23, 24, 25, 26, 33, 34, 34, 35, 36, 38, 39, 42, 44, 44, 45, 46, 47, 49, 50, 51, 52, 52, 54, 57, 61, 62, 64, 65, 68, 70, 73, 73, 76, 76, 79, 79, 80, 80, 83, 85, 89, 91, 92, 94, 95, 95] (612 comparisons)
== one partitioning step on 60 values from 0..3 (samples not all different: single pivot) ==
  single pivot 1: left [0, 12), equal [12, 30), right [30, 60)
  sorted: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3] (264 comparisons)
== 10,000 arrays (10 shapes, sizes 0..20,000) against Arrays.sort ==
  wrong 0, crashed 0, over the budget 4 n log2 n + 2n: 0; worst comparisons / (n log2 n) for n >= 44: 3.136; heap sort alone on 2,000 arrays wrong 0
== per shape, n = 20,000 (comparisons / (n log2 n), deepest level, heap sorts) ==
  random            507,022 comparisons = 1.774; level 16; heap sorts 0
  range 0..n        475,123 comparisons = 1.663; level 18; heap sorts 0
  4 values           70,199 comparisons = 0.246; level  4; heap sorts 0
  all equal          40,006 comparisons = 0.140; level  1; heap sorts 0
  ascending         173,020 comparisons = 0.605; level  7; heap sorts 0
  descending        183,066 comparisons = 0.641; level  7; heap sorts 0
  organ pipe        627,369 comparisons = 2.195; level 27; heap sorts 0
  sawtooth          209,377 comparisons = 0.733; level 12; heap sorts 0
  nearly sorted     334,203 comparisons = 1.170; level 12; heap sorts 0
  extremes          108,572 comparisons = 0.380; level  5; heap sorts 0
== McIlroy's adversary: values decided only when compared ==
  McIlroy's rule (freeze the candidate), n  1,000:     17,855 comparisons = 1.8 x n log2 n (deepest level 12)
  McIlroy's rule (freeze the candidate), n 10,000:    156,122 comparisons = 1.2 x n log2 n (deepest level 12)
  McIlroy's rule (freeze the candidate), n 20,000:    323,879 comparisons = 1.1 x n log2 n (deepest level 14)
  freeze the most compared gas value, n  1,000:       95,595 comparisons = 9.6 x n log2 n (deepest level 64, heap sorts 1); the killer input replays 95,595 comparisons; sorted true
  freeze the most compared gas value, n 10,000:    1,207,940 comparisons = 9.1 x n log2 n (deepest level 64, heap sorts 1); the killer input replays 1,207,940 comparisons; sorted true
  freeze the most compared gas value, n 20,000:    2,478,567 comparisons = 8.7 x n log2 n (deepest level 64, heap sorts 1); the killer input replays 2,478,567 comparisons; sorted true
  the same killer through Arrays.sort: see QuickTimed
  all checks: pass
== planted bugs (each must break a check) ==
  NO_HEAPSORT_FALLBACK         3,000 arrays: wrong 0, crashed 0, over budget 0 {}, heap sort alone wrong 0; adversary: n 1,000 16.0 x, n 10,000 117.9 x (over 40), n 20,000 219.0 x (over 40)
  SAMPLES_AT_ENDS              3,000 arrays: wrong 0, crashed 0, over budget 513 {ascending=166, descending=189, nearly sorted=158}, heap sort alone wrong 0; adversary: n 1,000 11.4 x, n 10,000 11.0 x, n 20,000 10.5 x
  EQUAL_SAMPLES_USE_TWO_PIVOTS 3,000 arrays: wrong 0, crashed 0, over budget 651 {4 values=194, all equal=198, extremes=170, sawtooth=89}, heap sort alone wrong 0; adversary: n 1,000 9.6 x, n 10,000 9.1 x, n 20,000 8.7 x
  INSERTION_STOPS_EARLY        3,000 arrays: wrong 1543, crashed 0, over budget 0 {}, heap sort alone wrong 0; adversary: n 1,000 9.6 x (unsorted), n 10,000 9.1 x (unsorted), n 20,000 8.7 x (unsorted)
  PIVOT2_NOT_RESTORED          3,000 arrays: wrong 1362, crashed 0, over budget 0 {}, heap sort alone wrong 0; adversary: n 1,000 9.5 x (unsorted), n 10,000 9.3 x (unsorted), n 20,000 8.9 x (unsorted)
  RIGHT_PART_OFF_BY_ONE        3,000 arrays: wrong 1058, crashed 0, over budget 0 {}, heap sort alone wrong 0; adversary: n 1,000 9.2 x (unsorted), n 10,000 9.1 x (unsorted), n 20,000 8.7 x (unsorted)
  HEAP_SIFT_PAST_END           3,000 arrays: wrong 0, crashed 0, over budget 0 {}, heap sort alone wrong 319; adversary: n 1,000 ArrayIndexOutOfBoundsException, n 10,000 ArrayIndexOutOfBoundsException, n 20,000 ArrayIndexOutOfBoundsException
  SUBTRACTION_COMPARE          3,000 arrays: wrong 561, crashed 0, over budget 0 {}, heap sort alone wrong 119; adversary: n 1,000 9.6 x, n 10,000 9.1 x, n 20,000 8.7 x
  8/8 planted bugs caught
```

**What the output shows:**
- **The first trace:** five samples from positions 24–35 of 60 gave pivots 11 and 92; one backward pass left 7 values below 11, 48 between, 3 above 92, with the pivots already in their final positions 7 and 56. Only the middle and right parts are sorted recursively; the left one by the loop.
- **The second trace:** values from 0..3 make the samples repeat, so the sort takes the single pivot 1: after one pass, the 18 ones in positions 12–29 are finished.
- **10,000 arrays:** 0 wrong, 0 over the budget; the worst ratio was 3.136 comparisons per n log2 n. Per shape at n = 20,000: random input costs 1.77 n log2 n comparisons; all-equal input 0.14 (one pass of two comparisons per element: 40,006 = 2 × 20,000 + 6); ascending and descending about 0.6 even without the run detection the JDK adds; organ pipe is the costliest at 2.2.
- **The adversary:** McIlroy's rule leaves the sort at 1.1 n log2 n; the "most compared" rule forces 64 levels and one heap sort, 8.7–9.6 n log2 n. The killer inputs replay exactly the same counts through a plain comparator.
- **Planted bugs:**
  - **Wrong output:** `INSERTION_STOPS_EARLY` (`--i > low` instead of `>= low`: an element can never move to the first slot), `PIVOT2_NOT_RESTORED` (the element that was moved into pivot2's sample slot is overwritten), `RIGHT_PART_OFF_BY_ONE` (one element after pivot2 is never sorted), `SUBTRACTION_COMPARE` (`x - y < 0` overflows: `MAX_VALUE - (-1)` is negative, so it's "less").
  - **Correct output, too much work:** `SAMPLES_AT_ENDS` (samples next to the ends: on sorted input the pivots are the 2nd smallest and 2nd largest, and the middle part is everything; caught on ascending, descending and nearly sorted arrays), `EQUAL_SAMPLES_USE_TWO_PIVOTS` (with `<=` in the "all different" test, repeated values go through the two-pivot path, and an all-equal array is never finished by one pass; caught on 4 values, all equal, extremes and sawtooth).
  - **Only the special tests see them:** `HEAP_SIFT_PAST_END` reads one element past the part in heap sort; random inputs never reach heap sort, so only "heap sort alone" and the adversary catch it. `NO_HEAPSORT_FALLBACK` passes all 3,000 arrays and the adversary at n = 1,000 (16 ×), and fails at 10,000 (118 ×) and 20,000 (219 ×): the cost grows like n².

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent check of QuickLab from its dump (java QuickLab dump [BUG]): Python sorts every dumped input with its own sorted()
# (TimSort), and runs its own port of JDK 21's int[] dual-pivot quicksort, written from the OpenJDK source (not from QuickLab),
# counting comparisons; it checks QuickLab's output, its comparison count, the budget, and the adversary's killer inputs.
import sys, math, subprocess, platform
sys.setrecursionlimit(100000)

class Sort:
    def __init__(s): s.c = 0
    def lt(s, x, y): s.c += 1; return x < y
    def run(s, a): s.sort(a, 0, 0, len(a)); return a
    def ins(s, a, lo, hi):
        for k in range(lo + 1, hi):
            v = a[k]; i = k
            if s.lt(v, a[i - 1]):
                i -= 1
                while i >= lo and s.lt(v, a[i]): a[i + 1] = a[i]; i -= 1
                a[i + 1] = v
    def heap(s, a, lo, hi):
        def down(p, v, hi):
            while True:
                k = 2 * p - lo + 2
                if k > hi: break
                if k == hi or s.lt(a[k], a[k - 1]): k -= 1
                if not s.lt(v, a[k]): break
                a[p] = a[k]; p = k
            a[p] = v
        k = (lo + hi) // 2
        while k > lo: k -= 1; down(k, a[k], hi)
        while True:
            hi -= 1
            if hi <= lo: break
            m = a[lo]; down(lo, a[hi], hi); a[hi] = m
    def sort(s, a, bits, lo, hi):
        lt = s.lt
        while True:
            end, size = hi - 1, hi - lo
            if size < 44: s.ins(a, lo, hi); return
            bits += 6
            if bits > 384: s.heap(a, lo, hi); return
            step = (size >> 3) * 3 + 3
            e1, e5 = lo + step, end - step; e3 = (e1 + e5) // 2; e2 = (e1 + e3) // 2; e4 = (e3 + e5) // 2
            a3 = a[e3]
            for i, j in ((e5, e2), (e4, e1), (e5, e4), (e2, e1), (e4, e2)):
                if lt(a[i], a[j]): a[i], a[j] = a[j], a[i]
            if lt(a3, a[e2]):
                if lt(a3, a[e1]): a[e3], a[e2], a[e1] = a[e2], a[e1], a3
                else: a[e3], a[e2] = a[e2], a3
            elif lt(a[e4], a3):
                if lt(a[e5], a3): a[e3], a[e4], a[e5] = a[e4], a[e5], a3
                else: a[e3], a[e4] = a[e4], a3
            lower, upper = lo, end
            if lt(a[e1], a[e2]) and lt(a[e2], a[e3]) and lt(a[e3], a[e4]) and lt(a[e4], a[e5]):
                p1, p2 = a[e1], a[e5]; a[e1] = a[lower]; a[e5] = a[upper]
                lower += 1
                while lt(a[lower], p1): lower += 1
                upper -= 1
                while lt(p2, a[upper]): upper -= 1
                lower -= 1; upper += 1; k = upper
                while True:
                    k -= 1
                    if k <= lower: break
                    ak = a[k]
                    if lt(ak, p1):
                        while lower < k:
                            lower += 1
                            if not lt(a[lower], p1):
                                if lt(p2, a[lower]): upper -= 1; a[k] = a[upper]; a[upper] = a[lower]
                                else: a[k] = a[lower]
                                a[lower] = ak; break
                    elif lt(p2, ak): upper -= 1; a[k] = a[upper]; a[upper] = ak
                a[lo] = a[lower]; a[lower] = p1; a[end] = a[upper]; a[upper] = p2
                s.sort(a, bits, lower + 1, upper); s.sort(a, bits, upper + 1, hi)
            else:
                p = a[e3]; a[e3] = a[lower]; upper += 1; k = upper
                while True:
                    k -= 1
                    if k <= lower: break
                    ak = a[k]; less = lt(ak, p)
                    if less or lt(p, ak):
                        a[k] = p
                        if less:
                            lower += 1
                            while lt(a[lower], p): lower += 1
                            if lt(p, a[lower]): upper -= 1; a[upper] = a[lower]
                            a[lower] = ak
                        else: upper -= 1; a[upper] = ak
                a[lo] = a[lower]; a[lower] = p
                s.sort(a, bits, upper, hi)
            hi = lower

def check(bug, d):
    out = subprocess.run(['java', '-cp', d, 'QuickLab', 'dump'] + ([bug] if bug else []), capture_output=True, text=True).stdout.split('\n')
    cases = wrong = cmpdiff = over = kbad = 0; i = 0
    while i < len(out):
        l = out[i]
        if l.startswith('C '):
            n, c = map(int, l.split()[1:]); a = list(map(int, out[i + 1].split()[1:])); o = list(map(int, out[i + 2].split()[1:])); i += 3; cases += 1
            if o != sorted(a): wrong += 1
            s = Sort(); s.run(a[:])
            if s.c != c: cmpdiff += 1
            if n >= 2 and c > math.ceil(4 * n * math.log2(n) + 2 * n): over += 1
        elif l.startswith('A '):
            n, c, rep = map(int, l.split()[1:]); k = list(map(int, out[i + 1].split()[1:])); i += 2
            s = Sort(); r = s.run(k[:])
            if sorted(k) != list(range(n)) or r != list(range(n)) or s.c != c or rep != c or c > 40 * n * math.log2(n): kbad += 1
        else: i += 1
    kbad += 3 - sum(1 for l in out if l.startswith('A '))   # a killer missing from the dump (the dump crashed) counts as failing
    return f'{cases} arrays: output wrong {wrong}, comparison count differs {cmpdiff}, over budget {over}; adversary killers failing {kbad} of 3'

d = sys.argv[1]
print('Python', platform.python_version())
for b in ['', 'NO_HEAPSORT_FALLBACK', 'SAMPLES_AT_ENDS', 'EQUAL_SAMPLES_USE_TWO_PIVOTS', 'INSERTION_STOPS_EARLY', 'PIVOT2_NOT_RESTORED', 'RIGHT_PART_OFF_BY_ONE', 'HEAP_SIFT_PAST_END', 'SUBTRACTION_COMPARE']:
    print(f'{b or "correct":30s} {check(b, d)}', flush=True)
```

Output:

```text
Python 3.13.5
correct                        527 arrays: output wrong 0, comparison count differs 0, over budget 0; adversary killers failing 0 of 3
NO_HEAPSORT_FALLBACK           527 arrays: output wrong 0, comparison count differs 0, over budget 0; adversary killers failing 3 of 3
SAMPLES_AT_ENDS                527 arrays: output wrong 0, comparison count differs 379, over budget 82; adversary killers failing 3 of 3
EQUAL_SAMPLES_USE_TWO_PIVOTS   527 arrays: output wrong 0, comparison count differs 238, over budget 107; adversary killers failing 0 of 3
INSERTION_STOPS_EARLY          527 arrays: output wrong 276, comparison count differs 294, over budget 0; adversary killers failing 3 of 3
PIVOT2_NOT_RESTORED            527 arrays: output wrong 233, comparison count differs 223, over budget 0; adversary killers failing 3 of 3
RIGHT_PART_OFF_BY_ONE          527 arrays: output wrong 190, comparison count differs 284, over budget 0; adversary killers failing 3 of 3
HEAP_SIFT_PAST_END             527 arrays: output wrong 0, comparison count differs 0, over budget 0; adversary killers failing 3 of 3
SUBTRACTION_COMPARE            527 arrays: output wrong 102, comparison count differs 103, over budget 0; adversary killers failing 0 of 3
```

- My Java port and the Python port, written separately from the same OpenJDK file, agree on the exact comparison count of every dumped array and every killer: the two readings of the JDK code agree.
- The three bugs with correct output show up in Python as comparison counts that differ from the JDK's code and, for `SAMPLES_AT_ENDS` and `EQUAL_SAMPLES_USE_TWO_PIVOTS`, as arrays over the budget. `NO_HEAPSORT_FALLBACK` fails all three killers in Python: at n = 1,000 its count is still under the 40 × limit (the lab passes it there), but it isn't the count the JDK's code makes on that input. `HEAP_SIFT_PAST_END` crashes the dump while building the first killer, so Python finds no killers at all.

## 4. Timed: what sorting costs by input shape
> **In one line:** 1,000,000 random ints take about 62.3–67.0 ms; sorted or all-equal input under 1.5 ms; `parallelSort` 13.9–16.5 ms on 8 CPUs; the same values in an `Integer[]` 230–245 ms.
>
> **Picture:** the same sorting machine fed tidy, messy and devious piles.

```java
import java.util.*;

// QuickTimed: what Arrays.sort(int[]) costs on different inputs, including the killer input QuickLab's adversary builds
// against its port (uses QuickLab's classes). Times change on every run.
public class QuickTimed {
    static long sink;
    static double best(int[] src, int reps, java.util.function.Consumer<int[]> sorter) {
        double b = Double.MAX_VALUE;
        for (int r = 0; r < reps + 2; r++) {
            int[] a = src.clone(); long t = System.nanoTime(); sorter.accept(a); double ms = (System.nanoTime() - t) / 1e6;
            if (r >= 2) b = Math.min(b, ms);                     // 2 warm-ups
            for (int i = 1; i < a.length; i++) if (a[i - 1] > a[i]) throw new AssertionError("not sorted");
            sink += a[a.length / 2];
        }
        return b;
    }
    static int descents(int[] a) { int d = 0; for (int i = 1; i < a.length; i++) if (a[i - 1] > a[i]) d++; return d; }
    static int longestDesc(int[] a) { int best = 1, cur = 1; for (int i = 1; i < a.length; i++) { cur = a[i - 1] > a[i] ? cur + 1 : 1; best = Math.max(best, cur); } return best; }
    public static void main(String[] args) {
        int n = 1_000_000;
        System.out.println("== 1. Arrays.sort(int[]) on 1,000,000 values by shape (best of 5 after 2 warm-ups) ==");
        for (int sh = 0; sh < QuickLab.SHAPES.length; sh++) {
            int[] a = QuickLab.make(new Random(100 + sh), sh, n);
            System.out.printf("  %-14s %7.2f ms%n", QuickLab.SHAPES[sh], best(a, 5, Arrays::sort));
        }
        System.out.println("== 2. the adversary's killer for QuickLab's port, n = 1,000,000 ==");
        long t0 = System.nanoTime(); QuickLab.AdvResult k = QuickLab.adversary(n, true);
        System.out.printf("  built in %.0f ms: the port makes %,d comparisons on it (%.1f x n log2 n), deepest level %d, heap sorts %d%n",
            (System.nanoTime() - t0) / 1e6, k.cmps, k.cmps / (n * Math.log(n) / Math.log(2)), k.maxLevel, k.heapSorts);
        int[] rnd = new int[n]; for (int i = 0; i < n; i++) rnd[i] = i;
        Random r = new Random(5); for (int i = n - 1; i > 0; i--) { int j = r.nextInt(i + 1); int t = rnd[i]; rnd[i] = rnd[j]; rnd[j] = t; }
        QuickLab.Sorter sr = new QuickLab.Sorter(QuickLab.plain()); sr.sort(rnd.clone());
        System.out.printf("  a random permutation of the same values: the port makes %,d comparisons (%.1f x n log2 n)%n", sr.cmps, sr.cmps / (n * Math.log(n) / Math.log(2)));
        System.out.printf("  descents (a[i-1] > a[i]): killer %,d, random permutation %,d; longest strictly descending stretch: killer %,d, random %,d%n",
            descents(k.killer), descents(rnd), longestDesc(k.killer), longestDesc(rnd));
        System.out.printf("  Arrays.sort on the killer: %.2f ms; on the random permutation: %.2f ms%n", best(k.killer, 5, Arrays::sort), best(rnd, 5, Arrays::sort));
        System.out.printf("  the port (counting comparator) on the killer: %.1f ms; on the random permutation: %.1f ms%n",
            best(k.killer, 3, a -> new QuickLab.Sorter(QuickLab.plain()).sort(a)), best(rnd, 3, a -> new QuickLab.Sorter(QuickLab.plain()).sort(a)));
        System.out.println("== 3. other ways to sort the same 1,000,000 random ints ==");
        int[] a = QuickLab.make(new Random(100), 0, n);
        System.out.printf("  Arrays.sort(int[]):           %7.2f ms%n", best(a, 5, Arrays::sort));
        System.out.printf("  Arrays.parallelSort(int[]):   %7.2f ms (%d CPUs)%n", best(a, 5, Arrays::parallelSort), Runtime.getRuntime().availableProcessors());
        double boxed = Double.MAX_VALUE;
        for (int rep = 0; rep < 7; rep++) {
            Integer[] b = new Integer[n]; for (int i = 0; i < n; i++) b[i] = a[i];   // boxing is not timed
            long t = System.nanoTime(); Arrays.sort(b); double ms = (System.nanoTime() - t) / 1e6; if (rep >= 2) boxed = Math.min(boxed, ms); sink += b[n / 2];
        }
        System.out.printf("  Integer[] with Arrays.sort:   %7.2f ms (boxed values, TimSort)%n", boxed);
        System.out.printf("  the port (counting comparator): %5.2f ms%n", best(a, 3, x -> new QuickLab.Sorter(QuickLab.plain()).sort(x)));
        System.out.println("(sink " + (sink != 42) + ")");
    }
}
```

Real output (JDK 21):

```text
== 1. Arrays.sort(int[]) on 1,000,000 values by shape (best of 5 after 2 warm-ups) ==
  random           66.81 ms
  range 0..n       67.15 ms
  4 values          8.18 ms
  all equal         0.79 ms
  ascending         0.82 ms
  descending        0.92 ms
  organ pipe        3.18 ms
  sawtooth         10.83 ms
  nearly sorted    24.08 ms
  extremes          9.99 ms
== 2. the adversary's killer for QuickLab's port, n = 1,000,000 ==
  built in 1316 ms: the port makes 136,372,182 comparisons on it (6.8 x n log2 n), deepest level 64, heap sorts 1
  a random permutation of the same values: the port makes 35,334,983 comparisons (1.8 x n log2 n)
  descents (a[i-1] > a[i]): killer 718,650, random permutation 500,223; longest strictly descending stretch: killer 109,361, random 8
  Arrays.sort on the killer: 39.57 ms; on the random permutation: 67.46 ms
  the port (counting comparator) on the killer: 280.8 ms; on the random permutation: 118.7 ms
== 3. other ways to sort the same 1,000,000 random ints ==
  Arrays.sort(int[]):             67.11 ms
  Arrays.parallelSort(int[]):     15.24 ms (8 CPUs)
  Integer[] with Arrays.sort:    230.00 ms (boxed values, TimSort)
  the port (counting comparator): 118.30 ms
(sink true)
```

- **Shapes:** random 62.3–67.0 ms, range 0..n 62.4–67.2 ms; 4 values 7.7–8.4 ms and all equal 0.53–0.79 ms (the single-pivot path finishes equal blocks in one pass); ascending 0.73–0.82 ms and descending 0.92–1.39 ms (run detection: the whole array is one run, reversed if needed); organ pipe 3.18–8.20 ms (two runs); sawtooth 10.1–10.9 ms; nearly sorted 23.2–26.0 ms; extremes (7 distinct values) 10.0–12.1 ms.
- **The killer for my port does not kill the JDK:** `Arrays.sort` took 38.5–44.1 ms on it against 64.2–72.4 ms on a random permutation of the same values, while my port needed 136,372,182 comparisons on it against 35,334,983 (196–284 ms against 89.5–118.7 ms). The killer isn't more sorted overall (718,650 descents against 500,223), but it contains a strictly descending stretch of 109,361 elements (8 at most in the random one). My guess is that the JDK's run detection (`tryMergeRuns` on big parts), which my port leaves out, sees such stretches and handles them cheaply, so the adversary's script no longer fits. I didn't trace the JDK to confirm this. The point stands: a killer is built against one exact piece of code.
- **Boxing costs more than the algorithm:** `Integer[]` with TimSort 230–245 ms against 64.9–75.0 ms for `int[]`: every comparison follows two pointers to objects scattered on the heap.
- **`parallelSort`:** 13.9–16.5 ms on 8 CPUs, about 4–5 times faster for a million elements; below 4,096 elements (`MIN_PARALLEL_SORT_SIZE`) it sorts sequentially anyway.
- **My port:** 94.9–119.7 ms through a counting comparator, 1.3–1.8 times the JDK's 64.9–75.0 ms. I'd put most of the gap down to the comparator calls and the counting (the JDK also has its tuned insertion sorts), but I didn't measure the parts separately.

## 5. Patterns in production practice
- **Sort primitives when you can:** keys in an `int[]`/`long[]` sort several times faster than boxed objects; sort an index array or pack key and index into a `long` (key in the high 32 bits) when you need to carry a payload.
- **`Arrays.sort(int[])` is not stable** and doesn't need to be; for objects, `List.sort` and `Arrays.sort(Object[])` use TimSort, which is stable (Day 100).
- **No public sort in Java is quadratic:** primitive sorts fall back to heap sort; TimSort is O(n log n) on every input. Hostile input (for example, values chosen by users) can't turn `Arrays.sort` into a denial of service, but hand-written quicksorts can.
- **Comparators:** `Integer.compare(a, b)` or `Comparator.comparingInt`, never `a - b` (overflow; the planted bug shows it).
- **`parallelSort`** pays off for large arrays on idle CPUs; in a busy server, the common ForkJoinPool is shared with everything else (Day 88), so measure under load.
- **Already sorted input is nearly free** (run detection): don't add a "check if sorted first" step yourself.
- **Top-k doesn't need a full sort:** a heap of size k (O(n log k)) or quickselect; sorting a million values to take 10 is wasted work.

## 6. Java built-ins used today, explained
| Built-in | What it does | Note |
|---|---|---|
| `Arrays.sort(int[])` | `DualPivotQuicksort.sort(a, 0, 0, a.length)`: the steps in section 1 | Not stable; O(n log n) worst case through the heap-sort fallback |
| `Arrays.sort(int[], from, to)` | The same on a range | Checks the range, throws `ArrayIndexOutOfBoundsException` |
| `Arrays.parallelSort(int[])` | Splits into parts sorted in parallel on the common pool, then merges | Sequential below 4,096 elements |
| `Arrays.sort(Object[])`, `List.sort` | TimSort (stable, adaptive) | Day 100 |
| `Integer.compare(x, y)` | `x < y ? -1 : x == y ? 0 : 1` | Never overflows, unlike `x - y` |
| `(low + high) >>> 1` | The midpoint without overflow | `(low + high) / 2` overflows past 2^30 elements |
| `Random(seed)` | The same sequence for the same seed | How the lab gets identical output on every run |

## 7. Common mistakes
1. **`(a, b) -> a - b` as a comparator:** overflows for values far apart; the sort silently produces a wrong order.
2. **Writing your own quicksort with the first or last element as the pivot:** sorted input becomes O(n²) and can overflow the stack.
3. **No depth limit** in a hand-written quicksort: an adversary (or bad luck) makes it quadratic.
4. **Off-by-one bounds** in partitioning (`<=` vs `<`, `upper + 1` vs `upper`): the commonest bug in interview code.
5. **Two-way partitioning on many duplicates:** without a 3-way split, arrays of a few distinct values cost far more.
6. **Boxing without need:** `List<Integer>` sorted where an `int[]` would do: 3–4 times slower and much more memory.
7. **Expecting stability from `Arrays.sort(int[])`** when sorting parallel arrays by one key: sort indices or objects instead.
8. **Assuming `parallelSort` is always faster:** small arrays or a busy pool erase the gain.
9. **Testing a sort only on random data:** sorted, reversed, all-equal, few-distinct and extreme values are where bugs and slowdowns live; heap-sort fallbacks are reached by none of them.

## 8. Every-corner checklist
- [ ] Empty array, one element, two elements.
- [ ] All equal; a few distinct values; `Integer.MIN_VALUE` and `MAX_VALUE` together.
- [ ] Ascending, descending, organ pipe, sawtooth, nearly sorted.
- [ ] Sizes around the thresholds: 43, 44, 45 (insertion sort), 4,096 (runs, parallel).
- [ ] The heap-sort path tested on its own.
- [ ] An adversary or a known killer for your exact implementation.
- [ ] The comparator: no subtraction; consistent with equals if you need it.
- [ ] Comparison counts, not only wall time, when comparing algorithms.

## 9. Interview questions with answers
1. **What sort does `Arrays.sort(int[])` use?** A dual-pivot quicksort (since Java 7; rewritten in JDK 14): insertion sort for small parts, run merging for nearly sorted input, two pivots from five samples, a 3-way single-pivot split when samples repeat, and heap sort after 64 levels.
2. **Is it stable?** No; for primitives stability can't be observed. Object sorts use stable TimSort.
3. **Can it be O(n²)?** No: the depth limit switches to heap sort, so the worst case is O(n log n). The lab's adversary pushes it to that limit; without the fallback the same adversary makes it quadratic.
4. **Why two pivots?** Three parts per pass means fewer passes over memory; in practice it's faster on modern CPUs than classic single-pivot quicksort, even though comparison counts are similar.
5. **How does it handle duplicates?** If the five samples aren't all different, it uses one pivot with a 3-way partition; all elements equal to the pivot are finished in that pass (an all-equal array costs one pass).
6. **Why is sorting `Integer[]` slower?** Pointer chasing to scattered objects and comparator calls; here about 3.5 times slower for the same values.
7. **What's wrong with `(a, b) -> a - b`?** Integer overflow: `Integer.MAX_VALUE - (-1)` wraps negative, so the order is wrong.
8. **When does `parallelSort` help?** Large arrays (it's sequential under 4,096 elements) on CPUs that aren't busy; here it was about 4–5 times faster for a million ints on 8 CPUs.
9. **How would you test a sort?** Against a reference on many shapes and sizes around thresholds, count comparisons against an n log n budget, test the fallback path directly, and run an adversary.

## 10. Scenario-based questions
1. **"Our hand-written quicksort is fast in tests but times out in production on some customer files."** The files are sorted or have long runs, and the pivot is the first element: quadratic. Use `Arrays.sort`, or pick pivots from samples and add a depth limit.
2. **"After switching to a custom comparator, sort results are occasionally out of order."** It subtracts. Use `Integer.compare` or `Comparator.comparingInt`.
3. **"Sorting a `List<Integer>` of 10 million ids takes 3 seconds."** Boxing. Collect into an `int[]` (`stream().mapToInt(...)`), sort, and keep primitives through the pipeline.
4. **"We sort two arrays (prices and ids) by price; ids end up mismatched."** Sorting one primitive array loses the link. Sort an index array by price, or pack (price, index) into a `long[]`.
5. **"Could an attacker slow down our service by sending crafted numbers to be sorted?"** Not through `Arrays.sort` (heap-sort fallback) or TimSort; check any hand-written sort or third-party quicksort.
6. **"`parallelSort` made our batch job slower."** The job already runs many threads, or uses the common pool for other work, or arrays are small. Measure; use plain `sort` or a dedicated pool.

## 11. Practice tasks and quick revision
**Practice:** [day-107-practice-problems.md](day-107-practice-problems.md) has 12 problems: insertion sort with a comparison count, the five sample positions, the sorting network, 3-way partitioning, dual-pivot partitioning, the depth-limited quicksort, heap sort's sift-down, a safe comparator, sorting by key with an index array, packing key and index into a `long`, quickselect for top-k, and spotting the killer for a first-element pivot. Each is checked against an independent Python model.

**Tasks:**
1. Add the JDK's mixed insertion sort (pin plus pair insertion) to the port and count comparisons before and after on the 10 shapes.
2. Add a simple run detection for the whole array (find ascending or descending runs; give up after too many) and see whether the killer still kills the port.
3. Port the `long[]` or `double[]` path: how does the JDK put `-0.0`, `0.0` and `NaN` in order?
4. Write McIlroy's adversary for a classic single-pivot quicksort (median of three) and watch its comparison count grow like n².
5. Measure `Arrays.sort` against `parallelSort` from 1,000 to 10,000,000 elements and find the crossover on your machine.

**Quick revision:**
- < 44: insertion sort. Nearly sorted: merge runs. Depth > 64 levels: heap sort.
- Five samples in the middle quarter; sorted by a network; all different → pivots = smallest and largest sample, three parts; else → median sample, 3-way split, equal block done.
- Recurse on middle and right; loop on left.
- Not stable (doesn't matter for primitives); O(n log n) worst case.
- `int[]` beats `Integer[]` by about 3.5 times; `parallelSort` about 4–5 times on 8 CPUs for 1 M.
- Comparators: `Integer.compare`, never `a - b`.
