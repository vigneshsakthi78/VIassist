# Day 82: Design a Roaring Bitmap (a compressed set of 32-bit integers: split each value into a 16-bit chunk key and a 16-bit low part, and store each chunk as whichever is smallest: a sorted array of up to 4,096 values, a 65,536-bit bitmap, or a list of runs; set operations chunk by chunk; the 4,096 rule, unsigned order, empty chunks dropped, and runs only when they are smaller; 1,000,000 consecutive values in 170 bytes, 1,000,000 dense random values in 262,272 bytes, and an intersection of two such sets in well under a millisecond)

**Goal:**
- Design a **roaring bitmap**: `add(x)`, `remove(x)`, `contains(x)`, `cardinality()`, `rank(x)` (how many values are at or below x), iteration in ascending unsigned order, `and`, `or`, `andNot`, and `runOptimize()`, for any 32-bit `int`, negative ones included.
- Get the details right:
  - **Chunks:** the high 16 bits (`x >>> 16`) choose a chunk; the low 16 bits (`(char) x`) go into that chunk's container. Chunk keys are kept sorted as **unsigned** 16-bit numbers, so `-1` (key 65,535) comes last.
  - **Array container:** up to 4,096 sorted `char` values, 2 bytes each.
  - **Bitmap container:** 1,024 `long` words (65,536 bits, 8,192 bytes) and a stored cardinality.
  - **The 4,096 rule:** an array becomes a bitmap at its 4,097th value and a bitmap becomes an array when it drops to 4,096, because 4,096 values × 2 bytes = 8,192 bytes = a bitmap. Every result of `and`, `or` and `andNot` obeys the same rule.
  - **Run container:** sorted, non-touching runs `[start, start + length]`, 4 bytes each; `runOptimize()` uses runs only where they are smaller.
  - **No empty containers:** a chunk whose last value is removed disappears, and so does an empty result chunk of a set operation.
- Know what interviewers probe: why two kinds of container and why 4,096, why the keys must compare unsigned, how `and` of two bitmaps can become an array, when runs pay off, and where roaring wins and loses against `BitSet` and `HashSet<Integer>`.
- Ready for: "Design a compressed bitmap index", "Store which users saw which posts", "Intersect posting lists in a search engine", "Count distinct ids per day exactly", "Why not just use a `BitSet`?".

