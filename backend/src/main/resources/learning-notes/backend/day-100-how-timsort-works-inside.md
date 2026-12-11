# Backend Day 100: How TimSort Works Inside (`List.sort`, `Collections.sort` and `Arrays.sort(Object[])` all run **TimSort**: find the **runs** already in order, extend short ones to a computed **minRun** with binary insertion sort, keep them on a **stack** whose lengths must shrink like Fibonacci numbers, and **merge** neighbours with a merge that switches to **galloping** when one side keeps winning; rebuilt here from the JDK's bytecode and checked against `java.util.TimSort` comparison by comparison; and, timed, sorting 1,000,000 objects that are sorted except for 10 swaps in 4.2–5.8 ms against 257.5–287.0 ms when they're random)

**Goal:**
- Know TimSort's steps and constants: `MIN_MERGE` 32 (below it, one binary insertion sort), `minRunLength(n)` (16 to 32, chosen so n / minRun is a power of two or just under), runs found by `countRunAndMakeAscending` (strictly descending runs are reversed), the run stack and its invariant, `mergeAt`'s two preliminary gallops, `mergeLo` and `mergeHi`, and `minGallop` (starts at 7, adapts).
- Know where "Comparison method violates its general contract!" comes from (a merge that runs out of one side in a way a consistent comparator can't produce) and why it appears only sometimes.
- Know the 2015 bug: the original rule checked only the top three runs, so the invariant could break deeper in the stack; the JDK now checks four.
- Ready for: "What sort does Java use for objects?", "Why is TimSort fast on nearly sorted data?", "Why is it stable?", "What does 'Comparison method violates its general contract' mean?", "What is galloping?", "Why are `int[]` sorts faster than `Integer[]` sorts?".

**Run:** `javac TimLab.java && java TimLab` on JDK 21 (about 7 s: runs and merges, the stack invariant, comparison counts, 2,000 random inputs against the JDK and 12 planted bugs). The timed part uses the lab's classes: `javac TimLab.java TimTimed.java && java TimTimed` (about 25 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The JDK source isn't on the box (`lib/src.zip` is a broken link), so I read `java.util.TimSort` with `javap -p -constants` (the constants and fields) and `javap -c -p` (the bytecode, e.g. `mergeCollapse`'s four-run check and the stack sizes 5, 10, 24 and 49), and wrote `MiniTimSort` from what I know of the source; the checks below are what show it matches. What I say about the source's comments, Tim Peters' design and the 2015 paper is as I know it.
- `TimLab` printed the same output on 6 runs (md5 `94ca02a2`), and the pasted output is a 7th.
- **The checks, with the real JDK as the reference:**
  - **Comparison by comparison:** on 2,000 random inputs (seeds 100,000 to 101,999, spread by multiplying by a large odd constant; 0–2,999 elements of six shapes: random with duplicates, natural runs up and down with ties, sorted with a few swaps, two interleaved halves, blocks, and a mix), a recording comparator logs every `compare(x, y)` as a pair of element ids. `MiniTimSort` must make **exactly the same sequence of comparisons** as `Arrays.sort`, end in the same order (by identity) and throw the same exception.
  - **Lying comparators:** a fifth of the inputs use a comparator that answers at random with probability 0.001, 0.01 or 0.1, driven by a seeded `Random`, so both sorts receive the same lies as long as they ask the same questions.
  - **Independently of the JDK:** with an honest comparator, the result must be sorted by key and stable (equal keys keep their original order).
  - **The 2015 counterexample as real data:** runs of 120, 80, 25, 20, 30 and 18 elements, a sequence where the old stack rule merges in a different order.
  - **12 planted bugs** in `MiniTimSort` must each change at least one of these results.
- `TimTimed`'s numbers are ranges over 7 runs (6 before the build plus the one pasted), each the best of 5 after 3 warm-up rounds; every result is checked to be sorted.
- **What I changed after a run:**
  - My first planted bug list had `FORCE_NOCHOICE` (the final collapse always merging the top two runs). No input caught it, and on reflection none can: once the invariant holds, `runLen[n−1] < runLen[n+1]` is never true in `mergeForceCollapse`, so the choice it removes never happens. I replaced it with `NO_SAVE` (a merge doesn't save the `minGallop` it learned).
  - `OLD_COLLAPSE` (the pre-2015 rule) changed nothing on the 2,000 random inputs: too few runs. I added the counterexample as real data; with only 120/80/25/20/30 the old rule still ends with the same merges (the final collapse repairs it), so I searched for a sixth run that makes the merge order differ (18) and used that. The md5 runs were after both changes.
- It builds on backend Day 74 (sorting and comparators: the APIs, stability, contract errors), Day 77 (`ArrayList`'s backing array, which `ArrayList.sort` passes to `Arrays.sort`) and LLD Day 94 (diffs; merging sorted sequences).

---

## 1. Simple explanation
> **In one line:** real data is often partly sorted already; TimSort finds the sorted pieces and merges them, so it does little work on data that is nearly in order and is still a good merge sort on random data.
>
> **Picture:** sorting a stack of exam papers by student number. You don't start from scratch: you notice the first 40 papers are already in order, the next 10 are in reverse order (flip them), and a few loose ones you slot into place by hand. Then you merge the neat piles two at a time, always merging piles of similar size. When merging, if one pile keeps winning, you stop comparing paper by paper and grab a whole handful at once.

- **Runs:** stretches already in order (non-descending, or strictly descending and then reversed).
- **minRun:** short runs are extended to at least minRun (16–32) with binary insertion sort, which is fast for small pieces.
- **Balanced merges:** a stack of runs whose lengths shrink fast enough that merges stay balanced (like merge sort) and the stack stays short.
- **Galloping:** when one run wins 7 times in a row, search for where the other run's next element goes (exponential search), and copy a whole block.

## 2. Key definitions
> **In one line:** run, minRun, binary insertion sort, run stack, invariant, gallop, minGallop, stability, the contract.
>
> **Picture:** the piles, the stack of piles and the handfuls.

- **Run:** a maximal stretch starting at the current position that is non-descending (`a[i] >= a[i−1]`), or strictly descending (`a[i] < a[i−1]`), which is reversed in place. Strict, because reversing equal elements would break stability.
- **`MIN_MERGE` = 32:** arrays shorter than this are sorted with one binary insertion sort, no merging.
- **minRun:** `minRunLength(n)` takes the top 5 bits of n and adds 1 if any lower bit is set: 64 → 16, 65 → 17, 100 → 25, 1,000 → 32, 1,000,000 → 31. So n / minRun is a power of two or slightly less, and the final merges are balanced.
- **Binary insertion sort (`binarySort`):** insert each element into the sorted prefix, finding the place by binary search (ties go to the right, so it's stable) and shifting with `System.arraycopy`. O(n log n) comparisons, O(n²) moves, but fast for n ≤ 32.
- **Run stack:** `runBase[]` and `runLen[]`, sizes 5, 10, 24 or 49 depending on n (from the bytecode).
- **The invariant:** for every three consecutive runs X, Y, Z on the stack (Z nearest the top): `X > Y + Z` and `Y > Z`. So lengths grow at least like Fibonacci numbers down the stack, which bounds the stack at about log base φ of n.
- **`mergeCollapse`:** after each push, merge until the invariant holds; when merging, merge the middle run with the smaller of its neighbours.
- **Gallop (exponential search):** probe positions hint+1, hint+3, hint+7, … until passing the key, then binary search the last gap. Finds a position k in O(log k) comparisons.
- **`gallopLeft` / `gallopRight`:** leftmost / rightmost position where the key could go; using the right one on each side keeps the merge stable.
- **`minGallop`:** how many wins in a row switch a merge into galloping mode; starts at `MIN_GALLOP` = 7, drops by 1 for each successful gallop round and rises by 2 when galloping stops paying.
- **Stable:** equal elements keep their input order. TimSort is stable; the dual-pivot quicksort for primitives isn't (and doesn't need to be).
- **The comparator contract:** `sgn(compare(x, y)) == −sgn(compare(y, x))`, transitivity, and consistency. TimSort trusts it; when a merge ends in a state that a consistent comparator can't produce, it throws `IllegalArgumentException("Comparison method violates its general contract!")`.

## 3. The program: TimSort rebuilt and compared with the JDK
> **In one line:** `MiniTimSort` makes exactly the JDK's comparisons on 2,000 inputs, honest or lying, and every planted bug breaks that.
>
> **Picture:** two clerks sorting the same papers side by side while an auditor writes down every pair they compare.

```java
import java.util.*;

public class TimLab {                                                           // Backend Day 100: TimSort rebuilt from the JDK's bytecode and checked against java.util.TimSort comparison by comparison
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- MiniTimSort: the same algorithm as java.util.TimSort (JDK 21), with hooks for tracing and planted bugs ----------
    static final class Mini<T> {
        static final int MIN_MERGE = 32, MIN_GALLOP = 7;
        static boolean gallop = true;                                            // false: never enter galloping mode inside a merge (for the comparison table)
        static List<String> trace = null;                                       // when set, records runs and merges
        final T[] a; final Comparator<? super T> c; int minGallop = MIN_GALLOP; T[] tmp; int stackSize = 0; final int[] runBase, runLen;
        @SuppressWarnings("unchecked") Mini(T[] a, Comparator<? super T> c) {
            this.a = a; this.c = c; int len = a.length;
            tmp = (T[]) new Object[len < 2 * 256 ? len >>> 1 : 256];
            int stackLen = len < 120 ? 5 : len < 1542 ? 10 : len < 119151 ? 24 : 49;
            runBase = new int[stackLen]; runLen = new int[stackLen];
        }
        static <T> void sort(T[] a, Comparator<? super T> c) {
            int lo = 0, hi = a.length, nRemaining = hi - lo;
            if (nRemaining < 2) return;
            if (nRemaining < MIN_MERGE) { int r = countRunAndMakeAscending(a, lo, hi, c); binarySort(a, lo, hi, lo + r, c); return; }   // small: one binary insertion sort
            Mini<T> ts = new Mini<>(a, c); int minRun = minRunLength(nRemaining);
            do {
                int runLen = countRunAndMakeAscending(a, lo, hi, c); int natural = runLen;
                if (runLen < minRun) { int force = nRemaining <= minRun ? nRemaining : minRun; binarySort(a, lo, lo + force, lo + runLen, c); runLen = force; }
                if (trace != null) trace.add("run at " + lo + ": natural " + natural + (runLen != natural ? ", extended to " + runLen : ""));
                ts.pushRun(lo, runLen); ts.mergeCollapse(); lo += runLen; nRemaining -= runLen;
            } while (nRemaining != 0);
            ts.mergeForceCollapse();
        }
        static <T> void binarySort(T[] a, int lo, int hi, int start, Comparator<? super T> c) {
            if (start == lo) start++;
            for (; start < hi; start++) {
                T pivot = a[start]; int left = lo, right = start;
                while (left < right) { int mid = (left + right) >>> 1; if (bug("BINARY_LE") ? c.compare(pivot, a[mid]) <= 0 : c.compare(pivot, a[mid]) < 0) right = mid; else left = mid + 1; }   // equal keys go after: stable
                System.arraycopy(a, left, a, left + 1, start - left); a[left] = pivot;
            }
        }
        static <T> int countRunAndMakeAscending(T[] a, int lo, int hi, Comparator<? super T> c) {
            int runHi = lo + 1; if (runHi == hi) return 1;
            if (c.compare(a[runHi++], a[lo]) < 0) {                              // strictly descending: reverse it (strict, so equal keys never swap)
                while (runHi < hi && (bug("DESC_NONSTRICT") ? c.compare(a[runHi], a[runHi - 1]) <= 0 : c.compare(a[runHi], a[runHi - 1]) < 0)) runHi++;
                reverseRange(a, lo, bug("REVERSE_OFF") ? runHi - 1 : runHi);
            } else while (runHi < hi && c.compare(a[runHi], a[runHi - 1]) >= 0) runHi++;
            return runHi - lo;
        }
        static void reverseRange(Object[] a, int lo, int hi) { hi--; while (lo < hi) { Object t = a[lo]; a[lo++] = a[hi]; a[hi--] = t; } }
        static int minRunLength(int n) { int r = 0; while (n >= MIN_MERGE) { if (!bug("MINRUN_NOR")) r |= (n & 1); n >>= 1; } return n + r; }
        void pushRun(int base, int len) { runBase[stackSize] = base; runLen[stackSize] = len; stackSize++; }
        void mergeCollapse() {
            while (stackSize > 1) {
                int n = stackSize - 2;
                if (bug("OLD_COLLAPSE")) {                                       // the pre-2015 rule: checks only the top three runs
                    if (n > 0 && runLen[n - 1] <= runLen[n] + runLen[n + 1]) { if (runLen[n - 1] < runLen[n + 1]) n--; }
                    else if (runLen[n] > runLen[n + 1]) break;
                } else if (n > 0 && runLen[n - 1] <= runLen[n] + runLen[n + 1] || n > 1 && runLen[n - 2] <= runLen[n] + runLen[n - 1]) {
                    if (runLen[n - 1] < runLen[n + 1]) n--;
                } else if (n < 0 || runLen[n] > runLen[n + 1]) break;            // the invariant holds
                mergeAt(n);
            }
        }
        void mergeForceCollapse() { while (stackSize > 1) { int n = stackSize - 2; if (n > 0 && runLen[n - 1] < runLen[n + 1]) n--; mergeAt(n); } }
        void mergeAt(int i) {
            int base1 = runBase[i], len1 = runLen[i], base2 = runBase[i + 1], len2 = runLen[i + 1];
            if (trace != null) trace.add("merge runs " + i + " and " + (i + 1) + ": " + len1 + " + " + len2);
            runLen[i] = len1 + len2;
            if (i == stackSize - 3) { runBase[i + 1] = runBase[i + 2]; runLen[i + 1] = runLen[i + 2]; }
            stackSize--;
            int k = bug("GALLOP_FIRST_LEFT") ? gallopLeft(a[base2], a, base1, len1, 0, c) : gallopRight(a[base2], a, base1, len1, 0, c);   // run 1's prefix already in place
            base1 += k; len1 -= k; if (len1 == 0) return;
            len2 = gallopLeft(a[base1 + len1 - 1], a, base2, len2, len2 - 1, c);  // run 2's suffix already in place
            if (len2 == 0) return;
            if (len1 <= len2 || bug("ALWAYS_LO")) mergeLo(base1, len1, base2, len2); else mergeHi(base1, len1, base2, len2);
        }
        static <T> int gallopLeft(T key, T[] a, int base, int len, int hint, Comparator<? super T> c) {   // leftmost position to insert key
            int lastOfs = 0, ofs = 1;
            if (c.compare(key, a[base + hint]) > 0) {
                int maxOfs = len - hint;
                while (ofs < maxOfs && c.compare(key, a[base + hint + ofs]) > 0) { lastOfs = ofs; ofs = (ofs << 1) + 1; if (ofs <= 0) ofs = maxOfs; }
                if (ofs > maxOfs) ofs = maxOfs; lastOfs += hint; ofs += hint;
            } else {
                int maxOfs = hint + 1;
                while (ofs < maxOfs && c.compare(key, a[base + hint - ofs]) <= 0) { lastOfs = ofs; ofs = (ofs << 1) + 1; if (ofs <= 0) ofs = maxOfs; }
                if (ofs > maxOfs) ofs = maxOfs; int t = lastOfs; lastOfs = hint - ofs; ofs = hint - t;
            }
            lastOfs++;
            while (lastOfs < ofs) { int m = lastOfs + ((ofs - lastOfs) >>> 1); if (c.compare(key, a[base + m]) > 0) lastOfs = m + 1; else ofs = m; }
            return ofs;
        }
        static <T> int gallopRight(T key, T[] a, int base, int len, int hint, Comparator<? super T> c) {  // rightmost position to insert key
            int ofs = 1, lastOfs = 0;
            if (c.compare(key, a[base + hint]) < 0) {
                int maxOfs = hint + 1;
                while (ofs < maxOfs && c.compare(key, a[base + hint - ofs]) < 0) { lastOfs = ofs; ofs = (ofs << 1) + 1; if (ofs <= 0) ofs = maxOfs; }
                if (ofs > maxOfs) ofs = maxOfs; int t = lastOfs; lastOfs = hint - ofs; ofs = hint - t;
            } else {
                int maxOfs = len - hint;
                while (ofs < maxOfs && c.compare(key, a[base + hint + ofs]) >= 0) { lastOfs = ofs; ofs = (ofs << 1) + 1; if (ofs <= 0) ofs = maxOfs; }
                if (ofs > maxOfs) ofs = maxOfs; lastOfs += hint; ofs += hint;
            }
            lastOfs++;
            while (lastOfs < ofs) { int m = lastOfs + ((ofs - lastOfs) >>> 1); if (c.compare(key, a[base + m]) < 0) ofs = m; else lastOfs = m + 1; }
            return ofs;
        }
        @SuppressWarnings("unchecked") T[] ensureCapacity(int need) {
            if (tmp.length < need) { int sz = -1 >>> Integer.numberOfLeadingZeros(need); sz++; if (sz < 0) sz = need; else sz = Math.min(sz, a.length >>> 1); tmp = (T[]) new Object[sz]; }
            return tmp;
        }
        void mergeLo(int base1, int len1, int base2, int len2) {                 // run 1 is shorter: copy it out, merge from the left
            T[] a = this.a, tmp = ensureCapacity(len1); int cursor1 = 0, cursor2 = base2, dest = base1;
            System.arraycopy(a, base1, tmp, cursor1, len1);
            a[dest++] = a[cursor2++];
            if (--len2 == 0) { System.arraycopy(tmp, cursor1, a, dest, len1); return; }
            if (len1 == 1) { System.arraycopy(a, cursor2, a, dest, len2); a[dest + len2] = tmp[cursor1]; return; }
            Comparator<? super T> c = this.c; int minGallop = this.minGallop;
            outer:
            while (true) {
                int count1 = 0, count2 = 0;
                do {                                                             // one at a time until one run wins minGallop times in a row
                    if (c.compare(a[cursor2], tmp[cursor1]) < 0) { a[dest++] = a[cursor2++]; count2++; count1 = 0; if (--len2 == 0) break outer; }
                    else { a[dest++] = tmp[cursor1++]; count1++; if (!bug("COUNT_NORESET")) count2 = 0; if (bug("LEN1_AS_0") ? --len1 == 0 : --len1 == 1) break outer; }
                } while ((count1 | count2) < (gallop ? minGallop : Integer.MAX_VALUE));
                do {                                                             // galloping: find how many to copy in one go
                    count1 = gallopRight(a[cursor2], tmp, cursor1, len1, 0, c);
                    if (count1 != 0) { System.arraycopy(tmp, cursor1, a, dest, count1); dest += count1; cursor1 += count1; len1 -= count1; if (len1 <= 1) break outer; }
                    a[dest++] = a[cursor2++]; if (--len2 == 0) break outer;
                    count2 = gallopLeft(tmp[cursor1], a, cursor2, len2, 0, c);
                    if (count2 != 0) { System.arraycopy(a, cursor2, a, dest, count2); dest += count2; cursor2 += count2; len2 -= count2; if (len2 == 0) break outer; }
                    a[dest++] = tmp[cursor1++]; if (--len1 == 1) break outer;
                    minGallop--;
                } while (count1 >= MIN_GALLOP | count2 >= MIN_GALLOP);
                if (minGallop < 0) minGallop = 0;
                if (!bug("NO_PLUS2")) minGallop += 2;                             // galloping stopped paying: make it harder to re-enter
            }
            if (!bug("NO_SAVE")) this.minGallop = minGallop < 1 ? 1 : minGallop;   // the next merge starts from what this one learned
            if (len1 == 1) { System.arraycopy(a, cursor2, a, dest, len2); a[dest + len2] = tmp[cursor1]; }
            else if (len1 == 0) throw new IllegalArgumentException("Comparison method violates its general contract!");
            else System.arraycopy(tmp, cursor1, a, dest, len1);
        }
        void mergeHi(int base1, int len1, int base2, int len2) {                 // run 2 is shorter: copy it out, merge from the right
            T[] a = this.a, tmp = ensureCapacity(len2); int tmpBase = 0;
            System.arraycopy(a, base2, tmp, tmpBase, len2);
            int cursor1 = base1 + len1 - 1, cursor2 = tmpBase + len2 - 1, dest = base2 + len2 - 1;
            a[dest--] = a[cursor1--];
            if (--len1 == 0) { System.arraycopy(tmp, tmpBase, a, dest - (len2 - 1), len2); return; }
            if (len2 == 1) { dest -= len1; cursor1 -= len1; System.arraycopy(a, cursor1 + 1, a, dest + 1, len1); a[dest] = tmp[cursor2]; return; }
            Comparator<? super T> c = this.c; int minGallop = this.minGallop;
            outer:
            while (true) {
                int count1 = 0, count2 = 0;
                do {
                    if (c.compare(tmp[cursor2], a[cursor1]) < 0) { a[dest--] = a[cursor1--]; count1++; count2 = 0; if (--len1 == 0) break outer; }
                    else { a[dest--] = tmp[cursor2--]; count2++; count1 = 0; if (--len2 == 1) break outer; }
                } while ((count1 | count2) < (gallop ? minGallop : Integer.MAX_VALUE));
                do {
                    count1 = len1 - gallopRight(tmp[cursor2], a, base1, len1, bug("GALLOP_HINT0") ? 0 : len1 - 1, c);
                    if (count1 != 0) { dest -= count1; cursor1 -= count1; len1 -= count1; System.arraycopy(a, cursor1 + 1, a, dest + 1, count1); if (len1 == 0) break outer; }
                    a[dest--] = tmp[cursor2--]; if (--len2 == 1) break outer;
                    count2 = len2 - gallopLeft(a[cursor1], tmp, tmpBase, len2, len2 - 1, c);
                    if (count2 != 0) { dest -= count2; cursor2 -= count2; len2 -= count2; System.arraycopy(tmp, cursor2 + 1, a, dest + 1, count2); if (len2 <= 1) break outer; }
                    a[dest--] = a[cursor1--]; if (--len1 == 0) break outer;
                    minGallop--;
                } while (count1 >= MIN_GALLOP | count2 >= MIN_GALLOP);
                if (minGallop < 0) minGallop = 0;
                if (!bug("NO_PLUS2")) minGallop += 2;
            }
            this.minGallop = minGallop < 1 ? 1 : minGallop;
            if (len2 == 1) { dest -= len1; cursor1 -= len1; System.arraycopy(a, cursor1 + 1, a, dest + 1, len1); a[dest] = tmp[cursor2]; }
            else if (len2 == 0) throw new IllegalArgumentException("Comparison method violates its general contract!");
            else System.arraycopy(tmp, tmpBase, a, dest - (len2 - 1), len2);
        }
    }

    // ---------- elements, recording comparators and inputs ----------
    record E(int key, int id) { }
    static final class Rec implements Comparator<E> {                           // logs every comparison as (id, id); optionally lies with probability p
        final List<Long> log = new ArrayList<>(); final Random noise; final double p;
        Rec(long seed, double p) { noise = new Random(seed); this.p = p; }
        public int compare(E x, E y) { log.add((long) x.id << 32 | y.id); if (p > 0 && noise.nextDouble() < p) return noise.nextInt(3) - 1; return Integer.compare(x.key, y.key); }
    }
    static E[] input(Random r, int n, int kind) {
        int[] k = new int[n];
        switch (kind) {
            case 0 -> { int m = 1 + r.nextInt(Math.max(1, n)); for (int i = 0; i < n; i++) k[i] = r.nextInt(m); }                       // random, maybe many duplicates
            case 1 -> { int i = 0; while (i < n) { int len = 1 + r.nextInt(1 + r.nextInt(200)), v = r.nextInt(1000); boolean down = r.nextInt(3) == 0; for (int j = 0; j < len && i < n; j++, i++) k[i] = down ? v - j * r.nextInt(3) : v + j * r.nextInt(3); } }   // natural runs, up or down, with ties
            case 2 -> { for (int i = 0; i < n; i++) k[i] = i; for (int s = r.nextInt(6); s > 0 && n > 1; s--) { int a = r.nextInt(n), b = r.nextInt(n), t = k[a]; k[a] = k[b]; k[b] = t; } }   // sorted, a few swaps
            case 3 -> { int half = n / 2; for (int i = 0; i < n; i++) k[i] = i < half ? 2 * i : 2 * (i - half) + 1; }                    // two interleaving sorted halves
            case 4 -> { int b = 1 + r.nextInt(40); for (int i = 0; i < n; i++) k[i] = (i / b) % 2 == 0 ? i % b : 1000 + (i % b) * 3 - (i / b); }   // blocks, good for galloping
            default -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(3) == 0 ? n - i : i; }
        }
        E[] e = new E[n]; for (int i = 0; i < n; i++) e[i] = new E(k[i], i); return e;
    }
    static String outcome(E[] a, Rec c, boolean jdk) {
        try { if (jdk) Arrays.sort(a, c); else Mini.sort(a, c); return "ok"; } catch (RuntimeException ex) { return ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
    }
    static String compare(long seed) {                                           // null = the mini sort did exactly what the JDK did
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        int n = switch (r.nextInt(4)) { case 0 -> r.nextInt(40); case 1 -> 32 + r.nextInt(200); default -> r.nextInt(3000); };
        E[] x = input(r, n, r.nextInt(6)); double p = r.nextInt(5) == 0 ? new double[]{0.001, 0.01, 0.1}[r.nextInt(3)] : 0; long ns = r.nextLong();
        return compareInput(x, p, ns);
    }
    static String compareInput(E[] x, double p, long ns) {
        int n = x.length; E[] a = x.clone(), b = x.clone(); Rec ca = new Rec(ns, p), cb = new Rec(ns, p);
        String oa = outcome(a, ca, true), ob = outcome(b, cb, false);
        if (!oa.equals(ob)) return "outcome " + oa + " vs " + ob;
        if (!ca.log.equals(cb.log)) return "comparisons differ (" + ca.log.size() + " vs " + cb.log.size() + ")";
        if (!Arrays.equals(a, b)) return "final order differs";
        if (p == 0) for (int i = 1; i < n; i++) if (b[i - 1].key > b[i].key || b[i - 1].key == b[i].key && b[i - 1].id > b[i].id) return "not sorted and stable at " + i;   // independent of the JDK
        return null;
    }
    static E[] runsOf(int... lens) {                                            // ascending runs of the given lengths, values interleaved so every merge has work to do
        int n = 0; for (int l : lens) n += l; E[] e = new E[n]; int p = 0;
        for (int r = 0; r < lens.length; r++) for (int j = 0; j < lens[r]; j++, p++) e[p] = new E(j * lens.length + r, p);
        return e;
    }
    static String special() {                                                   // the 2015 counterexample plus a run of 18, as real data: the old rule merges it in a different order
        try { return compareInput(runsOf(120, 80, 25, 20, 30, 18), 0, 0); } catch (Throwable t) { return t.getClass().getSimpleName(); }
    }
    static int failures(int count) { int f = 0; for (int s = 0; s < count; s++) { String e; try { e = compare(100_000 + s); } catch (Throwable t) { e = t.getClass().getSimpleName(); } if (e != null) f++; } return f; }

    static long countCompares(E[] x, boolean jdk) { Rec c = new Rec(0, 0); E[] a = x.clone(); if (jdk) Arrays.sort(a, c); else Mini.sort(a, c); return c.log.size(); }
    static long mergeSortCompares(E[] x) { long[] cnt = {0}; E[] a = x.clone(), t = new E[a.length]; ms(a, t, 0, a.length, cnt); return cnt[0]; }
    static void ms(E[] a, E[] t, int lo, int hi, long[] cnt) {
        if (hi - lo < 2) return; int mid = (lo + hi) >>> 1; ms(a, t, lo, mid, cnt); ms(a, t, mid, hi, cnt);
        int i = lo, j = mid, k = lo; while (i < mid && j < hi) { cnt[0]++; t[k++] = a[j].key < a[i].key ? a[j++] : a[i++]; } while (i < mid) t[k++] = a[i++]; while (j < hi) t[k++] = a[j++]; System.arraycopy(t, lo, a, lo, hi - lo);
    }
    static String stackRule(int[] runs, boolean old) {                          // replays mergeCollapse on run lengths only and checks the invariant on the whole stack
        int[] len = new int[64]; int size = 0; StringBuilder s = new StringBuilder();
        for (int r : runs) {
            len[size++] = r;
            while (size > 1) {
                int n = size - 2;
                if (old) { if (n > 0 && len[n - 1] <= len[n] + len[n + 1]) { if (len[n - 1] < len[n + 1]) n--; } else if (len[n] > len[n + 1]) break; }
                else if (n > 0 && len[n - 1] <= len[n] + len[n + 1] || n > 1 && len[n - 2] <= len[n] + len[n - 1]) { if (len[n - 1] < len[n + 1]) n--; }
                else if (len[n] > len[n + 1]) break;
                len[n] += len[n + 1]; for (int j = n + 1; j < size - 1; j++) len[j] = len[j + 1]; size--;
            }
        }
        s.append(Arrays.toString(Arrays.copyOf(len, size)));
        for (int i = 2; i < size; i++) if (len[i - 2] <= len[i - 1] + len[i]) return s + "  invariant broken: " + len[i - 2] + " <= " + len[i - 1] + " + " + len[i];
        return s + "  invariant holds";
    }

    public static void main(String[] args) {
        System.out.println("== 1. minRun, runs and merges ==");
        StringBuilder mr = new StringBuilder("  minRunLength:"); for (int n : new int[]{31, 32, 63, 64, 65, 100, 1000, 1024, 1025, 100_000, 1_000_000}) mr.append(String.format(" %,d->%d", n, Mini.minRunLength(n))); System.out.println(mr);
        { int[] k = new int[100]; for (int i = 0; i < 100; i++) k[i] = i < 40 ? i : i < 50 ? 100 - i : i < 90 ? (i * 37) % 23 : 200 + i;   // a 40-long ascending run, a 10-long descending one, 40 random-ish, 10 ascending
          E[] e = new E[100]; for (int i = 0; i < 100; i++) e[i] = new E(k[i], i);
          Mini.trace = new ArrayList<>(); Rec c = new Rec(0, 0); Mini.sort(e, c); System.out.println("  n = 100, minRun = " + Mini.minRunLength(100) + ":"); for (String t : Mini.trace) System.out.println("    " + t); Mini.trace = null;
          Rec j = new Rec(0, 0); E[] e2 = new E[100]; for (int i = 0; i < 100; i++) e2[i] = new E(k[i], i); Arrays.sort(e2, j);
          System.out.println("    comparisons: mini " + c.log.size() + ", JDK " + j.log.size() + ", same sequence " + c.log.equals(j.log)); }
        System.out.println("\n== 2. The run stack invariant (the 2015 fix) ==");
        System.out.println("  runs 120 80 25 20 30, old rule: " + stackRule(new int[]{120, 80, 25, 20, 30}, true));
        System.out.println("  runs 120 80 25 20 30, new rule: " + stackRule(new int[]{120, 80, 25, 20, 30}, false));
        { Random r = new Random(2015); int oldBroken = 0, newBroken = 0;
          for (int t = 0; t < 2_000; t++) { int[] runs = new int[3 + r.nextInt(30)]; for (int i = 0; i < runs.length; i++) runs[i] = 1 + r.nextInt(r.nextBoolean() ? 50 : 500); if (stackRule(runs, true).contains("broken")) oldBroken++; if (stackRule(runs, false).contains("broken")) newBroken++; }
          System.out.println("  2,000 random run-length sequences: old rule leaves the invariant broken in " + oldBroken + ", new rule in " + newBroken); }
        System.out.println("\n== 3. Comparisons for n = 100,000 (deterministic) ==");
        System.out.println("  input                       JDK TimSort   mini   mini, no galloping   top-down merge sort");
        { Random r = new Random(100); int n = 100_000; double lb = 0; for (int i = 2; i <= n; i++) lb += Math.log(i) / Math.log(2);
          String[] names = {"random", "sorted", "reversed", "sorted + 10 swaps", "two interleaved halves", "100 sorted blocks, shuffled", "10 distinct keys"};
          for (int q = 0; q < names.length; q++) {
              int[] k = new int[n];
              switch (q) { case 0 -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(); } case 1 -> { for (int i = 0; i < n; i++) k[i] = i; } case 2 -> { for (int i = 0; i < n; i++) k[i] = n - i; }
                  case 3 -> { for (int i = 0; i < n; i++) k[i] = i; for (int s = 0; s < 10; s++) { int a = r.nextInt(n), b = r.nextInt(n), t = k[a]; k[a] = k[b]; k[b] = t; } }
                  case 4 -> { for (int i = 0; i < n; i++) k[i] = i < n / 2 ? 2 * i : 2 * (i - n / 2) + 1; }
                  case 5 -> { Integer[] blocks = new Integer[100]; for (int i = 0; i < 100; i++) blocks[i] = i; Collections.shuffle(Arrays.asList(blocks), r); for (int i = 0; i < n; i++) k[i] = blocks[i / 1000] * 1000 + i % 1000; }
                  default -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(10); } }
              E[] e = new E[n]; for (int i = 0; i < n; i++) e[i] = new E(k[i], i);
              long jdk = countCompares(e, true), mini = countCompares(e, false); Mini.gallop = false; long ng = countCompares(e, false); Mini.gallop = true;
              System.out.printf("  %-27s %,11d %,9d %,15d %,17d%n", names[q], jdk, mini, ng, mergeSortCompares(e));
          }
          System.out.printf("  lower bound for random input: log2(100,000!) = %,.0f%n", lb); }
        System.out.println("\n== 4. Mini vs JDK on 2,000 random inputs (seeds 100,000 to 101,999) ==");
        { int lies = 0, threw = 0, threwBig = 0, big = 0;
          for (int s = 0; s < 2_000; s++) { Random r = new Random((100_000L + s) * 0x9E3779B97F4A7C15L); int n = switch (r.nextInt(4)) { case 0 -> r.nextInt(40); case 1 -> 32 + r.nextInt(200); default -> r.nextInt(3000); };
              E[] x = input(r, n, r.nextInt(6)); double p = r.nextInt(5) == 0 ? new double[]{0.001, 0.01, 0.1}[r.nextInt(3)] : 0; long ns = r.nextLong();
              if (p > 0) { lies++; boolean t = !outcome(x.clone(), new Rec(ns, p), true).equals("ok"); if (t) threw++; if (n >= 1000) { big++; if (t) threwBig++; } } }
          System.out.println("  same comparisons, same final order, same exception: " + (2_000 - failures(2_000)) + " of 2,000; sorted and stable checked independently when the comparator is honest");
          System.out.println("  real data with runs of 120, 80, 25, 20, 30, 18 (the old rule merges these in a different order): " + (special() == null ? "same comparisons and order as the JDK" : special()));
          System.out.println("  " + lies + " used a lying comparator; the JDK threw \"Comparison method violates its general contract!\" on " + threw + " of them (" + threwBig + " of the " + big + " with n >= 1,000)"); }
        System.out.println("\n== 5. Planted bugs (each must change the outcome, the comparisons or the order on some input) ==");
        String[] bugs = {"MINRUN_NOR", "DESC_NONSTRICT", "BINARY_LE", "REVERSE_OFF", "OLD_COLLAPSE", "NO_SAVE", "GALLOP_FIRST_LEFT", "ALWAYS_LO", "NO_PLUS2", "COUNT_NORESET", "LEN1_AS_0", "GALLOP_HINT0"};
        int caught = 0;
        for (String bg : bugs) { BUGS.add(bg); int f = failures(2_000); boolean sp = special() != null; BUGS.clear(); if (f > 0 || sp) caught++; System.out.printf("  planted bug %-18s %,5d of 2,000 random inputs differ; runs 120/80/25/20/30/18 %s%n", bg, f, sp ? "differ" : "same"); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. minRun, runs and merges ==
  minRunLength: 31->31 32->16 63->32 64->16 65->17 100->25 1,000->32 1,024->16 1,025->17 100,000->25 1,000,000->31
  n = 100, minRun = 25:
    run at 0: natural 41
    run at 41: natural 11, extended to 25
    run at 66: natural 2, extended to 25
    merge runs 1 and 2: 25 + 25
    merge runs 0 and 1: 41 + 50
    run at 91: natural 9
    merge runs 0 and 1: 91 + 9
    comparisons: mini 339, JDK 339, same sequence true

== 2. The run stack invariant (the 2015 fix) ==
  runs 120 80 25 20 30, old rule: [120, 80, 45, 30]  invariant broken: 120 <= 80 + 45
  runs 120 80 25 20 30, new rule: [275]  invariant holds
  2,000 random run-length sequences: old rule leaves the invariant broken in 1, new rule in 0

== 3. Comparisons for n = 100,000 (deterministic) ==
  input                       JDK TimSort   mini   mini, no galloping   top-down merge sort
  random                        1,534,948 1,534,948       1,534,947         1,536,356
  sorted                           99,999    99,999          99,999           815,024
  reversed                         99,999    99,999          99,999           853,904
  sorted + 10 swaps               101,037   101,037         340,660           963,524
  two interleaved halves          199,998   199,998         199,998           865,023
  100 sorted blocks, shuffled     105,935   105,935         542,897         1,074,088
  10 distinct keys                717,424   717,424       1,399,366         1,480,302
  lower bound for random input: log2(100,000!) = 1,516,704

== 4. Mini vs JDK on 2,000 random inputs (seeds 100,000 to 101,999) ==
  same comparisons, same final order, same exception: 2000 of 2,000; sorted and stable checked independently when the comparator is honest
  real data with runs of 120, 80, 25, 20, 30, 18 (the old rule merges these in a different order): same comparisons and order as the JDK
  387 used a lying comparator; the JDK threw "Comparison method violates its general contract!" on 84 of them (52 of the 126 with n >= 1,000)

== 5. Planted bugs (each must change the outcome, the comparisons or the order on some input) ==
  planted bug MINRUN_NOR           947 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug DESC_NONSTRICT       220 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug BINARY_LE            998 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug REVERSE_OFF          892 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug OLD_COLLAPSE           0 of 2,000 random inputs differ; runs 120/80/25/20/30/18 differ
  planted bug NO_SAVE              573 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug GALLOP_FIRST_LEFT    931 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug ALWAYS_LO          1,094 of 2,000 random inputs differ; runs 120/80/25/20/30/18 differ
  planted bug NO_PLUS2             805 of 2,000 random inputs differ; runs 120/80/25/20/30/18 differ
  planted bug COUNT_NORESET      1,023 of 2,000 random inputs differ; runs 120/80/25/20/30/18 differ
  planted bug LEN1_AS_0            842 of 2,000 random inputs differ; runs 120/80/25/20/30/18 same
  planted bug GALLOP_HINT0       1,000 of 2,000 random inputs differ; runs 120/80/25/20/30/18 differ
  12/12 planted bugs caught
```

**What the output shows:**
- **Part 1, runs and merges on 100 elements** (minRun 25): a natural ascending run of 41; a strictly descending run of 11, reversed and extended to 25 by binary insertion sort; a run of 2 extended to 25. Pushing the third run broke the invariant (41 ≤ 25 + 25), so the middle run merged with its smaller neighbour (25 + 25), then 41 + 50; the last 9 elements form the final run and the final collapse merges 91 + 9. 339 comparisons, the same sequence as the JDK's.
- **Part 2, the 2015 bug:** after pushing 120, 80, 25, 20, 30, the original rule (top three only) stops at [120, 80, 45, 30], where 120 ≤ 80 + 45 breaks the invariant one level down; the JDK 21 rule (which also checks the fourth run, visible in `mergeCollapse`'s bytecode) keeps merging. A broken invariant means the stack can grow beyond the fixed sizes, which is how the original Java code could throw `ArrayIndexOutOfBoundsException` on very large crafted inputs (the 2015 analysis by de Gouw and colleagues, as I know it). On random run lengths it is rare: 1 of 2,000 sequences.
- **Part 3, comparisons for 100,000 elements:**
  - **Sorted or reversed: 99,999 comparisons** (n − 1): one run, reversed if descending, no merging. A top-down merge sort still makes 815,024 and 853,904.
  - **Random: 1,534,948**, 1.2% above the information-theoretic minimum of 1,516,704 and slightly below the plain merge sort's 1,536,356: TimSort is a good merge sort when there's no order to exploit. Galloping cost only 1 extra comparison here.
  - **Galloping matters for structure:** sorted + 10 swaps 101,037 with galloping vs 340,660 without; 100 shuffled sorted blocks 105,935 vs 542,897; 10 distinct keys 717,424 vs 1,399,366. Two perfectly interleaved halves give 199,998 either way: the runs alternate, so nobody wins 7 times in a row and galloping never starts.
- **Part 4:** all 2,000 inputs gave the same comparisons, order and exceptions as the JDK. Of 387 lying comparators, the JDK threw on 84; it throws only when a merge notices an impossible state, which needs a merge (n ≥ 32), and is more likely for large arrays (52 of 126 with n ≥ 1,000). The other 303 just produced a wrong order silently.
- **Part 5:** every planted bug was caught; `OLD_COLLAPSE` only by the counterexample data (0 of 2,000 random inputs).

## 4. Timed: what the shape of the data is worth
> **In one line:** the same million objects sort roughly 50 times faster when they're nearly in order, and primitives sort several times faster than objects.
>
> **Picture:** the clerk's stopwatch.

```java
import java.util.*;

public class TimTimed {                                                         // Backend Day 100: how long sorting 1,000,000 objects takes, by input shape and by sort
    static final Comparator<TimLab.E> BY_KEY = (x, y) -> Integer.compare(x.key(), y.key());
    static int[] keys(String shape, int n, Random r) {
        int[] k = new int[n];
        switch (shape) {
            case "random" -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(); }
            case "sorted + 10 swaps" -> { for (int i = 0; i < n; i++) k[i] = i; for (int s = 0; s < 10; s++) { int a = r.nextInt(n), b = r.nextInt(n), t = k[a]; k[a] = k[b]; k[b] = t; } }
            case "100 shuffled sorted blocks" -> { Integer[] bl = new Integer[100]; for (int i = 0; i < 100; i++) bl[i] = i; Collections.shuffle(Arrays.asList(bl), r); for (int i = 0; i < n; i++) k[i] = bl[i / (n / 100)] * n + i % (n / 100); }
            default -> { for (int i = 0; i < n; i++) k[i] = r.nextInt(10); }
        }
        return k;
    }
    static void mergeSort(TimLab.E[] a, TimLab.E[] t, int lo, int hi) {
        if (hi - lo < 2) return; int mid = (lo + hi) >>> 1; mergeSort(a, t, lo, mid); mergeSort(a, t, mid, hi);
        int i = lo, j = mid, k = lo; while (i < mid && j < hi) t[k++] = BY_KEY.compare(a[j], a[i]) < 0 ? a[j++] : a[i++]; while (i < mid) t[k++] = a[i++]; while (j < hi) t[k++] = a[j++]; System.arraycopy(t, lo, a, lo, hi - lo);
    }
    public static void main(String[] args) {
        int n = 1_000_000; String[] shapes = {"random", "sorted + 10 swaps", "100 shuffled sorted blocks", "10 distinct keys"};
        String[] sorts = {"JDK Arrays.sort (TimSort)", "MiniTimSort", "MiniTimSort, no galloping", "top-down merge sort", "Arrays.sort(int[]) on the keys"};
        System.out.println("== Sorting 1,000,000 objects by an int key, ms (best of 5 after 3 warm-up rounds) ==");
        System.out.printf("  %-31s", "sort"); for (String s : shapes) System.out.printf(" %26s", s); System.out.println();
        double[][] best = new double[sorts.length][shapes.length]; for (double[] b : best) Arrays.fill(b, Double.MAX_VALUE); long sink = 0;
        for (int sh = 0; sh < shapes.length; sh++) {
            int[] k = keys(shapes[sh], n, new Random(100 + sh)); TimLab.E[] base = new TimLab.E[n]; for (int i = 0; i < n; i++) base[i] = new TimLab.E(k[i], i);
            for (int round = 0; round < 8; round++)
                for (int s = 0; s < sorts.length; s++) {
                    TimLab.E[] a = base.clone(); int[] ki = k.clone(); long t0 = System.nanoTime();
                    switch (s) { case 0 -> Arrays.sort(a, BY_KEY); case 1 -> TimLab.Mini.sort(a, BY_KEY); case 2 -> { TimLab.Mini.gallop = false; TimLab.Mini.sort(a, BY_KEY); TimLab.Mini.gallop = true; } case 3 -> mergeSort(a, new TimLab.E[n], 0, n); default -> Arrays.sort(ki); }
                    double ms = (System.nanoTime() - t0) / 1e6; sink += s == 4 ? ki[n / 2] : a[n / 2].id();
                    if (s < 4) for (int i = 1; i < n; i++) if (BY_KEY.compare(a[i - 1], a[i]) > 0) throw new AssertionError(sorts[s]);
                    if (round >= 3) best[s][sh] = Math.min(best[s][sh], ms);
                }
        }
        for (int s = 0; s < sorts.length; s++) { System.out.printf("  %-31s", sorts[s]); for (int sh = 0; sh < shapes.length; sh++) System.out.printf(" %26.1f", best[s][sh]); System.out.println(); }
        System.out.println("  (sink " + (sink % 7) + ")");
    }
}
```

Real output (JDK 21):

```text
== Sorting 1,000,000 objects by an int key, ms (best of 5 after 3 warm-up rounds) ==
  sort                                                random          sorted + 10 swaps 100 shuffled sorted blocks           10 distinct keys
  JDK Arrays.sort (TimSort)                            282.6                        5.7                        6.1                       74.1
  MiniTimSort                                          288.2                        4.4                        6.8                       91.4
  MiniTimSort, no galloping                            286.6                       20.9                       47.2                      165.8
  top-down merge sort                                  292.2                      172.0                      174.6                      193.6
  Arrays.sort(int[]) on the keys                        69.1                        5.8                        7.4                       11.9
  (sink 1)
```

- **Nearly sorted is almost free:** sorted + 10 swaps took 4.2–5.8 ms with the JDK against 257.5–287.0 ms for random keys: TimSort finds long runs and gallops through the merges. A top-down merge sort, which ignores existing order, took 161.9–180.3 ms on the same input.
- **Galloping is what makes structure pay:** `MiniTimSort` without galloping took 18.4–21.6 ms on the swapped input and 41.0–47.2 ms on the shuffled blocks (vs 3.8–4.7 and 5.6–6.8 with it).
- **Few distinct keys:** 67.8–74.1 ms (JDK) vs 257.5–287.0 ms for random keys: long runs of equal keys after the first merges, and galloping copies them in blocks.
- **My copy runs at about the JDK's speed** (261.4–289.7 vs 257.5–287.0 ms on random keys), which is expected: it's the same algorithm in plain Java; the JDK's version has no native code either.
- **Primitives are much faster:** `Arrays.sort(int[])` on the same keys took 62.8–69.1 ms for random keys. It sorts values in a contiguous array (no pointer chasing, no comparator calls) with a dual-pivot quicksort that also looks for runs and, for small pieces, uses insertion sort (thresholds 44 and 65 elements in `DualPivotQuicksort`'s constants). It isn't stable, which doesn't matter for values that are equal only when identical.

## 5. Patterns in production practice
> **In one line:** let the JDK sort, write correct comparators, and use the data's shape.
>
> **Picture:** the sorting office's rules.

1. **Use `List.sort(comparator)` / `Arrays.sort`;** don't write your own sort. TimSort already exploits order, is stable and is well tested.
2. **Build comparators with `Comparator.comparing(...).thenComparing(...)`** and `Integer.compare`, never `a − b` (overflow breaks the contract).
3. **Never sort by something that changes during the sort** (a clock, a mutable field another thread updates, a random value): it breaks consistency, and TimSort may throw or silently misorder.
4. **Keep data sorted incrementally if you can:** appending a few new items to a sorted list and re-sorting is cheap (one long run plus a short one), which is why "sort after every batch" is often fine.
5. **Sort primitives when you can:** sorting an `int[]` of keys or indices, or a primitive-keyed array, can be several times faster than sorting boxed objects (Day 98's boxing costs).
6. **Stability enables multi-key sorts in passes:** sort by the secondary key, then by the primary; equal primaries keep the secondary order.
7. **`Arrays.parallelSort`** splits large arrays (above 8,192 elements, `MIN_ARRAY_SORT_GRAN`) across the common pool and merges; worth it for big arrays on idle cores, not inside a busy server.

## 6. Java built-ins used today, explained
> **In one line:** the sorting entry points and what each runs.
>
> **Picture:** the counter where you hand in the papers.

| Built-in | What it does inside | Cost |
|---|---|---|
| `Arrays.sort(T[], Comparator)` | `TimSort.sort(a, 0, n, c, null, 0, 0)` (a null comparator means natural order, via `ComparableTimSort`); `-Djava.util.Arrays.useLegacyMergeSort=true` switches to the old merge sort, as I know it | O(n log n) worst, O(n) on sorted runs; stable; up to n/2 extra references |
| `List.sort(c)` / `Collections.sort` | `ArrayList` sorts its backing array directly (with a `modCount` check afterwards); the default `List.sort` copies to an array, sorts and writes back through a `ListIterator` | as above, plus the copy for non-`ArrayList`s |
| `Arrays.sort(int[])` | `DualPivotQuicksort`: insertion sort for small parts (44 / 65 thresholds), run merging when the input looks sorted, heap sort if recursion gets too deep (384) | O(n log n); not stable; no comparator calls |
| `Arrays.parallelSort` | splits above 8,192 elements, sorts pieces in the common `ForkJoinPool`, merges | uses all cores |
| `System.arraycopy` | copies a range, handling overlap correctly within one array; TimSort uses it to shift during insertion and to move blocks in merges | O(length), very fast |
| `Comparator.comparing`, `thenComparing`, `reversed`, `nullsFirst` | build comparators that respect the contract | one or more calls per comparison |
| `javap -p -constants` / `javap -c -p` | lists private constants; disassembles bytecode | how the JDK side was read |

## 7. Common mistakes
> **In one line:** most sorting bugs are comparator bugs.
>
> **Picture:** the clerk's error log.

1. **`return a − b`** in a comparator: overflows for large values of opposite sign, breaking transitivity.
2. **A comparator that isn't consistent** (randomness, time, mutable state): wrong order, sometimes "Comparison method violates its general contract!" (84 of 387 lying sorts here; the rest failed silently).
3. **Inconsistent with `equals`** in a `TreeSet`/`TreeMap`: elements that compare as 0 are treated as duplicates (Day 74).
4. **Assuming the contract error always shows up:** it appears only when a merge notices; small arrays (under 32) never throw it.
5. **Sorting boxed values in a hot path** when an `int[]` would do: several times slower.
6. **Writing your own merge sort or quicksort** in production: slower on real data and easy to get unstable.
7. **Expecting `Arrays.sort(int[])` to be stable:** irrelevant for primitives, but if you sort parallel arrays by one of them with your own index trick, use a stable method.
8. **(In your own TimSort-like code)** reversing non-strict descending runs, using `<=` in the binary insertion search, or galloping with the wrong side's left/right: each breaks stability (planted bugs `DESC_NONSTRICT`, `BINARY_LE`, `GALLOP_FIRST_LEFT`).

## 8. Every-corner checklist
> **In one line:** say these out loud before you call it understood.
>
> **Picture:** the clerk's checklist.

- [ ] n < 2 → nothing to do; n < 32 → one binary insertion sort, no merges, no contract exception.
- [ ] Strictly descending runs reversed; equal elements never form a descending run.
- [ ] Runs shorter than minRun extended; the last run may be shorter than minRun.
- [ ] Stack invariant on every three consecutive runs (the four-run check, since the 2015 fix).
- [ ] `mergeAt` first skips the part of run 1 already in place (`gallopRight`) and the part of run 2 already in place (`gallopLeft`).
- [ ] The shorter run is copied to `tmp`: `mergeLo` if run 1 is shorter, `mergeHi` otherwise; `tmp` grows to the next power of two, at most n/2.
- [ ] Galloping enters after `minGallop` wins in a row and exits when both gallops find fewer than 7.
- [ ] A merge that ends with run 1 (or 2) empty in the wrong place → the contract exception.
- [ ] Sorted input → n − 1 comparisons; reversed (strict) → n − 1.

## 9. Interview questions with answers
> **In one line:** short answers you can say in 30 seconds each.
>
> **Picture:** the interviewer's card.

1. **What sort does Java use?** TimSort for objects (`List.sort`, `Collections.sort`, `Arrays.sort(Object[])`), a dual-pivot quicksort for primitive arrays.
2. **How does TimSort work?** Find runs, extend short ones to minRun with binary insertion sort, push them on a stack, merge neighbours to keep lengths decreasing like Fibonacci numbers, merge with galloping, and force-merge what's left.
3. **Why is it fast on nearly sorted data?** Runs are found in one pass (n − 1 comparisons for sorted input) and galloping copies long blocks with logarithmic searches: 101,037 comparisons for 100,000 sorted elements with 10 swaps, vs 963,524 for a plain merge sort.
4. **Why is it stable?** Runs are reversed only when strictly descending; binary insertion puts equal elements after existing ones; merges take from the left run on ties (`gallopRight` into run 1, `gallopLeft` into run 2).
5. **What's galloping?** After one run wins 7 times in a row (adaptive), find with exponential search how many elements to copy from it at once; costs a few extra comparisons on random data (1 here), saves most of them on structured data.
6. **What does "Comparison method violates its general contract" mean?** Your comparator isn't consistent (not transitive, not antisymmetric, or changing); a merge reached a state a valid order can't produce. It's detected only sometimes.
7. **What was the 2015 TimSort bug?** The merge rule checked only the top three runs, so the length invariant could fail deeper in the stack, and the fixed-size stack could overflow on huge crafted inputs. Java added the fourth-run check.
8. **Worst case and memory?** O(n log n) comparisons, O(n) extra memory (at most n/2 references for `tmp`), O(log n) stack.
9. **Why is `int[]` faster to sort than `Integer[]`?** Contiguous values, no comparator calls, no pointer chasing, and a quicksort that doesn't need stability: 62.8–69.1 ms vs 257.5–287.0 ms here for 1,000,000 random keys.

## 10. Scenario-based questions
> **In one line:** apply the internals to production stories.
>
> **Picture:** the incident board.

1. **"A nightly report job throws 'Comparison method violates its general contract!' once a week."** Look for a comparator using subtraction, `double` keys with `NaN`, keys read from mutable or concurrently updated objects, or `System.currentTimeMillis()`. Fix the comparator; don't catch the exception or set the legacy merge sort flag.
2. **"A leaderboard re-sorts 1,000,000 entries after each small update and it's fast; after a change it got slow."** Check whether the update now shuffles the list (or sorts a copy built from a `HashMap`): TimSort is fast only when most of the list is already in order (4.2–5.8 vs 257.5–287.0 ms).
3. **"Sorting 10 million `Integer`s takes too long."** Sort an `int[]` instead (or a primitive key array plus an index array), or `parallelSort` if cores are idle.
4. **"Users see ties in a different order after each refresh."** The sort isn't the problem (TimSort is stable); the input order varies (from a hash map or a database without `ORDER BY`). Add a tiebreaker key.
5. **"Can we use TimSort's ideas in our external sort?"** Yes: detect existing runs instead of fixed-size chunks, and merge runs of similar size; that's natural merge sort.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-100-practice-problems.md](day-100-practice-problems.md): 12 problems on minRun, finding and reversing a run, the binary insertion point, the runs TimSort pushes, the merge sequence, the old and new stack rules, gallopLeft and gallopRight, a stable merge with comparison counts, checking a comparator's contract, the temporary buffer's sizes, run counts for random data, and multi-key sorting in stable passes.
- **Quick revision:**
  - Objects: TimSort (stable, adaptive). Primitives: dual-pivot quicksort (not stable).
  - n < 32: binary insertion sort only. minRun 16–32: top 5 bits of n, +1 if any lower bit set.
  - Runs: non-descending, or strictly descending then reversed. Short runs extended to minRun.
  - Stack invariant: X > Y + Z and Y > Z for every three consecutive runs; the JDK checks four since the 2015 fix.
  - `mergeAt`: gallop to skip what's in place; copy the shorter run to `tmp`; `mergeLo` / `mergeHi`.
  - Galloping after `minGallop` (7, adaptive) wins in a row; exponential then binary search.
  - Sorted: n − 1 comparisons. Random: within about 1% of log₂ n!.
  - Contract violations are detected only sometimes; fix the comparator.
  - 1,000,000 objects: 4.2–5.8 ms nearly sorted, 257.5–287.0 ms random; `int[]` 62.8–69.1 ms.
