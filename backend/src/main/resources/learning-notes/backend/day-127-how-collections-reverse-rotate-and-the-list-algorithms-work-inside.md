# Backend Day 127: How `Collections.reverse`, `rotate` and the Other List Algorithms Work Inside (`swap`, `fill`, `copy`, `replaceAll`, `indexOfSubList`, `frequency`, `disjoint`) (the static methods of `java.util.Collections` work on **any** `List`; inside, each one has **two versions**: an index loop with `get`/`set` for `ArrayList`-like lists (the `RandomAccess` marker) and small lists, and a `ListIterator` walk for `LinkedList`-like lists, switched by a size **threshold** (18 for reverse, 25 for fill, 100 for rotate, …); `rotate` itself has two algorithms: **cycles** that move every element once (`rotate1`) and **three reversals** (`rotate2`), and the second one has a corner the first doesn't)

**Goal:**
- Know how these methods work inside on JDK 21, with a simple equivalent and its cost: `reverse`, `swap`, `rotate` (`rotate1` and `rotate2`), `fill`, `copy`, `replaceAll`, `indexOfSubList` / `lastIndexOfSubList`, `frequency`, `disjoint`. (`shuffle` was Backend Day 119.)
- Know the corners: `rotate` with negative and huge distances, `rotate` of a `subList` to **move one element**, `copy` into `new ArrayList<>(10)` throws (capacity is not size), `swap` on `List.of` throws but on `Arrays.asList` works, `replaceAll` and `frequency` with `null`, `frequency` uses `equals` (not `==`, so `1000` counts correctly), `disjoint(x, x)`, and `disjoint` giving **different answers when you swap its arguments**.
- A finding from the box: `Collections.rotate(linkedList, Integer.MIN_VALUE)` on a `LinkedList` of 100 or more elements rotates the **wrong way** (by +2^31 instead of −2^31), while an `ArrayList` gets it right.
- Ready for: "Rotate an array by k in place", "How does `Collections.reverse` handle a `LinkedList`?", "What is `RandomAccess`?", "Why did `Collections.copy` throw?", "Why is `get(i)` in a loop slow on a `LinkedList`?", "Move an element within a list".