**Run:** `java RoaringLab.java` on JDK 21 (about 10 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac RoaringLab.java RoaringTimed.java && java RoaringTimed` (about 7 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `RoaringLab` printed the same output on 6 runs (md5 `0ca22f43`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks one of four value shapes: anywhere in 32 bits; dense windows near a few chunk starts (so chunks cross 4,096 values back and forth); windows across a chunk boundary; and values with keys at and above 0x8000, which are negative `int`s. It then makes 1 to 60 steps: single adds, ranges of up to 1,500 values, removes of one value or of a range (a third of them starting at a value that is there), ranges added to a second bitmap, `runOptimize()`, and `and`, `or` or `andNot` with the second bitmap, whose result replaces the first.
  - **The model** is a `TreeSet<Long>` of the values as unsigned numbers (`x & 0xFFFFFFFFL`).
  - **Checked after every step:** the cardinality, four `contains` probes, the invariants (keys strictly increasing, no empty container, arrays strictly sorted with at most 4,096 values, bitmaps with more than 4,096 values and a stored count equal to their bit count, runs that don't touch and are smaller than the alternative), and on a quarter of the steps `rank` of a probe against the model's `headSet(x, true).size()`. At the end, the whole iteration against the model's.
  - 2,000 runs made 60,296 steps, added 13,677,564 values, removed 3,809,393 and did 4,851 set operations.
  - The runs go in parallel on the box's CPUs. Each seed's run is independent and writes only its own result, so the output is the same on every run.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off. A harmless variant is a switch that changes the code but not the behaviour.
- **What I simplified, on purpose:**
  - **Runs are made only by `runOptimize()`:** adding to or removing from a run container first turns it back into an array or a bitmap. The real libraries, as I know them, edit runs in place.
  - **`addRange` adds one value at a time;** the libraries fill whole words or runs at once.
  - **Bytes are the serialized format's payload** (2 a value for arrays, 8,192 for a bitmap, 2 + 4 a run, and 4 a container for its key and count), not measured heap; Java's object headers and array headers add a little more.
  - **No `xor`, `select`, range removal or serialization;** section 11 sketches them.
- **Things I changed after a run:**
  - **The first random check reported 293 failures of the real design:** the `rank` probe added up to 70,000 to the smallest value and could pass 2^32 − 1, so the model and the bitmap were asked different questions. The probe is now capped at 0xFFFFFFFF, and the real design fails 0.
  - **The first full run took 4 minutes 32 seconds,** over my build's 60 s limit. An experiment called `cardinality()` (a walk over all 65,536 containers) after every one of 1,000,000 adds; it now counts the values it adds. The random runs also add ranges of up to 1,500 values instead of 3,000 and check `rank` on a quarter of the steps, because `headSet().size()` walks the whole set. The run takes about 10 s.
  - **The bug switch was a `volatile` field read on every `contains`,** which slowed the timed run; it is a plain field now, set before the parallel runs start (starting them publishes it). The lab's output is the same.
- **What the runs showed:**
  - **Small for every shape:** 1,000,000 random values over all 2^32 took 65,536 array containers and 2,262,144 bytes (2.26 a value, against 4 for a sorted `int[]`); 1,000,000 random values in [0, 2^21) took 32 bitmaps and 262,272 bytes (0.26 a value); 1,000,000 consecutive values took 137,412 bytes, and 170 bytes after `runOptimize()` (17 runs).
  - **The 4,096 rule:** a chunk's payload was 2 bytes a value up to 4,096 values (8,192 bytes) and 8,192 bytes from 4,097 on.
  - **Set operations agree with `BitSet`:** `and`, `or` and `andNot` of two dense sets gave 476,990, 1,523,010 and 523,010 values, the same as `BitSet`.
  - **Timed:** on the dense set, `contains` took 27.9–31.9 ns against 0.9–1.0 ns for `BitSet` and 15.5–30.7 ns for `HashSet<Integer>`; an `and` of two dense sets took 0.30–0.68 ms against 0.71–1.07 ms for `BitSet` and 61–74 ms for `HashSet.retainAll`. On the sparse set, `contains` was slower than `HashSet` (128–140 ns against 23.4–34.0 ns), but `and` was faster (15.3–15.8 ms against 63–90 ms).
- It builds on Day 74 (Bloom filters: bits for set membership), Day 75 (HyperLogLog: approximate counts where roaring gives exact ones), Day 67 (extendible hashing: a directory over buckets), backend Day 71 (bits and binary data) and DSA Day 35 (bit manipulation).

---

## 1. Words you need today
> **In one line:** bitmap, dense and sparse, chunk, container, cardinality, run, rank, unsigned order.
>
> **Picture:** a cinema with 65,536 screens of 65,536 seats each. For each screen, the usher keeps whichever record is shortest: a list of the few sold seat numbers, a seat-by-seat chart when most are sold, or "rows 1 to 40 sold" when they sold in blocks.

- **Bitmap:** one bit per possible value; bit x is 1 if x is in the set. `java.util.BitSet` is one, sized by the largest value.
- **Dense and sparse:** a dense set holds a large share of its range (a bitmap is cheap per value); a sparse one holds a small share (a list of values is cheaper).
- **Chunk:** the 65,536 values that share their high 16 bits; the high 16 bits are the chunk's **key**.
- **Container:** a chunk's storage: an **array** (sorted 16-bit values), a **bitmap** (65,536 bits) or **runs**.
- **Cardinality:** the number of values in a set or a container.
- **Run:** a stretch of consecutive values, stored as its start and its length minus one.
- **Rank(x):** how many values are at or below x.
- **Unsigned order:** comparing 32-bit values as 0 to 2^32 − 1, so −1 (0xFFFFFFFF) is the largest; roaring iterates and ranks in this order.
- **Roaring bitmap:** the design of Chambi, Lemire, Kaser and Godin (2016), with run containers added later, as I know it; it is used by Lucene, Spark, Druid, Pinot and ClickHouse, among others.

## 2. Requirements
> **In one line:** an exact set of 32-bit integers that is small whether the values are sparse, dense or in runs, and fast at intersecting and uniting.
>
> **Picture:** the cinema's promise: "a correct seat chart for every screen, in the least paper."

- **Functional:** `add`, `remove`, `contains`, `cardinality`, `rank`, ascending iteration, `and`, `or`, `andNot`, `runOptimize`; any `int`, including negatives, in unsigned order.
- **Guarantees:**
  - **Empty** has cardinality 0, and removing from it or ranking in it is fine (test 1).
  - **Unsigned order:** 0, 65,535, 65,536, 2^31 − 1, 2^31 and 2^32 − 1 come out in that order (test 2).
  - **A set:** adding a value twice keeps one, in an array and in a bitmap (test 3); removing an absent value changes nothing (test 6).
  - **The 4,096 rule:** the 4,097th value turns an array into a bitmap (test 4), dropping back to 4,096 turns it into an array (test 5), an `and` of two bitmaps with a small overlap is an array (test 8), and an `or` of two arrays with 6,000 values is a bitmap (test 9).
  - **No empty chunks** after a remove (test 7) or a set operation (test 12).
  - **Runs** for 100,000 consecutive values, arrays kept for scattered ones, and both answer `contains` and `rank` at the run's edges (test 10).
  - **Rank** in unsigned order (test 11).
- **Not required:** 64-bit values (section 11), thread safety (section 10), serialization.

## 3. Entities and responsibilities
> **In one line:** three container kinds behind one interface, the top-level key directory, and the checker.
>
> **Picture:** the usher's three kinds of record card and the index of screens.

- **`C` (container):** `card`, `contains`, `add` and `remove` (which return the container to keep, since the kind can change), `rank`, `forEach`, `kind`, `bytes`.
- **`ArrayC`:** `char[] v` and `n`; binary search for everything.
- **`BitmapC`:** `long[1024] w` and `card`; word `x >>> 6`, bit `x & 63`.
- **`RunC`:** `start[]` and `len[]` (length minus one) and the run count; read-only.
- **Functions:** `and`, `or`, `andNot` of two containers, `runOptimize` of one, and the conversions `toBitmap`, `toArray`, `fromWords`.
- **`Roaring`:** sorted `char[] keys` and `C[] cs`; `find` (binary search with unsigned comparison), the public API, `merge` for the set operations, `check()` for the invariants, `bytes()` and `kinds()` for the experiments.
- **The checker:** `suite` (12 tests), `randomRun` (the model check), `experiments`; `MUTANTS` and `HARMLESS` name the switches.

## 4. The flow
> **In one line:** split the value, find the chunk, let the container decide.
>
> **Picture:** the usher reads the screen number, then the seat number on that screen's card.

1. **`contains(x)`:** key = `(char) (x >>> 16)`, low = `(char) x`. Binary search the keys; if absent, false. Else the container answers: an array by binary search, a bitmap by `(w[low >>> 6] >>> low) & 1`, runs by finding the last run starting at or before low.
2. **`add(x)`:** a new key gets a new array container at its sorted place. An existing array inserts low in order unless it is there; at 4,096 values it turns into a bitmap first. A bitmap sets the bit and counts it only if it was 0. Runs turn back into an array or a bitmap, then add.
3. **`remove(x)`:** an array removes low only if it is there; a bitmap clears the bit and, at 4,096 values, turns into an array. If the container is now empty, its key is removed.
4. **`and`, `or`, `andNot`:** walk both key lists in order, like a merge. A key in one only is kept by `or` (and by `andNot` from the left), dropped by `and`. A key in both combines the containers:
   - **bitmap and bitmap:** word by word, then count; 4,096 or fewer values become an array;
   - **array and anything:** keep the array's values that the other contains;
   - **array or array:** merge; more than 4,096 values become a bitmap;
   - **bitmap or anything:** copy the bitmap and set the other's bits;
   - **andNot:** an array keeps the values the other lacks; a bitmap clears the other's bits, then counts.
   - An empty result chunk is not added.
5. **`rank(x)`:** add the cardinalities of the chunks below x's key, plus the container's rank of low.
6. **`runOptimize()`:** for each container, count its runs; if 2 + 4 × runs is smaller than its current payload, store the runs.

## 5. APIs
> **In one line:** a small set API plus the operations bitmaps are for.
>
> **Picture:** the box office window.

- **Caller:** `add`, `addRange`, `remove`, `contains`, `cardinality`, `rank`, `forEach` (unsigned values as `long`), `Roaring.merge(a, b, op)` for `and` (0), `or` (1) and `andNot` (2), `runOptimize`.
- **For checks:** `check()`, `kinds()`, `bytes()`.
- **In libraries, as I know them:** RoaringBitmap for Java (`org.roaringbitmap.RoaringBitmap`, also `Roaring64NavigableMap` for 64-bit values, and immutable versions that read memory-mapped files), CRoaring in C, and ports for Go, Rust and others; they share a portable serialization format. The JDK has only `BitSet`.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the usher's rules, each written after a mix-up.

1. **An array add checks whether the value is there.** Without it, re-adding a value stores it twice: cardinality 5,002 instead of 5,001 in test 3 (1 test, 798 of 2,000 random runs).
2. **An array turns into a bitmap at its 4,097th value.** Without it, arrays grow past 4,096 values: larger than a bitmap, and every add shifts thousands of values (2 tests, 353 runs).
3. **An array removes only a value that is there.** Removing at the insertion point deleted 5 when asked to remove 4 (2 tests, 1,003 runs).
4. **A bitmap counts a bit only if it was 0.** Counting every add made the cardinality wrong after a duplicate (1 test, 215 runs).
5. **A bitmap turns back into an array at 4,096 values.** Without it, a bitmap of 4,052 values costs 8,192 bytes instead of 8,104, and the shape depends on history (1 test, 24 runs, the rarest: most runs never shrink a bitmap that far).
6. **A run includes its last value:** `x − start <= len`, since `len` is the length minus one. With `<`, the last value of every run was missing: 65,535 and 99,999 in test 10 (1 test, 116 runs).
7. **An `and` of two bitmaps can be an array.** Two bitmaps of 10,000 values overlapping in 1,000 must give an array; keeping a bitmap breaks the 4,096 rule (test 8, 7 runs).
8. **An `or` of two arrays can be a bitmap.** 3,000 even and 3,000 odd values make 6,000: a bitmap (test 9, 82 runs).
9. **Runs only where they are smaller.** Turning every container into runs made 1,000 scattered values take 4,002 bytes instead of 2,000 (test 10, 1,284 runs).
10. **Keys compare as unsigned.** Comparing them as signed `short`s put the key of −1 (0xFFFF) before 0, so the binary search looked in the wrong half and iteration came out in the wrong order (3 tests, 1,551 runs).
11. **An empty container is removed.** Keeping it leaves the cardinality right but the directory wrong: two containers instead of one in test 7 (2 tests, 1,106 runs).
12. **Rank counts only the values at or below x in x's own chunk.** In {10, 20, 70,000, −5}, counting the whole chunk gave 2 for `rank(9)` instead of 0 and 3 for `rank(69_999)` instead of 2 (test 11, 647 runs).
- **Harmless:** writing the bit mask as `1L << x` without `& 63` (Java uses only the low 6 bits of a `long` shift count, JLS 15.19), searching the keys one by one instead of by binary search (slower, the same answers), and walking the second array instead of the first in an `and` of two arrays. Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the containers, the bitmap, the planted bugs, the tests, the model check and the experiments, in one file.
>
> **Picture:** the usher's cards, the rule book and the auditor in one binder.

```java
import java.util.*;
import java.util.function.*;

public class RoaringLab {                                                        // a roaring bitmap: a set of 32-bit integers kept as 65,536-value chunks, each an array, a bitmap or runs
    static String BUG = "";                                                      // the planted bug for a mutant run ("" = the real design); set before the parallel runs start, which publishes it to them
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final int MAX_ARRAY = 4_096;                                          // 4,096 chars = 8,192 bytes = the size of a bitmap container

    // ---------------------------------------------------------------- containers: the low 16 bits of the values in one chunk
    static abstract class C {
        abstract int card();
        abstract boolean contains(char x);
        abstract C add(char x);                                                  // returns the container to keep (it may change kind)
        abstract C remove(char x);
        abstract int rank(char x);                                               // how many values are <= x
        abstract void forEach(IntConsumer f);                                    // ascending
        abstract String kind();
        abstract int bytes();                                                    // payload in the serialized format: 2 a value, 8,192, or 2 + 4 a run
    }
    static final class ArrayC extends C {
        char[] v; int n;
        ArrayC(char[] v, int n) { this.v = v; this.n = n; }
        int card() { return n; }
        boolean contains(char x) { return Arrays.binarySearch(v, 0, n, x) >= 0; }
        C add(char x) {
            int i = Arrays.binarySearch(v, 0, n, x);
            if (i >= 0 && !bug("array add doesn't check for a value already there")) return this;
            int at = i >= 0 ? i : -i - 1;
            if (n == MAX_ARRAY && !bug("an array never turns into a bitmap")) return toBitmap(this).add(x);
            if (n == v.length) v = Arrays.copyOf(v, Math.max(4, n * 2));
            System.arraycopy(v, at, v, at + 1, n - at); v[at] = x; n++; return this;
        }
        C remove(char x) {
            int i = Arrays.binarySearch(v, 0, n, x);
            if (i < 0) { if (!bug("array remove deletes the neighbour when the value is absent") || -i - 1 >= n) return this; i = -i - 1; }
            System.arraycopy(v, i + 1, v, i, n - i - 1); n--; return this;
        }
        int rank(char x) { int i = Arrays.binarySearch(v, 0, n, x); return i >= 0 ? i + 1 : -i - 1; }
        void forEach(IntConsumer f) { for (int i = 0; i < n; i++) f.accept(v[i]); }
        String kind() { return "array"; }
        int bytes() { return 2 * n; }
    }
    static final class BitmapC extends C {
        final long[] w; int card;
        BitmapC(long[] w, int card) { this.w = w; this.card = card; }
        static long bit(char x) { return bug("the bit mask is 1L << x, without & 63") ? 1L << x : 1L << (x & 63); }   // Java masks a long shift to 6 bits anyway
        int card() { return card; }
        boolean contains(char x) { return (w[x >>> 6] & bit(x)) != 0; }
        C add(char x) { long m = bit(x); if ((w[x >>> 6] & m) == 0 || bug("bitmap add counts a bit that was already set")) card++; w[x >>> 6] |= m; return this; }
        C remove(char x) {
            long m = bit(x); if ((w[x >>> 6] & m) == 0) return this;
            w[x >>> 6] &= ~m; card--;
            return card <= MAX_ARRAY && !bug("a bitmap never turns back into an array") ? toArray(this) : this;
        }
        int rank(char x) { int r = 0, k = x >>> 6; for (int i = 0; i < k; i++) r += Long.bitCount(w[i]); return r + Long.bitCount(w[k] & (-1L >>> (63 - (x & 63)))); }
        void forEach(IntConsumer f) { for (int i = 0; i < 1024; i++) { long x = w[i]; while (x != 0) { f.accept(i * 64 + Long.numberOfTrailingZeros(x)); x &= x - 1; } } }
        String kind() { return "bitmap"; }
        int bytes() { return 8_192; }
    }
    static final class RunC extends C {                                          // runs [start, start + len], sorted, not touching; made only by runOptimize
        final char[] start, len; final int runs, card;
        RunC(char[] start, char[] len, int runs) { this.start = start; this.len = len; this.runs = runs; int c = 0; for (int i = 0; i < runs; i++) c += len[i] + 1; card = c; }
        int card() { return card; }
        int find(char x) { int lo = 0, hi = runs - 1, f = -1; while (lo <= hi) { int m = (lo + hi) >>> 1; if (start[m] <= x) { f = m; lo = m + 1; } else hi = m - 1; } return f; }   // the last run starting at or before x
        boolean contains(char x) { int i = find(x); return i >= 0 && (bug("a run's last value counts as outside it") ? x - start[i] < len[i] : x - start[i] <= len[i]); }
        C add(char x) { return contains(x) ? this : basic().add(x); }             // a change first turns runs back into an array or a bitmap
        C remove(char x) { return contains(x) ? basic().remove(x) : this; }
        int rank(char x) { int r = 0; for (int i = 0; i < runs && start[i] <= x; i++) r += Math.min(len[i], x - start[i]) + 1; return r; }
        void forEach(IntConsumer f) { for (int i = 0; i < runs; i++) for (int k = 0; k <= len[i]; k++) f.accept(start[i] + k); }
        String kind() { return "run"; }
        int bytes() { return 2 + 4 * runs; }
        C basic() { ArrayC a = new ArrayC(new char[Math.max(4, card)], 0); BitmapC b = card > MAX_ARRAY ? new BitmapC(new long[1024], 0) : null; C c = b != null ? b : a; forEach(v -> c.add((char) v)); return c; }
    }
    static BitmapC toBitmap(ArrayC a) { BitmapC b = new BitmapC(new long[1024], 0); for (int i = 0; i < a.n; i++) b.add(a.v[i]); return b; }
    static ArrayC toArray(BitmapC b) { char[] v = new char[Math.max(4, b.card)]; int[] n = {0}; b.forEach(x -> v[n[0]++] = (char) x); return new ArrayC(v, n[0]); }
    static C basic(C c) { return c instanceof RunC r ? r.basic() : c; }
    static C copy(C c) { if (c instanceof ArrayC a) return new ArrayC(Arrays.copyOf(a.v, Math.max(4, a.n)), a.n); if (c instanceof BitmapC b) return new BitmapC(b.w.clone(), b.card); return c; }   // runs are never changed in place
    static C fromWords(long[] w) { int c = 0; for (long x : w) c += Long.bitCount(x); BitmapC b = new BitmapC(w, c); return c <= MAX_ARRAY ? toArray(b) : b; }

    static C and(C x, C y) {
        x = basic(x); y = basic(y);
        if (x instanceof BitmapC a && y instanceof BitmapC b) {
            long[] w = new long[1024]; for (int i = 0; i < 1024; i++) w[i] = a.w[i] & b.w[i];
            if (bug("and of two bitmaps keeps a bitmap with 4,096 or fewer values")) { int c = 0; for (long q : w) c += Long.bitCount(q); return new BitmapC(w, c); }
            return fromWords(w);
        }
        ArrayC a = (ArrayC) (x instanceof ArrayC && !(bug("and walks the second array when both are arrays") && y instanceof ArrayC) ? x : y); C o = a == x ? y : x;    // walk the array, test the other
        char[] v = new char[Math.max(4, a.n)]; int n = 0; for (int i = 0; i < a.n; i++) if (o.contains(a.v[i])) v[n++] = a.v[i];
        return new ArrayC(v, n);
    }
    static C or(C x, C y) {
        x = basic(x); y = basic(y);
        if (x instanceof ArrayC a && y instanceof ArrayC b) {                      // merge two sorted arrays
            char[] v = new char[a.n + b.n]; int i = 0, j = 0, n = 0;
            while (i < a.n || j < b.n) { if (j >= b.n || (i < a.n && a.v[i] < b.v[j])) v[n++] = a.v[i++]; else if (i >= a.n || b.v[j] < a.v[i]) v[n++] = b.v[j++]; else { v[n++] = a.v[i++]; j++; } }
            ArrayC r = new ArrayC(v, n);
            return n > MAX_ARRAY && !bug("or of two arrays keeps an array above 4,096 values") ? toBitmap(r) : r;
        }
        BitmapC b = (BitmapC) copy(x instanceof BitmapC ? x : y); C o = x instanceof BitmapC ? y : x;
        if (o instanceof BitmapC ob) { for (int i = 0; i < 1024; i++) b.w[i] |= ob.w[i]; int c = 0; for (long q : b.w) c += Long.bitCount(q); b.card = c; }
        else o.forEach(v -> b.add((char) v));
        return b;
    }
    static C andNot(C x, C y) {
        x = basic(x); y = basic(y);
        if (x instanceof ArrayC a) { char[] v = new char[Math.max(4, a.n)]; int n = 0; for (int i = 0; i < a.n; i++) if (!y.contains(a.v[i])) v[n++] = a.v[i]; return new ArrayC(v, n); }
        BitmapC a = (BitmapC) x; long[] w = a.w.clone();
        if (y instanceof BitmapC b) for (int i = 0; i < 1024; i++) w[i] &= ~b.w[i]; else y.forEach(v -> w[v >>> 6] &= ~(1L << (v & 63)));
        return fromWords(w);
    }
    static C runOptimize(C c) {                                                  // keep whichever of array or bitmap, and runs, is smaller
        if (c instanceof RunC) return c;
        int[] runs = {0}, prev = {-2}; c.forEach(v -> { if (v != prev[0] + 1) runs[0]++; prev[0] = v; });
        if (2 + 4 * runs[0] >= c.bytes() && !bug("runOptimize turns every container into runs")) return c;
        char[] st = new char[runs[0]], ln = new char[runs[0]]; int[] k = {-1}; prev[0] = -2;
        c.forEach(v -> { if (v != prev[0] + 1) { k[0]++; st[k[0]] = (char) v; } else ln[k[0]]++; prev[0] = v; });
        return new RunC(st, ln, runs[0]);
    }

    // ---------------------------------------------------------------- the bitmap: sorted 16-bit keys (unsigned) and their containers
    static final class Roaring {
        char[] keys = new char[4]; C[] cs = new C[4]; int size;
        static int cmp(char a, char b) { return bug("keys are compared as signed 16-bit numbers") ? Short.compare((short) a, (short) b) : Character.compare(a, b); }
        int find(char k) {                                                       // binary search; -(insertion point) - 1 when absent
            if (bug("keys are searched one by one")) { for (int i = 0; i < size; i++) { int c = cmp(keys[i], k); if (c == 0) return i; if (c > 0) return -i - 1; } return -size - 1; }
            int lo = 0, hi = size - 1; while (lo <= hi) { int m = (lo + hi) >>> 1, c = cmp(keys[m], k); if (c < 0) lo = m + 1; else if (c > 0) hi = m - 1; else return m; } return -lo - 1;
        }
        void insertAt(int i, char k, C c) {
            if (size == keys.length) { keys = Arrays.copyOf(keys, size * 2); cs = Arrays.copyOf(cs, size * 2); }
            System.arraycopy(keys, i, keys, i + 1, size - i); System.arraycopy(cs, i, cs, i + 1, size - i); keys[i] = k; cs[i] = c; size++;
        }
        void removeAt(int i) { System.arraycopy(keys, i + 1, keys, i, size - i - 1); System.arraycopy(cs, i + 1, cs, i, size - i - 1); size--; cs[size] = null; }
        void append(char k, C c) { if (c.card() > 0 || bug("an empty container stays in the bitmap")) insertAt(size, k, c); }
        boolean contains(int x) { int i = find((char) (x >>> 16)); return i >= 0 && cs[i].contains((char) x); }
        void add(int x) { char hi = (char) (x >>> 16); int i = find(hi); if (i >= 0) cs[i] = cs[i].add((char) x); else insertAt(-i - 1, hi, new ArrayC(new char[4], 0).add((char) x)); }
        void addRange(int from, int count) { for (int k = 0; k < count; k++) add(from + k); }
        void remove(int x) {
            int i = find((char) (x >>> 16)); if (i < 0) return;
            C c = cs[i].remove((char) x);
            if (c.card() == 0 && !bug("an empty container stays in the bitmap")) removeAt(i); else cs[i] = c;
        }
        long cardinality() { long s = 0; for (int i = 0; i < size; i++) s += cs[i].card(); return s; }
        long rank(int x) {                                                       // how many values are <= x, in unsigned order
            char hi = (char) (x >>> 16); long r = 0;
            for (int i = 0; i < size && cmp(keys[i], hi) <= 0; i++) r += keys[i] == hi && !bug("rank counts the whole container of x") ? cs[i].rank((char) x) : cs[i].card();
            return r;
        }
        void forEach(LongConsumer f) { for (int i = 0; i < size; i++) { long base = (long) keys[i] << 16; cs[i].forEach(v -> f.accept(base | v)); } }   // unsigned values, ascending
        void runOptimize() { for (int i = 0; i < size; i++) cs[i] = RoaringLab.runOptimize(cs[i]); }
        static Roaring merge(Roaring a, Roaring b, int op) {                    // 0 and, 1 or, 2 andNot; walks both key lists in order
            Roaring r = new Roaring(); int i = 0, j = 0;
            while (i < a.size || j < b.size) {
                int c = i >= a.size ? 1 : j >= b.size ? -1 : cmp(a.keys[i], b.keys[j]);
                if (c < 0) { if (op != 0) r.append(a.keys[i], copy(a.cs[i])); i++; }
                else if (c > 0) { if (op == 1) r.append(b.keys[j], copy(b.cs[j])); j++; }
                else { r.append(a.keys[i], op == 0 ? and(a.cs[i], b.cs[j]) : op == 1 ? or(a.cs[i], b.cs[j]) : andNot(a.cs[i], b.cs[j])); i++; j++; }
            }
            return r;
        }
        int bytes() { int s = 0; for (int i = 0; i < size; i++) s += 4 + cs[i].bytes(); return s; }   // 2-byte key + 2-byte count a container, plus the payloads
        String kinds() { int a = 0, b = 0, r = 0; for (int i = 0; i < size; i++) switch (cs[i].kind()) { case "array" -> a++; case "bitmap" -> b++; default -> r++; } return size + " containers (" + a + " array, " + b + " bitmap, " + r + " run)"; }
        String check() {                                                         // the invariants that make the shape canonical
            for (int i = 0; i < size; i++) {
                if (i > 0 && keys[i - 1] >= keys[i]) return "keys out of order at " + i;
                C c = cs[i]; if (c.card() == 0) return "empty container " + (int) keys[i];
                if (c instanceof ArrayC a) { if (a.n > MAX_ARRAY) return "array of " + a.n; for (int k = 1; k < a.n; k++) if (a.v[k - 1] >= a.v[k]) return "array not strictly sorted in " + (int) keys[i]; }
                if (c instanceof BitmapC b) { int t = 0; for (long q : b.w) t += Long.bitCount(q); if (t != b.card) return "bitmap count " + b.card + " vs " + t; if (t <= MAX_ARRAY) return "bitmap of " + t; }
                if (c instanceof RunC r) { for (int k = 1; k < r.runs; k++) if (r.start[k] <= r.start[k - 1] + r.len[k - 1] + 1) return "runs touch in " + (int) keys[i]; if (r.bytes() >= (r.card > MAX_ARRAY ? 8_192 : 2 * r.card)) return "runs not smaller in " + (int) keys[i]; }
            }
            return null;
        }
    }
    static List<Long> list(Roaring r) { List<Long> l = new ArrayList<>(); r.forEach(l::add); return l; }
    static long u(int x) { return x & 0xFFFF_FFFFL; }

    // ---------------------------------------------------------------- tests
    static final String[] MUTANTS = { "array add doesn't check for a value already there", "an array never turns into a bitmap", "array remove deletes the neighbour when the value is absent",
        "bitmap add counts a bit that was already set", "a bitmap never turns back into an array", "a run's last value counts as outside it", "and of two bitmaps keeps a bitmap with 4,096 or fewer values",
        "or of two arrays keeps an array above 4,096 values", "runOptimize turns every container into runs", "keys are compared as signed 16-bit numbers", "an empty container stays in the bitmap", "rank counts the whole container of x" };
    static final String[] HARMLESS = { "the bit mask is 1L << x, without & 63", "keys are searched one by one", "and walks the second array when both are arrays" };
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); }
        if (got == null) passed++; else failed++; if (!quiet) System.out.println("  " + (got == null ? "PASS " : "FAIL ") + name + (got == null ? "" : "  got: " + got));
    }
    static String ok(Roaring r) { return r.check(); }
    static void suite() {
        test("1. empty: cardinality 0, contains false, remove and rank fine", () -> { Roaring r = new Roaring(); r.remove(7); return r.cardinality() == 0 && !r.contains(7) && r.rank(-1) == 0 && list(r).isEmpty() && r.size == 0 ? null : "wrong"; });
        test("2. values across chunks, iterated in unsigned order", () -> { Roaring r = new Roaring(); for (int x : new int[] { -1, 65_536, Integer.MAX_VALUE, 0, 65_535, Integer.MIN_VALUE }) r.add(x);
            List<Long> want = List.of(0L, 65_535L, 65_536L, 2_147_483_647L, 2_147_483_648L, 4_294_967_295L);
            return list(r).equals(want) && r.contains(-1) && r.contains(Integer.MIN_VALUE) && !r.contains(1) && ok(r) == null ? null : list(r) + " " + ok(r); });
        test("3. adding a value twice keeps one, in an array and in a bitmap", () -> { Roaring r = new Roaring(); r.add(5); r.add(5); r.addRange(100_000, 5_000); r.add(100_123);
            return r.cardinality() == 5_001 && ok(r) == null ? null : "cardinality " + r.cardinality() + " " + ok(r); });
        test("4. the 4,097th value turns an array into a bitmap", () -> { Roaring r = new Roaring(); r.addRange(0, 4_096); String k1 = r.cs[0].kind(); r.add(10_000); String k2 = r.cs[0].kind();
            return k1.equals("array") && k2.equals("bitmap") && r.cardinality() == 4_097 && r.contains(10_000) && ok(r) == null ? null : k1 + " then " + k2 + " " + ok(r); });
        test("5. dropping back to 4,096 values turns a bitmap into an array", () -> { Roaring r = new Roaring(); r.addRange(0, 4_097); r.remove(17); r.remove(17);
            return r.cs[0].kind().equals("array") && r.cardinality() == 4_096 && !r.contains(17) && r.contains(18) && ok(r) == null ? null : r.cs[0].kind() + " " + r.cardinality(); });
        test("6. removing an absent value changes nothing", () -> { Roaring r = new Roaring(); for (int x : new int[] { 1, 3, 5 }) r.add(x); r.remove(4); r.remove(9);
            return list(r).equals(List.of(1L, 3L, 5L)) ? null : list(r).toString(); });
        test("7. removing a chunk's last value removes its container", () -> { Roaring r = new Roaring(); r.add(70_000); r.add(5); r.remove(70_000);
            return r.size == 1 && r.rank(-1) == 1 && ok(r) == null ? null : r.size + " containers " + ok(r); });
        test("8. and of two bitmaps with a small overlap is an array", () -> { Roaring a = new Roaring(), b = new Roaring(); a.addRange(0, 10_000); b.addRange(9_000, 10_000); Roaring c = Roaring.merge(a, b, 0);
            return c.cardinality() == 1_000 && c.cs[0].kind().equals("array") && c.contains(9_999) && !c.contains(10_000) && ok(c) == null ? null : c.kinds() + " " + c.cardinality(); });
        test("9. or of two 3,000-value arrays with 6,000 values is a bitmap", () -> { Roaring a = new Roaring(), b = new Roaring(); for (int i = 0; i < 3_000; i++) { a.add(2 * i); b.add(2 * i + 1); } Roaring c = Roaring.merge(a, b, 1);
            return c.cardinality() == 6_000 && c.cs[0].kind().equals("bitmap") && ok(c) == null ? null : c.kinds() + " " + c.cardinality() + " " + ok(c); });
        test("10. runOptimize: 100,000 consecutive values become 2 run containers; scattered values stay arrays", () -> { Roaring r = new Roaring(); r.addRange(0, 100_000); r.runOptimize();
            Roaring s = new Roaring(); for (int i = 0; i < 1_000; i++) s.add(i * 37); s.runOptimize();
            boolean in = r.contains(0) && r.contains(65_535) && r.contains(65_536) && r.contains(99_999) && !r.contains(100_000);
            return in && r.kinds().contains("2 run") && r.cardinality() == 100_000 && r.rank(65_535) == 65_536 && s.kinds().contains("1 array") && ok(r) == null && ok(s) == null ? null : r.kinds() + " / " + s.kinds() + " contains " + in + " " + ok(r) + " " + ok(s); });
        test("11. rank counts the values at or below x, in unsigned order", () -> { Roaring r = new Roaring(); for (int x : new int[] { 10, 20, 70_000, -5 }) r.add(x);
            long[] got = { r.rank(9), r.rank(20), r.rank(69_999), r.rank(70_000), r.rank(-6), r.rank(-1) }; return Arrays.equals(got, new long[] { 0, 2, 2, 3, 3, 4 }) ? null : Arrays.toString(got); });
        test("12. andNot: a bitmap minus most of it is an array; emptied chunks disappear", () -> { Roaring a = new Roaring(), b = new Roaring(); a.addRange(0, 8_000); a.add(200_000); b.addRange(0, 7_000); b.add(200_000);
            Roaring c = Roaring.merge(a, b, 2); return c.cardinality() == 1_000 && c.size == 1 && c.cs[0].kind().equals("array") && ok(c) == null ? null : c.kinds() + " " + c.cardinality() + " " + ok(c); });
    }
    static int failsOf(String mutant) { BUG = mutant; quiet = true; int f0 = failed, p0 = passed; suite(); int f = failed - f0; failed = f0; passed = p0; quiet = false; BUG = ""; return f; }

    // ---------------------------------------------------------------- random runs against a model (a TreeSet of unsigned values)
    static int draw(SplittableRandom r, int mode, int[] base) {
        return switch (mode) {
            case 0 -> r.nextInt();                                               // anywhere in 32 bits
            case 1 -> base[r.nextInt(base.length)] + r.nextInt(6_000);           // dense near a few chunk starts: crosses 4,096 back and forth
            case 2 -> base[r.nextInt(base.length)] + 65_536 - 3_000 + r.nextInt(6_000);   // across a chunk boundary
            default -> (r.nextBoolean() ? 0x8000_0000 : 0xFFFF_0000) + r.nextInt(70_000);   // keys at and above 0x8000: negative ints
        };
    }
    static String randomRun(long seed, long[] stats) {                          // stats: steps, adds, removes, set operations
        SplittableRandom r = new SplittableRandom(seed); int mode = r.nextInt(4); int[] base = { 0, 65_536 * (1 + r.nextInt(5)), 0x7FFF_0000 + r.nextInt(2) * 65_536, -65_536 * (1 + r.nextInt(3)) };
        Roaring m = new Roaring(), o = new Roaring(); TreeSet<Long> model = new TreeSet<>(), om = new TreeSet<>();
        int steps = 1 + r.nextInt(60);
        for (int s = 0; s < steps; s++) {
            double q = r.nextDouble(); stats[0]++;
            if (q < 0.35) { int x = draw(r, mode, base); m.add(x); model.add(u(x)); stats[1]++; }
            else if (q < 0.50) { int x = draw(r, mode, base), n = 1 + r.nextInt(3_000); m.addRange(x, n); for (int k = 0; k < n; k++) model.add(u(x + k)); stats[1] += n; }
            else if (q < 0.75) { int x = draw(r, mode, base); Long near = model.ceiling(u(x)); if (r.nextInt(3) == 0 && near != null) x = (int) (long) near;   // often a value that is there
                int n = 1 + r.nextInt(r.nextBoolean() ? 1 : 1_000); for (int k = 0; k < n; k++) { m.remove(x + k); model.remove(u(x + k)); } stats[2] += n; }
            else if (q < 0.85) { int x = draw(r, mode, base), n = 1 + r.nextInt(2_500); o.addRange(x, n); for (int k = 0; k < n; k++) om.add(u(x + k)); }
            else if (q < 0.92) { m.runOptimize(); }
            else {                                                               // a set operation with the other bitmap; the result replaces m
                int op = r.nextInt(3); Roaring res = Roaring.merge(m, o, op); TreeSet<Long> mr = new TreeSet<>(model);
                if (op == 0) mr.retainAll(om); else if (op == 1) mr.addAll(om); else mr.removeAll(om);
                m = res; model = mr; stats[3]++;
            }
            if (m.cardinality() != model.size()) return "step " + s + ": cardinality " + m.cardinality() + " vs " + model.size();
            String bad = m.check(); if (bad != null) return "step " + s + ": " + bad;
            for (int t = 0; t < 4; t++) { int x = draw(r, mode, base); if (m.contains(x) != model.contains(u(x))) return "step " + s + ": contains " + u(x); }
            if (!model.isEmpty() && r.nextInt(4) == 0) { long x = Math.min(0xFFFF_FFFFL, model.first() + (long) r.nextInt(70_000)); if (m.rank((int) x) != model.headSet(x, true).size()) return "step " + s + ": rank " + x; }   // a quarter of the steps: headSet().size() walks the set
        }
        List<Long> got = list(m); if (!got.equals(new ArrayList<>(model))) return "end: iteration differs";
        return null;
    }
    static String[] runs(long[][] st) {                                         // the 2,000 seeds in parallel; each run is independent and writes only its own slot
        String[] res = new String[2_001]; java.util.stream.IntStream.rangeClosed(1, 2_000).parallel().forEach(sd -> res[sd] = randomRun(sd, st[sd])); return res;
    }

    // ---------------------------------------------------------------- experiments: what the containers cost
    static Roaring fill(SplittableRandom r, int bound) { Roaring x = new Roaring(); for (int n = 0; n < 1_000_000; ) { int v = bound == 0 ? r.nextInt() : r.nextInt(bound); if (!x.contains(v)) { x.add(v); n++; } } return x; }   // 1,000,000 distinct values
    static void experiments() {
        SplittableRandom r = new SplittableRandom(821);
        System.out.println("1,000,000 values, three shapes (payload bytes as in the serialized format; a sorted int[] is 4,000,000 bytes):");
        Roaring sparse = fill(r, 0);
        Roaring dense = fill(r, 1 << 21);
        Roaring cons = new Roaring(); cons.addRange(1_000_000_000, 1_000_000);
        for (Object[] row : new Object[][] { { "random over all 2^32", sparse }, { "random in [0, 2^21)", dense }, { "consecutive from 10^9", cons } }) {
            Roaring x = (Roaring) row[1]; int before = x.bytes(); String k1 = x.kinds(); x.runOptimize();
            System.out.printf("  %-22s %s: %,d bytes (%.2f a value); after runOptimize %s: %,d bytes%n", row[0], k1, before, before / 1e6, x.kinds(), x.bytes());
        }
        System.out.printf("  a java.util.BitSet holding values up to 2^21 needs %,d bytes; up to 2^31, %,d bytes, and it can't hold negative ints%n", (1L << 21) / 8, (1L << 31) / 8);
        System.out.println("one chunk, payload bytes as its cardinality grows (an array costs 2 a value, a bitmap 8,192 whatever it holds):");
        StringBuilder sb = new StringBuilder("  ");
        for (int n : new int[] { 1, 1_000, 4_096, 4_097, 10_000, 65_536 }) { Roaring c = new Roaring(); for (int i = 0; i < n; i++) c.add((int) ((long) i * 65_536 / n)); sb.append(String.format("%,d: %s %,d  ", n, c.cs[0].kind(), c.cs[0].bytes())); }
        System.out.println(sb.toString().stripTrailing());
        Roaring d2 = fill(r, 1 << 21);
        BitSet b1 = new BitSet(), b2 = new BitSet(); dense.forEach(v -> b1.set((int) v)); d2.forEach(v -> b2.set((int) v)); BitSet bb = (BitSet) b1.clone(); bb.and(b2);
        Roaring and = Roaring.merge(dense, d2, 0), or = Roaring.merge(dense, d2, 1), not = Roaring.merge(dense, d2, 2);
        BitSet bo = (BitSet) b1.clone(); bo.or(b2); BitSet bn = (BitSet) b1.clone(); bn.andNot(b2);
        System.out.printf("two dense sets of 1,000,000 in [0, 2^21) (the first after runOptimize, which kept its bitmaps): and %,d, or %,d, andNot %,d values; BitSet gives %,d, %,d, %,d; and is %s%n",
            and.cardinality(), or.cardinality(), not.cardinality(), bb.cardinality(), bo.cardinality(), bn.cardinality(), and.kinds());
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) {
            int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][4]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd + ": " + res[sd]; }
            System.out.printf("  %-62s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][4]; String[] res = runs(st); long[] stats = new long[4]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 4; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (4 value shapes; 1-60 steps of adds, ranges, removes, runOptimize, and/or/andNot): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (values added %,d, removed %,d, set operations %,d)%n", stats[0], stats[1], stats[2], stats[3]);
        System.out.println("variants that look like bugs but never broke a test or a random run:");
        for (String mu : HARMLESS) { int fails = failsOf(mu); BUG = mu; String[] hr = runs(new long[2_001][4]); BUG = ""; int bad = 0; for (int sd = 1; sd <= 2_000; sd++) if (hr[sd] != null) bad++;
            System.out.printf("  %-62s %d failing tests, fails %d of 2,000%n", mu, fails, bad); }
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. empty: cardinality 0, contains false, remove and rank fine
  PASS 2. values across chunks, iterated in unsigned order
  PASS 3. adding a value twice keeps one, in an array and in a bitmap
  PASS 4. the 4,097th value turns an array into a bitmap
  PASS 5. dropping back to 4,096 values turns a bitmap into an array
  PASS 6. removing an absent value changes nothing
  PASS 7. removing a chunk's last value removes its container
  PASS 8. and of two bitmaps with a small overlap is an array
  PASS 9. or of two 3,000-value arrays with 6,000 values is a bitmap
  PASS 10. runOptimize: 100,000 consecutive values become 2 run containers; scattered values stay arrays
  PASS 11. rank counts the values at or below x, in unsigned order
  PASS 12. andNot: a bitmap minus most of it is an array; emptied chunks disappear
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  array add doesn't check for a value already there              killed by 1 test  | random runs: fails   798 of 2,000; first: seed 1: step 6: cardinality 4064 vs 4063
  an array never turns into a bitmap                             killed by 2 tests | random runs: fails   353 of 2,000; first: seed 1: step 13: array of 4892
  array remove deletes the neighbour when the value is absent    killed by 2 tests | random runs: fails 1,003 of 2,000; first: seed 1: step 23: cardinality 7807 vs 7808
  bitmap add counts a bit that was already set                   killed by 1 test  | random runs: fails   215 of 2,000; first: seed 1: step 17: cardinality 7810 vs 7809
  a bitmap never turns back into an array                        killed by 1 test  | random runs: fails    24 of 2,000; first: seed 260: step 29: bitmap of 4052
  a run's last value counts as outside it                        killed by 1 test  | random runs: fails   116 of 2,000; first: seed 4: step 36: cardinality 4283 vs 4282
  and of two bitmaps keeps a bitmap with 4,096 or fewer values   killed by 1 test  | random runs: fails     7 of 2,000; first: seed 243: step 40: bitmap of 1592
  or of two arrays keeps an array above 4,096 values             killed by 1 test  | random runs: fails    82 of 2,000; first: seed 1: step 36: array of 4969
  runOptimize turns every container into runs                    killed by 1 test  | random runs: fails 1,284 of 2,000; first: seed 3: step 18: runs not smaller in 0
  keys are compared as signed 16-bit numbers                     killed by 3 tests | random runs: fails 1,551 of 2,000; first: seed 1: step 15: keys out of order at 1
  an empty container stays in the bitmap                         killed by 2 tests | random runs: fails 1,106 of 2,000; first: seed 1: step 18: empty container 65534
  rank counts the whole container of x                           killed by 1 test  | random runs: fails   647 of 2,000; first: seed 1: step 33: rank 3022
  12/12 mutants killed
