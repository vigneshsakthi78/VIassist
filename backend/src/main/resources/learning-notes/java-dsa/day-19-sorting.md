# Day 19: Sorting (bubble, selection, insertion, merge, quick, counting, and what Java really uses)

## 1. Simple explanation
> **In one line:** sorting puts items in order; the clever sorts take O(n log n), the simple ones O(n²).
>
> **Picture:** arranging a hand of playing cards: a slow way checks every pair, and a smart way splits the work.

**Sorting** means putting items in order: smallest to largest, A to Z, oldest to newest. Sorted data is easier for everything else: binary search (Day 20), two pointers (Day 14), spotting duplicates, merging reports.

**Child-level picture:** you're holding a hand of playing cards.
- **Bubble sort:** walk along the row, swapping any two neighbours that are in the wrong order. The biggest card "bubbles" to the end. Repeat.
- **Selection sort:** find the smallest card, put it first. Find the next smallest, put it second...
- **Insertion sort:** pick up cards one at a time and slide each new card into the right place among the cards you already hold. This is how most people sort cards.
- **Merge sort:** split the deck in half, get each half sorted (by the same trick), then **merge** the two sorted halves like zipping two queues together.
- **Quicksort:** pick one card (the **pivot**). Put smaller cards to its left and bigger ones to its right. Now sort each side the same way.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Comparison sort** | Decides order only by comparing pairs (`a < b?`). All five classic sorts are comparison sorts |
| **In-place** | Uses O(1) (or O(log n)) extra memory; rearranges the array itself |
| **Stable** | Items that compare as **equal** keep their original relative order |
| **Pivot** | In quicksort, the element used to split the array into "smaller" and "bigger" |
| **Partition** | Rearranging so everything < pivot is left of it and everything > pivot is right |
| **Merge** | Combining two sorted lists into one sorted list in O(n + m) (Day 14) |
| **Run** | An already-sorted stretch of the input; TimSort finds and merges runs |
| **Adaptive** | Faster when the input is already (nearly) sorted |
| **Inversion** | A pair (i < j) with a[i] > a[j]. Sorted = 0 inversions; reversed = n(n−1)/2 |
| **Comparator** | An object that defines the order: negative, zero or positive for "less", "equal", "greater" |
| **Stable sort** | Equal items keep their original relative order (example: sorting by age keeps the earlier-listed person first among people of the same age) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Pass** | One trip along the array from start to end | bubble sort's pass 1 moves 9 to the end |
| **Swap** | Exchange the values in two slots | `[2, 1]` → `[1, 2]` |
| **Shift** | Move a value one slot to the right to make a gap | insertion sort shifts 5 to put 2 before it |
| **Key (sort key)** | The part of an item you sort by | sort documents by `priority` |
| **Tie** | Two items with the same key | two documents with priority 1 |
| **Tie-breaker** | A second key used only when the first keys are equal | then by size, then by ID |
| **Buffer** | A spare array used to hold values for a moment | merge sort's `tmp` |
| **Lower bound** | The least work any method of a kind must do | comparison sorts need about n log₂ n compares |
| **Heap sort** | A sort that builds a heap and keeps taking the largest out (Day 24) | O(n log n), in place, not stable |
| **Quickselect** | Quicksort's partition, but recursing into one side only, to find the k-th smallest | median in O(n) on average |
| **External sort** | Sorting data bigger than memory using files on disk | sort 1 GB chunks, then merge them |
| **Total order** | An order where any two items can be compared and the answers never contradict | numbers with `<` |

## 3. The simple O(n²) sorts
> **In one line:** bubble, selection and insertion sort compare neighbours or find the minimum, one pass at a time.
>
> **Picture:** insertion sort is how you sort cards in your hand: pick up the next card and slide it into the right place.

```java
import java.util.Arrays;  // toString for printing arrays

public class SimpleSorts {  // the three simple O(n²) sorts
    static void bubble(int[] a) {  // swap neighbours until no swap is needed
        for (int pass = 0; pass < a.length - 1; pass++) {   // after each pass the largest remaining is at the end
            boolean swapped = false;                      // did this pass change anything?
            for (int i = 0; i < a.length - 1 - pass; i++) { // the last `pass` slots are already final
                if (a[i] > a[i + 1]) {                    // neighbours in the wrong order
                    int t = a[i]; a[i] = a[i + 1]; a[i + 1] = t; // swap them
                    swapped = true;                       // note the change
                }
            }
            if (!swapped) return;                         // no swaps: already sorted → O(n) best case
        }
    }

    static void selection(int[] a) {  // put the smallest remaining value into each slot
        for (int i = 0; i < a.length - 1; i++) {          // slot to fill
            int min = i;                                  // index of the smallest seen so far
            for (int j = i + 1; j < a.length; j++) {      // scan the unsorted part
                if (a[j] < a[min]) min = j;               // found a smaller one
            }
            int t = a[i]; a[i] = a[min]; a[min] = t;      // put it in slot i (one swap per pass)
        }
    }

    static void insertion(int[] a) {  // slide each new value left into place
        for (int i = 1; i < a.length; i++) {              // a[0..i-1] is already sorted
            int key = a[i];                               // the "new card"
            int j = i - 1;                                // start comparing with its left neighbour
            while (j >= 0 && a[j] > key) {                // bigger cards shift one step right
                a[j + 1] = a[j];  // shift the bigger value one step right
                j--;  // move one step left
            }
            a[j + 1] = key;                               // drop the new card into the gap
        }
    }

    public static void main(String[] args) {  // program starts here
        int[] x = {5, 2, 9, 1, 5, 6};                     // sample data
        int[] b = x.clone(), s = x.clone(), ins = x.clone(); // three copies
        bubble(b); selection(s); insertion(ins);          // sort each
        System.out.println(Arrays.toString(b));           // [1, 2, 5, 5, 6, 9]
        System.out.println(Arrays.toString(s));           // [1, 2, 5, 5, 6, 9]
        System.out.println(Arrays.toString(ins));         // [1, 2, 5, 5, 6, 9]
    }
}
```
| | Best | Average | Worst | Extra space | Stable | Notes |
|---|---|---|---|---|---|---|
| Bubble (with early exit) | O(n) | O(n²) | O(n²) | O(1) | yes | mostly for teaching |
| Selection | O(n²) | O(n²) | O(n²) | O(1) | **no** | fewest swaps (n − 1) |
| Insertion | O(n) | O(n²) | O(n²) | O(1) | yes | great for tiny or nearly-sorted arrays; work = number of inversions |

