# Backend Day 117: How `Arrays.binarySearch` and `Collections.binarySearch` Work Inside (one loop, `low = from`, `high = to - 1`, `mid = (low + high) >>> 1`, three-way compare; on a hit it returns **that** index, which among equal copies is **whichever the halving lands on first**, not the first copy; on a miss it returns **`-(insertion point + 1)`**, always negative, and with a range the insertion point is an index into the **whole array**; the `double[]` and `float[]` versions break ties with `doubleToLongBits`, so **`-0.0 < 0.0`** and **every NaN equals every NaN** and sorts last; the range check throws `IllegalArgumentException` for `from > to` **before** any `ArrayIndexOutOfBoundsException`; and `Collections.binarySearch` calls `get(mid)` on a `RandomAccess` list or any list of **under 5,000** elements, and otherwise walks **one `ListIterator`** back and forth)

**Goal:**
- Predict the exact number any `binarySearch` call returns, including the traps: `{2,2,2,2,2}` key 2 gives **2**, not 0; a miss before everything gives **-1**, a miss after `n` elements gives **-(n+1)**; a range `[2,4)` miss below everything gives **-3** (insertion point 2 in the whole array), not -1; `{-0.0, 0.0}` key `0.0` gives **1**; an unsorted array can "not find" a key that is in it.
- Know why `(low + high) / 2` was a real bug for nine years in the JDK and others, and see it crash on a real 2,147,483,639-byte array while `>>> 1` works.
- Know what `Collections.binarySearch` asks of the list: counted call by call next to the JDK.
- Know the costs on this box: `Arrays.binarySearch` on a million ints 124–128 ns, on an `ArrayList<Integer>` 372–407 ns, a `HashSet.contains` 15.4–18.0 ns; a linear scan beats it on 16 ints; a `LinkedList` of 4,999 is slower than one of 5,000.
- Ready for: "Write binary search without bugs", "What does a negative result mean?", "Which index do you get with duplicates?", "Why `>>> 1`?", "How do you find the first occurrence?", "Can you binary search a `LinkedList`?".