**Run:** `javac CollLab.java && java CollLab` on JDK 21 (about 3 s: the behaviour tour, 20,000 random cases, then 11 planted bugs). The timed part: `javac CollTimed.java && java CollTimed` (about 1.5 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read these methods of `java/util/Collections.java` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes them (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed JDK** by the lab.
- **Three ways for every input:** (1) my rebuild, written from the source; (2) the real JDK; (3) a slow **truth** that builds a new list from the definition (element i goes to `floorMod(i + d, n)`; a reversed copy; `subList(...).equals(...)` at every start; a stream count). Rebuild and JDK must agree exactly, **including the exception class and message**; the truth must agree too.
- **Inputs:** 20,000 random cases on `ArrayList` and `LinkedList` (so both the index path and the iterator path run), sizes 0–259 (both sides of every threshold), distances from −n−1 to n+1, multiples of n, near `Integer.MIN_VALUE` and `MAX_VALUE`, nulls in a quarter of the lists, and values from 1000 up (outside the `Integer` cache, so `==` and `equals` differ). **0 failed**, after one finding (below). Plus 5 fixed corner checks and the overlapping search on a 41-element `LinkedList`.
- **Counted, not guessed:** a list that counts `get` and `set` calls shows that `rotate1` does exactly **gcd(n, d) gets and n sets** (5,000 random (n, d): all 5,000 agree).
- `CollLab` printed the same output on 6 runs (md5 `120630c5`), and the pasted output is a 7th. `CollTimed`'s numbers vary between runs (3 runs: LinkedList reverse 356–457× faster than index get/set at 20,000 elements); the pasted output is a 4th run.
- **Checked by a separate program:** `java CollLab FILE` dumps 6,000 more random cases; `xcheck.py` (Python 3) recomputes rotate with **slicing** (Python's `%` is already floor-mod), reverse with `[::-1]`, the search with list slices, `frequency` with `list.count`, and the rotate1 counts with `math.gcd`: **0 differ in 30,000**. To show it can fail: without its MIN_VALUE rule it reports exactly the 29 `rotate2` cases.
- **What I changed after a run, disclosed:**
  - **The finding, not a mistake in the lab:** my first run reported 79 failed checks, all "rotate by −2,147,483,648 on a `LinkedList` of 100+": my rebuild and the JDK agreed with each other but **not** with the truth. `rotate2` computes `-distance % size`, and `-Integer.MIN_VALUE` overflows back to `Integer.MIN_VALUE`, so it rotates by +2^31; `rotate1` takes `distance % size` **first**, so it is right. The lab now expects the JDK's real behaviour for those cases and **counts** them (80 cases, 79 give a different list; Section 1.4). I did not check whether this is reported to OpenJDK; from memory I don't know of a bug report.
  - **A planted bug that crashed the lab:** `INDEXOF_NO_BACKUP` made the iterator run past the end (`NoSuchElementException`) and stopped the whole program. Every call is now wrapped so an exception becomes a comparable answer.
  - **A weak practice test:** Problem 12's first generator caught its planted bug on only 3 of 500 inputs (it needs lists with several working distances); I added periodic lists like `1 2 1 2`, and it now catches 53.
  - **Honest weak spots:** `DISJOINT_IGNORES_SETS` is caught by **2** fixed checks only (the case-insensitive `TreeSet` cases): with sets that agree with `equals`, choosing the "wrong" collection to walk changes speed, never the answer.

**What you'll be able to do after this:**
- Explain and write, from memory, in-place reverse, swap, rotation by cycles and by three reversals, and the naive sub-list search, with their costs.
- Choose the right algorithm for `ArrayList` vs `LinkedList`, and explain `RandomAccess` and the thresholds.
- Avoid the classic traps: `copy` into an empty list, `==` on boxed numbers, `disjoint` with sets that disagree about equality, and rotation by `Integer.MIN_VALUE`.

---

## 1. Simple explanation
> **In one line:** `Collections` gives every list the same toolbox; each tool asks "can I jump to any index cheaply?" (`RandomAccess`) and uses indexes if yes or the list is small, and walks with a `ListIterator` if not; `rotate` either follows cycles (each element moves once) or reverses three times.
>
> **Picture:** reorganising a row of books. On an open shelf (an `ArrayList`) you can reach any book directly. On a chain of books tied together (a `LinkedList`), reaching book 500 means walking past 499, so you walk once from each end instead.

### 1.1 The thresholds and `RandomAccess`
From the jdk21u source:

```java
private static final int BINARYSEARCH_THRESHOLD   = 5000;
private static final int REVERSE_THRESHOLD        =   18;
private static final int SHUFFLE_THRESHOLD        =    5;
private static final int FILL_THRESHOLD           =   25;
private static final int ROTATE_THRESHOLD         =  100;
private static final int COPY_THRESHOLD           =   10;
private static final int REPLACEALL_THRESHOLD     =   11;
private static final int INDEXOFSUBLIST_THRESHOLD =   35;
```

- **`RandomAccess`** is a **marker interface** (no methods): a list says "my `get(i)` is O(1)". `ArrayList`, `Vector`, `Arrays.asList` and `List.of` lists have it; `LinkedList` doesn't.
- **Below the threshold, indexes are used anyway:** on a short `LinkedList`, `get(i)` walks at most a few nodes, and the index loop is simpler. The numbers were tuned by the JDK authors (from memory, they date from Java 1.2–1.4).
- **Why it matters:** `get(i)` on a `LinkedList` walks from the nearer end, O(n). A loop of n such calls is O(n²): 20,000 elements took about 212 ms with index get/set and about 0.5 ms with iterators (Section 4).

**Simple equivalent:** `if (list instanceof RandomAccess || list.size() < T) indexLoop(); else iteratorLoop();`. Cost: one `instanceof` check.

### 1.2 `swap` and `reverse`
```java
public static void swap(List<?> list, int i, int j) {
    final List l = list;
    l.set(i, l.set(j, l.get(i)));
}
public static void reverse(List<?> list) {
    int size = list.size();
    if (size < REVERSE_THRESHOLD || list instanceof RandomAccess) {
        for (int i=0, mid=size>>1, j=size-1; i<mid; i++, j--)
            swap(list, i, j);
    } else {
        ListIterator fwd = list.listIterator();
        ListIterator rev = list.listIterator(size);
        for (int i=0, mid=list.size()>>1; i<mid; i++) {
            Object tmp = fwd.next();
            fwd.set(rev.previous());
            rev.set(tmp);
        }
    }
}
```

- **`swap` in one line:** `set` **returns the old value**. `l.set(j, l.get(i))` puts element i at j and hands back what was at j; the outer `set(i, …)` puts that at i. One `get`, two `set`s, no temporary variable. The raw `List l` is there only so the compiler accepts `set` on a `List<?>`.
- **`reverse`:** swap the ends and walk inwards, `size / 2` swaps (`>> 1` is division by 2); the middle element of an odd-length list stays. The lab counted 9 elements: 4 gets, 8 sets.
- **The iterator version:** one iterator from the front (`next`), one from the back (`previous`), and `set` writes at each iterator's last position. Each step is O(1) on a linked list.
- **Errors:** `swap` on `List.of(...)` throws `UnsupportedOperationException` (immutable; Backend Day 95); on `Arrays.asList` it works, because that list supports `set` (but not `add`); a bad index throws `IndexOutOfBoundsException: Index 5 out of bounds for length 3`.

**Simple equivalent:** `for (int i = 0, j = n - 1; i < j; i++, j--) { T t = a.get(i); a.set(i, a.get(j)); a.set(j, t); }`. Cost: O(n) time, O(1) space.

### 1.3 `rotate1`: follow the cycles
```java
public static void rotate(List<?> list, int distance) {
    if (list instanceof RandomAccess || list.size() < ROTATE_THRESHOLD)
        rotate1(list, distance);
    else
        rotate2(list, distance);
}
private static <T> void rotate1(List<T> list, int distance) {
    int size = list.size();
    if (size == 0)
        return;
    distance = distance % size;
    if (distance < 0)
        distance += size;
    if (distance == 0)
        return;

    int bound = size - distance;
    for (int cycleStart = 0, nMoved = 0; nMoved < size; cycleStart++) {
        T displaced = list.get(cycleStart);
        int i = cycleStart;
        do {
            if (i >= bound)
                i -= size;
            i += distance;
            displaced = list.set(i, displaced);
            nMoved++;
        } while (i != cycleStart);
    }
}
```

- **What rotate means:** element at index i moves to `(i + distance) mod size`. `rotate([1..7], 2)` = `[6, 7, 1, 2, 3, 4, 5]`; a negative distance rotates left.
- **Normalise the distance first:** `%` in Java keeps the sign of the left side (`-2 % 7` = −2), so add `size` if negative. This happens **before** anything is negated, so even `Integer.MIN_VALUE` works (`MIN_VALUE % 6` = −2, + 6 = 4).
- **The cycles:** pick up element 0, put it at 0 + d, pick up what was there, put it at 2d, … until you come back to the start. If gcd(n, d) = 1, one cycle visits everyone; otherwise there are **gcd(n, d)** cycles, started at 0, 1, 2, … The counter `nMoved` stops the loop after exactly n moves.
- **`bound` avoids `%` in the loop:** if `i + d` would pass the end, subtract `size` first (`i >= size - d`), so `i` never overflows.
- **Counted on the box:** n = 12, d = 4: 4 gets (one per cycle), 12 sets; n = 12, d = 5: 1 get, 12 sets.

**Simple equivalent:** `Object[] r = new Object[n]; for (i…) r[(i + d) % n] = a.get(i); for (i…) a.set(i, r[i]);`. Cost: O(n) time but O(n) extra space; `rotate1` is O(n) time and **O(1)** space, every element written exactly once.

### 1.4 `rotate2`: three reversals, and its MIN_VALUE corner
```java
private static void rotate2(List<?> list, int distance) {
    int size = list.size();
    if (size == 0)
        return;
    int mid =  -distance % size;
    if (mid < 0)
        mid += size;
    if (mid == 0)
        return;

    reverse(list.subList(0, mid));
    reverse(list.subList(mid, size));
    reverse(list);
}
```

- **The trick:** rotating right by d is the same as moving the first `mid = n − d` elements to the end. Reverse the first part, reverse the second part, reverse everything: `[1 2 3 4 | 5 6]` → `[4 3 2 1 | 6 5]` → `[5 6 1 2 3 4]`. Each reverse uses the iterator path, so this is O(n) on a linked list, where `rotate1`'s `get`/`set` jumps would be O(n²).
- **Cost:** about n swaps = 2n gets and 2n sets (the lab counted 400 + 400 for n = 200), twice the writes of `rotate1`, which is why `rotate1` is used whenever indexes are cheap.
- **The corner:** `mid = -distance % size` negates **first**. For `distance = Integer.MIN_VALUE`, `-distance` is still `Integer.MIN_VALUE` (two's complement: there is no +2,147,483,648 in an `int`), so the list is rotated by +2^31 instead of −2^31. These are the same only when n divides 2^32 (n = 128 in the lab's tour). With n = 100, element 0 should land at index 52 (`floorMod(MIN_VALUE, 100)`); `ArrayList` puts it there, `LinkedList` at 48. In the random test, 79 of 80 such cases gave a different list. In practice nobody rotates by `MIN_VALUE`, but code that computes a distance as `a - b` can overflow into it.
- **A safe version:** `int mid = (int) Math.floorMod(-(long) distance, size);` (the lab's practice Problem 4 does this).

**Simple equivalent:** three in-place reversals of ranges. Cost: O(n) time, O(1) space, about 2n element writes.

### 1.5 `fill`, `copy` and `replaceAll`
```java
public static <T> void fill(List<? super T> list, T obj) {
    int size = list.size();
    if (size < FILL_THRESHOLD || list instanceof RandomAccess) {
        for (int i=0; i<size; i++)
            list.set(i, obj);
    } else {
        ListIterator<? super T> itr = list.listIterator();
        for (int i=0; i<size; i++) {
            itr.next();
            itr.set(obj);
        }
    }
}
public static <T> void copy(List<? super T> dest, List<? extends T> src) {
    int srcSize = src.size();
    if (srcSize > dest.size())
        throw new IndexOutOfBoundsException("Source does not fit in dest");
    if (srcSize < COPY_THRESHOLD ||
        (src instanceof RandomAccess && dest instanceof RandomAccess)) {
        for (int i=0; i<srcSize; i++)
            dest.set(i, src.get(i));
    } else {
        ListIterator<? super T> di=dest.listIterator();
        ListIterator<? extends T> si=src.listIterator();
        for (int i=0; i<srcSize; i++) {
            di.next();
            di.set(si.next());
        }
    }
}
// replaceAll: the same two paths; inside each, one loop for oldVal == null (compares with ==) and one for the rest (oldVal.equals(element))
```

- **`fill` and `copy` only overwrite:** they call `set`, never `add`, so the list's size never changes. `copy` into `new ArrayList<>(10)` throws `Source does not fit in dest`: the 10 is the **capacity** (room in the backing array, Backend Day 77), the size is 0. `copy(dest [0, 0, 0], src [1, 2])` gives `[1, 2, 0]`: the rest stays.
- **`copy` needs both lists to be `RandomAccess`** for the index path (or a short source), because it indexes into both.
- **`replaceAll(list, old, new)`** returns `true` if anything changed. A `null` old value gets its own loop with `==`, because `null.equals(...)` would throw `NullPointerException`. (Don't confuse it with `List.replaceAll(UnaryOperator)`, which applies a function to every element.)
- **`Collections.nCopies(n, x)`** is the opposite of `fill`: an immutable list that stores x **once** and answers n `get`s (from memory, it's a small inner class; the lab uses it as the truth for `fill`).

**Simple equivalent:** index loops. Cost: O(n) time, O(1) space.

### 1.6 `indexOfSubList`: the naive search, with a backing-up iterator
```java
public static int indexOfSubList(List<?> source, List<?> target) {
    int sourceSize = source.size();
    int targetSize = target.size();
    int maxCandidate = sourceSize - targetSize;
    if (sourceSize < INDEXOFSUBLIST_THRESHOLD ||
        (source instanceof RandomAccess&&target instanceof RandomAccess)) {
    nextCand:
        for (int candidate = 0; candidate <= maxCandidate; candidate++) {
            for (int i=0, j=candidate; i<targetSize; i++, j++)
                if (!eq(target.get(i), source.get(j)))
                    continue nextCand;
            return candidate;
        }
    } else {
        ListIterator<?> si = source.listIterator();
    nextCand:
        for (int candidate = 0; candidate <= maxCandidate; candidate++) {
            ListIterator<?> ti = target.listIterator();
            for (int i=0; i<targetSize; i++) {
                if (!eq(ti.next(), si.next())) {
                    for (int j=0; j<i; j++)
                        si.previous();
                    continue nextCand;
                }
            }
            return candidate;
        }
    }
    return -1;
}
```

- **Try every start:** for each candidate start, compare the target element by element; the labelled `continue nextCand` jumps to the next start at the first mismatch. Worst case O(n × m) (e.g. 40 ones then a 2, searching for `1 1 2`: found at 38 after many partial matches). There is no KMP-style skipping here: after a mismatch it simply tries the next start.
- **`eq(a, b)`** is `a == null ? b == null : a.equals(b)`: nulls are allowed in both lists.
- **The iterator version must back up:** after a partial match of i elements, the source iterator is i elements too far, so it calls `previous()` i times. Without that (`INDEXOF_NO_BACKUP`), overlapping matches are missed and the iterator can even run off the end (`NoSuchElementException`, which crashed my first lab run).
- **Corners:** an empty target is found at **0** (and `lastIndexOfSubList` finds it at `size`); a target longer than the source gives −1 at once (`maxCandidate < 0`).

**Simple equivalent:** `for (c = 0; c + m <= n; c++) if (source.subList(c, c + m).equals(target)) return c;`. Cost: O(n × m) time, O(1) space.

### 1.7 `frequency` and `disjoint`
```java
public static int frequency(Collection<?> c, Object o) {
    int result = 0;
    if (o == null) {
        for (Object e : c)
            if (e == null)
                result++;
    } else {
        for (Object e : c)
            if (o.equals(e))
                result++;
    }
    return result;
}
public static boolean disjoint(Collection<?> c1, Collection<?> c2) {
    Collection<?> contains = c2;
    Collection<?> iterate = c1;
    if (c1 instanceof Set) {
        iterate = c2;
        contains = c1;
    } else if (!(c2 instanceof Set)) {
        int c1size = c1.size();
        int c2size = c2.size();
        if (c1size == 0 || c2size == 0) {
            return true;
        }
        if (c1size > c2size) {
            iterate = c2;
            contains = c1;
        }
    }
    for (Object e : iterate) {
        if (contains.contains(e)) {
            return false;
        }
    }
    return true;
}
```

- **`frequency` uses `equals`:** two `Integer` objects holding 1000 are different objects (`==` is false; the cache covers only −128..127, Backend Day 98) but equal, so `frequency([1000, 1000, 5], 1000)` is 2. With `==` (`FREQUENCY_IDENTITY`) it would be 0. O(n), always walks everything.
- **`disjoint` picks which collection to ask `contains`:** a `Set`'s `contains` is fast (O(1) or O(log n)), a `List`'s is O(n). So: if c1 is a Set, ask c1 and walk c2; if neither is a Set, walk the **smaller** one; stop at the first common element.
- **The asymmetry:** the answer depends on whose `contains` is used. A `TreeSet` with `String.CASE_INSENSITIVE_ORDER` thinks `"a"` and `"A"` are the same, a `HashSet` doesn't. `disjoint(HashSet[a], TreeSet(CI)[A])` asks the HashSet: **true**. `disjoint(TreeSet(CI)[A], HashSet[a])` asks the TreeSet: **false**. Both are "correct" by their own rules; the Javadoc warns about collections with different equality (from memory).
- **`disjoint(x, x)`** is true only when x is empty.

**Simple equivalent:** `for (Object e : small) if (big.contains(e)) return false; return true;`. Cost: O(|iterate| × cost of contains).

## 2. Key definitions
- **`RandomAccess`:** a marker interface meaning "`get(i)` is fast"; used to choose the index or iterator path.
- **`ListIterator`:** an iterator that can go both ways (`next`, `previous`) and replace the last element it returned (`set`).
- **Threshold:** the list size below which the index path is used even without `RandomAccess`.
- **Rotation by d:** element i moves to `(i + d) mod n`; negative d rotates left.
- **Cycle (of a rotation):** the positions 0, d, 2d, … mod n visited before returning to the start; there are gcd(n, d) of them, each of length n / gcd(n, d).
- **gcd (greatest common divisor):** the largest number dividing both; gcd(12, 4) = 4.
- **Two's complement overflow:** `int` runs from −2^31 to 2^31 − 1, so `-Integer.MIN_VALUE` wraps back to `Integer.MIN_VALUE`.
- **Capacity vs size:** capacity is the room in the backing array; size is how many elements the list holds.

## 3. The program: the rebuild, next to the JDK and a slow truth
```java
import java.io.*;
import java.util.*;
import java.util.function.*;

// Backend Day 127: the java.util.Collections list algorithms, rebuilt from the jdk21u source and compared with the real JDK and a slow truth:
// reverse, swap, rotate (rotate1 / rotate2), fill, copy, replaceAll, indexOfSubList, frequency, disjoint. "java CollLab FILE" also writes a dump.
public class CollLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final int REVERSE_THRESHOLD = 18, FILL_THRESHOLD = 25, ROTATE_THRESHOLD = 100, COPY_THRESHOLD = 10, REPLACEALL_THRESHOLD = 11, INDEXOFSUBLIST_THRESHOLD = 35;

    // ---------- the rebuild (same structure as Collections.java in jdk21u) ----------
    @SuppressWarnings({"rawtypes", "unchecked"})
    static void swap(List<?> list, int i, int j) {
        final List l = list;
        if (bug("SWAP_TWO_GETS")) { l.set(i, l.get(j)); l.set(j, l.get(i)); return; }   // the first set overwrites what the second needs
        l.set(i, l.set(j, l.get(i)));                              // set returns the old value: one get, two sets
    }
    @SuppressWarnings({"rawtypes", "unchecked"})
    static void reverse(List<?> list) {
        int size = list.size();
        if (size < REVERSE_THRESHOLD || list instanceof RandomAccess) {
            for (int i = 0, mid = bug("REVERSE_TO_SIZE") ? size : size >> 1, j = size - 1; i < mid; i++, j--) swap(list, i, j);
        } else {
            ListIterator fwd = list.listIterator(), rev = list.listIterator(size);
            for (int i = 0, mid = list.size() >> 1; i < mid; i++) { Object tmp = fwd.next(); fwd.set(rev.previous()); rev.set(tmp); }
        }
    }
    static void rotate(List<?> list, int distance) {
        if (list instanceof RandomAccess || list.size() < ROTATE_THRESHOLD) rotate1(list, distance); else rotate2(list, distance);
    }
    static <T> void rotate1(List<T> list, int distance) {
        int size = list.size();
        if (size == 0) return;
        distance = distance % size;
        if (distance < 0 && !bug("ROTATE_NO_NEGATIVE_FIX")) distance += size;
        if (distance == 0) return;
        int bound = size - distance;
        for (int cycleStart = 0, nMoved = 0; nMoved < size; cycleStart++) {   // gcd(size, distance) cycles
            T displaced = list.get(cycleStart);
            int i = cycleStart;
            do {
                if (i >= bound) i -= size;                       // i + distance would pass the end: wrap without %
                i += distance;
                displaced = list.set(i, displaced);              // put the carried element down, pick up the one that was there
                nMoved++;
            } while (i != cycleStart);
            if (bug("ROTATE_ONE_CYCLE")) break;                  // forgets that there can be several cycles
        }
    }
    static void rotate2(List<?> list, int distance) {
        int size = list.size();
        if (size == 0) return;
        int mid = (bug("ROTATE2_MID_SIGN") ? distance : -distance) % size;
        if (mid < 0) mid += size;
        if (mid == 0) return;
        reverse(list.subList(0, mid)); reverse(list.subList(mid, size)); reverse(list);   // three reversals
    }
    static <T> void fill(List<? super T> list, T obj) {
        int size = list.size(), end = bug("FILL_SKIPS_LAST") ? size - 1 : size;
        if (size < FILL_THRESHOLD || list instanceof RandomAccess) { for (int i = 0; i < end; i++) list.set(i, obj); }
        else { ListIterator<? super T> it = list.listIterator(); for (int i = 0; i < end; i++) { it.next(); it.set(obj); } }
    }
    static <T> void copy(List<? super T> dest, List<? extends T> src) {
        int srcSize = src.size();
        if (srcSize > dest.size() && !bug("COPY_NO_SIZE_CHECK")) throw new IndexOutOfBoundsException("Source does not fit in dest");
        if (srcSize < COPY_THRESHOLD || (src instanceof RandomAccess && dest instanceof RandomAccess)) { for (int i = 0; i < srcSize; i++) dest.set(i, src.get(i)); }
        else { ListIterator<? super T> di = dest.listIterator(); ListIterator<? extends T> si = src.listIterator(); for (int i = 0; i < srcSize; i++) { di.next(); di.set(si.next()); } }
    }
    static <T> boolean replaceAll(List<T> list, T oldVal, T newVal) {
        boolean result = false; int size = list.size();
        if (size < REPLACEALL_THRESHOLD || list instanceof RandomAccess) {
            if (oldVal == null && !bug("REPLACEALL_NO_NULL_CASE")) { for (int i = 0; i < size; i++) if (list.get(i) == null) { list.set(i, newVal); result = true; } }
            else { for (int i = 0; i < size; i++) if (oldVal.equals(list.get(i))) { list.set(i, newVal); result = true; } }
        } else {
            ListIterator<T> it = list.listIterator();
            if (oldVal == null && !bug("REPLACEALL_NO_NULL_CASE")) { for (int i = 0; i < size; i++) if (it.next() == null) { it.set(newVal); result = true; } }
            else { for (int i = 0; i < size; i++) if (oldVal.equals(it.next())) { it.set(newVal); result = true; } }
        }
        return result;
    }
    static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b); }
    static int indexOfSubList(List<?> source, List<?> target) {
        int sourceSize = source.size(), targetSize = target.size(), maxCandidate = sourceSize - targetSize;
        if (sourceSize < INDEXOFSUBLIST_THRESHOLD || (source instanceof RandomAccess && target instanceof RandomAccess)) {
            nextCand:
            for (int candidate = 0; candidate <= maxCandidate; candidate++) {
                for (int i = 0, j = candidate; i < targetSize; i++, j++) if (!eq(target.get(i), source.get(j))) continue nextCand;
                return candidate;
            }
        } else {
            ListIterator<?> si = source.listIterator();
            nextCand:
            for (int candidate = 0; candidate <= maxCandidate; candidate++) {
                ListIterator<?> ti = target.listIterator();
                for (int i = 0; i < targetSize; i++) {
                    if (!eq(ti.next(), si.next())) {
                        if (!bug("INDEXOF_NO_BACKUP")) for (int j = 0; j < i; j++) si.previous();   // back to candidate + 1
                        continue nextCand;
                    }
                }
                return candidate;
            }
        }
        return -1;
    }
    static int frequency(Collection<?> c, Object o) {
        int result = 0;
        if (o == null) { for (Object e : c) if (e == null) result++; }
        else for (Object e : c) if (bug("FREQUENCY_IDENTITY") ? o == e : o.equals(e)) result++;
        return result;
    }
    static boolean disjoint(Collection<?> c1, Collection<?> c2) {
        Collection<?> contains = c2, iterate = c1;
        if (c1 instanceof Set && !bug("DISJOINT_IGNORES_SETS")) { iterate = c2; contains = c1; }
        else if (!(c2 instanceof Set)) {
            int c1size = c1.size(), c2size = c2.size();
            if (c1size == 0 || c2size == 0) return true;
            if (c1size > c2size) { iterate = c2; contains = c1; }
        }
        for (Object e : iterate) if (contains.contains(e)) return false;
        return true;
    }

    // ---------- a list that counts get/set calls; RandomAccess or not ----------
    static class Counting<T> extends AbstractList<T> {
        final List<T> in; long gets, sets;
        Counting(List<T> in) { this.in = in; }
        public T get(int i) { gets++; return in.get(i); }
        public T set(int i, T v) { sets++; return in.set(i, v); }
        public int size() { return in.size(); }
    }
    static class CountingRA<T> extends Counting<T> implements RandomAccess { CountingRA(List<T> in) { super(in); } }

    // ---------- slow truths: new lists built from the definition ----------
    static List<Integer> rotTruth(List<Integer> a, long d) {
        int n = a.size(); Integer[] r = new Integer[n];
        for (int i = 0; i < n; i++) r[(int) Math.floorMod(i + d, (long) n)] = a.get(i);   // element i moves to (i + d) mod n
        return Arrays.asList(r);
    }
    static int indexTruth(List<Integer> s, List<Integer> t) {
        for (int c = 0; c + t.size() <= s.size(); c++) if (s.subList(c, c + t.size()).equals(t)) return c;
        return -1;
    }
    static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }

    // ---------- comparison helpers ----------
    static String res(Supplier<Object> f) {
        try { return String.valueOf(f.get()); } catch (RuntimeException e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
    }
    static List<Integer> randList(Random r, int n, int values, boolean nulls) {
        List<Integer> a = new ArrayList<>();
        for (int i = 0; i < n; i++) a.add(nulls && r.nextInt(8) == 0 ? null : r.nextInt(values) + (r.nextBoolean() ? 1000 : 0));   // 1000+: outside the Integer cache
        return a;
    }
    static List<Integer> kind(int k, List<Integer> a) { return k == 0 ? new ArrayList<>(a) : new LinkedList<>(a); }
    static long fails, quirkCases, quirkWrong; static List<String> failNotes = new ArrayList<>();
    static void same(String what, String mine, String jdk, String truth) {
        if (!mine.equals(jdk) || (truth != null && !truth.equals(jdk))) { fails++; if (failNotes.size() < 3) failNotes.add(what + ": mine " + mine + " | jdk " + jdk + " | truth " + truth); }
    }

    static long randomChecks(int cases, long seed, PrintWriter dump) {
        fails = 0; quirkCases = 0; quirkWrong = 0; failNotes.clear();
        Random r = new Random(seed);
        for (int q = 0; q < cases; q++) {
            int n = r.nextInt(4) == 0 ? r.nextInt(260) : r.nextInt(12), values = 1 + r.nextInt(r.nextBoolean() ? 3 : 50);
            List<Integer> base = randList(r, n, values, r.nextInt(4) == 0);
            int k = r.nextInt(2);
            int d = switch (r.nextInt(6)) { case 0 -> r.nextInt(2 * n + 3) - n - 1; case 1 -> Integer.MIN_VALUE + r.nextInt(3); case 2 -> Integer.MAX_VALUE - r.nextInt(3); case 3 -> n * r.nextInt(3); default -> r.nextInt(25) - 12; };
            // reverse
            List<Integer> m1 = kind(k, base), j1 = kind(k, base); reverse(m1); Collections.reverse(j1);
            List<Integer> t1 = new ArrayList<>(base); { List<Integer> tt = new ArrayList<>(); for (int i = n - 1; i >= 0; i--) tt.add(base.get(i)); t1 = tt; }
            same("reverse", m1.toString(), j1.toString(), t1.toString());
            // rotate (both paths: ArrayList -> rotate1, LinkedList of 100+ -> rotate2)
            List<Integer> m2 = kind(k, base), j2 = kind(k, base); final int dd = d;
            String a2 = res(() -> { rotate(m2, dd); return m2; }), b2 = res(() -> { Collections.rotate(j2, dd); return j2; });
            boolean quirk = k == 1 && n >= ROTATE_THRESHOLD && d == Integer.MIN_VALUE;   // rotate2 negates the distance: -MIN_VALUE overflows to MIN_VALUE
            String tr = n == 0 ? "[]" : rotTruth(base, quirk ? 2147483648L : d).toString();
            if (quirk) { quirkCases++; if (!tr.equals(rotTruth(base, d).toString())) quirkWrong++; }
            same("rotate " + d + (k == 1 && n >= ROTATE_THRESHOLD ? " (rotate2)" : " (rotate1)"), a2, b2, tr);
            // swap
            if (n > 0) { int i = r.nextInt(n), j = r.nextInt(n); List<Integer> m3 = kind(k, base), j3 = kind(k, base); swap(m3, i, j); Collections.swap(j3, i, j);
                List<Integer> t3 = new ArrayList<>(base); Integer x = t3.get(i); t3.set(i, t3.get(j)); t3.set(j, x); same("swap", m3.toString(), j3.toString(), t3.toString()); }
            // fill
            List<Integer> m4 = kind(k, base), j4 = kind(k, base); fill(m4, 7); Collections.fill(j4, 7);
            same("fill", m4.toString(), j4.toString(), Collections.nCopies(n, 7).toString());
            // copy (sometimes the source is too long)
            List<Integer> src = randList(r, r.nextInt(n + 3), values, false), m5 = kind(k, base), j5 = kind(k, base); List<Integer> s5 = kind(1 - k, src);
            String a5 = res(() -> { copy(m5, s5); return m5; }), b5 = res(() -> { Collections.copy(j5, s5); return j5; });
            String t5; if (src.size() > n) t5 = "IndexOutOfBoundsException: Source does not fit in dest"; else { List<Integer> tt = new ArrayList<>(base); for (int i = 0; i < src.size(); i++) tt.set(i, src.get(i)); t5 = tt.toString(); }
            same("copy", a5, b5, t5);
            // replaceAll (old value may be null)
            Integer oldV = r.nextInt(3) == 0 ? null : (n > 0 && r.nextBoolean() ? base.get(r.nextInt(n)) : Integer.valueOf(r.nextInt(values) + 1000)), newV = r.nextBoolean() ? null : -1;
            List<Integer> m6 = kind(k, base), j6 = kind(k, base);
            String a6 = res(() -> replaceAll(m6, oldV, newV) + " " + m6), b6 = res(() -> Collections.replaceAll(j6, oldV, newV) + " " + j6);
            List<Integer> tt6 = new ArrayList<>(); boolean ch = false; for (Integer e : base) { if (Objects.equals(e, oldV)) { tt6.add(newV); ch = true; } else tt6.add(e); }
            same("replaceAll", a6, b6, ch + " " + tt6);
            // indexOfSubList: the target is often a real piece of the source
            List<Integer> tgt = n > 0 && r.nextBoolean() ? new ArrayList<>(base.subList(r.nextInt(n), n)).subList(0, 0) : randList(r, r.nextInt(4), values, false);
            if (n > 0 && r.nextBoolean()) { int s = r.nextInt(n); tgt = new ArrayList<>(base.subList(s, Math.min(n, s + 1 + r.nextInt(4)))); }
            List<Integer> srcL = kind(k, base), tgtL = kind(k, tgt);
            same("indexOfSubList", res(() -> indexOfSubList(srcL, tgtL)), res(() -> Collections.indexOfSubList(srcL, tgtL)), String.valueOf(indexTruth(base, tgt)));
            // frequency (values from 1000 up are distinct objects with equal values)
            Integer probe = r.nextInt(3) == 0 ? null : Integer.valueOf(r.nextInt(values) + (r.nextBoolean() ? 1000 : 0));
            long tf = base.stream().filter(e -> Objects.equals(e, probe)).count();
            same("frequency", String.valueOf(frequency(base, probe)), String.valueOf(Collections.frequency(base, probe)), String.valueOf(tf));
            // disjoint: lists, HashSets and TreeSets (natural order: same answers as equals)
            List<Integer> other = randList(r, r.nextInt(6), values, false); Collection<Integer> c1 = r.nextBoolean() ? new HashSet<>(other) : other;
            Collection<Integer> c2 = r.nextInt(3) == 0 ? new TreeSet<>(base.stream().filter(Objects::nonNull).toList()) : base;
            boolean td = c1.stream().noneMatch(e -> c2.contains(e));
            same("disjoint", String.valueOf(disjoint(c1, c2)), String.valueOf(Collections.disjoint(c1, c2)), String.valueOf(td));
            if (dump != null) dump.println(k + "|" + base + "|" + d + "|" + b2 + "|" + j1 + "|" + tgt + "|" + Collections.indexOfSubList(base, tgt) + "|" + probe + "|" + Collections.frequency(base, probe) + "|" + gcdLine(n, d));
        }
        return fails;
    }
    static String gcdLine(int n, int d) {                          // the number of cycles rotate1 walks, counted on a counting list
        if (n == 0) return "0 0";
        Counting<Integer> c = new CountingRA<>(new ArrayList<>(Collections.nCopies(n, 0))); rotate1(c, d);
        return c.gets + " " + c.sets;
    }

    static long fixedChecks(boolean print) {                       // corners with known answers (some planted bugs show only here)
        long f = 0;
        List<String> ci1 = new ArrayList<>(List.of("a")); Set<String> hs = new HashSet<>(ci1); TreeSet<String> ts = new TreeSet<>(String.CASE_INSENSITIVE_ORDER); ts.add("A");
        String[][] exp = {
            {"disjoint(HashSet[a], TreeSet(CI)[A])", String.valueOf(disjoint(hs, ts)), String.valueOf(Collections.disjoint(hs, ts))},
            {"disjoint(TreeSet(CI)[A], HashSet[a])", String.valueOf(disjoint(ts, hs)), String.valueOf(Collections.disjoint(ts, hs))},
            {"disjoint(List[a], TreeSet(CI)[A])", String.valueOf(disjoint(ci1, ts)), String.valueOf(Collections.disjoint(ci1, ts))},
            {"replaceAll([null, 1, null], null, 9)", res(() -> { List<Integer> l = new ArrayList<>(Arrays.asList(null, 1, null)); return replaceAll(l, null, 9) + " " + l; }),
                res(() -> { List<Integer> l = new ArrayList<>(Arrays.asList(null, 1, null)); return Collections.replaceAll(l, null, 9) + " " + l; })},
            {"copy(new ArrayList<>(10), [1, 2])", res(() -> { List<Integer> l = new ArrayList<>(10); copy(l, List.of(1, 2)); return l; }), res(() -> { List<Integer> l = new ArrayList<>(10); Collections.copy(l, List.of(1, 2)); return l; })},
        };
        for (String[] e : exp) { if (!e[1].equals(e[2])) f++; if (print) System.out.printf("  %-40s mine %-28s jdk %s%n", e[0], e[1], e[2]); }
        // overlapping sublist search on a LinkedList longer than 35 (the iterator path must back up)
        List<Integer> s = new LinkedList<>(Collections.nCopies(40, 1)); s.add(2); LinkedList<Integer> t = new LinkedList<>(List.of(1, 1, 2));
        String a = res(() -> indexOfSubList(s, t)), b = res(() -> Collections.indexOfSubList(s, t)); if (!a.equals(b)) f++;
        if (print) System.out.println("  indexOfSubList(LinkedList 40 x 1 then 2, [1, 1, 2]): mine " + a + ", jdk " + b + " (the iterator path backs up after each partial match)");
        return f;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. The JDK's behaviour, corner by corner ==");
        List<Integer> l = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7));
        Collections.rotate(l, 2); System.out.println("rotate([1..7], 2)  = " + l + "   (element i moves to (i + 2) mod 7)");
        l = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7)); Collections.rotate(l, -2); System.out.println("rotate([1..7], -2) = " + l + "   (= rotate by 5)");
        l = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7)); Collections.rotate(l.subList(1, 5), -1); System.out.println("rotate(subList(1, 5), -1) = " + l + "   (moves 2 from index 1 to index 4)");
        l = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6)); Collections.rotate(l, Integer.MIN_VALUE); System.out.println("rotate([1..6], Integer.MIN_VALUE) = " + l + "   (MIN_VALUE % 6 = " + Integer.MIN_VALUE % 6 + ", + 6 = " + (Integer.MIN_VALUE % 6 + 6) + ")");
        for (int n : new int[] {100, 128, 150}) {
            List<Integer> al = new ArrayList<>(), ll = new LinkedList<>(); for (int i = 0; i < n; i++) { al.add(i); ll.add(i); }
            Collections.rotate(al, Integer.MIN_VALUE); Collections.rotate(ll, Integer.MIN_VALUE);
            System.out.printf("rotate(0..%d, MIN_VALUE): element 0 should land at floorMod(MIN_VALUE, %d) = %d; ArrayList (rotate1) puts it at %d, LinkedList (rotate2) at %d%n",
                n - 1, n, Math.floorMod((long) Integer.MIN_VALUE, (long) n), al.indexOf(0), ll.indexOf(0));
        }
        for (int[] nd : new int[][] {{12, 4}, {12, 5}, {10, 6}, {7, 3}}) {
            Counting<Integer> c = new CountingRA<>(new ArrayList<>(Collections.nCopies(nd[0], 0))); rotate1(c, nd[1]);
            System.out.printf("rotate1 n=%2d d=%d: %d gets (one per cycle), %d sets (one per element); gcd(%d, %d) = %d%n", nd[0], nd[1], c.gets, c.sets, nd[0], nd[1], gcd(nd[0], nd[1]));
        }
        Counting<Integer> c2 = new Counting<>(new ArrayList<>(Collections.nCopies(200, 0))); rotate(c2, 30);
        System.out.println("rotate(non-RandomAccess list of 200, 30) -> rotate2 (three reversals): " + c2.gets + " gets, " + c2.sets + " sets (rotate1 would use " + gcd(200, 30) + " gets, 200 sets)");
        Counting<Integer> c3 = new CountingRA<>(new ArrayList<>(Collections.nCopies(9, 0))); Collections.reverse(c3);
        System.out.println("reverse(9 elements): " + c3.gets + " gets, " + c3.sets + " sets (4 swaps; the middle stays)");
        System.out.println("swap on List.of(1, 2): " + res(() -> { Collections.swap(List.of(1, 2), 0, 1); return "ok"; }));
        System.out.println("swap on Arrays.asList(1, 2): " + res(() -> { List<Integer> a = Arrays.asList(1, 2); Collections.swap(a, 0, 1); return a; }) + " (set is allowed, add is not)");
        System.out.println("swap(list, 0, 5) on 3 elements: " + res(() -> { Collections.swap(new ArrayList<>(List.of(1, 2, 3)), 0, 5); return "ok"; }));
        System.out.println("copy(new ArrayList<>(10), [1, 2]): " + res(() -> { List<Integer> a = new ArrayList<>(10); Collections.copy(a, List.of(1, 2)); return a; }) + " (capacity is not size)");
        System.out.println("copy(dest [0, 0, 0], src [1, 2]) = " + res(() -> { List<Integer> a = new ArrayList<>(List.of(0, 0, 0)); Collections.copy(a, List.of(1, 2)); return a; }) + " (the rest of dest stays)");
        System.out.println("replaceAll([1, null, 1], 1, 5) = " + res(() -> { List<Integer> a = new ArrayList<>(Arrays.asList(1, null, 1)); return Collections.replaceAll(a, 1, 5) + " " + a; }));
        System.out.println("indexOfSubList([1, 2, 1, 2, 3], [1, 2, 3]) = " + Collections.indexOfSubList(List.of(1, 2, 1, 2, 3), List.of(1, 2, 3)) + ", lastIndexOfSubList([1, 2, 1, 2], [1, 2]) = " + Collections.lastIndexOfSubList(List.of(1, 2, 1, 2), List.of(1, 2)) + ", empty target = " + Collections.indexOfSubList(List.of(1), List.of()));
        Integer big1 = 1000, big2 = Integer.valueOf(1000) + 0; List<Integer> fl = new ArrayList<>(List.of(big2, big2, 5));
        System.out.println("frequency([1000, 1000, 5], 1000) = " + Collections.frequency(fl, big1) + " (equals, not ==: big1 == fl.get(0) is " + (big1 == fl.get(0)) + ")");
        System.out.println("frequency on a list with nulls, null = " + Collections.frequency(Arrays.asList(null, 1, null), null));
        List<Integer> same = new ArrayList<>(List.of(1)); System.out.println("disjoint(x, x) = " + Collections.disjoint(same, same) + "; disjoint(empty, empty) = " + Collections.disjoint(List.of(), List.of()));
        System.out.println("fill(LinkedList of 30, 'x') walks a ListIterator (30 >= FILL_THRESHOLD 25): " + res(() -> { List<String> a = new LinkedList<>(Collections.nCopies(30, "a")); Collections.fill(a, "x"); return a.stream().distinct().toList(); }));

        System.out.println("\n== 2. Rebuild = JDK = slow truth ==");
        long f = randomChecks(20000, 127, null) + fixedChecks(true);
        System.out.println("20,000 random cases x 9 methods (ArrayList and LinkedList, sizes 0-259, distances incl. MIN_VALUE/MAX_VALUE, nulls, values >= 1000): failed " + fails);
        System.out.println("rotate2 cases with distance MIN_VALUE: " + quirkCases + "; the JDK rotated them by +2^31 instead of -2^31, which is a different list in " + quirkWrong + " (the same list only when n divides 2^32 or repeated values hide it)");
        System.out.println("failed checks in total: " + f); failNotes.forEach(x -> System.out.println("  " + x));
        long cyc = 0, cycBad = 0; Random r = new Random(5);
        for (int q = 0; q < 5000; q++) { int n = 1 + r.nextInt(300), d = r.nextInt(2 * n) - n; Counting<Integer> c = new CountingRA<>(new ArrayList<>(Collections.nCopies(n, 0))); rotate1(c, d);
            int dm = Math.floorMod(d, n); cyc++; if (dm != 0 && (c.gets != gcd(n, dm) || c.sets != n) || dm == 0 && c.gets + c.sets != 0) cycBad++; }
        System.out.println("rotate1 on 5,000 random (n, d): gets = gcd(n, d mod n) and sets = n (or 0 and 0 when d mod n = 0): " + (cyc - cycBad) + " of " + cyc);

        System.out.println("\n== 3. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"SWAP_TWO_GETS", "REVERSE_TO_SIZE", "ROTATE_NO_NEGATIVE_FIX", "ROTATE_ONE_CYCLE", "ROTATE2_MID_SIGN", "FILL_SKIPS_LAST", "COPY_NO_SIZE_CHECK",
            "REPLACEALL_NO_NULL_CASE", "INDEXOF_NO_BACKUP", "FREQUENCY_IDENTITY", "DISJOINT_IGNORES_SETS"};
        int caught = 0;
        for (String b : bugs) { BUG = b; long n = randomChecks(3000, 99, null) + fixedChecks(false); BUG = ""; if (n > 0) caught++; System.out.printf("  %-24s failed checks: %,d%s%n", b, n, n > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);
        if (args.length > 0) try (PrintWriter out = new PrintWriter(args[0])) { randomChecks(6000, 777, out); }
    }
}
```

Real output (JDK 21):

```text
== 1. The JDK's behaviour, corner by corner ==
rotate([1..7], 2)  = [6, 7, 1, 2, 3, 4, 5]   (element i moves to (i + 2) mod 7)
rotate([1..7], -2) = [3, 4, 5, 6, 7, 1, 2]   (= rotate by 5)
rotate(subList(1, 5), -1) = [1, 3, 4, 5, 2, 6, 7]   (moves 2 from index 1 to index 4)
rotate([1..6], Integer.MIN_VALUE) = [3, 4, 5, 6, 1, 2]   (MIN_VALUE % 6 = -2, + 6 = 4)
rotate(0..99, MIN_VALUE): element 0 should land at floorMod(MIN_VALUE, 100) = 52; ArrayList (rotate1) puts it at 52, LinkedList (rotate2) at 48
rotate(0..127, MIN_VALUE): element 0 should land at floorMod(MIN_VALUE, 128) = 0; ArrayList (rotate1) puts it at 0, LinkedList (rotate2) at 0
rotate(0..149, MIN_VALUE): element 0 should land at floorMod(MIN_VALUE, 150) = 52; ArrayList (rotate1) puts it at 52, LinkedList (rotate2) at 98
rotate1 n=12 d=4: 4 gets (one per cycle), 12 sets (one per element); gcd(12, 4) = 4
rotate1 n=12 d=5: 1 gets (one per cycle), 12 sets (one per element); gcd(12, 5) = 1
rotate1 n=10 d=6: 2 gets (one per cycle), 10 sets (one per element); gcd(10, 6) = 2
rotate1 n= 7 d=3: 1 gets (one per cycle), 7 sets (one per element); gcd(7, 3) = 1
rotate(non-RandomAccess list of 200, 30) -> rotate2 (three reversals): 400 gets, 400 sets (rotate1 would use 10 gets, 200 sets)
reverse(9 elements): 4 gets, 8 sets (4 swaps; the middle stays)
swap on List.of(1, 2): UnsupportedOperationException: null
swap on Arrays.asList(1, 2): [2, 1] (set is allowed, add is not)
swap(list, 0, 5) on 3 elements: IndexOutOfBoundsException: Index 5 out of bounds for length 3
copy(new ArrayList<>(10), [1, 2]): IndexOutOfBoundsException: Source does not fit in dest (capacity is not size)
copy(dest [0, 0, 0], src [1, 2]) = [1, 2, 0] (the rest of dest stays)
replaceAll([1, null, 1], 1, 5) = true [5, null, 5]
indexOfSubList([1, 2, 1, 2, 3], [1, 2, 3]) = 2, lastIndexOfSubList([1, 2, 1, 2], [1, 2]) = 2, empty target = 0
frequency([1000, 1000, 5], 1000) = 2 (equals, not ==: big1 == fl.get(0) is false)
frequency on a list with nulls, null = 2
disjoint(x, x) = false; disjoint(empty, empty) = true
fill(LinkedList of 30, 'x') walks a ListIterator (30 >= FILL_THRESHOLD 25): [x]

== 2. Rebuild = JDK = slow truth ==
  disjoint(HashSet[a], TreeSet(CI)[A])     mine true                         jdk true
  disjoint(TreeSet(CI)[A], HashSet[a])     mine false                        jdk false
  disjoint(List[a], TreeSet(CI)[A])        mine false                        jdk false
  replaceAll([null, 1, null], null, 9)     mine true [9, 1, 9]               jdk true [9, 1, 9]
  copy(new ArrayList<>(10), [1, 2])        mine IndexOutOfBoundsException: Source does not fit in dest jdk IndexOutOfBoundsException: Source does not fit in dest
  indexOfSubList(LinkedList 40 x 1 then 2, [1, 1, 2]): mine 38, jdk 38 (the iterator path backs up after each partial match)
20,000 random cases x 9 methods (ArrayList and LinkedList, sizes 0-259, distances incl. MIN_VALUE/MAX_VALUE, nulls, values >= 1000): failed 0
rotate2 cases with distance MIN_VALUE: 80; the JDK rotated them by +2^31 instead of -2^31, which is a different list in 79 (the same list only when n divides 2^32 or repeated values hide it)
failed checks in total: 0
rotate1 on 5,000 random (n, d): gets = gcd(n, d mod n) and sets = n (or 0 and 0 when d mod n = 0): 5000 of 5000

== 3. Planted bugs (each must make a check fail) ==
  SWAP_TWO_GETS            failed checks: 4,123
  REVERSE_TO_SIZE          failed checks: 2,243
  ROTATE_NO_NEGATIVE_FIX   failed checks: 788
  ROTATE_ONE_CYCLE         failed checks: 394
  ROTATE2_MID_SIGN         failed checks: 204
  FILL_SKIPS_LAST          failed checks: 2,768
  COPY_NO_SIZE_CHECK       failed checks: 703
  REPLACEALL_NO_NULL_CASE  failed checks: 985
  INDEXOF_NO_BACKUP        failed checks: 130
  FREQUENCY_IDENTITY       failed checks: 539
  DISJOINT_IGNORES_SETS    failed checks: 2
caught 11 of 11
```

**What the output shows:**
- **Section 1:** every corner from the goal list, printed by the real JDK, including the MIN_VALUE corner (ArrayList right, LinkedList of 100+ wrong) and the counted gets and sets.
- **Section 2:** the rebuild matched the JDK and the truth on 20,000 random cases and the fixed corners, including both `disjoint` orders; `rotate1`'s counts equal gcd and n on 5,000 random sizes.
- **Section 3:** each planted bug made checks fail; the weakest is `DISJOINT_IGNORES_SETS` (2).

**The independent Python check** (run on the dump of 6,000 more cases):

```python
# Independent check for Backend Day 127: every dumped rotate / reverse / indexOfSubList / frequency / rotate1-count answer recomputed with Python slicing, list.count and math.gcd
import sys, math
def parse(s): s = s.strip('[]'); return [] if not s else [None if x == 'null' else int(x) for x in s.split(', ')]
def rot(a, d):                         # rotate right by d: slicing, Python's % is already floor-mod
    n = len(a)
    if n == 0: return a
    d %= n; return a[n - d:] + a[:n - d]
def index_of(s, t): return next((c for c in range(len(s) - len(t) + 1) if s[c:c + len(t)] == t), -1)
bad = {'rotate': 0, 'reverse': 0, 'indexOfSubList': 0, 'frequency': 0, 'rotate1 counts': 0}; n = 0; quirk = quirk_diff = 0
for line in open(sys.argv[1]):
    k, base, d, rj, rev, tgt, idx, probe, freq, cnt = line.rstrip('\n').split('|'); n += 1
    a, d = parse(base), int(d); L = len(a)
    q = k == '1' and L >= 100 and d == -2**31             # the JDK's rotate2 negates the distance in 32 bits: -MIN_VALUE stays MIN_VALUE
    if q: quirk += 1; quirk_diff += rot(a, d) != rot(a, 2**31)
    bad['rotate'] += parse(rj) != rot(a, 2**31 if q else d)
    bad['reverse'] += parse(rev) != a[::-1]
    bad['indexOfSubList'] += int(idx) != index_of(a, parse(tgt))
    p = None if probe == 'null' else int(probe); bad['frequency'] += int(freq) != a.count(p)
    g, s = map(int, cnt.split()); dm = d % L if L else 0
    bad['rotate1 counts'] += (g, s) != ((math.gcd(L, dm), L) if dm else (0, 0))
for key, v in bad.items(): print(f'{key}: {n} checked, {v} differ')
print(f'rotate2 with MIN_VALUE: {quirk} cases, {quirk_diff} of them differ from a true rotation by MIN_VALUE (modelled as +2^31 above)')
print('total differ:', sum(bad.values()), 'of', 5 * n)
```

Real output:

```text
rotate: 6000 checked, 0 differ
reverse: 6000 checked, 0 differ
indexOfSubList: 6000 checked, 0 differ
frequency: 6000 checked, 0 differ
rotate1 counts: 6000 checked, 0 differ
rotate2 with MIN_VALUE: 29 cases, 29 of them differ from a true rotation by MIN_VALUE (modelled as +2^31 above)
total differ: 0 of 30000
```

## 4. Timed: what each way costs
```java
import java.util.*;

// Backend Day 127, timed: why the iterator paths and the two rotate algorithms exist (numbers vary run to run)
public class CollTimed {
    static long t(Runnable r, int reps) { r.run(); long best = Long.MAX_VALUE; for (int i = 0; i < reps; i++) { long t0 = System.nanoTime(); r.run(); best = Math.min(best, System.nanoTime() - t0); } return best; }
    public static void main(String[] a) {
        for (int n : new int[] {1_000, 20_000}) {
            LinkedList<Integer> ll = new LinkedList<>(); for (int i = 0; i < n; i++) ll.add(i);
            long it = t(() -> Collections.reverse(ll), 5);
            long gs = t(() -> { for (int i = 0, j = n - 1; i < j; i++, j--) ll.set(i, ll.set(j, ll.get(i))); }, 3);   // get/set by index on a linked list
            System.out.printf("LinkedList n=%,d reverse: Collections.reverse (two ListIterators) %,d us, index get/set %,d us (%.0fx)%n", n, it / 1000, gs / 1000, (double) gs / it);
        }
        ArrayList<Integer> al = new ArrayList<>(); for (int i = 0; i < 1_000_000; i++) al.add(i);
        long r1 = t(() -> Collections.rotate(al, 333_333), 5);
        long r2 = t(() -> { int mid = al.size() - 333_333; Collections.reverse(al.subList(0, mid)); Collections.reverse(al.subList(mid, al.size())); Collections.reverse(al); }, 5);
        long naive = t(() -> { for (int k = 0; k < 3; k++) al.add(0, al.remove(al.size() - 1)); }, 5);
        System.out.printf("ArrayList 1,000,000 rotate by 333,333: rotate1 (cycles) %,d us; three reversals %,d us; naive remove-last/add-first: %,d us for just 3 steps (%,.0f us per step)%n", r1 / 1000, r2 / 1000, naive / 1000, naive / 3000.0);
        LinkedList<Integer> big = new LinkedList<>(al);
        System.out.printf("LinkedList 1,000,000 rotate by 333,333 (rotate2): %,d us%n", t(() -> Collections.rotate(big, 333_333), 3) / 1000);
    }
}
```

Real output (JDK 21):

```text
LinkedList n=1,000 reverse: Collections.reverse (two ListIterators) 55 us, index get/set 807 us (14x)
LinkedList n=20,000 reverse: Collections.reverse (two ListIterators) 463 us, index get/set 218,754 us (472x)
ArrayList 1,000,000 rotate by 333,333: rotate1 (cycles) 7,270 us; three reversals 14,416 us; naive remove-last/add-first: 471 us for just 3 steps (157 us per step)
LinkedList 1,000,000 rotate by 333,333 (rotate2): 12,169 us
```

- **The iterator path is not a detail:** reversing a 20,000-element `LinkedList` by index get/set is hundreds of times slower than `Collections.reverse` (O(n²) vs O(n)); at 1,000 elements it is already 12–17× (over the 4 runs).
- **`rotate1` vs three reversals on an `ArrayList`:** about 7 ms vs 14 ms for a million elements: half the writes, as counted in Section 1.
- **Naive rotation** (`add(0, remove(last))` repeated d times) moves the whole array each step, about 150–200 µs per step at a million elements; rotating by 333,333 that way would take about a minute.
- **`rotate2` on a `LinkedList`** of a million is about 12 ms, linear, thanks to the iterator-based reverses.

## 5. Patterns in production practice
- **Move one element within a list** (drag-and-drop ordering, priority bumping): `Collections.rotate(list.subList(from, to + 1), -1)` moves `from` to `to` (or `subList(to, from + 1)` with +1 for the other direction); the Javadoc shows this idiom (from memory).
- **Round-robin and "next shift" schedules:** `Collections.rotate(workers, -1)` every round.
- **Paging through a ring buffer or a carousel:** prefer index arithmetic `(start + i) % n` over physically rotating a big list.
- **Overwriting vs adding:** to make a copy, use `new ArrayList<>(src)` or `List.copyOf(src)`, not `Collections.copy` (which needs a destination of the right **size**).
- **Counting and membership:** `frequency` is O(n) per call; for many values, build a `Map<T, Long>` once (`Collectors.groupingBy(..., counting())`). For `disjoint` on big lists, turn one into a `HashSet` first.
- **Avoid index loops on `LinkedList`:** or better, avoid `LinkedList`; `ArrayList` and `ArrayDeque` are faster for almost everything (Backend Day 77).

## 6. Java built-ins used today, explained
- **`List.set(i, x)` returns the old element:** the basis of the one-line `swap` and of `rotate1`'s "put down, pick up".
- **`list.subList(from, to)`:** a **view** of a range; writes go to the original list, so `reverse(subList(...))` and `rotate(subList(...))` work on a range in place. Changing the original's size afterwards invalidates the view (`ConcurrentModificationException`).
- **`listIterator(size)`:** an iterator that starts **after** the last element, ready for `previous()`.
- **Labelled `continue`:** `continue nextCand;` jumps to the next iteration of the outer loop labelled `nextCand:`.
- **`Math.floorMod(long, long)`:** the remainder with the sign of the divisor; the lab's truth for rotation, done in `long` so `-MIN_VALUE` fits.
- **`Collections.nCopies(n, x)`:** an immutable list of n references to x.
- **`String.CASE_INSENSITIVE_ORDER`:** a `Comparator<String>` that ignores case; a `TreeSet` built with it treats `"a"` and `"A"` as one element.

## 7. Common mistakes
- **Rotating with a hand-written `%`:** `(i + d) % n` is negative for negative d; normalise with `floorMod` or `if (d < 0) d += n`, and beware `-d` when d can be `Integer.MIN_VALUE`.
- **`rotate1` with one cycle only:** forgets that gcd(n, d) > 1 means several cycles (`ROTATE_ONE_CYCLE`: with n = 12, d = 6 there are 6 cycles of 2, so only 2 of the 12 elements move).
- **Reverse loop to `size` instead of `size / 2`:** swaps every pair twice, and the list comes back unchanged (`REVERSE_TO_SIZE`).
- **`swap` with two plain sets:** `set(i, get(j)); set(j, get(i))` loses the original element i.
- **`Collections.copy(new ArrayList<>(n), src)`:** throws; capacity is not size.
- **`replaceAll` / `frequency` with `null` handled by `equals`:** `NullPointerException`.
- **Counting boxed numbers with `==`:** correct for −128..127, wrong above (`FREQUENCY_IDENTITY`).
- **`get(i)` in a loop over a `LinkedList`:** O(n²); use an iterator or a for-each loop.
- **Assuming `disjoint(a, b) == disjoint(b, a)`:** not when the collections disagree about equality.
- **Searching with an iterator that doesn't back up:** misses overlapping matches.

## 8. Every-corner checklist
- Empty lists: every method returns quietly (`rotate`, `reverse`, `fill` do nothing; `indexOfSubList(empty, empty)` = 0; `disjoint(empty, x)` = true).
- One element; odd and even sizes for `reverse` (the middle stays).
- Sizes on both sides of each threshold (17/18, 24/25, 99/100, 34/35) for `LinkedList`.
- Distances: 0, multiples of n, negative, larger than n, `MAX_VALUE`, `MIN_VALUE` (and the `LinkedList` 100+ corner).
- gcd(n, d) > 1 (several cycles).
- `subList` views: rotate or reverse a range only.
- Immutable lists (`List.of`) vs fixed-size lists (`Arrays.asList`).
- Nulls in the list and as the searched value.
- Boxed values outside the `Integer` cache.
- Overlapping sub-list matches; empty target; target longer than source.
- `disjoint` with Sets, with Lists of different sizes, with the same collection twice, with different equality rules.

## 9. Interview questions with answers
1. **How do you rotate an array by k in place?** Either follow the cycles (gcd(n, k) cycles, each element moved once, O(n) time, O(1) space) or reverse the two parts and then the whole (also O(n), O(1), about twice the writes). `Collections.rotate` uses the first for `RandomAccess` lists and the second for long linked lists.
2. **What is `RandomAccess` for?** It's a marker that `get(i)` is O(1); `Collections` methods check it to pick index loops or iterator walks.
3. **How does `Collections.reverse` handle a `LinkedList`?** With two `ListIterator`s, one from each end, swapping via `set`; O(n) instead of O(n²).
4. **Why is the one-line `swap` correct?** `set` returns the old value: `l.set(i, l.set(j, l.get(i)))`.
5. **Why did `Collections.copy` throw on a new `ArrayList<>(10)`?** Its size is 0; `copy` overwrites with `set` and requires `dest.size() >= src.size()`.
6. **How many cycles does a rotation by d have?** gcd(n, d); each has n / gcd(n, d) elements.
7. **Is `disjoint` symmetric?** Usually, but it uses one collection's `contains`, so with different equality rules (a case-insensitive `TreeSet` vs a `HashSet`) the two orders can disagree.
8. **Why does `frequency` use `equals`?** Collections compare by value; `==` would compare object identity and fail for boxed values outside the cache.
9. **What does `indexOfSubList` cost?** O(n × m) worst case; it tries each start and stops at the first mismatch.
10. **Is there any bug in `Collections.rotate`?** On the box: for a non-`RandomAccess` list of 100+ elements, `distance = Integer.MIN_VALUE` rotates the wrong way, because `-distance` overflows before the `%`.

## 10. Scenario-based questions
1. **"Reordering a 50,000-item playlist (a `LinkedList`) by index takes seconds."** Index `get`/`set` on a linked list is O(n) each; use `Collections.rotate(subList(...))` or switch to `ArrayList`.
2. **"Our copy utility throws `Source does not fit in dest`."** The destination was created with a capacity, not filled; use `new ArrayList<>(src)`.
3. **"`frequency` says an order id appears 0 times, but it's there."** Check the element type: a `Long` probe in a list of `Integer`s is never `equals`; or someone replaced `equals` with `==`.
4. **"`disjoint` gives different results after a refactor swapped the arguments."** One of the collections is a `TreeSet` with a custom comparator; normalise case first, or use the same kind of collection on both sides.
5. **"A rotation by a computed offset sometimes goes the wrong way on long linked lists."** The offset overflowed to `Integer.MIN_VALUE`; compute offsets in `long` and reduce with `floorMod` before calling `rotate`.

## 11. Practice tasks and quick revision
**Practice:** [day-127-practice-problems.md](day-127-practice-problems.md): 12 problems.

**Tasks:**
1. Write `rotate` for an `int[]` both ways (cycles and three reversals), count the writes, and check them against `Collections.rotate` on 10,000 random arrays.
2. Make a `LinkedList` of 20,000 and time `reverse` by index and by iterators; then do the same for `fill` with 24 and 25 elements and explain the threshold.
3. Find two collections for which `disjoint(a, b) != disjoint(b, a)`, and explain which `contains` is used in each order.

**Quick revision:**
- Two paths everywhere: index loop if `RandomAccess` or small (18 reverse, 25 fill, 100 rotate, 10 copy, 11 replaceAll, 35 indexOfSubList), else `ListIterator`.
- `swap`: `l.set(i, l.set(j, l.get(i)))`.
- `reverse`: size / 2 swaps; two iterators on linked lists.
- `rotate1`: d % n, + n if negative; gcd(n, d) cycles, n writes, O(1) space.
- `rotate2`: mid = −d % n, three reversals, about 2n writes; `MIN_VALUE` corner.
- `fill`, `copy`: only `set`; copy needs dest.size() ≥ src.size().
- `replaceAll`, `frequency`, `indexOfSubList`: nulls by `==`, others by `equals`.
- `disjoint`: ask the Set (or walk the smaller list); can differ by argument order.