**Why selection sort is not stable:** the long-distance swap can jump an element over an equal one. `[5a, 5b, 1]` → swap 5a with 1 → `[1, 5b, 5a]`: the two 5s changed order.

**Why insertion sort matters in real life:** on arrays of a few dozen elements it beats the fancy algorithms (tiny loops, no recursion, cache-friendly), so both of Java's sorts use it for small pieces.

## 4. Merge sort: O(n log n), stable, needs extra memory
> **In one line:** split in half, sort each half, then merge the two sorted halves; always O(n log n) and stable.
>
> **Picture:** two sorted piles of exam papers merged by always taking the lower roll number from the top of either pile.

```java
import java.util.Arrays;  // toString for printing arrays

public class MergeSort {  // top-down merge sort with one shared buffer
    static void sort(int[] a, int[] tmp, int lo, int hi) { // sorts a[lo..hi]
        if (lo >= hi) return;                     // base: 0 or 1 element is sorted
        int mid = lo + (hi - lo) / 2;             // middle (no overflow, Day 3)
        sort(a, tmp, lo, mid);                    // sort the left half (trust it)
        sort(a, tmp, mid + 1, hi);                // sort the right half
        if (a[mid] <= a[mid + 1]) return;         // halves already in order: skip the merge
        merge(a, tmp, lo, mid, hi);               // zip the two halves together
    }

    static void merge(int[] a, int[] tmp, int lo, int mid, int hi) {  // merge the sorted halves a[lo..mid] and a[mid+1..hi]
        System.arraycopy(a, lo, tmp, lo, hi - lo + 1); // copy the range out
        int i = lo, j = mid + 1;                  // heads of the left and right halves
        for (int k = lo; k <= hi; k++) {          // fill a[lo..hi] in order
            if (i > mid)              a[k] = tmp[j++]; // left half used up
            else if (j > hi)          a[k] = tmp[i++]; // right half used up
            else if (tmp[j] < tmp[i]) a[k] = tmp[j++]; // right is strictly smaller
            else                      a[k] = tmp[i++]; // left wins ties → STABLE
        }
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {38, 27, 43, 3, 9, 82, 10};     // sample
        sort(a, new int[a.length], 0, a.length - 1); // one shared buffer: no allocation per call
        System.out.println(Arrays.toString(a));   // [3, 9, 10, 27, 38, 43, 82]
    }
}
```
**Why O(n log n):** the recursion tree has log₂ n levels (halving); on each level, all the merges together touch every element once: O(n) per level. **Space:** O(n) buffer + O(log n) stack. **Stable** because ties take from the left half. It is the same speed on every input, which is why it's used where a guaranteed worst case matters (and in TimSort for objects).

**Bonus:** counting inversions is merge sort plus one line: when you take from the right half, every remaining element of the left half (`mid − i + 1` of them) forms an inversion with it.

**Dry run: merging `[1, 4, 7]` and `[2, 3, 8]`**

| Step | Left front | Right front | Take | Output so far |
|---|---|---|---|---|
| 1 | 1 | 2 | 1 (left) | [1] |
| 2 | 4 | 2 | 2 (right) | [1, 2] |
| 3 | 4 | 3 | 3 (right) | [1, 2, 3] |
| 4 | 4 | 8 | 4 (left) | [1, 2, 3, 4] |
| 5 | 7 | 8 | 7 (left) | [1, 2, 3, 4, 7] |
| 6 | (empty) | 8 | copy the leftovers | **[1, 2, 3, 4, 7, 8]** |

On ties, take from the **left** (`<=`). That is what makes merge sort stable.

## 5. Quicksort: O(n log n) on average, in place, not stable
> **In one line:** pick a pivot, put smaller items left and larger items right, then sort each side.
>
> **Picture:** a teacher asks everyone shorter than Ravi to stand left and taller to stand right, then repeats inside each group.

```java
import java.util.Arrays;  // toString for printing arrays
import java.util.concurrent.ThreadLocalRandom;  // a fast random number source

public class QuickSort {  // quicksort with a random pivot
    static void sort(int[] a, int lo, int hi) {  // sorts a[lo..hi] in place
        while (lo < hi) {                         // loop + recursion on the smaller side keeps depth O(log n)
            int p = partition(a, lo, hi);         // pivot ends at its final index p
            if (p - lo < hi - p) {                // left side smaller?
                sort(a, lo, p - 1);               // recurse on the smaller side
                lo = p + 1;                       // loop on the bigger side
            } else {  // right side is smaller (or equal)
                sort(a, p + 1, hi);  // recurse on the smaller right side
                hi = p - 1;  // loop on the bigger left side
            }
        }
    }

    // Lomuto partition with a random pivot.
    static int partition(int[] a, int lo, int hi) {  // returns the pivot's final index
        int r = ThreadLocalRandom.current().nextInt(lo, hi + 1); // random index in [lo, hi]
        swap(a, r, hi);                           // move the pivot to the end
        int pivot = a[hi];                        // pivot value
        int store = lo;                           // next slot for a "small" element
        for (int i = lo; i < hi; i++) {           // scan everything except the pivot
            if (a[i] < pivot) swap(a, i, store++); // small → move it into the left zone
        }
        swap(a, store, hi);                       // pivot goes right after the small zone
        return store;                             // its final position
    }

    static void swap(int[] a, int i, int j) { int t = a[i]; a[i] = a[j]; a[j] = t; } // exchange two slots

    public static void main(String[] args) {  // program starts here
        int[] a = {10, 7, 8, 9, 1, 5, 7};         // sample with a duplicate
        sort(a, 0, a.length - 1);                 // sort in place
        System.out.println(Arrays.toString(a));   // [1, 5, 7, 7, 8, 9, 10]
    }
}
```
- **Average O(n log n):** a random pivot usually splits the array into reasonably balanced parts.
- **Worst O(n²):** if the pivot is always the smallest or largest (e.g. "always pick the last element" on an already sorted array), each partition peels off just one element: n + (n−1) + ... = O(n²), and plain recursion would also be O(n) deep. Random pivots make this astronomically unlikely, and recursing on the smaller side keeps the stack O(log n).
- **Many duplicates:** Lomuto with `<` degrades when all values are equal (every partition is lopsided). **3-way partitioning** (Dutch national flag, Day 13: `< pivot | == pivot | > pivot`) fixes it, and Java's dual-pivot quicksort handles it too.
- **Why it's usually faster than merge sort in practice:** in place, sequential memory access, and a tight inner loop.