random runs (4 value shapes; 1-60 steps of adds, ranges, removes, runOptimize, and/or/andNot): real design fails 0 of 2,000
  steps 60,296 (values added 13,677,564, removed 3,809,393, set operations 4,851)
variants that look like bugs but never broke a test or a random run:
  the bit mask is 1L << x, without & 63                          0 failing tests, fails 0 of 2,000
  keys are searched one by one                                   0 failing tests, fails 0 of 2,000
  and walks the second array when both are arrays                0 failing tests, fails 0 of 2,000
1,000,000 values, three shapes (payload bytes as in the serialized format; a sorted int[] is 4,000,000 bytes):
  random over all 2^32   65536 containers (65536 array, 0 bitmap, 0 run): 2,262,144 bytes (2.26 a value); after runOptimize 65536 containers (65536 array, 0 bitmap, 0 run): 2,262,144 bytes
  random in [0, 2^21)    32 containers (0 array, 32 bitmap, 0 run): 262,272 bytes (0.26 a value); after runOptimize 32 containers (0 array, 32 bitmap, 0 run): 262,272 bytes
  consecutive from 10^9  17 containers (1 array, 16 bitmap, 0 run): 137,412 bytes (0.14 a value); after runOptimize 17 containers (0 array, 0 bitmap, 17 run): 170 bytes
  a java.util.BitSet holding values up to 2^21 needs 262,144 bytes; up to 2^31, 268,435,456 bytes, and it can't hold negative ints