**Run:** `javac BsLab.java && java BsLab` on JDK 21 (about 20 seconds: 40 corners next to the JDK, 3,000 random worlds next to the JDK, one array of 2,147,483,639 bytes, then 10 planted bugs each re-running all of it; it needs about 2.1 GB of heap for the big array and prints `skipped` if it can't get it). The timed part: `javac BsTimed.java && java BsTimed` (about 10 seconds).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs and 15 GB of memory that other programs may share.
- **The source of the rules:** I **read the JDK 21 source** of `java/util/Arrays.java` (`binarySearch0` for `int[]`, `long[]`, `char[]`, `double[]`, `Object[]` and `T[]` with a comparator; `rangeCheck`) and `java/util/Collections.java` (`binarySearch`, `indexedBinarySearch`, `iteratorBinarySearch`, `get(ListIterator, int)`, `BINARYSEARCH_THRESHOLD = 5000`), fetched from the OpenJDK `jdk21u` repository on GitHub. Section 1 is shortened from them. My copy in the lab re-writes the same steps, and the lab checks it against the real methods.
- `BsLab` printed the same output on 6 runs (md5 `eface098`), and the pasted output is a 7th.
- **Checked by a separate program:** `java BsLab FILE` dumps 10,091 of the fuzz calls with the JDK's answers; `xcheck.py` recomputes each one in Python twice: once with its own loop and Java's comparison rules, and once (for sorted ranges) with Python's **`bisect`** module, which knows nothing of Java (section 3).
- `BsTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:**
  - The first run said "mine = JDK in **39** of 40 corners". The one difference: `{1, null, 3}` key 3 threw `NullPointerException` in both, but the JDK's **helpful message** names its local variable (`because "midVal" is null`) and mine named a lambda parameter (`"<parameter1>"`). Same behaviour, different text: the lab now prints only the class name for an NPE. This also removed one false "corner differs" from every planted bug's count.
  - The first big-array test didn't show the overflow: with the second half of the array set to 1, the **first** `mid` already landed on a 1 and returned. I set only the last eighth to 1, so the search has to move right a few times and `low + high` passes 2,147,483,647. Now the `/ 2` version crashes with a negative index.
  - A line printed by one corner (the sort order of doubles) was printed again by every planted-bug run; it now prints once.

**What you'll be able to do after this:**
- Write `binarySearch`, `lowerBound` and `upperBound` from memory, with the JDK's exact return values.
- Choose between a sorted array, a `TreeMap`, a `HashSet` and a linear scan from numbers, not slogans.

---

## 1. Simple explanation
**In one line:** look at the middle; if the key is bigger, throw away the left half, if smaller, the right half; repeat until you find it or nothing is left, and then the place where you stopped is where the key **would** go.

**Picture:** finding a word in a printed dictionary. You open it in the middle, see "mango", and you know "pineapple" is to the right, so you never look at the left half again. Each look halves what's left: a million pages need at most 20 looks. If the word isn't there, your finger ends up exactly between the two words it would sit between, and that spot is the **insertion point**.

**The loop** (the `int[]` version of `binarySearch0` in `Arrays.java`; the other primitive types are the same with their own type, and `float`/`double` add the bit tie-break below):

```java
int low = fromIndex;                 // first index still possible
int high = toIndex - 1;              // last index still possible (inclusive!)
while (low <= high) {                // something is left
    int mid = (low + high) >>> 1;    // the middle, rounded down; >>> reads the sum as unsigned
    int midVal = a[mid];
    if (midVal < key)      low = mid + 1;   // key is to the right of mid
    else if (midVal > key) high = mid - 1;  // key is to the left of mid
    else return mid;                        // key found: stop at once
}
return -(low + 1);                   // key not found; low is the insertion point
```

**Three rules to remember:**

| Rule | Why |
|---|---|
| `high` starts at `toIndex - 1` and the loop is `low <= high` | the range `[low, high]` is **inclusive**; an empty range is `low == high + 1` |
| a miss returns `-(low + 1)` | `low` can be 0, and `-0` is `0`, which would look like "found at 0"; adding 1 makes every miss **negative** |
| `mid = (low + high) >>> 1` | `low + high` can exceed `Integer.MAX_VALUE` (2,147,483,647) on an array of more than about a billion elements, and wraps to a **negative** int; `>>> 1` shifts the 32 bits right as if unsigned, which gives the right middle for any sum up to 2³² − 2 |

**Decoding the result:**

```java
int r = Arrays.binarySearch(a, key);
if (r >= 0) { /* a[r] == key */ }
else { int ins = -r - 1;  /* or ~r: the index where key would be inserted to keep a sorted */ }
```

`-r - 1` and `~r` are the same number (`~x` is `-x - 1` in two's complement).

**`double[]` and `float[]`:** `<` and `>` alone can't order `-0.0` and `0.0` (they're `==`) or NaN (every comparison with NaN is false). So when neither `<` nor `>` holds, the JDK compares the **bits**:

```java
else {
    long midBits = Double.doubleToLongBits(midVal);
    long keyBits = Double.doubleToLongBits(key);
    if (midBits == keyBits) return mid;           // really equal
    else if (midBits < keyBits) low = mid + 1;    // (-0.0, 0.0) or (not NaN, NaN)
    else high = mid - 1;                          // (0.0, -0.0) or (NaN, not NaN)
}
```

`doubleToLongBits` turns **every** NaN into the one canonical NaN `0x7ff8000000000000`, so all NaNs are equal here; `-0.0` has the sign bit set, so as a signed `long` it's negative and comes first. This is the **same order** `Arrays.sort(double[])` and `Double.compare` use: `-Infinity < ... < -0.0 < 0.0 < ... < +Infinity < NaN`.

**`Object[]`:** the same loop with `((Comparable) a[mid]).compareTo(key)` (so a `null` element or a `null` key throws `NullPointerException`, and a key of another type throws `ClassCastException`); with a `Comparator`, `c.compare(a[mid], key)`, and a `null` comparator means "natural order".

**The range check** (`rangeCheck(length, from, to)`, in this order):

```java
if (fromIndex > toIndex) throw new IllegalArgumentException("fromIndex(" + fromIndex + ") > toIndex(" + toIndex + ")");
if (fromIndex < 0)       throw new ArrayIndexOutOfBoundsException(fromIndex);   // "Array index out of range: -1"
if (toIndex > arrayLength) throw new ArrayIndexOutOfBoundsException(toIndex);
```

The plain `binarySearch(a, key)` has no check: it calls `binarySearch0(a, 0, a.length, key)` directly.

**`Collections.binarySearch(list, key[, comparator])`:**

```java
if (c == null) return binarySearch(list, key);                 // natural order
if (list instanceof RandomAccess || list.size() < BINARYSEARCH_THRESHOLD)   // 5000
    return indexedBinarySearch(list, key, c);                  // the same loop, with list.get(mid)
else
    return iteratorBinarySearch(list, key, c);                 // the same loop, with get(iterator, mid)
```

`RandomAccess` is an **empty marker interface**: `ArrayList` implements it, `LinkedList` doesn't. For a long `LinkedList`, `list.get(mid)` would walk from the nearer end every time; instead the JDK keeps **one** `ListIterator` and moves it from wherever it is to `mid`:

```java
private static <T> T get(ListIterator<? extends T> i, int index) {
    T obj; int pos = i.nextIndex();
    if (pos <= index) { do { obj = i.next(); } while (pos++ < index); }       // forwards
    else              { do { obj = i.previous(); } while (--pos > index); }  // backwards
    return obj;
}
```

The iterator moves n/2, then n/4, then n/8, ... so the **total** walk is about n steps: O(n) moves but still only O(log n) comparisons. Below 5,000 elements the JDK uses `get(mid)` even on a `LinkedList` (each one walks up to n/2 nodes).

**Cost:** O(log n) comparisons (at most ⌊log₂ n⌋ + 1: 20 for a million, 31 for two billion), O(1) extra space. Sorting first costs O(n log n), so binary search pays off when you search the same sorted data many times.

**A simple equivalent you'll actually need: the first and last copy.** The JDK returns *a* copy; to get the **first** index with `a[i] >= key` (`lowerBound`) or the first with `a[i] > key` (`upperBound`), keep going instead of stopping:

```java
static int lowerBound(int[] a, int key) {      // first i with a[i] >= key, or a.length
    int lo = 0, hi = a.length;                 // half-open [lo, hi): the answer is in here
    while (lo < hi) {
        int mid = (lo + hi) >>> 1;
        if (a[mid] < key) lo = mid + 1; else hi = mid;
    }
    return lo;
}
static int upperBound(int[] a, int key) {      // first i with a[i] > key, or a.length
    int lo = 0, hi = a.length;
    while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid] <= key) lo = mid + 1; else hi = mid; }
    return lo;
}
// count of key = upperBound - lowerBound; key present <=> lowerBound < n && a[lowerBound] == key
```

Time O(log n), space O(1). Python's `bisect.bisect_left` and `bisect_right` are exactly these two; C++'s `std::lower_bound` and `upper_bound` too (from memory).

**Dry run 1: `{10, 20, 30, 40}`, key 25.**

| Step | low | high | mid | a[mid] | Decision |
|---|---|---|---|---|---|
| 1 | 0 | 3 | (0+3)>>>1 = 1 | 20 | 20 < 25: low = 2 |
| 2 | 2 | 3 | (2+3)>>>1 = 2 | 30 | 30 > 25: high = 1 |
| end | 2 | 1 | | | low > high: return -(2 + 1) = **-3** |

Insertion point 2: 25 goes between 20 (index 1) and 30 (index 2).

**Dry run 2: duplicates, `{1, 2, 2, 2, 2, 2, 2, 3}`, key 2.** low 0, high 7, mid 3, `a[3] == 2`: return **3**. Not 1 (the first 2), not 6 (the last). Which copy you get depends only on where the halving lands.

**Dry run 3: a range, `{1, 3, 5, 7, 9}`, `[2, 4)`, key 1.** low 2, high 3; mid 2, `5 > 1`: high 1; low 2 > high 1: return -(2 + 1) = **-3**. The insertion point is 2, an index into the **whole** array (the first index of the range), not 0.

**Dry run 4: NaN, `{1.0, 2.0, NaN}`, key `NaN`.** mid 1: `2.0 < NaN` is false, `2.0 > NaN` is false, so compare bits: `0x4000000000000000 < 0x7ff8000000000000`: low 2. mid 2: bits equal: return **2**. With a NaN key whose bits are `0x7ff8000000000123`, `doubleToLongBits` makes it canonical first, so also **2**.

**Dry run 5: the overflow.** An array of n = 2,147,483,639 elements, searching to the right; suppose at some step low = 1,879,048,186 and high = 2,147,483,638. `low + high` = 4,026,531,824, which doesn't fit in an int (max 2,147,483,647) and wraps to 4,026,531,824 − 4,294,967,296 = **-268,435,472**. `/ 2` gives -134,217,736: a negative index, crash. `>>> 1` treats the 32 bits as the unsigned number 4,026,531,824 and halves it: **2,013,265,912**, correct. (Checked with a two-line program. The lab's crash shows a different negative index because its path differs; the arithmetic is the same.)

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Binary search** | finding a key in **sorted** data by halving the part still possible |
| **Sorted (ascending)** | every element ≤ the next, in the **same** order the search uses (natural order or the comparator) |
| **Inclusive / half-open range** | `[low, high]` includes both ends; `[from, to)` includes `from`, excludes `to` (the JDK's API style) |
| **Insertion point** | the index where the key would go to keep the array sorted: the number of elements smaller than it (in the range, counted from 0 of the array) |
| **`-(ins + 1)`** | how a miss is returned, so that every miss is negative; decode with `-r - 1` or `~r` |
| **Three-way compare** | a result `< 0`, `0`, `> 0`: smaller, equal, bigger |
| **`>>>`** | unsigned right shift: fills with 0 from the left; `>>` fills with the sign bit |
| **Integer overflow** | an `int` result above 2,147,483,647 wraps around to negative numbers silently |
| **Lower bound / upper bound** | first index with `a[i] >= key` / with `a[i] > key` |
| **`doubleToLongBits`** | the 64 bits of a double, with every NaN made the one canonical NaN; `doubleToRawLongBits` keeps the NaN's own bits |
| **Canonical NaN** | `0x7ff8000000000000`, the NaN `Double.NaN` is |
| **`RandomAccess`** | a marker interface (no methods) saying `get(i)` is fast; `ArrayList` has it, `LinkedList` doesn't |
| **`ListIterator`** | an iterator that can go both ways (`next`, `previous`) and knows its position (`nextIndex`) |
| **Threshold** | a size where the algorithm switches strategy: 5,000 here |
| **Undefined result** | what the Javadoc says about unsorted input: some number, no promise which |

## 3. The program: binary search rebuilt, next to the JDK's
What it does:
- My copy: one `core(from, to, probe)` loop (the probe says how `a[mid]` compares with the key), `dcmp` for the `double` tie-break, `rangeCheck`, `search` for `int[]`, `long[]`, `char[]`, `double[]`, `T[]` with or without a comparator, and `listSearch` with the threshold and the iterator walk.
- `CountingList` is a list that is **not** `RandomAccess` and counts every `get()` and every iterator step, so the JDK and mine can be compared call by call, not just by answer.
- **40 corners**, each run on the JDK and on mine.
- **Fuzz:** 3,000 random worlds of 8 kinds (`int[]`, `long[]`, `double[]` with -0.0, ±Infinity and NaNs of different bits, `char[]`, `String[]`, `String[]` with `CASE_INSENSITIVE_ORDER`, `ArrayList`, and a sequential list whose size is sometimes 4,990 to 5,010), lengths 0 to 299, many duplicates, a third of the array worlds with a random range (one in twelve of those made invalid), one in twenty **not sorted**, and 8 searches per world. Results and exception messages must match exactly.
- **The big array:** a `byte[]` of 2,147,483,639 (8 less than `Integer.MAX_VALUE`, near the largest array the JVM allows) with 0s and then 1s in the last eighth.
- **10 planted bugs**, each re-running every corner, every world and the big array.

```java
import java.util.*; import java.io.*;
// Backend Day 117 lab: Arrays.binarySearch and Collections.binarySearch rebuilt, next to the JDK's (JDK 21)
public class BsLab {
    // ---------- my copy of the JDK's algorithm (planted bugs switched by BUG) ----------
    static int BUG = 0;
    static final String[] BUGS = {"", "MID_SIGNED_DIV", "INSERT_NO_PLUS1", "INSERT_RELATIVE", "DOUBLE_PLAIN_EQUALS", "LOOP_LT",
                                  "RANGECHECK_ORDER", "THRESHOLD_LE", "NULL_COMPARATOR_NPE", "NO_TO_CHECK", "ITER_GET_OFF_BY_ONE"};
    interface Probe { int cmp(int mid); }                       // sign of (a[mid] compared with the key)
    static int core(int from, int to, Probe p) {
        int low = from, high = to - 1;
        while (BUG == 5 ? low < high : low <= high) {
            int mid = BUG == 1 ? (low + high) / 2 : (low + high) >>> 1;   // >>> 1: the sum read as unsigned, so no overflow
            int c = p.cmp(mid);
            if (c < 0) low = mid + 1; else if (c > 0) high = mid - 1; else return mid;
        }
        return BUG == 2 ? -low : BUG == 3 ? -(low - from + 1) : -(low + 1);  // -(insertion point + 1): always negative
    }
    static int dcmp(double m, double k) {                     // the double[] step: < and >, then the bits for -0.0 and NaN
        if (m < k) return -1; if (m > k) return 1; if (BUG == 4) return 0;
        long mb = Double.doubleToLongBits(m), kb = Double.doubleToLongBits(k);
        return mb == kb ? 0 : mb < kb ? -1 : 1;
    }
    static void rangeCheck(int len, int from, int to) {
        if (BUG == 6) { if (from < 0) throw new ArrayIndexOutOfBoundsException(from); }
        if (from > to) throw new IllegalArgumentException("fromIndex(" + from + ") > toIndex(" + to + ")");
        if (from < 0) throw new ArrayIndexOutOfBoundsException(from);
        if (to > len && BUG != 9) throw new ArrayIndexOutOfBoundsException(to);
    }
    @SuppressWarnings({"unchecked", "rawtypes"}) static final Comparator<Object> NATURAL = (x, y) -> ((Comparable) x).compareTo(y);
    static int search(int[] a, int f, int t, int k) { rangeCheck(a.length, f, t); return core(f, t, m -> Integer.compare(a[m], k)); }
    static int search(long[] a, int f, int t, long k) { rangeCheck(a.length, f, t); return core(f, t, m -> Long.compare(a[m], k)); }
    static int search(char[] a, int f, int t, char k) { rangeCheck(a.length, f, t); return core(f, t, m -> Integer.signum(a[m] - k)); }
    static int search(double[] a, int f, int t, double k) { rangeCheck(a.length, f, t); return core(f, t, m -> dcmp(a[m], k)); }
    @SuppressWarnings("unchecked")
    static <T> int search(T[] a, int f, int t, T k, Comparator<? super T> c) {
        rangeCheck(a.length, f, t); Comparator<? super T> cc = c == null ? (Comparator<? super T>) NATURAL : c;
        return core(f, t, m -> Integer.signum(cc.compare(a[m], k)));
    }
    @SuppressWarnings("unchecked")
    static <T> int listSearch(List<T> l, T k, Comparator<? super T> c) {
        Comparator<? super T> cc = c == null && BUG != 8 ? (Comparator<? super T>) NATURAL : c;
        boolean indexed = l instanceof RandomAccess || (BUG == 7 ? l.size() <= 5000 : l.size() < 5000);
        if (indexed) return core(0, l.size(), m -> Integer.signum(cc.compare(l.get(m), k)));
        ListIterator<T> it = l.listIterator();
        return core(0, l.size(), m -> Integer.signum(cc.compare(get(it, m), k)));
    }
    static <T> T get(ListIterator<T> i, int index) {           // walk the one iterator forwards or backwards to index
        T obj; int pos = i.nextIndex();
        if (BUG == 10 ? pos < index : pos <= index) { do obj = i.next(); while (pos++ < index); }
        else { do obj = i.previous(); while (--pos > index); }
        return obj;
    }
    // ---------- a list that is NOT RandomAccess and counts what is asked of it ----------
    static final class CountingList<T> extends AbstractSequentialList<T> {
        final List<T> back; long gets, steps;
        CountingList(List<T> b) { back = b; }
        public int size() { return back.size(); }
        public T get(int i) { gets++; return super.get(i); }
        public ListIterator<T> listIterator(int at) {
            ListIterator<T> in = back.listIterator(at);
            return new ListIterator<T>() {
                public boolean hasNext() { return in.hasNext(); } public boolean hasPrevious() { return in.hasPrevious(); }
                public T next() { steps++; return in.next(); } public T previous() { steps++; return in.previous(); }
                public int nextIndex() { return in.nextIndex(); } public int previousIndex() { return in.previousIndex(); }
                public void remove() { throw new UnsupportedOperationException(); } public void set(T e) { throw new UnsupportedOperationException(); }
                public void add(T e) { throw new UnsupportedOperationException(); } };
        }
    }
    // ---------- running one call both ways ----------
    interface Call { int go() throws Exception; }
    static String res(Call c) {
        try { return Integer.toString(c.go()); }
        catch (NullPointerException e) { return "NullPointerException"; }   // its helpful message names variables, so it differs by code
        catch (Exception e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
    }
    static int corners = 0, cornersSame = 0;
    static void corner(String title, Call jdk, Call mine) {
        String j = res(jdk), m = res(mine); corners++; if (j.equals(m)) cornersSame++;
        if (BUG == 0) System.out.printf("  %-58s JDK %-46s mine %s%n", title, j, j.equals(m) ? "same" : m);
    }
    static String ds(double[] a) { StringBuilder s = new StringBuilder("["); for (double d : a) s.append(s.length() > 1 ? ", " : "").append(d); return s + "]"; }
    static void corners() {
        int[] a = {10, 20, 30, 40};
        for (int k : new int[]{5, 10, 15, 20, 25, 30, 35, 40, 45}) corner("int {10,20,30,40} key " + k, () -> Arrays.binarySearch(a, k), () -> search(a, 0, a.length, k));
        int[] e = {};
        corner("empty int[] key 7", () -> Arrays.binarySearch(e, 7), () -> search(e, 0, 0, 7));
        int[] d = {2, 2, 2, 2, 2}; corner("{2,2,2,2,2} key 2 (which copy?)", () -> Arrays.binarySearch(d, 2), () -> search(d, 0, 5, 2));
        int[] d2 = {1, 2, 2, 2, 2, 2, 2, 3}; corner("{1,2,2,2,2,2,2,3} key 2", () -> Arrays.binarySearch(d2, 2), () -> search(d2, 0, 8, 2));
        int[] r = {1, 3, 5, 7, 9};
        corner("{1,3,5,7,9} range [2,4) key 1", () -> Arrays.binarySearch(r, 2, 4, 1), () -> search(r, 2, 4, 1));
        corner("{1,3,5,7,9} range [2,4) key 9", () -> Arrays.binarySearch(r, 2, 4, 9), () -> search(r, 2, 4, 9));
        corner("{1,3,5,7,9} range [2,4) key 7", () -> Arrays.binarySearch(r, 2, 4, 7), () -> search(r, 2, 4, 7));
        corner("{1,3,5,7,9} range [3,3) key 7 (empty range)", () -> Arrays.binarySearch(r, 3, 3, 7), () -> search(r, 3, 3, 7));
        corner("{1,3,5,7,9} range [4,2)", () -> Arrays.binarySearch(r, 4, 2, 7), () -> search(r, 4, 2, 7));
        corner("{1,3,5,7,9} range [-1,3)", () -> Arrays.binarySearch(r, -1, 3, 7), () -> search(r, -1, 3, 7));
        corner("{1,3,5,7,9} range [0,6)", () -> Arrays.binarySearch(r, 0, 6, 7), () -> search(r, 0, 6, 7));
        corner("{1,3,5,7,9} range [-2,-5) (both wrong)", () -> Arrays.binarySearch(r, -2, -5, 7), () -> search(r, -2, -5, 7));
        int[] u = {5, 1, 4, 2, 3}; corner("unsorted {5,1,4,2,3} key 1 (it IS there)", () -> Arrays.binarySearch(u, 1), () -> search(u, 0, 5, 1));
        corner("unsorted {5,1,4,2,3} key 4", () -> Arrays.binarySearch(u, 4), () -> search(u, 0, 5, 4));
        double[] z = {-0.0, 0.0};
        corner("double {-0.0, 0.0} key 0.0", () -> Arrays.binarySearch(z, 0.0), () -> search(z, 0, 2, 0.0));
        corner("double {-0.0, 0.0} key -0.0", () -> Arrays.binarySearch(z, -0.0), () -> search(z, 0, 2, -0.0));
        double[] z1 = {0.0}; corner("double {0.0} key -0.0", () -> Arrays.binarySearch(z1, -0.0), () -> search(z1, 0, 1, -0.0));
        double[] nn = {1.0, 2.0, Double.NaN}; corner("double {1.0, 2.0, NaN} key NaN", () -> Arrays.binarySearch(nn, Double.NaN), () -> search(nn, 0, 3, Double.NaN));
        double other = Double.longBitsToDouble(0x7ff8000000000123L);
        corner("double {1.0, 2.0, NaN} key a NaN with other bits", () -> Arrays.binarySearch(nn, other), () -> search(nn, 0, 3, other));
        corner("double {1.0, 2.0, NaN} key +Infinity", () -> Arrays.binarySearch(nn, Double.POSITIVE_INFINITY), () -> search(nn, 0, 3, Double.POSITIVE_INFINITY));
        double[] sorted = {Double.NaN, 0.0, -0.0, -1.0}; Arrays.sort(sorted);
        if (BUG == 0) System.out.println("  (Arrays.sort puts doubles in this order: " + ds(sorted) + ")");
        String[] s = {"apple", "Banana", "cherry"};
        corner("String {apple,Banana,cherry} natural, key Banana", () -> Arrays.binarySearch(s, "Banana"), () -> search(s, 0, 3, "Banana", null));
        corner("same array, CASE_INSENSITIVE_ORDER, key BANANA", () -> Arrays.binarySearch(s, "BANANA", String.CASE_INSENSITIVE_ORDER), () -> search(s, 0, 3, "BANANA", String.CASE_INSENSITIVE_ORDER));
        Integer[] desc = {9, 7, 5, 3, 1};
        corner("Integer {9,7,5,3,1} natural order, key 3", () -> Arrays.binarySearch(desc, 3), () -> search(desc, 0, 5, 3, null));
        corner("Integer {9,7,5,3,1} reverseOrder(), key 3", () -> Arrays.binarySearch(desc, 3, Comparator.reverseOrder()), () -> search(desc, 0, 5, 3, Comparator.reverseOrder()));
        Object[] mixed = {1, 2, 3};
        corner("Object {1,2,3} key \"2\" (a String)", () -> Arrays.binarySearch(mixed, "2"), () -> search(mixed, 0, 3, (Object) "2", null));
        Integer[] in = {1, 2, 3};
        corner("Integer {1,2,3} key null", () -> Arrays.binarySearch(in, null), () -> search(in, 0, 3, null, null));
        Integer[] withNull = {1, null, 3};
        corner("Integer {1,null,3} key 3", () -> Arrays.binarySearch(withNull, 3), () -> search(withNull, 0, 3, 3, null));
        List<Integer> al = new ArrayList<>(List.of(10, 20, 30, 40));
        corner("ArrayList [10,20,30,40] key 25", () -> Collections.binarySearch(al, 25), () -> listSearch(al, 25, null));
        corner("ArrayList [10,20,30,40] key 25, comparator null", () -> Collections.binarySearch(al, 25, null), () -> listSearch(al, 25, null));
        // how many get() and iterator steps a non-RandomAccess list sees, either side of the threshold 5,000
        for (int n : new int[]{4999, 5000, 100000}) {
            List<Integer> back = new ArrayList<>(); for (int i = 0; i < n; i++) back.add(2 * i);
            int key = 2 * (n - 3);
            CountingList<Integer> lj = new CountingList<>(back), lm = new CountingList<>(back);
            String rj = res(() -> Collections.binarySearch(lj, key)), rm = res(() -> listSearch(lm, key, null));
            String sj = rj + ", get() " + lj.gets + ", steps " + lj.steps, sm = rm + ", get() " + lm.gets + ", steps " + lm.steps;
            corners++; if (sj.equals(sm)) cornersSame++;
            if (BUG == 0) System.out.printf("  %-58s JDK %-46s mine %s%n", "sequential list of " + n + ", key near the end", sj, sj.equals(sm) ? "same" : sm);
        }
    }
    // ---------- 3,000 random worlds ----------
    static PrintWriter dump;
    static int fuzz(long seed, boolean print) {
        Random R = new Random(seed); int differ = 0; long calls = 0; int[] kinds = new int[8];
        for (int w = 0; w < 3000; w++) {
            int kind = R.nextInt(8); kinds[kind]++;
            int n = R.nextInt(8) == 0 ? R.nextInt(300) : R.nextInt(25);
            if (kind >= 6 && R.nextInt(3) == 0) n = 4990 + R.nextInt(21);
            int span = 1 + R.nextInt(Math.max(1, n * 2 + 1));
            int from = 0, to = n; boolean ranged = kind < 5 && R.nextInt(3) == 0;
            if (ranged) { from = R.nextInt(n + 1); to = from + R.nextInt(n - from + 1); if (R.nextInt(12) == 0) { from += R.nextInt(5) - 2; to += R.nextInt(5) - 2; } }
            boolean unsorted = R.nextInt(20) == 0;
            StringBuilder jdk = new StringBuilder(), mine = new StringBuilder(); final int f = from, t = to;
            String[] dumpA = new String[n];
            for (int q = 0; q < 8; q++) {
                calls++; String j, m;
                switch (kind) {
                    case 0 -> { int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = R.nextInt(span) - span / 3; if (!unsorted) Arrays.sort(a);
                        int k = R.nextInt(span + 4) - span / 3 - 2; if (q == 7) k = R.nextBoolean() ? Integer.MIN_VALUE : Integer.MAX_VALUE;
                        final int kk = k; j = res(() -> ranged ? Arrays.binarySearch(a, f, t, kk) : Arrays.binarySearch(a, kk)); m = res(() -> search(a, f, t, kk));
                        if (dump != null && q == 0) dumpLine("int", f, t, Arrays.stream(a).mapToObj(Integer::toString).toArray(String[]::new), Integer.toString(kk), j); }
                    case 1 -> { long[] a = new long[n]; for (int i = 0; i < n; i++) a[i] = (R.nextInt(span) - span / 3) * 1_000_000_007L; if (!unsorted) Arrays.sort(a);
                        long k = (R.nextInt(span + 4) - span / 3 - 2) * 1_000_000_007L; final long kk = k;
                        j = res(() -> ranged ? Arrays.binarySearch(a, f, t, kk) : Arrays.binarySearch(a, kk)); m = res(() -> search(a, f, t, kk));
                        if (dump != null && q == 0) dumpLine("long", f, t, Arrays.stream(a).mapToObj(Long::toString).toArray(String[]::new), Long.toString(kk), j); }
                    case 2 -> { double[] a = new double[n]; for (int i = 0; i < n; i++) a[i] = dpick(R, span); if (!unsorted) Arrays.sort(a);
                        double k = dpick(R, span); final double kk = k;
                        j = res(() -> ranged ? Arrays.binarySearch(a, f, t, kk) : Arrays.binarySearch(a, kk)); m = res(() -> search(a, f, t, kk));
                        if (dump != null) { String[] h = new String[n]; for (int i = 0; i < n; i++) h[i] = Long.toHexString(Double.doubleToRawLongBits(a[i]));
                            dumpLine("double", f, t, h, Long.toHexString(Double.doubleToRawLongBits(kk)), j); } }
                    case 3 -> { char[] a = new char[n]; for (int i = 0; i < n; i++) a[i] = (char) ('a' + R.nextInt(Math.min(span, 26))); if (!unsorted) Arrays.sort(a);
                        char k = (char) ('a' - 1 + R.nextInt(Math.min(span, 26) + 2)); final char kk = k;
                        j = res(() -> ranged ? Arrays.binarySearch(a, f, t, kk) : Arrays.binarySearch(a, kk)); m = res(() -> search(a, f, t, kk));
                        if (dump != null && q == 0) { String[] h = new String[n]; for (int i = 0; i < n; i++) h[i] = Integer.toString(a[i]); dumpLine("char", f, t, h, Integer.toString(kk), j); } }
                    case 4, 5 -> { String[] a = new String[n]; for (int i = 0; i < n; i++) a[i] = word(R); Comparator<String> c = kind == 5 ? String.CASE_INSENSITIVE_ORDER : null;
                        if (!unsorted) Arrays.sort(a, c); String k = word(R);
                        j = res(() -> ranged ? Arrays.binarySearch(a, f, t, k, c) : c == null ? Arrays.binarySearch(a, k) : Arrays.binarySearch(a, k, c)); m = res(() -> search(a, f, t, k, c));
                        if (dump != null) dumpLine(kind == 5 ? "strci" : "str", f, t, a, k, j); }
                    default -> { List<Integer> back = new ArrayList<>(); for (int i = 0; i < n; i++) back.add(R.nextInt(span)); if (!unsorted) Collections.sort(back);
                        int k = R.nextInt(span + 2) - 1; Comparator<Integer> c = R.nextBoolean() ? null : Comparator.naturalOrder();
                        if (kind == 6) { j = res(() -> Collections.binarySearch(back, k, c)); m = res(() -> listSearch(back, k, c)); }
                        else { CountingList<Integer> lj = new CountingList<>(back), lm = new CountingList<>(back);
                            j = res(() -> Collections.binarySearch(lj, k, c)) + " " + lj.gets + "/" + lj.steps; m = res(() -> listSearch(lm, k, c)) + " " + lm.gets + "/" + lm.steps; } }
                }
                jdk.append(j).append(';'); mine.append(m).append(';');
            }
            if (!jdk.toString().equals(mine.toString())) differ++;
        }
        if (print) System.out.println("  worlds 3,000 (int " + kinds[0] + ", long " + kinds[1] + ", double " + kinds[2] + ", char " + kinds[3] + ", String " + kinds[4] + ", String ignoring case " + kinds[5]
            + ", ArrayList " + kinds[6] + ", sequential list " + kinds[7] + "), calls " + String.format("%,d", calls) + "; worlds where mine and the JDK differ: " + differ);
        return differ;
    }
    static double dpick(Random R, int span) {
        return switch (R.nextInt(10)) { case 0 -> Double.NaN; case 1 -> -0.0; case 2 -> 0.0; case 3 -> Double.NEGATIVE_INFINITY; case 4 -> Double.POSITIVE_INFINITY;
            case 5 -> Double.longBitsToDouble(0x7ff8000000000000L | (1 + R.nextInt(1000)));   // a NaN with other bits
            default -> (R.nextInt(span) - span / 3) / 2.0; };
    }
    static String word(Random R) { StringBuilder s = new StringBuilder(); int L = R.nextInt(3); for (int i = 0; i < L; i++) s.append("aAbBc".charAt(R.nextInt(5))); return s.toString(); }
    static void dumpLine(String type, int f, int t, String[] a, String k, String r) {
        if (f < 0 || t > a.length || f > t) return;
        dump.println(type + "|" + f + "|" + t + "|" + String.join(",", a) + "|" + k + "|" + r);
    }
    // ---------- the famous overflow, on a real 2,147,483,639-byte array ----------
    static byte[] big;
    static String overflow() {
        if (big == null) { try { big = new byte[Integer.MAX_VALUE - 8]; Arrays.fill(big, big.length - big.length / 8, big.length, (byte) 1); } catch (OutOfMemoryError e) { return "skipped (not enough heap)"; } }
        return res(() -> core(0, big.length, m -> Integer.compare(big[m], 1)));   // any 1 the halving lands on
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        System.out.println("corners (JDK on the left; 'same' = my rebuild returned exactly the same):");
        corners(); System.out.println("corners: mine = JDK in " + cornersSame + " of " + corners);
        System.out.println("fuzz:"); fuzz(117, true); if (dump != null) dump.close(); dump = null;
        System.out.println("the 2,147,483,639-byte array (0 up to the last eighth, then 1), key 1:");
        overflow();
        if (big != null) {
            System.out.println("  JDK Arrays.binarySearch: " + Arrays.binarySearch(big, (byte) 1) + "   mine with >>> 1: " + overflow());
            BUG = 1; System.out.println("  mine with (low + high) / 2: " + overflow()); BUG = 0;
        } else System.out.println("  skipped (not enough heap)");
        System.out.println("planted bugs (each re-runs every corner, every world and the big array):");
        int caught = 0;
        for (int b = 1; b < BUGS.length; b++) {
            BUG = b; corners = 0; cornersSame = 0; corners();
            int w = fuzz(117, false); String bigr = big == null ? "" : overflow();
            BUG = 0; String bigok = big == null ? "" : overflow(); BUG = b;
            boolean bigDiff = !bigr.equals(bigok);
            int cd = corners - cornersSame; boolean c = cd > 0 || w > 0 || bigDiff; caught += c ? 1 : 0;
            System.out.printf("  %-22s corners %d, worlds %d, big array %s -> %s%n", BUGS[b], cd, w, bigDiff ? "differs" : "same", c ? "caught" : "MISSED");
        }
        BUG = 0; System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
corners (JDK on the left; 'same' = my rebuild returned exactly the same):
  int {10,20,30,40} key 5                                    JDK -1                                             mine same
  int {10,20,30,40} key 10                                   JDK 0                                              mine same
  int {10,20,30,40} key 15                                   JDK -2                                             mine same
  int {10,20,30,40} key 20                                   JDK 1                                              mine same
  int {10,20,30,40} key 25                                   JDK -3                                             mine same
  int {10,20,30,40} key 30                                   JDK 2                                              mine same
  int {10,20,30,40} key 35                                   JDK -4                                             mine same
  int {10,20,30,40} key 40                                   JDK 3                                              mine same
  int {10,20,30,40} key 45                                   JDK -5                                             mine same
  empty int[] key 7                                          JDK -1                                             mine same
  {2,2,2,2,2} key 2 (which copy?)                            JDK 2                                              mine same
  {1,2,2,2,2,2,2,3} key 2                                    JDK 3                                              mine same
  {1,3,5,7,9} range [2,4) key 1                              JDK -3                                             mine same
  {1,3,5,7,9} range [2,4) key 9                              JDK -5                                             mine same
  {1,3,5,7,9} range [2,4) key 7                              JDK 3                                              mine same
  {1,3,5,7,9} range [3,3) key 7 (empty range)                JDK -4                                             mine same
  {1,3,5,7,9} range [4,2)                                    JDK IllegalArgumentException: fromIndex(4) > toIndex(2) mine same
  {1,3,5,7,9} range [-1,3)                                   JDK ArrayIndexOutOfBoundsException: Array index out of range: -1 mine same
  {1,3,5,7,9} range [0,6)                                    JDK ArrayIndexOutOfBoundsException: Array index out of range: 6 mine same
  {1,3,5,7,9} range [-2,-5) (both wrong)                     JDK IllegalArgumentException: fromIndex(-2) > toIndex(-5) mine same
  unsorted {5,1,4,2,3} key 1 (it IS there)                   JDK -1                                             mine same
  unsorted {5,1,4,2,3} key 4                                 JDK 2                                              mine same
  double {-0.0, 0.0} key 0.0                                 JDK 1                                              mine same
  double {-0.0, 0.0} key -0.0                                JDK 0                                              mine same
  double {0.0} key -0.0                                      JDK -1                                             mine same
  double {1.0, 2.0, NaN} key NaN                             JDK 2                                              mine same
  double {1.0, 2.0, NaN} key a NaN with other bits           JDK 2                                              mine same
  double {1.0, 2.0, NaN} key +Infinity                       JDK -3                                             mine same
  (Arrays.sort puts doubles in this order: [-1.0, -0.0, 0.0, NaN])
  String {apple,Banana,cherry} natural, key Banana           JDK 1                                              mine same
  same array, CASE_INSENSITIVE_ORDER, key BANANA             JDK 1                                              mine same
  Integer {9,7,5,3,1} natural order, key 3                   JDK -1                                             mine same
  Integer {9,7,5,3,1} reverseOrder(), key 3                  JDK 3                                              mine same
  Object {1,2,3} key "2" (a String)                          JDK ClassCastException: class java.lang.String cannot be cast to class java.lang.Integer (java.lang.String and java.lang.Integer are in module java.base of loader 'bootstrap') mine same
  Integer {1,2,3} key null                                   JDK NullPointerException                           mine same
  Integer {1,null,3} key 3                                   JDK NullPointerException                           mine same
  ArrayList [10,20,30,40] key 25                             JDK -3                                             mine same
  ArrayList [10,20,30,40] key 25, comparator null            JDK -3                                             mine same
  sequential list of 4999, key near the end                  JDK 4996, get() 11, steps 11                       mine same
  sequential list of 5000, key near the end                  JDK 4997, get() 0, steps 4998                      mine same
  sequential list of 100000, key near the end                JDK 99997, get() 0, steps 100001                   mine same
corners: mine = JDK in 40 of 40
fuzz:
  worlds 3,000 (int 403, long 357, double 352, char 371, String 372, String ignoring case 404, ArrayList 366, sequential list 375), calls 24,000; worlds where mine and the JDK differ: 0
the 2,147,483,639-byte array (0 up to the last eighth, then 1), key 1:
  JDK Arrays.binarySearch: 2013265911   mine with >>> 1: 2013265911
  mine with (low + high) / 2: ArrayIndexOutOfBoundsException: Index -536870919 out of bounds for length 2147483639
planted bugs (each re-runs every corner, every world and the big array):
  MID_SIGNED_DIV         corners 0, worlds 0, big array differs -> caught
  INSERT_NO_PLUS1        corners 15, worlds 2815, big array same -> caught
  INSERT_RELATIVE        corners 3, worlds 526, big array same -> caught
  DOUBLE_PLAIN_EQUALS    corners 5, worlds 306, big array same -> caught
  LOOP_LT                corners 10, worlds 2477, big array same -> caught
  RANGECHECK_ORDER       corners 1, worlds 0, big array same -> caught
  THRESHOLD_LE           corners 1, worlds 3, big array same -> caught
  NULL_COMPARATOR_NPE    corners 5, worlds 726, big array same -> caught
  NO_TO_CHECK            corners 1, worlds 8, big array same -> caught
  ITER_GET_OFF_BY_ONE    corners 0, worlds 40, big array same -> caught
10/10 planted bugs caught
```

How to read it:
- **`int {10,20,30,40}`:** hits at 0 to 3, misses -1 to -5: a miss between index i-1 and i gives `-(i+1)`. A miss **after** all 4 gives -5, never -4 (which would decode as "insert at 3").
- **Duplicates:** `{2,2,2,2,2}` gives 2, `{1,2,2,2,2,2,2,3}` gives 3: the first probe was already a hit.
- **Ranges:** `[2,4)` key 1 gives -3 and key 9 gives -5: insertion points 2 and 4 in the whole array. An empty range `[3,3)` gives -4: insertion point 3, no element looked at.
- **The range check order:** `[-2,-5)` is wrong twice, and the error is the `IllegalArgumentException` (from > to), because that check comes first. `[0,6)` on 5 elements: `Array index out of range: 6`.
- **Unsorted:** `{5,1,4,2,3}` key 1 is **not found** (-1) though it's at index 1; key 4 is found because it happens to be the first `mid`. The Javadoc says "the results are undefined": in practice, it's this exact loop's answer.
- **Doubles:** `-0.0` and `0.0` are different keys; any NaN finds the NaN at the end; `Arrays.sort` puts NaN last and `-0.0` before `0.0`, so sorting and searching agree.
- **Comparators:** `Banana` is found with natural order because `'B'` (66) < `'a'` (97); `{9,7,5,3,1}` sorted descending is searched wrongly with natural order (-1) and correctly with `reverseOrder()` (3). The search must use the order the array was sorted by.
- **Bad keys:** a `String` key in an `Integer` array is a `ClassCastException`, a `null` key a `NullPointerException` (from `Integer.compareTo` reading `null.value`), and a `null` element too, as soon as a probe lands on it.
- **Lists:** a sequential list of 4,999 gets **11** `get()` calls (the indexed loop); at 5,000 there are **0** `get()` calls and 4,998 iterator steps (the iterator walk); at 100,000, 100,001 steps in all. (My `CountingList` is backed by an `ArrayList`, so its `get(i)` costs one step; on a real `LinkedList` each `get(i)` walks up to n/2 nodes: see section 4.)
- **Fuzz:** 0 of 3,000 worlds differ, including the unsorted ones, the invalid ranges and the counts of calls on the sequential lists.
- **The big array:** the JDK and my `>>> 1` copy both return 2,013,265,911; the `(low + high) / 2` copy reads index **-536,870,919** and crashes.
- **Planted bugs** (corners, worlds of 3,000, big array):
  - `MID_SIGNED_DIV`: `(low + high) / 2`. No corner and **no** fuzz world catches it, only the big array: the bug needs more than a billion elements. That's why it hid in real libraries for years (from memory: Joshua Bloch's 2006 post "Nearly All Binary Searches and Mergesorts are Broken" reported it in the JDK's own `Arrays.binarySearch`, fixed in JDK 6).
  - `INSERT_NO_PLUS1`: `return -low`: a miss at 0 returns 0, "found at 0" (15 corners, 2,815 worlds).
  - `INSERT_RELATIVE`: the insertion point counted from `from` (3 corners, 526 worlds: only ranged worlds can show it).
  - `DOUBLE_PLAIN_EQUALS`: no bit compare: `-0.0` finds `0.0` and NaN "finds" anything it's compared with (5 corners, 306 worlds).
  - `LOOP_LT`: `while (low < high)`: the last candidate is never looked at (10 corners, 2,477 worlds).
  - `RANGECHECK_ORDER`: `from < 0` checked first (1 corner: `[-2,-5)`; no world, because random invalid ranges rarely have both errors).
  - `THRESHOLD_LE`: `size <= 5000` uses the indexed loop at exactly 5,000: same answers, different calls (1 corner, 3 worlds).
  - `NULL_COMPARATOR_NPE`: `Collections.binarySearch(list, key, null)` throws instead of using natural order (5 corners, 726 worlds).
  - `NO_TO_CHECK`: `to > length` not checked: the search reads past the end and throws a **different** exception (`Index 5 out of bounds for length 5`) (1 corner, 8 worlds).
  - `ITER_GET_OFF_BY_ONE`: `pos < index` in `get(iterator, index)`: when the iterator already stands at `index` it steps **back** and returns the wrong element (40 worlds; no corner).

**The independent check** (`java BsLab dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check of BsLab in Python: for each dumped call (type|from|to|array|key|JDK result), two answers from scratch:
#  1. the halving loop written again in Python with Java's comparison rules (doubles: -0.0 < 0.0, every NaN equal and largest);
#  2. for sorted ranges only, the bisect module: a hit must be an equal element inside the range,
#     a miss must give -(bisect_left + 1) and no equal element may exist in the range.
import sys, struct, bisect
def dkey(h):                                      # a double's place in Java's order, from its raw bits in hex
    x = struct.unpack('>d', bytes.fromhex(h.rjust(16, '0')))[0]
    return (1, 0, 0) if x != x else (0, x, 1 if struct.pack('>d', x)[0] < 0x80 else -1)
conv = {'int': int, 'long': int, 'char': int, 'double': dkey, 'str': lambda s: s, 'strci': lambda s: s.lower()}
loop_eq = bis_ok = bis_n = n = 0; bad = []
for line in open(sys.argv[1]):
    t, f, to, arr, k, r = line.rstrip('\n').split('|'); f, to, r = int(f), int(to), int(r)
    c = conv[t]                                   # an empty field is no elements, except a String array whose range needs one ("")
    a = [c(x) for x in arr.split(',')] if arr or (t in ('str', 'strci') and to > 0) else []
    key = c(k); n += 1
    lo, hi, got = f, to - 1, None                 # 1. the loop
    while lo <= hi:
        mid = (lo + hi) // 2
        if a[mid] < key: lo = mid + 1
        elif a[mid] > key: hi = mid - 1
        else: got = mid; break
    if got is None: got = -(lo + 1)
    loop_eq += got == r
    if got != r and len(bad) < 3: bad.append(line)
    part = a[f:to]                                # 2. bisect, when the range is sorted
    if part == sorted(part):
        bis_n += 1
        if r >= 0: bis_ok += f <= r < to and a[r] == key
        else: bis_ok += -r - 1 == bisect.bisect_left(a, key, f, to) and key not in part
print(f'calls {n}: Python loop equal {loop_eq}; sorted ranges {bis_n}: bisect rules hold {bis_ok}')
for b in bad: print('  DIFF', b.strip()[:200])
```

```text
calls 10091: Python loop equal 10091; sorted ranges 9675: bisect rules hold 9675
```

All 10,091 dumped calls equal the Python loop, and all 9,675 calls on sorted ranges obey the `bisect` rules: a hit is an equal element inside the range; a miss is `-(bisect_left + 1)` with no equal element in the range. The other 416 calls were on unsorted ranges, where only the loop can say what happens.

## 4. Timed: what one lookup costs
`BsTimed` searches 1,000,000 random keys (half of them present) in each structure, best of 5 rounds after 2 warm-up rounds, and prints nanoseconds per lookup. Not JMH; one machine; other programs may share it.

```java
import java.util.*;
// Backend Day 117, timed: what one lookup costs (JDK 21). Each line: best of 5 rounds, nanoseconds per lookup, and a checksum of the answers.
public class BsTimed {
    interface Job { long run(int[] keys); }
    static void time(String name, int[] keys, Job j) {
        long sum = 0, best = Long.MAX_VALUE;
        for (int r = 0; r < 7; r++) { long t = System.nanoTime(); sum = j.run(keys); long d = System.nanoTime() - t; if (r >= 2) best = Math.min(best, d); }
        System.out.printf("  %-58s %10.1f ns  (hits %,d)%n", name, best / (double) keys.length, sum);
    }
    public static void main(String[] a) {
        Random R = new Random(1170); int N = 1_000_000;
        int[] big = new int[N]; for (int i = 0; i < N; i++) big[i] = 2 * i;            // even numbers: half the keys hit
        int[] keys = new int[1_000_000]; for (int i = 0; i < keys.length; i++) keys[i] = R.nextInt(2 * N);
        int[] small = Arrays.copyOf(big, 1000); int[] tiny = Arrays.copyOf(big, 16);
        int[] keysSmall = new int[1_000_000]; for (int i = 0; i < keysSmall.length; i++) keysSmall[i] = R.nextInt(2000);
        int[] keysTiny = new int[1_000_000]; for (int i = 0; i < keysTiny.length; i++) keysTiny[i] = R.nextInt(32);
        HashSet<Integer> set = new HashSet<>(); for (int x : big) set.add(x);
        ArrayList<Integer> al = new ArrayList<>(); for (int x : big) al.add(x);
        System.out.println("1,000,000 sorted ints, 1,000,000 random lookups:");
        time("Arrays.binarySearch(int[1,000,000])", keys, ks -> { long h = 0; for (int k : ks) if (Arrays.binarySearch(big, k) >= 0) h++; return h; });
        time("Collections.binarySearch(ArrayList<Integer> of 1,000,000)", keys, ks -> { long h = 0; for (int k : ks) if (Collections.binarySearch(al, k) >= 0) h++; return h; });
        time("HashSet<Integer>.contains (1,000,000 entries)", keys, ks -> { long h = 0; for (int k : ks) if (set.contains(k)) h++; return h; });
        System.out.println("small arrays, 1,000,000 random lookups:");
        time("Arrays.binarySearch(int[1,000])", keysSmall, ks -> { long h = 0; for (int k : ks) if (Arrays.binarySearch(small, k) >= 0) h++; return h; });
        time("linear scan of int[1,000]", keysSmall, ks -> { long h = 0; for (int k : ks) { for (int x : small) if (x == k) { h++; break; } } return h; });
        time("Arrays.binarySearch(int[16])", keysTiny, ks -> { long h = 0; for (int k : ks) if (Arrays.binarySearch(tiny, k) >= 0) h++; return h; });
        time("linear scan of int[16]", keysTiny, ks -> { long h = 0; for (int k : ks) { for (int x : tiny) if (x == k) { h++; break; } } return h; });
        System.out.println("LinkedList either side of the 5,000 threshold, 20,000 random lookups:");
        int[] k20 = Arrays.copyOf(keys, 20_000);
        for (int n : new int[]{4999, 5000}) {
            LinkedList<Integer> ll = new LinkedList<>(); for (int i = 0; i < n; i++) ll.add(2 * i);
            int[] ks2 = new int[k20.length]; for (int i = 0; i < ks2.length; i++) ks2[i] = k20[i] % (2 * n);
            time("Collections.binarySearch(LinkedList of " + String.format("%,d", n) + ")", ks2, ks -> { long h = 0; for (int k : ks) if (Collections.binarySearch(ll, k) >= 0) h++; return h; });
        }
    }
}
```

Real output (JDK 21):

```text
1,000,000 sorted ints, 1,000,000 random lookups:
  Arrays.binarySearch(int[1,000,000])                             128.0 ns  (hits 499,978)
  Collections.binarySearch(ArrayList<Integer> of 1,000,000)       407.4 ns  (hits 499,978)
  HashSet<Integer>.contains (1,000,000 entries)                    18.0 ns  (hits 499,978)
small arrays, 1,000,000 random lookups:
  Arrays.binarySearch(int[1,000])                                  44.8 ns  (hits 500,011)
  linear scan of int[1,000]                                       121.0 ns  (hits 500,011)
  Arrays.binarySearch(int[16])                                     18.1 ns  (hits 499,286)
  linear scan of int[16]                                           10.0 ns  (hits 499,286)
LinkedList either side of the 5,000 threshold, 20,000 random lookups:
  Collections.binarySearch(LinkedList of 4,999)                 21119.2 ns  (hits 9,954)
  Collections.binarySearch(LinkedList of 5,000)                 11269.9 ns  (hits 9,954)
```

Ranges over 7 runs (ns per lookup):

| Lookup | ns |
|---|---|
| `Arrays.binarySearch`, `int[1,000,000]` | 124–128 |
| `Collections.binarySearch`, `ArrayList<Integer>` of 1,000,000 | 372–407 |
| `HashSet<Integer>.contains`, 1,000,000 entries | 15.4–18.0 |
| `Arrays.binarySearch`, `int[1,000]` | 43.9–45.2 |
| linear scan, `int[1,000]` | 118–123 |
| `Arrays.binarySearch`, `int[16]` | 18.0–18.3 |
| linear scan, `int[16]` | 7.0–10.0 |
| `Collections.binarySearch`, `LinkedList` of 4,999 | 20,558–21,119 |
| `Collections.binarySearch`, `LinkedList` of 5,000 | 10,951–11,270 |

What it shows:
- **A million ints: about 20 probes, about 125 ns.** Most of that is waiting for memory: the 4 MB array doesn't fit in the fast caches, and each probe's address depends on the previous comparison, so the misses can't overlap. On 1,000 ints (4 KB, in the cache) the same 10 probes take about a third of that.
- **`ArrayList<Integer>` is about 3 times slower** than `int[]`: every probe follows a pointer to an `Integer` object somewhere else in memory, then calls `compareTo`.
- **`HashSet.contains` was the fastest here** (about 16 ns): one hash, one or two memory reads, and the reads of different lookups **can** overlap because they don't depend on each other. A sorted array wins when you need order (ranges, "next bigger", insertion points), less memory, or no boxing; not for plain "is it there?". (Why the hash set is this fast on this test is my explanation, not measured further.)
- **16 ints: the linear scan wins** (about 7 to 10 ns against 18): no unpredictable branches to guess wrong, and the whole array is one or two cache lines. At 1,000 the linear scan is nearly 3 times slower than binary search.
- **The `LinkedList` threshold is real:** 4,999 elements (the indexed loop, each `get(mid)` walking up to 2,500 nodes) costs about **twice** as much per lookup as 5,000 elements (one iterator walking about 5,000 nodes in all). Both are microseconds: binary search on a linked list is a poor idea at any size.

## 5. Patterns in production practice
1. **Sorted array + `binarySearch` for read-mostly lookups:** a price table, a list of IP ranges, a sorted `long[]` of user IDs: far less memory than a `HashSet<Long>` (8 bytes per entry against roughly 40 to 50 with boxing and table, from memory) and it answers "nearest" questions too.
2. **Insert keeping order:** `int r = Collections.binarySearch(list, x); list.add(r < 0 ? -r - 1 : r, x);` O(log n) to find, O(n) to shift; fine for small lists, use a `TreeMap`/`TreeSet` for many inserts.
3. **Ranges and "the version in force on date D":** sorted start dates + `lowerBound`/`upperBound`, or `TreeMap.floorEntry(d)` (Day 78), which does the same walk on a tree.
4. **Binary search on the answer:** "the smallest batch size that fits in 2 seconds", "the first bad commit" (`git bisect`), "the largest x with x² ≤ n": a yes/no question that flips once over a sorted range of candidates (practice P11).
5. **Always search with the comparator you sorted with**, and never on data that could be unsorted (a list someone appends to): the result is a silent wrong answer, not an exception.
6. **Don't use `binarySearch` to test presence among duplicates and then assume it's the first:** use a lower bound.
7. **Prefer `Arrays.binarySearch` over hand-written loops** in production; write your own only for lower/upper bound or "search on the answer", and then test the edges (empty, one element, key below all, key above all, all equal).
8. **Large indexes in `long`:** if you search a virtual range of `long` positions (file offsets, timestamps), use `lo + (hi - lo) / 2` or `(lo + hi) >>> 1` on non-negative longs; the overflow comes back with 64-bit sums near `Long.MAX_VALUE`.

## 6. Java built-ins used today, explained
| API | What it does |
|---|---|
| `Arrays.binarySearch(a, key)` | for `byte[]`, `char[]`, `short[]`, `int[]`, `long[]`, `float[]`, `double[]`, `Object[]`; index or `-(ins + 1)`; no range check |
| `Arrays.binarySearch(a, from, to, key)` | the same on `[from, to)`; `rangeCheck` first; the insertion point is an index into `a` |
| `Arrays.binarySearch(T[] a, [from, to,] key, comparator)` | with a `Comparator`; `null` = natural order |
| `Collections.binarySearch(list, key[, c])` | `get(mid)` if `RandomAccess` or size < 5,000, else one `ListIterator` |
| `Double.doubleToLongBits(d)` / `doubleToRawLongBits(d)` | bits with NaN made canonical / bits as stored |
| `Double.compare(a, b)` | the same total order as the search: `-0.0 < 0.0`, NaN last and equal to itself |
| `Arrays.sort(double[])` | sorts in that order too |
| `Comparator.reverseOrder()`, `String.CASE_INSENSITIVE_ORDER` | comparators used in the corners |
| `RandomAccess` | marker: "my `get(i)` is fast" |
| `AbstractSequentialList` | a `List` built on `listIterator(i)`; its `get(i)` is `listIterator(i).next()` (used by `CountingList`) |
| `TreeMap.floorKey`/`ceilingKey`, `TreeSet.floor`/`ceiling` | the "nearest" answers on a tree, O(log n) with inserts O(log n) too |

## 7. Common mistakes
1. **`(low + high) / 2`** on int indexes: overflows above about a billion elements. Use `>>> 1` or `low + (high - low) / 2`.
2. **`high = n` with `while (low <= high)`:** reads `a[n]`. Inclusive `high` needs `n - 1`; half-open `hi = n` needs `while (lo < hi)` and `hi = mid`.
3. **`low = mid` instead of `mid + 1`:** when `high == low + 1` and `a[low] < key`, `mid` is `low` again and again: an endless loop.
4. **Treating `r != -1` as "found"**: every negative number is "not found"; test `r >= 0`.
5. **Expecting the first copy among duplicates.**
6. **Forgetting the range's insertion point is absolute.**
7. **Searching with a different order than the sort**, e.g. sorted case-insensitively, searched case-sensitively.
8. **Searching unsorted data:** no exception, a wrong answer.
9. **Binary search on a `LinkedList`**, thinking it's O(log n) time: comparisons are, the walking isn't.
10. **Comparing doubles with `==` in your own search:** `-0.0 == 0.0` and `NaN != NaN`; use `Double.compare`.
11. **A comparator that isn't consistent** (e.g. `a - b` on ints that can overflow): the order the sort used isn't a real order, and the search goes the wrong way.

## 8. Every-corner checklist
- [ ] Empty array → -1; key below all → -1; key above all n → -(n+1).
- [ ] One element: hit → 0, smaller key → -1, bigger key → -2.
- [ ] Duplicates: some copy, decided by the halving; first/last needs lower/upper bound.
- [ ] Range `[from, to)`: empty range returns `-(from + 1)`; insertion point counted in the whole array.
- [ ] `from > to` → `IllegalArgumentException` (checked first), `from < 0` or `to > length` → `ArrayIndexOutOfBoundsException`.
- [ ] `double`/`float`: `-0.0 < 0.0`, all NaNs equal, NaN last; same as `Arrays.sort`.
- [ ] `Object[]`: `null` key or element → NPE when compared; wrong type → `ClassCastException`; `null` comparator → natural order.
- [ ] Unsorted input: undefined, no exception.
- [ ] `Collections.binarySearch`: `RandomAccess` or size < 5,000 → `get(mid)`; else iterator; exactly 5,000 → iterator.
- [ ] Indexes near `Integer.MAX_VALUE`: `>>> 1`.

## 9. Interview questions with answers
1. **What does `Arrays.binarySearch` return when the key is missing?** `-(insertion point) - 1`: negative for every miss, including "insert at 0" (-1). Decode with `-r - 1` or `~r`.
2. **Why not return `-insertionPoint`?** Because inserting at 0 would return 0, the same as "found at index 0".
3. **With duplicates, which index?** Whichever equal element the halving reaches first; unspecified by the Javadoc, but deterministic for the loop above.
4. **How do you find the first occurrence?** A lower bound: half-open `[lo, hi)`, `if (a[mid] < key) lo = mid + 1; else hi = mid;`, answer `lo`; check `lo < n && a[lo] == key`.
5. **Why `(low + high) >>> 1`?** The sum of two non-negative ints fits in 32 **unsigned** bits; `>>>` halves it as unsigned. `/ 2` on the wrapped negative sum gives a negative index.
6. **How are doubles compared?** `<` and `>` first; if neither, by `doubleToLongBits`: so `-0.0` is less than `0.0` and NaNs are equal and largest, matching `Arrays.sort`.
7. **Is `Collections.binarySearch` on a `LinkedList` O(log n)?** O(log n) comparisons, but O(n) node walking: below 5,000 elements by `get(mid)` (O(n log n) walking in the worst case), above by one iterator (about n steps).
8. **What is `RandomAccess`?** A marker interface: generic algorithms check `instanceof RandomAccess` to choose index-based or iterator-based code.
9. **What if the array isn't sorted?** Undefined: no exception, possibly a "not found" for a present key.
10. **Binary search vs `HashSet`?** `HashSet` is O(1) expected and was faster here for presence; a sorted array uses less memory, keeps order, and answers nearest/range questions.
11. **What's "binary search on the answer"?** Searching over candidate answers with a yes/no test that is false then true (monotonic); each test halves the candidates.

## 10. Scenario-based questions
1. **"Our tax-slab lookup returns the wrong slab for exactly the boundary incomes."** It used `binarySearch` and decoded a hit and a miss the same way; for "the slab whose start ≤ income", use `upperBound - 1` (or `TreeMap.floorEntry`).
2. **"A batch job crashed with `ArrayIndexOutOfBoundsException: Index -5...` on a 1.5-billion-entry memory-mapped index."** Hand-written `(lo + hi) / 2`: use `>>> 1`.
3. **"The dedupe step says a user isn't in the list, but I can see them."** The list was sorted by name case-insensitively and searched with natural order, or it was appended to after sorting.
4. **"Insert-in-order is slow for our 2-million-entry list."** Each insert shifts up to 2 million elements; use a `TreeSet`, or batch the inserts and sort once.
5. **"After upgrading, the 'first match' is a different row."** Code relied on which duplicate `binarySearch` returned; that changes with the array's length. Use a lower bound.
6. **"Prices with `-0.0` don't match `0.0` in our lookup."** `binarySearch(double[])` treats them as different; normalise `-0.0` to `0.0` (add `0.0`) before storing and searching.

## 11. Practice tasks and quick revision
**Practice:** [Day 117 practice problems](day-117-practice-problems.md): 12 problems (P01–P12) on decoding the result, the exact index among duplicates, lower and upper bounds, the probe path, ranges, the range-check order, doubles with `-0.0` and NaN, the overflow, keeping a list sorted, the iterator walk, binary search on the answer, and counting in a range.

**Quick revision:**
- `low = from`, `high = to - 1`, `while (low <= high)`, `mid = (low + high) >>> 1`, three-way compare, hit returns `mid`.
- Miss returns `-(low + 1)`; decode `-r - 1`; with a range the insertion point is in the whole array.
- Duplicates: some copy; first copy = lower bound (half-open loop).
- Doubles: tie-break by `doubleToLongBits`: `-0.0 < 0.0`, NaN = NaN, NaN last.
- `rangeCheck`: `from > to` first (IAE), then `from < 0`, `to > length` (AIOOBE).
- `Collections.binarySearch`: `RandomAccess` or < 5,000 → `get(mid)`; else one `ListIterator`, about n steps in all.