**Dry run: a Lomuto partition of `[5, 2, 8, 1, 9, 3]` with pivot = 3 (the last element)** (i marks the end of the "≤ pivot" zone, starting at −1)

| j | a[j] | a[j] ≤ 3? | Action | Array |
|---|---|---|---|---|
| 0 | 5 | no | | [5, 2, 8, 1, 9, 3] |
| 1 | 2 | yes | i = 0, swap a[0] and a[1] | [2, 5, 8, 1, 9, 3] |
| 2 | 8 | no | | |
| 3 | 1 | yes | i = 1, swap a[1] and a[3] | [2, 1, 8, 5, 9, 3] |
| 4 | 9 | no | | |
| end | | | swap the pivot into i + 1 = 2 | **[2, 1, 3, 5, 9, 8]** |

The pivot 3 is now in its final place, with smaller values on its left and larger values on its right.

## 6. Non-comparison sorts: beating O(n log n) when values are small
> **In one line:** when values are small integers, count them (counting sort) instead of comparing them.
>
> **Picture:** sorting coins by dropping them into a tray with a slot for each coin value.

Any comparison sort needs at least about n log₂ n comparisons in the worst case (there are n! possible orders, and each comparison can at best halve the possibilities: log₂(n!) ≈ n log₂ n). To go faster you must **not** compare: use the values as indexes.
```java
import java.util.Arrays;  // toString for printing arrays

public class CountingSort {  // counting sort for small values
    static int[] countingSort(int[] a, int maxValue) { // values in 0..maxValue
        int[] count = new int[maxValue + 1];      // count[v] = how many times v appears
        for (int v : a) count[v]++;               // tally: O(n)
        int[] out = new int[a.length];            // result
        int k = 0;                                // write position
        for (int v = 0; v <= maxValue; v++) {     // values in increasing order
            for (int c = 0; c < count[v]; c++) out[k++] = v; // write v count[v] times
        }
        return out;                               // O(n + maxValue) total
    }

    public static void main(String[] args) {  // program starts here
        int[] grades = {4, 2, 2, 8, 3, 3, 1};     // small value range
        System.out.println(Arrays.toString(countingSort(grades, 9))); // [1, 2, 2, 3, 3, 4, 8]
    }
}
```
**Counting sort:** O(n + k) for values 0..k. Perfect for ages, exam marks, HTTP status codes. **Radix sort** sorts by one digit at a time with a stable counting sort: O(d·(n + base)) for d-digit numbers. **Bucket sort** spreads values into ranges, then sorts each bucket.

## 7. Sorting objects in Java: Comparable and Comparator (recap with sorting in mind)
> **In one line:** `Comparable` gives a class its natural order; a `Comparator` gives any other order.
>
> **Picture:** a library sorts books by call number (natural), but you can also sort them by colour for a display (a comparator).

```java
import java.util.ArrayList;  // a growable list
import java.util.Comparator;  // builds orders from keys
import java.util.List;  // the list interface

public class SortObjects {  // sorting records with a multi-key comparator
    record Doc(String name, int priority, long size) {} // a small immutable data class

    public static void main(String[] args) {  // program starts here
        List<Doc> docs = new ArrayList<>(List.of(  // a mutable copy (List.of alone cannot be sorted)
            new Doc("invoice", 2, 300), new Doc("bl", 1, 900),  // name, priority, size
            new Doc("manifest", 2, 100), new Doc("pod", 1, 200)));  // two more documents
        docs.sort(Comparator.comparingInt(Doc::priority)        // 1st key: priority ascending
                .thenComparing(Doc::size, Comparator.reverseOrder())); // 2nd key: size descending
        for (Doc d : docs) System.out.println(d.name());        // bl pod invoice manifest
    }
}
```
- `Comparator.comparingInt(...)`, `.thenComparing(...)`, `.reversed()`, `Comparator.reverseOrder()`, `Comparator.nullsFirst(...)` build multi-key orders without hand-written `if`s.
- **Never** `(a, b) -> a.x - b.x` with large or negative values: subtraction overflows (Day 8). Use `Integer.compare`.
- **Stable sorting makes multi-pass sorting work:** sort by the secondary key first, then (stably) by the primary key, and ties in the primary key keep the secondary order.

## 8. How it works inside: what Java really uses
> **In one line:** `Arrays.sort` on primitives uses dual-pivot quicksort; on objects and lists it uses TimSort, which is stable.
>
> **Picture:** a professional sorter who switches tools: insertion sort for small piles, and merging of already-sorted runs for big ones.

### `Arrays.sort(int[])` (and long, short, char, byte, float, double): Dual-Pivot Quicksort
- Two pivots split the array into **three** parts (`< p1`, `between`, `> p2`). Fewer passes over memory than one pivot. Designed by Vladimir Yaroslavskiy, in the JDK since Java 7.
- **Small pieces** (under a few dozen elements) use **insertion sort** variants.
- **Nearly sorted input:** since JDK 14 it first looks for long sorted runs and, if the array is made of a few runs, **merges** them instead (adaptive).
- **Worst case:** if recursion gets too deep (a sign of a bad input), it switches that piece to **heap sort**, so the worst case is O(n log n) since JDK 14. (Before that, specially crafted inputs could make it O(n²): a known denial-of-service risk.)
- **Not stable,** but for primitives stability doesn't matter: two equal `int`s are indistinguishable.
- `float`/`double`: `-0.0` is placed before `0.0`, and `NaN`s go to the end, matching `Double.compare`.
- No comparator version for primitives: to sort an `int[]` in descending order, sort ascending and reverse it, or sort an `Integer[]` with `Collections.reverseOrder()` (slower, boxing).

### `Arrays.sort(Object[])`, `Collections.sort`, `List.sort`: TimSort
- Designed by Tim Peters for Python (2002), in Java since 7. A **stable**, **adaptive** merge sort:
  1. Walk the array finding **runs** (already ascending, or strictly descending, which it reverses in place).
  2. Runs shorter than a minimum length (`minRun`, between 16 and 32 for big arrays; arrays under 32 are just binary-insertion-sorted) are extended using **binary insertion sort**.
  3. Runs are pushed on a stack and **merged** while keeping size rules that guarantee O(n log n).
  4. **Galloping mode:** when one run keeps winning during a merge, it jumps ahead with exponential + binary search instead of comparing one by one.