one chunk, payload bytes as its cardinality grows (an array costs 2 a value, a bitmap 8,192 whatever it holds):
  1: array 2  1,000: array 2,000  4,096: array 8,192  4,097: bitmap 8,192  10,000: bitmap 8,192  65,536: bitmap 8,192
two dense sets of 1,000,000 in [0, 2^21) (the first after runOptimize, which kept its bitmaps): and 476,990, or 1,523,010, andNot 523,010 values; BitSet gives 476,990, 1,523,010, 523,010; and is 32 containers (0 array, 32 bitmap, 0 run)
```

- **Sparse values:** 1,000,000 random values over all 2^32 fell into all 65,536 chunks, about 15 a chunk, so every container is a small array: 2 bytes a value plus 4 a chunk, 2.26 bytes a value. Runs don't help scattered values.
- **Dense values:** 1,000,000 random values in [0, 2^21) are about 31,250 a chunk in 32 chunks: 32 bitmaps, 0.26 bytes a value, the same as a `BitSet` of 2^21 bits (262,144 bytes) plus 128 bytes of keys and counts.
- **Runs:** 1,000,000 consecutive values from 10^9 cover parts of 17 chunks (16 bitmaps and a last array of 3,136 values, 137,412 bytes); as runs, 17 runs of 4 bytes plus 6 a container: 170 bytes.
- **Why 4,096:** an array costs 2 bytes a value and a bitmap 8,192 bytes, so they cost the same at 4,096 values; the row "4,096: array 8,192  4,097: bitmap 8,192" is the switch.
- **A `BitSet` can't do the sparse case:** values up to 2^31 would need 268,435,456 bytes, and it has no negative indices.

## 8. How the built-in pieces work inside
> **In one line:** popcount, trailing zeros, unsigned shifts, `char` as an unsigned 16-bit number, and binary search.
>
> **Picture:** the usher's tools: a counter that counts the sold marks on a strip in one go, and a finger that jumps to the first mark.

- **`Long.bitCount`:** the number of 1 bits in a word; as I know HotSpot, it compiles to the CPU's `popcnt`, so counting a bitmap's 65,536 bits is 1,024 instructions.
- **`Long.numberOfTrailingZeros` and `x &= x − 1`:** iterate a word's set bits: the position of the lowest 1, then clear it.
- **`-1L >>> (63 − b)`:** a mask of bits 0 to b, used by `rank` inside a word.
- **`x >>> 16` and `(char) x`:** the unsigned high and low halves; `char` is Java's only unsigned integer type, so `char` keys and values sort and compare unsigned by default.
- **`Arrays.binarySearch(char[], from, to, key)`:** returns the index, or `−(insertion point) − 1` when absent, which `add` and `rank` use directly.
- **`Short.compare((short) a, (short) b)`:** the signed comparison the planted bug uses; `Character.compare` is the unsigned one.
- **`IntStream.rangeClosed(1, 2_000).parallel()`:** runs the random checks on all CPUs; each writes its own array slot.

## 9. Dry run of three tests
> **In one line:** follow the bits by hand.
>
> **Picture:** the usher showing her working on the back of a ticket.

- **Test 2, unsigned order:** −1 is 0xFFFFFFFF: key 0xFFFF (65,535), low 0xFFFF. 65,536 is key 1, low 0. `Integer.MAX_VALUE` is key 0x7FFF, `Integer.MIN_VALUE` key 0x8000. As `char`s, the keys sort 0, 1, 0x7FFF, 0x8000, 0xFFFF, so iteration gives 0, 65,535, 65,536, 2,147,483,647, 2,147,483,648 and 4,294,967,295. As signed `short`s, 0x8000 is −32,768 and 0xFFFF is −1, both below 0: the planted bug's directory sorted them first, and its binary search missed values the sorted array holds.
- **Test 4, the 4,097th value:** `addRange(0, 4_096)` fills key 0's array with 0 to 4,095: n = 4,096, 8,192 bytes. `add(10_000)`: the binary search says absent, n == 4,096, so the array is copied into a fresh bitmap (4,096 bits set, card 4,096) and then the bit for 10,000 is set: card 4,097, still 8,192 bytes.
- **Test 10, runs:** 0 to 99,999 are key 0's 0 to 65,535 (one run, start 0, len 65,535) and key 1's 0 to 34,463 (one run, start 0, len 34,463). `contains(65_535)`: key 0, low 65,535, the last run starting at or before it is run 0, and 65,535 − 0 <= 65,535: true. With the planted `<`, false. `rank(65_535)` = 65,536. The 1,000 values 0, 37, 74, ... are 1,000 runs of one: 4,002 bytes as runs against 2,000 as an array, so `runOptimize` keeps the array.

## 10. Concurrency and time: where roaring wins, timed
> **In one line:** slower than a hash set for single lookups, much faster for set operations, and as small as a `BitSet` when dense without its cost when sparse.
>
> **Picture:** the usher is slower than a clerk with a list for "is seat 12,345 on screen 9,876 sold?", but much faster at "which seats are sold on both nights?".

```java
import java.util.*;