- Already-sorted or reverse-sorted input: about **n comparisons**, O(n). Worst case O(n log n). Extra memory: up to n/2 references.
- Stability is guaranteed by the Javadoc, so multi-key and "sort by B, then stable-sort by A" tricks are safe.
- **`IllegalArgumentException: Comparison method violates its general contract!`** TimSort detects a comparator that isn't consistent (e.g. `a < b` and `b < a` both true, or a comparator using random numbers, or one that breaks with `NaN` or overflow). Fix the comparator; don't catch the exception.
- `Collections.sort(list)` just calls `list.sort(null)`. For `ArrayList`, that sorts the internal array **directly**. For other lists, the default `List.sort` copies to an array, sorts, and writes the elements back with a `ListIterator`, so sorting a `LinkedList` is O(n log n) too, not O(n² log n).

### `Arrays.parallelSort`
Splits big arrays (over 8,192 elements) into chunks sorted on the common **ForkJoinPool** and merges them. Faster on multi-core machines for millions of elements; slower for small arrays because of the coordination overhead. Inside a busy server, remember it shares the common pool with parallel streams.

### `Stream.sorted()` and `TreeMap`
`stream.sorted()` collects everything into an array and uses the same TimSort (it can't produce the first element until it has seen the last one). A `TreeMap`/`TreeSet` keeps items sorted all the time in a red-black tree: O(log n) per insert. That's better when items arrive one at a time and you need sorted order at every moment; a one-time sort is better when you have all the data up front.

## 9. Choosing a sort (cheat sheet)
> **In one line:** need stable → merge or TimSort; small values → counting; memory tight → heap or quick; nearly sorted → insertion.
>
> **Picture:** choosing shoes for the terrain: running shoes, boots, or sandals.

| Situation | Use |
|---|---|
| Sorting an `int[]`/`long[]` in Java | `Arrays.sort(a)` |
| Sorting objects / a `List` | `list.sort(comparator)` (TimSort, stable) |
| Need the k smallest/largest only | a heap (`PriorityQueue` of size k): O(n log k), or quickselect O(n) average |
| Values in a small range (marks, ages) | counting sort: O(n + k) |
| Data nearly sorted | insertion sort for tiny arrays; TimSort is adaptive anyway |
| Must be stable | merge sort / TimSort (not quicksort, selection or heap sort) |
| Memory is very tight, worst case must be O(n log n) | heap sort (in place) |
| Data bigger than RAM | external merge sort: sort chunks, write them to disk, k-way merge with a heap |

## 10. Complexity summary
> **In one line:** how much time and memory each sorting operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Algorithm | Best | Average | Worst | Space | Stable |
|---|---|---|---|---|---|
| Bubble | O(n) | O(n²) | O(n²) | O(1) | yes |
| Selection | O(n²) | O(n²) | O(n²) | O(1) | no |
| Insertion | O(n) | O(n²) | O(n²) | O(1) | yes |
| Merge | O(n log n) | O(n log n) | O(n log n) | O(n) | yes |
| Quick (random pivot) | O(n log n) | O(n log n) | O(n²) | O(log n) | no |
| Heap | O(n log n) | O(n log n) | O(n log n) | O(1) | no |
| Counting (range k) | O(n + k) | O(n + k) | O(n + k) | O(n + k) | yes (prefix-sum version) |
| TimSort (Java objects) | O(n) | O(n log n) | O(n log n) | O(n) | yes |
| Dual-pivot quicksort (Java primitives) | O(n) for few runs | O(n log n) | O(n log n) since JDK 14 | O(log n) | n/a |

## 11. Common mistakes
> **In one line:** the bugs people really make with sorting, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Comparator by subtraction (`a - b`): overflow → wrong order or "violates its general contract".
- Inconsistent comparator (not transitive, random, or `compare(a, a) != 0`).
- Expecting `Arrays.sort(int[])` to accept a comparator (it doesn't; box or reverse after).
- Sorting inside a loop: O(n² log n). Sort once, or keep a TreeMap/heap.
- Quicksort with "first/last element as pivot" on sorted data: O(n²) and possible StackOverflowError.
- Merge sort allocating new arrays in every call instead of one shared buffer.
- Off-by-one in `mid` or in the `lo..hi` ranges, leading to infinite recursion.
- Forgetting that sorting **changes** the array: if you needed the original order or indexes, sort a copy or an index array.
- Assuming `Collections.sort` on a `List.of(...)` works (immutable list → `UnsupportedOperationException`).

### Every-corner checklist (run through it before you say "done")
- **Empty, single, all-equal, already sorted, reverse sorted:** test all five. Last-element-pivot quicksort is O(n²) on sorted and all-equal input. Use a random pivot or a 3-way partition.
- **Stability matters for multi-key sorts:** sorting by name and then *stably* by department keeps the names in order within each department. `Arrays.sort(int[])` isn't stable (for primitives that's invisible), while `Arrays.sort(Object[])` and `List.sort` are stable (TimSort).
- **Comparator overflow:** `a - b` breaks for values far apart. Use `Integer.compare`, `Comparator.comparingInt`, or `.reversed()`. A broken comparator can throw "Comparison method violates its general contract!".
- **Nulls:** `Collections.sort` on a list containing `null` throws an NPE. Use `Comparator.nullsFirst(...)` or `nullsLast(...)`.
- **Doubles:** `Arrays.sort(double[])` puts `-0.0` before `0.0` and `NaN` last. A comparator written with `<` mishandles NaN, so use `Double.compare`.
- **Descending primitives:** there's no comparator for `int[]`. Sort, then reverse in place, or sort `Integer[]` with `Collections.reverseOrder()` (with boxing costs).
- **Tie-breaking:** say the tie rule out loud ("by count descending, then by value ascending") and chain it: `comparing(...).thenComparing(...)`.
- **Recursion depth:** merge sort is log₂ n deep (safe). A naive quicksort can be n deep on bad input, so recurse into the smaller side and loop over the larger one.
- **Counting sort with negatives:** shift by the minimum (`count[x - min]`). The memory is O(max − min), so it's only practical for small ranges.
- **Sorting changes the input:** sort a copy, or sort an index array, when you still need the original positions.

- **`Arrays.sort(a, from, to)` sorts only `from` to `to − 1`:** the end index is exclusive, like `substring`.
- **Sorting an array of records by one field keeps a link to each object:** the objects are not copied, so changing a field after sorting can make the list unsorted again.
- **`Collections.sort` on a sublist sorts that part of the original list,** because `subList` is a view, not a copy.
- **`Arrays.asList(intArray)` is a list of ONE element (the array itself),** not a list of the ints. Use `Arrays.stream(a).boxed().toList()` or an `Integer[]`.
- **Strings sort by character codes:** `"Zebra"` comes before `"apple"`, and `"10"` before `"9"`. Use `String.CASE_INSENSITIVE_ORDER` or compare numbers as numbers.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about sorting, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Which sort does Java use?** Primitives: dual-pivot quicksort (with insertion sort for small pieces, run merging for nearly sorted data, and a heap sort fallback since JDK 14). Objects and lists: TimSort (stable, adaptive merge sort).
2. **Why different algorithms for primitives and objects?** Objects need **stability** (equal objects can still be distinguished), and comparisons via `compareTo` are relatively expensive, so TimSort's few comparisons on partly sorted data pay off. Primitives don't need stability, and an in-place quicksort is faster and uses less memory.
3. **What is a stable sort and why does it matter?** Equal elements keep their input order. It matters for multi-key sorting (e.g. sort by date, then stably by customer: dates stay ordered within each customer).
4. **Quicksort's worst case and how to avoid it?** O(n²) when pivots are always extreme (sorted input with a first/last pivot). Use a random pivot or median-of-three, 3-way partitioning for duplicates, and recurse on the smaller side.
5. **Merge sort vs quicksort?** Merge: guaranteed O(n log n), stable, O(n) extra memory. Quick: O(n log n) on average, in place, cache-friendly and usually faster, but not stable and O(n²) worst case without safeguards.
6. **Why is insertion sort used inside fast sorts?** For tiny arrays its low overhead wins, and it's O(n) on nearly sorted data.
7. **Can you sort faster than O(n log n)?** Not with comparisons alone (lower bound log₂(n!) ≈ n log n). With small integer keys, counting or radix sort is O(n + k) or O(d·n).
8. **What does "Comparison method violates its general contract" mean?** TimSort detected an inconsistent comparator: not transitive, not antisymmetric, or overflowing. Fix it with `Integer.compare` / `Comparator.comparing`.
9. **How do you sort a huge file that doesn't fit in memory?** External merge sort: read chunks that fit, sort each, write sorted temporary files, then k-way merge them with a min-heap of the current head of each file.
10. **How would you find the k-th smallest element without fully sorting?** Quickselect (partition, then recurse into one side only): O(n) on average. Or a max-heap of size k: O(n log k).

11. **How many swaps does selection sort make, and when is that useful?** At most n − 1, one per slot. It helps when writing is far more expensive than reading (for example flash memory with limited writes).
12. **What does "adaptive" buy TimSort on real data?** Real data often has sorted stretches (log files by time, lists with a few new items appended). TimSort finds those runs and merges them, so it can finish in about n comparisons.
13. **How do you count inversions in O(n log n)?** Merge sort: whenever a value is taken from the right half, all values still waiting in the left half are bigger, so add `mid − i + 1`.
14. **What is radix sort and when is it better?** Sort by the last digit, then the next, each time with a stable counting sort. For n fixed-width numbers (like 32-bit IDs, 4 passes of 8 bits) it is O(n) and can beat `Arrays.sort` on huge arrays.
15. **Why is merge sort a good fit for linked lists?** It needs no random access: splitting uses slow and fast pointers, and merging just relinks nodes, so the extra memory is O(log n) for the recursion, not O(n).
16. **Sort a list of strings by length, then alphabetically. One line?** `list.sort(Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder()));`

## 13. Scenario-based questions
> **In one line:** real work situations where sorting decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A nightly job sorts 50 million transaction records by `(accountId, timestamp)` and occasionally crashes with "Comparison method violates its general contract!". The comparator is `(a, b) -> (int)(a.timestamp - b.timestamp)` after comparing account IDs. Why?**
   `timestamp` is a `long` in milliseconds. The difference can exceed the `int` range, and the cast flips its sign, so the comparator says both a < b and b < a for some pairs. Use `Comparator.comparing(Txn::accountId).thenComparingLong(Txn::timestamp)`.
2. **A report sorts customers by city, then a second call sorts by region. The business wants regions with cities in order inside each. Does it work?**
   Yes, if the second sort is **stable** (TimSort is): sort by city first, then by region, and cities stay ordered inside each region. A single comparator `comparing(region).thenComparing(city)` is clearer and does one pass.
3. **A dashboard re-sorts a 200,000-row list after every single new row arrives (several per second) and the CPU is pegged. Better?**
   Sorting each time is O(n log n) per insert. Keep the data in a sorted structure: a `TreeMap`/`TreeSet` (O(log n) per insert), or binary-search the insert position in an `ArrayList` (O(log n) search + O(n) shift, fine for moderate n). If the UI only shows the top 50, keep a heap of size 50.
4. **Your homemade quicksort is fast in tests but hangs/overflows in production on a customer's file. What's the likely input and fix?**
   The file was already sorted (or had huge runs of equal values), and the pivot was the first/last element, so it degraded to O(n²) with recursion depth n. Use a random pivot, 3-way partitioning, recursion on the smaller side, or simply `Arrays.sort`.
5. **You need to sort 10 million exam scores between 0 and 100. A colleague proposes `Arrays.sort`. Is there something better?**
   Counting sort with an `int[101]` counts array: one pass to count and one to write out, O(n + 101). Often several times faster than a general O(n log n) sort, and it's trivial to write.
6. **A 30 GB log must be sorted by timestamp on a machine with 4 GB of heap. How?**
   External merge sort: read about 1 GB at a time, sort it in memory (by timestamp), write it as a sorted chunk file; then open all ~30 chunks and repeatedly take the smallest head line using a `PriorityQueue` of (line, chunkIndex), writing to the output. Or use OS tools (`sort` on Linux does exactly this).
7. **A leaderboard sorts 2 million players by score using `Comparator.comparing(Player::getScore).reversed()` and ties come out in a random-looking order that changes between runs, so QA's snapshot tests fail. Fix?**
   Make the order total: add tie-breakers, for example `.thenComparing(Player::getId)`. `List.sort` is stable, but if the input order itself varies (from a `HashMap`, parallel streams or database results without `ORDER BY`), equal scores inherit that randomness. A deterministic tie-breaker fixes it everywhere.
8. **An API returns the top 10 slowest requests of the day by sorting all 50 million requests. Faster?**
   You don't need a full sort: keep a min-heap of size 10 (Day 24) while scanning, which is O(n log 10), roughly O(n), with tiny memory. Or use quickselect for the 10th largest and then sort only those 10. A full sort is O(n log n) work, and it also holds every record in memory.

9. **A batch job sorts 1 million `Integer` objects with `Collections.sort` and spends most of its time in GC. Faster?** Store them in an `int[]` and call `Arrays.sort`: no boxing, no per-element objects, and a faster primitive sort. Convert back only if an API needs a `List`.
10. **Product search results must be sorted by relevance, but sponsored items must stay first and keep their order. How?** Sort with a comparator whose first key is "sponsored or not" and whose second key is relevance. Because `List.sort` is stable, sponsored items that tie keep their original order.
11. **Two microservices sort the same customer names and disagree on the order of names like "Émile" and "Zoe". Why, and the fix?** Plain `String` order compares character codes, so accented letters land after `Z`. Use a `java.text.Collator` for the user's locale (`Collator.getInstance(Locale.FRENCH)`) in both services.
12. **A sort runs on a list while another thread adds items, and it sometimes throws `ConcurrentModificationException`. Fix?** Never sort a list that another thread changes. Take a copy under a lock (or use a concurrent snapshot), sort the copy, and publish the sorted result.

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show bubble, insertion, merge, partition, counting and stability with real numbers.
>
> **Picture:** watching someone sort a hand of cards in slow motion, one move at a time.

The program shows each sort at work with real numbers: the bubble passes, every insertion with its shifts, the merges of merge sort, one Lomuto partition, the counts of counting sort, and what "stable" looks like.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Bubble sort passes | the biggest value reaches the end after pass 1; the early exit |
| 2 | Insertion sort | shifts per card; total shifts = number of inversions |
| 3 | Merge sort | small merges first, then bigger ones |
| 4 | Lomuto partition (the code's `<` version) | the pivot 3 lands in slot 2 |
| 5 | Counting sort | the counts array, then the output |
| 6 | Stability | selection sort swaps `5a` behind `5b`; TimSort keeps `5a` first |

```java
import java.util.*;                                            // Arrays, List, ArrayList, Comparator

public class Day19Trace {                                      // prints sorting step by step
    static int depthPad = 0;                                   // indentation for merge sort
    static void mergeSort(int[] a, int lo, int hi) {           // merge sort with prints
        if (lo >= hi) return;                                  // one element: sorted
        int mid = lo + (hi - lo) / 2;                          // middle
        depthPad++; mergeSort(a, lo, mid); mergeSort(a, mid + 1, hi); depthPad--; // sort both halves
        int[] left = Arrays.copyOfRange(a, lo, mid + 1), right = Arrays.copyOfRange(a, mid + 1, hi + 1); // the two sorted halves
        int i = 0, j = 0, k = lo;                              // heads and write position
        while (i < left.length || j < right.length) a[k++] = (j >= right.length || (i < left.length && left[i] <= right[j])) ? left[i++] : right[j++]; // ties from the left
        System.out.println("  " + "  ".repeat(depthPad) + "merge " + Arrays.toString(left) + " + " + Arrays.toString(right) + " -> " + Arrays.toString(Arrays.copyOfRange(a, lo, hi + 1))); // the step
    }
    record Card(int value, char tag) { public String toString() { return "" + value + tag; } } // a value with a label to see stability
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: bubble sort passes on [5, 2, 9, 1, 5, 6]"); // header
        int[] b = {5, 2, 9, 1, 5, 6};                          // data
        for (int pass = 0; pass < b.length - 1; pass++) {      // each pass
            int swaps = 0;                                     // swaps in this pass
            for (int i = 0; i < b.length - 1 - pass; i++) if (b[i] > b[i + 1]) { int t = b[i]; b[i] = b[i + 1]; b[i + 1] = t; swaps++; } // neighbours
            System.out.println("  pass " + (pass + 1) + ": " + Arrays.toString(b) + " swaps " + swaps); // after the pass
            if (swaps == 0) break;                             // early exit
        }
        System.out.println("Trace 2: insertion sort on [5, 2, 9, 1, 5, 6]"); // header
        int[] x = {5, 2, 9, 1, 5, 6}; int shifts = 0;          // data and total shifts
        for (int i = 1; i < x.length; i++) {                   // each new card
            int key = x[i], j = i - 1, s = 0;                  // the card and the scan position
            while (j >= 0 && x[j] > key) { x[j + 1] = x[j]; j--; s++; } // shift bigger cards right
            x[j + 1] = key; shifts += s;                       // drop it in
            System.out.println("  insert " + key + " (shifts " + s + "): " + Arrays.toString(x)); // the step
        }
        int inv = 0; int[] orig = {5, 2, 9, 1, 5, 6}; for (int i = 0; i < 6; i++) for (int j = i + 1; j < 6; j++) if (orig[i] > orig[j]) inv++; // count inversions directly
        System.out.println("  total shifts " + shifts + " = inversions " + inv); // the same number
        System.out.println("Trace 3: merge sort on [38, 27, 43, 3, 9, 82, 10]"); // header
        int[] m = {38, 27, 43, 3, 9, 82, 10}; mergeSort(m, 0, m.length - 1); // sort with prints
        System.out.println("  result " + Arrays.toString(m));  // sorted
        System.out.println("Trace 4: Lomuto partition of [5, 2, 8, 1, 9, 3], pivot = last = 3"); // header
        int[] p = {5, 2, 8, 1, 9, 3}; int pivot = p[5], store = 0; // the code's version: store = next slot for a smaller value
        for (int i = 0; i < 5; i++) {                          // every element except the pivot
            if (p[i] < pivot) { int t = p[i]; p[i] = p[store]; p[store] = t; System.out.println("  i=" + i + " " + p[store] + " < 3: swap into slot " + store + " -> " + Arrays.toString(p)); store++; } // small: move left
            else System.out.println("  i=" + i + " " + p[i] + " >= 3: leave it"); // big: stay
        }
        int t = p[store]; p[store] = p[5]; p[5] = t;           // pivot into its final place
        System.out.println("  pivot into slot " + store + " -> " + Arrays.toString(p)); // done
        System.out.println("Trace 5: counting sort of [4, 2, 2, 8, 3, 3, 1]"); // header
        int[] g = {4, 2, 2, 8, 3, 3, 1}, count = new int[10]; for (int v : g) count[v]++; // tally
        System.out.println("  counts 0..9: " + Arrays.toString(count)); // how many of each value
        StringBuilder out = new StringBuilder(); for (int v = 0; v < 10; v++) for (int c = 0; c < count[v]; c++) out.append(v).append(' '); // write each value count times
        System.out.println("  output: " + out.toString().trim()); // sorted
        System.out.println("Trace 6: stability with labelled cards [5a, 5b, 1c]"); // header
        Card[] sel = {new Card(5, 'a'), new Card(5, 'b'), new Card(1, 'c')}; // selection sort copy
        for (int i = 0; i < sel.length - 1; i++) { int mn = i; for (int j = i + 1; j < sel.length; j++) if (sel[j].value() < sel[mn].value()) mn = j; Card c = sel[i]; sel[i] = sel[mn]; sel[mn] = c; } // long-distance swaps
        List<Card> tim = new ArrayList<>(List.of(new Card(5, 'a'), new Card(5, 'b'), new Card(1, 'c'))); tim.sort(Comparator.comparingInt(Card::value)); // Java's stable sort
        System.out.println("  selection sort: " + Arrays.toString(sel) + "   List.sort (TimSort): " + tim); // 5b before 5a vs 5a before 5b
    }
}
```
```text
Trace 1: bubble sort passes on [5, 2, 9, 1, 5, 6]
  pass 1: [2, 5, 1, 5, 6, 9] swaps 4
  pass 2: [2, 1, 5, 5, 6, 9] swaps 1
  pass 3: [1, 2, 5, 5, 6, 9] swaps 1
  pass 4: [1, 2, 5, 5, 6, 9] swaps 0
Trace 2: insertion sort on [5, 2, 9, 1, 5, 6]
  insert 2 (shifts 1): [2, 5, 9, 1, 5, 6]
  insert 9 (shifts 0): [2, 5, 9, 1, 5, 6]
  insert 1 (shifts 3): [1, 2, 5, 9, 5, 6]
  insert 5 (shifts 1): [1, 2, 5, 5, 9, 6]
  insert 6 (shifts 1): [1, 2, 5, 5, 6, 9]
  total shifts 6 = inversions 6
Trace 3: merge sort on [38, 27, 43, 3, 9, 82, 10]
      merge [38] + [27] -> [27, 38]
      merge [43] + [3] -> [3, 43]
    merge [27, 38] + [3, 43] -> [3, 27, 38, 43]
      merge [9] + [82] -> [9, 82]
    merge [9, 82] + [10] -> [9, 10, 82]
  merge [3, 27, 38, 43] + [9, 10, 82] -> [3, 9, 10, 27, 38, 43, 82]
  result [3, 9, 10, 27, 38, 43, 82]
Trace 4: Lomuto partition of [5, 2, 8, 1, 9, 3], pivot = last = 3
  i=0 5 >= 3: leave it
  i=1 2 < 3: swap into slot 0 -> [2, 5, 8, 1, 9, 3]
  i=2 8 >= 3: leave it
  i=3 1 < 3: swap into slot 1 -> [2, 1, 8, 5, 9, 3]
  i=4 9 >= 3: leave it
  pivot into slot 2 -> [2, 1, 3, 5, 9, 8]
Trace 5: counting sort of [4, 2, 2, 8, 3, 3, 1]
  counts 0..9: [0, 1, 2, 2, 1, 0, 0, 0, 1, 0]
  output: 1 2 2 3 3 4 8
Trace 6: stability with labelled cards [5a, 5b, 1c]
  selection sort: [1c, 5b, 5a]   List.sort (TimSort): [1c, 5a, 5b]
```
**What to notice:**
- Trace 1: after pass 1 the 9 is final; the fourth pass makes no swaps, so the early exit stops the sort before the fifth pass.
- Trace 2: total shifts equal the inversions (6), which is why insertion sort is fast on nearly sorted data (few inversions).
- Trace 3: the left half `[38, 27, 43, 3]` is fully sorted before the right half starts, exactly the order of the recursive calls.
- Trace 4: the code uses `<` and a `store` index, while the dry run in section 5 uses `≤` and i starting at −1. With no value equal to the pivot they give the same array, `[2, 1, 3, 5, 9, 8]`.
- Trace 5: counting sort never compares two values; it only counts.
- Trace 6: same values, different labels: only the stable sort keeps the input order of equal items.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each sorting method of the JDK next to a tiny hand-made version, run on 3,000 random arrays.
>
> **Picture:** taking a toy car apart to see that inside it is just four wheels, two axles and a box.

Every built-in method used in this note, what it does inside, a simple version you could write yourself, and its cost. The program compares each one with the simple version on 3,000 random arrays (with many repeated values), then shows four traps.

| Built-in | What it does inside | Simple equivalent (in the program) | Time | Extra space |
|---|---|---|---|---|
| `Arrays.sort(int[])` | dual-pivot quicksort, insertion sort for tiny pieces, run merging, heap sort fallback | insertion sort | O(n log n) | O(log n) |
| `Arrays.parallelSort(int[])` | sorts chunks on several threads, then merges (only above 8,192 elements) | `Arrays.sort` | O(n log n) total work | O(n) |
| `list.sort(cmp)` / `Collections.sort` | TimSort: find runs, extend short runs with binary insertion sort, merge (stable) | a stable insertion sort | O(n log n), O(n) if sorted | O(n) |
| `Comparator.comparingInt(f)` | `(a, b) -> Integer.compare(f(a), f(b))` | a hand-written lambda | O(1) per compare | O(1) |
| `.thenComparing(f, cmp)` | if the first result is 0, ask the second comparator | the `? :` in `hand` | O(1) per compare | O(1) |
| `Comparator.reverseOrder()` / `Collections.reverseOrder()` | `(a, b) -> b.compareTo(a)` | sort ascending, then reverse in place | O(1) per compare | O(1) |
| `Integer.compare(x, y)` | `x < y ? -1 : (x == y ? 0 : 1)` | the ternary | O(1) | O(1) |
| `a.clone()` / `System.arraycopy` | copies the slots in one fast block | a `for` loop | O(n) | O(n) |
| `Arrays.toString(a)` | `[` + elements joined by `, ` + `]` | a `StringBuilder` loop | O(n) | O(n) |
| `Comparator.nullsFirst(cmp)` | `null`s count as smaller than everything, the rest use `cmp` | an `if` for each `null` | O(1) per compare | O(1) |

```java
import java.util.*;                                            // Arrays, Collections, Comparator, Random

public class Day19Builtins {                                   // every built-in of this note against a simple version
    record Doc(String name, int priority, long size) {}        // the note's record
    static void insertionSortStable(List<Doc> l, Comparator<Doc> c) { for (int i = 1; i < l.size(); i++) { Doc k = l.get(i); int j = i - 1; while (j >= 0 && c.compare(l.get(j), k) > 0) { l.set(j + 1, l.get(j)); j--; } l.set(j + 1, k); } } // a stable sort we trust
    public static void main(String[] args) {                   // compare and show traps
        Random rnd = new Random(1919);                         // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 3000; t++) {                       // random arrays
            int n = rnd.nextInt(60); int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = rnd.nextInt(41) - 20; // small values with repeats
            int[] s1 = a.clone(); Arrays.sort(s1);             // dual-pivot quicksort
            int[] s2 = new int[n]; for (int i = 0; i < n; i++) s2[i] = a[i]; // clone() = a loop copy
            for (int i = 1; i < n; i++) { int k = s2[i], j = i - 1; while (j >= 0 && s2[j] > k) { s2[j + 1] = s2[j]; j--; } s2[j + 1] = k; } // insertion sort
            if (!Arrays.equals(s1, s2)) bad++;                 // same result
            int[] s3 = a.clone(); Arrays.parallelSort(s3); if (!Arrays.equals(s1, s3)) bad++; // parallelSort gives the same order
            int[] dst = new int[n]; System.arraycopy(a, 0, dst, 0, n); if (!Arrays.equals(dst, a)) bad++; // arraycopy = loop copy
            List<Doc> docs = new ArrayList<>(); for (int i = 0; i < n; i++) docs.add(new Doc("d" + i, rnd.nextInt(3), rnd.nextInt(4))); // records with many ties
            Comparator<Doc> lib = Comparator.comparingInt(Doc::priority).thenComparing(Doc::size, Comparator.reverseOrder()); // library comparator
            Comparator<Doc> hand = (p, q) -> p.priority() != q.priority() ? Integer.compare(p.priority(), q.priority()) : Long.compare(q.size(), p.size()); // the same order by hand
            List<Doc> l1 = new ArrayList<>(docs), l2 = new ArrayList<>(docs); l1.sort(lib); insertionSortStable(l2, hand); // TimSort vs stable insertion sort
            if (!l1.equals(l2)) bad++;                         // equal lists also prove TimSort kept ties in input order
            Integer[] boxed = new Integer[n]; for (int i = 0; i < n; i++) boxed[i] = a[i]; Arrays.sort(boxed, Collections.reverseOrder()); // descending, boxed
            int[] desc = s1.clone(); for (int i = 0, j = n - 1; i < j; i++, j--) { int tmp = desc[i]; desc[i] = desc[j]; desc[j] = tmp; } // sort then reverse in place
            for (int i = 0; i < n; i++) if (boxed[i] != desc[i]) bad++; // same descending order (unboxed compare)
            int x = rnd.nextInt(), y = rnd.nextInt(); if (Integer.signum(Integer.compare(x, y)) != (x < y ? -1 : x == y ? 0 : 1)) bad++; // Integer.compare = the ternary
        }
        System.out.println("mismatches: " + bad);              // expect 0
        Integer[] w = {Integer.MIN_VALUE, 1, 0};               // values far apart
        Arrays.sort(w, (p, q) -> p - q);                       // subtraction comparator
        System.out.println("sorted with a - b: " + Arrays.toString(w) + "   with Integer::compare: " + sortedOk()); // trap 1
        double[] d = {0.0, Double.NaN, -0.0, -1.5}; Arrays.sort(d); // doubles with a NaN and -0.0
        System.out.println("doubles: " + Arrays.toString(d));  // trap 2
        try { List.of(3, 1, 2).sort(null); } catch (UnsupportedOperationException e) { System.out.println("List.of(...).sort -> UnsupportedOperationException"); } // trap 3
        try { new ArrayList<>(Arrays.asList(2, null, 1)).sort(null); } catch (NullPointerException e) { System.out.println("sorting a list with null -> NullPointerException"); } // trap 4
        List<Integer> withNull = new ArrayList<>(Arrays.asList(2, null, 1)); withNull.sort(Comparator.nullsFirst(Comparator.naturalOrder())); // the fix
        System.out.println("nullsFirst: " + withNull);         // [null, 1, 2]
    }
    static String sortedOk() { Integer[] w = {Integer.MIN_VALUE, 1, 0}; Arrays.sort(w, Integer::compare); return Arrays.toString(w); } // the correct comparator
}
```
```text
mismatches: 0
sorted with a - b: [0, 1, -2147483648]   with Integer::compare: [-2147483648, 0, 1]
doubles: [-1.5, -0.0, 0.0, NaN]
List.of(...).sort -> UnsupportedOperationException
sorting a list with null -> NullPointerException
nullsFirst: [null, 1, 2]
```
**What to notice:**
- Zero mismatches: the library sorts agree with insertion sort, and `List.sort` gives exactly the stable order (ties kept in input order).
- The `a - b` comparator puts `Integer.MIN_VALUE` AFTER 1, because `MIN_VALUE - 1` overflows to a large positive number. `Integer::compare` gets it right.
- `Arrays.sort(double[])` puts `-0.0` before `0.0` and `NaN` last, the same order as `Double.compare`.
- `List.of(...)` cannot be sorted (it is unmodifiable); a list with a `null` throws unless you say where `null` goes with `nullsFirst` or `nullsLast`.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that sorting becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Sort an Array (912): implement merge sort and quicksort yourself.
2. Sort Colors (75): 3-way partition.
3. Merge Sorted Array (88), Merge Intervals (56).
4. Largest Number (179): a custom comparator.
5. Kth Largest Element in an Array (215): quickselect or heap.
6. Relative Sort Array (1122), Sort Characters By Frequency (451).
7. Count of Smaller Numbers After Self (315) / Reverse Pairs (493): merge-sort counting.
8. Maximum Gap (164): bucket/radix ideas.

**Practice:** solve [day-19-practice-problems.md](day-19-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- O(n²): bubble (stable, early exit), selection (unstable, fewest swaps), insertion (stable, great for small/nearly sorted).
- Merge sort: split, sort halves, merge; O(n log n) always; stable; O(n) extra.
- Quicksort: partition around a pivot; O(n log n) average, O(n²) worst; random pivot, recurse on the smaller side; not stable.
- Comparison sorts can't beat n log n; counting/radix can for small keys.
- Java: primitives → dual-pivot quicksort (heap sort fallback since JDK 14); objects → TimSort (stable, adaptive).
- Comparators: `Integer.compare`, `Comparator.comparing(...).thenComparing(...)`; never subtraction.

**Next:** Day 20, binary search.