public class RoaringTimed {                                                      // times RoaringLab's bitmap against BitSet and HashSet<Integer>; numbers change on every run
    static volatile long sink;
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    interface Job { long run(); }
    static double time(Job j, int reps, double per) { for (int i = 0; i < 2; i++) sink += j.run(); double[] t = new double[reps]; for (int i = 0; i < reps; i++) { long s = System.nanoTime(); sink += j.run(); t[i] = (System.nanoTime() - s) / per; } return median(t); }
    public static void main(String[] a) {
        SplittableRandom r = new SplittableRandom(822);
        RoaringLab.Roaring d1 = RoaringLab.fill(r, 1 << 21), d2 = RoaringLab.fill(r, 1 << 21), s1 = RoaringLab.fill(r, 0), s2 = RoaringLab.fill(r, 0);
        BitSet b1 = new BitSet(), b2 = new BitSet(); d1.forEach(v -> b1.set((int) v)); d2.forEach(v -> b2.set((int) v));
        HashSet<Integer> h1 = new HashSet<>(), h2 = new HashSet<>(), hs1 = new HashSet<>(), hs2 = new HashSet<>();
        d1.forEach(v -> h1.add((int) v)); d2.forEach(v -> h2.add((int) v)); s1.forEach(v -> hs1.add((int) v)); s2.forEach(v -> hs2.add((int) v));
        int[] pd = new int[1_000_000], ps = new int[1_000_000]; for (int i = 0; i < pd.length; i++) { pd[i] = r.nextInt(1 << 21); ps[i] = r.nextInt(); }
        double rc = time(() -> { long c = 0; for (int x : pd) if (d1.contains(x)) c++; return c; }, 5, 1e6), bc = time(() -> { long c = 0; for (int x : pd) if (b1.get(x)) c++; return c; }, 5, 1e6),
               hc = time(() -> { long c = 0; for (int x : pd) if (h1.contains(x)) c++; return c; }, 5, 1e6);
        System.out.printf("dense, 1,000,000 values in [0, 2^21), contains (median of 5): roaring %.1f ns, BitSet %.1f ns, HashSet<Integer> %.1f ns%n", rc, bc, hc);
        double rs = time(() -> { long c = 0; for (int x : ps) if (s1.contains(x)) c++; return c; }, 5, 1e6), hsc = time(() -> { long c = 0; for (int x : ps) if (hs1.contains(x)) c++; return c; }, 5, 1e6);
        System.out.printf("sparse, 1,000,000 values over all 2^32, contains: roaring %.1f ns, HashSet<Integer> %.1f ns (a BitSet can't hold them)%n", rs, hsc);
        double ra = time(() -> RoaringLab.Roaring.merge(d1, d2, 0).cardinality(), 5, 1e6), ba = time(() -> { BitSet x = (BitSet) b1.clone(); x.and(b2); return x.cardinality(); }, 5, 1e6),
               ha = time(() -> { HashSet<Integer> x = new HashSet<>(h1); x.retainAll(h2); return x.size(); }, 5, 1e6);
        System.out.printf("dense and of two sets (whole operation, median of 5): roaring %.3f ms, BitSet %.3f ms, HashSet retainAll on a copy %.1f ms%n", ra, ba, ha);
        double rsa = time(() -> RoaringLab.Roaring.merge(s1, s2, 0).cardinality(), 5, 1e6), hsa = time(() -> { HashSet<Integer> x = new HashSet<>(hs1); x.retainAll(hs2); return x.size(); }, 5, 1e6);
        System.out.printf("sparse and of two sets: roaring %.2f ms, HashSet retainAll on a copy %.1f ms%n", rsa, hsa);
        double ri = time(() -> { long[] c = {0}; d1.forEach(v -> c[0] += v); return c[0]; }, 5, 1e6), bi = time(() -> { long c = 0; for (int i = b1.nextSetBit(0); i >= 0; i = b1.nextSetBit(i + 1)) c += i; return c; }, 5, 1e6);
        System.out.printf("dense iteration of 1,000,000 values: roaring %.2f ms, BitSet nextSetBit %.2f ms%n", ri, bi);
        System.out.printf("check: and sizes %,d / %,d / %,d%n", RoaringLab.Roaring.merge(d1, d2, 0).cardinality(), ((BitSet) b1.clone()).cardinality() - andNotCount(b1, b2), new HashSet<>(h1) {{ retainAll(h2); }}.size());
    }
    static int andNotCount(BitSet a, BitSet b) { BitSet x = (BitSet) a.clone(); x.andNot(b); return x.cardinality(); }
}
```

Real output (JDK 21):

```text
dense, 1,000,000 values in [0, 2^21), contains (median of 5): roaring 29.0 ns, BitSet 1.0 ns, HashSet<Integer> 22.5 ns
sparse, 1,000,000 values over all 2^32, contains: roaring 132.9 ns, HashSet<Integer> 25.0 ns (a BitSet can't hold them)
dense and of two sets (whole operation, median of 5): roaring 0.327 ms, BitSet 1.075 ms, HashSet retainAll on a copy 71.3 ms
sparse and of two sets: roaring 15.54 ms, HashSet retainAll on a copy 66.7 ms
dense iteration of 1,000,000 values: roaring 1.99 ms, BitSet nextSetBit 3.30 ms
check: and sizes 476,810 / 476,810 / 476,810
```

- **Over 7 runs, 1,000,000 values a set:**

  | Operation | Roaring (this lab) | `BitSet` | `HashSet<Integer>` |
  |---|---|---|---|
  | `contains`, dense (in [0, 2^21)) | 27.9–31.9 ns | 0.9–1.0 ns | 15.5–30.7 ns |
  | `contains`, sparse (all 2^32) | 128–140 ns | can't hold them | 23.4–34.0 ns |
  | `and` of two dense sets | 0.30–0.68 ms | 0.71–1.07 ms | 61–74 ms (`retainAll` on a copy) |
  | `and` of two sparse sets | 15.3–15.8 ms | can't hold them | 63–90 ms |
  | iterate a dense set | 1.98–2.41 ms | 3.30–3.57 ms (`nextSetBit`) | |

- **Lookups:** a `BitSet` lookup is one word read. Roaring first binary-searches the key directory (5 steps for 32 keys, 16 for 65,536), then asks the container through a virtual call; the sparse case also misses the cache on most steps. A hash set is one hash and a probe or two. This lab's bug switches add a check on each step too.
- **Set operations:** a dense `and` is 32 pairs of 1,024-word ANDs plus popcounts, the same work as `BitSet`, which here also pays for copying its 262,144 bytes first (`clone()`, since `and` changes the set it is called on); `HashSet.retainAll` boxes and hashes every value. Sparse `and` walks 65,536 pairs of small arrays, still several times faster than the hash set.
- **Iteration** of a bitmap uses trailing-zero counts in both; roaring's `forEach` here was faster than `nextSetBit`'s method call per value.
- **Threads:** this lab's bitmap is not thread-safe: `add` mutates containers and the directory. Share a finished bitmap read-only (publish it through a `volatile` field or a final field of an immutable holder), or build new bitmaps for each change and swap them with an `AtomicReference`; the set operations here never change their inputs, so many threads can intersect the same bitmaps at once.
- **One machine's numbers:** another CPU, or the real library with its tuned containers and SIMD in CRoaring, as I know it, gives other numbers; the ratios and the "can't" column are the point.

## 11. Extensibility: likely follow-ups
> **In one line:** 64-bit values, editing runs, more operations, memory-mapped bitmaps, and a bitmap index.
>
> **Picture:** the cinema chain's next building.

- **64-bit values:** a map from the high 32 bits to a 32-bit roaring bitmap (`Roaring64NavigableMap`), or a radix tree over the high 48 bits (`Roaring64Bitmap`), as I know them.
- **Run containers that edit in place:** add extends or merges neighbouring runs; remove splits a run. Each change must re-check which kind is smallest.
- **`xor`, `select(i)` (the i-th smallest), `removeRange`, `flip`, and counts without materialising** (`andCardinality`): the same chunk-by-chunk merge.
- **Serialization:** keys, cardinalities and payloads in one buffer; an immutable bitmap can read containers straight from a memory-mapped file without copying.
- **A bitmap index:** one roaring bitmap of row ids per column value (`country = 'IN'`, `device = 'ios'`); a query is `and` and `or` of bitmaps, and `cardinality()` is the count, the way Druid and Pinot filter, as I know them.
- **Concurrency:** copy-on-write containers (copy a container before changing it) give cheap snapshots, like Day 81's path copying.

## 12. Common mistakes
> **In one line:** each of these appeared in today's runs.
>
> **Picture:** the usher's mix-ups.

1. **Comparing chunk keys as signed numbers** (negative values sorted first, lookups missed).
2. **Storing a value twice in an array** (cardinality off by one).
3. **Counting a bit that was already set** in a bitmap.
4. **Deleting the neighbour when asked to remove an absent value.**
5. **Forgetting the 4,096 rule on the way down** or after `and`, `or` and `andNot` (bitmaps of 4,052 or 1,592 values, arrays of 4,969).
6. **An off-by-one at a run's end** (`len` is the length minus one).
7. **Runs everywhere** (twice the bytes for scattered values).
8. **Leaving empty containers** (a correct count and a wrong directory).
9. **Counting the whole chunk in `rank`.**
10. **A model check that asks a different question:** my `rank` probe overflowed past 2^32 − 1 and reported 293 false failures.
11. **Calling a whole-set operation inside a loop:** `cardinality()` after each add turned a 2-second experiment into minutes.

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the head usher's form.

- [ ] Key = `x >>> 16` as a `char`; low = `(char) x`; keys compared unsigned.
- [ ] Arrays: sorted, no duplicates, at most 4,096 values; add and remove check presence.
- [ ] Bitmaps: more than 4,096 values; the count changes only when a bit changes.
- [ ] Conversions both ways at the 4,096 edge, after single changes and after `and`, `or`, `andNot`.
- [ ] Runs: `x − start <= len`; only where smaller; changes turn them back (or edit them carefully).
- [ ] No empty containers, after removes and set operations.
- [ ] Rank and iteration in unsigned order.
- [ ] Set operations never change their inputs.
- [ ] Checks: a model as unsigned `long`s, the invariants after every change, probes kept inside 0 to 2^32 − 1.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the usher's FAQ.

1. **What is a roaring bitmap?** A set of 32-bit integers split into 65,536-value chunks by the high 16 bits; each chunk is a sorted array, a 65,536-bit bitmap or runs, whichever is smallest.
2. **Why 4,096?** An array costs 2 bytes a value and a bitmap 8,192 bytes, so they cost the same at 4,096 values.
3. **Why not a `BitSet`?** Its size follows the largest value, not the count: 268 MB for values up to 2^31 even if there are ten of them, and no negative values. Roaring took 2.26 bytes a value for 1,000,000 values spread over all 2^32.
4. **Why not a `HashSet<Integer>`?** About 40 or more bytes a value with boxing, as I know HotSpot's layout, and set operations box and hash every value: an `and` was 61–74 ms against 0.30–0.68 ms here.
5. **How does an intersection work?** Merge the key lists; for equal keys, AND two bitmaps word by word, or keep an array's values that the other contains; convert the result by the 4,096 rule and drop empty chunks.
6. **When do runs help?** For consecutive ids (rows of a sorted column, time ranges): 1,000,000 consecutive values took 170 bytes.
7. **Where is it used?** Search engines (Lucene's filters), analytics databases (Druid, Pinot, ClickHouse), Spark, as I know them; anywhere sets of ids are intersected.
8. **What breaks with negative numbers?** Signed key comparison; keys must compare as unsigned, and iteration is in unsigned order (−1 last).

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the cinema's incident log.

1. **"Lookups of negative ids fail, positive ones work."** Signed comparison of keys in the binary search.
2. **"The bitmap's size grows although we only remove values."** Bitmaps that never turn back into arrays, or empty containers left behind.
3. **"The cardinality is a little higher than the real count."** Duplicates in an array or bits counted twice; recount with popcount and compare.
4. **"After runOptimize, memory went up."** Runs chosen without comparing sizes.
5. **"Point lookups are slower than our hash set."** Expected for sparse random lookups; roaring wins on set operations, iteration and memory. Batch lookups, or keep a hash set for the hot point queries.
6. **"Intersections are slow for one customer's filter."** Its bitmap may be millions of tiny arrays (very sparse ids); compact the id space (dense ids) or use a different index for it.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the usher's card, kept in her pocket.

- Key = x >>> 16 (unsigned), low = (char) x; containers: array ≤ 4,096, bitmap > 4,096, runs if smaller.
- 4,096 × 2 bytes = 8,192 bytes = one bitmap: convert both ways, after every change and set operation.
- Bitmaps count only changed bits; arrays check presence; runs include their last value.
- No empty containers; unsigned order for keys, iteration and rank.
- Set operations chunk by chunk, close to `BitSet` speed when dense, far faster than hash sets.
- Practice: [Day 82 practice problems](day-82-practice-problems.md).
